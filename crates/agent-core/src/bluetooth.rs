//! Bluetooth transport: an RFCOMM server advertised over SDP. Every phone
//! that connects is bridged byte-for-byte to the local WebSocket server, so
//! pairing tokens, events and frames work exactly as over Wi-Fi or USB.

use anyhow::Result;
use i18n::tr;
use std::sync::Mutex;

/// SDP service class the phone looks up (same value in the Android app).
pub const SERVICE_UUID: &str = "7a8b0c6e-5d2f-4c1a-9e3b-504f5254484f";
#[cfg_attr(not(target_os = "windows"), allow(dead_code))]
const SERVICE_UUID_U128: u128 = 0x7a8b0c6e_5d2f_4c1a_9e3b_504f5254484f;

/// This PC's Bluetooth address and the RFCOMM channel the bridge listens on.
static BRIDGE: Mutex<Option<(String, u32)>> = Mutex::new(None);

/// Starts the RFCOMM bridge once and returns this PC's Bluetooth address
/// (`AA:BB:CC:DD:EE:FF`), which goes into the pairing QR code. A failure is
/// not remembered, so turning Bluetooth on and choosing it again works.
pub fn start(agent_port: u16) -> Result<String> {
    let mut running = BRIDGE.lock().map_err(|_| {
        anyhow::anyhow!(tr!(
            "Bluetooth state is corrupted",
            "Bluetooth durumu bozuk"
        ))
    })?;
    if let Some((address, _)) = running.as_ref() {
        return Ok(address.clone());
    }
    let (address, channel) = imp::start(agent_port)?;
    *running = Some((address.clone(), channel));
    Ok(address)
}

/// The RFCOMM channel of the running bridge. It goes into the pairing QR
/// code, so a phone that cannot find the service by SDP connects to it directly.
pub fn channel() -> Option<u32> {
    BRIDGE.lock().ok()?.as_ref().map(|(_, channel)| *channel)
}

pub fn format_address(addr: u64) -> String {
    (0..6)
        .rev()
        .map(|i| format!("{:02X}", (addr >> (i * 8)) & 0xFF))
        .collect::<Vec<_>>()
        .join(":")
}

#[cfg(target_os = "windows")]
mod imp {
    use super::{SERVICE_UUID_U128, format_address};
    use anyhow::{Context, Result, bail};
    use i18n::tr;
    use std::io::{Read, Write};
    use std::mem::size_of;
    use std::net::{Shutdown, TcpStream};
    use std::thread;
    use tracing::{info, warn};
    use windows::Win32::Devices::Bluetooth::{AF_BTH, BTHPROTO_RFCOMM, NS_BTH, SOCKADDR_BTH};
    use windows::Win32::Networking::WinSock::{
        CSADDR_INFO, RNRSERVICE_REGISTER, SD_BOTH, SEND_RECV_FLAGS, SOCK_STREAM, SOCKADDR, SOCKET,
        SOCKET_ADDRESS, WSADATA, WSAGetLastError, WSAQUERYSETW, WSASetServiceW, WSAStartup, accept,
        bind, closesocket, getsockname, listen, recv, send, shutdown, socket,
    };
    use windows::core::{GUID, PWSTR};

    const BT_PORT_ANY: u32 = 0xFFFF_FFFF;
    const WSAENETDOWN: i32 = 10050;
    const ADDR_LEN: i32 = size_of::<SOCKADDR_BTH>() as i32;

    fn last_error() -> String {
        let code = unsafe { WSAGetLastError().0 };
        tr!("WSA error {code}", "WSA hata {code}")
    }

    pub fn start(agent_port: u16) -> Result<(String, u32)> {
        unsafe {
            let mut data = WSADATA::default();
            let _ = WSAStartup(0x0202, &mut data);
            let server = socket(i32::from(AF_BTH), SOCK_STREAM, BTHPROTO_RFCOMM as i32)
                .with_context(|| {
                    tr!(
                        "Bluetooth is unavailable — is Bluetooth on on this PC?",
                        "Bluetooth kullanılamıyor — PC'de Bluetooth açık mı?"
                    )
                })?;

            let local = SOCKADDR_BTH {
                addressFamily: AF_BTH,
                port: BT_PORT_ANY,
                ..Default::default()
            };
            if bind(server, &local as *const _ as *const SOCKADDR, ADDR_LEN) != 0 {
                let code = WSAGetLastError().0;
                closesocket(server);
                if code == WSAENETDOWN {
                    bail!(tr!(
                        "Bluetooth is off on this PC — turn it on in Settings › Bluetooth & devices and choose it again",
                        "PC'de Bluetooth kapalı — Ayarlar › Bluetooth ve cihazlar'dan açıp tekrar seçin"
                    ));
                }
                bail!(tr!(
                    "Could not bind the Bluetooth socket (WSA error {code})",
                    "Bluetooth soketi bağlanamadı (WSA hata {code})"
                ));
            }
            let mut bound = SOCKADDR_BTH::default();
            let mut len = ADDR_LEN;
            getsockname(server, &mut bound as *mut _ as *mut SOCKADDR, &mut len);
            if listen(server, 4) != 0 {
                let err = last_error();
                closesocket(server);
                bail!(tr!(
                    "Cannot listen on Bluetooth ({err})",
                    "Bluetooth dinlenemiyor ({err})"
                ));
            }
            register_service(&mut bound)?;

            let address = format_address(bound.btAddr);
            let channel = bound.port;
            info!("Bluetooth RFCOMM listening on {address} channel {channel}");
            thread::spawn(move || accept_loop(server, agent_port));
            Ok((address, channel))
        }
    }

    /// Publishes the SDP record so phones can find the channel by UUID.
    unsafe fn register_service(bound: &mut SOCKADDR_BTH) -> Result<()> {
        let mut class = GUID::from_u128(SERVICE_UUID_U128);
        let mut name: Vec<u16> = "PORTHOLE".encode_utf16().chain([0]).collect();
        let mut addr = CSADDR_INFO {
            LocalAddr: SOCKET_ADDRESS {
                lpSockaddr: bound as *mut _ as *mut SOCKADDR,
                iSockaddrLength: ADDR_LEN,
            },
            RemoteAddr: SOCKET_ADDRESS::default(),
            iSocketType: SOCK_STREAM.0,
            iProtocol: BTHPROTO_RFCOMM as i32,
        };
        let query = WSAQUERYSETW {
            dwSize: size_of::<WSAQUERYSETW>() as u32,
            lpszServiceInstanceName: PWSTR(name.as_mut_ptr()),
            lpServiceClassId: &mut class,
            dwNameSpace: NS_BTH,
            dwNumberOfCsAddrs: 1,
            lpcsaBuffer: &mut addr,
            ..Default::default()
        };
        if unsafe { WSASetServiceW(&query, RNRSERVICE_REGISTER, 0) } != 0 {
            let err = last_error();
            bail!(tr!(
                "Could not register the Bluetooth service ({err})",
                "Bluetooth hizmeti kaydedilemedi ({err})"
            ));
        }
        Ok(())
    }

    fn accept_loop(server: SOCKET, agent_port: u16) {
        loop {
            match unsafe { accept(server, None, None) } {
                Ok(client) => {
                    info!("Bluetooth phone connected");
                    thread::spawn(move || bridge(client, agent_port));
                }
                Err(e) => {
                    warn!("Bluetooth accept stopped: {e}");
                    break;
                }
            }
        }
    }

    /// Pumps bytes both ways between the RFCOMM socket and the local agent.
    fn bridge(bt: SOCKET, agent_port: u16) {
        let Ok(tcp) = TcpStream::connect(("127.0.0.1", agent_port)) else {
            unsafe { closesocket(bt) };
            return;
        };
        let _ = tcp.set_nodelay(true);
        let Ok(mut to_agent) = tcp.try_clone() else {
            unsafe { closesocket(bt) };
            return;
        };

        let upstream = thread::spawn(move || {
            let mut buf = [0u8; 16 * 1024];
            loop {
                let n = unsafe { recv(bt, &mut buf, SEND_RECV_FLAGS(0)) };
                if n <= 0 || to_agent.write_all(&buf[..n as usize]).is_err() {
                    break;
                }
            }
            let _ = to_agent.shutdown(Shutdown::Both);
        });

        let mut from_agent = tcp;
        let mut buf = [0u8; 32 * 1024];
        'pump: while let Ok(n) = from_agent.read(&mut buf) {
            if n == 0 {
                break;
            }
            let mut sent = 0;
            while sent < n {
                let w = unsafe { send(bt, &buf[sent..n], SEND_RECV_FLAGS(0)) };
                if w <= 0 {
                    break 'pump;
                }
                sent += w as usize;
            }
        }
        unsafe { shutdown(bt, SD_BOTH) };
        let _ = upstream.join();
        unsafe { closesocket(bt) };
        info!("Bluetooth phone disconnected");
    }
}

#[cfg(not(target_os = "windows"))]
mod imp {
    pub fn start(_agent_port: u16) -> anyhow::Result<(String, u32)> {
        anyhow::bail!(i18n::tr!(
            "Bluetooth connections are only supported on Windows for now",
            "Bluetooth bağlantısı şimdilik yalnızca Windows'ta destekleniyor"
        ))
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn address_is_big_endian_hex() {
        assert_eq!(format_address(0x0011_2233_44AA_BBCC), "22:33:44:AA:BB:CC");
    }

    #[test]
    fn uuid_constants_agree() {
        let hex = SERVICE_UUID.replace('-', "");
        assert_eq!(u128::from_str_radix(&hex, 16).unwrap(), SERVICE_UUID_U128);
    }
}
