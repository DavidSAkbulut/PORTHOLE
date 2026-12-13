# Changelog

All notable changes to PORTHOLE will be documented in this file.

The format is based on [Keep a Changelog](https://keepachangelog.com/en/1.1.0/),
and this project adheres to [Semantic Versioning](https://semver.org/spec/v2.0.0.html).

## [1.3.0] - 2026-12-13

### Added
- **English and Turkish**: the phone app and the PC agent are now in English by default, with
  Turkish as a full second language. The phone app follows the phone's language and has a
  Language setting (System default / English / Türkçe) on the Home screen; the PC agent has a
  language picker in its header and remembers the choice.
- **Task Manager** button in Control Deck (sends Ctrl+Shift+Esc to the PC).

### Changed
- The Bluetooth link to the PC is opened first and the app connects only once the PC has
  answered, so a failed Bluetooth connection shows the real reason (every attempt's error)
  instead of "Failed to connect to /127.0.0.1:…".

### Removed
- The Keyboard light button in Control Deck: Windows has no common way to control it.

## [1.2.2] - 2026-12-11

Re-released: the earlier 1.2.2 builds crashed on opening (the first was also signed with a
throwaway key); this build replaces them.

### Added
- **Three screens**: two phones can extend the PC at once, each onto its own virtual monitor
  (PC + 2 phones). The virtual display driver is set up for two monitors; the agent puts as
  many on the desktop as phones extend and takes the rest off, and hands the screens out again
  when a phone joins or leaves. A third phone shows the first phone's screen
- The PC agent writes its log to `%APPDATA%\PORTHOLE\agent.log`
- **The phone as a real webcam on the PC**: *PORTHOLE Camera*, a Windows 11 Media Foundation
  virtual camera (`crates/vcam`, adapted from [OwlMic](https://github.com/diveshpatil9104/owlmic)'s
  MIT-licensed `owlmic-vcam`). Windows' camera service loads `porthole_vcam.dll` for every app
  (Camera, Teams, Zoom, Meet, OBS, browsers); the agent decodes the phone's frames, fits them into
  1280 x 720 NV12 and writes them into a shared frame ring, only while an app has the camera open.
  Without a phone the camera shows a black picture
- A crash is saved on the phone and shown, ready to copy, the next time PORTHOLE opens
- The installer sets up the virtual display driver and PORTHOLE Camera together in one UAC prompt
  (`porthole-desktop.exe --install-devices`); the agent offers whatever is missing once on first
  start, and the **Kamera** tab shows the camera's state with a *Sanal kamerayı kur* button
- **Camera and microphone keep running in the background** on the phone: a foreground service
  (types `camera|microphone`) starts when the phone connects, as Android requires

### Fixed
- **Bluetooth link dropped ("Bluetooth bağlantısı koptu")**: the camera (about 2 MB/s) and the
  screen stream overran the link (about 0.2 MB/s) until the WebSocket gave up. Over Bluetooth
  the camera now sends 4 small frames a second, the screen 2, old media frames are dropped
  instead of queued, and the error says why the link ended
- Bluetooth falls back to an unauthenticated RFCOMM socket when the secure one is refused
- **Bluetooth could not reach the PC**: the pairing QR code now carries the bridge's RFCOMM
  channel (`ch=`), and the phone connects to it directly when it cannot find the service by
  SDP. The error lists every attempt. Scan the Bluetooth QR code again once
- **The MSI did not install the virtual display driver or PORTHOLE Camera**: it now runs the
  same device setup as the NSIS installer, elevated, before it finishes
- **The app crashed on every start (since 1.2.1)**: the view model started its camera and
  microphone coroutines before the camera controller field was set, so `CameraController.frames`
  was read from a null field. The start-up code now runs after every field is initialised
- **The app crashed right after opening (first 1.2.2 build)**: the background camera/microphone service was
  started with `startForegroundService`, and Android kills the app when such a service cannot go
  to the foreground. It is now started as a plain service and simply stays in the background
  when Android refuses; its notification uses a plain status-bar icon
- **"App not installed" / signature error when updating**: release APKs were signed with a
  throwaway debug key made on each CI run, so every release had a different signature. Releases
  are now signed with one permanent key (CN=DavidSAkbulut). Remove the old app once before
  installing this build; later updates install over it
- **Green camera picture** on some phones (Xiaomi): CameraX's RGBA converter is no longer used; the
  YUV planes are packed into NV21 by hand (any row / pixel stride), rotated upright and encoded
  with `YuvImage`. Empty frames from a muted camera are detected and reported on the phone
- Camera stream raised to 1280 x 960 at up to 20 fps

## [1.2.1] - 2026-12-11

### Fixed
- **Display never started**: the phone expected screen frames prefixed with `0x01` but the agent
  sent bare JPEGs, so every frame was dropped. The agent now prefixes frames, and the phone also
  accepts bare JPEGs from older agents
- **Duplicate failed with "kod 31" on a single-screen PC**: Windows cannot clone onto a display that
  does not exist. With one screen the agent no longer calls `SetDisplayConfig`; the phone simply
  mirrors the PC screen
- **Extend / Second screen only without a second display**: instead of an error, the phone mirrors
  the PC screen and is told a virtual display (IddCx) driver is needed; installed virtual display
  adapters are detected and switched on by applying Extend
- **Microphone closed the app**: `RECORD_AUDIO` was never requested at runtime and the blocking
  `AudioRecord.read` ran on the main thread. The permission is now asked for, recording runs on
  `Dispatchers.IO`, and a busy or refused microphone shows a message instead of crashing
- **PC never saw the camera**: the agent ignored binary messages from the phone. Camera frames
  (`0x02`) and microphone audio (`0x04`) are now received
- **Black / garbled camera frames**: the YUV→JPEG conversion read an already-drained buffer; frames
  now use CameraX RGBA output, are rotated upright, downscaled to 960 px and capped at 15 fps
  (replaced in 1.2.2, which packs the YUV planes itself)

### Added
- **Front / back camera** choice on the phone, with a live preview
- **Separate Camera and Microphone screens** (bottom bar and Home menu)
- **PC agent tabs** *Bağlantı · Ekran · Kamera · Mikrofon*: live camera preview with fps,
  start / stop and front / back from the PC; microphone start / stop with a level meter and
  a choice of PC output (a virtual cable such as *CABLE Input* makes the phone a microphone for
  other apps); display tab shows whether Extend is possible and links the virtual display driver
- Protocol: `camera_state` / `mic_state` (phone → PC), `camera_control` / `mic_control` (PC → phone)
- **Virtual Display Driver bundled**: the signed, MIT-licensed
  [Virtual Display Driver](https://github.com/VirtualDrivers/Virtual-Display-Driver) 26.12.3
  (IddCx, driver-only package, SHA-256 of the release zip
  `9238068c…c066`) ships in the agent's `vdd/` folder. The NSIS installer installs it after
  copying the agent (one UAC prompt, via `porthole-desktop.exe --install-vdd`); MSI or portable
  users get the same prompt once on the agent's first start, and the **Ekran** tab has a
  *Sanal ekranı kur* button. The virtual monitor stays off until the phone asks for Extend, and
  the PC's previous screen layout is restored when the phone stops

### Changed
- **No more feedback howl from the microphone**: the phone microphone is no longer played on
  the PC speakers by default. It plays only on an output the user picks; a virtual cable
  (*CABLE Input*) is selected automatically when installed. The phone records with
  `VOICE_COMMUNICATION` plus echo cancelling, noise suppression and gain control where available

## [1.2.0] - 2026-12-11

### Added
- **Camera streaming**: Phone camera → PC as a live JPEG stream (~10 fps) via the existing
  transport; binary framing with prefix byte `0x02`
- **Microphone bridge**: Phone mic (PCM 16-bit 44100 Hz) streamed to PC (`0x04`); toggle
  on/off independently from the camera
- **Speaker bridge**: PC audio played back on phone (`0x03`); `SpeakerPlayer` with
  `AudioTrack` stream mode
- **Camera screen**: New CAMERA tab in bottom nav with start/stop and mic toggle
- Protocol events: `CameraStart/Stop`, `MicStart/Stop`, `SpeakerStart/Stop`
- `WsTransport.sendBinary(prefix, data)` for binary frame emission

### Fixed
- **Cursor flicker on PC** during Display stream: removed `CAPTUREBLT` from `BitBlt` call
  in `gdi.rs`; DWM was momentarily hiding the hardware cursor during capture

## [1.1.0] - 2026-12-10

### Changed
- PC app is now only the agent: QR code + connection status, Wi-Fi / USB / Bluetooth choice,
  hides to the system tray when minimised or closed; styled like the Android app
- Android Home holds the menus and general settings; pairing is done by scanning the PC's QR code
- Connections require the pairing token from the QR code (`401` otherwise)
- New animated app icon (brass porthole + radar sweep) for Android (adaptive, themed, animated
  splash on Android 12+) and Windows (installer, tray, window)

### Added
- Bluetooth transport: RFCOMM/SDP bridge on the PC, loopback bridge on Android
- Display: Win+P topology (PC only / duplicate / extend / second screen only) and live
  JPEG stream with touch control
- System Health: close a process from the phone (system processes are protected)
- Remote Input: Windows-style on-screen keyboard with sticky modifiers; middle click
- Control Deck: master volume and brightness sliders backed by the PC, mute toggle, lock
  (LockWorkStation), calculator toggle, Start menu, Alt+Tab, screenshot (Win+PrtScn)

- Several phones at once: per-device `adb reverse` for USB, the first phone to start Display
  owns the Win+P mode (others mirror it), device list shows each phone's link and role

### Removed
- Developer and Automation screens, GitHub CI widget, mDNS host picker

## [1.0.1] - 2026-12-10

### Fixed
- Android: app crashed on launch — Kotlin package did not match the manifest namespace
- Android: WebSocket reconnect never worked after the first disconnect; stale sockets could overwrite state
- Android: touchpad moved the cursor only a few pixels; deltas now arrive in desktop pixels
- Agent: scroll-down was ignored (negative wheel delta cast to `u32` saturated to 0)
- Agent: mDNS record carried no IP address, so discovered hosts were unreachable
- Agent: `start_agent` rejected the desktop UI's partial config, so the agent never started
- Desktop UI: snapshots were ignored (`type` vs `msg_type`) and the CSP blocked the agent WebSocket
- Build: vendored `protoc`, removed unused `rusqlite` (RUSTSEC-2026-0459), rustfmt/clippy clean
- CI: Linux WebKitGTK libraries, executable `gradlew`, audit `checks: write`, ESLint 9 config,
  removed the non-existent dashboard-editor job, release bundle paths, signed release APK

### Added
- Android UI redesign (navy / teal): connection bar, mode picker, Display, System Health,
  Remote Input, Control Deck, Developer & Automation, mDNS pairing dialog, `porthole://pair` deep link
- Live GitHub Actions status in the Developer screen
- Agent: `type_text` event and Ctrl+C / Ctrl+V / Alt+Tab / Win+D shortcuts
- `cargo run -p agent-core --example headless` to run the agent without the desktop UI

## [Unreleased]

### Added
- Initial project skeleton: Cargo workspace, Android module, dashboard editor
- Transport layer stubs: USB, Wi-Fi, Bluetooth HID
- Protocol definitions (Protobuf v3)
- Security layer: TLS 1.3, pairing flow stubs
- Display engine stubs (Windows: DXGI/WGC capture, H.264 encode)
- System Health monitoring crate (sysinfo-based)
- Remote Input handler stub (touchpad, keyboard, Bluetooth HID)
- Media & Control Deck stub
- Automation engine stub (Webhook, MQTT, Home Assistant)
- Dashboard Editor (React/TypeScript, Vite)
- Android Compose client skeleton
- Multi-language stubs: Turkish, English, German
- 6-mode icon set (SVG)
- GitHub Actions CI for Rust, Android, frontend
- Architecture Decision Records (ADR-001 through ADR-005)

[Unreleased]: https://github.com/DavidSAkbulut/android-desktop-companion/compare/HEAD
