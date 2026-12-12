//! Updates from GitHub Releases: the companion replaces itself, and installs new HomeDeck APKs
//! on the Echo Show over wireless adb.
//!
//! Versions are CalVer `YYYY.M.N` (N counts releases within the month), tagged `vYYYY.M.N`.
//! The source repo is private; each release is copied to a public, binaries-only repo, read without a login.
//! If that has nothing, the private repo is tried with a token (GH_TOKEN / GITHUB_TOKEN or `gh auth token`),
//! which GitHub needs because it answers 404 for a private repo.

use sha2::{Digest, Sha256};
use std::io::Read;
use std::net::IpAddr;
use std::path::{Path, PathBuf};
use std::process::Command;
use std::time::Duration;

pub const REPO: &str = "MattSG/homedeck";
/// Public mirror of REPO's releases: the APK, the companion and its installer, no source.
pub const RELEASES_REPO: &str = "MattSG/homedeck-releases";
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

/// Numeric parts of a version; "dev" and other non-numeric versions sort before every release.
fn parts(v: &str) -> Vec<u64> {
    v.trim_start_matches('v').split('.').map(|p| p.parse().unwrap_or(0)).collect()
}

/// True when `candidate` is a later release than `current`.
pub fn newer(candidate: &str, current: &str) -> bool {
    parts(candidate) > parts(current)
}

const NO_WINDOW: u32 = 0x0800_0000;

fn hidden(program: &Path) -> Command {
    let mut c = Command::new(program);
    #[cfg(windows)]
    std::os::windows::process::CommandExt::creation_flags(&mut c, NO_WINDOW);
    c
}

fn token() -> Option<String> {
    ["GH_TOKEN", "GITHUB_TOKEN"].iter().find_map(|k| std::env::var(k).ok().filter(|t| !t.is_empty())).or_else(|| {
        let out = hidden(Path::new("gh")).args(["auth", "token"]).output().ok()?;
        Some(String::from_utf8(out.stdout).ok()?.trim().to_string()).filter(|t| !t.is_empty())
    })
}

fn agent() -> ureq::Agent {
    // ureq drops the Authorization header when GitHub redirects a download to its storage host.
    ureq::AgentBuilder::new().timeout_connect(Duration::from_secs(10)).timeout_read(Duration::from_secs(60)).build()
}

fn get(url: &str, accept: &str) -> Result<ureq::Response, String> {
    let call = |token: Option<&str>| {
        let mut req = agent()
            .get(url)
            .set("Accept", accept)
            .set("User-Agent", "homedeck-companion")
            .set("X-GitHub-Api-Version", "2022-11-28");
        if let Some(t) = token {
            req = req.set("Authorization", &format!("Bearer {t}"));
        }
        req.call().map_err(Box::new)
    };
    let result = match call(None) {
        Err(e) if matches!(*e, ureq::Error::Status(404, _)) => match token() {
            Some(t) => call(Some(&t)),
            None => return Err("No release found yet.".into()),
        },
        r => r,
    };
    result.map_err(|e| match *e {
        ureq::Error::Status(404, _) => "No release found yet.".to_string(),
        ureq::Error::Status(401, _) => "GitHub rejected the login.".to_string(),
        ureq::Error::Status(403, _) => "GitHub is limiting update checks. Try again in an hour.".to_string(),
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
    Some(Release { version, apk: find("", ".apk"), exe: find("homedeck-companion-", ".exe") })
}

pub fn latest() -> Result<Release, String> {
    let fetch = |repo: &str| -> Result<Release, String> {
        let json: serde_json::Value = get(&format!("https://api.github.com/repos/{repo}/releases/latest"), "application/vnd.github+json")?
            .into_json()
            .map_err(|e| e.to_string())?;
        parse_release(&json).ok_or_else(|| "The latest release has no version tag.".into())
    };
    fetch(RELEASES_REPO).or_else(|_| fetch(REPO))
}

/// Downloads an asset to `dest`, checking GitHub's SHA-256 when it has one.
pub fn download(asset: &Asset, dest: &Path) -> Result<(), String> {
    let mut bytes = Vec::new();
    get(&asset.url, "application/octet-stream")?
        .into_reader()
        .take(300_000_000)
        .read_to_end(&mut bytes)
        .map_err(|e| format!("Download failed: {e}"))?;
    verify(&bytes, asset.digest.as_deref())?;
    std::fs::write(dest, bytes).map_err(|e| e.to_string())
}

fn verify(bytes: &[u8], digest: Option<&str>) -> Result<(), String> {
    if bytes.is_empty() {
        return Err("Download was empty.".into());
    }
    match digest.and_then(|d| d.strip_prefix("sha256:")) {
        Some(want) if hex::encode(Sha256::digest(bytes)) != want.to_ascii_lowercase() => Err("Download was corrupted (checksum mismatch).".into()),
        _ => Ok(()),
    }
}

/// Swaps in the new exe beside the running one; the caller restarts. Windows allows renaming a
/// running exe, so the old one moves aside and is deleted on the next start.
pub fn replace_self(release: &Release) -> Result<PathBuf, String> {
    let asset = release.exe.as_ref().ok_or("This release has no companion download.")?;
    let exe = std::env::current_exe().map_err(|e| e.to_string())?;
    let (new, old) = (exe.with_extension("new"), exe.with_extension("old"));
    download(asset, &new)?;
    let _ = std::fs::remove_file(&old);
    std::fs::rename(&exe, &old).map_err(|e| e.to_string())?;
    if let Err(e) = std::fs::rename(&new, &exe) {
        let _ = std::fs::rename(&old, &exe);
        return Err(e.to_string());
    }
    Ok(exe)
}

pub fn cleanup_old() {
    if let Ok(exe) = std::env::current_exe() {
        let _ = std::fs::remove_file(exe.with_extension("old"));
    }
}

// ---- Echo Show over adb ----

/// Finds adb in the Android SDK or on PATH, else downloads Google's platform-tools once.
fn adb() -> Result<PathBuf, String> {
    let mut candidates: Vec<PathBuf> = ["ANDROID_HOME", "ANDROID_SDK_ROOT"]
        .iter()
        .filter_map(|k| std::env::var_os(k))
        .map(|p| PathBuf::from(p).join("platform-tools").join("adb.exe"))
        .collect();
    if let Some(local) = std::env::var_os("LOCALAPPDATA") {
        candidates.push(PathBuf::from(local).join("Android").join("Sdk").join("platform-tools").join("adb.exe"));
    }
    candidates.push(PathBuf::from(r"C:\Android\Sdk\platform-tools\adb.exe"));
    let own = crate::pairing::data_dir().join("platform-tools").join("adb.exe");
    candidates.push(own.clone());
    if let Some(found) = candidates.into_iter().find(|p| p.exists()) {
        return Ok(found);
    }
    if hidden(Path::new("adb")).arg("version").output().is_ok_and(|o| o.status.success()) {
        return Ok(PathBuf::from("adb"));
    }
    let mut zip = Vec::new();
    agent()
        .get("https://dl.google.com/android/repository/platform-tools-latest-windows.zip")
        .call()
        .map_err(|e| format!("Could not download adb: {e}"))?
        .into_reader()
        .take(100_000_000)
        .read_to_end(&mut zip)
        .map_err(|e| e.to_string())?;
    zip::ZipArchive::new(std::io::Cursor::new(zip))
        .and_then(|mut a| a.extract(crate::pairing::data_dir()))
        .map_err(|e| format!("Could not unpack adb: {e}"))?;
    Ok(own)
}

fn run_adb(adb: &Path, args: &[&str]) -> Result<String, String> {
    let out = hidden(adb).args(args).output().map_err(|e| e.to_string())?;
    let text = String::from_utf8_lossy(&out.stdout).to_string() + &String::from_utf8_lossy(&out.stderr);
    if out.status.success() { Ok(text) } else { Err(text.trim().to_string()) }
}

fn connect(ip: IpAddr) -> Result<(PathBuf, String), String> {
    let adb = adb()?;
    let serial = format!("{ip}:5555");
    let out = run_adb(&adb, &["connect", &serial])?;
    if !out.contains("connected") {
        return Err(format!(
            "Couldn't reach the Echo Show at {ip}. Check the address, that it's on and on the network, and that its wireless debugging is on."
        ));
    }
    Ok((adb, serial))
}

pub fn parse_version_name(dumpsys: &str) -> Option<String> {
    dumpsys.lines().find_map(|l| l.trim().strip_prefix("versionName=")).map(|v| v.trim().to_string())
}

/// HomeDeck's installed version on the Show.
pub fn show_version(ip: IpAddr) -> Result<String, String> {
    let (adb, serial) = connect(ip)?;
    let out = run_adb(&adb, &["-s", &serial, "shell", "dumpsys", "package", "com.homedeck"])?;
    parse_version_name(&out).ok_or_else(|| "HomeDeck isn't installed on the Echo Show.".into())
}

/// Hands the pairing code to HomeDeck on the Show, so nobody types it there.
pub fn pair_show(ip: IpAddr, code: &str) -> Result<(), String> {
    let (adb, serial) = connect(ip)?;
    // The Show's shell would read `|` as a pipe, so the code goes in single quotes (it never contains one).
    let out = run_adb(&adb, &["-s", &serial, "shell", "am", "broadcast", "-n", "com.homedeck/.media.PcPairReceiver",
        "--es", "code", &format!("'{code}'")])?;
    match broadcast_result(&out) {
        Some(1) => Ok(()),
        Some(2) => Err("The Echo Show rejected the pairing code.".into()),
        _ => Err("HomeDeck on the Echo Show is too old to pair this way. Update it first, or paste the code by hand.".into()),
    }
}

/// The `result=N` from `am broadcast` output.
fn broadcast_result(out: &str) -> Option<i32> {
    out.split("result=").nth(1)?.split(|c: char| !c.is_ascii_digit() && c != '-').next()?.parse().ok()
}

/// Installs the release's APK on the Show, unless an alarm is on screen, then reopens HomeDeck.
pub fn install_on_show(ip: IpAddr, release: &Release) -> Result<(), String> {
    let asset = release.apk.as_ref().ok_or("This release has no HomeDeck download.")?;
    let (adb, serial) = connect(ip)?;
    let activities = run_adb(&adb, &["-s", &serial, "shell", "dumpsys", "activity", "activities"])?;
    if alarm_showing(&activities) {
        return Err("An alarm is showing on the Echo Show. Try again after it's dismissed.".into());
    }
    let apk = std::env::temp_dir().join(&asset.name);
    download(asset, &apk)?;
    let result = run_adb(&adb, &["-s", &serial, "install", "-r", &apk.to_string_lossy()]);
    let _ = std::fs::remove_file(&apk);
    let out = result?;
    if !out.contains("Success") {
        return Err(format!("Install failed: {}", out.trim()));
    }
    run_adb(&adb, &["-s", &serial, "shell", "am", "start", "-n", "com.homedeck/.MainActivity"]).map(|_| ())
}

pub fn alarm_showing(dumpsys_activities: &str) -> bool {
    dumpsys_activities
        .lines()
        .any(|l| (l.contains("mResumedActivity") || l.contains("topResumedActivity")) && l.contains("AlarmActivity"))
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn reads_the_broadcast_result() {
        assert_eq!(broadcast_result("Broadcasting: Intent { ... }\nBroadcast completed: result=1\n"), Some(1));
        assert_eq!(broadcast_result("Broadcast completed: result=0"), Some(0));
        assert_eq!(broadcast_result("Error: no shell"), None);
    }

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
    #[ignore = "live: installs the latest release on the Echo Show at HOMEDECK_SHOW_IP"]
    fn live_install_on_show() {
        let ip: IpAddr = std::env::var("HOMEDECK_SHOW_IP").unwrap().parse().unwrap();
        let release = latest().unwrap();
        install_on_show(ip, &release).unwrap();
        assert_eq!(show_version(ip).unwrap(), release.version);
    }

    /// Re-sends this PC's current code, so an already-paired Show ends up paired exactly as before.
    #[test]
    #[ignore = "live: needs the Echo Show (HOMEDECK_SHOW_IP)"]
    fn live_pair_show() {
        let show: IpAddr = std::env::var("HOMEDECK_SHOW_IP").unwrap().parse().unwrap();
        let pc = local_ip_address::local_ip().unwrap();
        let p = crate::pairing::Pairing::load_or_create(pc).unwrap();
        pair_show(show, &crate::pairing::code(pc, &p.fingerprint, &p.token)).unwrap();
        assert!(pair_show(show, "not a code").is_err());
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
    fn reads_a_release() {
        let json = serde_json::json!({
            "tag_name": "v2026.12.3",
            "assets": [
                {"name": "HomeDeckCompanionSetup-2026.12.3.exe", "url": "https://api/0"},
                {"name": "homedeck-companion-2026.12.3.exe", "url": "https://api/1", "digest": "sha256:ab"},
                {"name": "homedeck-2026.12.3.apk", "url": "https://api/2"}
            ]
        });
        let r = parse_release(&json).unwrap();
        assert_eq!(r.version, "2026.12.3");
        assert_eq!(r.exe.as_ref().unwrap().url, "https://api/1", "the exe, not the installer");
        assert_eq!(r.exe.unwrap().digest.as_deref(), Some("sha256:ab"));
        assert_eq!(r.apk.unwrap().url, "https://api/2");
        assert!(parse_release(&serde_json::json!({"assets": []})).is_none());
    }

    #[test]
    fn verifies_checksums() {
        let good = format!("sha256:{}", hex::encode(Sha256::digest(b"abc")));
        assert!(verify(b"abc", Some(&good)).is_ok());
        assert!(verify(b"abd", Some(&good)).is_err());
        assert!(verify(b"abc", None).is_ok());
        assert!(verify(b"", None).is_err());
    }

    #[test]
    fn reads_adb_output() {
        assert_eq!(parse_version_name("  Packages:\n    versionCode=120 minSdk=30\n    versionName=2026.12.4\n").as_deref(), Some("2026.12.4"));
        assert!(alarm_showing("  mResumedActivity: ActivityRecord{1 u0 com.homedeck/.alarm.AlarmActivity t9}"));
        assert!(!alarm_showing("  mResumedActivity: ActivityRecord{1 u0 com.homedeck/.MainActivity t9}"));
    }
}
