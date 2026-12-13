#![cfg_attr(not(debug_assertions), windows_subsystem = "windows")]

fn main() {
    // `--install-vdd [dir]`: installs the bundled virtual display driver and
    // exits (used by the installer and by the agent's own elevated retry).
    let args: Vec<String> = std::env::args().collect();
    // Before anything user-visible, including the elevated install runs.
    porthole_desktop_lib::init_language();
    // `--install-devices` / `--install-camera`: display driver and webcam in one
    // elevated run (installer hook, first start, Kamera tab).
    if args
        .iter()
        .any(|a| a == "--install-devices" || a == "--install-camera")
    {
        std::process::exit(porthole_desktop_lib::install_devices_cli(&args));
    }
    if let Some(i) = args.iter().position(|a| a == "--install-vdd") {
        std::process::exit(porthole_desktop_lib::install_vdd_cli(
            args.get(i + 1).map(String::as_str),
        ));
    }
    porthole_desktop_lib::run();
}
