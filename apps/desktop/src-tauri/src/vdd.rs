//! Bundled Virtual Display Driver (IddCx): lets Windows see the phone as a
//! real second monitor so Extend works. Files live in `drivers/vdd` and are
//! installed next to the agent as `vdd/`.

use std::path::{Path, PathBuf};

/// Exit code for "installed, Windows wants a restart" (like msiexec).
pub const REBOOT: i32 = 3010;

/// The `vdd` folder next to the installed agent executable.
pub fn default_dir() -> PathBuf {
    std::env::current_exe()
        .ok()
        .and_then(|e| e.parent().map(|p| p.join("vdd")))
        .unwrap_or_else(|| PathBuf::from("vdd"))
}

#[cfg(target_os = "windows")]
mod imp {
    use super::*;
    use platform::vdd;

    pub fn installed() -> bool {
        vdd::installed()
    }

    /// Installed, but set up for fewer monitors than PORTHOLE uses.
    pub fn needs_update() -> bool {
        vdd::needs_more_monitors()
    }

    /// Asks for two monitors in the driver's settings file (which signed-in
    /// users may change). The running driver picks it up after its next
    /// restart: the installer's reinstall, or a reboot.
    pub fn prepare_monitors() {
        match vdd::raise_monitor_count() {
            Ok(true) => tracing::info!("virtual display driver set to {} monitors", vdd::MONITORS),
            Ok(false) => {}
            Err(e) => tracing::warn!("{e:#}"),
        }
    }

    /// Installs, elevating through UAC when needed. Returns an exit code:
    /// 0 ok, [`REBOOT`] ok after a restart, anything else failed.
    pub fn install(dir: &Path) -> Result<i32, String> {
        if vdd::installed() && !vdd::needs_more_monitors() {
            return Ok(0);
        }
        if !vdd::is_admin() {
            let exe = std::env::current_exe().map_err(|e| e.to_string())?;
            return vdd::install_elevated(&exe, dir)
                .map(|code| code as i32)
                .map_err(|e| e.to_string());
        }
        // Windows switches the new monitor on right away; keep the user's
        // desktop as it was until the phone actually asks for Extend.
        let before = platform::save_layout();
        let screens = platform::monitors().len();
        let reboot = vdd::install(dir).map_err(|e| format!("{e:#}"))?;
        if let Some(layout) = before {
            // Wait (≤5 s) for the virtual monitor to come up, then undo it.
            for _ in 0..20 {
                if platform::monitors().len() > screens {
                    break;
                }
                std::thread::sleep(std::time::Duration::from_millis(250));
            }
            let _ = platform::restore_layout(&layout);
        }
        Ok(if reboot { REBOOT } else { 0 })
    }
}

#[cfg(not(target_os = "windows"))]
mod imp {
    use super::*;

    pub fn installed() -> bool {
        false
    }

    pub fn needs_update() -> bool {
        false
    }

    pub fn prepare_monitors() {}

    pub fn install(_dir: &Path) -> Result<i32, String> {
        Err(i18n::tr!(
            "the virtual display driver can only be installed on Windows",
            "sanal ekran sürücüsü yalnızca Windows'ta kurulur"
        ))
    }
}

pub use imp::{install, installed, needs_update, prepare_monitors};

/// `--install-vdd [dir]` entry point; returns the process exit code.
pub fn cli(dir: Option<&str>) -> i32 {
    let dir = dir.map(PathBuf::from).unwrap_or_else(default_dir);
    match install(&dir) {
        Ok(code) => code,
        Err(e) => {
            eprintln!("PORTHOLE: {e}");
            1
        }
    }
}
