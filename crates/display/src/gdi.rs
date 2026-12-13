use anyhow::{Result, bail};
use i18n::tr;
use platform::Monitor;
use windows::Win32::Graphics::Gdi::{
    BI_RGB, BITMAPINFO, BITMAPINFOHEADER, BitBlt, CreateCompatibleBitmap, CreateCompatibleDC,
    DIB_RGB_COLORS, DeleteDC, DeleteObject, GetDC, GetDIBits, ReleaseDC, SRCCOPY, SelectObject,
};

/// Copies the monitor's pixels with BitBlt and returns tightly packed RGB.
/// CAPTUREBLT is intentionally omitted: it instructs DWM to momentarily hide
/// the hardware cursor during capture, causing the visible flicker the user
/// reports. Without it DWM never touches the cursor, so the screen stays stable.
pub fn capture(m: &Monitor) -> Result<(u32, u32, Vec<u8>)> {
    let (w, h) = (m.width, m.height);
    if w == 0 || h == 0 {
        bail!(tr!("invalid monitor size", "geçersiz monitör boyutu"));
    }
    unsafe {
        let screen = GetDC(None);
        let mem = CreateCompatibleDC(screen);
        let bmp = CreateCompatibleBitmap(screen, w, h);
        let old = SelectObject(mem, bmp);
        let blit = BitBlt(mem, 0, 0, w, h, screen, m.x, m.y, SRCCOPY);

        let mut info = BITMAPINFO {
            bmiHeader: BITMAPINFOHEADER {
                biSize: std::mem::size_of::<BITMAPINFOHEADER>() as u32,
                biWidth: w,
                biHeight: -h, // top-down rows
                biPlanes: 1,
                biBitCount: 32,
                biCompression: BI_RGB.0,
                ..Default::default()
            },
            ..Default::default()
        };
        let mut bgra = vec![0u8; (w * h * 4) as usize];
        let lines = GetDIBits(
            mem,
            bmp,
            0,
            h as u32,
            Some(bgra.as_mut_ptr().cast()),
            &mut info,
            DIB_RGB_COLORS,
        );

        SelectObject(mem, old);
        let _ = DeleteObject(bmp);
        let _ = DeleteDC(mem);
        ReleaseDC(None, screen);

        blit?;
        if lines == 0 {
            bail!(tr!(
                "could not capture the screen",
                "ekran görüntüsü alınamadı"
            ));
        }
        let rgb = bgra
            .as_chunks::<4>()
            .0
            .iter()
            .flat_map(|p| [p[2], p[1], p[0]])
            .collect();
        Ok((w as u32, h as u32, rgb))
    }
}
