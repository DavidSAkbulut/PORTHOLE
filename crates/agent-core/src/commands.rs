//! Phone → PC events and the replies they produce.

use i18n::tr;
use serde::{Deserialize, Serialize};

/// Every field a phone event may carry; `kind` selects which ones apply.
#[derive(Debug, Default, Deserialize)]
pub struct Event {
    #[serde(rename = "type")]
    pub kind: String,
    pub x: Option<f32>,
    pub y: Option<f32>,
    pub button: Option<String>,
    pub double_click: Option<bool>,
    pub delta_x: Option<f32>,
    pub delta_y: Option<f32>,
    pub key: Option<String>,
    pub id: Option<String>,
    pub action: Option<String>,
    pub text: Option<String>,
    pub vks: Option<Vec<u16>>,
    pub pid: Option<u32>,
    pub level: Option<f32>,
    pub mode: Option<String>,
    pub active: Option<bool>,
    pub facing: Option<String>,
}

/// PC → phone control messages (JPEG frames travel as binary messages).
#[derive(Debug, Serialize)]
#[serde(tag = "msg_type", rename_all = "snake_case")]
pub enum Reply {
    Notice {
        ok: bool,
        text: String,
    },
    Status {
        volume: Option<u8>,
        muted: Option<bool>,
        brightness: Option<u8>,
        monitors: usize,
        host: String,
    },
    DisplayInfo {
        active: bool,
        mode: String,
        width: i32,
        height: i32,
    },
    /// PC asks the phone to `start`, `stop` or `switch` its camera.
    CameraControl {
        action: String,
        facing: Option<String>,
    },
    /// PC asks the phone to `start` or `stop` its microphone.
    MicControl {
        action: String,
    },
}

impl Reply {
    pub fn ok(text: impl Into<String>) -> Self {
        Self::Notice {
            ok: true,
            text: text.into(),
        }
    }

    pub fn err(text: impl Into<String>) -> Self {
        Self::Notice {
            ok: false,
            text: text.into(),
        }
    }
}

/// Current audio / brightness state. Blocking: WMI and Core Audio calls.
pub fn status() -> Reply {
    Reply::Status {
        volume: platform::master_volume()
            .ok()
            .map(|v| (v * 100.0).round() as u8),
        muted: platform::muted().ok(),
        brightness: platform::brightness().ok(),
        monitors: platform::monitors().len(),
        host: crate::pairing::host_name(),
    }
}

fn result(r: anyhow::Result<()>, ok: String) -> Reply {
    match r {
        Ok(()) => Reply::ok(ok),
        Err(e) => Reply::err(e.to_string()),
    }
}

/// Fast input events, handled inline. Returns `None` when the event is
/// not an input event.
pub fn handle_input(ev: &Event) -> Option<Option<Reply>> {
    match ev.kind.as_str() {
        "mouse_move" => input::mouse_move(ev.x.unwrap_or(0.0), ev.y.unwrap_or(0.0)),
        "mouse_click" => input::mouse_click(
            ev.button.as_deref().unwrap_or("left"),
            ev.double_click.unwrap_or(false),
        ),
        "mouse_scroll" => input::mouse_scroll(ev.delta_x.unwrap_or(0.0), ev.delta_y.unwrap_or(0.0)),
        "key_press" => input::key_press(ev.key.as_deref().unwrap_or("")),
        "key_combo" => input::key_combo(ev.vks.as_deref().unwrap_or(&[])),
        "type_text" => input::type_text(ev.text.as_deref().unwrap_or("")),
        _ => return None,
    }
    Some(None)
}

/// Slower control actions; run on a blocking thread. `None` = unknown event.
pub fn handle_control(ev: &Event) -> Option<Vec<Reply>> {
    let replies = match ev.kind.as_str() {
        "request_status" => vec![status()],
        "set_volume" => {
            let level = ev.level.unwrap_or(0.0).clamp(0.0, 100.0);
            let r = platform::set_master_volume(level / 100.0);
            let level = level.round();
            vec![result(r, tr!("Volume {level}%", "Ses %{level}")), status()]
        }
        "set_brightness" => {
            let level = ev.level.unwrap_or(0.0).clamp(0.0, 100.0) as u8;
            let r = platform::set_brightness(level);
            vec![
                result(r, tr!("Brightness {level}%", "Ekran ışığı %{level}")),
                status(),
            ]
        }
        "kill_process" => match ev.pid {
            Some(pid) => match platform::kill_process(pid) {
                Ok(name) => vec![Reply::ok(tr!("{name} closed", "{name} kapatıldı"))],
                Err(e) => vec![Reply::err(e.to_string())],
            },
            None => vec![Reply::err(tr!("Missing PID", "PID eksik"))],
        },
        "button_press" => {
            let action = ev.action.as_deref().unwrap_or("");
            let reply = button(action);
            // Let the phone's mute badge follow the PC.
            if action == "mute_toggle" {
                vec![reply, status()]
            } else {
                vec![reply]
            }
        }
        _ => return None,
    };
    Some(replies)
}

fn button(action: &str) -> Reply {
    match action {
        "mute_toggle" => {
            let r = platform::muted().and_then(|m| platform::set_muted(!m).map(|()| !m));
            match r {
                Ok(true) => Reply::ok(tr!("Sound muted", "Ses kapatıldı")),
                Ok(false) => Reply::ok(tr!("Sound unmuted", "Ses açıldı")),
                Err(e) => Reply::err(e.to_string()),
            }
        }
        "lock" => result(
            platform::lock_workstation(),
            tr!("PC locked", "PC kilitlendi"),
        ),
        "calculator" => match platform::calculator_toggle() {
            Ok(true) => Reply::ok(tr!("Calculator opened", "Hesap makinesi açıldı")),
            Ok(false) => Reply::ok(tr!("Calculator closed", "Hesap makinesi kapatıldı")),
            Err(e) => Reply::err(e.to_string()),
        },
        "task_manager" if input::button_action(action) => {
            Reply::ok(tr!("Task Manager opened", "Görev Yöneticisi açıldı"))
        }
        "screenshot" if input::button_action(action) => Reply::ok(tr!(
            "Screenshot saved to Pictures\\Screenshots",
            "Ekran görüntüsü Resimler\\Ekran Görüntüleri klasörüne kaydedildi"
        )),
        "start_menu" if input::button_action(action) => {
            Reply::ok(tr!("Start menu", "Başlat menüsü"))
        }
        "alt_tab" if input::button_action(action) => {
            Reply::ok(tr!("Switched app", "Uygulama değiştirildi"))
        }
        other if input::button_action(other) => Reply::ok(""),
        other => Reply::err(tr!("Unknown command: {other}", "Bilinmeyen komut: {other}")),
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn parses_phone_events() {
        let ev: Event = serde_json::from_str(r#"{"type":"key_combo","vks":[160,65]}"#).unwrap();
        assert_eq!(ev.kind, "key_combo");
        assert_eq!(ev.vks.as_deref(), Some(&[160u16, 65][..]));
    }

    #[test]
    fn unknown_events_are_not_handled() {
        let ev = Event {
            kind: "nope".into(),
            ..Default::default()
        };
        assert!(handle_input(&ev).is_none());
        assert!(handle_control(&ev).is_none());
    }

    #[test]
    fn replies_are_tagged() {
        let json = serde_json::to_string(&Reply::ok("x")).unwrap();
        assert_eq!(json, r#"{"msg_type":"notice","ok":true,"text":"x"}"#);
    }

    #[test]
    fn camera_commands_are_tagged() {
        let json = serde_json::to_string(&Reply::CameraControl {
            action: "start".into(),
            facing: Some("front".into()),
        })
        .unwrap();
        assert_eq!(
            json,
            r#"{"msg_type":"camera_control","action":"start","facing":"front"}"#
        );
        let ev: Event =
            serde_json::from_str(r#"{"type":"camera_state","active":true,"facing":"back"}"#)
                .unwrap();
        assert_eq!(ev.active, Some(true));
        assert_eq!(ev.facing.as_deref(), Some("back"));
    }

    #[test]
    fn missing_pid_is_reported() {
        let ev = Event {
            kind: "kill_process".into(),
            ..Default::default()
        };
        let replies = handle_control(&ev).unwrap();
        assert!(matches!(&replies[0], Reply::Notice { ok: false, .. }));
    }
}
