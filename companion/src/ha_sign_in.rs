//! Signs the Echo Show in to Home Assistant from this PC's browser. Home Assistant sends the browser back here with a
//! one-time code, which goes to the Show; the Show makes itself a token with it. No password or token comes here.

use crate::buttons::{self, Action};
use crate::show_settings::{HaCode, ShowSettings};
use std::io::{BufRead, BufReader, Read, Write};
use std::net::TcpListener;
use std::sync::{Arc, Mutex};
use std::time::{Duration, Instant};

/// How long the browser has to come back.
const WAIT: Duration = Duration::from_secs(300);

pub fn start(base: &str, settings: Arc<Mutex<ShowSettings>>) -> Result<(), String> {
    let base = base.trim().trim_end_matches('/');
    if !(base.starts_with("http://") || base.starts_with("https://")) {
        return Err("Enter Home Assistant's address and apply it first.".into());
    }
    let listener = TcpListener::bind(("127.0.0.1", 0)).map_err(|e| e.to_string())?;
    listener.set_nonblocking(true).map_err(|e| e.to_string())?;
    let port = listener.local_addr().map_err(|e| e.to_string())?.port();
    let mut state = [0u8; 16];
    getrandom::fill(&mut state).map_err(|e| e.to_string())?;
    let state = hex::encode(state);
    let here = format!("http%3A%2F%2F127.0.0.1%3A{port}%2F");
    buttons::run(&Action::Url { url: format!("{base}/auth/authorize?response_type=code&client_id={here}&redirect_uri={here}&state={state}") })?;
    let base_url = base.to_owned();
    std::thread::spawn(move || {
        if let Some(code) = wait(&listener, &state, Instant::now() + WAIT) {
            settings.lock().unwrap().ha_sign_in = Some(HaCode { code, client_id: format!("http://127.0.0.1:{port}/"), base_url });
        }
    });
    Ok(())
}

/// Answers the browser until it brings the code.
fn wait(listener: &TcpListener, state: &str, until: Instant) -> Option<String> {
    while Instant::now() < until {
        let Ok((mut stream, _)) = listener.accept() else {
            std::thread::sleep(Duration::from_millis(100));
            continue;
        };
        // A browser may open a connection it never uses.
        let _ = stream.set_nonblocking(false);
        let _ = stream.set_read_timeout(Some(Duration::from_secs(1)));
        // To the end of the headers: closing on a request half read would cut the answer off.
        let head: Vec<String> = BufReader::new((&stream).take(16 * 1024)).lines().map_while(Result::ok).take_while(|l| !l.is_empty()).collect();
        let code = head.first().and_then(|request| code_in(request, state));
        let (status, text) = if code.is_some() { ("200 OK", "Done. The Echo Show is signing in; you can close this tab.") } else { ("404 Not Found", "") };
        let _ = write!(stream, "HTTP/1.1 {status}\r\nContent-Type: text/plain; charset=utf-8\r\nContent-Length: {}\r\nConnection: close\r\n\r\n{text}", text.len());
        if code.is_some() {
            return code;
        }
    }
    None
}

/// The code in "GET /?code=...&state=... HTTP/1.1", if it answers the sign-in started here.
fn code_in(request: &str, state: &str) -> Option<String> {
    let query = request.strip_prefix("GET /?")?.split(' ').next()?;
    let value = |key: &str| query.split('&').find_map(|p| p.strip_prefix(key)?.strip_prefix('='));
    let code = value("code")?;
    let plain = !code.is_empty() && code.bytes().all(|b| b.is_ascii_alphanumeric() || b == b'-' || b == b'_');
    (value("state")? == state && plain).then(|| code.to_string())
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn only_the_answer_to_this_sign_in_counts() {
        let listener = TcpListener::bind(("127.0.0.1", 0)).unwrap();
        let address = listener.local_addr().unwrap();
        let browser = std::thread::spawn(move || {
            let ask = |path: &str| {
                let mut s = std::net::TcpStream::connect(address).unwrap();
                write!(s, "GET {path} HTTP/1.1\r\nHost: x\r\n\r\n").unwrap();
                let mut reply = String::new();
                let _ = s.read_to_string(&mut reply);
                reply
            };
            assert!(ask("/favicon.ico").contains("404"));
            assert!(ask("/?code=abc&state=other").contains("404"));
            assert!(ask("/?code=a%20b&state=mine").contains("404"));
            assert!(ask("/?code=abc123&state=mine").contains("200 OK"));
        });
        assert_eq!(wait(&listener, "mine", Instant::now() + Duration::from_secs(8)).as_deref(), Some("abc123"));
        browser.join().unwrap();
        assert!(start("ftp://x", Default::default()).is_err());
    }
}
