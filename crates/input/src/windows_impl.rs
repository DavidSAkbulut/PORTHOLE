// Windows input injection via SendInput.
// Mouse moves are relative (MOUSEEVENTF_MOVE) scaled by a sensitivity factor.
// Keyboard uses virtual-key codes via MapVirtualKeyW.

use std::mem;
use windows::Win32::UI::Input::KeyboardAndMouse::*;

/// Client sends pointer deltas already scaled to desktop pixels.
const SENSITIVITY: f32 = 1.0;

fn send(inputs: &[INPUT]) {
    if inputs.is_empty() {
        return;
    }
    unsafe {
        SendInput(inputs, mem::size_of::<INPUT>() as i32);
    }
}

pub fn mouse_move(dx: f32, dy: f32) {
    let input = INPUT {
        r#type: INPUT_MOUSE,
        Anonymous: INPUT_0 {
            mi: MOUSEINPUT {
                dx: (dx * SENSITIVITY).round() as i32,
                dy: (dy * SENSITIVITY).round() as i32,
                dwFlags: MOUSEEVENTF_MOVE,
                ..Default::default()
            },
        },
    };
    send(&[input]);
}

pub fn mouse_click(button: &str, double_click: bool) {
    let (down, up) = match button {
        "right" => (MOUSEEVENTF_RIGHTDOWN, MOUSEEVENTF_RIGHTUP),
        "middle" => (MOUSEEVENTF_MIDDLEDOWN, MOUSEEVENTF_MIDDLEUP),
        _ => (MOUSEEVENTF_LEFTDOWN, MOUSEEVENTF_LEFTUP),
    };
    let clicks = if double_click { 2 } else { 1 };
    for _ in 0..clicks {
        send(&[
            INPUT {
                r#type: INPUT_MOUSE,
                Anonymous: INPUT_0 {
                    mi: MOUSEINPUT {
                        dwFlags: down,
                        ..Default::default()
                    },
                },
            },
            INPUT {
                r#type: INPUT_MOUSE,
                Anonymous: INPUT_0 {
                    mi: MOUSEINPUT {
                        dwFlags: up,
                        ..Default::default()
                    },
                },
            },
        ]);
    }
}

pub fn mouse_scroll(dx: f32, dy: f32) {
    if dy != 0.0 {
        send(&[INPUT {
            r#type: INPUT_MOUSE,
            Anonymous: INPUT_0 {
                mi: MOUSEINPUT {
                    dwFlags: MOUSEEVENTF_WHEEL,
                    // Signed wheel delta reinterpreted as u32 (WHEEL_DELTA = 120).
                    mouseData: ((-dy) * 120.0) as i32 as u32,
                    ..Default::default()
                },
            },
        }]);
    }
    if dx != 0.0 {
        send(&[INPUT {
            r#type: INPUT_MOUSE,
            Anonymous: INPUT_0 {
                mi: MOUSEINPUT {
                    dwFlags: MOUSEEVENTF_HWHEEL,
                    mouseData: (dx * 120.0) as i32 as u32,
                    ..Default::default()
                },
            },
        }]);
    }
}

pub fn key_press(key: &str) {
    let vk = key_to_vk(key);
    if vk == 0 {
        return;
    }
    send(&[
        INPUT {
            r#type: INPUT_KEYBOARD,
            Anonymous: INPUT_0 {
                ki: KEYBDINPUT {
                    wVk: VIRTUAL_KEY(vk),
                    ..Default::default()
                },
            },
        },
        INPUT {
            r#type: INPUT_KEYBOARD,
            Anonymous: INPUT_0 {
                ki: KEYBDINPUT {
                    wVk: VIRTUAL_KEY(vk),
                    dwFlags: KEYEVENTF_KEYUP,
                    ..Default::default()
                },
            },
        },
    ]);
}

/// Named shortcut buttons from the phone. Returns false for unknown actions.
pub fn button_action(action: &str) -> bool {
    match action {
        "media_play_pause" | "media_next" | "media_prev" => key_press(action),
        // Win+PrtScn saves straight to Pictures\Screenshots.
        "screenshot" => send_combo(&[VK_LWIN.0, VK_SNAPSHOT.0]),
        "start_menu" => send_combo(&[VK_LWIN.0]),
        "alt_tab" => send_combo(&[VK_MENU.0, VK_TAB.0]),
        "copy" => send_combo(&[VK_CONTROL.0, 0x43]),
        "paste" => send_combo(&[VK_CONTROL.0, 0x56]),
        "show_desktop" => send_combo(&[VK_LWIN.0, 0x44]),
        // Ctrl+Shift+Esc opens Task Manager directly (no secure-desktop menu).
        "task_manager" => send_combo(&[VK_CONTROL.0, VK_SHIFT.0, VK_ESCAPE.0]),
        _ => return false,
    }
    true
}

/// Presses every key in order, then releases them in reverse — one
/// on-screen-keyboard stroke such as `[Shift, A]` or `[Ctrl, Alt, Del]`.
pub fn key_combo(vks: &[u16]) {
    let vks: Vec<u16> = vks
        .iter()
        .copied()
        .filter(|&v| v != 0 && v < 0xFF)
        .take(6)
        .collect();
    send_combo(&vks);
}

/// Keys that need KEYEVENTF_EXTENDEDKEY to reach the right scan code.
fn is_extended(vk: u16) -> bool {
    matches!(
        vk,
        0x21..=0x28 | 0x2C | 0x2D | 0x2E | 0x5B | 0x5C | 0x5D | 0x6F | 0x90 | 0xA3 | 0xA5
    )
}

/// Moves the cursor to an absolute desktop position and optionally clicks.
pub fn pointer_abs(x: i32, y: i32, action: &str) {
    unsafe {
        let _ = windows::Win32::UI::WindowsAndMessaging::SetCursorPos(x, y);
    }
    let flags = match action {
        "down" => vec![MOUSEEVENTF_LEFTDOWN],
        "up" => vec![MOUSEEVENTF_LEFTUP],
        "click" => vec![MOUSEEVENTF_LEFTDOWN, MOUSEEVENTF_LEFTUP],
        "right_click" => vec![MOUSEEVENTF_RIGHTDOWN, MOUSEEVENTF_RIGHTUP],
        _ => return,
    };
    let inputs: Vec<INPUT> = flags
        .into_iter()
        .map(|f| INPUT {
            r#type: INPUT_MOUSE,
            Anonymous: INPUT_0 {
                mi: MOUSEINPUT {
                    dwFlags: f,
                    ..Default::default()
                },
            },
        })
        .collect();
    send(&inputs);
}

fn key_input(vk: u16, up: bool) -> INPUT {
    let mut flags = if up {
        KEYEVENTF_KEYUP
    } else {
        KEYBD_EVENT_FLAGS(0)
    };
    if is_extended(vk) {
        flags |= KEYEVENTF_EXTENDEDKEY;
    }
    INPUT {
        r#type: INPUT_KEYBOARD,
        Anonymous: INPUT_0 {
            ki: KEYBDINPUT {
                wVk: VIRTUAL_KEY(vk),
                dwFlags: flags,
                ..Default::default()
            },
        },
    }
}

fn send_combo(vks: &[u16]) {
    let inputs: Vec<INPUT> = vks
        .iter()
        .map(|&v| key_input(v, false))
        .chain(vks.iter().rev().map(|&v| key_input(v, true)))
        .collect();
    send(&inputs);
}

fn key_to_vk(key: &str) -> u16 {
    match key {
        "media_play_pause" => VK_MEDIA_PLAY_PAUSE.0,
        "media_next" => VK_MEDIA_NEXT_TRACK.0,
        "media_prev" => VK_MEDIA_PREV_TRACK.0,
        "vol_up" => VK_VOLUME_UP.0,
        "vol_down" => VK_VOLUME_DOWN.0,
        "vol_mute" => VK_VOLUME_MUTE.0,
        "escape" => VK_ESCAPE.0,
        "enter" => VK_RETURN.0,
        "space" => VK_SPACE.0,
        "tab" => VK_TAB.0,
        "backspace" => VK_BACK.0,
        "delete" => VK_DELETE.0,
        "left" => VK_LEFT.0,
        "right" => VK_RIGHT.0,
        "up" => VK_UP.0,
        "down" => VK_DOWN.0,
        _ => 0,
    }
}

/// Type arbitrary Unicode text (KEYEVENTF_UNICODE, layout independent).
pub fn type_text(text: &str) {
    let inputs: Vec<INPUT> = text
        .encode_utf16()
        .flat_map(|unit| {
            [KEYBD_EVENT_FLAGS(0), KEYEVENTF_KEYUP].map(|flag| INPUT {
                r#type: INPUT_KEYBOARD,
                Anonymous: INPUT_0 {
                    ki: KEYBDINPUT {
                        wScan: unit,
                        dwFlags: KEYEVENTF_UNICODE | flag,
                        ..Default::default()
                    },
                },
            })
        })
        .collect();
    if !inputs.is_empty() {
        send(&inputs);
    }
}
