//! A small HTTPS server for one household: HTTP/1.1 over rustls, a thread per connection, and a limit on
//! everything a client controls (time, size, connections), since anyone on the network can connect.

use rustls::pki_types::{pem::PemObject, CertificateDer, PrivateKeyDer};
use rustls::{ServerConfig, ServerConnection, StreamOwned};
use std::io::{self, BufRead, BufReader, Read, Write};
use std::net::{IpAddr, TcpListener, TcpStream};
use std::sync::atomic::{AtomicUsize, Ordering};
use std::sync::Arc;
use std::time::{Duration, Instant};

const MAX_CONNECTIONS: usize = 32;
const MAX_HEAD: u64 = 16 * 1024;
const MAX_BODY: usize = 256 * 1024;
/// For one whole request to arrive, TLS handshake included, and for each write to be taken.
const REQUEST_TIME: Duration = Duration::from_secs(10);
/// How long the Show's connection may wait for its next request. Longer than the 5 minutes OkHttp keeps one, or the
/// Show would sometimes ask on a connection just closed, and fail.
const IDLE_TIME: Duration = Duration::from_secs(330);

#[derive(Clone, Copy, PartialEq, Debug)]
pub enum Method {
    Get,
    Post,
    Delete,
    Other,
}

pub struct Request {
    pub method: Method,
    pub path: String,
    pub authorization: Option<String>,
    pub body: Vec<u8>,
    pub from: IpAddr,
}

pub struct Reply {
    pub status: u16,
    pub body: Vec<u8>,
    pub content_type: String,
}

pub enum Answer {
    /// Keeps the connection open for the next request.
    Reply(Reply),
    /// Closes it: a client without the token gets no connection to hold on to.
    Last(Reply),
    /// Hands the connection over, to write a whole response of its own.
    Stream(Box<dyn FnOnce(Box<dyn Write + Send>)>),
}

pub type Handler = dyn Fn(Request) -> Answer + Send + Sync;

/// Answers the Show, whichever side made the connection.
pub struct Server {
    config: Arc<ServerConfig>,
    open: Arc<AtomicUsize>,
    handler: Arc<Handler>,
}

impl Server {
    pub fn new(cert_pem: &str, key_pem: &str, handler: Arc<Handler>) -> io::Result<Arc<Self>> {
        let cert = CertificateDer::from_pem_slice(cert_pem.as_bytes()).map_err(io::Error::other)?;
        let key = PrivateKeyDer::from_pem_slice(key_pem.as_bytes()).map_err(io::Error::other)?;
        let config = ServerConfig::builder_with_provider(Arc::new(crypto()))
            .with_safe_default_protocol_versions()
            .and_then(|b| b.with_no_client_auth().with_single_cert(vec![cert], key))
            .map_err(io::Error::other)?;
        Ok(Arc::new(Self { config: Arc::new(config), open: Default::default(), handler }))
    }

    /// Serves `listener` on threads of its own for as long as the process runs.
    pub fn listen(self: Arc<Self>, listener: TcpListener) {
        std::thread::spawn(move || loop {
            // A failed accept is about one connection, or passes; the listener itself stays good.
            let Ok((tcp, _)) = listener.accept() else {
                std::thread::sleep(Duration::from_millis(100));
                continue;
            };
            self.clone().talk(tcp);
        });
    }

    /// Serves one connection on a thread of its own, or closes it when there are too many.
    pub fn talk(self: Arc<Self>, tcp: TcpStream) {
        let slot = Slot(self.open.clone());
        if slot.0.fetch_add(1, Ordering::Relaxed) >= MAX_CONNECTIONS {
            return; // dropping them closes the connection and gives the slot back
        }
        let _ = std::thread::Builder::new().spawn(move || {
            let _slot = slot;
            let Ok(from) = tcp.peer_addr() else { return };
            let _ = connection(tcp, from.ip(), self.config.clone(), &*self.handler);
        });
    }
}

/// Deprecated only for lacking post-quantum key exchange, which the Show's Android 11 doesn't have either.
#[allow(deprecated)]
fn crypto() -> rustls::crypto::CryptoProvider {
    rustls::crypto::ring::default_provider()
}

struct Slot(Arc<AtomicUsize>);

impl Drop for Slot {
    fn drop(&mut self) {
        self.0.fetch_sub(1, Ordering::Relaxed);
    }
}

/// A socket whose reads end at a set time, however slowly the bytes come in.
struct Timed {
    tcp: TcpStream,
    until: Instant,
}

impl Read for Timed {
    fn read(&mut self, buf: &mut [u8]) -> io::Result<usize> {
        let left = self.until.saturating_duration_since(Instant::now());
        if left.is_zero() {
            return Err(io::ErrorKind::TimedOut.into());
        }
        self.tcp.set_read_timeout(Some(left))?;
        self.tcp.read(buf)
    }
}

impl Write for Timed {
    fn write(&mut self, buf: &[u8]) -> io::Result<usize> {
        self.tcp.write(buf)
    }
    fn flush(&mut self) -> io::Result<()> {
        self.tcp.flush()
    }
}

fn connection(tcp: TcpStream, from: IpAddr, config: Arc<ServerConfig>, handler: &Handler) -> io::Result<()> {
    tcp.set_nodelay(true)?;
    tcp.set_write_timeout(Some(REQUEST_TIME))?;
    let tls = ServerConnection::new(config).map_err(io::Error::other)?;
    let mut stream = BufReader::new(StreamOwned::new(tls, Timed { tcp, until: Instant::now() + REQUEST_TIME }));
    loop {
        if stream.fill_buf()?.is_empty() {
            return Ok(()); // the client is done
        }
        stream.get_mut().sock.until = Instant::now() + REQUEST_TIME;
        let (request, client_keeps) = match read_request(&mut stream, from)? {
            Ok(r) => r,
            Err(status) => return write_reply(stream.get_mut(), Reply { status, body: Vec::new(), content_type: "text/plain".into() }, false),
        };
        let (reply, keep) = match handler(request) {
            Answer::Reply(r) => (r, client_keeps),
            Answer::Last(r) => (r, false),
            Answer::Stream(run) => {
                run(Box::new(stream.into_inner()));
                return Ok(());
            }
        };
        write_reply(stream.get_mut(), reply, keep)?;
        if !keep {
            return Ok(());
        }
        stream.get_mut().sock.until = Instant::now() + IDLE_TIME;
    }
}

/// One request and whether the client keeps the connection, or the status to refuse it with.
fn read_request(stream: &mut impl BufRead, from: IpAddr) -> io::Result<Result<(Request, bool), u16>> {
    let mut head = stream.by_ref().take(MAX_HEAD);
    let mut line = || -> io::Result<Option<String>> {
        let mut bytes = Vec::new();
        head.read_until(b'\n', &mut bytes)?;
        // No line end: the head is too long, or the client left halfway.
        Ok(bytes.ends_with(b"\n").then(|| String::from_utf8_lossy(&bytes).trim_end().to_string()))
    };
    let Some(first) = line()? else { return Ok(Err(400)) };
    let mut parts = first.split(' ');
    let (Some(method), Some(path), Some(version)) = (parts.next(), parts.next(), parts.next()) else { return Ok(Err(400)) };
    let method = match method {
        "GET" => Method::Get,
        "POST" => Method::Post,
        "DELETE" => Method::Delete,
        _ => Method::Other,
    };
    let (mut authorization, mut length, mut keep) = (None, 0usize, version == "HTTP/1.1");
    loop {
        let Some(l) = line()? else { return Ok(Err(400)) };
        if l.is_empty() {
            break;
        }
        let Some((name, value)) = l.split_once(':') else { return Ok(Err(400)) };
        let value = value.trim();
        match name.to_ascii_lowercase().as_str() {
            "authorization" => authorization = Some(value.to_string()),
            "connection" if value.eq_ignore_ascii_case("close") => keep = false,
            "content-length" => match value.parse() {
                Ok(n) if n <= MAX_BODY => length = n,
                Ok(_) => return Ok(Err(413)),
                Err(_) => return Ok(Err(400)),
            },
            // The Show always sends a length; anything else would be misread as the next request.
            "transfer-encoding" => return Ok(Err(411)),
            _ => {}
        }
    }
    let path = path.to_string();
    let mut body = vec![0; length];
    stream.read_exact(&mut body)?;
    Ok(Ok((Request { method, path, authorization, body, from }, keep)))
}

fn write_reply(out: &mut impl Write, reply: Reply, keep: bool) -> io::Result<()> {
    let mut bytes = format!(
        "HTTP/1.1 {} {}\r\nContent-Type: {}\r\nCache-Control: no-store\r\nConnection: {}\r\n",
        reply.status,
        if reply.status < 400 { "OK" } else { "Error" },
        reply.content_type,
        if keep { "keep-alive" } else { "close" },
    )
    .into_bytes();
    if reply.status != 204 {
        bytes.extend(format!("Content-Length: {}\r\n", reply.body.len()).bytes());
    }
    bytes.extend(b"\r\n");
    bytes.extend(&reply.body);
    out.write_all(&bytes)?;
    out.flush()
}

#[cfg(test)]
mod tests {
    use super::*;
    use rustls::pki_types::ServerName;
    use rustls::{ClientConfig, ClientConnection, RootCertStore};
    use std::net::SocketAddr;

    struct Test {
        at: SocketAddr,
        tls: Arc<ClientConfig>,
    }

    type Client = StreamOwned<ClientConnection, TcpStream>;

    /// Echoes the path; "/last" and "/stream" show the other two answers.
    fn start() -> Test {
        let made = rcgen::generate_simple_self_signed(vec!["localhost".into()]).unwrap();
        let (cert, key) = (made.cert.pem(), made.signing_key.serialize_pem());
        let listener = TcpListener::bind("127.0.0.1:0").unwrap();
        let at = listener.local_addr().unwrap();
        let handler = |r: Request| {
            let reply = Reply { status: 200, body: [r.path.as_bytes(), b" ", &r.body].concat(), content_type: "text/plain".into() };
            match r.path.as_str() {
                "/last" => Answer::Last(reply),
                "/stream" => Answer::Stream(Box::new(|mut out| out.write_all(b"raw").and_then(|()| out.flush()).unwrap())),
                _ => Answer::Reply(reply),
            }
        };
        Server::new(&cert, &key, Arc::new(handler)).unwrap().listen(listener);
        let mut roots = RootCertStore::empty();
        roots.add(CertificateDer::from_pem_slice(cert.as_bytes()).unwrap()).unwrap();
        let tls = ClientConfig::builder_with_provider(Arc::new(crypto()))
            .with_safe_default_protocol_versions().unwrap().with_root_certificates(roots).with_no_client_auth();
        Test { at, tls: Arc::new(tls) }
    }

    impl Test {
        fn connect(&self) -> Client {
            let tcp = TcpStream::connect(self.at).unwrap();
            tcp.set_read_timeout(Some(Duration::from_secs(5))).unwrap();
            StreamOwned::new(ClientConnection::new(self.tls.clone(), ServerName::try_from("localhost").unwrap()).unwrap(), tcp)
        }
        fn send(&self, request: &str) -> Client {
            let mut c = self.connect();
            c.write_all(request.as_bytes()).unwrap();
            c.flush().unwrap();
            c
        }
        fn ask(&self, request: &str) -> String {
            read_all(&mut self.send(request))
        }
    }

    /// Until the server closes, with or without a TLS goodbye.
    fn read_all(c: &mut Client) -> String {
        let mut bytes = Vec::new();
        let _ = c.read_to_end(&mut bytes);
        String::from_utf8(bytes).unwrap()
    }

    #[test]
    fn serves_several_requests_on_one_connection() {
        let t = start();
        let mut c = t.send("POST /a HTTP/1.1\r\nContent-Length: 2\r\n\r\nhiGET /b HTTP/1.1\r\n\r\nGET /last HTTP/1.1\r\n\r\n");
        let all = read_all(&mut c);
        assert!(all.contains("\r\n\r\n/a hi") && all.contains("\r\n\r\n/b ") && all.ends_with("\r\n\r\n/last "), "{all}");
        assert_eq!(all.matches("Connection: keep-alive").count(), 2);
        assert_eq!(t.ask("GET /stream HTTP/1.1\r\n\r\n"), "raw");
    }

    #[test]
    fn stalled_clients_do_not_hold_up_others() {
        let t = start();
        // Not a word; halfway through a head; and a body that never comes.
        let _silent = TcpStream::connect(t.at).unwrap();
        let _head = t.send("GET /a HT");
        let _body = t.send("POST /a HTTP/1.1\r\nContent-Length: 5000\r\n\r\n");
        let asked = Instant::now();
        assert!(t.ask("GET /last HTTP/1.1\r\n\r\n").ends_with("/last "));
        assert!(asked.elapsed() < Duration::from_secs(3));
    }

    #[test]
    fn refuses_what_it_will_not_read() {
        let t = start();
        for (request, status) in [
            ("POST /a HTTP/1.1\r\nContent-Length: 1000000000000000\r\n\r\n", "413"),
            ("POST /a HTTP/1.1\r\nContent-Length: 99999999999999999999999\r\n\r\n", "400"),
            ("POST /a HTTP/1.1\r\nTransfer-Encoding: chunked\r\n\r\n", "411"),
            ("nonsense\r\n\r\n", "400"),
        ] {
            assert!(t.ask(request).starts_with(&format!("HTTP/1.1 {status} ")), "{request}");
        }
        assert!(t.ask("GET /last HTTP/1.1\r\n\r\n").ends_with("/last "), "and carries on");
    }

    #[test]
    fn a_request_that_trickles_in_runs_out_of_time() {
        let listener = TcpListener::bind("127.0.0.1:0").unwrap();
        let at = listener.local_addr().unwrap();
        let feeder = std::thread::spawn(move || {
            let mut c = TcpStream::connect(at).unwrap();
            while c.write_all(b"x").is_ok() {
                std::thread::sleep(Duration::from_millis(20));
            }
        });
        let mut slow = Timed { tcp: listener.accept().unwrap().0, until: Instant::now() + Duration::from_millis(300) };
        let started = Instant::now();
        assert!(io::copy(&mut slow, &mut io::sink()).is_err());
        assert!(started.elapsed() < Duration::from_secs(2));
        drop(slow);
        feeder.join().unwrap();
    }

    #[test]
    fn connections_are_limited_and_given_back() {
        let t = start();
        let held: Vec<_> = (0..MAX_CONNECTIONS).map(|_| TcpStream::connect(t.at).unwrap()).collect();
        std::thread::sleep(Duration::from_millis(200));
        let mut extra = TcpStream::connect(t.at).unwrap();
        extra.set_read_timeout(Some(Duration::from_secs(3))).unwrap();
        assert!(!matches!(extra.read(&mut [0; 1]), Ok(1..)), "turned away");
        drop(held);
        std::thread::sleep(Duration::from_millis(300));
        assert!(t.ask("GET /last HTTP/1.1\r\n\r\n").ends_with("/last "));
    }
}
