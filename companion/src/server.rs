//! HTTPS API for HomeDeck. Every request needs `Authorization: Bearer <token>`.
//!
//! GET  /v1/media                 -> Playback JSON
//! GET  /v1/media/art             -> album art bytes (404 when none)
//! POST /v1/media/{toggle|previous|next|volume-up|volume-down|mute}
//! GET  /v1/buttons               -> [{id, label, color, caption}]
//! GET  /v1/buttons/{id}/image    -> the button's picture as PNG (404 if none)
//! POST /v1/buttons/{id}          -> runs that button (204, 404 unknown, 500 {error})
//! POST /v1/settings              -> Show reports its settings; replies with edits to apply
//! GET  /v1/games                 -> {ready, games: [{id, name, store, cover}]}
//! GET  /v1/games/{id}/cover      -> its cover as a small JPEG (404 if none)
//! POST /v1/games/{id}            -> starts that game (204, 404 unknown, 500 {error})
//! GET  /v1/wheel                 -> the game wheel as this Show should draw it; asking means its page is open
//! POST /v1/wheel/{start|spin|yes|no|finish|leave}  -> the same, after doing that; 409 when it can't be done now
//! POST /v1/wheel/name            -> {name}: what the others see this player as
//! POST /v1/wheel/games/{id}      -> adds an installed Steam game (204, 404 unknown, 409 already listed or full)
//! GET  /v1/wheel/cover           -> a picture of the game it landed on (404 if none)
//! POST /v1/wheel/launch          -> starts that game here, or opens its Steam page (204, 404 neither, 500 {error})
//! GET  /v1/audio                 -> what the PC is playing, as endless PCM (404 while turned off)
//!
//! Without a token, only for finding and pairing:
//! GET  /v1/hello                 -> {app, name}: lets the Show find this PC on the network
//! POST /v1/pair                  -> {id}: asks to pair; the PC shows an Allow prompt
//! GET  /v1/pair/{id}             -> 202 waiting, 200 {token} allowed, 403 denied, 404 expired

use crate::buttons::{self, Action, Button};
use crate::games;
use crate::dial::{self, Dialer};
use crate::http::{Answer, Method, Reply, Request, Server};
use crate::media::{Media, Playback};
use crate::pairing::{port, Pairing};
use std::net::{IpAddr, Ipv4Addr, TcpListener};
use std::sync::{mpsc, Arc, Mutex, OnceLock, RwLock};
use std::time::{Duration, Instant};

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
    /// The Echo Show asking to pair, if any; the window shows it and the user allows or denies it.
    pub pair: Arc<Mutex<Option<PairRequest>>>,
    /// The Buttons tab's "Music card" switch, off.
    pub hide_card: Arc<std::sync::atomic::AtomicBool>,
    /// The "Play PC sound on the Echo Show" switch.
    pub audio: Arc<std::sync::atomic::AtomicBool>,
    /// The game wheel, shared with friends' companions.
    pub wheel: Arc<crate::wheel::Wheel>,
    /// Keeps the connections to the Show; empty in snapshots, which have no server.
    pub dialer: Arc<OnceLock<Arc<Dialer>>>,
}

#[derive(Clone, Copy, PartialEq, Debug)]
pub enum PairState {
    Waiting,
    Allowed,
    Denied,
}

#[derive(Clone, Debug)]
pub struct PairRequest {
    pub id: String,
    pub ip: Option<IpAddr>,
    pub device: String,
    pub state: PairState,
    created: std::time::Instant,
}

/// How long a pairing request waits for Allow.
const PAIR_TIMEOUT: std::time::Duration = std::time::Duration::from_secs(120);

impl PairRequest {
    pub fn expired(&self) -> bool {
        self.created.elapsed() > PAIR_TIMEOUT
    }
}

/// The unauthenticated routes for finding and pairing, or None for everything else.
pub fn pairing_route(shared: &Shared, method: &Method, path: &str, body: &[u8], from: Option<IpAddr>) -> Option<Reply> {
    Some(match (method, path) {
        (Method::Get, "/v1/hello") => {
            let name = std::env::var("COMPUTERNAME").unwrap_or_else(|_| "This PC".into());
            Reply::json(&serde_json::json!({ "app": "homedeck-companion", "name": name }))
        }
        (Method::Post, "/v1/pair") => {
            let device = serde_json::from_slice::<serde_json::Value>(body).ok()
                .and_then(|v| v["device"].as_str().map(|s| s.chars().filter(|c| !c.is_control()).take(40).collect::<String>()))
                .filter(|s| !s.trim().is_empty())
                .unwrap_or_else(|| "Echo Show".into());
            let mut pair = shared.pair.lock().unwrap();
            // One request at a time, until its device has collected the answer; the same device may ask again, so a
            // restarted search takes over.
            if pair.as_ref().is_some_and(|p| p.state != PairState::Denied && !p.expired() && p.ip != from) {
                return Some(Reply::empty(409));
            }
            let mut id = [0u8; 16];
            if getrandom::fill(&mut id).is_err() {
                return Some(Reply::empty(500));
            }
            let id = hex::encode(id);
            *pair = Some(PairRequest { id: id.clone(), ip: from, device, state: PairState::Waiting, created: std::time::Instant::now() });
            Reply::json(&serde_json::json!({ "id": id }))
        }
        (Method::Get, p) if p.starts_with("/v1/pair/") => {
            let id = &p["/v1/pair/".len()..];
            let mut pair = shared.pair.lock().unwrap();
            let Some(req) = pair.as_ref().filter(|r| constant_time_eq(r.id.as_bytes(), id.as_bytes())).cloned() else {
                return Some(Reply::empty(404));
            };
            if req.expired() {
                *pair = None;
                return Some(Reply::empty(404));
            }
            match req.state {
                PairState::Waiting => Reply::empty(202),
                PairState::Denied => {
                    *pair = None;
                    Reply::empty(403)
                }
                PairState::Allowed => {
                    *pair = None;
                    Reply::json(&serde_json::json!({ "token": *shared.token.read().unwrap() }))
                }
            }
        }
        // The Show cancelled: take the Allow prompt off the PC's screen.
        (Method::Delete, p) if p.starts_with("/v1/pair/") => {
            let mut pair = shared.pair.lock().unwrap();
            if pair.as_ref().is_some_and(|r| constant_time_eq(r.id.as_bytes(), &p.as_bytes()["/v1/pair/".len()..])) {
                *pair = None;
            }
            Reply::empty(204)
        }
        _ => return None,
    })
}

/// What a route needs from the PC; a trait so routing is testable without Windows media.
pub trait Pc {
    fn playback(&self) -> Playback;
    fn art(&self) -> Option<(Vec<u8>, String)>;
    fn media(&self, action: &str) -> bool;
    fn run(&self, action: &Action) -> Result<(), String>;
}

/// Windows media controls, connected on first use and retried while they fail (at sign-in the media
/// service can lag behind this app), so buttons and pairing never wait on them.
#[derive(Default)]
struct Windows(std::cell::RefCell<Option<Media>>);

impl Windows {
    fn with<R>(&self, f: impl FnOnce(&Media) -> R) -> Option<R> {
        let mut media = self.0.borrow_mut();
        if media.is_none() {
            *media = Media::new().ok();
        }
        media.as_ref().map(f)
    }
}

impl Pc for Windows {
    fn playback(&self) -> Playback {
        Playback { muted: buttons::muted(), ..self.with(Media::playback).unwrap_or_default() }
    }
    fn art(&self) -> Option<(Vec<u8>, String)> {
        let (bytes, mime) = self.with(Media::art)??;
        Some(shrink_art(&bytes).map(|jpeg| (jpeg, "image/jpeg".to_string())).unwrap_or((bytes, mime)))
    }
    fn media(&self, action: &str) -> bool {
        self.with(|m| m.send(action)).unwrap_or(false)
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

impl Reply {
    fn empty(status: u16) -> Self {
        Reply { status, body: Vec::new(), content_type: "text/plain".into() }
    }
    fn json(value: &impl serde::Serialize) -> Self {
        Reply { status: 200, body: serde_json::to_vec(value).unwrap_or_default(), content_type: "application/json".into() }
    }
}

/// Routes one authorised request.
pub fn route(pc: &dyn Pc, shared: &Shared, method: &Method, path: &str) -> Reply {
    match (method, path) {
        (Method::Get, "/v1/media") => {
            Reply::json(&Playback { hide_card: shared.hide_card.load(std::sync::atomic::Ordering::Relaxed), ..pc.playback() })
        }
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
        (Method::Get, "/v1/buttons") => {
            // Copied out: asking Windows about the microphone can take a while, and the window needs the lock.
            let list = shared.buttons.read().unwrap().clone();
            Reply::json(&buttons::public(&list))
        },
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
        (Method::Get, "/v1/games") => Reply::json(&games::list()),
        (Method::Get, p) if p.starts_with("/v1/games/") && p.ends_with("/cover") => {
            match games::cover(&p["/v1/games/".len()..p.len() - "/cover".len()]) {
                Some(body) => Reply { status: 200, body, content_type: "image/jpeg".into() },
                None => Reply::empty(404),
            }
        }
        (Method::Post, p) if p.starts_with("/v1/games/") => match games::find(&p["/v1/games/".len()..]).map(|g| pc.run(&g.launch)) {
            None => Reply::empty(404),
            Some(Ok(())) => Reply::empty(204),
            Some(Err(error)) => Reply { status: 500, ..Reply::json(&serde_json::json!({ "error": error })) },
        },
        (Method::Post, "/v1/wheel/launch") => match shared.wheel.picked().and_then(|s| games::launch(&s.name, s.steam)).map(|a| pc.run(&a)) {
            None => Reply::empty(404),
            Some(Ok(())) => Reply::empty(204),
            Some(Err(error)) => Reply { status: 500, ..Reply::json(&serde_json::json!({ "error": error })) },
        },
        _ => Reply::empty(404),
    }
}

/// The Show's settings report, answered with what to change. Nothing to do with Windows either, so a permission prompt
/// holding up a button doesn't make the Show look disconnected.
fn settings_route(shared: &Shared, method: &Method, path: &str, body: &[u8]) -> Option<Reply> {
    if (method, path) != (&Method::Post, "/v1/settings") {
        return None;
    }
    let Ok(report) = serde_json::from_slice(body) else { return Some(Reply::empty(400)) };
    let audio = shared.audio.load(std::sync::atomic::Ordering::Relaxed);
    Some(Reply::json(&crate::show_settings::Edits { audio, ..shared.settings.lock().unwrap().report(report) }))
}

/// The game wheel, apart from starting a game: asked for several times a second, and nothing to do with Windows, so it
/// never queues behind the media controls.
fn wheel_route(wheel: &Arc<crate::wheel::Wheel>, method: &Method, path: &str, body: &[u8]) -> Option<Reply> {
    let done = match (method, path.strip_prefix("/v1/wheel")?) {
        (Method::Get, "") => true,
        (Method::Get, "/cover") => {
            let cover = wheel.picked().and_then(|s| games::wheel_cover(&s.name, s.steam));
            return Some(cover.map_or_else(|| Reply::empty(404), |body| Reply { status: 200, body, content_type: "image/jpeg".into() }));
        }
        (Method::Post, game) if game.starts_with("/games/") => {
            let Some(game) = games::find(&game["/games/".len()..]).filter(|g| g.store == "Steam") else {
                return Some(Reply::empty(404));
            };
            return Some(if wheel.add([game.name]) > 0 {
                Reply::empty(204)
            } else {
                Reply { status: 409, ..Reply::json(&serde_json::json!({
                    "error": "The game is already on the wheel or the wheel is full."
                })) }
            });
        }
        (Method::Post, "/start") => wheel.start(),
        (Method::Post, "/spin") => wheel.spin(),
        (Method::Post, "/yes") => wheel.vote(true),
        (Method::Post, "/no") => wheel.vote(false),
        (Method::Post, "/finish") => wheel.finish(),
        (Method::Post, "/leave") => {
            wheel.left();
            return Some(Reply::empty(204));
        }
        (Method::Post, "/name") => {
            let Some(name) = serde_json::from_slice::<serde_json::Value>(body).ok().and_then(|v| v["name"].as_str().map(str::to_string)) else {
                return Some(Reply::empty(400));
            };
            wheel.set_name(&name);
            true
        }
        _ => return None,
    };
    Some(if done { Reply::json(&wheel.view()) } else { Reply::empty(409) })
}

pub fn authorized(header: Option<&str>, token: &str) -> bool {
    let expected = format!("Bearer {token}");
    header.is_some_and(|h| constant_time_eq(h.as_bytes(), expected.as_bytes()))
}

/// How long a request waits for the PC, which can be held up by a Windows permission prompt. Less than the Show's own
/// 4 s, so it hears that the PC is busy, and nothing still queued runs after the Show called it failed.
const PC_TIME: Duration = Duration::from_secs(3);

/// An authorised request on its way to the thread that acts on this PC.
struct Job {
    request: Request,
    asked: Instant,
    reply: mpsc::Sender<Reply>,
}

/// Connects to the Show, and listens for one that connects here itself: older Shows, where the firewall lets them in.
/// Paired routes need the token.
pub fn spawn(pairing: &Pairing, shared: Shared) -> std::io::Result<()> {
    let (jobs, queue) = mpsc::channel::<Job>();
    let state = shared.clone();
    std::thread::spawn(move || {
        // WinRT media objects live on this thread, and what the Show asks for happens in order.
        let pc = Windows::default();
        for job in queue {
            // Nobody waits for it any more: a button pressed back then must not run now.
            if job.asked.elapsed() > PC_TIME {
                continue;
            }
            let Request { method, path, .. } = &job.request;
            // One request going wrong must not take down the only thread serving the Show.
            let reply = std::panic::catch_unwind(std::panic::AssertUnwindSafe(|| route(&pc, &state, method, path)))
                .unwrap_or_else(|_| Reply::empty(500));
            let _ = job.reply.send(reply);
        }
    });
    let (token, dialer) = (shared.token.clone(), shared.dialer.clone());
    let server = Server::new(&pairing.cert_pem, &pairing.key_pem, Arc::new(move |request| answer(&shared, &jobs, request)))?;
    let _ = dialer.set(Dialer::spawn(server.clone(), token));
    // Every interface, so a new DHCP address doesn't need a restart.
    let on = if dial::let_in() { Ipv4Addr::UNSPECIFIED } else { Ipv4Addr::LOCALHOST };
    // After a self-update the old process may still hold the port for a moment.
    let mut attempt = 0;
    let listener = loop {
        match TcpListener::bind((on, port())) {
            Ok(l) => break l,
            Err(_) if attempt < 20 => {
                attempt += 1;
                std::thread::sleep(Duration::from_millis(500));
            }
            Err(e) => return Err(e),
        }
    };
    server.listen(listener);
    Ok(())
}

/// Pairing for anyone; everything else for the paired Show only.
fn answer(shared: &Shared, jobs: &mpsc::Sender<Job>, request: Request) -> Answer {
    if let Some(reply) = pairing_route(shared, &request.method, &request.path, &request.body, Some(request.from)) {
        return Answer::Last(reply);
    }
    if !authorized(request.authorization.as_deref(), &shared.token.read().unwrap()) {
        return Answer::Last(Reply::empty(401));
    }
    *shared.show_ip.lock().unwrap() = Some(request.from);
    *shared.last_seen.lock().unwrap() = Some(Instant::now());
    // Runs as long as the Show listens, on its connection's own thread.
    if request.path == "/v1/audio" && shared.audio.load(std::sync::atomic::Ordering::Relaxed) {
        let (on, token) = (shared.audio.clone(), shared.token.clone());
        // Also ends when the token is replaced, or a Show that was unpaired could keep listening.
        let on = move || on.load(std::sync::atomic::Ordering::Relaxed) && authorized(request.authorization.as_deref(), &token.read().unwrap());
        return Answer::Stream(Box::new(move |out| {
            let _ = crate::audio::stream(out, on);
        }));
    }
    let direct = settings_route(shared, &request.method, &request.path, &request.body)
        .or_else(|| wheel_route(&shared.wheel, &request.method, &request.path, &request.body));
    if let Some(reply) = direct {
        return Answer::Reply(reply);
    }
    let (reply, answered) = mpsc::channel();
    let _ = jobs.send(Job { request, asked: Instant::now(), reply });
    Answer::Reply(answered.recv_timeout(PC_TIME).unwrap_or_else(|_| Reply::empty(503)))
}

pub fn constant_time_eq(a: &[u8], b: &[u8]) -> bool {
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
            pair: Default::default(),
            hide_card: Default::default(),
            audio: Default::default(),
            wheel: Default::default(),
            dialer: Default::default(),
        }
    }

    #[test]
    fn pairing_needs_allow_and_hands_over_the_token_once() {
        let s = shared();
        let show: Option<IpAddr> = Some("192.168.30.136".parse().unwrap());
        let other: Option<IpAddr> = Some("192.168.1.9".parse().unwrap());
        let hello = pairing_route(&s, &Method::Get, "/v1/hello", b"", show).unwrap();
        assert_eq!(serde_json::from_slice::<serde_json::Value>(&hello.body).unwrap()["app"], "homedeck-companion");
        assert!(pairing_route(&s, &Method::Get, "/v1/media", b"", show).is_none(), "everything else still needs the token");

        let r = pairing_route(&s, &Method::Post, "/v1/pair", br#"{"device":"Kitchen"}"#, show).unwrap();
        let id = serde_json::from_slice::<serde_json::Value>(&r.body).unwrap()["id"].as_str().unwrap().to_string();
        let poll = |id: &str| pairing_route(&s, &Method::Get, &format!("/v1/pair/{id}"), b"", show).unwrap();
        assert_eq!(poll(&id).status, 202);
        assert_eq!(poll("nope").status, 404);
        assert_eq!(pairing_route(&s, &Method::Post, "/v1/pair", b"{}", other).unwrap().status, 409, "one request at a time");
        assert_eq!(s.pair.lock().unwrap().as_ref().unwrap().device, "Kitchen");

        s.pair.lock().unwrap().as_mut().unwrap().state = PairState::Allowed;
        assert_eq!(pairing_route(&s, &Method::Post, "/v1/pair", b"{}", other).unwrap().status, 409, "Allow can't be snatched");
        let ok = poll(&id);
        assert_eq!(ok.status, 200);
        assert_eq!(serde_json::from_slice::<serde_json::Value>(&ok.body).unwrap()["token"], "t");
        assert_eq!(poll(&id).status, 404, "the token is handed over once");

        let r = pairing_route(&s, &Method::Post, "/v1/pair", b"", other).unwrap();
        let id = serde_json::from_slice::<serde_json::Value>(&r.body).unwrap()["id"].as_str().unwrap().to_string();
        s.pair.lock().unwrap().as_mut().unwrap().state = PairState::Denied;
        assert_eq!(pairing_route(&s, &Method::Get, &format!("/v1/pair/{id}"), b"", other).unwrap().status, 403);

        let r = pairing_route(&s, &Method::Post, "/v1/pair", b"", show).unwrap();
        let id = serde_json::from_slice::<serde_json::Value>(&r.body).unwrap()["id"].as_str().unwrap().to_string();
        pairing_route(&s, &Method::Delete, "/v1/pair/wrong", b"", other).unwrap();
        assert!(s.pair.lock().unwrap().is_some(), "only the right id cancels");
        pairing_route(&s, &Method::Delete, &format!("/v1/pair/{id}"), b"", show).unwrap();
        assert!(s.pair.lock().unwrap().is_none(), "cancelling takes the prompt down");
    }

    #[test]
    fn only_the_paired_show_reaches_the_pc() {
        let (s, (jobs, queue)) = (shared(), mpsc::channel());
        let from: IpAddr = "192.168.1.5".parse().unwrap();
        let ask = |path: &str, token: Option<&str>| {
            answer(&s, &jobs, Request { method: Method::Get, path: path.into(), authorization: token.map(Into::into), body: vec![], from })
        };
        assert!(matches!(ask("/v1/media", None), Answer::Last(r) if r.status == 401));
        assert!(matches!(ask("/v1/audio", Some("Bearer x")), Answer::Last(r) if r.status == 401));
        assert!(matches!(ask("/v1/hello", None), Answer::Last(r) if r.status == 200));
        assert!(queue.try_recv().is_err() && s.show_ip.lock().unwrap().is_none(), "nobody else counts as the Show");

        s.audio.store(true, std::sync::atomic::Ordering::Relaxed);
        assert!(matches!(ask("/v1/audio", Some("Bearer t")), Answer::Stream(_)));
        std::thread::spawn(move || queue.recv().map(|job| job.reply.send(Reply::empty(204))));
        assert!(matches!(ask("/v1/media", Some("Bearer t")), Answer::Reply(r) if r.status == 204));
        assert_eq!(*s.show_ip.lock().unwrap(), Some(from));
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
        let r = route(&pc, &s, &Method::Get, "/v1/media");
        assert_eq!(r.status, 200);
        let body = String::from_utf8(r.body).unwrap();
        assert!(body.contains("\"title\":\"Song\"") && !body.contains("hideCard"));
        let sync = |s: &Shared| String::from_utf8(settings_route(s, &Method::Post, "/v1/settings", br#"{"fields":[]}"#).unwrap().body).unwrap();
        assert!(!sync(&s).contains("audio"), "off unless asked for");
        s.audio.store(true, std::sync::atomic::Ordering::Relaxed);
        assert!(sync(&s).contains("\"audio\":true"));
        s.hide_card.store(true, std::sync::atomic::Ordering::Relaxed);
        assert!(String::from_utf8(route(&pc, &s, &Method::Get, "/v1/media").body).unwrap().contains("\"hideCard\":true"));
        assert_eq!(route(&pc, &s, &Method::Get, "/v1/media/art").status, 404);
        assert_eq!(route(&pc, &s, &Method::Post, "/v1/media/next").status, 204);
        assert_eq!(route(&pc, &s, &Method::Post, "/v1/media/rewind").status, 404);
        assert_eq!(*pc.media.borrow(), vec!["next"]);
        let refused = Fake { fail: true, ..Default::default() };
        assert_eq!(route(&refused, &s, &Method::Post, "/v1/media/toggle").status, 409);
    }

    #[test]
    fn button_routes() {
        let (pc, s) = (Fake::default(), shared());
        let r = route(&pc, &s, &Method::Get, "/v1/buttons");
        let list: serde_json::Value = serde_json::from_slice(&r.body).unwrap();
        assert_eq!(list.as_array().unwrap().len(), defaults().len());
        assert_eq!(list[0]["label"], "Lock PC");
        assert!(list[0].get("action").is_none());
        assert_eq!(route(&pc, &s, &Method::Post, "/v1/buttons/lock").status, 204);
        assert_eq!(route(&pc, &s, &Method::Post, "/v1/buttons/nope").status, 404);
        assert_eq!(route(&pc, &s, &Method::Get, "/v1/buttons/lock").status, 404);
        assert_eq!(route(&pc, &s, &Method::Get, "/v1/buttons/lock/image").status, 404);
        assert_eq!(route(&pc, &s, &Method::Post, "/v1/media/volume-up").status, 204);
        assert_eq!(route(&pc, &s, &Method::Post, "/v1/media/mute").status, 204);
        assert_eq!(*pc.ran.borrow(), vec!["lock", "volume_up", "mute"]);
        s.buttons.write().unwrap().push(Button { id: "b1".into(), label: "x".into(), color: "#000000".into(), action: Action::Lock, image: None, half: false });
        let failing = Fake { fail: true, ..Default::default() };
        let r = route(&failing, &s, &Method::Post, "/v1/buttons/b1");
        assert_eq!(r.status, 500);
        assert_eq!(r.body, br#"{"error":"no"}"#);
    }

    #[test]
    fn unknown_games_are_not_started() {
        let (pc, s) = (Fake::default(), shared());
        assert_eq!(route(&pc, &s, &Method::Get, "/v1/games/steam-1/cover").status, 404);
        assert_eq!(route(&pc, &s, &Method::Post, "/v1/games/steam-1").status, 404);
        assert!(pc.ran.borrow().is_empty());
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
        let s = shared();
        assert_eq!(settings_route(&s, &Method::Post, "/v1/settings", b"not json").unwrap().status, 400);
        assert!(settings_route(&s, &Method::Get, "/v1/settings", b"").is_none());
        s.settings.lock().unwrap().submit([("clock24h".to_string(), "false".to_string())].into());
        let r = settings_route(&s, &Method::Post, "/v1/settings", br#"{"fields":[]}"#).unwrap();
        assert_eq!(r.status, 200);
        let reply: serde_json::Value = serde_json::from_slice(&r.body).unwrap();
        assert!(reply["id"].as_u64().unwrap() > 0);
        assert_eq!(reply["edits"]["clock24h"], "false");
    }
}
