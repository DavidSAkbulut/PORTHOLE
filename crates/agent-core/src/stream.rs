//! Display mode: applies the Win+P topology the phone picked (or gives an
//! extending phone its own virtual monitor), then streams that monitor as
//! JPEG frames until stopped.

use crate::commands::Reply;
use crate::state::AppState;
use axum::extract::ws::Message;
use i18n::tr;
use platform::{Monitor, Topology};
use std::sync::{Arc, Mutex};
use std::time::{Duration, Instant};
use tokio::sync::mpsc;
use tracing::warn;

const FRAME_INTERVAL: Duration = Duration::from_millis(100);
const TOPOLOGY_SETTLE: Duration = Duration::from_millis(1500);

/// The monitor currently streamed to one phone, used to map touches.
pub type Target = Arc<Mutex<Option<Monitor>>>;

/// The desktop layout from before an Extend session, put back when it ends
/// so the virtual monitor does not stay on the PC's desktop.
pub type SavedLayout = Arc<Mutex<Option<platform::DisplayLayout>>>;

/// Restores the layout saved by [`run`], if any. Blocking.
pub fn restore_layout(saved: &SavedLayout) {
    let layout = saved.lock().ok().and_then(|mut l| l.take());
    if let Some(layout) = layout
        && let Err(e) = platform::restore_layout(&layout)
    {
        warn!("{e}");
    }
}

/// Picks which monitor the phone should show for a projection mode.
pub fn pick_monitor(topology: Topology, monitors: &[Monitor]) -> Option<Monitor> {
    let primary = monitors.iter().find(|m| m.primary).or(monitors.first());
    match topology {
        Topology::Extend => monitors.iter().find(|m| !m.primary).or(primary),
        _ => primary,
    }
    .copied()
}

/// Maps a normalised (0..1) touch on the phone to desktop pixels.
pub fn to_desktop(m: &Monitor, nx: f32, ny: f32) -> (i32, i32) {
    let x = m.x + (nx.clamp(0.0, 1.0) * (m.width - 1) as f32).round() as i32;
    let y = m.y + (ny.clamp(0.0, 1.0) * (m.height - 1) as f32).round() as i32;
    (x, y)
}

fn json(reply: &Reply) -> Message {
    Message::Text(serde_json::to_string(reply).unwrap_or_default().into())
}

/// What to do with the Win+P mode, given the PC's displays.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum Plan {
    /// Apply the requested topology.
    Apply,
    /// Nothing to change: one screen, which the phone mirrors.
    MirrorOnly,
    /// A second screen is needed but Windows has none: mirror instead.
    NoSecondScreen,
}

/// Windows can only switch topology when a second display exists. With a
/// single monitor and no virtual display driver, SetDisplayConfig fails with
/// code 31, so the phone simply mirrors the PC screen instead.
pub fn plan(topology: Topology, monitors: usize, virtual_driver: bool) -> Plan {
    if monitors >= 2 || virtual_driver {
        return Plan::Apply;
    }
    match topology {
        Topology::Extend | Topology::SecondScreenOnly => Plan::NoSecondScreen,
        Topology::Duplicate | Topology::PcScreenOnly => Plan::MirrorOnly,
    }
}

/// Note for a phone that asked to extend a PC with a single screen.
pub fn no_second_screen() -> String {
    tr!(
        "This PC has no second screen: Windows sees only one display. \
The phone mirrors the PC screen for now. For real extending, install a virtual display driver \
(IddCx, e.g. Virtual Display Driver) on the PC; see PORTHOLE Agent → Display tab.",
        "PC'de ikinci ekran yok: Windows yalnızca tek ekran görüyor. \
Telefon şimdilik PC ekranını çoğaltıyor. Gerçek genişletme için PC'ye sanal ekran sürücüsü \
(IddCx, ör. Virtual Display Driver) kurun; PORTHOLE Agent → Ekran sekmesine bakın."
    )
}

/// How a phone takes part in Display mode.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum Role {
    /// Sets the Win+P mode (duplicate, PC only, second only).
    Owner,
    /// Extends the desktop onto a virtual monitor of its own.
    Extender,
    /// Shows the picture another phone chose, without touching Win+P.
    Viewer,
}

/// Streaming pace: every 100 ms at full size, or for a slow link (Bluetooth)
/// two smaller frames a second so control messages still get through.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct Pace {
    pub interval: Duration,
    pub max_edge: u32,
    pub quality: u8,
}

impl Pace {
    pub fn for_link(slow: bool) -> Self {
        if slow {
            Self {
                interval: Duration::from_millis(500),
                max_edge: display::SLOW_EDGE,
                quality: display::SLOW_QUALITY,
            }
        } else {
            Self {
                interval: FRAME_INTERVAL,
                max_edge: display::MAX_EDGE,
                quality: display::JPEG_QUALITY,
            }
        }
    }
}

/// Note for an extending phone that has to share the only virtual screen.
pub fn shared_screen() -> String {
    tr!(
        "The PC has only one virtual screen for now, so this phone shows the same screen as the \
other phone. Restart the PC for a second virtual screen (the driver is set to 2 screens).",
        "PC'de şimdilik tek sanal ekran var, bu telefon diğer telefonla \
aynı ekranı gösteriyor. İkinci sanal ekran için PC'yi yeniden başlatın (sürücü 2 ekrana ayarlandı)."
    )
}

/// Gives every extending phone its own virtual monitor: puts as many on the
/// desktop as phones extend (at most two), takes the rest off and points each
/// phone's [`Target`] at its screen. Blocking; also called when a phone leaves.
/// `Ok(true)` when there were fewer screens than phones, so some share one.
pub fn arrange(state: &AppState) -> Result<bool, String> {
    let _busy = state.arranging.lock();
    let targets = state.extender_targets();
    if targets.is_empty() {
        return Ok(false);
    }
    let has_virtual = !platform::virtual_outputs().is_empty();
    let before = platform::monitors();
    if !has_virtual && before.len() < 2 {
        point_all(&targets, before.first().copied());
        return Err(no_second_screen());
    }
    if let Ok(mut slot) = state.layout.lock()
        && slot.is_none()
    {
        *slot = platform::save_layout();
    }
    let extended = platform::virtual_outputs()
        .iter()
        .any(|o| o.monitor.is_some())
        || (!has_virtual && before.len() >= 2);
    if !extended {
        platform::set_topology(Topology::Extend).map_err(|e| e.to_string())?;
        std::thread::sleep(TOPOLOGY_SETTLE);
    }
    let screens = if has_virtual {
        platform::use_virtual_outputs(targets.len()).map_err(|e| e.to_string())?
    } else {
        platform::monitors()
            .into_iter()
            .filter(|m| !m.primary)
            .collect()
    };
    if screens.is_empty() {
        point_all(&targets, platform::monitors().first().copied());
        return Err(no_second_screen());
    }
    for (i, target) in targets.iter().enumerate() {
        if let Ok(mut t) = target.lock() {
            *t = screens.get(i).or(screens.last()).copied();
        }
    }
    Ok(screens.len() < targets.len())
}

fn point_all(targets: &[Target], monitor: Option<Monitor>) {
    for target in targets {
        if let Ok(mut t) = target.lock() {
            *t = monitor;
        }
    }
}

/// After a phone stops showing a screen: hand the extended screens out again,
/// or put the PC's layout back once no phone shows one. Blocking.
pub fn after_release(state: &AppState, release: crate::displays::Release) {
    if release.idle {
        let _busy = state.arranging.lock();
        if state.display_idle() {
            restore_layout(&state.layout);
        }
    } else if release.extenders_changed
        && let Err(e) = arrange(state)
    {
        warn!("{e}");
    }
}

/// Applies the mode for an owner, or nothing for a viewer. Blocking.
/// Returns the mode the phone actually gets and a note for the phone.
fn apply_mode(
    state: &AppState,
    requested: Topology,
    mode: String,
    role: Role,
) -> (Topology, String, Option<String>) {
    if role == Role::Extender {
        return match arrange(state) {
            Ok(shared) => (requested, mode, shared.then(shared_screen)),
            Err(e) => (
                Topology::Duplicate,
                "duplicate".into(),
                Some(tr!(
                    "{e} The phone mirrors the PC screen.",
                    "{e} Telefon PC ekranını çoğaltarak gösteriyor."
                )),
            ),
        };
    }
    let before = platform::monitors();
    let virtual_driver = !platform::virtual_displays().is_empty();
    let plan = if role == Role::Owner {
        plan(requested, before.len(), virtual_driver)
    } else {
        Plan::MirrorOnly
    };
    if plan == Plan::NoSecondScreen {
        return (
            Topology::Duplicate,
            "duplicate".into(),
            Some(no_second_screen()),
        );
    }
    if plan != Plan::Apply {
        return (requested, mode, None);
    }
    let _busy = state.arranging.lock();
    if matches!(requested, Topology::SecondScreenOnly)
        && let Ok(mut slot) = state.layout.lock()
        && slot.is_none()
    {
        *slot = platform::save_layout();
    }
    match platform::set_topology(requested) {
        Ok(()) => {
            std::thread::sleep(TOPOLOGY_SETTLE);
            (requested, mode, None)
        }
        Err(e) => (
            Topology::Duplicate,
            "duplicate".into(),
            Some(tr!(
                "{e}. The phone mirrors the PC screen.",
                "{e}. Telefon PC ekranını çoğaltarak gösteriyor."
            )),
        ),
    }
}

/// Runs until the task is aborted or the socket's channel closes. The
/// monitor is read from `target` for every frame, so it follows the screen
/// [`arrange`] hands out when another phone joins or leaves.
pub async fn run(
    mode: String,
    role: Role,
    out: mpsc::Sender<Message>,
    target: Target,
    state: Arc<AppState>,
    pace: Pace,
) {
    let Some(requested) = Topology::parse(&mode) else {
        let _ = out
            .send(json(&Reply::err(tr!(
                "Unknown display mode: {mode}",
                "Bilinmeyen ekran modu: {mode}"
            ))))
            .await;
        return;
    };

    let applied =
        tokio::task::spawn_blocking(move || apply_mode(&state, requested, mode, role)).await;
    let Ok((topology, mode, note)) = applied else {
        return;
    };
    if let Some(note) = note {
        let _ = out.send(json(&Reply::err(note))).await;
    }
    // Owners and viewers pick their monitor here; extenders got theirs from arrange.
    let picked = if role == Role::Extender && topology == Topology::Extend {
        target.lock().ok().and_then(|t| *t)
    } else {
        pick_monitor(topology, &platform::monitors())
    };
    let Some(first) = picked else {
        let _ = out
            .send(json(&Reply::err(tr!(
                "No active monitor found",
                "Aktif monitör bulunamadı"
            ))))
            .await;
        return;
    };
    if let Ok(mut t) = target.lock() {
        *t = Some(first);
    }

    let mut shown: Option<(i32, i32)> = None;
    loop {
        let started = Instant::now();
        let Some(monitor) = target.lock().ok().and_then(|t| *t) else {
            break;
        };
        if shown != Some((monitor.width, monitor.height)) {
            shown = Some((monitor.width, monitor.height));
            let info = Reply::DisplayInfo {
                active: true,
                mode: mode.clone(),
                width: monitor.width,
                height: monitor.height,
            };
            if out.send(json(&info)).await.is_err() {
                break;
            }
        }
        let frame = tokio::task::spawn_blocking(move || {
            display::capture_jpeg_with(&monitor, pace.max_edge, pace.quality)
        })
        .await;
        match frame {
            Ok(Ok(jpeg)) => {
                let frame = crate::peripherals::display_frame(jpeg);
                if out.send(Message::Binary(frame.into())).await.is_err() {
                    break;
                }
            }
            Ok(Err(e)) => warn!("capture failed: {e}"),
            Err(_) => break,
        }
        tokio::time::sleep(pace.interval.saturating_sub(started.elapsed())).await;
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    const PRIMARY: Monitor = Monitor {
        x: 0,
        y: 0,
        width: 1920,
        height: 1080,
        primary: true,
    };
    const SECOND: Monitor = Monitor {
        x: 1920,
        y: 0,
        width: 1280,
        height: 720,
        primary: false,
    };

    #[test]
    fn extend_streams_the_second_screen() {
        assert_eq!(
            pick_monitor(Topology::Extend, &[PRIMARY, SECOND]),
            Some(SECOND)
        );
        assert_eq!(
            pick_monitor(Topology::Duplicate, &[PRIMARY, SECOND]),
            Some(PRIMARY)
        );
        assert_eq!(pick_monitor(Topology::Extend, &[PRIMARY]), Some(PRIMARY));
        assert_eq!(pick_monitor(Topology::Extend, &[]), None);
    }

    #[test]
    fn single_screen_never_calls_windows() {
        assert_eq!(plan(Topology::Duplicate, 1, false), Plan::MirrorOnly);
        assert_eq!(plan(Topology::PcScreenOnly, 1, false), Plan::MirrorOnly);
        assert_eq!(plan(Topology::Extend, 1, false), Plan::NoSecondScreen);
        assert_eq!(
            plan(Topology::SecondScreenOnly, 1, false),
            Plan::NoSecondScreen
        );
        assert_eq!(plan(Topology::Extend, 1, true), Plan::Apply);
        assert_eq!(plan(Topology::Duplicate, 2, false), Plan::Apply);
    }

    #[test]
    fn touches_map_into_the_monitor() {
        assert_eq!(to_desktop(&SECOND, 0.0, 0.0), (1920, 0));
        assert_eq!(to_desktop(&SECOND, 1.0, 1.0), (3199, 719));
        assert_eq!(to_desktop(&SECOND, 2.0, -1.0), (3199, 0));
    }
}
