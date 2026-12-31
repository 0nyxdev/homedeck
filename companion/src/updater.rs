//! Updates from GitHub Releases: finding and checking them, and the companion replacing itself. `adb` installs
//! HomeDeck's on the Echo Show.
//!
//! Versions are CalVer `YYYY.M.N` (N counts releases within the month), tagged `vYYYY.M.N`.

use crate::net::agent;
use sha2::{Digest, Sha256};
use std::path::Path;
use std::process::Command;

pub const REPO: &str = "0nyxdev/homedeck";
pub const VERSION: &str = match option_env!("HOMEDECK_VERSION") {
    Some(v) => v,
    None => "dev",
};

#[derive(Clone, Debug, PartialEq)]
pub struct Asset {
    pub name: String,
    /// API URL; downloads need `Accept: application/octet-stream`.
    pub url: String,
    /// `sha256:<hex>` when GitHub provides it.
    pub digest: Option<String>,
}

#[derive(Clone, Debug, PartialEq)]
pub struct Release {
    pub version: String,
    pub apk: Option<Asset>,
    pub exe: Option<Asset>,
}

impl Release {
    /// The APK's own version, from its name: a release that didn't change the app carries the previous APK.
    pub fn apk_version(&self) -> Option<&str> {
        self.apk.as_ref()?.name.strip_prefix("homedeck-")?.strip_suffix(".apk")
    }
}

/// Numeric parts of a version; "dev" and other non-numeric versions sort before every release.
fn parts(v: &str) -> Vec<u64> {
    v.trim_start_matches('v').split('.').map(|p| p.parse().unwrap_or(0)).collect()
}

/// True when `candidate` is a later release than `current`.
pub fn newer(candidate: &str, current: &str) -> bool {
    parts(candidate) > parts(current)
}

fn get(url: &str, accept: &str) -> Result<ureq::Body, String> {
    let request = agent()
        .get(url)
        .header("Accept", accept)
        .header("User-Agent", "homedeck-companion")
        .header("X-GitHub-Api-Version", "2022-11-28");
    request.call().map(|r| r.into_body()).map_err(|e| match e {
        ureq::Error::StatusCode(404) => "No release found yet.".to_string(),
        ureq::Error::StatusCode(403) => "GitHub is limiting update checks. Try again in an hour.".to_string(),
        e => format!("GitHub unreachable: {e}"),
    })
}

pub fn parse_release(json: &serde_json::Value) -> Option<Release> {
    let version = json["tag_name"].as_str()?.trim_start_matches('v').to_string();
    let assets = json["assets"].as_array()?;
    let find = |prefix: &str, suffix: &str| {
        assets.iter().find(|a| a["name"].as_str().is_some_and(|n| n.starts_with(prefix) && n.ends_with(suffix))).map(|a| Asset {
            name: a["name"].as_str().unwrap_or_default().to_string(),
            url: a["url"].as_str().unwrap_or_default().to_string(),
            digest: a["digest"].as_str().map(str::to_string),
        })
    };
    // The bare exe, not the installer, is what the companion swaps in.
    Some(Release { version, apk: find("homedeck-", ".apk"), exe: find("homedeck-companion-", ".exe") })
}

/// The points under "What's new" in a release's text; WHATSNEW.md is where they are written.
fn notes(body: &str) -> impl Iterator<Item = String> + '_ {
    body.lines()
        .map(str::trim)
        .skip_while(|l| !l.eq_ignore_ascii_case("## What's new"))
        .skip(1)
        .take_while(|l| !l.starts_with('#'))
        .filter_map(|l| l.strip_prefix("- ").or(l.strip_prefix("* ")))
        .map(|l| l.replace("**", ""))
}

/// What someone going from version `after` to `up_to` gets, over every release between, in the order of `releases`.
pub fn whats_new(releases: &serde_json::Value, after: &str, up_to: &str) -> Vec<String> {
    let mut all: Vec<String> = Vec::new();
    for r in releases.as_array().into_iter().flatten() {
        let tag = r["tag_name"].as_str().unwrap_or_default();
        if newer(tag, after) && !newer(tag, up_to) {
            for n in notes(r["body"].as_str().unwrap_or_default()) {
                if !all.contains(&n) {
                    all.push(n);
                }
            }
        }
    }
    all
}

/// The recent releases, newest first, for [`whats_new`].
pub fn releases() -> Result<serde_json::Value, String> {
    get(&format!("https://api.github.com/repos/{REPO}/releases"), "application/vnd.github+json")?.read_json().map_err(|e| e.to_string())
}

pub fn latest() -> Result<Release, String> {
    let json: serde_json::Value = get(&format!("https://api.github.com/repos/{REPO}/releases/latest"), "application/vnd.github+json")?
        .read_json()
        .map_err(|e| e.to_string())?;
    parse_release(&json).ok_or_else(|| "The latest release has no version tag.".into())
}

/// Downloads an asset to `dest`, if it matches the SHA-256 GitHub lists for it.
pub fn download(asset: &Asset, dest: &Path) -> Result<(), String> {
    let bytes = get(&asset.url, "application/octet-stream")?
        .with_config()
        .limit(300_000_000)
        .read_to_vec()
        .map_err(|e| format!("Download failed: {e}"))?;
    verify(&bytes, asset.digest.as_deref())?;
    std::fs::write(dest, bytes).map_err(|e| e.to_string())
}

fn verify(bytes: &[u8], digest: Option<&str>) -> Result<(), String> {
    if bytes.is_empty() {
        return Err("Download was empty.".into());
    }
    match digest.and_then(|d| d.strip_prefix("sha256:")) {
        Some(want) if hex::encode(Sha256::digest(bytes)) == want.to_ascii_lowercase() => Ok(()),
        Some(_) => Err("Download was corrupted (checksum mismatch).".into()),
        None => Err("GitHub lists no checksum for this download yet. Check for updates again in a few minutes.".into()),
    }
}

/// Swaps in the new exe beside the running one and starts it with `args`; the caller then quits. Windows allows
/// renaming a running exe, so the old one moves aside and is deleted on the next start.
pub fn replace_self(release: &Release, args: &[&str]) -> Result<(), String> {
    let asset = release.exe.as_ref().ok_or("This release has no companion download.")?;
    let exe = std::env::current_exe().map_err(|e| e.to_string())?;
    let (new, old) = (exe.with_extension("new"), exe.with_extension("old"));
    download(asset, &new)?;
    let _ = std::fs::remove_file(&old);
    std::fs::rename(&exe, &old).map_err(|e| e.to_string())?;
    // If the new one can't be put in place or won't start (held by a virus scanner, say), this version stays.
    let started = std::fs::rename(&new, &exe).and_then(|()| Command::new(&exe).args(args).spawn());
    if let Err(e) = started {
        // The same scanner can hold the file here too, so keep trying: without it nothing starts at the next sign-in.
        for _ in 0..20 {
            if std::fs::rename(&old, &exe).is_ok() {
                return Err(e.to_string());
            }
            std::thread::sleep(std::time::Duration::from_millis(250));
        }
        return Err(format!("{e}. The working version is now {}.", old.display()));
    }
    Ok(())
}

pub fn cleanup_old() {
    if let Ok(exe) = std::env::current_exe() {
        let _ = std::fs::remove_file(exe.with_extension("old"));
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    // Live checks against the real release, run on purpose: cargo test --release -- --ignored
    #[test]
    #[ignore = "live: needs GitHub access"]
    fn live_latest_release_downloads_and_verifies() {
        let release = latest().unwrap();
        let exe = release.exe.as_ref().expect("release has a companion exe");
        let dest = std::env::temp_dir().join(format!("live-{}", exe.name));
        download(exe, &dest).unwrap();
        assert!(std::fs::metadata(&dest).unwrap().len() > 1_000_000);
        std::fs::remove_file(dest).unwrap();
    }

    #[test]
    fn compares_calver() {
        assert!(newer("2026.12.1", "2026.12.0"));
        assert!(newer("2027.1.0", "2026.12.9"));
        assert!(newer("2026.12.10", "2026.12.9"));
        assert!(newer("v2026.12.0", "dev"));
        assert!(!newer("2026.12.0", "2026.12.0"));
        assert!(!newer("2026.11.5", "2026.12.0"));
    }

    #[test]
    fn whats_new_covers_every_release_since_the_one_installed() {
        let releases = serde_json::json!([
            {"tag_name": "v2026.12.78", "body": "## What's new\r\n- **Weather** on the clock\r\n\r\n## What's Changed\r\n* Tidy up by @x"},
            {"tag_name": "v2026.12.77", "body": "## What's new\n* Faster wheel"},
            {"tag_name": "v2026.12.76", "body": "## What's new\n- Old"},
            {"tag_name": "v2026.12.75", "body": null}
        ]);
        assert_eq!(whats_new(&releases, "2026.12.76", "2026.12.78"), ["Weather on the clock", "Faster wheel"]);
        assert_eq!(whats_new(&releases, "2026.12.76", "2026.12.77"), ["Faster wheel"]);
        assert!(whats_new(&releases, "2026.12.78", "2026.12.78").is_empty());
    }

    #[test]
    fn reads_a_release() {
        let json = serde_json::json!({
            "tag_name": "v2026.12.3",
            "assets": [
                {"name": "HomeDeckCompanionSetup-2026.12.3.exe", "url": "https://api/0"},
                {"name": "homedeck-companion-2026.12.3.exe", "url": "https://api/1", "digest": "sha256:ab"},
                {"name": "homedeck-2026.12.1.apk", "url": "https://api/2"}
            ]
        });
        let r = parse_release(&json).unwrap();
        assert_eq!(r.version, "2026.12.3");
        assert_eq!(r.exe.as_ref().unwrap().url, "https://api/1", "the exe, not the installer");
        assert_eq!(r.apk_version(), Some("2026.12.1"), "an unchanged app keeps its version");
        assert_eq!(r.exe.unwrap().digest.as_deref(), Some("sha256:ab"));
        assert_eq!(r.apk.unwrap().url, "https://api/2");
        assert!(parse_release(&serde_json::json!({"assets": []})).is_none());
    }

    #[test]
    fn verifies_checksums() {
        let good = format!("sha256:{}", hex::encode(Sha256::digest(b"abc")));
        assert!(verify(b"abc", Some(&good)).is_ok());
        assert!(verify(b"abd", Some(&good)).is_err());
        assert!(verify(b"abc", None).is_err(), "nothing unchecked is installed");
        assert!(verify(b"", None).is_err());
    }
}
