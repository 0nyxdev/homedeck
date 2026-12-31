//! HomeDeck on the Echo Show, over wireless adb: which version it is, installing a new one, and handing it the pairing code.
//! The names after `com.homedeck/` are the app's; an installed app of any version must keep answering to them.

use crate::net::agent;
use crate::updater::{download, Release};
use std::net::IpAddr;
use std::path::{Path, PathBuf};
use std::process::Command;

const NO_WINDOW: u32 = 0x0800_0000;

fn hidden(program: &Path) -> Command {
    let mut c = Command::new(program);
    #[cfg(windows)]
    std::os::windows::process::CommandExt::creation_flags(&mut c, NO_WINDOW);
    c
}

/// Finds adb in the Android SDK or on PATH, else downloads Google's platform-tools once.
fn adb() -> Result<PathBuf, String> {
    let mut candidates: Vec<PathBuf> = ["ANDROID_HOME", "ANDROID_SDK_ROOT"]
        .iter()
        .filter_map(std::env::var_os)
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
    let zip = agent()
        .get("https://dl.google.com/android/repository/platform-tools-latest-windows.zip")
        .call()
        .and_then(|r| r.into_body().with_config().limit(100_000_000).read_to_vec())
        .map_err(|e| format!("Could not download adb: {e}"))?;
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

fn parse_version_name(dumpsys: &str) -> Option<String> {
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
    let apk = std::env::temp_dir().join(&asset.name);
    download(asset, &apk)?;
    // Asked right before installing, which stops HomeDeck: an alarm can start during the download.
    let result = run_adb(&adb, &["-s", &serial, "shell", "dumpsys", "activity", "activities"]).and_then(|activities| {
        if alarm_showing(&activities) {
            return Err("An alarm is showing on the Echo Show. Try again after it's dismissed.".into());
        }
        run_adb(&adb, &["-s", &serial, "install", "-r", &apk.to_string_lossy()])
    });
    let _ = std::fs::remove_file(&apk);
    let out = result?;
    if !out.contains("Success") {
        return Err(format!("Install failed: {}", out.trim()));
    }
    run_adb(&adb, &["-s", &serial, "shell", "am", "start", "-n", "com.homedeck/.MainActivity"]).map(|_| ())
}

/// Android 11 leaves a new version uncompiled, several times slower, until some idle night that a Show may never have.
/// Compiles it while HomeDeck keeps running, then restarts it once HomeDeck says no alarm or person is in the way.
/// `tried` is the version already compiled by this run, so one that won't compile isn't tried over and over.
pub fn keep_fast(ip: IpAddr, tried: &mut Option<String>) -> Result<(), String> {
    let (adb, serial) = connect(ip)?;
    let shell = |command: &str| run_adb(&adb, &["-s", &serial, "shell", command]);
    let package = shell("dumpsys package com.homedeck")?;
    if !compiled(&package) {
        let version = parse_version_name(&package);
        if version.is_none() || *tried == version || alarm_showing(&shell("dumpsys activity activities")?) {
            return Ok(());
        }
        *tried = version;
        shell("cmd package compile -m speed -f com.homedeck")?;
    }
    if broadcast_result(&shell("am broadcast -n com.homedeck/.update.RestartReceiver")?) == Some(1) {
        // One command, so losing the connection can't leave HomeDeck stopped.
        shell("am force-stop com.homedeck; am start -n com.homedeck/.MainActivity")?;
    }
    Ok(())
}

/// Whether Android has compiled the package: fully, or by itself from how the app is used.
fn compiled(dumpsys_package: &str) -> bool {
    dumpsys_package.contains("[status=speed]") || dumpsys_package.contains("[reason=bg-dexopt]")
}

fn alarm_showing(dumpsys_activities: &str) -> bool {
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

    #[test]
    #[ignore = "live: installs the latest release on the Echo Show at HOMEDECK_SHOW_IP"]
    fn live_install_on_show() {
        let ip: IpAddr = std::env::var("HOMEDECK_SHOW_IP").unwrap().parse().unwrap();
        let release = crate::updater::latest().unwrap();
        install_on_show(ip, &release).unwrap();
        assert_eq!(Some(show_version(ip).unwrap().as_str()), release.apk_version());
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
    fn knows_whether_the_app_is_compiled() {
        assert!(!compiled("      arm: [status=speed-profile] [reason=install]"), "installed without a profile, so nothing was compiled");
        assert!(!compiled("      arm: [status=run-from-apk] [reason=unknown]"));
        assert!(compiled("      arm: [status=speed] [reason=unknown]"));
        assert!(compiled("      arm: [status=speed-profile] [reason=bg-dexopt]"));
    }

    #[test]
    fn reads_adb_output() {
        assert_eq!(parse_version_name("  Packages:\n    versionCode=120 minSdk=30\n    versionName=2026.12.4\n").as_deref(), Some("2026.12.4"));
        assert!(alarm_showing("  mResumedActivity: ActivityRecord{1 u0 com.homedeck/.alarm.AlarmActivity t9}"));
        assert!(!alarm_showing("  mResumedActivity: ActivityRecord{1 u0 com.homedeck/.MainActivity t9}"));
    }
}
