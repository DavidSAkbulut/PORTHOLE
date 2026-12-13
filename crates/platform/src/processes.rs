use anyhow::{Result, bail};
use i18n::tr;
use sysinfo::{Pid, ProcessesToUpdate, System};

/// Processes that must never be killed from the phone.
const PROTECTED: &[&str] = &[
    "system",
    "registry",
    "smss.exe",
    "csrss.exe",
    "wininit.exe",
    "winlogon.exe",
    "services.exe",
    "lsass.exe",
    "svchost.exe",
    "dwm.exe",
    "explorer.exe",
];

/// Terminates a process by PID. Returns the process name on success.
pub fn kill_process(pid: u32) -> Result<String> {
    if pid == std::process::id() {
        bail!(tr!(
            "the PORTHOLE agent cannot close itself",
            "PORTHOLE ajanı kendini kapatamaz"
        ));
    }
    let mut sys = System::new();
    let target = Pid::from_u32(pid);
    sys.refresh_processes(ProcessesToUpdate::Some(&[target]), true);
    let Some(process) = sys.process(target) else {
        bail!(tr!(
            "process not found (PID {pid})",
            "süreç bulunamadı (PID {pid})"
        ));
    };
    let name = process.name().to_string_lossy().to_string();
    if PROTECTED.contains(&name.to_ascii_lowercase().as_str()) {
        bail!(tr!(
            "{name} is a system process and cannot be closed",
            "{name} sistem süreci, kapatılamaz"
        ));
    }
    if !process.kill() {
        bail!(tr!(
            "could not close {name} (permission may be missing)",
            "{name} kapatılamadı (yetki yok olabilir)"
        ));
    }
    Ok(name)
}

const CALCULATOR_NAMES: &[&str] = &["calculatorapp.exe", "calc.exe", "win32calc.exe"];

/// Opens the calculator, or closes it if it is already running.
/// Returns `true` when it was opened.
pub fn calculator_toggle() -> Result<bool> {
    let mut sys = System::new();
    sys.refresh_processes(ProcessesToUpdate::All, true);
    let running: Vec<_> = sys
        .processes()
        .values()
        .filter(|p| {
            let name = p.name().to_string_lossy().to_ascii_lowercase();
            CALCULATOR_NAMES.contains(&name.as_str())
        })
        .collect();
    if running.is_empty() {
        open_calculator()?;
        return Ok(true);
    }
    for p in running {
        p.kill();
    }
    Ok(false)
}

#[cfg(target_os = "windows")]
fn open_calculator() -> Result<()> {
    std::process::Command::new("calc.exe").spawn()?;
    Ok(())
}

#[cfg(not(target_os = "windows"))]
fn open_calculator() -> Result<()> {
    bail!(tr!(
        "the calculator can only be opened on Windows",
        "hesap makinesi yalnızca Windows'ta açılabilir"
    ))
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn refuses_to_kill_itself() {
        let err = kill_process(std::process::id()).unwrap_err();
        let text = err.to_string();
        assert!(text.contains("itself") || text.contains("kendini"));
    }

    #[test]
    fn unknown_pid_is_an_error() {
        assert!(kill_process(u32::MAX - 7).is_err());
    }
}
