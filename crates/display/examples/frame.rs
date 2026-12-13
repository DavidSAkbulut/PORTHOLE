//! Capture one frame of the primary monitor: `cargo run -p display --example frame -- out.jpg`
fn main() -> anyhow::Result<()> {
    let out = std::env::args()
        .nth(1)
        .unwrap_or_else(|| "frame.jpg".into());
    let monitor = platform::monitors().into_iter().next().expect("no monitor");
    let started = std::time::Instant::now();
    let jpeg = display::capture_jpeg(&monitor)?;
    println!("{} bytes in {:?}", jpeg.len(), started.elapsed());
    std::fs::write(out, jpeg)?;
    Ok(())
}
