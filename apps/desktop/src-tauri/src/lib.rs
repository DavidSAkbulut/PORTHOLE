//! PORTHOLE desktop agent: runs the agent server, shows the pairing QR code
//! and connection status, and lives in the system tray when minimised.

use agent_core::commands::Reply;
use agent_core::peripherals::MicOutput;
use agent_core::{Agent, AppState, ClientInfo, Config, Transport, pairing};
use platform::VirtualDisplay;
use qrcode::{QrCode, render::svg};
use serde::Serialize;
use std::sync::Arc;
use tauri::menu::{Menu, MenuItem};
use tauri::tray::{MouseButton, MouseButtonState, TrayIconBuilder, TrayIconEvent};
use tauri::{AppHandle, Manager, WindowEvent};

mod devices;
mod vdd;

/// Logs go to `agent.log` in the agent's data folder (started fresh each run),
/// so connection problems can be looked at after the fact; the console when
/// the file cannot be opened.
fn init_logging() {
    let filter =
        tracing_subscriber::EnvFilter::try_from_default_env().unwrap_or_else(|_| "info".into());
    let dir = pairing::data_dir();
    let _ = std::fs::create_dir_all(&dir);
    match std::fs::File::create(dir.join("agent.log")) {
        Ok(file) => tracing_subscriber::fmt()
            .with_env_filter(filter)
            .with_ansi(false)
            .with_writer(std::sync::Mutex::new(file))
            .init(),
        Err(_) => tracing_subscriber::fmt().with_env_filter(filter).init(),
    }
}

/// `--install-vdd [dir]` (see main.rs).
pub fn install_vdd_cli(dir: Option<&str>) -> i32 {
    vdd::cli(dir)
}

/// `--install-devices [vdd-dir] [camera-dll]` and `--install-camera [dll]` (see main.rs).
pub fn install_devices_cli(args: &[String]) -> i32 {
    devices::cli(args)
}

/// Bundled camera DLL: next to the exe when installed, `resources` in dev.
fn camera_dll(app: &AppHandle) -> std::path::PathBuf {
    app.path()
        .resource_dir()
        .map(|d| d.join("vcam").join(porthole_vcam::DLL_NAME))
        .ok()
        .filter(|p| std::fs::metadata(p).is_ok_and(|m| m.len() > 0))
        .unwrap_or_else(devices::default_camera_dll)
}

/// Bundled driver folder: next to the exe when installed, `resources` in dev.
fn vdd_dir(app: &AppHandle) -> std::path::PathBuf {
    app.path()
        .resource_dir()
        .map(|d| d.join("vdd"))
        .ok()
        .filter(|d| d.join("MttVDD.inf").is_file())
        .unwrap_or_else(vdd::default_dir)
}

const DEFAULT_PORT: u16 = 7437;

/// Agent port; `PORTHOLE_PORT` overrides it (e.g. to test a build next to
/// an installed agent).
fn port() -> u16 {
    std::env::var("PORTHOLE_PORT")
        .ok()
        .and_then(|p| p.parse().ok())
        .unwrap_or(DEFAULT_PORT)
}
/// Open-source IddCx driver that adds a real virtual monitor to Windows.
const DRIVER_URL: &str = "https://github.com/VirtualDrivers/Virtual-Display-Driver/releases";
const MAIN: &str = "main";

struct Shared(Arc<AppState>);

#[derive(Serialize)]
struct Status {
    version: &'static str,
    host: String,
    ip: Option<String>,
    port: u16,
    transport: Transport,
    clients: Vec<ClientInfo>,
}

#[derive(Serialize)]
struct Pairing {
    transport: Transport,
    ok: bool,
    message: String,
    url: Option<String>,
    qr_svg: Option<String>,
}

#[tauri::command]
fn agent_status(state: tauri::State<'_, Shared>) -> Status {
    Status {
        version: env!("CARGO_PKG_VERSION"),
        host: pairing::host_name(),
        ip: pairing::lan_ip().map(|ip| ip.to_string()),
        port: port(),
        transport: state.0.transport(),
        clients: state.0.clients(),
    }
}

fn qr_svg(url: &str) -> Option<String> {
    let code = QrCode::new(url.as_bytes()).ok()?;
    Some(
        code.render::<svg::Color>()
            .min_dimensions(240, 240)
            .quiet_zone(true)
            .dark_color(svg::Color("#080E1A"))
            .light_color(svg::Color("#FFFFFF"))
            .build(),
    )
}

/// Builds the QR code for the chosen transport. USB also sets up
/// `adb reverse` so the phone can reach the agent on its own localhost.
#[tauri::command]
async fn pairing_qr(
    transport: Transport,
    state: tauri::State<'_, Shared>,
) -> Result<Pairing, String> {
    state.0.set_transport(transport);
    let token = state.0.token();
    let (ok, message, host) = match transport {
        Transport::Wifi => match pairing::lan_ip() {
            Some(ip) => (
                true,
                format!("Telefon ve PC aynı Wi-Fi ağında olmalı · {ip}:{}", port()),
                Some(ip.to_string()),
            ),
            None => (false, "Ağ bağlantısı bulunamadı".to_string(), None),
        },
        Transport::Usb => {
            let result = tauri::async_runtime::spawn_blocking(|| pairing::adb_reverse(port()))
                .await
                .map_err(|e| e.to_string())?;
            match result {
                Ok(devices) => (
                    true,
                    format!("USB hazır · {} cihaz (adb reverse)", devices.len()),
                    Some("127.0.0.1".to_string()),
                ),
                Err(e) => (false, e.to_string(), Some("127.0.0.1".to_string())),
            }
        }
        Transport::Bluetooth => {
            let result =
                tauri::async_runtime::spawn_blocking(|| agent_core::bluetooth::start(port()))
                    .await
                    .map_err(|e| e.to_string())?;
            match result {
                Ok(address) => (
                    true,
                    format!(
                        "Bluetooth hazır · {address} · ilk bağlantıda iki cihazda da eşleşme onayı istenir"
                    ),
                    Some(address),
                ),
                Err(e) => (false, e.to_string(), None),
            }
        }
    };
    let url = host.map(|h| {
        let url = pairing::pairing_url(transport, &h, port(), &token);
        match (transport, agent_core::bluetooth::channel()) {
            (Transport::Bluetooth, Some(ch)) => format!("{url}&ch={ch}"),
            _ => url,
        }
    });
    let qr = url.as_deref().and_then(qr_svg);
    Ok(Pairing {
        transport,
        ok,
        message,
        url,
        qr_svg: qr,
    })
}

#[derive(Serialize)]
struct DisplaySupport {
    monitors: usize,
    virtual_displays: Vec<VirtualDisplay>,
}

/// How many screens Windows sees, and whether a virtual display driver
/// is installed (needed for Extend / Second screen only).
#[tauri::command]
async fn display_support() -> DisplaySupport {
    tauri::async_runtime::spawn_blocking(|| DisplaySupport {
        monitors: platform::monitors().len(),
        virtual_displays: platform::virtual_displays(),
    })
    .await
    .unwrap_or(DisplaySupport {
        monitors: 0,
        virtual_displays: Vec::new(),
    })
}

/// Opens the virtual display driver's download page in the browser.
#[tauri::command]
fn open_driver_page() -> Result<(), String> {
    #[cfg(target_os = "windows")]
    {
        std::process::Command::new("explorer")
            .arg(DRIVER_URL)
            .spawn()
            .map(|_| ())
            .map_err(|e| e.to_string())
    }
    #[cfg(not(target_os = "windows"))]
    Err(format!("Tarayıcıda açın: {DRIVER_URL}"))
}

/// Installs the bundled virtual display driver (one UAC prompt).
#[tauri::command]
async fn install_virtual_display(app: AppHandle) -> Result<String, String> {
    let dir = vdd_dir(&app);
    let code = tauri::async_runtime::spawn_blocking(move || vdd::install(&dir))
        .await
        .map_err(|e| e.to_string())??;
    match code {
        0 => Ok("Sanal ekran hazır. Telefonda Genişlet'i seçin.".into()),
        vdd::REBOOT => Ok("Sanal ekran kuruldu; etkin olması için PC'yi yeniden başlatın.".into()),
        1223 => Err("Yönetici izni verilmedi; sürücü kurulmadı.".into()),
        other => Err(format!("Sürücü kurulamadı (kod {other}).")),
    }
}

/// Whether PORTHOLE Camera (the phone as a webcam) can be used on this PC.
#[tauri::command]
async fn webcam_status() -> agent_core::webcam::WebcamStatus {
    tauri::async_runtime::spawn_blocking(agent_core::webcam::status)
        .await
        .unwrap_or_default()
}

/// Registers PORTHOLE Camera for all apps (one UAC prompt).
#[tauri::command]
async fn install_webcam(app: AppHandle) -> Result<String, String> {
    let dll = camera_dll(&app);
    let code = tauri::async_runtime::spawn_blocking(move || devices::install_camera(&dll))
        .await
        .map_err(|e| e.to_string())??;
    match code {
        0 => Ok("PORTHOLE Camera hazır. Uygulamalarda kamera olarak seçin.".into()),
        other => Err(format!("Sanal kamera kurulamadı (kod {other}).")),
    }
}

/// Latest camera frame of a phone: 8-byte little-endian sequence number
/// followed by the JPEG. Empty when there is no frame newer than `after`.
#[tauri::command]
fn camera_frame(id: u64, after: u64, state: tauri::State<'_, Shared>) -> tauri::ipc::Response {
    let body = match state.0.peripherals.frame(id) {
        Some(f) if f.seq > after => {
            let mut out = Vec::with_capacity(f.jpeg.len() + 8);
            out.extend_from_slice(&f.seq.to_le_bytes());
            out.extend_from_slice(&f.jpeg);
            out
        }
        _ => Vec::new(),
    };
    tauri::ipc::Response::new(body)
}

fn checked(value: &str, allowed: &[&str]) -> Result<String, String> {
    allowed
        .contains(&value)
        .then(|| value.to_string())
        .ok_or_else(|| format!("geçersiz değer: {value}"))
}

/// Starts, stops or flips a phone's camera from the PC.
#[tauri::command]
fn camera_control(
    id: u64,
    action: String,
    facing: Option<String>,
    state: tauri::State<'_, Shared>,
) -> Result<(), String> {
    let action = checked(&action, &["start", "stop", "switch"])?;
    let facing = facing
        .map(|f| checked(&f, &["front", "back"]))
        .transpose()?;
    if state
        .0
        .send_to(id, &Reply::CameraControl { action, facing })
    {
        Ok(())
    } else {
        Err("Telefona ulaşılamadı".into())
    }
}

/// Starts or stops a phone's microphone from the PC.
#[tauri::command]
fn mic_control(id: u64, action: String, state: tauri::State<'_, Shared>) -> Result<(), String> {
    let action = checked(&action, &["start", "stop"])?;
    if state.0.send_to(id, &Reply::MicControl { action }) {
        Ok(())
    } else {
        Err("Telefona ulaşılamadı".into())
    }
}

#[derive(Serialize)]
struct MicInfo {
    level: f32,
    outputs: Vec<String>,
    /// `off`, `default` or a device number.
    output: String,
}

#[tauri::command]
fn mic_info(id: u64, state: tauri::State<'_, Shared>) -> MicInfo {
    #[cfg(target_os = "windows")]
    let outputs = platform::audio_out::output_devices();
    #[cfg(not(target_os = "windows"))]
    let outputs = Vec::new();
    MicInfo {
        level: state.0.peripherals.level(id),
        outputs,
        output: state.0.peripherals.output().wire(),
    }
}

/// Chooses where the phone microphone plays: `off`, `default` or a device.
#[tauri::command]
fn set_mic_output(output: String, state: tauri::State<'_, Shared>) -> Result<(), String> {
    let choice = MicOutput::parse(&output).ok_or_else(|| format!("geçersiz çıkış: {output}"))?;
    state.0.peripherals.set_output(choice);
    Ok(())
}

/// Invalidates every paired phone and issues a new QR code secret.
#[tauri::command]
fn reset_pairing(state: tauri::State<'_, Shared>) {
    state.0.reset_token();
}

fn show_main(app: &AppHandle) {
    if let Some(w) = app.get_webview_window(MAIN) {
        let _ = w.unminimize();
        let _ = w.show();
        let _ = w.set_focus();
    }
}

fn build_tray(app: &AppHandle) -> tauri::Result<()> {
    let show = MenuItem::with_id(app, "show", "PORTHOLE'u göster", true, None::<&str>)?;
    let quit = MenuItem::with_id(app, "quit", "Çıkış", true, None::<&str>)?;
    let menu = Menu::with_items(app, &[&show, &quit])?;
    let mut tray = TrayIconBuilder::with_id("porthole")
        .tooltip("PORTHOLE Agent")
        .menu(&menu)
        .show_menu_on_left_click(false)
        .on_menu_event(|app, event| match event.id.as_ref() {
            "show" => show_main(app),
            "quit" => app.exit(0),
            _ => {}
        })
        .on_tray_icon_event(|tray, event| {
            if let TrayIconEvent::Click {
                button: MouseButton::Left,
                button_state: MouseButtonState::Up,
                ..
            } = event
            {
                show_main(tray.app_handle());
            }
        });
    if let Some(icon) = app.default_window_icon() {
        tray = tray.icon(icon.clone());
    }
    tray.build(app)?;
    Ok(())
}

pub fn run() {
    init_logging();

    let agent = Agent::new(Config {
        listen_port: port(),
        ..Config::default()
    });
    let shared = Shared(agent.state());

    tauri::Builder::default()
        .manage(shared)
        .invoke_handler(tauri::generate_handler![
            agent_status,
            pairing_qr,
            reset_pairing,
            display_support,
            open_driver_page,
            camera_frame,
            camera_control,
            mic_control,
            mic_info,
            set_mic_output,
            install_virtual_display,
            webcam_status,
            install_webcam
        ])
        .setup(move |app| {
            build_tray(app.handle())?;
            devices::offer_once(vdd_dir(app.handle()), camera_dll(app.handle()));
            tauri::async_runtime::spawn(async move {
                if let Err(e) = agent.run().await {
                    tracing::error!("Agent exited: {e}");
                }
            });
            Ok(())
        })
        .on_window_event(|window, event| match event {
            // Closing or minimising keeps the agent running in the tray.
            WindowEvent::CloseRequested { api, .. } => {
                api.prevent_close();
                let _ = window.hide();
            }
            WindowEvent::Resized(_) if window.is_minimized().unwrap_or(false) => {
                let _ = window.hide();
            }
            _ => {}
        })
        .run(tauri::generate_context!())
        .expect("PORTHOLE desktop agent failed to start");
}
