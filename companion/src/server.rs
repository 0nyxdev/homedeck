//! HTTPS API for HomeDeck. Every request needs `Authorization: Bearer <token>`.
//!
//! GET  /v1/media                 -> Playback JSON
//! GET  /v1/media/art             -> album art bytes (404 when none)
//! POST /v1/media/{toggle|previous|next|volume-up|volume-down|mute}
//! GET  /v1/buttons               -> [{id, label, color, caption}]
//! GET  /v1/buttons/{id}/image    -> the button's picture as PNG (404 if none)
//! POST /v1/buttons/{id}          -> runs that button (204, 404 unknown, 500 {error})
//! POST /v1/settings              -> Show reports its settings; replies with edits to apply

use crate::buttons::{self, Action, Button};
use crate::media::{Media, Playback};
use crate::pairing::{Pairing, PORT};
use std::net::{IpAddr, SocketAddr};
use std::sync::{Arc, Mutex, RwLock};
use tiny_http::{Header, Method, Response, Server, SslConfig};

/// State the server shares with the window.
#[derive(Clone)]
pub struct Shared {
    pub token: Arc<RwLock<String>>,
    pub buttons: Arc<RwLock<Vec<Button>>>,
    /// Address the Echo Show last called from; the updater installs there over adb.
    pub show_ip: Arc<Mutex<Option<IpAddr>>>,
    /// When the Show last made an authorised request.
    pub last_seen: Arc<Mutex<Option<std::time::Instant>>>,
    pub settings: Arc<Mutex<crate::show_settings::ShowSettings>>,
}

/// What a route needs from the PC; a trait so routing is testable without Windows media.
pub trait Pc {
    fn playback(&self) -> Playback;
    fn art(&self) -> Option<(Vec<u8>, String)>;
    fn media(&self, action: &str) -> bool;
    fn run(&self, action: &Action) -> Result<(), String>;
}

struct Windows(Media);

impl Pc for Windows {
    fn playback(&self) -> Playback {
        Playback { muted: buttons::muted(), ..self.0.playback() }
    }
    fn art(&self) -> Option<(Vec<u8>, String)> {
        let (bytes, mime) = self.0.art()?;
        Some(shrink_art(&bytes).map(|jpeg| (jpeg, "image/jpeg".to_string())).unwrap_or((bytes, mime)))
    }
    fn media(&self, action: &str) -> bool {
        self.0.send(action)
    }
    fn run(&self, action: &Action) -> Result<(), String> {
        buttons::run(action)
    }
}

/// Album art as a JPEG of at most 400 px: the Show draws it at about 220 px, and players often
/// hand over large PNGs, so this cuts the transfer and the Show's decode several times over.
fn shrink_art(bytes: &[u8]) -> Option<Vec<u8>> {
    let art = image::load_from_memory(bytes).ok()?;
    let art = if art.width() > 400 || art.height() > 400 { art.thumbnail(400, 400) } else { art };
    let mut jpeg = Vec::new();
    image::codecs::jpeg::JpegEncoder::new_with_quality(&mut jpeg, 88).encode_image(&art.to_rgb8()).ok()?;
    (jpeg.len() < bytes.len()).then_some(jpeg)
}

pub struct Reply {
    pub status: u16,
    pub body: Vec<u8>,
    pub content_type: String,
}

impl Reply {
    fn empty(status: u16) -> Self {
        Reply { status, body: Vec::new(), content_type: "text/plain".into() }
    }
    fn json(value: &impl serde::Serialize) -> Self {
        Reply { status: 200, body: serde_json::to_vec(value).unwrap_or_default(), content_type: "application/json".into() }
    }
}

/// Routes one authorised request.
pub fn route(pc: &dyn Pc, shared: &Shared, method: &Method, path: &str, body: &[u8]) -> Reply {
    match (method, path) {
        (Method::Post, "/v1/settings") => match serde_json::from_slice(body) {
            Ok(report) => Reply::json(&shared.settings.lock().unwrap().report(report)),
            Err(_) => Reply::empty(400),
        },
        (Method::Get, "/v1/media") => Reply::json(&pc.playback()),
        (Method::Get, "/v1/media/art") => match pc.art() {
            Some((body, content_type)) => Reply { status: 200, body, content_type },
            None => Reply::empty(404),
        },
        (Method::Post, p) if p.starts_with("/v1/media/") => match &p["/v1/media/".len()..] {
            a @ ("toggle" | "previous" | "next") => Reply::empty(if pc.media(a) { 204 } else { 409 }),
            // Built-in volume on the Show's PC page, through the same Core Audio path as volume buttons.
            v @ ("volume-up" | "volume-down" | "mute") => {
                let keys = match v { "volume-up" => "volumeup", "volume-down" => "volumedown", _ => "volumemute" };
                match pc.run(&Action::Hotkey { keys: keys.into() }) {
                    Ok(()) => Reply::empty(204),
                    Err(error) => Reply { status: 500, ..Reply::json(&serde_json::json!({ "error": error })) },
                }
            }
            _ => Reply::empty(404),
        },
        (Method::Get, "/v1/buttons") => Reply::json(&buttons::public(&shared.buttons.read().unwrap())),
        (Method::Get, p) if p.starts_with("/v1/buttons/") && p.ends_with("/image") => {
            let id = &p["/v1/buttons/".len()..p.len() - "/image".len()];
            let hash = shared.buttons.read().unwrap().iter().find(|b| b.id == id).and_then(|b| b.image.clone());
            match hash.and_then(|h| buttons::image_path(&h)).and_then(|p| std::fs::read(p).ok()) {
                Some(body) => Reply { status: 200, body, content_type: "image/png".into() },
                None => Reply::empty(404),
            }
        }
        (Method::Post, p) if p.starts_with("/v1/buttons/") => {
            let id = &p["/v1/buttons/".len()..];
            let button = shared.buttons.read().unwrap().iter().find(|b| b.id == id).cloned();
            match button.map(|b| pc.run(&b.action)) {
                None => Reply::empty(404),
                Some(Ok(())) => Reply::empty(204),
                Some(Err(error)) => Reply { status: 500, ..Reply::json(&serde_json::json!({ "error": error })) },
            }
        }
        _ => Reply::empty(404),
    }
}

pub fn authorized(header: Option<&str>, token: &str) -> bool {
    let expected = format!("Bearer {token}");
    header.is_some_and(|h| constant_time_eq(h.as_bytes(), expected.as_bytes()))
}

pub fn spawn(ip: IpAddr, pairing: &Pairing, shared: Shared) -> std::io::Result<()> {
    let ssl = || SslConfig { certificate: pairing.cert_pem.clone().into_bytes(), private_key: pairing.key_pem.clone().into_bytes() };
    // After a self-update the old process may still hold the port for a moment.
    let mut attempt = 0;
    let server = loop {
        match Server::https(SocketAddr::new(ip, PORT), ssl()) {
            Ok(s) => break s,
            Err(_) if attempt < 20 => {
                attempt += 1;
                std::thread::sleep(std::time::Duration::from_millis(500));
            }
            Err(e) => return Err(std::io::Error::other(e.to_string())),
        }
    };
    std::thread::spawn(move || {
        // WinRT media objects live on this thread, so the UI thread never blocks on them.
        let Ok(media) = Media::new() else { return };
        let pc = Windows(media);
        for mut request in server.incoming_requests() {
            let header = request.headers().iter().find(|h| h.field.equiv("Authorization")).map(|h| h.value.as_str().to_string());
            let reply = if authorized(header.as_deref(), &shared.token.read().unwrap()) {
                if let Some(addr) = request.remote_addr() {
                    *shared.show_ip.lock().unwrap() = Some(addr.ip());
                }
                *shared.last_seen.lock().unwrap() = Some(std::time::Instant::now());
                let mut body = Vec::new();
                let _ = std::io::Read::read_to_end(&mut std::io::Read::take(request.as_reader(), 256 * 1024), &mut body);
                route(&pc, &shared, request.method(), request.url(), &body)
            } else {
                Reply::empty(401)
            };
            let response = Response::from_data(reply.body)
                .with_status_code(reply.status)
                .with_header(Header::from_bytes("Content-Type", reply.content_type.as_bytes()).unwrap())
                .with_header(Header::from_bytes("Cache-Control", "no-store").unwrap());
            let _ = request.respond(response);
        }
    });
    Ok(())
}

fn constant_time_eq(a: &[u8], b: &[u8]) -> bool {
    a.len() == b.len() && a.iter().zip(b).fold(0u8, |acc, (x, y)| acc | (x ^ y)) == 0
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::buttons::{defaults, Action};
    use std::cell::RefCell;

    #[derive(Default)]
    struct Fake {
        ran: RefCell<Vec<String>>,
        media: RefCell<Vec<String>>,
        fail: bool,
    }

    impl Pc for Fake {
        fn playback(&self) -> Playback {
            Playback { available: true, title: "Song".into(), ..Default::default() }
        }
        fn art(&self) -> Option<(Vec<u8>, String)> {
            None
        }
        fn media(&self, action: &str) -> bool {
            self.media.borrow_mut().push(action.into());
            !self.fail
        }
        fn run(&self, action: &Action) -> Result<(), String> {
            self.ran.borrow_mut().push(action.kind().into());
            if self.fail { Err("no".into()) } else { Ok(()) }
        }
    }

    fn shared() -> Shared {
        Shared {
            token: Arc::new(RwLock::new("t".into())),
            buttons: Arc::new(RwLock::new(defaults())),
            show_ip: Arc::new(Mutex::new(None)),
            last_seen: Arc::new(Mutex::new(None)),
            settings: Default::default(),
        }
    }

    #[test]
    fn checks_the_token() {
        assert!(authorized(Some("Bearer ab"), "ab"));
        assert!(!authorized(Some("Bearer ac"), "ab"));
        assert!(!authorized(Some("Bearer a"), "ab"));
        assert!(!authorized(None, "ab"));
    }

    #[test]
    fn media_routes() {
        let (pc, s) = (Fake::default(), shared());
        let r = route(&pc, &s, &Method::Get, "/v1/media", b"");
        assert_eq!(r.status, 200);
        assert!(String::from_utf8(r.body).unwrap().contains("\"title\":\"Song\""));
        assert_eq!(route(&pc, &s, &Method::Get, "/v1/media/art", b"").status, 404);
        assert_eq!(route(&pc, &s, &Method::Post, "/v1/media/next", b"").status, 204);
        assert_eq!(route(&pc, &s, &Method::Post, "/v1/media/rewind", b"").status, 404);
        assert_eq!(*pc.media.borrow(), vec!["next"]);
        let refused = Fake { fail: true, ..Default::default() };
        assert_eq!(route(&refused, &s, &Method::Post, "/v1/media/toggle", b"").status, 409);
    }

    #[test]
    fn button_routes() {
        let (pc, s) = (Fake::default(), shared());
        let r = route(&pc, &s, &Method::Get, "/v1/buttons", b"");
        let list: serde_json::Value = serde_json::from_slice(&r.body).unwrap();
        assert_eq!(list.as_array().unwrap().len(), 1);
        assert_eq!(list[0]["label"], "Lock PC");
        assert!(list[0].get("action").is_none());
        assert_eq!(route(&pc, &s, &Method::Post, "/v1/buttons/lock", b"").status, 204);
        assert_eq!(route(&pc, &s, &Method::Post, "/v1/buttons/nope", b"").status, 404);
        assert_eq!(route(&pc, &s, &Method::Get, "/v1/buttons/lock", b"").status, 404);
        assert_eq!(route(&pc, &s, &Method::Get, "/v1/buttons/lock/image", b"").status, 404);
        assert_eq!(route(&pc, &s, &Method::Post, "/v1/media/volume-up", b"").status, 204);
        assert_eq!(route(&pc, &s, &Method::Post, "/v1/media/mute", b"").status, 204);
        assert_eq!(*pc.ran.borrow(), vec!["lock", "volume_up", "mute"]);
        s.buttons.write().unwrap().push(Button { id: "b1".into(), label: "x".into(), color: "#000000".into(), action: Action::Lock, image: None });
        let failing = Fake { fail: true, ..Default::default() };
        let r = route(&failing, &s, &Method::Post, "/v1/buttons/b1", b"");
        assert_eq!(r.status, 500);
        assert_eq!(r.body, br#"{"error":"no"}"#);
    }

    #[test]
    fn large_art_is_shrunk_to_a_small_jpeg() {
        let big = image::RgbImage::from_fn(1200, 1200, |x, y| image::Rgb([(x % 256) as u8, (y % 256) as u8, ((x * y) % 256) as u8]));
        let mut png = Vec::new();
        image::DynamicImage::ImageRgb8(big).write_to(&mut std::io::Cursor::new(&mut png), image::ImageFormat::Png).unwrap();
        let jpeg = shrink_art(&png).unwrap();
        let small = image::load_from_memory(&jpeg).unwrap();
        assert_eq!((small.width(), small.height()), (400, 400));
        assert!(jpeg.len() * 4 < png.len());
        // Already-small art is passed through rather than re-encoded bigger.
        assert!(shrink_art(&jpeg).is_none_or(|again| again.len() < jpeg.len()));
        assert!(shrink_art(b"not an image").is_none());
    }

    #[test]
    fn settings_reports_get_pending_edits() {
        let pc = Fake::default();
        let s = shared();
        assert_eq!(route(&pc, &s, &Method::Post, "/v1/settings", b"not json").status, 400);
        s.settings.lock().unwrap().submit([("clock24h".to_string(), "false".to_string())].into());
        let r = route(&pc, &s, &Method::Post, "/v1/settings", br#"{"fields":[]}"#);
        assert_eq!(r.status, 200);
        let reply: serde_json::Value = serde_json::from_slice(&r.body).unwrap();
        assert!(reply["id"].as_u64().unwrap() > 0);
        assert_eq!(reply["edits"]["clock24h"], "false");
    }
}
