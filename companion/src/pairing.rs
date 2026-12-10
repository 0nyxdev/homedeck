//! Pairing credentials: a self-signed certificate for the PC's LAN address and a bearer token.
//! HomeDeck stores the code `https://<ip>:<port>/|<cert sha256>|<token>` and pins the certificate.

use sha2::{Digest, Sha256};
use std::fs;
use std::io;
use std::net::IpAddr;
use std::path::PathBuf;

pub const PORT: u16 = 8765;

pub struct Pairing {
    pub cert_pem: String,
    pub key_pem: String,
    pub fingerprint: String,
    pub token: String,
}

pub fn data_dir() -> PathBuf {
    let base = std::env::var_os("LOCALAPPDATA").map(PathBuf::from).unwrap_or_else(std::env::temp_dir);
    base.join("HomeDeck").join("Companion")
}

impl Pairing {
    /// Reuses saved credentials while the address is unchanged; a new address needs a new certificate.
    pub fn load_or_create(ip: IpAddr) -> io::Result<Self> {
        let dir = data_dir();
        fs::create_dir_all(&dir)?;
        let (cert, key, addr) = (dir.join("cert.pem"), dir.join("key.pem"), dir.join("address"));
        let same_address = fs::read_to_string(&addr).map(|a| a.trim() == ip.to_string()).unwrap_or(false);
        if !same_address || !cert.exists() || !key.exists() {
            let generated = rcgen::generate_simple_self_signed(vec![ip.to_string()])
                .map_err(|e| io::Error::other(e.to_string()))?;
            fs::write(&cert, generated.cert.pem())?;
            fs::write(&key, generated.signing_key.serialize_pem())?;
            fs::write(&addr, ip.to_string())?;
        }
        let token_file = dir.join("token");
        let token = match fs::read_to_string(&token_file) {
            Ok(t) if t.trim().len() == 64 => t.trim().to_string(),
            _ => Self::write_new_token()?,
        };
        let cert_pem = fs::read_to_string(&cert)?;
        let fingerprint = fingerprint(&cert_pem).ok_or_else(|| io::Error::other("bad certificate"))?;
        Ok(Self { cert_pem, key_pem: fs::read_to_string(&key)?, fingerprint, token })
    }

    /// Replaces the token: every paired device must pair again.
    pub fn write_new_token() -> io::Result<String> {
        let mut bytes = [0u8; 32];
        getrandom::fill(&mut bytes).map_err(|e| io::Error::other(e.to_string()))?;
        let token = hex::encode(bytes);
        fs::write(data_dir().join("token"), &token)?;
        Ok(token)
    }
}

pub fn code(ip: IpAddr, fingerprint: &str, token: &str) -> String {
    format!("https://{ip}:{PORT}/|{fingerprint}|{token}")
}

/// SHA-256 of the certificate's DER bytes, lowercase hex: what HomeDeck compares on every connection.
fn fingerprint(pem: &str) -> Option<String> {
    let body: String = pem.lines().filter(|l| !l.starts_with("-----")).collect();
    let der = base64_decode(&body)?;
    Some(hex::encode(Sha256::digest(der)))
}

fn base64_decode(s: &str) -> Option<Vec<u8>> {
    const T: &[u8; 64] = b"ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/";
    let mut out = Vec::with_capacity(s.len() * 3 / 4);
    let (mut acc, mut bits) = (0u32, 0);
    for c in s.bytes().filter(|&c| c != b'=' && !c.is_ascii_whitespace()) {
        acc = (acc << 6) | T.iter().position(|&t| t == c)? as u32;
        bits += 6;
        if bits >= 8 {
            bits -= 8;
            out.push((acc >> bits) as u8);
        }
    }
    Some(out)
}

#[cfg(test)]
mod tests {
    use super::base64_decode;

    #[test]
    fn decodes_base64() {
        assert_eq!(base64_decode("aGVsbG8=").unwrap(), b"hello");
        assert_eq!(base64_decode("aGk=").unwrap(), b"hi");
        assert!(base64_decode("a$==").is_none());
    }
}
