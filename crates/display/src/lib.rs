//! Screen capture for the phone's "Display" mode: grabs one monitor and
//! encodes it as a downscaled JPEG frame.

use anyhow::Result;
use image::{ImageBuffer, Rgb, codecs::jpeg::JpegEncoder, imageops::FilterType};
pub use platform::Monitor;

#[cfg(target_os = "windows")]
mod gdi;

/// Longest edge of a streamed frame, in pixels.
pub const MAX_EDGE: u32 = 1280;
pub const JPEG_QUALITY: u8 = 70;

/// Frame size and quality for a slow link (Bluetooth).
pub const SLOW_EDGE: u32 = 960;
pub const SLOW_QUALITY: u8 = 45;

/// Captures `monitor` as a JPEG of at most `max_edge` pixels at `quality`.
pub fn capture_jpeg_with(monitor: &Monitor, max_edge: u32, quality: u8) -> Result<Vec<u8>> {
    let (w, h, rgb) = capture_rgb(monitor)?;
    encode_with(w, h, rgb, max_edge, quality)
}

/// Captures `monitor` and returns a JPEG no larger than [`MAX_EDGE`].
pub fn capture_jpeg(monitor: &Monitor) -> Result<Vec<u8>> {
    let (w, h, rgb) = capture_rgb(monitor)?;
    encode(w, h, rgb)
}

fn encode(w: u32, h: u32, rgb: Vec<u8>) -> Result<Vec<u8>> {
    encode_with(w, h, rgb, MAX_EDGE, JPEG_QUALITY)
}

fn encode_with(w: u32, h: u32, rgb: Vec<u8>, max_edge: u32, quality: u8) -> Result<Vec<u8>> {
    let img: ImageBuffer<Rgb<u8>, _> = ImageBuffer::from_raw(w, h, rgb)
        .ok_or_else(|| anyhow::anyhow!(i18n::tr!("corrupted frame", "bozuk kare")))?;
    let scale = (max_edge as f32 / w.max(h) as f32).min(1.0);
    let img = if scale < 1.0 {
        let (nw, nh) = ((w as f32 * scale) as u32, (h as f32 * scale) as u32);
        image::imageops::resize(&img, nw.max(1), nh.max(1), FilterType::Triangle)
    } else {
        img
    };
    let mut out = Vec::with_capacity(128 * 1024);
    JpegEncoder::new_with_quality(&mut out, quality).encode_image(&img)?;
    Ok(out)
}

#[cfg(target_os = "windows")]
fn capture_rgb(monitor: &Monitor) -> Result<(u32, u32, Vec<u8>)> {
    gdi::capture(monitor)
}

#[cfg(not(target_os = "windows"))]
fn capture_rgb(_monitor: &Monitor) -> Result<(u32, u32, Vec<u8>)> {
    anyhow::bail!(i18n::tr!(
        "screen capture is only supported on Windows",
        "ekran yakalama yalnızca Windows'ta destekleniyor"
    ))
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn encodes_and_downscales() {
        let (w, h) = (2560u32, 1440u32);
        let jpeg = encode(w, h, vec![40u8; (w * h * 3) as usize]).unwrap();
        let decoded = image::load_from_memory(&jpeg).unwrap();
        assert_eq!(decoded.width(), MAX_EDGE);
        assert_eq!(decoded.height(), 720);
    }
}
