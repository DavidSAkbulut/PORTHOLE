use crate::{Monitor, Topology, VirtualDisplay, VirtualOutput};
use anyhow::{Context, Result, bail};
use i18n::tr;
use std::os::windows::process::CommandExt;
use std::process::Command;
use windows::Win32::Devices::Display::{
    DISPLAYCONFIG_MODE_INFO, DISPLAYCONFIG_PATH_INFO, DestroyPhysicalMonitors,
    GetDisplayConfigBufferSizes, GetMonitorBrightness, GetNumberOfPhysicalMonitorsFromHMONITOR,
    GetPhysicalMonitorsFromHMONITOR, PHYSICAL_MONITOR, QDC_ONLY_ACTIVE_PATHS, QueryDisplayConfig,
    SDC_ALLOW_CHANGES, SDC_APPLY, SDC_SAVE_TO_DATABASE, SDC_TOPOLOGY_CLONE, SDC_TOPOLOGY_EXTEND,
    SDC_TOPOLOGY_EXTERNAL, SDC_TOPOLOGY_INTERNAL, SDC_USE_SUPPLIED_DISPLAY_CONFIG,
    SetDisplayConfig, SetMonitorBrightness,
};
use windows::Win32::Foundation::{BOOL, LPARAM, RECT};
use windows::Win32::Graphics::Gdi::{
    CDS_NORESET, CDS_TYPE, CDS_UPDATEREGISTRY, ChangeDisplaySettingsExW, DEVMODEW,
    DISP_CHANGE_SUCCESSFUL, DISPLAY_DEVICE_ATTACHED_TO_DESKTOP, DISPLAY_DEVICEW, DM_PELSHEIGHT,
    DM_PELSWIDTH, DM_POSITION, ENUM_CURRENT_SETTINGS, ENUM_DISPLAY_SETTINGS_MODE,
    ENUM_REGISTRY_SETTINGS, EnumDisplayDevicesW, EnumDisplayMonitors, EnumDisplaySettingsW,
    GetMonitorInfoW, HDC, HMONITOR, MONITORINFO,
};
use windows::Win32::Media::Audio::Endpoints::IAudioEndpointVolume;
use windows::Win32::Media::Audio::{IMMDeviceEnumerator, MMDeviceEnumerator, eConsole, eRender};
use windows::Win32::System::Com::{
    CLSCTX_ALL, COINIT_MULTITHREADED, CoCreateInstance, CoInitializeEx,
};
use windows::Win32::System::Shutdown::LockWorkStation;
use windows::core::PCWSTR;

const CREATE_NO_WINDOW: u32 = 0x0800_0000;

// ── Audio (Core Audio default render endpoint) ──────────────────────────────

fn endpoint_volume() -> Result<IAudioEndpointVolume> {
    unsafe {
        // Safe to call repeatedly; S_FALSE / RPC_E_CHANGED_MODE are fine here.
        let _ = CoInitializeEx(None, COINIT_MULTITHREADED);
        let enumerator: IMMDeviceEnumerator =
            CoCreateInstance(&MMDeviceEnumerator, None, CLSCTX_ALL)?;
        let device = enumerator.GetDefaultAudioEndpoint(eRender, eConsole)?;
        Ok(device.Activate::<IAudioEndpointVolume>(CLSCTX_ALL, None)?)
    }
}

/// Master volume, 0.0..=1.0.
pub fn master_volume() -> Result<f32> {
    unsafe { Ok(endpoint_volume()?.GetMasterVolumeLevelScalar()?) }
}

pub fn set_master_volume(level: f32) -> Result<()> {
    unsafe {
        endpoint_volume()?.SetMasterVolumeLevelScalar(level.clamp(0.0, 1.0), std::ptr::null())?;
    }
    Ok(())
}

pub fn muted() -> Result<bool> {
    unsafe { Ok(endpoint_volume()?.GetMute()?.as_bool()) }
}

pub fn set_muted(muted: bool) -> Result<()> {
    unsafe { endpoint_volume()?.SetMute(BOOL::from(muted), std::ptr::null())? };
    Ok(())
}

// ── Brightness: WMI for laptop panels, DDC/CI for external monitors ─────────

fn powershell(script: &str) -> Result<String> {
    let out = Command::new("powershell")
        .args(["-NoProfile", "-NonInteractive", "-Command", script])
        .creation_flags(CREATE_NO_WINDOW)
        .output()
        .with_context(|| tr!("could not run powershell", "powershell çalıştırılamadı"))?;
    if !out.status.success() {
        bail!("{}", String::from_utf8_lossy(&out.stderr).trim());
    }
    Ok(String::from_utf8_lossy(&out.stdout).trim().to_string())
}

fn wmi_brightness() -> Result<u8> {
    let out = powershell(
        "(Get-CimInstance -Namespace root/WMI -ClassName WmiMonitorBrightness -ErrorAction Stop | Select-Object -First 1).CurrentBrightness",
    )?;
    out.parse::<u8>()
        .with_context(|| tr!("no WMI brightness", "WMI parlaklık yok"))
}

fn wmi_set_brightness(level: u8) -> Result<()> {
    powershell(&format!(
        "Get-CimInstance -Namespace root/WMI -ClassName WmiMonitorBrightnessMethods -ErrorAction Stop | Invoke-CimMethod -MethodName WmiSetBrightness -Arguments @{{Timeout=1;Brightness={level}}} | Out-Null"
    ))
    .map(|_| ())
}

/// Runs `f` on every physical monitor that supports DDC/CI; returns how many accepted it.
fn for_each_physical(mut f: impl FnMut(&PHYSICAL_MONITOR) -> bool) -> usize {
    let mut handles: Vec<HMONITOR> = Vec::new();
    enum_monitors(|h, _| handles.push(h));
    let mut ok = 0;
    for h in handles {
        unsafe {
            let mut count = 0u32;
            if GetNumberOfPhysicalMonitorsFromHMONITOR(h, &mut count).is_err() || count == 0 {
                continue;
            }
            let mut list = vec![PHYSICAL_MONITOR::default(); count as usize];
            if GetPhysicalMonitorsFromHMONITOR(h, &mut list).is_err() {
                continue;
            }
            ok += list.iter().filter(|m| f(m)).count();
            let _ = DestroyPhysicalMonitors(&list);
        }
    }
    ok
}

fn ddc_brightness() -> Option<u8> {
    let mut value = None;
    for_each_physical(|m| unsafe {
        let (mut min, mut cur, mut max) = (0u32, 0u32, 0u32);
        if GetMonitorBrightness(m.hPhysicalMonitor, &mut min, &mut cur, &mut max) != 0 && max > min
        {
            value.get_or_insert(((cur - min) * 100 / (max - min)) as u8);
            true
        } else {
            false
        }
    });
    value
}

fn ddc_set_brightness(level: u8) -> bool {
    for_each_physical(|m| unsafe {
        let (mut min, mut cur, mut max) = (0u32, 0u32, 0u32);
        if GetMonitorBrightness(m.hPhysicalMonitor, &mut min, &mut cur, &mut max) == 0 || max <= min
        {
            return false;
        }
        let target = min + (max - min) * u32::from(level) / 100;
        SetMonitorBrightness(m.hPhysicalMonitor, target) != 0
    }) > 0
}

/// Screen brightness 0..=100.
pub fn brightness() -> Result<u8> {
    wmi_brightness()
        .ok()
        .or_else(ddc_brightness)
        .with_context(|| {
            tr!(
                "Windows cannot read this screen's brightness",
                "bu ekranın parlaklığı Windows üzerinden okunamıyor"
            )
        })
}

pub fn set_brightness(level: u8) -> Result<()> {
    let level = level.min(100);
    let wmi = wmi_set_brightness(level).is_ok();
    let ddc = ddc_set_brightness(level);
    if !wmi && !ddc {
        bail!(tr!(
            "Windows cannot set this screen's brightness (DDC/CI may be off)",
            "bu ekranın parlaklığı Windows üzerinden ayarlanamıyor (DDC/CI kapalı olabilir)"
        ));
    }
    Ok(())
}

// ── Session / display ───────────────────────────────────────────────────────

pub fn lock_workstation() -> Result<()> {
    unsafe { LockWorkStation()? };
    Ok(())
}

/// Same as choosing a mode in the Win+P panel.
pub fn set_topology(topology: Topology) -> Result<()> {
    let flag = match topology {
        Topology::PcScreenOnly => SDC_TOPOLOGY_INTERNAL,
        Topology::Duplicate => SDC_TOPOLOGY_CLONE,
        Topology::Extend => SDC_TOPOLOGY_EXTEND,
        Topology::SecondScreenOnly => SDC_TOPOLOGY_EXTERNAL,
    };
    let code = unsafe { SetDisplayConfig(None, None, SDC_APPLY | flag) };
    match code {
        0 => Ok(()),
        // ERROR_GEN_FAILURE: Windows has no second display to apply the mode to.
        31 => bail!(tr!(
            "Windows could not apply this display mode (code 31): the PC has no second screen. \
             Install a virtual display driver (IddCx) so the phone becomes a real second screen",
            "Windows bu ekran modunu uygulayamadı (kod 31): PC'de ikinci bir ekran yok. \
             Telefonun gerçek ikinci ekran olması için sanal ekran sürücüsü (IddCx) kurun"
        )),
        // ERROR_ACCESS_DENIED: secure desktop (UAC / lock screen) is active.
        5 => bail!(tr!(
            "could not change the display mode (code 5): the PC is locked or a UAC prompt is open",
            "ekran modu değiştirilemedi (kod 5): PC kilitli ya da UAC penceresi açık"
        )),
        _ => bail!(tr!(
            "could not apply the display mode (code {code})",
            "ekran modu uygulanamadı (kod {code})"
        )),
    }
}

/// The active monitors and their modes, to put back after the phone's
/// Extend session (so the virtual monitor does not linger on the desktop).
#[derive(Clone)]
pub struct DisplayLayout {
    paths: Vec<DISPLAYCONFIG_PATH_INFO>,
    modes: Vec<DISPLAYCONFIG_MODE_INFO>,
}

// Plain data (LUIDs, ids, rectangles) copied out of Windows.
unsafe impl Send for DisplayLayout {}
unsafe impl Sync for DisplayLayout {}

pub fn save_layout() -> Option<DisplayLayout> {
    unsafe {
        let (mut np, mut nm) = (0u32, 0u32);
        if GetDisplayConfigBufferSizes(QDC_ONLY_ACTIVE_PATHS, &mut np, &mut nm).0 != 0 {
            return None;
        }
        let mut paths = vec![DISPLAYCONFIG_PATH_INFO::default(); np as usize];
        let mut modes = vec![DISPLAYCONFIG_MODE_INFO::default(); nm as usize];
        let code = QueryDisplayConfig(
            QDC_ONLY_ACTIVE_PATHS,
            &mut np,
            paths.as_mut_ptr(),
            &mut nm,
            modes.as_mut_ptr(),
            None,
        );
        if code.0 != 0 {
            return None;
        }
        paths.truncate(np as usize);
        modes.truncate(nm as usize);
        Some(DisplayLayout { paths, modes })
    }
}

pub fn restore_layout(layout: &DisplayLayout) -> Result<()> {
    let flags =
        SDC_APPLY | SDC_USE_SUPPLIED_DISPLAY_CONFIG | SDC_ALLOW_CHANGES | SDC_SAVE_TO_DATABASE;
    let code = unsafe { SetDisplayConfig(Some(&layout.paths), Some(&layout.modes), flags) };
    if code != 0 {
        bail!(tr!(
            "could not restore the previous display layout (code {code})",
            "önceki ekran düzeni geri yüklenemedi (kod {code})"
        ));
    }
    Ok(())
}

fn wide(s: &[u16]) -> String {
    let len = s.iter().position(|&c| c == 0).unwrap_or(s.len());
    String::from_utf16_lossy(&s[..len])
}

/// Words that mark an IddCx / indirect display adapter rather than a GPU.
const VIRTUAL_MARKERS: [&str; 7] = [
    "virtual",
    "idd",
    "parsec",
    "spacedesk",
    "usbmmidd",
    "dummy",
    "indirect",
];

/// Virtual display adapters installed on this PC. Their monitor becomes a
/// real Windows display once the Extend topology is applied.
pub fn virtual_displays() -> Vec<VirtualDisplay> {
    let mut list = Vec::new();
    for index in 0..32 {
        let mut dev = DISPLAY_DEVICEW {
            cb: std::mem::size_of::<DISPLAY_DEVICEW>() as u32,
            ..Default::default()
        };
        if !unsafe { EnumDisplayDevicesW(PCWSTR::null(), index, &mut dev, 0) }.as_bool() {
            break;
        }
        let name = wide(&dev.DeviceString);
        if is_virtual_adapter(&name) {
            let active = dev.StateFlags & DISPLAY_DEVICE_ATTACHED_TO_DESKTOP != 0;
            if !list
                .iter()
                .any(|v: &VirtualDisplay| v.name == name && v.active == active)
            {
                list.push(VirtualDisplay { name, active });
            }
        }
    }
    list
}

fn is_virtual_adapter(name: &str) -> bool {
    let lower = name.to_lowercase();
    VIRTUAL_MARKERS.iter().any(|m| lower.contains(m))
}

/// Every output (`\\.\DISPLAYn`) of the virtual display adapters, attached
/// to the desktop or not, in Windows' order. A driver set up for two monitors
/// has two outputs, so two phones can each extend onto their own screen.
pub fn virtual_outputs() -> Vec<VirtualOutput> {
    let mut list = Vec::new();
    for index in 0..32 {
        let mut dev = DISPLAY_DEVICEW {
            cb: std::mem::size_of::<DISPLAY_DEVICEW>() as u32,
            ..Default::default()
        };
        if !unsafe { EnumDisplayDevicesW(PCWSTR::null(), index, &mut dev, 0) }.as_bool() {
            break;
        }
        if !is_virtual_adapter(&wide(&dev.DeviceString)) {
            continue;
        }
        let name = wide(&dev.DeviceName);
        let attached = dev.StateFlags & DISPLAY_DEVICE_ATTACHED_TO_DESKTOP != 0;
        let monitor = attached
            .then(|| display_mode(&name, ENUM_CURRENT_SETTINGS))
            .flatten()
            .map(|m| Monitor {
                x: unsafe { m.Anonymous1.Anonymous2.dmPosition.x },
                y: unsafe { m.Anonymous1.Anonymous2.dmPosition.y },
                width: m.dmPelsWidth as i32,
                height: m.dmPelsHeight as i32,
                primary: false,
            });
        list.push(VirtualOutput { name, monitor });
    }
    list
}

fn display_mode(device: &str, which: ENUM_DISPLAY_SETTINGS_MODE) -> Option<DEVMODEW> {
    let name: Vec<u16> = device.encode_utf16().chain([0]).collect();
    let mut mode = DEVMODEW {
        dmSize: std::mem::size_of::<DEVMODEW>() as u16,
        ..Default::default()
    };
    let ok = unsafe { EnumDisplaySettingsW(PCWSTR(name.as_ptr()), which, &mut mode) }.as_bool();
    (ok && mode.dmPelsWidth > 0).then_some(mode)
}

/// Stages one output's position and size (0×0 takes it off the desktop);
/// [`apply_display_changes`] makes the staged changes real.
fn stage_output(device: &str, x: i32, width: u32, height: u32) -> Result<()> {
    let name: Vec<u16> = device.encode_utf16().chain([0]).collect();
    let mut mode = DEVMODEW {
        dmSize: std::mem::size_of::<DEVMODEW>() as u16,
        dmFields: DM_POSITION | DM_PELSWIDTH | DM_PELSHEIGHT,
        dmPelsWidth: width,
        dmPelsHeight: height,
        ..Default::default()
    };
    mode.Anonymous1.Anonymous2.dmPosition.x = x;
    let flags: CDS_TYPE = CDS_UPDATEREGISTRY | CDS_NORESET;
    let code =
        unsafe { ChangeDisplaySettingsExW(PCWSTR(name.as_ptr()), Some(&mode), None, flags, None) };
    if code != DISP_CHANGE_SUCCESSFUL {
        let code = code.0;
        bail!(tr!(
            "could not set up display {device} (code {code})",
            "{device} ekranı ayarlanamadı (kod {code})"
        ));
    }
    Ok(())
}

fn apply_display_changes() -> Result<()> {
    let code = unsafe { ChangeDisplaySettingsExW(PCWSTR::null(), None, None, CDS_TYPE(0), None) };
    if code != DISP_CHANGE_SUCCESSFUL {
        let code = code.0;
        bail!(tr!(
            "could not apply the display layout (code {code})",
            "ekran düzeni uygulanamadı (kod {code})"
        ));
    }
    Ok(())
}

/// Puts exactly the first `count` virtual outputs on the desktop, to the
/// right of the other screens, and takes the rest off. Returns the monitors
/// of the outputs in use, in output order.
pub fn use_virtual_outputs(count: usize) -> Result<Vec<Monitor>> {
    let outputs = virtual_outputs();
    let mut right = monitors().iter().map(|m| m.x + m.width).max().unwrap_or(0);
    let mut changed = false;
    for (i, out) in outputs.iter().enumerate() {
        match (i < count, out.monitor) {
            (true, None) => {
                let (w, h) = display_mode(&out.name, ENUM_REGISTRY_SETTINGS)
                    .map(|m| (m.dmPelsWidth, m.dmPelsHeight))
                    .unwrap_or((1920, 1080));
                stage_output(&out.name, right, w, h)?;
                right += w as i32;
                changed = true;
            }
            (false, Some(_)) => {
                stage_output(&out.name, 0, 0, 0)?;
                changed = true;
            }
            _ => {}
        }
    }
    if changed {
        apply_display_changes()?;
    }
    Ok(virtual_outputs()
        .into_iter()
        .take(count)
        .filter_map(|o| o.monitor)
        .collect())
}

fn enum_monitors(mut f: impl FnMut(HMONITOR, &MONITORINFO)) {
    unsafe extern "system" fn callback(h: HMONITOR, _: HDC, _: *mut RECT, data: LPARAM) -> BOOL {
        let f = unsafe { &mut *(data.0 as *mut &mut dyn FnMut(HMONITOR, &MONITORINFO)) };
        let mut info = MONITORINFO {
            cbSize: std::mem::size_of::<MONITORINFO>() as u32,
            ..Default::default()
        };
        if unsafe { GetMonitorInfoW(h, &mut info) }.as_bool() {
            f(h, &info);
        }
        BOOL::from(true)
    }
    let mut dyn_f: &mut dyn FnMut(HMONITOR, &MONITORINFO) = &mut f;
    let data = LPARAM(&mut dyn_f as *mut _ as isize);
    unsafe {
        let _ = EnumDisplayMonitors(None, None, Some(callback), data);
    }
}

/// Active monitors in virtual-desktop coordinates, primary first.
pub fn monitors() -> Vec<Monitor> {
    let mut list = Vec::new();
    enum_monitors(|_, info| {
        let r = info.rcMonitor;
        list.push(Monitor {
            x: r.left,
            y: r.top,
            width: r.right - r.left,
            height: r.bottom - r.top,
            // MONITORINFOF_PRIMARY = 1
            primary: info.dwFlags & 1 != 0,
        });
    });
    list.sort_by_key(|m| !m.primary);
    list
}
