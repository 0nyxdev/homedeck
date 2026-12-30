//! Connects to the Echo Show, so the Show never has to connect to this PC: Windows Firewall lets connections out
//! without a rule, or a prompt, but not in. Each one waits, spare, until the Show sends its requests down it, and is
//! then served by http.rs like any other. `PcDoor.kt` is the Show's side and describes the greeting.

use crate::http::Server;
use crate::pairing::{data_dir, write_file};
use std::collections::HashMap;
use std::io::{self, Read, Write};
use std::net::{IpAddr, Ipv4Addr, SocketAddr, TcpStream};
use std::path::PathBuf;
use std::sync::atomic::{AtomicBool, Ordering};
use std::sync::{mpsc, Arc, Mutex, RwLock};
use std::time::{Duration, Instant};

const PORT: u16 = 8766;
const HELLO: &[u8] = b"HomeDeck1";
/// Connections kept ready for each Show. One is replaced as soon as it is used.
const SPARE: u64 = 3;
/// How long one is held before a fresh one takes over: more than the 15 s the Show trusts one for.
const HOLD: Duration = Duration::from_secs(17);
const CONNECT_TIME: Duration = Duration::from_millis(700);
const GREETING_TIME: Duration = Duration::from_secs(3);
const KNOWN_GAP: Duration = Duration::from_secs(5);
const SEARCH_MIN: Duration = Duration::from_secs(15);
const SEARCH_UNPAIRED: Duration = Duration::from_secs(60);
const SEARCH_MAX: Duration = Duration::from_secs(15 * 60);
const REMEMBERED: usize = 8;

#[derive(Clone, Copy, PartialEq, Debug)]
pub enum Welcome {
    /// The Show has this PC's token.
    Paired,
    /// It is looking for a PC to pair with.
    Pairing,
}

pub struct Dialer {
    server: Arc<Server>,
    token: Arc<RwLock<String>>,
    /// How many connections are being kept to each Show.
    keeping: Mutex<HashMap<IpAddr, u64>>,
    /// Where paired Shows were last found, newest first.
    known: Mutex<Vec<IpAddr>>,
    /// The setup guide is open: search as often as at the start.
    pub looking: AtomicBool,
}

impl Dialer {
    pub fn spawn(server: Arc<Server>, token: Arc<RwLock<String>>) -> Arc<Self> {
        let known = std::fs::read(file()).ok().and_then(|b| serde_json::from_slice(&b).ok()).unwrap_or_default();
        let dialer = Arc::new(Self { server, token, keeping: Default::default(), known: Mutex::new(known), looking: Default::default() });
        let d = dialer.clone();
        std::thread::spawn(move || d.run());
        dialer
    }

    /// Tries the Show at an address typed by the user, and keeps to it if it answers.
    pub fn reach(self: &Arc<Self>, ip: IpAddr) -> Option<Welcome> {
        let (_, welcome) = dial(SocketAddr::new(ip, PORT), &self.token.read().unwrap())?;
        self.keep(ip, welcome);
        Some(welcome)
    }

    fn run(self: Arc<Self>) {
        let mut gap = SEARCH_MIN;
        let mut next = Instant::now();
        loop {
            let known = self.known.lock().unwrap().clone();
            for ip in &known {
                if !self.keeping.lock().unwrap().contains_key(ip) {
                    self.reach(*ip);
                }
            }
            let all_here = !known.is_empty() && known.iter().all(|ip| self.keeping.lock().unwrap().contains_key(ip));
            if self.looking.load(Ordering::Relaxed) {
                gap = SEARCH_MIN;
                next = next.min(Instant::now() + gap);
            } else if all_here {
                gap = SEARCH_MIN; // for when one goes
                next = Instant::now() + gap;
            }
            if Instant::now() >= next {
                for ip in search() {
                    if !self.keeping.lock().unwrap().contains_key(&ip) {
                        self.reach(ip);
                    }
                }
                next = Instant::now() + gap;
                gap = (gap * 2).min(if known.is_empty() { SEARCH_UNPAIRED } else { SEARCH_MAX });
            }
            std::thread::sleep(KNOWN_GAP);
        }
    }

    fn keep(self: &Arc<Self>, ip: IpAddr, welcome: Welcome) {
        if welcome == Welcome::Paired {
            self.remember(ip);
        }
        let missing = {
            let mut keeping = self.keeping.lock().unwrap();
            let n = keeping.entry(ip).or_default();
            SPARE - std::mem::replace(n, SPARE)
        };
        for i in 0..missing {
            let d = self.clone();
            std::thread::spawn(move || {
                // Apart, so they aren't all renewed at once.
                d.stay(SocketAddr::new(ip, PORT), HOLD + Duration::from_secs(i));
                let mut keeping = d.keeping.lock().unwrap();
                if let Some(n) = keeping.get_mut(&ip) {
                    *n -= 1;
                    if *n == 0 {
                        keeping.remove(&ip);
                    }
                }
            });
        }
    }

    /// Keeps one spare connection until the Show has gone, or no longer wants this PC.
    fn stay(&self, to: SocketAddr, hold: Duration) {
        let mut held = None;
        let mut failures = 0;
        while failures < 3 {
            let token = self.token.read().unwrap().clone();
            let Some((tcp, welcome)) = dial(to, &token) else {
                failures += 1;
                std::thread::sleep(Duration::from_secs(1));
                continue;
            };
            failures = 0;
            if welcome == Welcome::Paired {
                self.remember(to.ip());
            }
            drop(held.take()); // only now, so the Show always has one
            match used(&tcp, hold) {
                Some(true) => self.server.clone().talk(tcp),
                Some(false) => std::thread::sleep(Duration::from_millis(500)), // closed by the Show
                None => held = Some(tcp),
            }
        }
    }

    fn remember(&self, ip: IpAddr) {
        let mut known = self.known.lock().unwrap();
        if known.contains(&ip) {
            return;
        }
        known.insert(0, ip);
        known.truncate(REMEMBERED);
        let _ = write_file(&file(), serde_json::to_vec(&*known).unwrap_or_default());
    }
}

fn file() -> PathBuf {
    data_dir().join("shows.json")
}

/// Whether the Show started using it (true) or closed it (false), or None when neither came in time.
fn used(tcp: &TcpStream, hold: Duration) -> Option<bool> {
    let _ = tcp.set_read_timeout(Some(hold));
    match tcp.peek(&mut [0]) {
        Ok(n) => Some(n > 0),
        Err(e) if matches!(e.kind(), io::ErrorKind::TimedOut | io::ErrorKind::WouldBlock) => None,
        Err(_) => Some(false),
    }
}

/// A connection the Show has let in: as its paired PC, or else as one it could pair with.
fn dial(to: SocketAddr, token: &str) -> Option<(TcpStream, Welcome)> {
    [Welcome::Paired, Welcome::Pairing].into_iter().find_map(|as_| Some((greet(to, token, as_).ok()?, as_)))
}

/// Straight there when it's on this PC's own network: a VPN that also offers that network would otherwise carry it.
fn connect(to: SocketAddr) -> io::Result<TcpStream> {
    use socket2::{Domain, Socket, Type};
    let socket = Socket::new(Domain::for_address(to), Type::STREAM, None)?;
    if let (Ok(IpAddr::V4(own)), IpAddr::V4(show)) = (local_ip_address::local_ip(), to.ip()) {
        if own.octets()[..3] == show.octets()[..3] {
            socket.bind(&SocketAddr::from((own, 0)).into())?;
        }
    }
    socket.connect_timeout(&to.into(), CONNECT_TIME)?;
    Ok(socket.into())
}

fn greet(to: SocketAddr, token: &str, as_: Welcome) -> io::Result<TcpStream> {
    let mut tcp = connect(to)?;
    tcp.set_nodelay(true)?;
    tcp.set_read_timeout(Some(GREETING_TIME))?;
    tcp.set_write_timeout(Some(GREETING_TIME))?;
    let mut hello = [0; 25];
    tcp.read_exact(&mut hello)?;
    if !hello.starts_with(HELLO) {
        return Err(io::ErrorKind::InvalidData.into());
    }
    let mut answer = [0; 33];
    match as_ {
        Welcome::Paired => {
            answer[0] = b'L';
            answer[1..].copy_from_slice(&proof(token, &hello));
        }
        Welcome::Pairing => answer[0] = b'S',
    }
    tcp.write_all(&answer)?;
    let mut yes = [0];
    tcp.read_exact(&mut yes)?;
    if yes == *b"Y" { Ok(tcp) } else { Err(io::ErrorKind::InvalidData.into()) }
}

fn proof(token: &str, hello: &[u8]) -> [u8; 32] {
    let tag = ring::hmac::sign(&ring::hmac::Key::new(ring::hmac::HMAC_SHA256, token.as_bytes()), hello);
    tag.as_ref().try_into().expect("SHA-256 is 32 bytes")
}

/// Every address in this PC's /24 with something listening on the Show's port.
fn search() -> Vec<IpAddr> {
    let Ok(IpAddr::V4(own)) = local_ip_address::local_ip() else { return Vec::new() };
    if !own.is_private() {
        return Vec::new();
    }
    let [a, b, c, me] = own.octets();
    let hosts = Mutex::new((1..=254).filter(|&h| h != me));
    let (found, all) = mpsc::channel();
    std::thread::scope(|s| {
        for _ in 0..32 {
            let (hosts, found) = (&hosts, found.clone());
            s.spawn(move || loop {
                let Some(h) = hosts.lock().unwrap().next() else { return };
                let ip = IpAddr::V4(Ipv4Addr::new(a, b, c, h));
                if connect(SocketAddr::new(ip, PORT)).is_ok() {
                    let _ = found.send(ip);
                }
            });
        }
    });
    drop(found);
    all.into_iter().collect()
}

/// Whether a rule lets the Show in, as older installers added: only then does the companion also listen on the network.
/// Listening there without one makes Windows ask the user about it.
pub fn let_in() -> bool {
    const RULES: &str = r"SYSTEM\CurrentControlSet\Services\SharedAccess\Parameters\FirewallPolicy\FirewallRules";
    let Ok(exe) = std::env::current_exe() else { return false };
    let Ok(rules) = winreg::RegKey::predef(winreg::enums::HKEY_LOCAL_MACHINE).open_subkey(RULES) else { return false };
    let lets_in = rules.enum_values().flatten().any(|(_, v)| allows(&v.to_string(), &exe.to_string_lossy()));
    lets_in
}

fn allows(rule: &str, exe: &str) -> bool {
    let has = |field: &str| rule.split('|').any(|f| f.eq_ignore_ascii_case(field));
    has("Action=Allow") && has("Active=TRUE") && has("Dir=In") && has("Protocol=6") && has(&format!("App={exe}"))
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::net::TcpListener;

    /// A Show that expects `token`, or anyone when `pairing`.
    fn show(token: &'static str, pairing: bool) -> (SocketAddr, mpsc::Receiver<TcpStream>) {
        let door = TcpListener::bind("127.0.0.1:0").unwrap();
        let (at, (let_in, arrivals)) = (door.local_addr().unwrap(), mpsc::channel());
        std::thread::spawn(move || {
            for tcp in door.incoming() {
                let mut tcp = tcp.unwrap();
                let hello = [HELLO, &[7; 16]].concat();
                tcp.write_all(&hello).unwrap();
                let mut answer = [0; 33];
                tcp.read_exact(&mut answer).unwrap();
                if (answer[0] == b'L' && answer[1..] == proof(token, &hello)) || (answer[0] == b'S' && pairing) {
                    tcp.write_all(b"Y").unwrap();
                    let_in.send(tcp).unwrap();
                }
            }
        });
        (at, arrivals)
    }

    #[test]
    fn the_show_decides_who_gets_in() {
        let as_ = |at, token| dial(at, token).map(|(_, w)| w);
        let (at, _in) = show("t", false);
        assert_eq!(as_(at, "t"), Some(Welcome::Paired));
        assert_eq!(as_(at, "other"), None);
        let (at, _in) = show("t", true);
        assert_eq!(as_(at, "other"), Some(Welcome::Pairing));
    }

    #[test]
    fn matches_the_show_s_proof() {
        // The same values as PcDoorTest.
        assert_eq!(hex::encode(proof("token", b"HomeDeck1")), PROOF);
    }
    const PROOF: &str = "f802a8a56cad90255dce46c7787e736228922b1b3f0bd4a899981b0dd940ed4a";

    #[test]
    fn a_spare_is_used_closed_or_kept() {
        let (at, arrivals) = show("t", false);
        let next = || (dial(at, "t").unwrap().0, arrivals.recv().unwrap());
        let (pc, mut show) = next();
        assert_eq!(used(&pc, Duration::from_millis(50)), None);
        show.write_all(b"x").unwrap();
        assert_eq!(used(&pc, Duration::from_secs(3)), Some(true));
        let (pc, show) = next();
        drop(show);
        assert_eq!(used(&pc, Duration::from_secs(3)), Some(false));
    }

    #[test]
    fn reads_firewall_rules() {
        let rule = r"v2.32|Action=Allow|Active=TRUE|Dir=In|Protocol=6|LPort=8765|App=C:\A b\c.exe|Name=x|";
        assert!(allows(rule, r"c:\a b\C.exe"));
        assert!(!allows(rule, r"C:\c.exe"));
        assert!(!allows(&rule.replace("Allow", "Block"), r"C:\A b\c.exe"));
        assert!(!allows(&rule.replace("TRUE", "FALSE"), r"C:\A b\c.exe"));
    }
}
