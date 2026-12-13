//! Plays the phone's microphone (16-bit mono PCM) on a PC output device.
//!
//! Uses the classic waveOut API: Windows resamples to the device's mix
//! format, and any output can be chosen, including a virtual cable such as
//! "CABLE Input", which makes the phone show up as a microphone in other apps.

use anyhow::{Result, bail};
use i18n::tr;
use std::collections::VecDeque;
use std::sync::mpsc::{self, Receiver, RecvTimeoutError, Sender};
use std::time::Duration;
use windows::Win32::Media::Audio::{
    CALLBACK_NULL, HWAVEOUT, WAVE_FORMAT_PCM, WAVE_MAPPER, WAVEFORMATEX, WAVEHDR, WAVEOUTCAPSW,
    WHDR_DONE, waveOutClose, waveOutGetDevCapsW, waveOutGetNumDevs, waveOutOpen,
    waveOutPrepareHeader, waveOutReset, waveOutUnprepareHeader, waveOutWrite,
};

/// More queued chunks than this means we are falling behind: drop audio
/// instead of building up delay.
const MAX_QUEUED: usize = 12;

/// Names of the PC's audio outputs; the index is the waveOut device id.
pub fn output_devices() -> Vec<String> {
    let count = unsafe { waveOutGetNumDevs() };
    (0..count)
        .map(|id| {
            let mut caps = WAVEOUTCAPSW::default();
            let size = std::mem::size_of::<WAVEOUTCAPSW>() as u32;
            if unsafe { waveOutGetDevCapsW(id as usize, &mut caps, size) } != 0 {
                return tr!("Output {id}", "Çıkış {id}");
            }
            // WAVEOUTCAPSW is packed: copy the name out before borrowing it.
            let name = caps.szPname;
            let len = name.iter().position(|&c| c == 0).unwrap_or(name.len());
            String::from_utf16_lossy(&name[..len])
        })
        .collect()
}

/// A playing output. Dropping it stops playback and frees the device.
pub struct PcmPlayer {
    tx: Sender<Vec<u8>>,
}

impl PcmPlayer {
    /// Opens `device` (None = Windows default) for `rate` Hz mono 16-bit.
    pub fn open(device: Option<u32>, rate: u32) -> Result<Self> {
        let (tx, rx) = mpsc::channel::<Vec<u8>>();
        let (ready_tx, ready_rx) = mpsc::channel::<Result<()>>();
        std::thread::Builder::new()
            .name("porthole-mic-out".into())
            .spawn(move || run(device.unwrap_or(WAVE_MAPPER), rate, rx, ready_tx))?;
        match ready_rx.recv_timeout(Duration::from_secs(3)) {
            Ok(Ok(())) => Ok(Self { tx }),
            Ok(Err(e)) => Err(e),
            Err(_) => bail!(tr!(
                "could not open the audio output (timed out)",
                "ses çıkışı açılamadı (zaman aşımı)"
            )),
        }
    }

    /// Queues one chunk of little-endian 16-bit mono samples.
    pub fn play(&self, pcm: &[u8]) {
        let _ = self.tx.send(pcm.to_vec());
    }
}

struct Chunk {
    header: Box<WAVEHDR>,
    _data: Vec<u8>,
}

fn run(device: u32, rate: u32, rx: Receiver<Vec<u8>>, ready: Sender<Result<()>>) {
    let format = WAVEFORMATEX {
        wFormatTag: WAVE_FORMAT_PCM as u16,
        nChannels: 1,
        nSamplesPerSec: rate,
        nAvgBytesPerSec: rate * 2,
        nBlockAlign: 2,
        wBitsPerSample: 16,
        cbSize: 0,
    };
    let mut handle = HWAVEOUT::default();
    let code = unsafe { waveOutOpen(Some(&mut handle), device, &format, 0, 0, CALLBACK_NULL) };
    if code != 0 {
        let _ = ready.send(Err(anyhow::anyhow!(tr!(
            "could not open the audio output (code {code})",
            "ses çıkışı açılamadı (kod {code})"
        ))));
        return;
    }
    let _ = ready.send(Ok(()));

    let mut queue: VecDeque<Chunk> = VecDeque::new();
    let header_size = std::mem::size_of::<WAVEHDR>() as u32;
    loop {
        // Free buffers the device has finished with.
        while queue
            .front()
            .is_some_and(|c| c.header.dwFlags & WHDR_DONE != 0)
        {
            if let Some(mut done) = queue.pop_front() {
                unsafe { waveOutUnprepareHeader(handle, &mut *done.header, header_size) };
            }
        }
        match rx.recv_timeout(Duration::from_millis(50)) {
            Ok(mut data) if !data.is_empty() && queue.len() < MAX_QUEUED => {
                let mut header = Box::new(WAVEHDR {
                    lpData: windows::core::PSTR(data.as_mut_ptr()),
                    dwBufferLength: data.len() as u32,
                    ..Default::default()
                });
                unsafe {
                    if waveOutPrepareHeader(handle, &mut *header, header_size) == 0 {
                        if waveOutWrite(handle, &mut *header, header_size) == 0 {
                            queue.push_back(Chunk {
                                header,
                                _data: data,
                            });
                        } else {
                            waveOutUnprepareHeader(handle, &mut *header, header_size);
                        }
                    }
                }
            }
            Ok(_) | Err(RecvTimeoutError::Timeout) => {}
            Err(RecvTimeoutError::Disconnected) => break,
        }
    }
    unsafe {
        waveOutReset(handle);
        for mut chunk in queue.drain(..) {
            waveOutUnprepareHeader(handle, &mut *chunk.header, header_size);
        }
        waveOutClose(handle);
    }
}
