//! Experimental: sends what this PC plays to the Echo Show, as raw 48 kHz stereo 16-bit PCM.
//!
//! It listens to a virtual cable when one is installed, so Windows can list the Show as its own speaker,
//! and to the default output otherwise.

use std::io::Write;
use std::time::{Duration, Instant};
use windows::Win32::Devices::FunctionDiscovery::PKEY_Device_FriendlyName;
use windows::Win32::Media::Audio::Endpoints::IAudioEndpointVolume;
use windows::Win32::Media::Audio::{
    eConsole, eRender, IAudioCaptureClient, IAudioClient, IMMDevice, IMMDeviceEnumerator, MMDeviceEnumerator, AUDCLNT_BUFFERFLAGS_SILENT,
    AUDCLNT_SHAREMODE_SHARED, AUDCLNT_STREAMFLAGS_AUTOCONVERTPCM, AUDCLNT_STREAMFLAGS_LOOPBACK, AUDCLNT_STREAMFLAGS_SRC_DEFAULT_QUALITY,
    DEVICE_STATE_ACTIVE, WAVEFORMATEX,
};
use windows::Win32::System::Com::{CoCreateInstance, CoInitializeEx, CoTaskMemFree, CLSCTX_ALL, COINIT_MULTITHREADED, STGM_READ};

const RATE: u32 = 48_000;
const FRAME: u16 = 4;
/// From endpointvolume.h.
const ENDPOINT_HARDWARE_SUPPORT_VOLUME: u32 = 1;
/// Windows keeps this much while the network is busy, then drops the oldest: late sound is worse than a gap.
const BUFFER_100NS: i64 = 200 * 10_000;
/// Sent while the PC is silent, so both ends notice when the other has gone.
const KEEPALIVE: Duration = Duration::from_millis(500);

/// Streams until the Show hangs up or `on` says to stop.
pub fn stream(mut out: Box<dyn Write + Send>, on: impl Fn() -> bool) -> std::io::Result<()> {
    out.write_all(b"HTTP/1.1 200 OK\r\nContent-Type: application/octet-stream\r\nCache-Control: no-store\r\nConnection: close\r\n\r\n")?;
    out.flush()?;
    unsafe {
        let _ = CoInitializeEx(None, COINIT_MULTITHREADED);
    }
    let silence = vec![0u8; RATE as usize / 100 * FRAME as usize];
    let mut pcm = Vec::new();
    while on() {
        // Opened again whenever the output changes or is unplugged.
        let capture = Capture::open().ok();
        let (mut sent, mut checked) = (Instant::now(), Instant::now());
        while on() {
            let ok = capture.as_ref().is_some_and(|c| c.read(&mut pcm).is_ok());
            if pcm.is_empty() && sent.elapsed() > KEEPALIVE {
                pcm.extend_from_slice(&silence);
            }
            if !pcm.is_empty() {
                out.write_all(&pcm)?;
                out.flush()?;
                pcm.clear();
                sent = Instant::now();
            }
            if checked.elapsed() > Duration::from_secs(2) {
                checked = Instant::now();
                if !ok || source().ok().map(|s| s.id) != capture.as_ref().map(|c| c.id.clone()) {
                    break;
                }
            }
            std::thread::sleep(Duration::from_millis(5));
        }
    }
    Ok(())
}

/// Whether `capture` still listens to the output it would pick now.
pub fn current(capture: &Capture) -> bool {
    source().is_ok_and(|s| s.id == capture.id)
}

struct Source {
    device: IMMDevice,
    id: String,
    cable: bool,
}

/// The virtual audio driver by name, or any output the user renamed to "Echo Show".
fn is_cable(name: &str) -> bool {
    let name = name.to_ascii_lowercase();
    ["echo show", "virtual audio driver"].iter().any(|n| name.contains(n))
}

fn source() -> windows::core::Result<Source> {
    unsafe {
        let devices: IMMDeviceEnumerator = CoCreateInstance(&MMDeviceEnumerator, None, CLSCTX_ALL)?;
        let id = |device: &IMMDevice| -> windows::core::Result<String> {
            let raw = device.GetId()?;
            let id = raw.to_string().unwrap_or_default();
            CoTaskMemFree(Some(raw.0 as _));
            Ok(id)
        };
        let outputs = devices.EnumAudioEndpoints(eRender, DEVICE_STATE_ACTIVE)?;
        for i in 0..outputs.GetCount()? {
            let device = outputs.Item(i)?;
            let name = device.OpenPropertyStore(STGM_READ).and_then(|p| p.GetValue(&PKEY_Device_FriendlyName)).map(|v| v.to_string());
            if name.is_ok_and(|n| is_cable(&n)) {
                return Ok(Source { id: id(&device)?, device, cable: true });
            }
        }
        let device = devices.GetDefaultAudioEndpoint(eRender, eConsole)?;
        Ok(Source { id: id(&device)?, device, cable: false })
    }
}

pub struct Capture {
    id: String,
    client: IAudioClient,
    packets: IAudioCaptureClient,
    /// For the cable, Windows' volume is the Show's. The flag says the device does its own volume, which the
    /// capture then lacks; otherwise Windows has already applied it. Mute is never in the capture.
    volume: Option<(IAudioEndpointVolume, bool)>,
}

impl Capture {
    pub fn open() -> windows::core::Result<Capture> {
        let Source { device, id, cable } = source()?;
        let format = WAVEFORMATEX {
            wFormatTag: 1, // PCM
            nChannels: 2,
            nSamplesPerSec: RATE,
            nAvgBytesPerSec: RATE * FRAME as u32,
            nBlockAlign: FRAME,
            wBitsPerSample: 16,
            cbSize: 0,
        };
        unsafe {
            let client: IAudioClient = device.Activate(CLSCTX_ALL, None)?;
            let flags = AUDCLNT_STREAMFLAGS_LOOPBACK | AUDCLNT_STREAMFLAGS_AUTOCONVERTPCM | AUDCLNT_STREAMFLAGS_SRC_DEFAULT_QUALITY;
            client.Initialize(AUDCLNT_SHAREMODE_SHARED, flags, BUFFER_100NS, 0, &format, None)?;
            let packets = client.GetService()?;
            client.Start()?;
            let volume = if cable { device.Activate::<IAudioEndpointVolume>(CLSCTX_ALL, None).ok() } else { None };
            let volume = volume.map(|v| {
                let own = v.QueryHardwareSupport().unwrap_or(0) & ENDPOINT_HARDWARE_SUPPORT_VOLUME != 0;
                (v, own)
            });
            Ok(Capture { id, client, packets, volume })
        }
    }

    /// Adds everything played since the last call.
    pub fn read(&self, pcm: &mut Vec<u8>) -> windows::core::Result<()> {
        let start = pcm.len();
        unsafe {
            while self.packets.GetNextPacketSize()? > 0 {
                let (mut data, mut frames, mut flags) = (std::ptr::null_mut(), 0, 0);
                self.packets.GetBuffer(&mut data, &mut frames, &mut flags, None, None)?;
                let bytes = frames as usize * FRAME as usize;
                if flags & AUDCLNT_BUFFERFLAGS_SILENT.0 as u32 != 0 {
                    pcm.resize(pcm.len() + bytes, 0);
                } else {
                    pcm.extend_from_slice(std::slice::from_raw_parts(data, bytes));
                }
                self.packets.ReleaseBuffer(frames)?;
            }
            if let (Some((v, own)), true) = (&self.volume, pcm.len() > start) {
                let muted = v.GetMute().is_ok_and(|m| m.as_bool());
                let db = if *own { v.GetMasterVolumeLevel().unwrap_or(0.0) } else { 0.0 };
                if muted || db < 0.0 {
                    scale(&mut pcm[start..], if muted { 0.0 } else { 10f32.powf(db / 20.0) });
                }
            }
        }
        Ok(())
    }
}

impl Drop for Capture {
    fn drop(&mut self) {
        unsafe {
            let _ = self.client.Stop();
        }
    }
}

fn scale(pcm: &mut [u8], gain: f32) {
    for s in pcm.as_chunks_mut::<2>().0 {
        *s = ((i16::from_le_bytes(*s) as f32 * gain) as i16).to_le_bytes();
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::sync::Arc;

    #[test]
    fn picks_virtual_cables_by_name() {
        assert!(is_cable("Speakers (Virtual Audio Driver by MTT)"));
        assert!(is_cable("Echo Show (Something)"));
        assert!(!is_cable("Speakers (Realtek(R) Audio)"));
    }

    #[test]
    fn scales_samples() {
        let mut pcm: Vec<u8> = [1000i16, -1000].iter().flat_map(|s| s.to_le_bytes()).collect();
        scale(&mut pcm, 0.5);
        assert_eq!(pcm, [500i16, -500].iter().flat_map(|s| s.to_le_bytes()).collect::<Vec<u8>>());
    }

    struct Sink(Arc<std::sync::Mutex<Vec<u8>>>, usize);
    impl Write for Sink {
        fn write(&mut self, b: &[u8]) -> std::io::Result<usize> {
            let mut v = self.0.lock().unwrap();
            if v.len() > self.1 {
                return Err(std::io::ErrorKind::BrokenPipe.into());
            }
            v.extend_from_slice(b);
            Ok(b.len())
        }
        fn flush(&mut self) -> std::io::Result<()> {
            Ok(())
        }
    }

    /// Silence still sends keepalives, a hang-up ends the stream, and so does turning it off.
    #[test]
    fn stream_ends_when_the_show_leaves_or_it_is_turned_off() {
        let got = Arc::new(std::sync::Mutex::new(Vec::new()));
        assert!(stream(Box::new(Sink(got.clone(), 1_000)), || true).is_err());
        assert!(got.lock().unwrap().starts_with(b"HTTP/1.1 200 OK"));
        assert!(stream(Box::new(Sink(Default::default(), usize::MAX)), || false).is_ok());
    }
}
