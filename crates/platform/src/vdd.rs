//! Installs the bundled Virtual Display Driver (IddCx, MIT,
//! github.com/VirtualDrivers/Virtual-Display-Driver), which gives Windows a
//! real second monitor for the phone to show in Extend mode.
//!
//! The driver is root-enumerated (`Root\MttVDD`), so a device node has to be
//! created before the INF can bind to it; `pnputil` alone cannot do that.
//! This is what `devcon install` does, written against SetupAPI.

use anyhow::{Context, Result, bail};
use i18n::tr;
use std::os::windows::ffi::OsStrExt;
use std::path::Path;
use windows::Win32::Devices::DeviceAndDriverInstallation::{
    DICD_GENERATE_ID, DIF_REGISTERDEVICE, GUID_DEVCLASS_DISPLAY, INSTALLFLAG_FORCE,
    SP_DEVINFO_DATA, SPDRP_HARDWAREID, SetupDiCallClassInstaller, SetupDiCreateDeviceInfoList,
    SetupDiCreateDeviceInfoW, SetupDiDestroyDeviceInfoList, SetupDiSetDeviceRegistryPropertyW,
    UpdateDriverForPlugAndPlayDevicesW,
};
use windows::Win32::Foundation::{BOOL, CloseHandle, HWND};
use windows::Win32::System::Threading::{GetExitCodeProcess, INFINITE, WaitForSingleObject};
use windows::Win32::UI::Shell::{
    IsUserAnAdmin, SEE_MASK_NOCLOSEPROCESS, SHELLEXECUTEINFOW, ShellExecuteExW,
};
use windows::core::{PCWSTR, w};

/// Hardware id the driver's INF binds to.
const HARDWARE_ID: &str = "Root\\MttVDD";
/// INF file name inside the bundled driver folder.
pub const INF: &str = "MttVDD.inf";
/// The driver reads its settings (monitor count, resolutions) from here.
const SETTINGS_DIR: &str = "C:\\VirtualDisplayDriver";
const SETTINGS: &str = "vdd_settings.xml";

/// Virtual monitors the driver is set up for: the PC's own screen plus two
/// phones, each extending onto its own screen.
pub const MONITORS: u32 = 2;

/// Display adapter name the driver registers.
pub const ADAPTER_NAME: &str = "Virtual Display Driver";

fn wide(s: &str) -> Vec<u16> {
    s.encode_utf16().chain(Some(0)).collect()
}

fn wide_os(p: &Path) -> Vec<u16> {
    p.as_os_str().encode_wide().chain(Some(0)).collect()
}

/// True when the driver's display adapter is present.
pub fn installed() -> bool {
    crate::virtual_displays()
        .iter()
        .any(|v| v.name.eq_ignore_ascii_case(ADAPTER_NAME))
}

/// True for an elevated (administrator) process.
pub fn is_admin() -> bool {
    unsafe { IsUserAnAdmin() }.as_bool()
}

/// Installs the driver from `dir` (which holds MttVDD.inf / .cat / .dll).
/// Needs administrator rights; returns whether Windows asked for a reboot.
pub fn install(dir: &Path) -> Result<bool> {
    let inf = dir.join(INF);
    if !inf.is_file() {
        let inf = inf.display();
        bail!(tr!(
            "driver file not found: {inf}",
            "sürücü dosyası bulunamadı: {inf}"
        ));
    }
    if !is_admin() {
        bail!(tr!(
            "installing the virtual display driver needs administrator rights",
            "sanal ekran sürücüsünü kurmak için yönetici izni gerekir"
        ));
    }
    copy_settings(dir);
    if !installed() {
        create_device_node()?;
    }
    let mut reboot = BOOL(0);
    let hw = wide(HARDWARE_ID);
    let inf_w = wide_os(&inf);
    unsafe {
        UpdateDriverForPlugAndPlayDevicesW(
            HWND::default(),
            PCWSTR(hw.as_ptr()),
            PCWSTR(inf_w.as_ptr()),
            INSTALLFLAG_FORCE,
            Some(&mut reboot),
        )
    }
    .with_context(|| tr!("could not install the driver", "sürücü yüklenemedi"))?;
    Ok(reboot.as_bool())
}

/// Bundled settings, or the user's own with at least [`MONITORS`] monitors.
fn copy_settings(dir: &Path) {
    let target = Path::new(SETTINGS_DIR).join(SETTINGS);
    if !target.exists() {
        let _ = std::fs::create_dir_all(SETTINGS_DIR);
        let _ = std::fs::copy(dir.join(SETTINGS), &target);
    }
    let _ = raise_monitor_count();
}

/// The driver's monitor count from its settings file.
pub fn monitor_count() -> Option<u32> {
    let xml = std::fs::read_to_string(Path::new(SETTINGS_DIR).join(SETTINGS)).ok()?;
    count_in(&xml)
}

fn count_in(xml: &str) -> Option<u32> {
    let monitors = xml.find("<monitors>")?;
    let rest = &xml[monitors..];
    let start = rest.find("<count>")? + "<count>".len();
    let end = rest[start..].find("</count>")? + start;
    rest[start..end].trim().parse().ok()
}

fn with_count(xml: &str, count: u32) -> Option<String> {
    let monitors = xml.find("<monitors>")?;
    let start = monitors + xml[monitors..].find("<count>")? + "<count>".len();
    let end = start + xml[start..].find("</count>")?;
    Some(format!("{}{count}{}", &xml[..start], &xml[end..]))
}

/// Raises the settings file to [`MONITORS`] monitors (never lowers it).
/// The driver reads it when it starts, so the change shows after the next
/// driver restart or reboot. Returns whether the file changed.
pub fn raise_monitor_count() -> Result<bool> {
    let path = Path::new(SETTINGS_DIR).join(SETTINGS);
    let xml = std::fs::read_to_string(&path).with_context(|| {
        tr!(
            "could not read the driver settings",
            "sürücü ayarları okunamadı"
        )
    })?;
    if count_in(&xml).is_some_and(|n| n >= MONITORS) {
        return Ok(false);
    }
    let updated = with_count(&xml, MONITORS).with_context(|| {
        tr!(
            "the driver settings have no monitor count",
            "sürücü ayarlarında monitör sayısı yok"
        )
    })?;
    std::fs::write(&path, updated).with_context(|| {
        tr!(
            "could not write the driver settings",
            "sürücü ayarları yazılamadı"
        )
    })?;
    Ok(true)
}

/// The driver runs with fewer monitors than PORTHOLE uses (an install from
/// before 1.2.2 or a changed settings file); reinstalling it restarts it.
pub fn needs_more_monitors() -> bool {
    installed() && (crate::virtual_outputs().len() as u32) < MONITORS
}

/// The `devcon install` part: a root device with our hardware id.
fn create_device_node() -> Result<()> {
    unsafe {
        let set = SetupDiCreateDeviceInfoList(Some(&GUID_DEVCLASS_DISPLAY), HWND::default())
            .with_context(|| {
                tr!(
                    "could not create the device list",
                    "aygıt listesi oluşturulamadı"
                )
            })?;
        let result = (|| -> Result<()> {
            let mut data = SP_DEVINFO_DATA {
                cbSize: std::mem::size_of::<SP_DEVINFO_DATA>() as u32,
                ..Default::default()
            };
            SetupDiCreateDeviceInfoW(
                set,
                w!("Display"),
                &GUID_DEVCLASS_DISPLAY,
                PCWSTR::null(),
                HWND::default(),
                DICD_GENERATE_ID,
                Some(&mut data),
            )
            .with_context(|| {
                tr!(
                    "could not create the virtual display device",
                    "sanal ekran aygıtı oluşturulamadı"
                )
            })?;
            // REG_MULTI_SZ: the id, then an extra terminating NUL.
            let ids: Vec<u16> = HARDWARE_ID.encode_utf16().chain([0, 0]).collect();
            let bytes: Vec<u8> = ids.iter().flat_map(|c| c.to_le_bytes()).collect();
            SetupDiSetDeviceRegistryPropertyW(set, &mut data, SPDRP_HARDWAREID, Some(&bytes))
                .with_context(|| {
                    tr!(
                        "could not write the hardware ID",
                        "donanım kimliği yazılamadı"
                    )
                })?;
            SetupDiCallClassInstaller(DIF_REGISTERDEVICE, set, Some(&data)).with_context(|| {
                tr!(
                    "could not register the virtual display device",
                    "sanal ekran aygıtı kaydedilemedi"
                )
            })?;
            Ok(())
        })();
        let _ = SetupDiDestroyDeviceInfoList(set);
        result
    }
}

/// Runs `exe --install-vdd <dir>` elevated (one UAC prompt) and waits.
/// Returns the child's exit code: 0 ok, 3010 ok but reboot needed.
pub fn install_elevated(exe: &Path, dir: &Path) -> Result<u32> {
    run_elevated(exe, &format!("--install-vdd \"{}\"", dir.display()))
}

/// Runs `exe params` as administrator (one UAC prompt), hidden, and waits for
/// its exit code. Declining the prompt is an error.
pub fn run_elevated(exe: &Path, params: &str) -> Result<u32> {
    let file = wide_os(exe);
    let params = wide(params);
    let mut info = SHELLEXECUTEINFOW {
        cbSize: std::mem::size_of::<SHELLEXECUTEINFOW>() as u32,
        fMask: SEE_MASK_NOCLOSEPROCESS,
        lpVerb: w!("runas"),
        lpFile: PCWSTR(file.as_ptr()),
        lpParameters: PCWSTR(params.as_ptr()),
        nShow: 0, // SW_HIDE
        ..Default::default()
    };
    unsafe {
        ShellExecuteExW(&mut info).with_context(|| {
            tr!(
                "administrator rights were not granted",
                "yönetici izni verilmedi"
            )
        })?;
        if info.hProcess.is_invalid() {
            bail!(tr!(
                "could not start the setup process",
                "kurulum işlemi başlatılamadı"
            ));
        }
        WaitForSingleObject(info.hProcess, INFINITE);
        let mut code = 1u32;
        let _ = GetExitCodeProcess(info.hProcess, &mut code);
        let _ = CloseHandle(info.hProcess);
        Ok(code)
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    const XML: &str = "<vdd_settings>\n<monitors>\n<count>1</count>\n</monitors>\n\
                       <gpu><count>7</count></gpu></vdd_settings>";

    #[test]
    fn reads_the_monitor_count() {
        assert_eq!(count_in(XML), Some(1));
        assert_eq!(count_in("<x/>"), None);
    }

    #[test]
    fn rewrites_only_the_monitor_count() {
        let out = with_count(XML, 2).unwrap();
        assert_eq!(count_in(&out), Some(2));
        assert!(out.contains("<gpu><count>7</count></gpu>"));
    }
}
