//! Little drawings friends send each other's Echo Shows, in the manner of a certain handheld's chat program. They go to
//! the same group as the game wheel. Every companion keeps the latest ones and passes on what another doesn't have, so
//! a friend whose PC was off gets them from anyone who is on.

use crate::{pairing, wheel};
use data_encoding::BASE64;
use image::{imageops, GrayImage, Rgba, RgbaImage};
use serde::{Deserialize, Serialize};
use std::collections::{HashMap, HashSet};
use std::path::PathBuf;
use std::sync::{Mutex, MutexGuard};
use std::time::{Duration, Instant, SystemTime, UNIX_EPOCH};

/// The paper. The name sits on its top left corner.
pub const SIZE: (u32, u32) = (208, 80);
const LINE: u32 = 16;
/// As the Show names them in its settings.
pub const COLOURS: [&str; 16] = ["GREY_BLUE", "BROWN", "RED", "PINK", "ORANGE", "YELLOW", "LIME", "GREEN", "DARK_GREEN", "MINT", "LIGHT_BLUE", "BLUE", "NAVY", "PURPLE", "VIOLET", "MAGENTA"];
const KEPT: usize = 30;
const MAX_PNG: usize = 16 * 1024;
const MAX_TEXT: usize = 100;
/// The Show asks about once a second while the page is open, and the others repeat it every few seconds.
const HERE: Duration = Duration::from_secs(4);
const PEER_HERE: Duration = Duration::from_secs(9);

#[derive(Clone, Debug, Default, PartialEq, Serialize, Deserialize)]
pub struct ChatMessage {
    pub id: String,
    /// Whose, by their companion's key, and what they called themselves.
    pub from: String,
    pub name: String,
    pub colour: u8,
    /// Milliseconds since 1970, by the sender's clock.
    pub at: u64,
    /// What was drawn, on nothing, in base64.
    pub png: String,
    /// Written by the Show that gets it, in the page's own letters. Only from an AI app: a Show sends letters as drawn.
    #[serde(default)]
    pub text: String,
}

#[derive(Default, Serialize, Deserialize)]
struct Kept {
    /// `doodle` in files from before 2027.1.7.
    #[serde(alias = "doodle")]
    message: ChatMessage,
    /// When it got here. Always later than the one before.
    heard: u64,
}

#[derive(Default)]
struct Inner {
    kept: Vec<Kept>,
    asked: Option<Instant>,
    peers: HashMap<String, Instant>,
}

/// What the Show draws: everything that arrived after the `rev` it had.
#[derive(Serialize)]
pub struct View {
    pub rev: u64,
    pub me: String,
    pub group: bool,
    pub people: Vec<wheel::Seat>,
    pub messages: Vec<ChatMessage>,
}

#[derive(Default)]
pub struct NerdoChat {
    inner: Mutex<Inner>,
    /// None in tests: nothing is written down.
    file: Option<PathBuf>,
}

fn now() -> u64 {
    SystemTime::now().duration_since(UNIX_EPOCH).map_or(0, |t| t.as_millis() as u64)
}

/// Nothing is passed on or drawn that isn't a picture of the right size.
fn picture(png: &str) -> Option<RgbaImage> {
    if png.len() > MAX_PNG * 4 / 3 + 4 {
        return None;
    }
    let bytes = BASE64.decode(png.as_bytes()).ok()?;
    let mut reader = image::ImageReader::with_format(std::io::Cursor::new(bytes), image::ImageFormat::Png);
    let mut limits = image::Limits::default();
    (limits.max_image_width, limits.max_image_height) = (Some(SIZE.0), Some(SIZE.1));
    reader.limits(limits);
    let image = reader.decode().ok()?.to_rgba8();
    (image.dimensions() == SIZE).then_some(image)
}

fn encode(image: &RgbaImage) -> Result<String, String> {
    let mut png = Vec::new();
    image.write_to(&mut std::io::Cursor::new(&mut png), image::ImageFormat::Png).map_err(|e| e.to_string())?;
    Ok(BASE64.encode(&png))
}

impl NerdoChat {
    pub fn load() -> NerdoChat {
        let file = pairing::data_dir().join("nerdochat.json");
        // It was called Doodles until 2027.1.7.
        if !file.exists() {
            let _ = std::fs::rename(file.with_file_name("doodles.json"), &file);
            let _ = std::fs::remove_dir_all(file.with_file_name("doodles"));
        }
        let kept = std::fs::read(&file).ok().and_then(|b| serde_json::from_slice(&b).ok()).unwrap_or_default();
        NerdoChat { inner: Mutex::new(Inner { kept, ..Default::default() }), file: Some(file) }
    }

    fn lock(&self) -> MutexGuard<'_, Inner> {
        self.inner.lock().unwrap_or_else(|e| e.into_inner())
    }

    fn save(&self, inner: &Inner) {
        if let (Some(file), Ok(json)) = (&self.file, serde_json::to_vec(&inner.kept)) {
            let _ = pairing::write_file(file, json);
        }
    }

    /// Keeps one, if it is new and sound. Returns whether it was.
    pub fn take(&self, mut d: ChatMessage) -> bool {
        let named = !d.id.is_empty() && d.id.len() <= 32 && d.id.bytes().all(|b| b.is_ascii_alphanumeric());
        if !named || d.from.len() > 64 || usize::from(d.colour) >= COLOURS.len() || picture(&d.png).is_none() {
            return false;
        }
        let now = now();
        d.name = wheel::tidy(&d.name);
        d.text = d.text.chars().filter(|c| !c.is_control()).take(MAX_TEXT).collect();
        // A clock that runs ahead would keep its messages on top for ever.
        d.at = d.at.min(now + 60_000);
        let mut inner = self.lock();
        let full = inner.kept.len() >= KEPT;
        if inner.kept.iter().any(|k| k.message.id == d.id) || (full && inner.kept[0].message.at >= d.at) {
            return false;
        }
        let heard = inner.kept.iter().map(|k| k.heard + 1).max().unwrap_or(0).max(now);
        inner.kept.push(Kept { message: d, heard });
        inner.kept.sort_by_key(|k| k.message.at);
        let extra = inner.kept.len().saturating_sub(KEPT);
        inner.kept.drain(..extra);
        self.save(&inner);
        true
    }

    /// Of a group this PC has left.
    pub fn clear(&self) {
        let mut inner = self.lock();
        (inner.kept, inner.peers) = Default::default();
        self.save(&inner);
    }

    pub fn all(&self) -> Vec<ChatMessage> {
        self.lock().kept.iter().map(|k| k.message.clone()).collect()
    }

    /// Those not in `told`, which then are.
    pub fn untold(&self, told: &mut HashSet<String>) -> Vec<ChatMessage> {
        self.all().into_iter().filter(|d| told.insert(d.id.clone())).collect()
    }

    /// This Show has the page open, or just left it. Returns whether that is news.
    pub fn enter(&self, open: bool) -> bool {
        let was = self.here();
        self.lock().asked = open.then(Instant::now);
        was != open
    }

    pub fn here(&self) -> bool {
        self.lock().asked.is_some_and(|t| t.elapsed() < HERE)
    }

    pub fn peer(&self, id: &str, here: bool) {
        let mut inner = self.lock();
        if here {
            inner.peers.insert(id.into(), Instant::now());
        } else {
            inner.peers.remove(id);
        }
    }

    fn after(&self, rev: u64) -> (u64, Vec<ChatMessage>) {
        let inner = self.lock();
        let newest = inner.kept.iter().map(|k| k.heard).max().unwrap_or(0);
        // A Show that is ahead knew another group's. It gets this one from the start.
        let rev = if rev > newest { 0 } else { rev };
        (newest, inner.kept.iter().filter(|k| k.heard > rev).map(|k| k.message.clone()).collect())
    }

    /// Writes each message as a picture an AI app can open, and returns where.
    pub fn export(&self) -> Result<Vec<(ChatMessage, PathBuf)>, String> {
        let folder = pairing::data_dir().join("nerdochat");
        // Only ever holds what was written here before.
        let _ = std::fs::remove_dir_all(&folder);
        std::fs::create_dir_all(&folder).map_err(|e| e.to_string())?;
        self.all().into_iter().filter_map(|d| picture(&d.png).map(|p| (d, p))).map(|(d, ink)| {
            let mut paper = RgbaImage::from_pixel(SIZE.0, SIZE.1, Rgba([255; 4]));
            imageops::overlay(&mut paper, &ink, 0, 0);
            let path = folder.join(format!("{}.png", d.id));
            paper.save(&path).map_err(|e| e.to_string())?;
            Ok((d, path))
        }).collect()
    }
}

/// The wheel's group is NerdoChat's group.
impl wheel::Wheel {
    pub fn nerdochat_after(&self, rev: u64) -> View {
        let (rev, messages) = self.nerdochat.after(rev);
        let (me, here) = (self.me(), self.nerdochat.here());
        let mut people = self.people();
        let inner = self.nerdochat.lock();
        for p in &mut people {
            p.here = if p.id == me { here } else { inner.peers.get(&p.id).is_some_and(|t| t.elapsed() < PEER_HERE) };
        }
        View { rev, me, group: self.group().is_some(), people, messages }
    }

    pub fn send_nerdochat(&self, colour: u8, png: String, text: String) -> bool {
        let id = wheel::random_hex::<8>();
        let sent = self.nerdochat.take(ChatMessage { id, from: self.me(), name: self.name(), colour, at: now(), png, text });
        if sent {
            self.changed.send_modify(|n| *n += 1);
        }
        sent
    }
}

/// From lines of points, a picture on this PC, or both. Black on nothing.
pub fn draw(strokes: &[Vec<(i32, i32)>], path: Option<&str>) -> Result<String, String> {
    let mut paper = RgbaImage::new(SIZE.0, SIZE.1);
    let ink = Rgba([0, 0, 0, 255]);
    if let Some(path) = path {
        let picture = image::ImageReader::open(path).and_then(|r| r.with_guessed_format()).map_err(|e| e.to_string())?
            .decode().map_err(|_| "That file isn't a picture HomeDeck can read (PNG, JPEG, WebP or BMP).")?;
        // Under the name, on white, in dots of black.
        let small = picture.resize(SIZE.0, SIZE.1 - LINE, imageops::FilterType::Triangle).to_rgba8();
        let (w, h) = small.dimensions();
        let mut grey = GrayImage::from_fn(w, h, |x, y| {
            let [r, g, b, a] = small.get_pixel(x, y).0.map(u32::from);
            image::Luma([(((r * 30 + g * 59 + b * 11) / 100 * a + 255 * (255 - a)) / 255) as u8])
        });
        imageops::dither(&mut grey, &imageops::BiLevel);
        for (x, y, _) in grey.enumerate_pixels().filter(|(_, _, p)| p.0[0] == 0) {
            paper.put_pixel((SIZE.0 - w) / 2 + x, LINE + y, ink);
        }
    }
    for stroke in strokes {
        for (i, &to) in stroke.iter().enumerate() {
            let from = stroke[i.saturating_sub(1)];
            let steps = (to.0 - from.0).abs().max((to.1 - from.1).abs()).max(1);
            for s in 0..=steps {
                let (x, y) = (from.0 + (to.0 - from.0) * s / steps, from.1 + (to.1 - from.1) * s / steps);
                for (x, y) in [(x, y), (x + 1, y), (x, y + 1), (x + 1, y + 1)] {
                    if x >= 0 && y >= 0 && (x as u32) < SIZE.0 && (y as u32) < SIZE.1 {
                        paper.put_pixel(x as u32, y as u32, ink);
                    }
                }
            }
        }
    }
    encode(&paper)
}

#[cfg(test)]
mod tests {
    use super::*;

    fn message(id: &str, at: u64) -> ChatMessage {
        ChatMessage { id: id.into(), at, png: draw(&[vec![(0, 20), (50, 20)]], None).unwrap(), ..Default::default() }
    }

    #[test]
    fn keeps_the_latest_once_each() {
        let d = NerdoChat::default();
        assert!(d.take(message("a", 5)));
        assert!(!d.take(message("a", 5)), "heard from a second friend");
        let (rev, first) = d.after(0);
        assert_eq!(first.len(), 1);
        assert!(d.take(message("b", 3)), "older, but only arrives now");
        assert_eq!(d.after(rev).1.iter().map(|d| d.id.as_str()).collect::<Vec<_>>(), ["b"]);
        assert_eq!(d.after(u64::MAX).1.len(), 2, "after changing groups");
        for i in 0..KEPT as u64 {
            d.take(message(&format!("n{i}"), 10 + i));
        }
        assert_eq!(d.all().len(), KEPT);
        assert!(!d.take(message("a", 5)), "one that was dropped doesn't come back");
        let mut told = HashSet::from(["n0".to_string()]);
        assert_eq!((d.untold(&mut told).len(), d.untold(&mut told).len()), (KEPT - 1, 0));
    }

    #[test]
    fn reads_what_was_kept_as_doodles() {
        let old = serde_json::json!([{ "doodle": message("a", 5), "heard": 7 }]);
        let kept: Vec<Kept> = serde_json::from_value(old).unwrap();
        assert_eq!((kept[0].message.id.as_str(), kept[0].heard), ("a", 7));
    }

    #[test]
    fn refuses_what_isnt_a_message() {
        let d = NerdoChat::default();
        let small = encode(&RgbaImage::new(10, 10)).unwrap();
        let huge = encode(&RgbaImage::new(4000, 10)).unwrap();
        for bad in [
            ChatMessage { png: small, ..message("a", 1) },
            ChatMessage { png: huge, ..message("a", 1) },
            ChatMessage { png: "AAAA".into(), ..message("a", 1) },
            ChatMessage { colour: 16, ..message("a", 1) },
            ChatMessage { id: "../a".into(), ..message("a", 1) },
        ] {
            assert!(!d.take(bad));
        }
        assert!(d.take(ChatMessage { name: "a\nb".into(), at: u64::MAX, ..message("a", 1) }));
        let kept = &d.all()[0];
        assert!(kept.name == "ab" && kept.at <= now() + 60_000);
    }

    #[test]
    fn pictures_and_lines_become_ink() {
        let path = std::env::temp_dir().join(format!("homedeck-nerdochat-{}.png", std::process::id()));
        RgbaImage::from_pixel(100, 100, Rgba([0, 0, 0, 255])).save(&path).unwrap();
        let png = draw(&[vec![(-5, 2), (300, 2)]], path.to_str());
        std::fs::remove_file(&path).unwrap();
        let image = picture(&png.unwrap()).unwrap();
        let inked = |x, y| image.get_pixel(x, y).0[3] == 255;
        assert!(inked(0, 2) && inked(207, 3) && !inked(0, 5), "the line");
        assert!(inked(104, 16) && inked(104, 79) && !inked(20, 40), "the picture, under the name");
    }

    #[test]
    fn matches_the_contract() {
        let view = View {
            rev: 7,
            me: "p1".into(),
            group: true,
            people: vec![wheel::Seat { id: "p1".into(), name: "Ann".into(), here: true, online: true }],
            messages: vec![ChatMessage { id: "d1".into(), from: "p1".into(), name: "Ann".into(), colour: 11, at: 1_000, png: "iVBO".into(), text: "Hi".into() }],
        };
        assert_eq!(serde_json::to_value(view).unwrap(), serde_json::from_str::<serde_json::Value>(include_str!("../../contract/nerdochat.json")).unwrap());
    }
}
