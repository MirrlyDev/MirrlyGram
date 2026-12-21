//! Embedded Cloudflare WARP WireGuard L3 carrier plugged into [`MasqueRuntime`].
//!
//! Reuses `boringtun` and `MasqueRuntime::start_over_bound_tunnel` so all
//! local `Socks5Frontend` / `HttpProxyFrontend` flows (including TCP/UDP and
//! remote DNS) run cleanly inside the WireGuard WARP tunnel with protected
//! physical UDP sockets and zero external processes.

use std::fmt;
use std::net::{IpAddr, Ipv4Addr, Ipv6Addr, SocketAddr};
use std::sync::Arc;
use std::time::{Duration, Instant};

use base64::{Engine, engine::general_purpose::STANDARD as B64};
use boringtun::noise::errors::WireGuardError;
use boringtun::noise::{Tunn, TunnResult};
use boringtun::x25519::{PublicKey, StaticSecret};
use bytes::Bytes;
use serde::{Deserialize, Serialize};
use tokio::net::UdpSocket;
use tokio::time::{MissedTickBehavior, timeout};
use tokio_util::sync::CancellationToken;
use usque_core::{
    AddressFamily, IpPolicy, Profile, Transport, TransportFailure, TransportFailureCode,
    TransportStage,
};
use zeroize::Zeroizing;

use crate::geo_direct::GeoDirectPolicy;
use crate::internal_network::{InternalHttpError, InternalNetwork, InternalRequest};
use crate::masque_runtime::MasqueRuntime;
use crate::netstack::{
    ExternalPacketChannels, ManagedTunnelRuntime, RuntimeHealth, RuntimePath,
};
use crate::network_quality::NetworkQualityTelemetry;
use crate::packet_batch::{MAX_PACKET_BATCH_PACKETS, PacketBatch};
use crate::socket::{DirectEgressLease, PhysicalSocketPurpose, SocketProtector};
use crate::TransportError;

const REGISTRATION_API: &str = "https://api.cloudflareclient.com/v0a5641/reg";
const FALLBACK_REGISTRATION_API: &str = "https://api.devices.cloudflare.com/v0a5641/reg";
const REGISTRATION_TIMEOUT: Duration = Duration::from_secs(7);
const HANDSHAKE_INITIAL_WAIT: Duration = Duration::from_millis(280);
const HANDSHAKE_RETRY_WAIT: Duration = Duration::from_millis(320);
const TIMER_INTERVAL: Duration = Duration::from_millis(250);
const SILENT_TIMEOUT: Duration = Duration::from_secs(4);
const DEFAULT_KEEPALIVE_SECS: u16 = 25;
const MAX_WG_BUFFER_BYTES: usize = 4096;

/// Anycast Cloudflare WARP WireGuard endpoints prioritized by observed RU/cellular reliability.
const ANYCAST_IPV4_ENDPOINTS: &[&str] = &[
    "188.114.98.1:2408",
    "162.159.195.1:500",
    "162.159.195.1:4500",
    "162.159.195.1:2408",
    "188.114.99.1:2408",
    "188.114.99.1:4500",
    "162.159.195.1:854",
    "162.159.192.1:2408",
    "162.159.195.2:2408",
    "162.159.193.1:2408",
    "188.114.96.1:2408",
    "188.114.97.1:2408",
    "162.159.197.1:2408",
    "188.114.98.1:4500",
    "162.159.195.1:4198",
];

const ANYCAST_IPV6_ENDPOINTS: &[&str] = &[
    "[2606:4700:d0::a29f:c001]:2408",
    "[2606:4700:d0::a29f:c301]:2408",
];

/// Encrypted-at-rest WireGuard WARP device credentials (persisted via Java `MasqueIdentityStore`).
#[derive(Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct WarpWgConfig {
    #[serde(default = "default_version")]
    pub version: u8,
    pub private_key: String,
    pub peer_public_key: String,
    pub ipv4: Ipv4Addr,
    #[serde(default)]
    pub ipv6: Option<Ipv6Addr>,
    #[serde(default)]
    pub reserved: [u8; 3],
    #[serde(default)]
    pub preferred_endpoint: Option<SocketAddr>,
}

const fn default_version() -> u8 {
    1
}

impl fmt::Debug for WarpWgConfig {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        f.debug_struct("WarpWgConfig")
            .field("version", &self.version)
            .field("private_key", &"[REDACTED]")
            .field("peer_public_key", &self.peer_public_key)
            .field("ipv4", &self.ipv4)
            .field("ipv6", &self.ipv6)
            .field("reserved_nonzero", &(self.reserved != [0, 0, 0]))
            .field("preferred_endpoint", &self.preferred_endpoint)
            .finish()
    }
}

impl WarpWgConfig {
    pub fn from_json_bytes(bytes: &[u8]) -> Result<Self, TransportError> {
        let cfg: Self =
            serde_json::from_slice(bytes).map_err(|_| TransportError::InvalidIdentity)?;
        cfg.validate()?;
        Ok(cfg)
    }

    pub fn to_json_bytes(&self) -> Result<Zeroizing<Vec<u8>>, TransportError> {
        serde_json::to_vec(self)
            .map(Zeroizing::new)
            .map_err(|_| TransportError::InvalidIdentity)
    }

    pub fn validate(&self) -> Result<(), TransportError> {
        if self.version == 0 || self.ipv4.is_unspecified() || self.ipv4.is_multicast() {
            return Err(TransportError::InvalidIdentity);
        }
        let _ = self.decode_keys()?;
        Ok(())
    }

    fn decode_keys(&self) -> Result<(Zeroizing<[u8; 32]>, [u8; 32]), TransportError> {
        let priv_vec =
            Zeroizing::new(B64.decode(self.private_key.trim()).map_err(|_| TransportError::InvalidPrivateKey)?);
        let priv_arr: [u8; 32] = priv_vec
            .as_slice()
            .try_into()
            .map_err(|_| TransportError::InvalidPrivateKey)?;
        if priv_arr == [0u8; 32] {
            return Err(TransportError::InvalidPrivateKey);
        }
        let pub_vec = B64
            .decode(self.peer_public_key.trim())
            .map_err(|_| TransportError::InvalidIdentity)?;
        let pub_arr: [u8; 32] = pub_vec
            .as_slice()
            .try_into()
            .map_err(|_| TransportError::InvalidIdentity)?;
        if pub_arr == [0u8; 32] {
            return Err(TransportError::InvalidIdentity);
        }
        Ok((Zeroizing::new(priv_arr), pub_arr))
    }
}

/// Registers a fresh Cloudflare WARP WireGuard device over an already-established
/// MASQUE `InternalNetwork` (reusing Cloudflare's BoringSSL registration profile).
pub async fn register_warp_wg(
    network: &InternalNetwork,
    cancel: &CancellationToken,
) -> Result<WarpWgConfig, TransportError> {
    let mut raw_priv = Zeroizing::new([0u8; 32]);
    boring::rand::rand_bytes(raw_priv.as_mut())
        .map_err(|e| TransportError::TlsHandshake(format!("wg keygen failed: {e}")))?;
    let secret = StaticSecret::from(*raw_priv);
    let public_b64 = B64.encode(PublicKey::from(&secret).as_bytes());
    let priv_b64 = Zeroizing::new(B64.encode(secret.to_bytes()));

    let body = serde_json::json!({
        "key": public_b64,
        "key_type": "curve25519",
        "tunnel_type": "wireguard",
        "fcm_token": "",
        "install_id": "",
        "serial_number": "",
        "locale": "en_US",
        "model": "PC",
        "os_version": "16.0.0",
        "tos": usque_core::warp_wireguard::now(),
    })
    .to_string();

    let headers = || {
        vec![
            ("Content-Type", "application/json; charset=UTF-8"),
            ("User-Agent", "1.1.1.1/6.38.9-5641 (Android 16.0.0)"),
            ("CF-Client-Version", "a-6.38.9-5641"),
        ]
    };

    let post_resp = Zeroizing::new(
        reg_http(
            network,
            InternalRequest {
                url: REGISTRATION_API,
                method: http::Method::POST,
                headers: headers(),
                body: bytes::Bytes::from(body),
                limit: 64 * 1024,
                ipv6: None,
            },
            cancel,
            "create",
        )
        .await?,
    );
    let mut device: serde_json::Value =
        serde_json::from_slice(&post_resp).map_err(|_| TransportError::InvalidIdentity)?;

    let has_config = device["config"]["peers"][0]["public_key"].is_string()
        && device["config"]["interface"]["addresses"]["v4"].is_string();
    if !has_config {
        let id = device["id"]
            .as_str()
            .filter(|s| !s.is_empty() && s.len() <= 128 && s.bytes().all(|b| b.is_ascii_alphanumeric() || b == b'-'))
            .ok_or(TransportError::InvalidIdentity)?;
        let token = device["token"]
            .as_str()
            .filter(|s| !s.is_empty() && s.len() <= 4096)
            .ok_or(TransportError::InvalidIdentity)?;
        let auth = Zeroizing::new(format!("Bearer {token}"));
        let mut dev_headers = headers();
        dev_headers.push(("Authorization", &auth));
        let url = format!("{REGISTRATION_API}/{id}");
        let get_resp = Zeroizing::new(
            reg_http(
                network,
                InternalRequest {
                    url: &url,
                    method: http::Method::GET,
                    headers: dev_headers,
                    body: bytes::Bytes::new(),
                    limit: 64 * 1024,
                    ipv6: None,
                },
                cancel,
                "device",
            )
            .await?,
        );
        device = serde_json::from_slice(&get_resp).map_err(|_| TransportError::InvalidIdentity)?;
    }

    let peer_public_key = device["config"]["peers"][0]["public_key"]
        .as_str()
        .ok_or(TransportError::InvalidIdentity)?
        .trim()
        .to_owned();
    let addrs = &device["config"]["interface"]["addresses"];
    let ipv4_str = addrs["v4"]
        .as_str()
        .and_then(|s| s.split('/').next())
        .ok_or(TransportError::InvalidIdentity)?;
    let ipv4: Ipv4Addr = ipv4_str
        .parse()
        .map_err(|_| TransportError::InvalidIdentity)?;
    let ipv6 = addrs["v6"]
        .as_str()
        .and_then(|s| s.split('/').next())
        .filter(|s| !s.is_empty())
        .and_then(|s| s.parse::<Ipv6Addr>().ok());

    let reserved = device["config"]["client_id"]
        .as_str()
        .and_then(|b| B64.decode(b.trim()).ok())
        .filter(|v| v.len() >= 3)
        .map(|v| [v[0], v[1], v[2]])
        .unwrap_or([0, 0, 0]);

    let preferred_endpoint = parse_reg_endpoint(&device["config"]["peers"][0]["endpoint"]);

    let cfg = WarpWgConfig {
        version: 1,
        private_key: priv_b64.to_string(),
        peer_public_key,
        ipv4,
        ipv6,
        reserved,
        preferred_endpoint,
    };
    cfg.validate()?;
    tracing::info!(
        ipv4 = %cfg.ipv4,
        has_ipv6 = cfg.ipv6.is_some(),
        ipv6 = ?cfg.ipv6,
        reserved = ?cfg.reserved,
        preferred_endpoint = ?cfg.preferred_endpoint,
        "enrolled WireGuard WARP credential"
    );
    Ok(cfg)
}

fn is_retryable_reg_error(err: &InternalHttpError) -> bool {
    matches!(
        err,
        InternalHttpError::Timeout
            | InternalHttpError::Connect
            | InternalHttpError::Tls
            | InternalHttpError::HttpStatus(429 | 500..=599)
    )
}

async fn reg_http_once(
    network: &InternalNetwork,
    request: &InternalRequest<'_>,
    cancel: &CancellationToken,
) -> Result<Vec<u8>, InternalHttpError> {
    tokio::select! {
        biased;
        _ = cancel.cancelled() => Err(InternalHttpError::Cancelled),
        res = timeout(REGISTRATION_TIMEOUT, network.request_warp_registration(request.clone(), cancel)) => {
            res.unwrap_or(Err(InternalHttpError::Timeout))
        }
    }
}

async fn reg_http(
    network: &InternalNetwork,
    request: InternalRequest<'_>,
    cancel: &CancellationToken,
    stage: &str,
) -> Result<Vec<u8>, TransportError> {
    let fallback_url = request
        .url
        .strip_prefix(REGISTRATION_API)
        .map(|suffix| format!("{FALLBACK_REGISTRATION_API}{suffix}"));
    let mut last_err = InternalHttpError::Timeout;
    let backoffs = [Duration::ZERO, Duration::from_millis(300), Duration::from_millis(750)];

    for (round, delay) in backoffs.into_iter().enumerate() {
        if !delay.is_zero() {
            tokio::select! {
                biased;
                _ = cancel.cancelled() => return Err(TransportError::TunnelClosed),
                _ = tokio::time::sleep(delay) => {}
            }
        }
        let primary_first = round % 2 == 0;
        let candidates: Vec<&str> = match (primary_first, fallback_url.as_deref()) {
            (true, Some(fb)) => vec![request.url, fb],
            (false, Some(fb)) => vec![fb, request.url],
            (_, None) => vec![request.url],
        };
        for target_url in candidates {
            let mut attempt_req = request.clone();
            attempt_req.url = target_url;
            match reg_http_once(network, &attempt_req, cancel).await {
                Ok(bytes) => return Ok(bytes),
                Err(InternalHttpError::Cancelled) => return Err(TransportError::TunnelClosed),
                Err(err) => {
                    let retryable = is_retryable_reg_error(&err);
                    tracing::warn!(stage, url = target_url, round, code = err.code(), retryable, "wg registration request failed");
                    last_err = err;
                    if !retryable {
                        return Err(TransportError::TlsHandshake(format!(
                            "wg registration {stage} ({})",
                            last_err.code()
                        )));
                    }
                }
            }
        }
    }

    Err(TransportError::TlsHandshake(format!(
        "wg registration {stage} ({})",
        last_err.code()
    )))
}

fn parse_reg_endpoint(val: &serde_json::Value) -> Option<SocketAddr> {
    let port = val["ports"]
        .as_array()
        .and_then(|arr| arr.iter().find_map(|p| p.as_u64()))
        .and_then(|p| u16::try_from(p).ok())
        .filter(|p| *p != 0)
        .unwrap_or(2408);
    for key in ["v4", "host", "v6"] {
        let Some(raw) = val[key].as_str().map(str::trim).filter(|s| !s.is_empty()) else {
            continue;
        };
        if let Ok(sa) = raw.parse::<SocketAddr>() {
            let p = if sa.port() != 0 { sa.port() } else { port };
            return Some(SocketAddr::new(sa.ip(), p));
        }
        if let Ok(ip) = raw.parse::<IpAddr>() {
            return Some(SocketAddr::new(ip, port));
        }
        if let Some((host, p_str)) = raw.rsplit_once(':')
            && let Ok(ip) = host.trim_matches(|c| c == '[' || c == ']').parse::<IpAddr>()
        {
            let parsed_p = p_str.parse::<u16>().ok().filter(|p| *p != 0).unwrap_or(port);
            return Some(SocketAddr::new(ip, parsed_p));
        }
    }
    None
}

/// Starts a [`MasqueRuntime`] whose userspace TCP/UDP netstack (`Socks5Frontend` &
/// `HttpProxyFrontend`) is backed by a live Cloudflare WARP WireGuard UDP tunnel.
pub async fn start_warp_wireguard(
    profile: &Profile,
    config: WarpWgConfig,
    protector: Arc<dyn SocketProtector>,
    cancellation: &CancellationToken,
) -> Result<(MasqueRuntime, SocketAddr), TransportError> {
    config.validate()?;
    let active = connect_best_wg_endpoint(
        &protector,
        &config,
        profile.ip_policy,
        cancellation,
        None,
        0x4d49,
    )
    .await?;

    let active_endpoint = active.endpoint;
    let family = if active_endpoint.is_ipv6() {
        AddressFamily::Ipv6
    } else {
        AddressFamily::Ipv4
    };
    let mut path = RuntimePath {
        transport: Transport::Http3,
        endpoint_family: family,
        ipv4_available: true,
        ipv6_available: config.ipv6.is_some(),
    };
    path.ipv4_available = true;
    path.ipv6_available = config.ipv6.is_some();

    let (tunnel, mut channels) =
        ManagedTunnelRuntime::for_external_packets(path, NetworkQualityTelemetry::default());

    let outgoing_rx = channels
        .outgoing
        .take()
        .ok_or_else(|| TransportError::Netstack("missing external outgoing queue".to_owned()))?;
    let tunnel_cancel = channels.cancellation.clone();
    let pump_protector = Arc::clone(&protector);
    let pump_config = config.clone();
    let ip_policy = profile.ip_policy;

    tokio::spawn(async move {
        run_wg_pump(
            active,
            outgoing_rx,
            channels,
            pump_protector,
            pump_config,
            ip_policy,
            tunnel_cancel,
        )
        .await;
    });

    let runtime = MasqueRuntime::start_over_bound_tunnel(
        profile,
        tunnel,
        (config.ipv4, config.ipv6.unwrap_or(Ipv6Addr::UNSPECIFIED)),
        protector,
        Arc::new(GeoDirectPolicy::disabled()),
        None,
    )
    .await?;

    Ok((runtime, active_endpoint))
}

struct ActiveWgPeer {
    endpoint: SocketAddr,
    socket: UdpSocket,
    _lease: DirectEgressLease,
    tunn: Box<Tunn>,
    generation: u64,
}

fn build_endpoint_candidates(
    config: &WarpWgConfig,
    ip_policy: IpPolicy,
    protector: &Arc<dyn SocketProtector>,
    deprioritize: Option<SocketAddr>,
) -> Vec<SocketAddr> {
    let mut v4 = Vec::new();
    for raw in ANYCAST_IPV4_ENDPOINTS {
        if let Ok(sa) = raw.parse::<SocketAddr>() {
            v4.push(sa);
        }
    }
    let mut v6 = Vec::new();
    for raw in ANYCAST_IPV6_ENDPOINTS {
        if let Ok(sa) = raw.parse::<SocketAddr>() {
            v6.push(sa);
        }
    }
    if let Some(pref) = config.preferred_endpoint {
        let list = if pref.is_ipv4() { &mut v4 } else { &mut v6 };
        if !list.contains(&pref) {
            list.insert(3.min(list.len()), pref);
        }
    }

    let mut ordered = match ip_policy {
        IpPolicy::Ipv4Only => v4,
        IpPolicy::Ipv6Only => v6,
        IpPolicy::PreferIpv6 => {
            v6.extend(v4);
            v6
        }
        IpPolicy::Auto | IpPolicy::PreferIpv4 => {
            v4.extend(v6);
            v4
        }
    };

    ordered.retain(|sa| protector.endpoint_family_available(*sa) != Some(false));
    if let Some(skip) = deprioritize
        && let Some(pos) = ordered.iter().position(|sa| *sa == skip)
    {
        let item = ordered.remove(pos);
        ordered.push(item);
    }
    ordered
}

#[inline]
pub fn stamp_reserved(packet: &mut [u8], reserved: [u8; 3]) {
    if reserved != [0, 0, 0] && packet.len() >= 4 {
        packet[1] = reserved[0];
        packet[2] = reserved[1];
        packet[3] = reserved[2];
    }
}

#[inline]
pub fn clear_reserved(packet: &mut [u8]) {
    if packet.len() >= 4 {
        packet[1] = 0;
        packet[2] = 0;
        packet[3] = 0;
    }
}

async fn send_stamped(sock: &UdpSocket, raw: &[u8], reserved: [u8; 3]) -> std::io::Result<()> {
    if reserved == [0, 0, 0] || raw.len() < 4 {
        sock.send(raw).await?;
    } else {
        let mut copy = raw.to_vec();
        stamp_reserved(&mut copy, reserved);
        sock.send(&copy).await?;
    }
    Ok(())
}

async fn probe_single_wg_endpoint(
    protector: Arc<dyn SocketProtector>,
    endpoint: SocketAddr,
    priv_bytes: [u8; 32],
    peer_pub: [u8; 32],
    reserved: [u8; 3],
    cancel: CancellationToken,
    peer_idx: u32,
) -> Result<ActiveWgPeer, String> {
    if cancel.is_cancelled() {
        return Err("cancelled".to_owned());
    }
    let net_gen = protector.network_generation().unwrap_or_default();
    let (std_sock, lease) = protector
        .prepare_udp(endpoint, PhysicalSocketPurpose::Masque, net_gen)
        .await
        .map_err(|reason| {
            tracing::warn!(%endpoint, generation = net_gen, error = %reason, "wg probe prepare_udp failed");
            reason
        })?;
    std_sock.connect(endpoint).map_err(|e| {
        tracing::warn!(%endpoint, error = %e, "wg probe socket connect failed");
        e.to_string()
    })?;
    let sock = UdpSocket::from_std(std_sock).map_err(|e| e.to_string())?;
    let local_addr = sock.local_addr().ok();

    let mut tunn = Tunn::new(
        StaticSecret::from(priv_bytes),
        PublicKey::from(peer_pub),
        None,
        Some(DEFAULT_KEEPALIVE_SECS),
        peer_idx,
        None,
    );
    let mut out = vec![0u8; MAX_WG_BUFFER_BYTES];
    let mut rx = vec![0u8; MAX_WG_BUFFER_BYTES];

    let TunnResult::WriteToNetwork(init_pkt) = tunn.format_handshake_initiation(&mut out, true)
    else {
        return Err("failed to format WireGuard initiation".to_owned());
    };
    let init_copy = {
        let mut v = init_pkt.to_vec();
        stamp_reserved(&mut v, reserved);
        v
    };
    sock.send(&init_copy).await.map_err(|e| {
        tracing::warn!(%endpoint, ?local_addr, error = %e, "wg probe send initiation failed");
        e.to_string()
    })?;

    // Wait up to ~800ms total with 1 initiation retransmit at 350ms,
    // returning immediately once a valid handshake response arrives.
    let mut received_n = None;
    for (round, wait) in [HANDSHAKE_INITIAL_WAIT, HANDSHAKE_RETRY_WAIT].into_iter().enumerate() {
        let recv_fut = sock.recv(&mut rx);
        tokio::select! {
            biased;
            _ = cancel.cancelled() => return Err("cancelled".to_owned()),
            res = timeout(wait, recv_fut) => {
                match res {
                    Ok(Ok(n)) if n >= 4 && rx[0] == 2 => {
                        tracing::info!(
                            %endpoint,
                            ?local_addr,
                            round,
                            rx_len = n,
                            resp_reserved = ?[rx[1], rx[2], rx[3]],
                            "wg probe received handshake response"
                        );
                        received_n = Some(n);
                        break;
                    }
                    Ok(Ok(n)) => {
                        tracing::info!(%endpoint, ?local_addr, round, rx_len = n, wire_type = rx.first().copied(), "wg probe ignored non-handshake packet");
                        continue;
                    }
                    Ok(Err(e)) => {
                        tracing::warn!(%endpoint, ?local_addr, round, error = %e, "wg probe socket recv failed");
                        return Err(e.to_string());
                    }
                    Err(_) => {
                        let _ = sock.send(&init_copy).await;
                    }
                }
            }
        }
    }

    let Some(n) = received_n else {
        tracing::warn!(%endpoint, ?local_addr, generation = net_gen, "wg probe handshake timeout");
        return Err(format!("handshake timeout on {endpoint}"));
    };

    clear_reserved(&mut rx[..n]);
    let mut res = tunn.decapsulate(None, &rx[..n], &mut out);
    if matches!(res, TunnResult::Err(_)) {
        tracing::warn!(%endpoint, ?local_addr, result = ?res, "wg probe handshake verify failed");
        return Err(format!("handshake verify failed on {endpoint}"));
    }
    let mut follow_ups = 0usize;
    while let TunnResult::WriteToNetwork(p) = res {
        follow_ups += 1;
        if let Err(e) = send_stamped(&sock, p, reserved).await {
            tracing::warn!(%endpoint, ?local_addr, follow_ups, error = %e, "wg probe follow-up send failed");
        }
        res = tunn.decapsulate(None, &[], &mut out);
        if matches!(res, TunnResult::Err(_)) {
            tracing::warn!(%endpoint, ?local_addr, follow_ups, result = ?res, "wg probe handshake follow-up failed");
            return Err(format!("handshake follow-up failed on {endpoint}"));
        }
    }
    tracing::info!(%endpoint, ?local_addr, follow_ups, generation = net_gen, "wg probe handshake finalized");

    Ok(ActiveWgPeer {
        endpoint,
        socket: sock,
        _lease: lease,
        tunn: Box::new(tunn),
        generation: net_gen,
    })
}

async fn connect_best_wg_endpoint(
    protector: &Arc<dyn SocketProtector>,
    config: &WarpWgConfig,
    ip_policy: IpPolicy,
    cancel: &CancellationToken,
    deprioritize: Option<SocketAddr>,
    base_idx: u32,
) -> Result<ActiveWgPeer, TransportError> {
    let candidates = build_endpoint_candidates(config, ip_policy, protector, deprioritize);
    if candidates.is_empty() {
        return Err(TransportError::EndpointFamilyUnavailable(
            AddressFamily::Ipv4,
        ));
    }

    let (priv_bytes, peer_pub) = config.decode_keys()?;
    let mut last_err = String::from("no WireGuard WARP endpoints responded");

    // Probe sequentially rather than firing parallel waves: Cloudflare binds one
    // active Noise session per client static key/reserved ID, so concurrent
    // handshakes to multiple anycast POPs overwrite and drop the winner's TX/RX.
    for (attempt, &endpoint) in candidates.iter().enumerate() {
        if cancel.is_cancelled() {
            return Err(TransportError::TunnelClosed);
        }
        match probe_single_wg_endpoint(
            Arc::clone(protector),
            endpoint,
            *priv_bytes,
            peer_pub,
            config.reserved,
            cancel.clone(),
            base_idx.wrapping_add(attempt as u32),
        )
        .await
        {
            Ok(peer) => {
                tracing::info!(
                    endpoint = %peer.endpoint,
                    attempt,
                    generation = peer.generation,
                    "connected WireGuard WARP endpoint"
                );
                return Ok(peer);
            }
            Err(err) => {
                if cancel.is_cancelled() {
                    return Err(TransportError::TunnelClosed);
                }
                last_err = err;
            }
        }
    }

    Err(TransportError::AllEndpointsFailed(last_err))
}

#[inline]
fn valid_outbound_ip(pkt: &[u8], has_ipv6: bool) -> bool {
    match pkt.first().map(|b| b >> 4) {
        Some(4) => pkt.len() >= 20,
        Some(6) => has_ipv6 && pkt.len() >= 40,
        _ => false,
    }
}

async fn flush_incoming_batch(
    incoming_tx: &crate::queue_metrics::TrackedSender<PacketBatch>,
    counters: &Arc<crate::netstack::TrafficCounters>,
    batch: &mut PacketBatch,
) -> bool {
    if batch.is_empty() {
        return true;
    }
    let bytes = batch.bytes();
    let to_send = std::mem::take(batch);
    if incoming_tx.send(to_send, bytes).await.is_err() {
        return false;
    }
    counters.record_received(bytes);
    true
}

#[inline]
fn describe_ip_packet(pkt: &[u8]) -> String {
    match pkt.first().map(|b| b >> 4) {
        Some(4) if pkt.len() >= 20 => {
            let ihl = usize::from(pkt[0] & 0x0f) * 4;
            let src = Ipv4Addr::new(pkt[12], pkt[13], pkt[14], pkt[15]);
            let dst = Ipv4Addr::new(pkt[16], pkt[17], pkt[18], pkt[19]);
            let proto = pkt[9];
            if (proto == 6 || proto == 17) && ihl >= 20 && pkt.len() >= ihl + 4 {
                let sp = u16::from_be_bytes([pkt[ihl], pkt[ihl + 1]]);
                let dp = u16::from_be_bytes([pkt[ihl + 2], pkt[ihl + 3]]);
                format!("v4 proto={proto} {src}:{sp}->{dst}:{dp} len={}", pkt.len())
            } else {
                format!("v4 proto={proto} {src}->{dst} len={}", pkt.len())
            }
        }
        Some(6) if pkt.len() >= 40 => {
            let proto = pkt[6];
            let src = Ipv6Addr::from(<[u8; 16]>::try_from(&pkt[8..24]).unwrap_or([0; 16]));
            let dst = Ipv6Addr::from(<[u8; 16]>::try_from(&pkt[24..40]).unwrap_or([0; 16]));
            if (proto == 6 || proto == 17) && pkt.len() >= 44 {
                let sp = u16::from_be_bytes([pkt[40], pkt[41]]);
                let dp = u16::from_be_bytes([pkt[42], pkt[43]]);
                format!("v6 proto={proto} [{src}]:{sp}->[{dst}]:{dp} len={}", pkt.len())
            } else {
                format!("v6 proto={proto} {src}->{dst} len={}", pkt.len())
            }
        }
        other => format!("unknown ver={other:?} len={}", pkt.len()),
    }
}

async fn run_wg_pump(
    mut active: ActiveWgPeer,
    mut outgoing_rx: crate::queue_metrics::TrackedReceiver<crate::outbound_packet::OutboundPacket>,
    channels: ExternalPacketChannels,
    protector: Arc<dyn SocketProtector>,
    config: WarpWgConfig,
    ip_policy: IpPolicy,
    cancel: CancellationToken,
) {
    let mut rx_buf = vec![0u8; MAX_WG_BUFFER_BYTES];
    let mut out_buf = vec![0u8; MAX_WG_BUFFER_BYTES];
    let mut timer = tokio::time::interval(TIMER_INTERVAL);
    timer.set_missed_tick_behavior(MissedTickBehavior::Delay);

    let has_ipv6 = config.ipv6.is_some();
    let mut reconnect_count: u32 = 0;
    let mut next_idx: u32 = 0x4d50;
    let mut unacked_tx_since: Option<Instant> = None;
    let mut tx_pkts: u64 = 0;
    let mut rx_pkts: u64 = 0;
    let mut rx_tunnel_pkts: u64 = 0;
    let mut last_recv_err_log: Option<Instant> = None;
    let mut last_stall_log: Option<Instant> = None;

    tracing::info!(
        endpoint = %active.endpoint,
        local_addr = ?active.socket.local_addr().ok(),
        ipv4 = %config.ipv4,
        has_ipv6,
        ipv6 = ?config.ipv6,
        reserved = ?config.reserved,
        generation = active.generation,
        "started WireGuard WARP data pump"
    );

    loop {
        tokio::select! {
            biased;
            _ = cancel.cancelled() => {
                tracing::info!(endpoint = %active.endpoint, tx_pkts, rx_pkts, rx_tunnel_pkts, "WireGuard WARP pump cancelled");
                break;
            }
            recv_res = active.socket.recv(&mut rx_buf) => {
                let first_n = match recv_res {
                    Ok(n) if n >= 4 => n,
                    Ok(n) => {
                        rx_pkts += 1;
                        tracing::warn!(endpoint = %active.endpoint, rx_pkts, n, "WireGuard WARP ignored short UDP packet");
                        continue;
                    }
                    Err(e) => {
                        if last_recv_err_log.is_none_or(|t| t.elapsed() >= Duration::from_secs(1)) {
                            last_recv_err_log = Some(Instant::now());
                            tracing::warn!(
                                endpoint = %active.endpoint,
                                local_addr = ?active.socket.local_addr().ok(),
                                error = %e,
                                raw_os_error = ?e.raw_os_error(),
                                "WireGuard WARP socket recv error"
                            );
                        }
                        unacked_tx_since.get_or_insert_with(Instant::now);
                        continue;
                    }
                };
                unacked_tx_since = None;

                let mut batch = PacketBatch::new();
                let mut cur_n = Some(first_n);
                let mut parsed_count = 0usize;

                while let Some(n) = cur_n.take() {
                    if n >= 4 {
                        rx_pkts += 1;
                        let wire_type = rx_buf[0];
                        let orig_reserved = [rx_buf[1], rx_buf[2], rx_buf[3]];
                        clear_reserved(&mut rx_buf[..n]);
                        let mut res = active.tunn.decapsulate(None, &rx_buf[..n], &mut out_buf);
                        loop {
                            match res {
                                TunnResult::WriteToTunnelV4(ip, _) | TunnResult::WriteToTunnelV6(ip, _) => {
                                    rx_tunnel_pkts += 1;
                                    if rx_tunnel_pkts <= 12 || rx_tunnel_pkts % 200 == 0 {
                                        let desc = describe_ip_packet(ip);
                                        tracing::info!(rx_tunnel_pkts, rx_pkts, wire_type, wire_len = n, %desc, "WireGuard WARP RX decapsulated");
                                    }
                                    let pkt = Bytes::copy_from_slice(ip);
                                    if let Err(pkt) = batch.push_back(pkt) {
                                        if !flush_incoming_batch(&channels.incoming, &channels.counters, &mut batch).await {
                                            return;
                                        }
                                        let _ = batch.push_back(pkt);
                                    }
                                    break;
                                }
                                TunnResult::WriteToNetwork(net_pkt) => {
                                    let send_res = send_stamped(&active.socket, net_pkt, config.reserved).await;
                                    if rx_pkts <= 12 || send_res.is_err() {
                                        tracing::info!(
                                            rx_pkts,
                                            wire_type,
                                            ?orig_reserved,
                                            resp_len = net_pkt.len(),
                                            resp_type = net_pkt.first().copied(),
                                            send_ok = send_res.is_ok(),
                                            send_err = ?send_res.err().map(|e| e.to_string()),
                                            "WireGuard WARP RX produced control response"
                                        );
                                    }
                                    res = active.tunn.decapsulate(None, &[], &mut out_buf);
                                }
                                TunnResult::Err(err) => {
                                    tracing::warn!(
                                        endpoint = %active.endpoint,
                                        rx_pkts,
                                        wire_type,
                                        ?orig_reserved,
                                        wire_len = n,
                                        error = ?err,
                                        "WireGuard WARP decapsulate error"
                                    );
                                    break;
                                }
                                TunnResult::Done => {
                                    if rx_pkts <= 12 {
                                        tracing::info!(rx_pkts, wire_type, ?orig_reserved, wire_len = n, "WireGuard WARP RX handled (Done)");
                                    }
                                    break;
                                }
                            }
                        }
                    }
                    parsed_count += 1;
                    if parsed_count >= MAX_PACKET_BATCH_PACKETS {
                        break;
                    }
                    if let Ok(next_n) = active.socket.try_recv(&mut rx_buf) {
                        cur_n = Some(next_n);
                    }
                }
                if !flush_incoming_batch(&channels.incoming, &channels.counters, &mut batch).await {
                    tracing::warn!("WireGuard WARP incoming channel closed, stopping pump");
                    break;
                }
            }
            out_opt = outgoing_rx.recv() => {
                let Some(outbound) = out_opt else {
                    tracing::info!(endpoint = %active.endpoint, "WireGuard WARP outgoing channel closed");
                    break;
                };
                let packet = outbound.freeze();
                if !valid_outbound_ip(&packet, has_ipv6) {
                    tracing::warn!(
                        ver = ?packet.first().map(|b| b >> 4),
                        len = packet.len(),
                        has_ipv6,
                        "WireGuard WARP dropped invalid outbound packet"
                    );
                    continue;
                }
                let enc_res = active.tunn.encapsulate(&packet, &mut out_buf);
                match enc_res {
                    TunnResult::WriteToNetwork(enc) => {
                        tx_pkts += 1;
                        let enc_len = enc.len();
                        let enc_type = enc.first().copied();
                        match send_stamped(&active.socket, enc, config.reserved).await {
                            Ok(()) => {
                                channels.counters.record_sent(packet.len());
                                unacked_tx_since.get_or_insert_with(Instant::now);
                                if tx_pkts <= 12 || tx_pkts % 200 == 0 || enc_type != Some(4) {
                                    let desc = describe_ip_packet(&packet);
                                    tracing::info!(
                                        tx_pkts,
                                        %desc,
                                        enc_len,
                                        enc_type = ?enc_type,
                                        endpoint = %active.endpoint,
                                        "WireGuard WARP TX sent"
                                    );
                                }
                            }
                            Err(e) => {
                                tracing::warn!(
                                    tx_pkts,
                                    endpoint = %active.endpoint,
                                    local_addr = ?active.socket.local_addr().ok(),
                                    error = %e,
                                    raw_os_error = ?e.raw_os_error(),
                                    "WireGuard WARP TX socket send failed"
                                );
                            }
                        }
                    }
                    other => {
                        let desc = describe_ip_packet(&packet);
                        tracing::warn!(
                            %desc,
                            result = ?other,
                            endpoint = %active.endpoint,
                            "WireGuard WARP encapsulate did not emit packet"
                        );
                    }
                }
            }
            _ = timer.tick() => {
                let mut expired = false;
                match active.tunn.update_timers(&mut out_buf) {
                    TunnResult::WriteToNetwork(p) => {
                        let wire_type = p.first().copied();
                        let plen = p.len();
                        let send_res = send_stamped(&active.socket, p, config.reserved).await;
                        tracing::info!(
                            endpoint = %active.endpoint,
                            local_addr = ?active.socket.local_addr().ok(),
                            wire_type = ?wire_type,
                            len = plen,
                            send_ok = send_res.is_ok(),
                            send_err = ?send_res.err().map(|e| e.to_string()),
                            "WireGuard WARP timer emitted packet"
                        );
                    }
                    TunnResult::Err(WireGuardError::ConnectionExpired) => {
                        tracing::warn!(endpoint = %active.endpoint, tx_pkts, rx_pkts, "WireGuard WARP connection expired");
                        expired = true;
                    }
                    TunnResult::Err(err) => {
                        tracing::warn!(endpoint = %active.endpoint, error = ?err, "WireGuard WARP timer error");
                    }
                    _ => {}
                }

                if let Some(since) = unacked_tx_since
                    && since.elapsed() >= Duration::from_secs(3)
                    && last_stall_log.is_none_or(|t| t.elapsed() >= Duration::from_secs(3))
                {
                    last_stall_log = Some(Instant::now());
                    tracing::warn!(
                        endpoint = %active.endpoint,
                        local_addr = ?active.socket.local_addr().ok(),
                        elapsed_ms = since.elapsed().as_millis() as u64,
                        tx_pkts,
                        rx_pkts,
                        rx_tunnel_pkts,
                        "WireGuard WARP awaiting RX after TX"
                    );
                }

                let cur_gen = protector.network_generation().unwrap_or(active.generation);
                let gen_changed = cur_gen != active.generation;
                let silent_stalled = unacked_tx_since.is_some_and(|t| t.elapsed() >= SILENT_TIMEOUT);

                if expired || gen_changed || silent_stalled {
                    let deprioritize = if silent_stalled && !gen_changed {
                        Some(active.endpoint)
                    } else {
                        None
                    };
                    let prev_endpoint = active.endpoint;
                    let cur_family = if prev_endpoint.is_ipv6() {
                        AddressFamily::Ipv6
                    } else {
                        AddressFamily::Ipv4
                    };
                    let cur_path = RuntimePath {
                        transport: Transport::Http3,
                        endpoint_family: cur_family,
                        ipv4_available: true,
                        ipv6_available: has_ipv6,
                    };
                    let reason = if gen_changed {
                        "physical_network_changed"
                    } else if silent_stalled {
                        "wireguard_stalled"
                    } else {
                        "wireguard_expired"
                    };
                    tracing::info!(
                        expired,
                        gen_changed,
                        silent_stalled,
                        prev_endpoint = %prev_endpoint,
                        tx_pkts,
                        rx_pkts,
                        rx_tunnel_pkts,
                        "reconnecting WireGuard WARP endpoint"
                    );
                    let mut reconnected_peer: Option<ActiveWgPeer> = None;
                    let mut last_err_msg = String::from("WireGuard WARP reconnect failed");
                    let mut attempt = 0u32;
                    let mut observed_gen = protector.network_generation().unwrap_or(active.generation);
                    while attempt < 3 {
                        if cancel.is_cancelled() {
                            return;
                        }
                        attempt += 1;
                        channels.health.send_replace(RuntimeHealth::Reconnecting {
                            last_path: cur_path,
                            attempt,
                            reconnect_count,
                            reason: reason.to_owned(),
                            failure: TransportFailure::new(
                                TransportFailureCode::PhysicalNetworkChanged,
                                TransportStage::TunnelStartup,
                            )
                            .on_path(Transport::Http3, cur_family),
                        });
                        next_idx = next_idx.wrapping_add(32);
                        match connect_best_wg_endpoint(
                            &protector,
                            &config,
                            ip_policy,
                            &cancel,
                            if attempt == 1 { deprioritize } else { None },
                            next_idx,
                        )
                        .await
                        {
                            Ok(next_peer) => {
                                reconnected_peer = Some(next_peer);
                                break;
                            }
                            Err(err) => {
                                last_err_msg = err.to_string();
                                tracing::warn!(
                                    attempt,
                                    error = %err,
                                    "WireGuard WARP reconnect attempt failed"
                                );
                                if cancel.is_cancelled() {
                                    return;
                                }
                                let latest_gen = protector.network_generation().unwrap_or(observed_gen);
                                if latest_gen != observed_gen {
                                    observed_gen = latest_gen;
                                    attempt = 0;
                                    continue;
                                }
                                if attempt < 3 {
                                    tokio::select! {
                                        biased;
                                        _ = cancel.cancelled() => return,
                                        _ = tokio::time::sleep(Duration::from_millis(900)) => {}
                                    }
                                    let after_sleep_gen = protector.network_generation().unwrap_or(observed_gen);
                                    if after_sleep_gen != observed_gen {
                                        observed_gen = after_sleep_gen;
                                        attempt = 0;
                                    }
                                }
                            }
                        }
                    }

                    if let Some(next_peer) = reconnected_peer {
                        active = next_peer;
                        unacked_tx_since = None;
                        last_stall_log = None;
                        reconnect_count = reconnect_count.saturating_add(1);
                        let family = if active.endpoint.is_ipv6() {
                            AddressFamily::Ipv6
                        } else {
                            AddressFamily::Ipv4
                        };
                        channels.health.send_replace(RuntimeHealth::Connected {
                            path: RuntimePath {
                                transport: Transport::Http3,
                                endpoint_family: family,
                                ipv4_available: true,
                                ipv6_available: has_ipv6,
                            },
                            reconnect_count,
                        });
                    } else {
                        tracing::error!(
                            prev_endpoint = %prev_endpoint,
                            error = %last_err_msg,
                            "WireGuard WARP reconnect exhausted; signalling runtime failure"
                        );
                        channels.health.send_replace(RuntimeHealth::Failed {
                            last_path: cur_path,
                            reconnect_count,
                            message: last_err_msg,
                            failure: TransportFailure::new(
                                TransportFailureCode::AllTransportsFailed,
                                TransportStage::TunnelStartup,
                            )
                            .on_path(Transport::Http3, cur_family),
                        });
                        return;
                    }
                }
            }
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::socket::NoopSocketProtector;

    #[test]
    fn wg_config_roundtrip_and_redacted_debug() {
        let mut priv_a = [0u8; 32];
        let mut pub_b = [0u8; 32];
        priv_a[0] = 7;
        priv_a[31] = 64;
        pub_b[0] = 9;
        let cfg = WarpWgConfig {
            version: 1,
            private_key: B64.encode(priv_a),
            peer_public_key: B64.encode(pub_b),
            ipv4: Ipv4Addr::new(172, 16, 0, 2),
            ipv6: Some("2606:4700:110::2".parse().expect("valid ipv6")),
            reserved: [115, 196, 186],
            preferred_endpoint: Some("162.159.195.1:2408".parse().expect("valid sa")),
        };
        let dbg = format!("{cfg:?}");
        assert!(!dbg.contains(&cfg.private_key));
        assert!(dbg.contains("[REDACTED]"));

        let json = cfg.to_json_bytes().expect("serialize");
        let parsed = WarpWgConfig::from_json_bytes(&json).expect("deserialize");
        assert_eq!(parsed.ipv4, cfg.ipv4);
        assert_eq!(parsed.reserved, [115, 196, 186]);
    }

    #[test]
    fn wg_config_rejects_zero_private_key() {
        let cfg = WarpWgConfig {
            version: 1,
            private_key: B64.encode([0u8; 32]),
            peer_public_key: B64.encode([1u8; 32]),
            ipv4: Ipv4Addr::new(172, 16, 0, 2),
            ipv6: None,
            reserved: [0, 0, 0],
            preferred_endpoint: None,
        };
        assert!(cfg.validate().is_err());
    }

    #[test]
    fn reserved_bytes_stamp_and_clear_preserved_by_boringtun() {
        let priv_a = StaticSecret::from([11u8; 32]);
        let pub_a = PublicKey::from(&priv_a);
        let priv_b = StaticSecret::from([22u8; 32]);
        let pub_b = PublicKey::from(&priv_b);

        let mut tunn_a = Tunn::new(priv_a, pub_b, None, None, 1, None);
        let mut tunn_b = Tunn::new(priv_b, pub_a, None, None, 2, None);

        let mut out_a = vec![0u8; 2048];
        let mut out_b = vec![0u8; 2048];
        let reserved = [115, 196, 186];

        let TunnResult::WriteToNetwork(init) = tunn_a.format_handshake_initiation(&mut out_a, true) else {
            panic!("expected initiation");
        };
        let mut wire_init = init.to_vec();
        stamp_reserved(&mut wire_init, reserved);
        assert_eq!(&wire_init[1..4], &reserved);

        clear_reserved(&mut wire_init);
        let TunnResult::WriteToNetwork(resp) = tunn_b.decapsulate(None, &wire_init, &mut out_b) else {
            panic!("expected handshake response");
        };
        let mut wire_resp = resp.to_vec();
        stamp_reserved(&mut wire_resp, reserved);
        clear_reserved(&mut wire_resp);

        let res_a = tunn_a.decapsulate(None, &wire_resp, &mut out_a);
        assert!(!matches!(res_a, TunnResult::Err(_)));

        // Minimal 20-byte IPv4 header packet
        let mut sample_ip = [0u8; 28];
        sample_ip[0] = 0x45;
        sample_ip[2..4].copy_from_slice(&28u16.to_be_bytes());
        sample_ip[8] = 64;
        sample_ip[9] = 17;
        let TunnResult::WriteToNetwork(enc) = tunn_a.encapsulate(&sample_ip, &mut out_a) else {
            panic!("expected encapsulated packet");
        };
        let mut wire_data = enc.to_vec();
        stamp_reserved(&mut wire_data, reserved);
        assert_eq!(&wire_data[1..4], &reserved);
        clear_reserved(&mut wire_data);
        match tunn_b.decapsulate(None, &wire_data, &mut out_b) {
            TunnResult::WriteToTunnelV4(decoded, _) => assert_eq!(decoded, &sample_ip),
            other => panic!("unexpected decapsulate result: {other:?}"),
        }
    }

    #[test]
    fn endpoint_ordering_respects_ip_policy_and_deprioritize() {
        let mut cfg = WarpWgConfig {
            version: 1,
            private_key: B64.encode([3u8; 32]),
            peer_public_key: B64.encode([4u8; 32]),
            ipv4: Ipv4Addr::new(172, 16, 0, 2),
            ipv6: None,
            reserved: [0, 0, 0],
            preferred_endpoint: None,
        };
        cfg.preferred_endpoint = None;
        let protector: Arc<dyn SocketProtector> = Arc::new(NoopSocketProtector);
        let v4_only = build_endpoint_candidates(&cfg, IpPolicy::Ipv4Only, &protector, None);
        assert!(v4_only.iter().all(|s| s.is_ipv4()));
        let first = v4_only[0];
        let rotated = build_endpoint_candidates(&cfg, IpPolicy::Ipv4Only, &protector, Some(first));
        assert_eq!(rotated.last().copied(), Some(first));
    }
}
