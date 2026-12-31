//! The Echo Show as a screen for this PC: an extra one, which needs Virtual Display Driver, or a copy of the main one.
//! The Show asks for one picture at a time, so nothing queues up on a slow network, and sends its touches back. The next
//! picture is made while the last one travels.

use serde::Deserialize;
use std::sync::atomic::{AtomicBool, Ordering::Relaxed};
use std::sync::{Arc, Condvar, Mutex};
use std::time::{Duration, Instant};
use windows::core::PCWSTR;
use windows::Win32::Foundation::POINT;
use windows::Win32::Graphics::Gdi::*;
use windows::Win32::UI::Input::KeyboardAndMouse::*;
use windows::Win32::UI::WindowsAndMessaging::*;

#[path = "screen_video.rs"]
mod video;

/// What the driver calls its display adapter. Vibepollo's own virtual display is another driver, closed to other apps.
const DRIVER: &str = "Virtual Display Driver";
pub const DRIVER_PAGE: &str = "https://github.com/VirtualDrivers/Virtual-Display-Driver/releases/latest";

/// The Echo Show 5's screen.
const SHOW: (i32, i32) = (960, 480);
/// How long a request waits for the screen to change, well inside the Show's own 4 s.
const WAIT: Duration = Duration::from_secs(1);
/// From one look at the screen to the next: 60 a second as the Show's own screen has, or half.
const FAST: Duration = Duration::from_micros(16_600);
const SLOW: Duration = Duration::from_micros(33_300);
/// Looking goes on this long after a request, for the next one, and what was seen counts as the screen now for as long.
const FRESH: Duration = Duration::from_millis(250);
/// The extra screen goes from Windows this long after the Show last looked, so nothing gets lost on it.
const LINGER: Duration = Duration::from_secs(60);

#[derive(Default)]
pub struct Screen {
    pub on: AtomicBool,
    /// A copy of the main screen, rather than an extra one.
    pub copy: AtomicBool,
    /// 60 pictures a second at most, rather than 30.
    pub fast: AtomicBool,
    /// Use JPEG even when the Show supports hardware video.
    pub force_jpeg: AtomicBool,
    /// The extra screen stays while the Show isn't looking.
    pub keep: AtomicBool,
    /// This app is about to start again, and takes the extra screen over.
    pub restarting: AtomicBool,
    last: Mutex<Last>,
    wanted: Condvar,
    seen: Condvar,
    video_viewer: Mutex<()>,
}

#[derive(Default)]
struct Last {
    id: u64,
    jpeg: Vec<u8>,
    /// Why there is no picture now.
    trouble: Option<String>,
    /// When the screen was last looked at, and until when to go on.
    seen: Option<Instant>,
    until: Option<Instant>,
    asked: Option<Instant>,
    /// The extra screen is this app's to take away again.
    ours: bool,
    /// Where it was, so it comes back where the user put it.
    place: Option<Area>,
}

#[derive(Clone, Copy, PartialEq, Debug)]
struct Area {
    x: i32,
    y: i32,
    w: i32,
    h: i32,
}

#[derive(Deserialize)]
struct Touch {
    /// From 0 to 1 across and down the picture.
    x: f32,
    y: f32,
    action: String,
    #[serde(default)]
    lines: i32,
}

impl Screen {
    pub fn new(on: bool, copy: bool, fast: bool, keep: bool) -> Arc<Self> {
        let last = Mutex::new(Last { ours: on && !copy, ..Default::default() });
        Arc::new(Self { on: on.into(), copy: copy.into(), fast: fast.into(), keep: keep.into(), last, ..Default::default() })
    }

    /// Makes the pictures, and takes the extra screen away while the Show isn't looking at it, or keeps it there.
    pub fn watch(self: &Arc<Self>) {
        let screen = self.clone();
        std::thread::spawn(move || screen.look());
        let screen = self.clone();
        let mut tried: Option<Instant> = None;
        std::thread::spawn(move || loop {
            std::thread::sleep(Duration::from_secs(5));
            let mut last = screen.last.lock().unwrap();
            let wanted = screen.on.load(Relaxed) && !screen.copy.load(Relaxed);
            last.ours |= wanted;
            if wanted && screen.keep.load(Relaxed) {
                // Not over and over: each try makes every screen blink.
                if tried.is_none_or(|t| t.elapsed() > LINGER) {
                    tried = Some(Instant::now());
                    let _ = screen.area(&mut last);
                }
            } else if last.ours && !(wanted && last.asked.is_some_and(|a| a.elapsed() < LINGER)) {
                tried = None;
                last.release();
                last.ours = wanted;
            }
        });
    }

    /// Takes it away for good, as this app closes.
    pub fn close(&self) {
        let mut last = self.last.lock().unwrap();
        if last.ours && !self.restarting.load(Relaxed) {
            last.release();
        }
    }

    /// Looks at the screen for as long as pictures are asked for, and makes one each time it changed.
    fn look(&self) {
        let mut before = Vec::new();
        loop {
            let last = self.last.lock().unwrap();
            let mut last = self.wanted.wait_while(last, |l| l.until.is_none_or(|t| t < Instant::now())).unwrap();
            let start = Instant::now();
            let area = self.area(&mut last);
            drop(last); // so a picture can leave while the next one is made
            let picture = area.and_then(|area| {
                let size = fit(area.w, area.h);
                let pixels = grab(area, size).ok_or("The PC's screen can't be shown right now. Is it locked?")?;
                if pixels == before {
                    return Ok(None);
                }
                let picture = jpeg(&pixels, size).ok_or("The PC's screen can't be shown right now.")?;
                before = pixels;
                Ok(Some(picture))
            });
            self.last.lock().unwrap().show(picture);
            self.seen.notify_all();
            let gap = if self.fast.load(Relaxed) { FAST } else { SLOW };
            std::thread::sleep(gap.saturating_sub(start.elapsed()));
        }
    }

    /// The screen once it differs from picture `after`, as its number and a JPEG; None when it hasn't changed for a while.
    pub fn frame(&self, after: u64) -> Result<Option<(u64, Vec<u8>)>, String> {
        let until = Instant::now() + WAIT;
        let mut last = self.last.lock().unwrap();
        last.asked = Some(Instant::now());
        last.until = Some(until);
        self.wanted.notify_all();
        loop {
            if last.seen.is_some_and(|t| t.elapsed() < FRESH) {
                if let Some(trouble) = &last.trouble {
                    return Err(trouble.clone());
                }
                if last.id != after {
                    last.until = Some(Instant::now() + FRESH);
                    return Ok(Some((last.id, last.jpeg.clone())));
                }
            }
            let left = until.saturating_duration_since(Instant::now());
            if left.is_zero() {
                return Ok(None);
            }
            last = self.seen.wait_timeout(last, left).unwrap().0;
        }
    }

    fn area(&self, last: &mut Last) -> Result<Area, String> {
        if self.copy.load(Relaxed) {
            let (w, h) = unsafe { (GetSystemMetrics(SM_CXSCREEN), GetSystemMetrics(SM_CYSCREEN)) };
            return Ok(Area { x: 0, y: 0, w, h }); // the main screen starts at 0,0
        }
        if unsafe { GetSystemMetrics(SM_REMOTESESSION) } != 0 {
            return Err("The extra screen can't be used during Remote Desktop.".into());
        }
        let extra = extra().ok_or("Install Virtual Display Driver on the PC first: HomeDeck Companion, App settings.")?;
        last.ours = true;
        if !attached(&extra) {
            attach(&extra, last.place);
        }
        current(&extra).ok_or_else(|| "Windows didn't add the extra screen.".into())
    }

    pub fn touch(&self, body: &[u8]) -> Option<Result<(), String>> {
        let touch: Touch = serde_json::from_slice(body).ok()?;
        let area = match self.area(&mut self.last.lock().unwrap()) {
            Ok(a) => a,
            Err(e) => return Some(Err(e)),
        };
        let (x, y) = area.at(touch.x, touch.y);
        let events: &[(MOUSE_EVENT_FLAGS, i32)] = match touch.action.as_str() {
            "tap" => &[(MOUSEEVENTF_LEFTDOWN, 0), (MOUSEEVENTF_LEFTUP, 0)],
            "hold" => &[(MOUSEEVENTF_RIGHTDOWN, 0), (MOUSEEVENTF_RIGHTUP, 0)],
            "scroll" => &[(MOUSEEVENTF_WHEEL, touch.lines.clamp(-20, 20) * WHEEL_DELTA as i32)],
            _ => return None,
        };
        Some(mouse(x, y, events))
    }
}

impl Last {
    /// What a look at the screen gave: a picture, None for the same as before, or why it failed.
    fn show(&mut self, seen: Result<Option<Vec<u8>>, String>) {
        self.seen = Some(Instant::now());
        self.trouble = None;
        match seen {
            Ok(None) => {}
            Ok(Some(jpeg)) => {
                self.jpeg = jpeg;
                // Starts from the time, so a restarted companion never repeats a number the Show has.
                let now = std::time::UNIX_EPOCH.elapsed().map_or(0, |t| t.as_millis() as u64);
                self.id = now.max(self.id + 1);
            }
            Err(e) => self.trouble = Some(e),
        }
    }

    fn release(&mut self) {
        if let Some(extra) = extra().filter(attached) {
            self.place = current(&extra);
            detach(&extra);
        }
    }
}

impl Area {
    fn at(&self, x: f32, y: f32) -> (i32, i32) {
        let along = |start: i32, length: i32, part: f32| start + ((length as f32 * part.clamp(0., 1.)) as i32).min(length - 1);
        (along(self.x, self.w, x), along(self.y, self.h, y))
    }
}

/// The largest picture of a `w` by `h` screen that the Show can show whole.
fn fit(w: i32, h: i32) -> (i32, i32) {
    let scale = (SHOW.0 as f32 / w as f32).min(SHOW.1 as f32 / h as f32).min(1.);
    (((w as f32 * scale) as i32).max(1), ((h as f32 * scale) as i32).max(1))
}

/// Whether there is a driver to make the extra screen with.
pub fn has_driver() -> bool {
    extra().is_some()
}

fn text(wide: &[u16]) -> String {
    String::from_utf16_lossy(&wide[..wide.iter().position(|&c| c == 0).unwrap_or(wide.len())])
}

/// The driver's screen: the one in use, or else the first it offers.
fn extra() -> Option<DISPLAY_DEVICEW> {
    let mut found = None;
    for i in 0.. {
        let mut d = DISPLAY_DEVICEW { cb: size_of::<DISPLAY_DEVICEW>() as u32, ..Default::default() };
        if !unsafe { EnumDisplayDevicesW(PCWSTR::null(), i, &mut d, 0) }.as_bool() {
            break;
        }
        if text(&d.DeviceString) == DRIVER {
            if attached(&d) {
                return Some(d);
            }
            found = found.or(Some(d));
        }
    }
    found
}

fn attached(d: &DISPLAY_DEVICEW) -> bool {
    d.StateFlags.contains(DISPLAY_DEVICE_ATTACHED_TO_DESKTOP)
}

fn mode(d: &DISPLAY_DEVICEW, which: ENUM_DISPLAY_SETTINGS_MODE) -> Option<DEVMODEW> {
    let mut m = DEVMODEW { dmSize: size_of::<DEVMODEW>() as u16, ..Default::default() };
    unsafe { EnumDisplaySettingsW(PCWSTR(d.DeviceName.as_ptr()), which, &mut m) }.as_bool().then_some(m)
}

fn current(d: &DISPLAY_DEVICEW) -> Option<Area> {
    let m = mode(d, ENUM_CURRENT_SETTINGS).filter(|m| m.dmPelsWidth > 0)?;
    let at = unsafe { m.Anonymous1.Anonymous2.dmPosition };
    Some(Area { x: at.x, y: at.y, w: m.dmPelsWidth as i32, h: m.dmPelsHeight as i32 })
}

/// The Show's own size if the driver offers it, or else the smallest that isn't smaller.
fn best_size(offered: impl Iterator<Item = (i32, i32)>) -> (i32, i32) {
    offered.filter(|&(w, h)| w >= SHOW.0 && h >= SHOW.1).min_by_key(|&(w, h)| w * h).unwrap_or(SHOW)
}

/// Adds it to the desktop, right of the other screens unless it had a place already.
fn attach(d: &DISPLAY_DEVICEW, place: Option<Area>) {
    let place = place.unwrap_or_else(|| {
        let modes = (0..).map_while(|i| mode(d, ENUM_DISPLAY_SETTINGS_MODE(i)));
        let (w, h) = best_size(modes.map(|m| (m.dmPelsWidth as i32, m.dmPelsHeight as i32)));
        let x = unsafe { GetSystemMetrics(SM_XVIRTUALSCREEN) + GetSystemMetrics(SM_CXVIRTUALSCREEN) };
        Area { x, y: 0, w, h }
    });
    change(d, place);
}

fn detach(d: &DISPLAY_DEVICEW) {
    change(d, Area { x: 0, y: 0, w: 0, h: 0 }); // no size is how Windows is told to leave a screen out
}

fn change(d: &DISPLAY_DEVICEW, to: Area) {
    let mut m = DEVMODEW { dmSize: size_of::<DEVMODEW>() as u16, dmFields: DM_POSITION | DM_PELSWIDTH | DM_PELSHEIGHT, ..Default::default() };
    m.Anonymous1.Anonymous2.dmPosition = windows::Win32::Foundation::POINTL { x: to.x, y: to.y };
    (m.dmPelsWidth, m.dmPelsHeight) = (to.w as u32, to.h as u32);
    unsafe {
        ChangeDisplaySettingsExW(PCWSTR(d.DeviceName.as_ptr()), Some(&m), None, CDS_UPDATEREGISTRY | CDS_NORESET, None);
        ChangeDisplaySettingsExW(PCWSTR::null(), None, None, CDS_TYPE(0), None);
    }
}

fn grab(from: Area, size: (i32, i32)) -> Option<Vec<u8>> {
    Some(GdiCapture::new(size)?.pixels(from)?.to_vec())
}

/// Holds the desktop DC and a top-down BGRA bitmap for as long as one caller is looking.
struct GdiCapture {
    screen: HDC,
    memory: HDC,
    bitmap: HBITMAP,
    previous: HGDIOBJ,
    bits: std::ptr::NonNull<u8>,
    size: (i32, i32),
}

impl GdiCapture {
    fn new((w, h): (i32, i32)) -> Option<Self> {
        let info = BITMAPINFO {
            bmiHeader: BITMAPINFOHEADER {
                biSize: size_of::<BITMAPINFOHEADER>() as u32,
                biWidth: w,
                biHeight: -h, // top row first
                biPlanes: 1,
                biBitCount: 32,
                biCompression: BI_RGB.0,
                ..Default::default()
            },
            ..Default::default()
        };
        unsafe {
            let screen = GetDC(None);
            if screen.is_invalid() {
                return None;
            }
            let memory = CreateCompatibleDC(Some(screen));
            if memory.is_invalid() {
                ReleaseDC(None, screen);
                return None;
            }
            let mut bits = std::ptr::null_mut();
            let Ok(bitmap) = CreateDIBSection(Some(memory), &info, DIB_RGB_COLORS, &mut bits, None, 0) else {
                let _ = DeleteDC(memory);
                ReleaseDC(None, screen);
                return None;
            };
            let Some(bits) = std::ptr::NonNull::new(bits.cast()) else {
                let _ = DeleteObject(bitmap.into());
                let _ = DeleteDC(memory);
                ReleaseDC(None, screen);
                return None;
            };
            let previous = SelectObject(memory, bitmap.into());
            SetStretchBltMode(memory, HALFTONE);
            Some(Self { screen, memory, bitmap, previous, bits, size: (w, h) })
        }
    }

    /// Native-size captures only copy pixels. Scale with HALFTONE when mirroring a larger monitor.
    fn pixels(&mut self, from: Area) -> Option<&[u8]> {
        let (w, h) = self.size;
        unsafe {
            let done = if (w, h) == (from.w, from.h) {
                BitBlt(self.memory, 0, 0, w, h, Some(self.screen), from.x, from.y, SRCCOPY).is_ok()
            } else {
                StretchBlt(self.memory, 0, 0, w, h, Some(self.screen), from.x, from.y, from.w, from.h, SRCCOPY).as_bool()
            };
            done.then(|| {
                draw_pointer(self.memory, from, w as f32 / from.w as f32);
                let _ = GdiFlush();
                // The selected DIB owns these bytes, and another draw requires an exclusive borrow.
                std::slice::from_raw_parts(self.bits.as_ptr(), (w * h * 4) as usize)
            })
        }
    }
}

impl Drop for GdiCapture {
    fn drop(&mut self) {
        unsafe {
            SelectObject(self.memory, self.previous);
            let _ = DeleteObject(self.bitmap.into());
            let _ = DeleteDC(self.memory);
            ReleaseDC(None, self.screen);
        }
    }
}

/// Screen copies leave the pointer out.
unsafe fn draw_pointer(to: HDC, from: Area, scale: f32) {
    let mut c = CURSORINFO { cbSize: size_of::<CURSORINFO>() as u32, ..Default::default() };
    let (x, y) = match GetCursorInfo(&mut c) {
        Ok(()) if c.flags == CURSOR_SHOWING => (c.ptScreenPos.x - from.x, c.ptScreenPos.y - from.y),
        _ => return,
    };
    let mut icon = ICONINFO::default();
    if !(0..from.w).contains(&x) || !(0..from.h).contains(&y) || GetIconInfo(c.hCursor.into(), &mut icon).is_err() {
        return;
    }
    let _ = DeleteObject(icon.hbmMask.into());
    let _ = DeleteObject(icon.hbmColor.into());
    let (x, y) = ((x as f32 * scale) as i32 - icon.xHotspot as i32, (y as f32 * scale) as i32 - icon.yHotspot as i32);
    let _ = DrawIconEx(to, x, y, c.hCursor.into(), 0, 0, 0, None, DI_NORMAL);
}

fn jpeg(pixels: &[u8], (w, h): (i32, i32)) -> Option<Vec<u8>> {
    let rgb: Vec<u8> = pixels.chunks_exact(4).flat_map(|p| [p[2], p[1], p[0]]).collect();
    let mut out = Vec::new();
    image::codecs::jpeg::JpegEncoder::new_with_quality(&mut out, 82).encode(&rgb, w as u32, h as u32, image::ExtendedColorType::Rgb8).ok()?;
    Some(out)
}

/// Does it at that point, then puts the pointer back where the user had it.
fn mouse(x: i32, y: i32, events: &[(MOUSE_EVENT_FLAGS, i32)]) -> Result<(), String> {
    let inputs: Vec<INPUT> = events.iter().map(|&(flags, data)| INPUT {
        r#type: INPUT_MOUSE,
        Anonymous: INPUT_0 { mi: MOUSEINPUT { mouseData: data as u32, dwFlags: flags, ..Default::default() } },
    }).collect();
    unsafe {
        let mut before = POINT::default();
        let known = GetCursorPos(&mut before).is_ok();
        let sent = SetCursorPos(x, y).is_ok() && SendInput(&inputs, size_of::<INPUT>() as i32) as usize == inputs.len();
        std::thread::sleep(Duration::from_millis(40)); // for the window there to get it
        if known {
            let _ = SetCursorPos(before.x, before.y);
        }
        if sent { Ok(()) } else { Err("Windows blocked the touch.".into()) }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn pictures_fit_the_show_and_touches_land_on_the_screen() {
        assert_eq!(fit(960, 480), (960, 480));
        assert_eq!(fit(2560, 1440), (853, 480));
        assert_eq!(fit(3440, 1440).0, 960);
        let area = Area { x: 2560, y: -100, w: 960, h: 480 };
        assert_eq!(area.at(0., 0.), (2560, -100));
        assert_eq!(area.at(0.5, 0.5), (3040, 140));
        assert_eq!((area.at(1., 9.), area.at(f32::NAN, -1.)), ((3519, 379), (2560, -100)), "never on the next screen");
    }

    #[test]
    fn prefers_the_shows_own_size() {
        assert_eq!(best_size([(1920, 1080), (960, 480), (800, 600)].into_iter()), (960, 480));
        assert_eq!(best_size([(3840, 2160), (1280, 720), (640, 480)].into_iter()), (1280, 720));
        assert_eq!(best_size([].into_iter()), SHOW);
    }

    #[test]
    fn makes_a_picture_of_the_right_colours() {
        let blue = jpeg(&[255, 0, 0, 0].repeat(32 * 16), (32, 16)).unwrap();
        let p = image::load_from_memory(&blue).unwrap().to_rgb8().get_pixel(5, 5).0;
        assert!(p[2] > 240 && p[0] < 15, "{p:?}");
    }

    #[test]
    fn only_known_touches_do_anything() {
        let s = Screen::new(true, true, true, false);
        assert!(s.touch(b"nonsense").is_none());
        assert!(s.touch(br#"{"x":0,"y":0,"action":"type"}"#).is_none());
    }

    #[test]
    fn a_picture_is_sent_once_and_only_while_it_is_new() {
        let s = Screen::new(true, true, true, false); // nothing looks at the real screen: that starts with watch()
        s.last.lock().unwrap().show(Ok(Some(vec![1])));
        let (id, picture) = s.frame(0).unwrap().unwrap();
        assert_eq!(picture, [1]);
        assert_eq!(s.frame(id), Ok(None));
        assert_eq!(s.frame(0), Ok(None), "an old look at the screen isn't the screen now");
        s.last.lock().unwrap().show(Ok(None));
        assert_eq!(s.frame(0), Ok(Some((id, vec![1]))), "looked again, and it is still the same");
        s.last.lock().unwrap().show(Err("Locked".into()));
        assert_eq!(s.frame(0), Err("Locked".into()));
    }

    /// `cargo test --release screen_speed -- --ignored --nocapture`: how long one picture takes on this PC.
    #[test]
    #[ignore]
    fn screen_speed() {
        let (w, h) = unsafe { (GetSystemMetrics(SM_CXSCREEN), GetSystemMetrics(SM_CYSCREEN)) };
        for (name, from) in [("960x480 part", Area { x: 0, y: 0, w: 960, h: 480 }), ("whole main screen", Area { x: 0, y: 0, w, h })] {
            let size = fit(from.w, from.h);
            let start = Instant::now();
            let pixels = (0..50).map(|_| grab(from, size).unwrap()).last().unwrap();
            let grabbed = start.elapsed() / 50;
            let start = Instant::now();
            (0..50).for_each(|_| assert!(!extra().as_ref().is_some_and(|e| current(e).is_none() && attached(e))));
            println!("finding the extra screen: {:?}", start.elapsed() / 50);
            let start = Instant::now();
            let picture = (0..50).map(|_| jpeg(&pixels, size).unwrap()).last().unwrap();
            println!("{name}: grab {grabbed:?}, jpeg {:?}, {} KB", start.elapsed() / 50, picture.len() / 1024);
        }
    }
}
