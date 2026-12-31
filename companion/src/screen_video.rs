//! One H.264 stream per paired Show. The socket owns the capture and encoder.

use super::{fit, GdiCapture, Screen, FAST, SLOW};
use openh264::encoder::{
    BitRate, Complexity, Encoder, EncoderConfig, FrameRate, IntraFramePeriod, Profile, VuiConfig,
};
use openh264::formats::{BgraSliceU8, YUVBuffer};
use openh264::{OpenH264API, Timestamp};
use std::io::{self, Write};
use std::sync::atomic::Ordering::Relaxed;
use std::time::{Duration, Instant, UNIX_EPOCH};

const MAX_FRAME: usize = 1024 * 1024;
const FRAME_HEADER: usize = 12;

impl Screen {
    pub fn stream_video(&self, mut out: Box<dyn Write + Send>, authorized: impl Fn() -> bool) -> io::Result<()> {
        let Ok(_viewer) = self.video_viewer.try_lock() else {
            return out.write_all(b"HTTP/1.1 409 Conflict\r\nContent-Length: 0\r\nConnection: close\r\n\r\n");
        };
        if !self.on.load(Relaxed) || !authorized() {
            return Ok(());
        }
        let first_area = {
            let mut last = self.last.lock().unwrap();
            last.asked = Some(Instant::now());
            self.area(&mut last).map_err(io::Error::other)?
        };
        let (w, h) = video_size(first_area.w, first_area.h);
        let size = (w as usize, h as usize);
        let config = EncoderConfig::new()
            .profile(Profile::Baseline)
            .complexity(Complexity::Low)
            .num_threads(1)
            .bitrate(BitRate::from_bps(5_000_000))
            .max_frame_rate(FrameRate::from_hz(60.0))
            .intra_frame_period(IntraFramePeriod::from_num_frames(60))
            .skip_frames(false)
            .vui(VuiConfig::bt601());
        let mut encoder = Encoder::with_api_config(OpenH264API::from_source(), config).map_err(io::Error::other)?;
        let mut yuv = YUVBuffer::new(size.0, size.1);
        let mut capture = GdiCapture::new((w, h)).ok_or_else(|| io::Error::other("The PC screen could not be opened"))?;
        let mut packet = Vec::with_capacity(128 * 1024);
        let started = Instant::now();
        let epoch_us = UNIX_EPOCH.elapsed().unwrap_or_default().as_micros() as u64;
        out.write_all(b"HTTP/1.1 200 OK\r\nContent-Type: application/octet-stream\r\nCache-Control: no-store\r\nConnection: close\r\n\r\n")?;
        // Wire format: magic, width, height, PC clock at stream start, then (length, capture time, Annex B access unit).
        out.write_all(b"HDV1")?;
        out.write_all(&(w as u16).to_be_bytes())?;
        out.write_all(&(h as u16).to_be_bytes())?;
        out.write_all(&epoch_us.to_be_bytes())?;
        out.flush()?;

        let mut area = first_area;
        let mut checked = started;
        let mut deadline = started;
        while self.on.load(Relaxed) && authorized() {
            let now = Instant::now();
            if now.duration_since(checked) >= Duration::from_millis(250) {
                let mut last = self.last.lock().unwrap();
                last.asked = Some(now);
                area = self.area(&mut last).map_err(io::Error::other)?;
                if video_size(area.w, area.h) != (w, h) {
                    break; // the next stream starts with new dimensions and a keyframe
                }
                checked = now;
            }
            let captured = started.elapsed();
            let pixels = capture.pixels(area).ok_or_else(|| io::Error::other("The PC screen could not be captured"))?;
            yuv.read_bgra8(BgraSliceU8::new(pixels, size));
            packet.clear();
            packet.resize(FRAME_HEADER, 0);
            encoder
                .encode_at(&yuv, Timestamp::from_millis(captured.as_millis() as u64))
                .map_err(io::Error::other)?
                .write_vec(&mut packet);
            let len = packet.len() - FRAME_HEADER;
            if len > MAX_FRAME {
                return Err(io::Error::other("The PC screen picture is too large"));
            }
            if len != 0 {
                packet[..4].copy_from_slice(&(len as u32).to_be_bytes());
                packet[4..FRAME_HEADER].copy_from_slice(&(captured.as_micros() as u64).to_be_bytes());
                let sending = Instant::now();
                out.write_all(&packet)?;
                out.flush()?;
                if sending.elapsed() > Duration::from_millis(250) {
                    break; // predicted frames cannot be dropped independently; start over instead of lagging
                }
            }
            let gap = if self.fast.load(Relaxed) { FAST } else { SLOW };
            deadline = (deadline + gap).max(now);
            std::thread::sleep(deadline.saturating_duration_since(Instant::now()));
        }
        Ok(())
    }
}

fn video_size(width: i32, height: i32) -> (i32, i32) {
    let (w, h) = fit(width, height);
    ((w & !1).max(2), (h & !1).max(2))
}
