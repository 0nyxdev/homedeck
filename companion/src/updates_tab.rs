//! Update checks and installs for the companion and the Echo Show.

use crate::{adb, on_ui, prefs, server, updater, AppWindow};
use slint::{ComponentHandle, ModelRc, SharedString, VecModel};
use std::rc::Rc;
use std::sync::{Arc, Mutex};
use std::time::{Duration, Instant};

/// The last version that didn't note which one it was, for a companion updated from it.
const BEFORE_NOTES: &str = "2026.12.76";

fn lines(notes: Vec<String>) -> ModelRc<SharedString> {
    ModelRc::new(VecModel::from(notes.into_iter().map(SharedString::from).collect::<Vec<_>>()))
}

/// Whether the companion may update itself now: never a local build, nor while someone is using the window.
fn installs_itself(automatic: bool, update: bool, in_use: bool) -> bool {
    updater::VERSION != "dev" && automatic && update && !in_use
}

/// The App settings tab's update rows. Checks at start and every 10 minutes unless turned off, and then
/// updates the companion itself while its window is closed. The Echo Show updates only on request: it restarts the alarms.
pub fn update_controls(ui: &AppWindow, shared: &server::Shared) {
    let release: Arc<Mutex<Option<updater::Release>>> = Arc::new(Mutex::new(None));
    let busy = Arc::new(std::sync::atomic::AtomicBool::new(false));

    // Runs `job` off the UI thread with the update rows locked, then shows its message.
    let start = {
        let (weak, busy) = (ui.as_weak(), busy.clone());
        move |job: Box<dyn FnOnce() -> String + Send>| {
            if busy.swap(true, std::sync::atomic::Ordering::SeqCst) {
                return;
            }
            on_ui(&weak, |ui| ui.set_updating(true));
            let (weak, busy) = (weak.clone(), busy.clone());
            std::thread::spawn(move || {
                let message = job();
                busy.store(false, std::sync::atomic::Ordering::SeqCst);
                on_ui(&weak, move |ui| {
                    ui.set_updating(false);
                    ui.set_update_status(message.into());
                });
            });
        }
    };
    let start = Rc::new(start);

    let check = {
        let (start, weak, release, show_ip) = (start.clone(), ui.as_weak(), release.clone(), shared.show_ip.clone());
        Rc::new(move || {
            let (weak, release, show_ip) = (weak.clone(), release.clone(), show_ip.clone());
            start(Box::new(move || {
                let latest = updater::latest();
                // Copied out first: adb can take a minute, and the server and the window need this lock meanwhile.
                let ip = *show_ip.lock().unwrap();
                let show = ip.map(adb::show_version);
                let (latest_text, companion_update, mut message) = match &latest {
                    Ok(r) => (r.version.clone(), updater::newer(&r.version, updater::VERSION) && r.exe.is_some(), String::new()),
                    Err(e) => ("Unknown".to_string(), false, e.clone()),
                };
                let (show_text, show_update) = match (&show, &latest) {
                    (None, _) => (String::new(), false),
                    (Some(Ok(v)), Ok(r)) => (v.clone(), r.apk_version().is_some_and(|apk| updater::newer(apk, v))),
                    (Some(Ok(v)), Err(_)) => (v.clone(), false),
                    (Some(Err(e)), _) => {
                        message = e.clone();
                        (String::new(), false)
                    }
                };
                // What each update brings, and what this version did. Without the texts, an update is still an update.
                let read = prefs::notes_read().unwrap_or(BEFORE_NOTES.into());
                let caught_up = updater::VERSION == "dev" || !updater::newer(updater::VERSION, &read);
                let releases = if companion_update || show_update || !caught_up { updater::releases().ok() } else { None };
                let new = |after: &str, up_to: &str| releases.as_ref().map(|r| updater::whats_new(r, after, up_to)).unwrap_or_default();
                let companion_notes = new(updater::VERSION, &latest_text);
                let show_new = latest.as_ref().ok().and_then(|r| r.apk_version()).unwrap_or_default().to_string();
                let show_notes = new(&show_text, &show_new);
                let done_notes = if caught_up { Vec::new() } else { new(&read, updater::VERSION) };
                if caught_up || (releases.is_some() && done_notes.is_empty()) {
                    prefs::set_notes_read();
                }
                *release.lock().unwrap() = latest.ok();
                if message.is_empty() {
                    message = if companion_update || show_update { "An update is ready." } else { "Everything is up to date." }.into();
                }
                on_ui(&weak, move |ui| {
                    ui.set_latest_version(latest_text.into());
                    ui.set_show_version(show_text.into());
                    ui.set_companion_update(companion_update);
                    ui.set_show_update(show_update);
                    ui.set_show_latest(show_new.into());
                    ui.set_companion_notes(lines(companion_notes));
                    ui.set_show_notes(lines(show_notes));
                    if !done_notes.is_empty() && ui.get_update_prompt().is_empty() {
                        ui.set_done_since(read.into());
                        ui.set_done_notes(lines(done_notes));
                        ui.set_update_prompt("done".into());
                    }
                });
                message
            }));
        })
    };
    let c = check.clone();
    ui.on_check_updates(move || c());
    ui.on_notes_read(prefs::set_notes_read);

    let (start2, weak, rel, screen) = (start.clone(), ui.as_weak(), release.clone(), shared.screen.clone());
    let install = Rc::new(move |quietly: bool| {
        let Some(r) = rel.lock().unwrap().clone() else { return };
        let (weak, screen) = (weak.clone(), screen.clone());
        // Restarts into the new version, which waits for this process to free the port.
        let args = if quietly { &["--updated", "--minimized"][..] } else { &["--updated"] };
        start2(Box::new(move || match updater::replace_self(&r, args) {
            Ok(()) => {
                screen.restarting.store(true, std::sync::atomic::Ordering::Relaxed);
                on_ui(&weak, |_| {
                    let _ = slint::quit_event_loop();
                });
                format!("Updated to {}. Restarting…", r.version)
            }
            Err(e) => {
                let message = format!("Companion update failed: {e}");
                let toast = message.clone();
                on_ui(&weak, move |ui| ui.set_toast(toast.into())); // the button is on every tab, the status only on Settings
                message
            }
        }));
    });
    let i = install.clone();
    ui.on_update_companion(move || i(false));

    let (start3, rel, show_ip) = (start.clone(), release.clone(), shared.show_ip.clone());
    let weak = ui.as_weak();
    ui.on_update_show(move || {
        let (Some(r), Some(ip)) = (rel.lock().unwrap().clone(), *show_ip.lock().unwrap()) else { return };
        let weak = weak.clone();
        start3(Box::new(move || match adb::install_on_show(ip, &r) {
            Ok(()) => {
                let version = r.apk_version().unwrap_or(&r.version).to_string();
                on_ui(&weak, move |ui| {
                    ui.set_show_update(false);
                    ui.set_show_version(version.into());
                });
                format!("Echo Show updated to {}.", r.apk_version().unwrap_or(&r.version))
            }
            Err(e) => {
                let message = format!("Echo Show update failed: {e}");
                let toast = message.clone();
                on_ui(&weak, move |ui| ui.set_toast(toast.into())); // the overview has the button but not the status
                message
            }
        }));
    });

    // First check shortly after start (the Show has usually connected by then), then every 10 minutes.
    let first = Instant::now();
    let timer = slint::Timer::default();
    let (c, weak) = (check.clone(), ui.as_weak());
    let mut last: Option<Instant> = None;
    let mut tried: Option<Instant> = None;
    let mut last_fast = Instant::now();
    let (show_ip, last_seen) = (shared.show_ip.clone(), shared.last_seen.clone());
    // The version compiled last; locked while a thread is at it, which can take minutes.
    let compiled: Arc<Mutex<Option<String>>> = Arc::default();
    timer.start(slint::TimerMode::Repeated, Duration::from_secs(5), move || {
        let due = match last {
            None => first.elapsed() > Duration::from_secs(10),
            Some(t) => t.elapsed() > Duration::from_secs(600),
        };
        if due && weak.upgrade().is_some_and(|ui| ui.get_auto_update_check()) {
            last = Some(Instant::now());
            c();
        }
        // An hour apart, so a failing install isn't downloaded over and over.
        let ready = |ui: AppWindow| installs_itself(ui.get_auto_update_check(), ui.get_companion_update(), ui.window().is_visible() || ui.get_updating());
        if tried.is_none_or(|t| t.elapsed() > Duration::from_secs(3600)) && weak.upgrade().is_some_and(ready) && release.lock().unwrap().as_ref().is_some_and(|r| r.exe.as_ref().is_some_and(|e| e.digest.is_some())) {
            tried = Some(Instant::now());
            install(true);
        }
        // The Show updates itself at any time, so look every 10 minutes while it is connected.
        if last_fast.elapsed() > Duration::from_secs(600) && weak.upgrade().is_some_and(|ui| ui.get_auto_update_check() && !ui.get_updating()) {
            last_fast = Instant::now();
            let connected = last_seen.lock().unwrap().is_some_and(|t| t.elapsed() < Duration::from_secs(60));
            let (ip, compiled) = (*show_ip.lock().unwrap(), compiled.clone());
            if let (true, Some(ip)) = (connected, ip) {
                std::thread::spawn(move || {
                    // Best effort: HomeDeck only stays slower, and the next look tries again.
                    if let Ok(mut tried) = compiled.try_lock() {
                        let _ = adb::keep_fast(ip, &mut tried);
                    }
                });
            }
        }
    });
    std::mem::forget(timer); // lives for the whole run
}
