//! The moving bars on the Show's Now playing page: how loud this PC's sound is from bass to treble, a few times a
//! second. Only these numbers leave the PC, never the sound.

use crate::audio::{self, Capture};
use std::f32::consts::PI;
use std::io::Write;
use std::time::{Duration, Instant};
use windows::Win32::System::Com::{CoInitializeEx, COINIT_MULTITHREADED};

/// Bytes in each message, one a bar; 255 is full height.
pub const BARS: usize = 24;
const EVERY: Duration = Duration::from_millis(40);
/// Samples looked at each time; a power of two. 43 ms of sound.
const WINDOW: usize = 2048;
const RATE: f32 = 48_000.0;
const LOWEST: f32 = 45.0;
const HIGHEST: f32 = 14_000.0;
/// Quieter than the loudest by this much is no bar at all.
const RANGE_DB: f32 = 48.0;
/// What counts as silence, so a quiet hiss isn't drawn as music.
const FLOOR_DB: f32 = -50.0;

/// Streams until the Show hangs up or `on` says to stop.
pub fn stream(mut out: Box<dyn Write + Send>, on: impl Fn() -> bool) -> std::io::Result<()> {
    out.write_all(b"HTTP/1.1 200 OK\r\nContent-Type: application/octet-stream\r\nCache-Control: no-store\r\nConnection: close\r\n\r\n")?;
    unsafe {
        let _ = CoInitializeEx(None, COINIT_MULTITHREADED);
    }
    let mut meter = Meter::default();
    let mut pcm = Vec::new();
    while on() {
        let capture = Capture::open().ok();
        let mut checked = Instant::now();
        while on() {
            // Opened again when the output changes or is unplugged.
            if checked.elapsed() > Duration::from_secs(3) {
                checked = Instant::now();
                if !capture.as_ref().is_some_and(audio::current) {
                    break;
                }
            }
            pcm.clear();
            if capture.as_ref().is_some_and(|c| c.read(&mut pcm).is_err()) {
                break;
            }
            out.write_all(&meter.next(&pcm))?;
            out.flush()?;
            std::thread::sleep(EVERY);
        }
    }
    Ok(())
}

struct Meter {
    recent: Vec<f32>,
    shown: [f32; BARS],
    /// The loudest lately, which is full height: the bars look the same at any volume.
    loudest: f32,
}

impl Default for Meter {
    fn default() -> Self {
        Meter { recent: vec![0.0; WINDOW], shown: [0.0; BARS], loudest: FLOOR_DB }
    }
}

impl Meter {
    /// The bars after this much more 16-bit stereo sound. They jump up and sink slowly.
    fn next(&mut self, pcm: &[u8]) -> [u8; BARS] {
        let mono = pcm.as_chunks::<4>().0.iter().map(|f| (i16::from_le_bytes([f[0], f[1]]) as f32 + i16::from_le_bytes([f[2], f[3]]) as f32) / 65_536.0);
        self.recent.extend(mono);
        if pcm.is_empty() {
            // Windows sends nothing at all while nothing plays.
            self.recent.extend([0.0; WINDOW / 4]);
        }
        self.recent.drain(..self.recent.len() - WINDOW);
        let now = spectrum(&self.recent);
        let peak = now.iter().copied().fold(FLOOR_DB, f32::max);
        self.loudest = peak.max(self.loudest - 0.15);
        for (shown, db) in self.shown.iter_mut().zip(now) {
            let height = if db <= FLOOR_DB { 0.0 } else { ((db - self.loudest) / RANGE_DB + 1.0).clamp(0.0, 1.0) };
            *shown = height.max(*shown - 0.07).max(0.0);
        }
        self.shown.map(|h| (h * 255.0) as u8)
    }
}

/// How loud each bar's share of the frequencies is, in dB. The shares widen towards the treble, as hearing does.
fn spectrum(samples: &[f32]) -> [f32; BARS] {
    let mut re: Vec<f32> = samples.iter().enumerate().map(|(i, s)| s * (0.5 - 0.5 * (2.0 * PI * i as f32 / WINDOW as f32).cos())).collect();
    let mut im = vec![0.0; WINDOW];
    fft(&mut re, &mut im);
    let bin = |f: f32| (f * WINDOW as f32 / RATE) as usize;
    std::array::from_fn(|b| {
        let edge = |b: usize| LOWEST * (HIGHEST / LOWEST).powf(b as f32 / BARS as f32);
        let from = bin(edge(b)).max(1);
        let to = bin(edge(b + 1)).max(from + 1);
        let loudest = (from..to).map(|i| (re[i] * re[i] + im[i] * im[i]).sqrt()).fold(0.0, f32::max) * 4.0 / WINDOW as f32;
        // Music has less treble than bass; lifted so the right-hand bars move too.
        20.0 * loudest.max(1e-9).log10() + if loudest > 1e-4 { b as f32 * 0.7 } else { 0.0 }
    })
}

/// In place, for a power of two.
fn fft(re: &mut [f32], im: &mut [f32]) {
    let n = re.len();
    let bits = n.trailing_zeros();
    for i in 0..n {
        let j = i.reverse_bits() >> (usize::BITS - bits);
        if i < j {
            re.swap(i, j);
            im.swap(i, j);
        }
    }
    let mut half = 1;
    while half < n {
        for start in (0..n).step_by(half * 2) {
            for k in 0..half {
                let (sin, cos) = (-PI * k as f32 / half as f32).sin_cos();
                let (a, b) = (start + k, start + k + half);
                let (x, y) = (re[b] * cos - im[b] * sin, re[b] * sin + im[b] * cos);
                (re[b], im[b]) = (re[a] - x, im[a] - y);
                (re[a], im[a]) = (re[a] + x, im[a] + y);
            }
        }
        half *= 2;
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn tone(hz: f32, gain: f32) -> Vec<u8> {
        (0..WINDOW).flat_map(|i| {
            let s = (((2.0 * PI * hz * i as f32 / RATE).sin() * gain * 32_000.0) as i16).to_le_bytes();
            [s[0], s[1], s[0], s[1]]
        }).collect()
    }

    fn tallest(bars: [u8; BARS]) -> usize {
        (0..BARS).max_by_key(|&i| bars[i]).unwrap()
    }

    #[test]
    fn bass_is_left_and_treble_right() {
        let low = tallest(Meter::default().next(&tone(80.0, 0.5)));
        let middle = tallest(Meter::default().next(&tone(900.0, 0.5)));
        let high = tallest(Meter::default().next(&tone(9_000.0, 0.5)));
        assert!(low < 4 && (9..15).contains(&middle) && high > 19, "{low} {middle} {high}");
    }

    #[test]
    fn quiet_music_moves_as_much_as_loud_and_silence_sinks_to_nothing() {
        let mut meter = Meter::default();
        assert!(meter.next(&tone(900.0, 0.02)).iter().any(|&b| b > 240));
        let after: Vec<[u8; BARS]> = (0..40).map(|_| meter.next(&[])).collect();
        assert!(after[0].iter().any(|&b| b > 100), "sinks, not drops");
        assert_eq!(after[39], [0; BARS]);
    }
}
