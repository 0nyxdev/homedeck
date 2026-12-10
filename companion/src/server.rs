//! HTTPS API for HomeDeck. Every request needs `Authorization: Bearer <token>`.
//!
//! GET  /v1/media            -> Playback JSON
//! GET  /v1/media/art        -> album art bytes (404 when none)
//! POST /v1/media/{toggle|previous|next}

use crate::media::Media;
use crate::pairing::{Pairing, PORT};
use std::net::{IpAddr, SocketAddr};
use std::sync::{Arc, RwLock};
use tiny_http::{Header, Method, Response, Server, SslConfig};

pub fn spawn(ip: IpAddr, pairing: &Pairing, token: Arc<RwLock<String>>) -> std::io::Result<()> {
    let server = Server::https(
        SocketAddr::new(ip, PORT),
        SslConfig { certificate: pairing.cert_pem.clone().into_bytes(), private_key: pairing.key_pem.clone().into_bytes() },
    )
    .map_err(|e| std::io::Error::other(e.to_string()))?;
    std::thread::spawn(move || {
        // WinRT media objects live on this thread; created here so the UI thread never blocks on them.
        let media = match Media::new() {
            Ok(m) => m,
            Err(_) => return,
        };
        for request in server.incoming_requests() {
            let expected = format!("Bearer {}", token.read().map(|t| t.clone()).unwrap_or_default());
            let authorized = request
                .headers()
                .iter()
                .find(|h| h.field.equiv("Authorization"))
                .is_some_and(|h| constant_time_eq(h.value.as_str().as_bytes(), expected.as_bytes()));
            if !authorized {
                let _ = request.respond(Response::empty(401));
                continue;
            }
            let no_store = Header::from_bytes("Cache-Control", "no-store").unwrap();
            let response = match (request.method(), request.url()) {
                (Method::Get, "/v1/media") => {
                    let body = serde_json::to_string(&media.playback()).unwrap_or_default();
                    Response::from_string(body)
                        .with_header(Header::from_bytes("Content-Type", "application/json").unwrap())
                        .boxed()
                }
                (Method::Get, "/v1/media/art") => match media.art() {
                    Some((bytes, mime)) => Response::from_data(bytes)
                        .with_header(Header::from_bytes("Content-Type", mime.as_bytes()).unwrap())
                        .boxed(),
                    None => Response::empty(404).boxed(),
                },
                (Method::Post, path) if path.starts_with("/v1/media/") => {
                    let action = &path["/v1/media/".len()..];
                    if !matches!(action, "toggle" | "previous" | "next") {
                        Response::empty(404).boxed()
                    } else if media.send(action) {
                        Response::empty(204).boxed()
                    } else {
                        Response::empty(409).boxed()
                    }
                }
                _ => Response::empty(404).boxed(),
            };
            let _ = request.respond(response.with_header(no_store));
        }
    });
    Ok(())
}

fn constant_time_eq(a: &[u8], b: &[u8]) -> bool {
    a.len() == b.len() && a.iter().zip(b).fold(0u8, |acc, (x, y)| acc | (x ^ y)) == 0
}

#[cfg(test)]
mod tests {
    use super::constant_time_eq;

    #[test]
    fn compares_tokens() {
        assert!(constant_time_eq(b"Bearer ab", b"Bearer ab"));
        assert!(!constant_time_eq(b"Bearer ab", b"Bearer ac"));
        assert!(!constant_time_eq(b"Bearer a", b"Bearer ab"));
    }
}
