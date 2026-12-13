//! What the phone needs on the PC side: the virtual display driver (Extend) and PORTHOLE
//! Camera (the phone as a webcam). Both need administrator rights, so the installer and the
//! agent's first start install them together in one elevated run (one UAC prompt).

use crate::vdd;
use std::path::{Path, PathBuf};

/// Marker so the agent offers the missing parts on its own only once.
const OFFERED: &str = "devices-offered";

/// The bundled camera DLL: `vcam/porthole_vcam.dll` next to the agent.
pub fn default_camera_dll() -> PathBuf {
    std::env::current_exe()
        .ok()
        .and_then(|e| e.parent().map(|p| p.join("vcam")))
        .unwrap_or_else(|| PathBuf::from("vcam"))
        .join(porthole_vcam::DLL_NAME)
}

/// The camera is missing on a PC that could have it.
pub fn camera_missing() -> bool {
    let s = agent_core::webcam::status();
    s.supported && !s.installed
}

#[cfg(target_os = "windows")]
fn is_admin() -> bool {
    platform::vdd::is_admin()
}

#[cfg(not(target_os = "windows"))]
fn is_admin() -> bool {
    false
}

/// Runs the agent again as administrator with `args`; returns its exit code.
fn elevated(args: &str) -> Result<i32, String> {
    #[cfg(target_os = "windows")]
    {
        let exe = std::env::current_exe().map_err(|e| e.to_string())?;
        platform::vdd::run_elevated(&exe, args)
            .map(|code| code as i32)
            .map_err(|e| format!("{e:#}"))
    }
    #[cfg(not(target_os = "windows"))]
    {
        let _ = args;
        Err(i18n::tr!(
            "can only be installed on Windows",
            "yalnızca Windows'ta kurulur"
        ))
    }
}

/// Registers PORTHOLE Camera from `dll`, elevating when needed. 0 = ok.
pub fn install_camera(dll: &Path) -> Result<i32, String> {
    if !agent_core::webcam::status().supported {
        return Err(i18n::tr!(
            "The virtual camera needs Windows 11.",
            "Sanal kamera Windows 11 gerektirir."
        ));
    }
    if !is_admin() {
        return elevated(&format!("--install-camera \"{}\"", dll.display()));
    }
    #[cfg(target_os = "windows")]
    {
        porthole_vcam::register::install(dll).map(|_| 0)
    }
    #[cfg(not(target_os = "windows"))]
    unreachable!("is_admin is false off Windows")
}

/// Installs whatever is missing of the display driver and the camera. Returns an exit code:
/// 0 ok, [`vdd::REBOOT`] ok after a restart, 1 something failed (the rest is still done).
pub fn install_all(vdd_dir: &Path, camera_dll: &Path) -> i32 {
    let need_display = !vdd::installed() || vdd::needs_update();
    let need_camera = camera_missing();
    if !need_display && !need_camera {
        return 0;
    }
    if !is_admin() {
        let args = format!(
            "--install-devices \"{}\" \"{}\"",
            vdd_dir.display(),
            camera_dll.display()
        );
        return elevated(&args).unwrap_or_else(|e| {
            eprintln!("PORTHOLE: {e}");
            1
        });
    }
    let mut code = 0;
    if need_display {
        match vdd::install(vdd_dir) {
            Ok(vdd::REBOOT) => code = vdd::REBOOT,
            Ok(0) => {}
            Ok(other) => {
                eprintln!("PORTHOLE: virtual display driver exit code {other}");
                code = 1;
            }
            Err(e) => {
                eprintln!("PORTHOLE: virtual display driver: {e}");
                code = 1;
            }
        }
    }
    if need_camera && let Err(e) = install_camera(camera_dll) {
        eprintln!("PORTHOLE: camera: {e}");
        code = 1;
    }
    code
}

/// `--install-devices [vdd-dir] [camera-dll]` and `--install-camera [dll]` entry point.
pub fn cli(args: &[String]) -> i32 {
    let arg = |name: &str, n: usize| {
        args.iter()
            .position(|a| a == name)
            .and_then(|i| args.get(i + n))
            .filter(|a| !a.starts_with("--"))
            .map(PathBuf::from)
    };
    if args.iter().any(|a| a == "--install-camera") {
        let dll = arg("--install-camera", 1).unwrap_or_else(default_camera_dll);
        return install_camera(&dll).unwrap_or_else(|e| {
            eprintln!("PORTHOLE: {e}");
            1
        });
    }
    let vdd_dir = arg("--install-devices", 1).unwrap_or_else(vdd::default_dir);
    let dll = arg("--install-devices", 2).unwrap_or_else(default_camera_dll);
    install_all(&vdd_dir, &dll)
}

/// First start with something missing: install it once (one UAC prompt). Declining is
/// remembered; the Ekran and Kamera tabs can still install later.
pub fn offer_once(vdd_dir: PathBuf, camera_dll: PathBuf) {
    if vdd::installed() {
        vdd::prepare_monitors();
    }
    let marker = agent_core::pairing::data_dir().join(OFFERED);
    if marker.exists() {
        return;
    }
    std::thread::spawn(move || {
        if vdd::installed() && !camera_missing() {
            return;
        }
        if let Some(parent) = marker.parent() {
            let _ = std::fs::create_dir_all(parent);
        }
        let _ = std::fs::write(&marker, b"1");
        match install_all(&vdd_dir, &camera_dll) {
            0 => tracing::info!("display driver and camera ready"),
            code => tracing::warn!("device setup finished with code {code}"),
        }
    });
}
