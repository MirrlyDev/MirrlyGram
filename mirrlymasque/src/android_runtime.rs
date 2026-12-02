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

use crate::AndroidSocketProtector;

pub const START_OK: i32 = 0;
pub const START_ALREADY_RUNNING: i32 = 1;
pub const START_INVALID_IDENTITY: i32 = 2;
pub const START_INVALID_CONFIG: i32 = 3;
pub const START_TRANSPORT_FAILURE: i32 = 5;
pub const START_PLATFORM_FAILURE: i32 = 6;

const START_WAIT_TIMEOUT: Duration = Duration::from_secs(20);
const STATUS_POLL_INTERVAL: Duration = Duration::from_millis(350);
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

    pub fn connecting(profile: &Profile) -> Self {
        let mut s = Self::disconnected();
        s.phase = match profile.transport {
            usque_core::TransportPolicy::Http2 => "connecting_h2".to_owned(),
            _ => "connecting_h3".to_owned(),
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
    cancellation: CancellationToken,
    commands: tokio::sync::mpsc::UnboundedSender<RuntimeCommand>,
    protector: Arc<AndroidSocketProtector>,
    status: Arc<Mutex<EngineStatusSnapshot>>,
    thread: Option<std::thread::JoinHandle<()>>,
}

static ENGINE: OnceLock<Mutex<Option<EngineHandle>>> = OnceLock::new();
static LAST_ERROR: OnceLock<Mutex<Option<EngineStatusSnapshot>>> = OnceLock::new();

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
    if slot.is_some() {
        return START_ALREADY_RUNNING;
    }

    protector.refresh_network_generation();
    let cancellation = CancellationToken::new();
    let status = Arc::new(Mutex::new(EngineStatusSnapshot::connecting(&profile)));
    let (started_tx, started_rx) = std::sync::mpsc::sync_channel::<i32>(1);
    let (command_tx, command_rx) = tokio::sync::mpsc::unbounded_channel();

    let thread_cancel = cancellation.clone();
    let thread_status = Arc::clone(&status);
    let thread_protector = Arc::clone(&protector);

    let thread = match std::thread::Builder::new()
        .name("mirrly-masque-proxy".to_owned())
        .stack_size(WORKER_STACK_BYTES)
        .spawn(move || {
            let runtime = match tokio::runtime::Builder::new_multi_thread()
                .worker_threads(2)
                .thread_stack_size(WORKER_STACK_BYTES)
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

#[expect(
    clippy::too_many_arguments,
    reason = "worker receives owned startup handles without shared globals"
)]
async fn run_proxy_worker(
    profile: Profile,
    tls_identity: MasqueTlsIdentity,
    protector: Arc<AndroidSocketProtector>,
    pin_refresher: Arc<dyn EndpointPinRefresher>,
    cancellation: CancellationToken,
    status: Arc<Mutex<EngineStatusSnapshot>>,
    started_tx: std::sync::mpsc::SyncSender<i32>,
    mut commands: tokio::sync::mpsc::UnboundedReceiver<RuntimeCommand>,
) {
    let protector_dyn: Arc<dyn SocketProtector> = protector;
    let startup = Box::pin(MasqueRuntime::start_with_refresh(
        &profile,
        tls_identity,
        protector_dyn,
        Some(pin_refresher),
    ));
    tokio::pin!(startup);

    let start_result = tokio::select! {
        biased;
        _ = cancellation.cancelled() => {
            if let Ok(mut rt) = startup.await {
                rt.shutdown().await;
            }
            let _ = started_tx.send(START_TRANSPORT_FAILURE);
            return;
        }
        res = &mut startup => res,
    };

    let mut runtime = match start_result {
        Ok(rt) => rt,
        Err(err) => {
            let code = classify_transport_error(&err);
            let mut snap = EngineStatusSnapshot::disconnected();
            snap.set_error(code, err.to_string());
            if let Ok(mut guard) = status.lock() {
                *guard = snap.clone();
            }
            remember_terminal_snapshot(snap);
            let _ = started_tx.send(START_TRANSPORT_FAILURE);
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
        let _ = started_tx.send(START_TRANSPORT_FAILURE);
        return;
    }

    let monitor = runtime.monitor();
    monitor.set_continuous_connection(true);
    sync_snapshot(&status, &runtime, socks_port, http_port);
    let _ = started_tx.send(START_OK);

    let mut ticker = interval(STATUS_POLL_INTERVAL);
    ticker.set_missed_tick_behavior(MissedTickBehavior::Skip);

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
                sync_snapshot(&status, &runtime, socks_port, http_port);
                if matches!(runtime.health(), RuntimeHealth::Failed { .. }) {
                    break;
                }
            }
        }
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
}

fn sync_snapshot(
    status: &Arc<Mutex<EngineStatusSnapshot>>,
    runtime: &MasqueRuntime,
    socks_port: u16,
    http_port: u16,
) {
    let health = runtime.health();
    let stats = runtime.statistics();
    let path = health.path();

    let (phase, error_code, error_message) = match &health {
        RuntimeHealth::Connecting { requested, .. } => (
            match requested.transport {
                Transport::Http2 => "connecting_h2".to_owned(),
                Transport::Http3 => "connecting_h3".to_owned(),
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
        guard.transport = Some(match path.transport {
            Transport::Http3 => "http3".to_owned(),
            Transport::Http2 => "http2".to_owned(),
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
    }
}

fn classify_transport_error(err: &TransportError) -> &'static str {
    let msg = err.to_string().to_ascii_lowercase();
    if msg.contains("timeout") || msg.contains("timed out") {
        "HANDSHAKE_TIMEOUT"
    } else if msg.contains("pin") || msg.contains("tls") || msg.contains("certificate") {
        "TLS_PIN_MISMATCH"
    } else if msg.contains("protect") || msg.contains("stale") {
        "SOCKET_BIND_FAILED"
    } else if msg.contains("socks") || msg.contains("listener") {
        "SOCKS5_BIND_FAILED"
    } else {
        "MASQUE_CONNECT_FAILED"
    }
}
