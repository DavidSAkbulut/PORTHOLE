//! OS-level controls the phone can trigger: audio, brightness, display
//! topology, monitors, processes and a few shell actions.
//!
//! Every function works on Windows; other platforms return an error
//! so the agent can tell the phone why an action did nothing.

#[cfg(target_os = "windows")]
pub mod audio_out;
mod processes;
#[cfg(target_os = "windows")]
pub mod vdd;
#[cfg(target_os = "windows")]
mod windows;

use serde::Serialize;

pub use processes::{calculator_toggle, kill_process};

/// A monitor rectangle in virtual-desktop pixels.
#[derive(Debug, Clone, Copy, Serialize, PartialEq, Eq)]
pub struct Monitor {
    pub x: i32,
    pub y: i32,
    pub width: i32,
    pub height: i32,
    pub primary: bool,
}

/// An installed virtual (IddCx) display adapter.
#[derive(Debug, Clone, Serialize, PartialEq, Eq)]
pub struct VirtualDisplay {
    pub name: String,
    /// Its monitor is currently part of the desktop.
    pub active: bool,
}

/// One output of a virtual display adapter, such as `\\.\DISPLAY3`.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct VirtualOutput {
    pub name: String,
    /// Where it sits on the desktop; `None` while it is not part of it.
    pub monitor: Option<Monitor>,
}

/// Win+P projection modes.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum Topology {
    PcScreenOnly,
    Duplicate,
    Extend,
    SecondScreenOnly,
}

impl Topology {
    pub fn parse(s: &str) -> Option<Self> {
        match s {
            "pc_only" => Some(Self::PcScreenOnly),
            "duplicate" => Some(Self::Duplicate),
            "extend" => Some(Self::Extend),
            "second_only" => Some(Self::SecondScreenOnly),
            _ => None,
        }
    }
}

#[cfg(target_os = "windows")]
pub use windows::{DisplayLayout, restore_layout, save_layout};
#[cfg(target_os = "windows")]
pub use windows::{
    brightness, lock_workstation, master_volume, monitors, muted, set_brightness,
    set_master_volume, set_muted, set_topology, use_virtual_outputs, virtual_displays,
    virtual_outputs,
};

#[cfg(not(target_os = "windows"))]
mod fallback {
    use super::{Monitor, Topology, VirtualDisplay, VirtualOutput};
    use anyhow::{Result, bail};

    fn msg() -> String {
        i18n::tr!(
            "not supported on this operating system",
            "bu işletim sisteminde desteklenmiyor"
        )
    }

    pub fn master_volume() -> Result<f32> {
        bail!(msg())
    }
    pub fn set_master_volume(_level: f32) -> Result<()> {
        bail!(msg())
    }
    pub fn muted() -> Result<bool> {
        bail!(msg())
    }
    pub fn set_muted(_muted: bool) -> Result<()> {
        bail!(msg())
    }
    pub fn brightness() -> Result<u8> {
        bail!(msg())
    }
    pub fn set_brightness(_level: u8) -> Result<()> {
        bail!(msg())
    }
    pub fn lock_workstation() -> Result<()> {
        bail!(msg())
    }
    pub fn set_topology(_t: Topology) -> Result<()> {
        bail!(msg())
    }
    pub fn monitors() -> Vec<Monitor> {
        Vec::new()
    }
    pub fn virtual_displays() -> Vec<VirtualDisplay> {
        Vec::new()
    }
    pub fn virtual_outputs() -> Vec<VirtualOutput> {
        Vec::new()
    }
    pub fn use_virtual_outputs(_count: usize) -> Result<Vec<Monitor>> {
        bail!(msg())
    }
    #[derive(Clone)]
    pub struct DisplayLayout;
    pub fn save_layout() -> Option<DisplayLayout> {
        None
    }
    pub fn restore_layout(_l: &DisplayLayout) -> Result<()> {
        bail!(msg())
    }
}

#[cfg(not(target_os = "windows"))]
pub use fallback::{DisplayLayout, restore_layout, save_layout};
#[cfg(not(target_os = "windows"))]
pub use fallback::{
    brightness, lock_workstation, master_volume, monitors, muted, set_brightness,
    set_master_volume, set_muted, set_topology, use_virtual_outputs, virtual_displays,
    virtual_outputs,
};
