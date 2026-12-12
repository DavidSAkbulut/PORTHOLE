<p align="center">
  <img src="assets/banner.svg" alt="PORTHOLE — Android Desktop Companion" width="100%"/>
</p>

<p align="center">
  Turn your Android phones and tablets into a second screen, system monitor,<br/>
  touchpad, on-screen keyboard and control deck for your Windows PC — several at once.
</p>

<p align="center">
  <a href="https://github.com/DavidSAkbulut/PORTHOLE/releases/latest">
    <img src="https://img.shields.io/github/v/release/DavidSAkbulut/PORTHOLE?color=4fc3a1&label=Release" alt="Latest Release"/>
  </a>
  <a href="https://github.com/DavidSAkbulut/PORTHOLE/actions/workflows/ci-rust.yml">
    <img src="https://github.com/DavidSAkbulut/PORTHOLE/actions/workflows/ci-rust.yml/badge.svg" alt="CI Rust"/>
  </a>
  <a href="https://github.com/DavidSAkbulut/PORTHOLE/actions/workflows/ci-android.yml">
    <img src="https://github.com/DavidSAkbulut/PORTHOLE/actions/workflows/ci-android.yml/badge.svg" alt="CI Android"/>
  </a>
  <a href="LICENSE">
    <img src="https://img.shields.io/badge/License-MIT-teal.svg" alt="License: MIT"/>
  </a>
  <a href="#platform-support">
    <img src="https://img.shields.io/badge/PC-Windows%2010%2F11-blue" alt="Platform: Windows"/>
  </a>
</p>

---

**Website:** [davidsakbulut.github.io/PORTHOLE](https://davidsakbulut.github.io/PORTHOLE/)

## Screenshots

<p align="center">
  <img src="docs/images/screen-home.svg" width="160" alt="Home screen — connection status and all feature tiles"/>
  &nbsp;
  <img src="docs/images/screen-display.svg" width="160" alt="Display mode — Win+P mode picker with live JPEG stream"/>
  &nbsp;
  <img src="docs/images/screen-touchpad.svg" width="160" alt="Remote Input — touchpad, scroll strip, mouse buttons and on-screen keyboard"/>
</p>
<p align="center">
  <sub>Home &nbsp;·&nbsp; Display (live stream) &nbsp;·&nbsp; Remote Input (touchpad + keyboard)</sub>
</p>

<p align="center">
  <img src="docs/images/screen-health.svg" width="160" alt="System Health — CPU chart, RAM/disk/network gauges and process list"/>
  &nbsp;
  <img src="docs/images/screen-deck.svg" width="160" alt="Control Deck — media playback, volume, brightness and quick-action buttons"/>
  &nbsp;
  <img src="docs/images/screen-camera.svg" width="160" alt="Camera streaming — phone camera to PC with optional mic"/>
</p>
<p align="center">
  <sub>System Health &nbsp;·&nbsp; Control Deck &nbsp;·&nbsp; Camera streaming (new in v1.2)</sub>
</p>

<p align="center">
  <img src="docs/images/pc-agent.png" width="320" alt="PORTHOLE Agent on Windows: connection choice, pairing QR and two connected phones"/>
</p>
<p align="center">
  <sub>PC agent with two phones connected (QR and addresses blurred)</sub>
</p>

---

## Website & QR

<p align="center">
  <a href="https://davidsakbulut.github.io/PORTHOLE/">
    <img src="assets/qr-website.svg" width="140" alt="QR code — davidsakbulut.github.io/PORTHOLE"/>
  </a>
  <br/>
  <sub><a href="https://davidsakbulut.github.io/PORTHOLE/">davidsakbulut.github.io/PORTHOLE</a></sub>
</p>

---

## Download

| Platform | File | Notes |
|----------|------|-------|
| Windows | `PORTHOLE_x64_en-US.msi` | MSI installer, recommended |
| Windows | `PORTHOLE_x64-setup.exe` | NSIS portable installer |
| Android | `app-release.apk` | Sideload (API 23+, Android 6+) |

**[→ Latest Release](https://github.com/DavidSAkbulut/PORTHOLE/releases/latest)**

**Android sideload:**
```bash
adb install app-release.apk
```

> **Note:** *Extend* and *Second screen only* need a second display on the PC — a monitor or a virtual display (IddCx) driver such as the open-source [Virtual Display Driver](https://github.com/VirtualDrivers/Virtual-Display-Driver), which **ships with the PC agent** and is installed by the setup (one UAC prompt). Without one the phone mirrors the PC screen (*Duplicate*) and says why; the agent's **Ekran** tab shows what the PC supports.

---

## Features

| Screen | What it does |
|--------|--------------|
| **Home** | Animated status, **QR pairing with the camera**, menus, settings (pointer speed, haptics, keep screen on, auto-reconnect, forget pairing) |
| **Display** | Win+P modes — *PC screen only · Duplicate · Extend · Second screen only* — with the chosen screen streamed live (JPEG) and touch-to-click, long-press right click, drag |
| **System Health** | CPU, RAM, disk, I/O, network, swap and top processes; **close (kill) a process** after confirmation |
| **Remote Input** | Touchpad with scroll strip and left / middle / right click, and a **Windows-style on-screen keyboard** (F-keys, sticky Shift/Ctrl/Alt/Win, Caps Lock, arrows, Home/End/PgUp/PgDn) plus a Unicode text sender |
| **Control Deck** | Play/Pause, Next, master volume, screen brightness, mute on/off, screenshot, lock PC, calculator open/close, Start menu, Alt+Tab, keyboard backlight* |
| **Camera** | Front or back camera streamed to the PC with a live preview on the phone; on Windows 11 the PC sees it as a webcam, **PORTHOLE Camera**, in every app (Teams, Zoom, Meet, OBS, browsers); the PC agent's **Kamera** tab previews it and can start, stop and flip it. Keeps running with PORTHOLE in the background |
| **Microphone** | Phone microphone with echo cancelling and a level meter; not played on the PC speakers by default (no feedback howl). Install a virtual cable (*CABLE Input*, picked automatically) to use the phone as a microphone in Zoom / Teams / Discord |

\* Windows has no vendor-neutral keyboard-backlight API; the phone explains this instead of failing silently.

## PC agent

The desktop app is only the **agent**: one window with the connection choice
(**Wi-Fi · USB · Bluetooth**), the pairing QR code and the connected phones.
Minimising or closing it hides it to the **system tray**; *Çıkış* in the tray menu quits.

```
Phone ── QR scan ──► porthole://pair?t=wifi|usb|bluetooth&host=…&port=7437&token=…
Phone ══ WebSocket ws://host:7437/ws?token=… ══► Agent  (JSON events + JPEG frames)
```

| Link | How it works |
|------|--------------|
| **Wi-Fi** | Phone and PC on the same network; the QR carries the PC's LAN IP |
| **USB** | The agent runs `adb reverse tcp:7437 tcp:7437`; needs USB debugging and Android platform-tools |
| **Bluetooth** | RFCOMM server with an SDP record on the PC; the phone bridges it to the same WebSocket. Pair the devices when Windows/Android asks. Slower, so Display streaming is best over Wi-Fi/USB |

Every connection needs the secret token from the QR code; *Eşleşmeyi sıfırla* issues a new one.

## Several phones at once

Any number of phones can be connected to one PC at the same time, each with its own job —
for example a tablet as the **second screen** and a phone as **mouse and keyboard**.

1. Show the QR code in the PC agent and scan it with the first phone, then the second.
   Phones may use different links: pick another link in the agent and scan its new QR code —
   phones that are already connected stay connected.
2. Use each phone for what you want; input from all phones reaches the PC.

| Situation | Behaviour |
|-----------|-----------|
| Several USB phones | The agent sets up `adb reverse` for **each** attached device |
| Two phones start Display | The **first** one decides the Win+P mode; the next ones see the same picture and are told who set it. When the first stops or disconnects, the mode is free again |
| Device list on the PC | Shows each phone with its link (Wi-Fi / USB / Bluetooth) and role (**EKRAN**, **FARE / KLAVYE**, or **KONTROL**) |

---

## Quick Start

### Requirements

| Tool | Version |
|------|---------|
| Rust | 1.85+ (edition 2024) |
| Node.js | 22+ |
| JDK | 17+ (Android build) |
| Android SDK | compileSdk 36 |
| adb (platform-tools) | only for the USB link |

### Build & Run

```bash
# PC agent (Windows)
cd apps/desktop
npm install
npx tauri dev            # or: npx tauri build

# Agent without the window (logs to the console)
cargo run -p agent-core --example headless

# Android APK
cd apps/android
./gradlew assembleDebug  # app/build/outputs/apk/debug/app-debug.apk
```

### Checks

```bash
cargo fmt --all --check
cargo clippy --workspace --all-targets --all-features -- -D warnings
cargo test --workspace
cd apps/desktop && npm run typecheck && npm run lint
cd apps/android && ./gradlew lint testDebugUnitTest
```

---

## Repository Layout

```
PORTHOLE/
├── apps/
│   ├── desktop/        # Tauri 2 PC agent window: QR, connection status, tray (React/TS)
│   └── android/        # Kotlin + Compose app (min API 23)
├── crates/
│   ├── agent-core      # WebSocket server, pairing token + QR link, commands,
│   │                   # Display stream, Bluetooth RFCOMM bridge
│   ├── platform        # Windows: volume/mute, brightness, lock, Win+P topology,
│   │                   # monitors, process kill, calculator
│   ├── display         # Screen capture (GDI) → JPEG
│   ├── input           # Mouse, keyboard, key combos, absolute pointer (SendInput)
│   ├── monitoring      # CPU / RAM / disk / network / processes (sysinfo)
│   ├── media           # Now playing (Windows SMTC)
│   ├── transport       # mDNS advertisement
│   ├── protocol, security, automation   # not used by the current agent
├── site/              # Website (GitHub Pages): static HTML/CSS/JS
├── docs/brand/         # Icon sources: render_icon.py, make_vectors.py
└── docs/design/        # Original Android UI mockup
```

---

## Platform Support

The PC agent targets **Windows 10/11**. The crates build on Linux and macOS (CI runs
tests there), but system controls, screen capture and Bluetooth are Windows-only today.

| Feature | Windows |
|---------|---------|
| Wi-Fi / USB / Bluetooth link | ✅ |
| Display (Win+P mode + live stream) | ✅ — Extend / Second screen only need a second display or a virtual display driver |
| System Health + process kill | ✅ |
| Mouse, on-screen keyboard, Unicode text | ✅ |
| Volume, mute, brightness, lock, calculator, Start, Alt+Tab, screenshot | ✅ — brightness needs a laptop panel or a DDC/CI monitor |
| Keyboard backlight | ❌ no vendor-neutral Windows API |

---

## Roadmap

| Version | Milestone |
|---------|-----------|
| ✅ **v1.0.1** | Build and CI fixes, Android UI redesign |
| ✅ **v1.1.0** | Agent-only PC app with QR pairing, Bluetooth, Display modes, process kill, on-screen keyboard, new icon, several phones at once |
| ✅ **v1.2.0** | Camera streaming (phone → PC), microphone & speaker audio bridge, cursor flicker fix |
| ✅ **v1.2.1** | Display start fix, single-screen Duplicate/Extend fallback, front/back camera, separate Camera & Microphone screens, camera preview and control in the PC agent |
| ✅ **v1.2.2** | Phone camera as a Windows webcam (PORTHOLE Camera), background camera/mic service, green picture fix |
| **v2.0** | **Dosya transferi** — PC↔Phone drag-and-drop / share-sheet file exchange over the existing transport (Wi-Fi · USB · Bluetooth); progress bar, resume on disconnect |
| **v3.0** | **Android sunucu modu** — telefon hem istemci hem sunucu olabilir; iki telefon arasında doğrudan bağlantı, PC aracı gerekmez; Android cihaz başka bir cihazın ikinci ekranına veya girişine ev sahipliği yapar |
| **v4.0** | **Sesli komut** — telefon mikrofonu aracılığıyla konuşma tanıma; yerel on-device model (Whisper) ile PC'ye komut gönderme, uygulama açma, metin dikte etme ve özel makro tetikleme |
| **v5.0** | **Sesli asistan** — telefon üzerinden PC bağlamını anlayan, çalışan uygulamaları, açık pencereleri ve sistem durumunu görebilen ve doğal dille yönlendirilebilen tam entegre AI asistan |
| Future | Virtual display driver (IddCx) for a true second monitor, H.264/AV1 stream instead of JPEG, Linux/macOS PC agent |

---

## Contributing

Read [CONTRIBUTING.md](CONTRIBUTING.md). Branch strategy: `main`, `feature/*`, `fix/*`, `release/*`, `hotfix/*`. All PRs require CI + security scan. Driver and protocol changes are subject to additional review (see [CODEOWNERS](.github/CODEOWNERS)).

## Acknowledgements

- [Virtual Display Driver](https://github.com/VirtualDrivers/Virtual-Display-Driver) (MIT) ships with the PC agent for Extend.
- PORTHOLE Camera (`crates/vcam`) is adapted from [OwlMic](https://github.com/diveshpatil9104/owlmic)'s virtual camera (MIT, © 2026 Divesh Patil; see `crates/vcam/LICENSE-OWLMIC`).

## License

[MIT](LICENSE) © 2026 davidsakbulut
