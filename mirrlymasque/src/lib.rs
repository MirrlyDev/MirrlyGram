// Derived from https://github.com/GeorgeXie2333/usque-app (MIT License)
// Copyright (c) 2025 Diniboy1123
// Copyright (c) 2026 GeorgeXie2333
// Isolated MASQUE WARP local SOCKS5/HTTP proxy engine for MirrlyGram.

#![allow(non_snake_case)]

#[cfg(target_os = "android")]
mod android_runtime;
mod android_tracing;

use std::net::{IpAddr, Ipv4Addr, Ipv6Addr, SocketAddr, SocketAddrV6, TcpListener, TcpStream, UdpSocket};
use std::sync::Arc;
use std::sync::OnceLock;
use std::sync::atomic::{AtomicU64, Ordering};
use std::time::Duration;

use async_trait::async_trait;
use jni::errors::ThrowRuntimeExAndDefault;
use jni::objects::{Global, JByteArray, JClass, JLongArray, JObject, JObjectArray, JString, JValue};
use jni::sys::{jint, jlong, jstring};
use jni::{EnvUnowned, JavaVM, jni_sig, jni_str};
use serde::{Deserialize, Serialize};
use usque_core::{
    CongestionControlAlgorithm, ConsumerEntitlement, ConsumerRegistrationClient, DataPlaneMode,
    FrontendSettings, IpPolicy, OperatingMode, Profile, ProxyDnsMode, RegistrationOptions,
    TlsFingerprint, TransportPolicy, WarpIdentity, parse_manual_warp_secret,
};
use usque_transport::{
    DirectEgressLease, DirectProtocol, EndpointPinRefresher, MasqueTlsIdentity,
    PhysicalNetworkAvailability, PhysicalNetworkSnapshot, STALE_GENERATION_REASON, SocketHandle,
    SocketProtector, TransportError, refresh_endpoint_pin_over_protected_socket,
};

const FAMILY_MASK_IPV4: i32 = 1;
const FAMILY_MASK_IPV6: i32 = 2;
const FAMILY_MASK_AUTHORITATIVE: i32 = 4;

const BIND_BOUND: i32 = 0;
const BIND_STALE: i32 = 1;

#[cfg(target_os = "android")]
pub fn android_log(level: i32, tag: &str, msg: &str) {
    use std::ffi::CString;
    unsafe extern "C" {
        fn __android_log_print(
            prio: libc::c_int,
            tag: *const libc::c_char,
            fmt: *const libc::c_char,
            ...
        ) -> libc::c_int;
    }
    if let (Ok(c_tag), Ok(c_msg)) = (CString::new(tag), CString::new(msg)) {
        // SAFETY: Valid NUL-terminated C strings and standard printf format literal.
        unsafe {
            __android_log_print(
                level,
                c_tag.as_ptr(),
                b"%s\0".as_ptr().cast::<libc::c_char>(),
                c_msg.as_ptr(),
            );
        }
    }
}

#[derive(Debug, Clone, Deserialize, Default)]
#[serde(rename_all = "camelCase")]
pub struct StartConfigPayload {
    #[serde(default = "default_transport")]
    pub transport: String,
    #[serde(default = "default_fingerprint")]
    pub tls_fingerprint: String,
    #[serde(default = "default_cc")]
    pub congestion_control: String,
    #[serde(default = "default_ip_policy")]
    pub ip_policy: String,
    #[serde(default = "default_mtu")]
    pub mtu: u16,
    #[serde(default)]
    pub socks_port: u16,
    #[serde(default)]
    pub http_port: u16,
    #[serde(default)]
    pub sni: Option<String>,
}

fn default_transport() -> String {
    "auto".to_owned()
}
fn default_fingerprint() -> String {
    "chrome155".to_owned()
}
fn default_cc() -> String {
    "cubic".to_owned()
}
fn default_ip_policy() -> String {
    "auto".to_owned()
}
fn default_mtu() -> u16 {
    1280
}

const PREFERRED_PROXY_PORT_BASE: u16 = 10890;
const PREFERRED_PROXY_PORT_END: u16 = 11290;
const PREFERRED_REG_PORT_BASE: u16 = 11300;
const PREFERRED_REG_PORT_END: u16 = 11490;
const RESERVED_CONFLICTING_PORTS: &[u16] = &[
    1080, 1443, 1444, 2080, 2081, 2334, 3066, 3067, 7890, 7891, 8085, 8118, 9050, 10808, 10809,
    10888, 10889,
];

fn is_loopback_port_available(port: u16, exclude: &[u16]) -> bool {
    if port == 0 || exclude.contains(&port) || RESERVED_CONFLICTING_PORTS.contains(&port) {
        return false;
    }
    let v4_addr = SocketAddr::new(IpAddr::V4(Ipv4Addr::LOCALHOST), port);
    if TcpStream::connect_timeout(&v4_addr, Duration::from_millis(15)).is_ok() {
        return false;
    }
    let v6_addr = SocketAddr::new(IpAddr::V6(Ipv6Addr::LOCALHOST), port);
    if TcpStream::connect_timeout(&v6_addr, Duration::from_millis(10)).is_ok() {
        return false;
    }
    let Ok(tcp_probe) = TcpListener::bind(v4_addr) else {
        return false;
    };
    let udp_ok = UdpSocket::bind(v4_addr).is_ok();
    drop(tcp_probe);
    udp_ok
}

fn pick_free_loopback_port(
    preferred_start: u16,
    range_start: u16,
    range_end: u16,
    exclude: &[u16],
) -> Result<u16, String> {
    let start = preferred_start.clamp(range_start, range_end);
    for port in start..=range_end {
        if is_loopback_port_available(port, exclude) {
            return Ok(port);
        }
    }
    for port in range_start..start {
        if is_loopback_port_available(port, exclude) {
            return Ok(port);
        }
    }
    for _ in 0..32 {
        let listener =
            TcpListener::bind(SocketAddr::new(IpAddr::V4(Ipv4Addr::LOCALHOST), 0))
                .map_err(|e| format!("failed to allocate ephemeral loopback port: {e}"))?;
        let port = listener
            .local_addr()
            .map_err(|e| format!("failed to read ephemeral loopback port: {e}"))?
            .port();
        drop(listener);
        if is_loopback_port_available(port, exclude) {
            return Ok(port);
        }
    }
    Err("failed to allocate free loopback port".to_owned())
}

pub(crate) fn resolve_auto_proxy_ports(
    requested_socks: u16,
    requested_http: u16,
    extra_exclude: &[u16],
) -> Result<(u16, u16), String> {
    let mut socks_exclude = extra_exclude.to_vec();
    if requested_http > 0 {
        socks_exclude.push(requested_http);
    }
    let socks_port = if requested_socks == 0 {
        pick_free_loopback_port(
            PREFERRED_PROXY_PORT_BASE + 1,
            PREFERRED_PROXY_PORT_BASE,
            PREFERRED_PROXY_PORT_END,
            &socks_exclude,
        )?
    } else {
        requested_socks
    };

    let mut http_exclude = extra_exclude.to_vec();
    http_exclude.push(socks_port);
    let http_port = if requested_http == 0 {
        pick_free_loopback_port(
            PREFERRED_PROXY_PORT_BASE,
            PREFERRED_PROXY_PORT_BASE,
            PREFERRED_PROXY_PORT_END,
            &http_exclude,
        )?
    } else {
        requested_http
    };
    Ok((socks_port, http_port))
}

pub(crate) fn pick_reg_loopback_port(exclude: &[u16]) -> Result<u16, String> {
    pick_free_loopback_port(
        PREFERRED_REG_PORT_BASE,
        PREFERRED_REG_PORT_BASE,
        PREFERRED_REG_PORT_END,
        exclude,
    )
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum DesiredTransport {
    Auto,
    Wireguard,
    Http3,
    Http2,
}

impl StartConfigPayload {
    pub fn desired_transport(&self) -> Result<DesiredTransport, String> {
        match self.transport.as_str() {
            "auto" | "" => Ok(DesiredTransport::Auto),
            "wireguard" | "wg" => Ok(DesiredTransport::Wireguard),
            "http3" => Ok(DesiredTransport::Http3),
            "http2" => Ok(DesiredTransport::Http2),
            other => Err(format!("invalid transport policy: {other}")),
        }
    }

    pub fn to_core_profile(&self) -> Result<Profile, String> {
        let mut profile = Profile::default();
        profile.data_plane = DataPlaneMode::ConnectIp;
        profile.frontends = FrontendSettings {
            tunnel: false,
            socks5: true,
            http: true,
        };
        profile.mode = OperatingMode::Socks5;
        profile.transport = match self.transport.as_str() {
            "http3" => TransportPolicy::Http3,
            "http2" => TransportPolicy::Http2,
            "wireguard" | "wg" | "auto" | "" => TransportPolicy::Auto,
            other => return Err(format!("invalid transport policy: {other}")),
        };
        profile.tls_fingerprint = match self.tls_fingerprint.as_str() {
            "chrome155" | "chrome" | "" => TlsFingerprint::Chrome155,
            "native" | "default" | "standard" => TlsFingerprint::Default,
            other => return Err(format!("invalid tls fingerprint: {other}")),
        };
        profile.congestion_control = match self.congestion_control.as_str() {
            "cubic" | "" => CongestionControlAlgorithm::Cubic,
            "bbr" | "bbr2" => CongestionControlAlgorithm::Bbr,
            "bbr3" => CongestionControlAlgorithm::Bbr3,
            "reno" => CongestionControlAlgorithm::Reno,
            other => return Err(format!("invalid congestion control: {other}")),
        };
        profile.ip_policy = match self.ip_policy.as_str() {
            "auto" | "" => IpPolicy::Auto,
            "prefer_ipv4" | "preferIpv4" => IpPolicy::PreferIpv4,
            "prefer_ipv6" | "preferIpv6" => IpPolicy::PreferIpv6,
            "ipv4_only" | "ipv4Only" => IpPolicy::Ipv4Only,
            "ipv6_only" | "ipv6Only" => IpPolicy::Ipv6Only,
            other => return Err(format!("invalid ip policy: {other}")),
        };
        profile.mtu = self.mtu.clamp(1280, 9000);
        profile.allow_lan = false;
        let (socks_port, http_port) =
            resolve_auto_proxy_ports(self.socks_port, self.http_port, &[])?;
        profile.proxy.socks5_listeners =
            vec![SocketAddr::new(IpAddr::V4(Ipv4Addr::LOCALHOST), socks_port)];
        profile.proxy.http_listeners =
            vec![SocketAddr::new(IpAddr::V4(Ipv4Addr::LOCALHOST), http_port)];
        profile.proxy.system_proxy = false;
        profile.proxy.dns_mode = ProxyDnsMode::Remote;
        profile.proxy.udp_idle_timeout_seconds = 120;
        if let Some(sni) = self
            .sni
            .as_ref()
            .map(|s| s.trim())
            .filter(|s| !s.is_empty())
        {
            profile.endpoint.sni = sni.to_owned();
        }
        profile.canonicalize_mode();
        profile.validate().map_err(|e| e.to_string())?;
        Ok(profile)
    }
}

#[derive(Serialize)]
#[serde(rename_all = "camelCase")]
struct IdentityOperationResponse {
    ok: bool,
    valid: bool,
    has_private_key: bool,
    identity_json: Option<String>,
    device_id: Option<String>,
    ipv4: Option<String>,
    ipv6: Option<String>,
    entitlement: Option<String>,
    account_type: Option<String>,
    has_license: bool,
    error: Option<String>,
}

impl IdentityOperationResponse {
    fn from_identity(identity: &WarpIdentity, account_type: Option<String>) -> Self {
        let entitlement_str = match identity.entitlement() {
            Some(ConsumerEntitlement::WarpPlus) => "warp_plus",
            _ => "free",
        };
        let portable = identity.to_portable_secret_json().ok().map(|z| (*z).clone());
        let is_valid = portable.is_some();
        Self {
            ok: is_valid,
            valid: is_valid,
            has_private_key: is_valid,
            identity_json: portable,
            device_id: Some(identity.device_id().to_owned()),
            ipv4: Some(identity.assigned_ipv4.to_string()),
            ipv6: Some(identity.assigned_ipv6.to_string()),
            entitlement: Some(entitlement_str.to_owned()),
            account_type,
            has_license: identity.license().is_some_and(|l| !l.trim().is_empty()),
            error: None,
        }
    }

    fn err(msg: impl Into<String>) -> Self {
        Self {
            ok: false,
            valid: false,
            has_private_key: false,
            identity_json: None,
            device_id: None,
            ipv4: None,
            ipv6: None,
            entitlement: None,
            account_type: None,
            has_license: false,
            error: Some(msg.into()),
        }
    }

    fn to_json_string(&self) -> String {
        serde_json::to_string(self)
            .unwrap_or_else(|_| r#"{"ok":false,"valid":false,"hasPrivateKey":false,"error":"json serialization failed"}"#.to_owned())
    }
}

pub struct AndroidSocketProtector {
    java_vm: JavaVM,
    callback: Global<JObject<'static>>,
    generation: AtomicU64,
    physical_watch: OnceLock<tokio::sync::watch::Sender<PhysicalNetworkSnapshot>>,
}

impl AndroidSocketProtector {
    pub fn update_generation(&self, next: u64) {
        self.generation.fetch_max(next, Ordering::AcqRel);
        self.refresh_recovery_network();
    }

    pub fn refresh_network_generation(&self) -> u64 {
        let queried = self
            .java_vm
            .attach_current_thread(|env| -> jni::errors::Result<i64> {
                env.call_method(
                    &self.callback,
                    jni_str!("getUnderlyingNetworkGeneration"),
                    jni_sig!("()J"),
                    &[],
                )
                .and_then(|v| v.j())
            })
            .unwrap_or(0);
        let valid_gen = u64::try_from(queried.max(0)).unwrap_or(0);
        let updated = self.generation.fetch_max(valid_gen, Ordering::AcqRel).max(valid_gen);
        self.refresh_recovery_network();
        updated
    }

    pub fn load_wg_identity(&self) -> Option<Vec<u8>> {
        self.java_vm
            .attach_current_thread(|env| -> jni::errors::Result<Option<Vec<u8>>> {
                let res = env
                    .call_method(
                        &self.callback,
                        jni_str!("loadWgIdentityJson"),
                        jni_sig!("()[B"),
                        &[],
                    )?
                    .l()?;
                if res.is_null() {
                    return Ok(None);
                }
                let arr = env.cast_local::<JByteArray>(res)?;
                let bytes = env.convert_byte_array(&arr)?;
                if bytes.is_empty() {
                    Ok(None)
                } else {
                    Ok(Some(bytes))
                }
            })
            .ok()
            .flatten()
    }

    pub fn save_wg_identity(&self, json_bytes: &[u8]) -> bool {
        self.java_vm
            .attach_current_thread(|env| -> jni::errors::Result<bool> {
                let bytes = env.byte_array_from_slice(json_bytes)?;
                let bytes_obj = JObject::from(bytes);
                env.call_method(
                    &self.callback,
                    jni_str!("onWgIdentitySaved"),
                    jni_sig!("([B)Z"),
                    &[JValue::Object(&bytes_obj)],
                )
                .and_then(|v| v.z())
            })
            .unwrap_or(false)
    }

    fn refresh_recovery_network(&self) {
        let Some(sender) = self.physical_watch.get() else {
            return;
        };
        let fields = self
            .java_vm
            .attach_current_thread(|env| -> jni::errors::Result<[i64; 3]> {
                let array = env
                    .call_method(
                        &self.callback,
                        jni_str!("getUnderlyingRecoverySnapshot"),
                        jni_sig!("()[J"),
                        &[],
                    )?
                    .l()?;
                let array = env.cast_local::<JLongArray>(array)?;
                let mut fields = [-1i64; 3];
                if array.len(env)? == fields.len() {
                    array.get_region(env, 0, &mut fields)?;
                }
                Ok(fields)
            })
            .ok();
        let next = decode_recovery_snapshot(fields, self.generation.load(Ordering::Acquire));
        let updated_gen = self.generation.fetch_max(next.generation, Ordering::AcqRel).max(next.generation);
        sender.send_if_modified(|current| {
            if next.generation < updated_gen || next.generation < current.generation || *current == next {
                false
            } else {
                *current = next;
                true
            }
        });
    }

    fn bind_fd(&self, fd: i32, expected_gen: i64) -> i32 {
        self.java_vm
            .attach_current_thread(|env| -> jni::errors::Result<i32> {
                env.call_method(
                    &self.callback,
                    jni_str!("bindSocketToUnderlyingGeneration"),
                    jni_sig!("(IJZ)I"),
                    &[
                        JValue::Int(fd),
                        JValue::Long(expected_gen),
                        JValue::Bool(false),
                    ],
                )
                .and_then(|v| v.i())
            })
            .unwrap_or(BIND_BOUND)
    }

    fn family_mask(&self) -> Option<i32> {
        self.java_vm
            .attach_current_thread(|env| -> jni::errors::Result<i32> {
                env.call_method(
                    &self.callback,
                    jni_str!("getUnderlyingFamilyMask"),
                    jni_sig!("()I"),
                    &[],
                )
                .and_then(|v| v.i())
            })
            .ok()
    }

    fn bind_socket_for_generation(&self, fd: i32, mut expected_gen: u64) -> Result<(), String> {
        let mut status = self.bind_fd(fd, i64::try_from(expected_gen).unwrap_or(0));
        if status == BIND_STALE {
            expected_gen = self.refresh_network_generation();
            status = self.bind_fd(fd, i64::try_from(expected_gen).unwrap_or(0));
        }
        match status {
            BIND_BOUND => Ok(()),
            BIND_STALE => {
                tracing::warn!(fd, expected_gen, "AndroidSocketProtector bind returned STALE after refresh");
                Err(STALE_GENERATION_REASON.to_owned())
            }
            _ => {
                tracing::warn!(fd, expected_gen, status, "AndroidSocketProtector rejected underlying socket binding");
                Err("Android rejected underlying socket binding".to_owned())
            }
        }
    }
}

fn decode_recovery_snapshot(fields: Option<[i64; 3]>, generation: u64) -> PhysicalNetworkSnapshot {
    let Some([observed, known, mask]) = fields.filter(|f| f[0] >= 0 && matches!(f[1], 0 | 1) && (0..=3).contains(&f[2])) else {
        return PhysicalNetworkSnapshot {
            generation,
            availability: PhysicalNetworkAvailability::Unknown,
        };
    };
    PhysicalNetworkSnapshot {
        generation: observed as u64,
        availability: if known == 0 {
            PhysicalNetworkAvailability::Unknown
        } else if mask == 0 {
            PhysicalNetworkAvailability::Offline
        } else {
            PhysicalNetworkAvailability::Online {
                ipv4: (mask & 1) != 0,
                ipv6: (mask & 2) != 0,
            }
        },
    }
}

#[async_trait]
impl SocketProtector for AndroidSocketProtector {
    fn subscribe_physical_network(
        &self,
    ) -> Option<tokio::sync::watch::Receiver<PhysicalNetworkSnapshot>> {
        let sender = self
            .physical_watch
            .get_or_init(|| tokio::sync::watch::channel(PhysicalNetworkSnapshot::default()).0);
        self.refresh_recovery_network();
        Some(sender.subscribe())
    }

    fn protect(&self, socket: SocketHandle) -> Result<(), String> {
        let fd = i32::try_from(socket.value())
            .map_err(|_| "socket file descriptor out of range".to_owned())?;
        let expected_generation = self.generation.load(Ordering::Acquire);
        self.bind_socket_for_generation(fd, expected_generation)
    }

    async fn protect_for_target_generation(
        &self,
        socket: SocketHandle,
        _remote: SocketAddr,
        _protocol: DirectProtocol,
        expected_generation: u64,
    ) -> Result<DirectEgressLease, String> {
        let fd = i32::try_from(socket.value())
            .map_err(|_| "socket file descriptor out of range".to_owned())?;
        if self.generation.load(Ordering::Acquire) != expected_generation {
            return Err(STALE_GENERATION_REASON.to_owned());
        }
        self.bind_socket_for_generation(fd, expected_generation)?;
        if self.generation.load(Ordering::Acquire) != expected_generation {
            return Err(STALE_GENERATION_REASON.to_owned());
        }
        Ok(DirectEgressLease::for_generation(expected_generation))
    }

    fn endpoint_family_available(&self, endpoint: SocketAddr) -> Option<bool> {
        let mask = self.family_mask()?;
        if (mask & FAMILY_MASK_AUTHORITATIVE) == 0 {
            return None;
        }
        if endpoint.is_ipv4() {
            Some((mask & FAMILY_MASK_IPV4) != 0)
        } else {
            Some((mask & FAMILY_MASK_IPV6) != 0)
        }
    }

    fn network_generation(&self) -> Option<u64> {
        Some(self.generation.load(Ordering::Acquire))
    }

    fn physical_dns_servers(&self) -> Vec<SocketAddr> {
        let values = self
            .java_vm
            .attach_current_thread(|env| -> jni::errors::Result<Vec<String>> {
                let servers = env
                    .call_method(
                        &self.callback,
                        jni_str!("getUnderlyingDnsServers"),
                        jni_sig!("()[Ljava/lang/String;"),
                        &[],
                    )?
                    .l()?;
                if servers.is_null() {
                    return Ok(Vec::new());
                }
                let servers = env.cast_local::<JObjectArray<JString<'static>>>(servers)?;
                let len = servers.len(env)?;
                let mut out = Vec::with_capacity(len);
                for idx in 0..len {
                    let elem = servers.get_element(env, idx)?;
                    if !elem.is_null() {
                        out.push(elem.try_to_string(env)?);
                    }
                }
                Ok(out)
            })
            .unwrap_or_default();

        let mut servers = values
            .into_iter()
            .filter_map(|value| {
                let (host, scope_opt) = match value.split_once('|') {
                    Some((h, s)) => (h, Some(s)),
                    None => (value.as_str(), None),
                };
                let ip = host.trim().parse::<IpAddr>().ok()?;
                if ip.is_unspecified() || ip.is_multicast() {
                    return None;
                }
                match ip {
                    IpAddr::V4(ip) => Some(SocketAddr::new(ip.into(), 53)),
                    IpAddr::V6(ip) => {
                        let scope_id = match scope_opt {
                            Some(s) if !s.is_empty() => s.parse::<u32>().ok()?,
                            _ => 0,
                        };
                        Some(SocketAddr::V6(SocketAddrV6::new(ip, 53, 0, scope_id)))
                    }
                }
            })
            .collect::<Vec<_>>();
        servers.sort();
        servers.dedup();
        servers.truncate(8);
        servers
    }

    fn resolve(&self, host: &str, port: u16) -> Result<Vec<SocketAddr>, String> {
        let ips = self
            .java_vm
            .attach_current_thread(|env| -> jni::errors::Result<Vec<String>> {
                let host_obj = env.new_string(host)?;
                let res = env
                    .call_method(
                        &self.callback,
                        jni_str!("resolveUnderlyingHost"),
                        jni_sig!("(Ljava/lang/String;)[Ljava/lang/String;"),
                        &[JValue::Object(&host_obj)],
                    )?
                    .l()?;
                if res.is_null() {
                    return Ok(Vec::new());
                }
                let arr = env.cast_local::<JObjectArray<JString<'static>>>(res)?;
                let len = arr.len(env)?;
                let mut out = Vec::with_capacity(len);
                for idx in 0..len {
                    let elem = arr.get_element(env, idx)?;
                    if !elem.is_null() {
                        out.push(elem.try_to_string(env)?);
                    }
                }
                Ok(out)
            })
            .map_err(|e| format!("resolveUnderlyingHost JNI error: {e}"))?;

        let addrs: Vec<SocketAddr> = ips
            .into_iter()
            .filter_map(|ip_str| {
                ip_str
                    .split('%')
                    .next()
                    .unwrap_or_default()
                    .parse::<IpAddr>()
                    .ok()
            })
            .filter(|ip| !ip.is_unspecified() && !ip.is_multicast())
            .map(|ip| SocketAddr::new(ip, port))
            .collect();
        if addrs.is_empty() {
            Err(format!("DNS resolution returned no addresses for {host}"))
        } else {
            Ok(addrs)
        }
    }
}

pub struct AndroidEndpointPinRefresher {
    identity: tokio::sync::Mutex<WarpIdentity>,
    protector: Arc<AndroidSocketProtector>,
}

impl AndroidEndpointPinRefresher {
    fn persist(&self, identity: &WarpIdentity) -> Result<(), TransportError> {
        let portable = identity
            .to_portable_secret_json()
            .map_err(|e| TransportError::EndpointPinRefresh(e.to_string()))?;
        let ok = self
            .protector
            .java_vm
            .attach_current_thread(|env| -> jni::errors::Result<bool> {
                let bytes = env.byte_array_from_slice(portable.as_bytes())?;
                let bytes_obj = JObject::from(bytes);
                env.call_method(
                    &self.protector.callback,
                    jni_str!("onIdentityRefreshed"),
                    jni_sig!("([B)Z"),
                    &[JValue::Object(&bytes_obj)],
                )
                .and_then(|v| v.z())
            })
            .map_err(|e| TransportError::EndpointPinRefresh(e.to_string()))?;
        if ok {
            Ok(())
        } else {
            Err(TransportError::EndpointPinRefresh(
                "Android Keystore declined refreshed MASQUE identity".to_owned(),
            ))
        }
    }
}

#[async_trait]
impl EndpointPinRefresher for AndroidEndpointPinRefresher {
    async fn refresh(
        &self,
        protector: Arc<dyn SocketProtector>,
    ) -> Result<MasqueTlsIdentity, TransportError> {
        let mut guard = self.identity.lock().await;
        let refresh = refresh_endpoint_pin_over_protected_socket(&guard, None, protector).await?;
        let prev_pin = guard.endpoint_pin.clone();
        let prev_v4 = guard.assigned_ipv4;
        let prev_v6 = guard.assigned_ipv6;
        guard.endpoint_pin = refresh.endpoint_pin;
        guard.assigned_ipv4 = refresh.assigned_ipv4;
        guard.assigned_ipv6 = refresh.assigned_ipv6;
        let tls = match MasqueTlsIdentity::from_warp_identity(&guard) {
            Ok(t) => t,
            Err(err) => {
                guard.endpoint_pin = prev_pin;
                guard.assigned_ipv4 = prev_v4;
                guard.assigned_ipv6 = prev_v6;
                return Err(err);
            }
        };
        if let Err(err) = self.persist(&guard) {
            guard.endpoint_pin = prev_pin;
            guard.assigned_ipv4 = prev_v4;
            guard.assigned_ipv6 = prev_v6;
            return Err(err);
        }
        Ok(tls)
    }
}

fn block_on_oneshot<F, T>(future: F) -> Result<T, String>
where
    F: std::future::Future<Output = T>,
{
    let rt = tokio::runtime::Builder::new_current_thread()
        .enable_all()
        .build()
        .map_err(|e| format!("failed to build Tokio registration runtime: {e}"))?;
    Ok(rt.block_on(future))
}

fn emit_registration_progress(
    vm: &JavaVM,
    progress_cb: Option<&Global<JObject<'static>>>,
    percent: i32,
    stage: &str,
) {
    let Some(cb) = progress_cb else {
        return;
    };
    let _ = vm.attach_current_thread(|env| -> jni::errors::Result<()> {
        let stage_str = env.new_string(stage)?;
        let stage_obj = JObject::from(stage_str);
        env.call_method(
            cb,
            jni_str!("onProgress"),
            jni_sig!("(ILjava/lang/String;)V"),
            &[JValue::Int(percent), JValue::Object(&stage_obj)],
        )?;
        Ok(())
    });
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_org_telegram_messenger_mirrly_masque_MasqueNativeEngine_nativeRegisterFree<
    'local,
>(
    mut env: EnvUnowned<'local>,
    _class: JClass<'local>,
    device_name: JString<'local>,
    locale: JString<'local>,
    progress_callback: JObject<'local>,
) -> jstring {
    env.with_env(|env| -> jni::errors::Result<jstring> {
        let name = if device_name.is_null() {
            "MirrlyGram-Android".to_owned()
        } else {
            device_name.try_to_string(env)?
        };
        let loc = if locale.is_null() {
            "en_US".to_owned()
        } else {
            let parsed = locale.try_to_string(env)?;
            let trimmed = parsed.trim();
            if trimmed.is_empty() {
                "en_US".to_owned()
            } else {
                trimmed.replace('-', "_")
            }
        };
        let vm = Arc::new(env.get_java_vm()?);
        let cb_global = (!progress_callback.is_null())
            .then(|| env.new_global_ref(&progress_callback))
            .transpose()?;
        emit_registration_progress(&vm, cb_global.as_ref(), 10, "preparing");

        let vm_for_task = Arc::clone(&vm);
        let result = block_on_oneshot(async move {
            let client = ConsumerRegistrationClient::new().map_err(|e| e.to_string())?;
            let opts = RegistrationOptions {
                terms_accepted: true,
                model: "Android".to_owned(),
                device_name: Some(name),
                locale: loc,
            };
            client
                .register_with_progress(&opts, |pct, stage| {
                    emit_registration_progress(
                        &vm_for_task,
                        cb_global.as_ref(),
                        i32::from(pct),
                        stage,
                    );
                })
                .await
                .map_err(|e| e.to_string())
        });
        let resp = match result {
            Ok(Ok(id)) => IdentityOperationResponse::from_identity(&id, Some("free".to_owned())),
            Ok(Err(err)) | Err(err) => IdentityOperationResponse::err(err),
        };
        Ok(env.new_string(resp.to_json_string())?.into_raw())
    })
    .resolve::<ThrowRuntimeExAndDefault>()
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_org_telegram_messenger_mirrly_masque_MasqueNativeEngine_nativeInspectIdentity<
    'local,
>(
    mut env: EnvUnowned<'local>,
    _class: JClass<'local>,
    identity_json: JString<'local>,
) -> jstring {
    env.with_env(|env| -> jni::errors::Result<jstring> {
        let id_str = identity_json.try_to_string(env)?;
        let resp = match parse_manual_warp_secret(&id_str) {
            Ok(id) => IdentityOperationResponse::from_identity(&id, None),
            Err(e) => IdentityOperationResponse::err(e.to_string()),
        };
        Ok(env.new_string(resp.to_json_string())?.into_raw())
    })
    .resolve::<ThrowRuntimeExAndDefault>()
}

#[cfg(target_os = "android")]
#[unsafe(no_mangle)]
pub extern "system" fn Java_org_telegram_messenger_mirrly_masque_MasqueNativeEngine_nativeStartProxy<
    'local,
>(
    mut env: EnvUnowned<'local>,
    _class: JClass<'local>,
    identity_json: JString<'local>,
    config_json: JString<'local>,
    service_callback: JObject<'local>,
) -> jint {
    android_tracing::init();
    env.with_env(|env| -> jni::errors::Result<jint> {
        let id_str = identity_json.try_to_string(env)?;
        let cfg_str = if config_json.is_null() {
            String::new()
        } else {
            config_json.try_to_string(env)?
        };
        let identity = match parse_manual_warp_secret(&id_str) {
            Ok(id) => id,
            Err(_) => return Ok(android_runtime::START_INVALID_IDENTITY),
        };
        let identity_for_refresher = match parse_manual_warp_secret(&id_str) {
            Ok(id) => id,
            Err(_) => return Ok(android_runtime::START_INVALID_IDENTITY),
        };
        let payload: StartConfigPayload = if cfg_str.trim().is_empty() {
            StartConfigPayload::default()
        } else {
            match serde_json::from_str(&cfg_str) {
                Ok(p) => p,
                Err(_) => return Ok(android_runtime::START_INVALID_CONFIG),
            }
        };
        let desired_transport = match payload.desired_transport() {
            Ok(t) => t,
            Err(_) => return Ok(android_runtime::START_INVALID_CONFIG),
        };
        let profile = match payload.to_core_profile() {
            Ok(p) => p,
            Err(_) => return Ok(android_runtime::START_INVALID_CONFIG),
        };
        let vm = env.get_java_vm()?;
        let global_cb = env.new_global_ref(service_callback)?;
        let initial_gen = env
            .call_method(
                &global_cb,
                jni_str!("getUnderlyingNetworkGeneration"),
                jni_sig!("()J"),
                &[],
            )
            .and_then(|v| v.j())
            .unwrap_or(0);
        let protector = Arc::new(AndroidSocketProtector {
            java_vm: vm,
            callback: global_cb,
            generation: AtomicU64::new(u64::try_from(initial_gen.max(0)).unwrap_or(0)),
            physical_watch: OnceLock::new(),
        });
        let pin_refresher: Arc<dyn EndpointPinRefresher> = Arc::new(AndroidEndpointPinRefresher {
            identity: tokio::sync::Mutex::new(identity_for_refresher),
            protector: Arc::clone(&protector),
        });
        Ok(android_runtime::start_proxy(
            identity,
            profile,
            desired_transport,
            (payload.socks_port == 0, payload.http_port == 0),
            protector,
            pin_refresher,
        ))
    })
    .resolve::<ThrowRuntimeExAndDefault>()
}

#[cfg(target_os = "android")]
#[unsafe(no_mangle)]
pub extern "system" fn Java_org_telegram_messenger_mirrly_masque_MasqueNativeEngine_nativeStopProxy<
    'local,
>(
    mut _env: EnvUnowned<'local>,
    _class: JClass<'local>,
) {
    android_runtime::stop_proxy();
}

#[cfg(target_os = "android")]
#[unsafe(no_mangle)]
pub extern "system" fn Java_org_telegram_messenger_mirrly_masque_MasqueNativeEngine_nativeNotifyNetworkChanged<
    'local,
>(
    mut _env: EnvUnowned<'local>,
    _class: JClass<'local>,
    generation: jlong,
) {
    if let Ok(gen_u64) = u64::try_from(generation.max(0)) {
        android_runtime::notify_network_changed(gen_u64);
    }
}

#[cfg(target_os = "android")]
#[unsafe(no_mangle)]
pub extern "system" fn Java_org_telegram_messenger_mirrly_masque_MasqueNativeEngine_nativeWakeRecovery<
    'local,
>(
    mut _env: EnvUnowned<'local>,
    _class: JClass<'local>,
) {
    android_runtime::wake_recovery();
}

#[cfg(target_os = "android")]
#[unsafe(no_mangle)]
pub extern "system" fn Java_org_telegram_messenger_mirrly_masque_MasqueNativeEngine_nativeGetStatusJson<
    'local,
>(
    mut env: EnvUnowned<'local>,
    _class: JClass<'local>,
) -> jstring {
    env.with_env(|env| -> jni::errors::Result<jstring> {
        let json = android_runtime::current_status_json();
        Ok(env.new_string(json)?.into_raw())
    })
    .resolve::<ThrowRuntimeExAndDefault>()
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn start_config_defaults_produce_valid_connect_ip_proxy_profile() {
        let payload = StartConfigPayload::default();
        let profile = payload.to_core_profile().expect("default profile valid");
        assert_eq!(profile.data_plane, DataPlaneMode::ConnectIp);
        assert!(!profile.frontends.tunnel);
        assert!(profile.frontends.socks5);
        assert!(profile.frontends.http);
        assert_eq!(profile.mode, OperatingMode::Socks5);
        assert_eq!(profile.congestion_control, CongestionControlAlgorithm::Cubic);
        assert_eq!(profile.mtu, 1280);
        assert_eq!(profile.tls_fingerprint, TlsFingerprint::Chrome155);
        assert_eq!(profile.proxy.dns_mode, ProxyDnsMode::Remote);
        assert_eq!(profile.proxy.udp_idle_timeout_seconds, 120);
        assert!(!profile.allow_lan);
        let socks_addr = profile.proxy.socks5_listeners.first().copied().expect("socks listener");
        let http_addr = profile.proxy.http_listeners.first().copied().expect("http listener");
        assert!(socks_addr.ip().is_loopback());
        assert!(http_addr.ip().is_loopback());
        assert!(socks_addr.port() > 0);
        assert!(http_addr.port() > 0);
        assert_ne!(socks_addr.port(), http_addr.port());
    }

    #[test]
    fn start_config_parses_all_variants() {
        let json = r#"{
            "transport": "http2",
            "tlsFingerprint": "native",
            "congestionControl": "cubic",
            "ipPolicy": "prefer_ipv4",
            "mtu": 1400,
            "socksPort": 10850
        }"#;
        let payload: StartConfigPayload = serde_json::from_str(json).expect("valid json");
        let profile = payload.to_core_profile().expect("valid profile");
        assert_eq!(profile.transport, TransportPolicy::Http2);
        assert_eq!(profile.tls_fingerprint, TlsFingerprint::Default);
        assert_eq!(profile.congestion_control, CongestionControlAlgorithm::Cubic);
        assert_eq!(profile.ip_policy, IpPolicy::PreferIpv4);
        assert_eq!(profile.mtu, 1400);
        assert_eq!(
            profile.proxy.socks5_listeners,
            vec![SocketAddr::new(IpAddr::V4(Ipv4Addr::LOCALHOST), 10850)]
        );
    }

    #[test]
    fn start_config_parses_wireguard_and_rejects_invalid_values() {
        let wg_payload = StartConfigPayload {
            transport: "wireguard".to_owned(),
            ..StartConfigPayload::default()
        };
        assert_eq!(wg_payload.desired_transport(), Ok(DesiredTransport::Wireguard));
        assert!(wg_payload.to_core_profile().is_ok());

        let invalid_payload = StartConfigPayload {
            transport: "quic_unknown".to_owned(),
            ..StartConfigPayload::default()
        };
        assert!(invalid_payload.desired_transport().is_err());
        assert!(invalid_payload.to_core_profile().is_err());
    }

    #[test]
    fn smart_auto_port_skips_occupied_tcp_and_udp_ports() {
        // Reserve a clean sub-range using extra_exclude and real bound listeners.
        let occupied_tcp = TcpListener::bind((Ipv4Addr::LOCALHOST, 0)).expect("bind tcp");
        let busy_tcp_port = occupied_tcp.local_addr().unwrap().port();
        assert!(!is_loopback_port_available(busy_tcp_port, &[]));

        let occupied_udp = UdpSocket::bind((Ipv4Addr::LOCALHOST, 0)).expect("bind udp");
        let busy_udp_port = occupied_udp.local_addr().unwrap().port();
        assert!(!is_loopback_port_available(busy_udp_port, &[]));

        // Reserved app/VPN ports are never selected.
        assert!(!is_loopback_port_available(10889, &[]));
        assert!(!is_loopback_port_available(10808, &[]));

        // When default preferred ports (10890, 10891) are excluded, resolver advances cleanly.
        let (socks, http) = resolve_auto_proxy_ports(0, 0, &[10890, 10891]).expect("ports");
        assert_ne!(socks, http);
        assert_ne!(socks, 10890);
        assert_ne!(socks, 10891);
        assert_ne!(http, 10890);
        assert_ne!(http, 10891);
        assert!(socks >= PREFERRED_PROXY_PORT_BASE && socks <= PREFERRED_PROXY_PORT_END);
        assert!(http >= PREFERRED_PROXY_PORT_BASE && http <= PREFERRED_PROXY_PORT_END);

        // If the selected port is actively held by a TCP listener, another call skips it.
        if let Ok(held) = TcpListener::bind((Ipv4Addr::LOCALHOST, socks)) {
            let (next_socks, next_http) =
                resolve_auto_proxy_ports(0, 0, &[10890, 10891]).expect("re-pick");
            assert_ne!(next_socks, socks);
            assert_ne!(next_http, socks);
            drop(held);
        }
    }
}
