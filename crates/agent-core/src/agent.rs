use crate::commands::{self, Event, Reply};
use crate::displays::DisplayClaim;
use crate::state::AppState;
use crate::stream::{self, Pace, Role, Target};
use crate::{Config, pairing, peripherals};
use anyhow::Result;
use axum::{
    Router,
    extract::ws::{Message, WebSocket},
    extract::{ConnectInfo, Query, State, WebSocketUpgrade},
    http::StatusCode,
    response::{IntoResponse, Response},
    routing::get,
};
use i18n::tr;
use monitoring::SystemMonitor;
use std::collections::HashMap;
use std::net::SocketAddr;
use std::sync::{Arc, Mutex};
use tokio::{
    net::TcpListener,
    sync::mpsc,
    task::JoinHandle,
    time::{Duration, interval},
};
use tracing::{info, warn};

pub struct Agent {
    pub config: Config,
    state: Arc<AppState>,
}

impl Agent {
    pub fn new(config: Config) -> Self {
        let state = Arc::new(AppState::new(pairing::load_or_create_token()));
        Self { config, state }
    }

    /// Shared state for the desktop UI (pairing token, connected phones).
    pub fn state(&self) -> Arc<AppState> {
        self.state.clone()
    }

    pub async fn run(&self) -> Result<()> {
        info!("PORTHOLE agent v{} starting", env!("CARGO_PKG_VERSION"));
        let state = self.state.clone();

        // ── System monitoring broadcast (1 s) ─────────────────────────────
        let mon_tx = state.snapshot_tx.clone();
        tokio::spawn(async move {
            let (mut monitor, _) = SystemMonitor::new();
            let mut tick = interval(Duration::from_secs(1));
            loop {
                tick.tick().await;
                if mon_tx.receiver_count() == 0 {
                    continue;
                }
                if let Ok(snap) = monitor.snapshot() {
                    let _ = mon_tx.send(snap);
                }
            }
        });

        // ── Media "Now Playing" broadcast (3 s) ───────────────────────────
        let media_tx = state.media_tx.clone();
        tokio::spawn(async move {
            let mut tick = interval(Duration::from_secs(3));
            loop {
                tick.tick().await;
                if media_tx.receiver_count() > 0 {
                    let _ = media_tx.send(media::now_playing().await);
                }
            }
        });

        // ── mDNS advertisement ────────────────────────────────────────────
        let _mdns = transport::wifi::advertise_mdns(self.config.listen_port).unwrap_or_else(|e| {
            warn!("mDNS start failed (non-fatal): {e}");
            transport::wifi::MdnsHandle::noop()
        });

        // ── HTTP + WebSocket server ───────────────────────────────────────
        let app = Router::new()
            .route("/ws", get(ws_handler))
            .route("/health", get(|| async { "ok" }))
            .with_state(state);

        let addr = format!("0.0.0.0:{}", self.config.listen_port);
        let listener = TcpListener::bind(&addr).await?;
        info!("Listening on {addr}");
        axum::serve(
            listener,
            app.into_make_service_with_connect_info::<SocketAddr>(),
        )
        .await?;
        Ok(())
    }
}

async fn ws_handler(
    ws: WebSocketUpgrade,
    Query(query): Query<HashMap<String, String>>,
    ConnectInfo(addr): ConnectInfo<SocketAddr>,
    State(state): State<Arc<AppState>>,
) -> Response {
    let token = query.get("token").map(String::as_str).unwrap_or("");
    if !state.token_matches(token) {
        warn!("Rejected {addr}: invalid pairing token");
        return (StatusCode::UNAUTHORIZED, "invalid pairing token").into_response();
    }
    let device = query
        .get("device")
        .map(|d| d.chars().take(40).collect())
        .unwrap_or_else(|| "Android".to_string());
    // USB and Bluetooth both arrive from loopback; the phone says which it used.
    let via = match query.get("via").map(String::as_str) {
        Some(v @ ("wifi" | "usb" | "bluetooth")) => v.to_string(),
        _ if addr.ip().is_loopback() => "usb".to_string(),
        _ => "wifi".to_string(),
    };
    ws.on_upgrade(move |socket| handle_socket(socket, state, addr, device, via))
}

fn text(reply: &Reply) -> Message {
    Message::Text(serde_json::to_string(reply).unwrap_or_default().into())
}

/// Per-connection state that lives as long as the socket.
struct Session {
    id: u64,
    device: String,
    input_seen: bool,
    state: Arc<AppState>,
    out: mpsc::Sender<Message>,
    target: Target,
    /// Phone on a slow link (Bluetooth): fewer, smaller screen frames.
    slow: bool,
    stream: Option<JoinHandle<()>>,
}

impl Session {
    fn stop_stream(&mut self) {
        if let Some(task) = self.stream.take() {
            task.abort();
        }
        if let Ok(mut t) = self.target.lock() {
            *t = None;
        }
        self.state.set_streaming(self.id, false);
        let release = self.state.release_display(self.id);
        let state = self.state.clone();
        tokio::task::spawn_blocking(move || stream::after_release(&state, release));
    }

    /// Marks the phone as a mouse/keyboard in the PC's device list (once).
    fn note_input(&mut self) {
        if !self.input_seen {
            self.input_seen = true;
            self.state.mark_input(self.id);
        }
    }

    /// Binary messages from the phone: camera frames and microphone audio.
    fn binary(&self, data: &[u8]) {
        let Some((&kind, payload)) = data.split_first() else {
            return;
        };
        match kind {
            peripherals::CAMERA_FRAME => self.state.peripherals.put_frame(self.id, payload),
            peripherals::MIC_PCM => self.state.peripherals.play_mic(self.id, payload),
            _ => {}
        }
    }

    fn dispatch(&mut self, raw: &str) {
        let Ok(ev) = serde_json::from_str::<Event>(raw) else {
            return;
        };
        match ev.kind.as_str() {
            "display_start" => {
                if let Some(task) = self.stream.take() {
                    task.abort();
                }
                let wanted = ev.mode.unwrap_or_else(|| "duplicate".into());
                let was_extender = self.state.is_extender(self.id);
                let claim = self
                    .state
                    .claim_display(self.id, &self.device, &wanted, &self.target);
                let (mode, role) = match claim {
                    DisplayClaim::Owner => (wanted, Role::Owner),
                    DisplayClaim::Extend => (wanted, Role::Extender),
                    DisplayClaim::Viewer { owner, mode } => {
                        let note = tr!(
                            "{owner} sets the display mode ({mode}); showing the same picture here",
                            "Ekran modunu {owner} belirliyor ({mode}); aynı görüntü burada da gösteriliyor"
                        );
                        let _ = self.out.try_send(text(&Reply::err(note)));
                        (mode, Role::Viewer)
                    }
                    DisplayClaim::Full { first } => {
                        let max = crate::displays::MAX_EXTENDED;
                        let total = max + 1;
                        let note = tr!(
                            "At most {max} phones can extend the PC screen ({total} screens in all); \
                             this phone shows the same screen as {first}",
                            "En fazla {max} telefon PC ekranını genişletebilir (toplam {total} ekran); \
                             bu telefon {first} ile aynı ekranı gösteriyor"
                        );
                        let _ = self.out.try_send(text(&Reply::err(note)));
                        ("extend".to_string(), Role::Viewer)
                    }
                };
                // It extended and now wants another mode: the other phones'
                // extended screens are handed out again.
                if was_extender && role != Role::Extender {
                    let state = self.state.clone();
                    tokio::task::spawn_blocking(move || {
                        if let Err(e) = stream::arrange(&state) {
                            warn!("{e}");
                        }
                    });
                }
                self.state.set_streaming(self.id, true);
                let task = stream::run(
                    mode,
                    role,
                    self.out.clone(),
                    self.target.clone(),
                    self.state.clone(),
                    Pace::for_link(self.slow),
                );
                self.stream = Some(tokio::spawn(task));
            }
            "display_stop" => {
                self.stop_stream();
                let reply = Reply::DisplayInfo {
                    active: false,
                    mode: String::new(),
                    width: 0,
                    height: 0,
                };
                let _ = self.out.try_send(text(&reply));
            }
            "camera_state" | "camera_start" | "camera_stop" => {
                let on = ev.active.unwrap_or(ev.kind != "camera_stop");
                let facing = on.then(|| ev.facing.unwrap_or_else(|| "back".into()));
                self.state.set_camera(self.id, facing);
            }
            "mic_state" | "mic_start" | "mic_stop" => {
                let on = ev.active.unwrap_or(ev.kind != "mic_stop");
                self.state.set_mic(self.id, on);
            }
            "pointer_abs" => {
                self.note_input();
                let monitor = self.target.lock().ok().and_then(|t| *t);
                if let Some(m) = monitor {
                    let (x, y) = stream::to_desktop(&m, ev.x.unwrap_or(0.0), ev.y.unwrap_or(0.0));
                    input::pointer_abs(x, y, ev.action.as_deref().unwrap_or("move"));
                }
            }
            _ => {
                if commands::handle_input(&ev).is_some() {
                    self.note_input();
                    return;
                }
                let out = self.out.clone();
                tokio::spawn(async move {
                    let replies =
                        tokio::task::spawn_blocking(move || commands::handle_control(&ev))
                            .await
                            .ok()
                            .flatten()
                            .unwrap_or_default();
                    for reply in replies {
                        if matches!(&reply, Reply::Notice { text, .. } if text.is_empty()) {
                            continue;
                        }
                        if out.send(text(&reply)).await.is_err() {
                            break;
                        }
                    }
                });
            }
        }
    }
}

#[derive(serde::Serialize)]
#[serde(tag = "msg_type", rename_all = "snake_case")]
enum Broadcast<'a> {
    Snapshot(&'a monitoring::Snapshot),
    NowPlaying(&'a media::NowPlaying),
}

async fn handle_socket(
    mut socket: WebSocket,
    state: Arc<AppState>,
    addr: SocketAddr,
    device: String,
    via: String,
) {
    let mut snap_rx = state.snapshot_tx.subscribe();
    let mut media_rx = state.media_tx.subscribe();
    let (out, mut out_rx) = mpsc::channel::<Message>(8);
    let slow = via == "bluetooth";
    let id = state.add_client(addr.to_string(), device.clone(), via);
    state.register_link(id, out.clone());
    info!("Phone connected: {device} ({addr})");

    let mut session = Session {
        id,
        device: device.clone(),
        input_seen: false,
        state: state.clone(),
        out,
        target: Arc::new(Mutex::new(None)),
        slow,
        stream: None,
    };
    session.dispatch(r#"{"type":"request_status"}"#);

    loop {
        tokio::select! {
            Ok(snap) = snap_rx.recv() => {
                let msg = serde_json::to_string(&Broadcast::Snapshot(&snap)).unwrap_or_default();
                if socket.send(Message::Text(msg.into())).await.is_err() { break; }
            }
            Ok(np) = media_rx.recv() => {
                let msg = serde_json::to_string(&Broadcast::NowPlaying(&np)).unwrap_or_default();
                if socket.send(Message::Text(msg.into())).await.is_err() { break; }
            }
            Some(msg) = out_rx.recv() => {
                if socket.send(msg).await.is_err() { break; }
            }
            incoming = socket.recv() => match incoming {
                Some(Ok(Message::Text(t))) => session.dispatch(t.as_str()),
                Some(Ok(Message::Binary(b))) => session.binary(&b),
                Some(Ok(Message::Close(_))) | Some(Err(_)) | None => break,
                _ => {}
            }
        }
    }
    session.stop_stream();
    state.remove_client(id);
    info!("Phone disconnected: {device} ({addr})");
}
