use std::sync::atomic::{AtomicU64, Ordering};
use std::sync::{Arc, Mutex, OnceLock};
use std::time::Duration;

use serde::Serialize;
use tokio::time::{MissedTickBehavior, interval};
use tokio_util::sync::CancellationToken;
use usque_core::{AddressFamily, Profile, Transport, WarpIdentity};
use usque_transport::{
    EndpointPinRefresher, MasqueRuntime, MasqueTlsIdentity, RuntimeHealth, SocketProtector,
    TransportError,
};

use crate::{AndroidSocketProtector, DesiredTransport};

pub const START_OK: i32 = 0;
pub const START_ALREADY_RUNNING: i32 = 1;
pub const START_INVALID_IDENTITY: i32 = 2;
pub const START_INVALID_CONFIG: i32 = 3;
pub const START_TRANSPORT_FAILURE: i32 = 5;
pub const START_PLATFORM_FAILURE: i32 = 6;

const START_WAIT_TIMEOUT: Duration = Duration::from_secs(20);
const STATUS_POLL_INTERVAL: Duration = Duration::from_millis(2000);
const WORKER_STACK_BYTES: usize = 8 * 1024 * 1024;

#[derive(Debug, Clone, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct EngineStatusSnapshot {
    pub phase: String,
    pub transport: Option<String>,
    pub endpoint_family: Option<String>,
    pub ipv4_available: bool,
    pub ipv6_available: bool,
    pub socks_port: u16,
    pub http_port: u16,
    pub tx_bytes: u64,
    pub rx_bytes: u64,
    pub reconnect_count: u32,
    pub error_code: Option<String>,
    pub error_message: Option<String>,
}

impl EngineStatusSnapshot {
    pub fn disconnected() -> Self {
        Self {
            phase: "disconnected".to_owned(),
            transport: None,
            endpoint_family: None,
            ipv4_available: false,
            ipv6_available: false,
            socks_port: 0,
            http_port: 0,
            tx_bytes: 0,
            rx_bytes: 0,
            reconnect_count: 0,
            error_code: None,
            error_message: None,
        }
    }

    pub fn connecting(profile: &Profile, desired: DesiredTransport) -> Self {
        let mut s = Self::disconnected();
        s.phase = match desired {
            DesiredTransport::Auto | DesiredTransport::Wireguard => "connecting_wg".to_owned(),
            DesiredTransport::Http2 => "connecting_h2".to_owned(),
            DesiredTransport::Http3 => match profile.transport {
                usque_core::TransportPolicy::Http2 => "connecting_h2".to_owned(),
                _ => "connecting_h3".to_owned(),
            },
        };
        s
    }

    pub fn set_error(&mut self, code: &str, message: impl Into<String>) {
        self.phase = "error".to_owned();
        self.socks_port = 0;
        self.http_port = 0;
        self.error_code = Some(code.to_owned());
        self.error_message = Some(message.into());
    }
}

#[derive(Debug)]
enum RuntimeCommand {
    WakeRecovery,
}

struct EngineHandle {
    session_id: u64,
    cancellation: CancellationToken,
    commands: tokio::sync::mpsc::UnboundedSender<RuntimeCommand>,
    protector: Arc<AndroidSocketProtector>,
    status: Arc<Mutex<EngineStatusSnapshot>>,
    thread: Option<std::thread::JoinHandle<()>>,
}

static ENGINE: OnceLock<Mutex<Option<EngineHandle>>> = OnceLock::new();
static LAST_ERROR: OnceLock<Mutex<Option<EngineStatusSnapshot>>> = OnceLock::new();
static NEXT_SESSION_ID: AtomicU64 = AtomicU64::new(1);

struct WorkerSlotGuard {
    session_id: u64,
}

impl Drop for WorkerSlotGuard {
    fn drop(&mut self) {
        let stale_handle = engine_slot().lock().ok().and_then(|mut slot| {
            if slot.as_ref().is_some_and(|h| h.session_id == self.session_id) {
                slot.take()
            } else {
                None
            }
        });
        if let Some(mut handle) = stale_handle {
            // Worker exits on its own thread; drop JoinHandle without self-joining.
            let _ = handle.thread.take();
        }
    }
}

fn engine_slot() -> &'static Mutex<Option<EngineHandle>> {
    ENGINE.get_or_init(|| Mutex::new(None))
}

fn last_error_slot() -> &'static Mutex<Option<EngineStatusSnapshot>> {
    LAST_ERROR.get_or_init(|| Mutex::new(None))
}

fn remember_terminal_snapshot(snapshot: EngineStatusSnapshot) {
    if let Ok(mut guard) = last_error_slot().lock() {
        *guard = Some(snapshot);
    }
}

fn clear_last_error() {
    if let Ok(mut guard) = last_error_slot().lock() {
        *guard = None;
    }
}

pub fn current_status_json() -> String {
    let snapshot = engine_slot()
        .lock()
        .ok()
        .and_then(|slot| {
            slot.as_ref()
                .and_then(|h| h.status.lock().ok())
                .map(|s| s.clone())
        })
        .or_else(|| last_error_slot().lock().ok().and_then(|g| g.clone()))
        .unwrap_or_else(EngineStatusSnapshot::disconnected);
    serde_json::to_string(&snapshot).unwrap_or_else(|_| r#"{"phase":"disconnected"}"#.to_owned())
}

pub fn notify_network_changed(generation: u64) {
    if let Ok(slot) = engine_slot().lock()
        && let Some(handle) = slot.as_ref()
    {
        handle.protector.update_generation(generation);
    }
}

pub fn wake_recovery() {
    if let Ok(slot) = engine_slot().lock()
        && let Some(handle) = slot.as_ref()
    {
        let _ = handle.commands.send(RuntimeCommand::WakeRecovery);
    }
}

pub fn start_proxy(
    identity: WarpIdentity,
    profile: Profile,
    desired_transport: DesiredTransport,
    auto_ports: (bool, bool),
    protector: Arc<AndroidSocketProtector>,
    pin_refresher: Arc<dyn EndpointPinRefresher>,
) -> i32 {
    clear_last_error();

    let tls_identity = match MasqueTlsIdentity::from_warp_identity(&identity) {
        Ok(id) => id,
        Err(_) => return START_INVALID_IDENTITY,
    };

    let mut slot = match engine_slot().lock() {
        Ok(s) => s,
        Err(_) => return START_PLATFORM_FAILURE,
    };
    let finished_or_cancelled = slot.as_ref().is_some_and(|h| {
        h.cancellation.is_cancelled()
            || h.thread.as_ref().is_some_and(std::thread::JoinHandle::is_finished)
            || h.status
                .lock()
                .ok()
                .is_some_and(|s| s.phase == "error" || s.phase == "disconnected")
    });
    if finished_or_cancelled {
        let stale = slot.take();
        drop(slot);
        if let Some(mut handle) = stale {
            handle.cancellation.cancel();
            if let Some(thread) = handle.thread.take() {
                let _ = thread.join();
            }
        }
        slot = match engine_slot().lock() {
            Ok(s) => s,
            Err(_) => return START_PLATFORM_FAILURE,
        };
    }
    if slot.is_some() {
        return START_ALREADY_RUNNING;
    }

    let session_id = NEXT_SESSION_ID.fetch_add(1, Ordering::Relaxed);
    protector.refresh_network_generation();
    let cancellation = CancellationToken::new();
    let status = Arc::new(Mutex::new(EngineStatusSnapshot::connecting(
        &profile,
        desired_transport,
    )));
    let (started_tx, started_rx) = std::sync::mpsc::sync_channel::<i32>(1);
    let (command_tx, command_rx) = tokio::sync::mpsc::unbounded_channel();

    let thread_cancel = cancellation.clone();
    let thread_status = Arc::clone(&status);
    let thread_protector = Arc::clone(&protector);

    let thread = match std::thread::Builder::new()
        .name("mirrly-masque-proxy".to_owned())
        .stack_size(WORKER_STACK_BYTES)
        .spawn(move || {
            let _slot_guard = WorkerSlotGuard { session_id };
            let runtime = match tokio::runtime::Builder::new_multi_thread()
                .worker_threads(2)
                .thread_stack_size(WORKER_STACK_BYTES)
                .event_interval(127)
                .global_queue_interval(61)
                .enable_all()
                .build()
            {
                Ok(rt) => rt,
                Err(err) => {
                    let mut err_snap = EngineStatusSnapshot::disconnected();
                    err_snap.set_error("TOKIO_INIT_FAILED", format!("Tokio runtime failed: {err}"));
                    if let Ok(mut g) = thread_status.lock() {
                        *g = err_snap.clone();
                    }
                    remember_terminal_snapshot(err_snap);
                    let _ = started_tx.send(START_PLATFORM_FAILURE);
                    return;
                }
            };
            runtime.block_on(run_proxy_worker(
                profile,
                desired_transport,
                auto_ports,
                tls_identity,
                thread_protector,
                pin_refresher,
                thread_cancel,
                thread_status,
                started_tx,
                command_rx,
            ));
        }) {
        Ok(t) => t,
        Err(_) => return START_PLATFORM_FAILURE,
    };

    *slot = Some(EngineHandle {
        session_id,
        cancellation: cancellation.clone(),
        commands: command_tx,
        protector,
        status: Arc::clone(&status),
        thread: Some(thread),
    });
    drop(slot);

    let start_code = match started_rx.recv_timeout(START_WAIT_TIMEOUT) {
        Ok(code) => code,
        Err(_) => {
            if let Ok(mut guard) = status.lock() {
                guard.set_error(
                    "MASQUE_START_TIMEOUT",
                    "Timed out establishing MASQUE proxy connection",
                );
                remember_terminal_snapshot(guard.clone());
            }
            START_TRANSPORT_FAILURE
        }
    };

    if start_code != START_OK {
        stop_proxy_preserving_error(true);
    }
    start_code
}

pub fn stop_proxy() {
    stop_proxy_preserving_error(false);
}

fn stop_proxy_preserving_error(keep_last_error: bool) {
    if !keep_last_error {
        clear_last_error();
    }
    let handle = match engine_slot().lock() {
        Ok(mut slot) => slot.take(),
        Err(_) => None,
    };
    if let Some(mut handle) = handle {
        handle.cancellation.cancel();
        if let Some(thread) = handle.thread.take() {
            let _ = thread.join();
        }
    }
}

async fn ensure_wg_config(
    profile: &Profile,
    tls_identity: &MasqueTlsIdentity,
    protector: &Arc<AndroidSocketProtector>,
    pin_refresher: &Arc<dyn EndpointPinRefresher>,
    cancellation: &CancellationToken,
) -> Result<usque_transport::warp_wg_tunnel::WarpWgConfig, TransportError> {
    if let Some(cached) = protector.load_wg_identity()
        && let Ok(cfg) = usque_transport::warp_wg_tunnel::WarpWgConfig::from_json_bytes(&cached)
    {
        return Ok(cfg);
    }

    let mut reg_profile = profile.clone();
    let main_socks = profile
        .proxy
        .socks5_listeners
        .first()
        .map_or(0, |a| a.port());
    let main_http = profile
        .proxy
        .http_listeners
        .first()
        .map_or(0, |a| a.port());
    let reg_socks_port = crate::pick_reg_loopback_port(&[main_socks, main_http])
        .map_err(TransportError::Socks5)?;
    let reg_http_port =
        crate::pick_reg_loopback_port(&[main_socks, main_http, reg_socks_port])
            .map_err(TransportError::HttpProxy)?;
    let localhost = std::net::IpAddr::V4(std::net::Ipv4Addr::LOCALHOST);
    reg_profile.proxy.socks5_listeners = vec![std::net::SocketAddr::new(localhost, reg_socks_port)];
    reg_profile.proxy.http_listeners = vec![std::net::SocketAddr::new(localhost, reg_http_port)];
    reg_profile.transport = usque_core::TransportPolicy::Auto;

    let protector_dyn: Arc<dyn SocketProtector> = Arc::clone(protector) as Arc<dyn SocketProtector>;
    let mut masque = MasqueRuntime::start_with_refresh(
        &reg_profile,
        tls_identity.clone(),
        protector_dyn,
        Some(Arc::clone(pin_refresher)),
    )
    .await?;

    let reg_result = usque_transport::warp_wg_tunnel::register_warp_wg(
        &masque.internal_network(),
        cancellation,
    )
    .await;
    masque.shutdown().await;

    let cfg = reg_result?;
    if let Ok(json_bytes) = cfg.to_json_bytes() {
        let _ = protector.save_wg_identity(&json_bytes);
    }
    Ok(cfg)
}

async fn start_selected_transport(
    profile: &Profile,
    desired: DesiredTransport,
    tls_identity: MasqueTlsIdentity,
    protector: Arc<AndroidSocketProtector>,
    pin_refresher: Arc<dyn EndpointPinRefresher>,
    cancellation: &CancellationToken,
    status: &Arc<Mutex<EngineStatusSnapshot>>,
) -> Result<(MasqueRuntime, bool), TransportError> {
    let protector_dyn: Arc<dyn SocketProtector> = Arc::clone(&protector) as Arc<dyn SocketProtector>;
    match desired {
        DesiredTransport::Http3 | DesiredTransport::Http2 => {
            let rt = MasqueRuntime::start_with_refresh(
                profile,
                tls_identity,
                protector_dyn,
                Some(pin_refresher),
            )
            .await?;
            Ok((rt, false))
        }
        DesiredTransport::Wireguard => {
            let wg_cfg =
                ensure_wg_config(profile, &tls_identity, &protector, &pin_refresher, cancellation)
                    .await?;
            let (rt, ep) = usque_transport::warp_wg_tunnel::start_warp_wireguard(
                profile,
                wg_cfg,
                protector_dyn,
                cancellation,
            )
            .await?;
            tracing::info!(%ep, "started WireGuard WARP SOCKS5/HTTP runtime");
            Ok((rt, true))
        }
        DesiredTransport::Auto => {
            match ensure_wg_config(profile, &tls_identity, &protector, &pin_refresher, cancellation)
                .await
            {
                Ok(wg_cfg) => {
                    match usque_transport::warp_wg_tunnel::start_warp_wireguard(
                        profile,
                        wg_cfg,
                        Arc::clone(&protector_dyn),
                        cancellation,
                    )
                    .await
                    {
                        Ok((rt, ep)) => {
                            tracing::info!(%ep, "started WireGuard WARP SOCKS5/HTTP runtime (auto)");
                            return Ok((rt, true));
                        }
                        Err(err) => {
                            if cancellation.is_cancelled() {
                                return Err(err);
                            }
                            tracing::warn!(
                                error = %err,
                                "WireGuard WARP unavailable, falling back to MASQUE"
                            );
                        }
                    }
                }
                Err(err) => {
                    if cancellation.is_cancelled() {
                        return Err(err);
                    }
                    tracing::warn!(
                        error = %err,
                        "WireGuard WARP enrollment unavailable, falling back to MASQUE"
                    );
                }
            }
            if let Ok(mut guard) = status.lock() {
                guard.phase = "connecting_h3".to_owned();
            }
            let rt = MasqueRuntime::start_with_refresh(
                profile,
                tls_identity,
                protector_dyn,
                Some(pin_refresher),
            )
            .await?;
            Ok((rt, false))
        }
    }
}

#[expect(
    clippy::too_many_arguments,
    reason = "worker receives owned startup handles without shared globals"
)]
async fn run_proxy_worker(
    mut profile: Profile,
    desired_transport: DesiredTransport,
    auto_ports: (bool, bool),
    tls_identity: MasqueTlsIdentity,
    protector: Arc<AndroidSocketProtector>,
    pin_refresher: Arc<dyn EndpointPinRefresher>,
    cancellation: CancellationToken,
    status: Arc<Mutex<EngineStatusSnapshot>>,
    started_tx: std::sync::mpsc::SyncSender<i32>,
    mut commands: tokio::sync::mpsc::UnboundedReceiver<RuntimeCommand>,
) {
    let (auto_socks, auto_http) = auto_ports;
    let init_socks = profile
        .proxy
        .socks5_listeners
        .first()
        .map_or(0, |a| a.port());
    let init_http = profile
        .proxy
        .http_listeners
        .first()
        .map_or(0, |a| a.port());
    tracing::info!(
        desired = ?desired_transport,
        transport = ?profile.transport,
        cc = ?profile.congestion_control,
        mtu = profile.mtu,
        ip_policy = ?profile.ip_policy,
        fingerprint = ?profile.tls_fingerprint,
        sni = %profile.endpoint.sni,
        socks_port = init_socks,
        http_port = init_http,
        auto_socks,
        auto_http,
        assigned_ipv4 = %tls_identity.assigned_ipv4,
        assigned_ipv6 = %tls_identity.assigned_ipv6,
        "starting WARP proxy runtime"
    );
    let mut excluded_ports: Vec<u16> = Vec::new();
    let mut started_tx = Some(started_tx);
    let mut active_desired = desired_transport;
    let mut wg_fallback_attempted = false;

    'worker: loop {
        let mut start_result: Option<Result<(MasqueRuntime, bool), TransportError>> = None;
        for attempt in 0..4usize {
            if let Ok(mut guard) = status.lock() {
                *guard = EngineStatusSnapshot::connecting(&profile, active_desired);
            }
            let attempt_res = {
                let startup = Box::pin(start_selected_transport(
                    &profile,
                    active_desired,
                    tls_identity.clone(),
                    Arc::clone(&protector),
                    Arc::clone(&pin_refresher),
                    &cancellation,
                    &status,
                ));
                tokio::pin!(startup);

                tokio::select! {
                    biased;
                    _ = cancellation.cancelled() => {
                        if let Ok((mut rt, _)) = startup.await {
                            rt.shutdown().await;
                        }
                        if let Some(tx) = started_tx.take() {
                            let _ = tx.send(START_TRANSPORT_FAILURE);
                        }
                        return;
                    }
                    res = &mut startup => res,
                }
            };

            let retry_delay = match &attempt_res {
                Ok(_) => None,
                Err(err) if attempt + 1 < 4 && matches!(err, TransportError::UnderlyingNetworkChanged) => {
                    let new_gen = protector.refresh_network_generation();
                    tracing::info!(
                        attempt = attempt + 1,
                        generation = new_gen,
                        "physical network shifted during MASQUE startup; retrying with refreshed generation"
                    );
                    Some(Duration::from_millis(120))
                }
                Err(err) if attempt + 1 < 4 && is_bind_conflict_error(err) => {
                    let cur_socks = profile.proxy.socks5_listeners.first().map_or(0, |a| a.port());
                    let cur_http = profile.proxy.http_listeners.first().map_or(0, |a| a.port());
                    if auto_socks && cur_socks > 0 && !excluded_ports.contains(&cur_socks) {
                        excluded_ports.push(cur_socks);
                    }
                    if auto_http && cur_http > 0 && !excluded_ports.contains(&cur_http) {
                        excluded_ports.push(cur_http);
                    }
                    if auto_socks || auto_http {
                        if let Ok((new_socks, new_http)) = crate::resolve_auto_proxy_ports(
                            if auto_socks { 0 } else { cur_socks },
                            if auto_http { 0 } else { cur_http },
                            &excluded_ports,
                        ) {
                            let lo = std::net::IpAddr::V4(std::net::Ipv4Addr::LOCALHOST);
                            profile.proxy.socks5_listeners =
                                vec![std::net::SocketAddr::new(lo, new_socks)];
                            profile.proxy.http_listeners =
                                vec![std::net::SocketAddr::new(lo, new_http)];
                            tracing::info!(
                                attempt = attempt + 1,
                                prev_socks = cur_socks,
                                prev_http = cur_http,
                                new_socks,
                                new_http,
                                "local listener bind conflict; re-selected free loopback ports"
                            );
                        }
                        Some(Duration::from_millis(60))
                    } else {
                        tracing::info!(
                            attempt = attempt + 1,
                            socks_port = cur_socks,
                            http_port = cur_http,
                            "fixed local port bind conflict; waiting briefly for socket release"
                        );
                        Some(Duration::from_millis(100))
                    }
                }
                Err(_) => None,
            };

            start_result = Some(attempt_res);
            let Some(delay) = retry_delay else {
                break;
            };
            tokio::select! {
                biased;
                _ = cancellation.cancelled() => {
                    if let Some(tx) = started_tx.take() {
                        let _ = tx.send(START_TRANSPORT_FAILURE);
                    }
                    return;
                }
                _ = tokio::time::sleep(delay) => {}
            }
        }

        let (mut runtime, is_wg) = match start_result.expect("startup loop ran at least once") {
            Ok(pair) => pair,
            Err(err) => {
                let code = classify_transport_error(&err);
                tracing::warn!(code, error = %err, "WARP proxy startup failed");
                let mut snap = EngineStatusSnapshot::disconnected();
                snap.set_error(code, err.to_string());
                if let Ok(mut guard) = status.lock() {
                    *guard = snap.clone();
                }
                remember_terminal_snapshot(snap);
                if let Some(tx) = started_tx.take() {
                    let _ = tx.send(START_TRANSPORT_FAILURE);
                }
                return;
            }
        };

        let socks_port = runtime
            .socks5_listeners()
            .iter()
            .find(|addr| addr.ip().is_loopback())
            .or_else(|| runtime.socks5_listeners().first())
            .map(|addr| addr.port())
            .unwrap_or(0);
        let http_port = runtime
            .http_listeners()
            .iter()
            .find(|addr| addr.ip().is_loopback())
            .or_else(|| runtime.http_listeners().first())
            .map(|addr| addr.port())
            .unwrap_or(0);

        if socks_port == 0 {
            let mut snap = EngineStatusSnapshot::disconnected();
            snap.set_error("SOCKS5_BIND_FAILED", "Local SOCKS5 listener port is unavailable");
            if let Ok(mut guard) = status.lock() {
                *guard = snap.clone();
            }
            remember_terminal_snapshot(snap);
            runtime.shutdown().await;
            if let Some(tx) = started_tx.take() {
                let _ = tx.send(START_TRANSPORT_FAILURE);
            }
            return;
        }

        let monitor = runtime.monitor();
        monitor.set_continuous_connection(true);
        let mut prev_log_state: Option<(String, Option<String>, Option<String>, bool, bool, u32, bool, bool)> = None;
        sync_snapshot(&status, &runtime, socks_port, http_port, is_wg, &mut prev_log_state);
        if let Some(tx) = started_tx.take() {
            let _ = tx.send(START_OK);
        }

        let mut ticker = interval(STATUS_POLL_INTERVAL);
        ticker.set_missed_tick_behavior(MissedTickBehavior::Skip);
        let mut failed_out = false;

        loop {
            tokio::select! {
                biased;
                _ = cancellation.cancelled() => break,
                cmd = commands.recv() => {
                    match cmd {
                        Some(RuntimeCommand::WakeRecovery) => monitor.request_recovery(),
                        None => break,
                    }
                }
                _ = ticker.tick() => {
                    sync_snapshot(&status, &runtime, socks_port, http_port, is_wg, &mut prev_log_state);
                    if matches!(runtime.health(), RuntimeHealth::Failed { .. }) {
                        failed_out = true;
                        break;
                    }
                }
            }
        }

        if failed_out
            && is_wg
            && desired_transport == DesiredTransport::Auto
            && !wg_fallback_attempted
            && !cancellation.is_cancelled()
        {
            wg_fallback_attempted = true;
            active_desired = DesiredTransport::Http3;
            tracing::warn!("WireGuard WARP carrier failed mid-session in Auto mode; promoting to MASQUE HTTP/3/HTTP/2 fallback");
            runtime.shutdown().await;
            continue 'worker;
        }

        if let Ok(guard) = status.lock()
            && guard.phase == "error"
        {
            remember_terminal_snapshot(guard.clone());
        }
        runtime.shutdown().await;
        if let Ok(mut guard) = status.lock()
            && guard.phase != "error"
        {
            *guard = EngineStatusSnapshot::disconnected();
        }
        break 'worker;
    }
}

fn sync_snapshot(
    status: &Arc<Mutex<EngineStatusSnapshot>>,
    runtime: &MasqueRuntime,
    socks_port: u16,
    http_port: u16,
    is_wg: bool,
    prev_log_state: &mut Option<(String, Option<String>, Option<String>, bool, bool, u32, bool, bool)>,
) {
    let health = runtime.health();
    let stats = runtime.statistics();
    let path = health.path();

    let (phase, error_code, error_message) = match &health {
        RuntimeHealth::Connecting { requested, .. } => (
            if is_wg {
                "connecting_wg".to_owned()
            } else {
                match requested.transport {
                    Transport::Http2 => "connecting_h2".to_owned(),
                    Transport::Http3 => "connecting_h3".to_owned(),
                }
            },
            None,
            None,
        ),
        RuntimeHealth::Connected { .. } => ("connected".to_owned(), None, None),
        RuntimeHealth::Reconnecting { reason, failure, .. } => (
            "reconnecting".to_owned(),
            Some(format!("{:?}", failure.code)),
            Some(reason.clone()),
        ),
        RuntimeHealth::Failed { message, failure, .. } => (
            "error".to_owned(),
            Some(format!("{:?}", failure.code)),
            Some(message.clone()),
        ),
    };

    if let Ok(mut guard) = status.lock() {
        guard.phase = phase;
        guard.transport = Some(if is_wg {
            "wireguard".to_owned()
        } else {
            match path.transport {
                Transport::Http3 => "http3".to_owned(),
                Transport::Http2 => "http2".to_owned(),
            }
        });
        guard.endpoint_family = Some(match path.endpoint_family {
            AddressFamily::Ipv4 => "ipv4".to_owned(),
            AddressFamily::Ipv6 => "ipv6".to_owned(),
        });
        guard.ipv4_available = path.ipv4_available;
        guard.ipv6_available = path.ipv6_available;
        guard.socks_port = socks_port;
        guard.http_port = http_port;
        guard.tx_bytes = stats.bytes_sent;
        guard.rx_bytes = stats.bytes_received;
        guard.reconnect_count = health.reconnect_count();
        guard.error_code = error_code;
        guard.error_message = error_message.or_else(|| runtime.failure());
        let log_key = (
            guard.phase.clone(),
            guard.transport.clone(),
            guard.endpoint_family.clone(),
            guard.ipv4_available,
            guard.ipv6_available,
            guard.reconnect_count,
            guard.tx_bytes > 0,
            guard.rx_bytes > 0,
        );
        if prev_log_state.as_ref() != Some(&log_key) {
            tracing::info!(
                phase = %guard.phase,
                transport = ?guard.transport,
                family = ?guard.endpoint_family,
                ipv4 = guard.ipv4_available,
                ipv6 = guard.ipv6_available,
                socks_port = guard.socks_port,
                http_port = guard.http_port,
                tx_bytes = guard.tx_bytes,
                rx_bytes = guard.rx_bytes,
                reconnects = guard.reconnect_count,
                err_code = ?guard.error_code,
                err_msg = ?guard.error_message,
                "MASQUE runtime snapshot"
            );
            *prev_log_state = Some(log_key);
        }
        {
            static LAST_TRAFFIC_LOG: std::sync::atomic::AtomicU64 =
                std::sync::atomic::AtomicU64::new(0);
            let tx_bucket = ((guard.tx_bytes / 4096) + u64::from(guard.tx_bytes > 0)).min(0xffff_ffff);
            let rx_bucket = ((guard.rx_bytes / 1024) + u64::from(guard.rx_bytes > 0)).min(0xffff_ffff);
            let packed = (tx_bucket << 32) | rx_bucket;
            let prev = LAST_TRAFFIC_LOG.load(std::sync::atomic::Ordering::Relaxed);
            if packed != prev
                && (guard.tx_bytes > 0 || guard.rx_bytes > 0)
                && LAST_TRAFFIC_LOG
                    .compare_exchange(
                        prev,
                        packed,
                        std::sync::atomic::Ordering::Relaxed,
                        std::sync::atomic::Ordering::Relaxed,
                    )
                    .is_ok()
            {
                tracing::debug!(
                    phase = %guard.phase,
                    transport = ?guard.transport,
                    tx_bytes = guard.tx_bytes,
                    rx_bytes = guard.rx_bytes,
                    "MASQUE runtime traffic progress"
                );
            }
        }
    }
}

fn is_bind_conflict_error(err: &TransportError) -> bool {
    let msg = err.to_string().to_ascii_lowercase();
    !msg.contains("protect")
        && !msg.contains("stale")
        && (msg.contains("socks")
            || msg.contains("listener")
            || msg.contains("http proxy")
            || msg.contains("in use")
            || msg.contains("addrinuse"))
}

fn classify_transport_error(err: &TransportError) -> &'static str {
    let msg = err.to_string().to_ascii_lowercase();
    if msg.contains("timeout") || msg.contains("timed out") {
        "HANDSHAKE_TIMEOUT"
    } else if msg.contains("pin") || msg.contains("tls") || msg.contains("certificate") {
        "TLS_PIN_MISMATCH"
    } else if msg.contains("protect") || msg.contains("stale") {
        "SOCKET_BIND_FAILED"
    } else if is_bind_conflict_error(err) {
        "SOCKS5_BIND_FAILED"
    } else {
        "MASQUE_CONNECT_FAILED"
    }
}
