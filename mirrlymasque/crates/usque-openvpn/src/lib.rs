//! Pure-Rust no-op stub for `usque-openvpn` when OpenVPN chain exits are disabled.

use bytes::Bytes;
use std::net::{IpAddr, Ipv4Addr, Ipv6Addr, SocketAddr};

#[derive(Debug, thiserror::Error, PartialEq, Eq)]
pub enum Error {
    #[error("OpenVPN support is disabled in this build")]
    InvalidConfig,
    #[error("OpenVPN session is closed")]
    Closed,
    #[error("invalid OpenVPN or IP packet")]
    InvalidPacket,
    #[error("OpenVPN worker failed")]
    Worker,
    #[error("OpenVPN worker is still stopping")]
    ShutdownTimeout,
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct NetworkConfig {
    pub ipv4: Option<Ipv4Addr>,
    pub ipv6: Option<Ipv6Addr>,
    pub mtu: u16,
    pub dns_servers: Vec<IpAddr>,
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub enum Event {
    Dial { generation: u64 },
    TransportPacket { generation: u64, packet: Bytes },
    IpPacket { generation: u64, packet: Bytes },
    Network { generation: u64, config: NetworkConfig },
    State { generation: u64, name: String, error: bool, fatal: bool },
    Stopped,
}

#[derive(Clone)]
pub struct Input;

impl Input {
    pub async fn transport_connected(&self, _generation: u64) -> Result<(), Error> {
        Err(Error::Closed)
    }
    pub async fn transport_failed(&self, _generation: u64) -> Result<(), Error> {
        Err(Error::Closed)
    }
    pub async fn receive_transport(&self, _generation: u64, _packet: &[u8]) -> Result<(), Error> {
        Err(Error::Closed)
    }
    pub async fn send_ip(&self, _generation: u64, _packet: &[u8]) -> Result<(), Error> {
        Err(Error::Closed)
    }
    pub fn stop(&self) {}
}

pub struct Output;

impl Output {
    pub fn try_next_event(&mut self) -> Result<Option<Event>, Error> {
        Err(Error::Closed)
    }
    pub async fn next_event(&mut self) -> Result<Event, Error> {
        Err(Error::Closed)
    }
}

pub struct Session;

impl Session {
    pub fn start(_config: &str, _remote: SocketAddr) -> Result<Self, Error> {
        Err(Error::InvalidConfig)
    }
    pub fn start_with_credentials(
        _config: &str,
        _remote: SocketAddr,
        _username: &str,
        _password: &str,
        _key_password: &str,
    ) -> Result<Self, Error> {
        Err(Error::InvalidConfig)
    }
    pub fn start_with_options(
        _config: &str,
        _remote: SocketAddr,
        _username: &str,
        _password: &str,
        _key_password: &str,
        _disable_client_cert: bool,
    ) -> Result<Self, Error> {
        Err(Error::InvalidConfig)
    }
    pub fn input(&self) -> Input {
        Input
    }
    pub async fn next_event(&mut self) -> Result<Event, Error> {
        Err(Error::Closed)
    }
    pub fn split_packet_outputs(&mut self) -> Option<(Output, Output)> {
        None
    }
    pub async fn shutdown(&mut self) -> Result<(), Error> {
        Ok(())
    }
}
