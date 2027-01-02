#![cfg_attr(not(test), windows_subsystem = "windows")]

//! HomeDeck Companion: a tray app that serves the Echo Show its PC page (music, buttons) and edits the
//! Show's settings. The server runs on its own thread; everything here sets up the window and the tray.

// The background parts: what the Show talks to, and what it can do on this PC.
mod action;
mod adb;
mod audio;
mod buttons;
mod dial;
mod games;
mod ha_sign_in;
mod http;
mod keys;
mod levels;
mod mcp;
mod media;
mod nerdochat;
mod night;
mod net;
mod pairing;
mod server;
mod settings_layout;
mod show_settings;
mod speaker;
mod updater;
mod wheel;
mod wheel_net;

// The window, one module per tab, and the tray.
mod buttons_tab;
mod pair_tab;
mod prefs;
mod screen;
mod show_tab;
mod snapshots;
mod status;
mod tray;
mod tray_status;
mod updates_tab;
mod wake;
mod wallpaper;
mod wheel_tab;

use pairing::Pairing;
use slint::ComponentHandle;
use std::sync::{Arc, Mutex, RwLock};
use std::time::Duration;
use tray_icon::TrayIconBuilder;

slint::include_modules!();

/// Runs `f` on the UI thread with the window, if it still exists.
fn on_ui(weak: &slint::Weak<AppWindow>, f: impl FnOnce(AppWindow) + Send + 'static) {
    let weak = weak.clone();
    let _ = slint::invoke_from_event_loop(move || {
        if let Some(ui) = weak.upgrade() {
            f(ui)
        }
    });
}

/// "#rrggbb" (or without the #) as a colour; dark grey when it isn't one.
fn hex_color(hex: &str) -> slint::Color {
    let v = u32::from_str_radix(hex.trim_start_matches('#'), 16).unwrap_or(0x3a3a3c);
    slint::Color::from_rgb_u8((v >> 16) as u8, (v >> 8) as u8, v as u8)
}

fn color_hex(c: slint::Color) -> String {
    format!("#{:02x}{:02x}{:02x}", c.red(), c.green(), c.blue())
}

fn main() -> Result<(), Box<dyn std::error::Error>> {
    if std::env::args().any(|a| a == "--mcp") {
        mcp::bridge();
        return Ok(());
    }
    if let Some(code) = speaker::run_elevated() {
        std::process::exit(code);
    }
    // Started at sign-in, the network may not be up yet: carry on, the status timer shows the address once it is.
    let ip = local_ip_address::local_ip().unwrap_or(std::net::Ipv4Addr::LOCALHOST.into());
    let pairing = Pairing::load_or_create(ip)?;
    let shared = server::Shared {
        token: Arc::new(RwLock::new(pairing.token.clone())),
        buttons: Arc::new(RwLock::new(buttons::load())),
        show_ip: Arc::new(Mutex::new(None)),
        last_seen: Arc::new(Mutex::new(None)),
        settings: Default::default(),
        pair: Default::default(),
        hide_card: Arc::new((!prefs::pref("ShowMusicCard", true)).into()),
        audio: Arc::new(prefs::pref("PlayOnShow", false).into()),
        screen: screen::Screen::new(prefs::pref("PcScreen", false), prefs::pref("PcScreenCopy", false), prefs::pref("PcScreenFast", true), prefs::pref("PcScreenKeep", false)),
        wheel: wheel::Wheel::load(),
        dialer: Default::default(),
    };
    shared.screen.force_jpeg.store(!prefs::pref("PcScreenVideo", true), std::sync::atomic::Ordering::Relaxed);

    let ui = AppWindow::new()?;
    let snapshot_dir = std::env::args().skip_while(|a| a != "--snapshot").nth(1);
    if snapshot_dir.is_none() && pairing::second_port().is_none() && !single_instance(ui.as_weak()) {
        return Ok(());
    }
    if snapshot_dir.is_none() {
        buttons::remove_unused_images();
    }
    let icon = tray::app_icon(64);
    ui.set_app_icon(slint::Image::from_rgba8(slint::SharedPixelBuffer::clone_from_slice(icon.as_raw(), 64, 64)));
    ui.set_address(format!("{ip}:{}", pairing::port()).into());
    ui.set_pc_ip(ip.to_string().into());
    ui.set_let_in(dial::let_in());
    ui.set_autostart(prefs::autostart_enabled());
    ui.set_close_to_tray(prefs::pref("CloseToTray", true));
    ui.set_start_in_tray(prefs::pref("StartInTray", false));
    ui.set_auto_update_check(prefs::pref("AutoUpdateCheck", true));
    ui.set_tray_glucose(prefs::pref("TrayGlucose", true));
    ui.set_show_music_card(prefs::pref("ShowMusicCard", true));
    ui.set_play_on_show(prefs::pref("PlayOnShow", false));
    ui.set_pc_screen(prefs::pref("PcScreen", false));
    ui.set_pc_screen_copy(prefs::pref("PcScreenCopy", false));
    ui.set_pc_screen_fast(prefs::pref("PcScreenFast", true));
    ui.set_pc_screen_video(prefs::pref("PcScreenVideo", true));
    ui.set_pc_screen_keep(prefs::pref("PcScreenKeep", false));
    ui.set_pc_screen_driver(screen::has_driver());
    ui.on_get_screen_driver(|| {
        let _ = action::run(&action::Action::Url { url: screen::DRIVER_PAGE.into() });
    });
    let (weak, hide_card, pc_screen) = (ui.as_weak(), shared.hide_card.clone(), shared.screen.clone());
    ui.on_pref_toggled(move |name, on| {
        if name == "ShowMusicCard" {
            hide_card.store(!on, std::sync::atomic::Ordering::Relaxed);
        }
        if name == "PcScreen" {
            pc_screen.on.store(on, std::sync::atomic::Ordering::Relaxed);
        }
        if name == "PcScreenCopy" {
            pc_screen.copy.store(on, std::sync::atomic::Ordering::Relaxed);
        }
        if name == "PcScreenFast" {
            pc_screen.fast.store(on, std::sync::atomic::Ordering::Relaxed);
        }
        if name == "PcScreenVideo" {
            pc_screen.force_jpeg.store(!on, std::sync::atomic::Ordering::Relaxed);
        }
        if name == "PcScreenKeep" {
            pc_screen.keep.store(on, std::sync::atomic::Ordering::Relaxed);
        }
        if prefs::set_pref(&name, on).is_err() {
            if let Some(ui) = weak.upgrade() {
                ui.set_toast("Could not save that setting.".into());
            }
        }
    });
    ui.set_mcp(prefs::pref(mcp::PREF, false));
    let weak = ui.as_weak();
    ui.on_copy_mcp(move |command| {
        let ok = arboard::Clipboard::new().and_then(|mut c| c.set_text(mcp::how_to_connect(command))).is_ok();
        if let Some(ui) = weak.upgrade() {
            ui.set_toast(if !ok { "Could not copy to the clipboard." } else if command { "Copied. Paste it in a terminal." } else { "Copied. Paste it in the app's MCP settings." }.into());
        }
    });
    ui.set_companion_version(updater::VERSION.into());
    ui.set_latest_version("Not checked yet".into());
    if snapshot_dir.is_some() {
        // Docs and visual checks: no server, so it can run beside the real companion.
    } else if let Err(e) = server::spawn(&pairing, shared.clone()) {
        ui.set_serving(false);
        ui.set_server_error(format!("Could not listen on {ip}:{}: {e}", pairing::port()).into());
    }

    if snapshot_dir.is_none() {
        shared.wheel.run();
        shared.screen.watch();
        wheel_net::spawn(shared.wheel.clone());
        mcp::spawn(shared.clone(), ui.as_weak());
    }
    wheel_tab::wheel_controls(&ui, &shared);
    pair_tab::pairing_controls(&ui, &shared, ip, &pairing.fingerprint);
    buttons_tab::button_editor(&ui, &shared);
    updates_tab::update_controls(&ui, &shared);
    show_tab::show_settings_controls(&ui, &shared);

    // On adds the "Echo Show" speaker if this PC can have one, then sends its sound; off stops and removes it.
    ui.set_speaker_added(speaker::added());
    let (weak, audio) = (ui.as_weak(), shared.audio.clone());
    ui.on_play_on_show_toggled(move |on| {
        let set = {
            let audio = audio.clone();
            move |ui: &AppWindow, on| {
                audio.store(on, std::sync::atomic::Ordering::Relaxed);
                ui.set_play_on_show(on);
                ui.set_speaker_added(speaker::added());
                if prefs::set_pref("PlayOnShow", on).is_err() {
                    ui.set_toast("Could not save that setting.".into());
                }
            }
        };
        let Some(ui) = weak.upgrade() else { return };
        if on == speaker::added() || (on && !speaker::available()) {
            return set(&ui, on);
        }
        if !on {
            set(&ui, false); // silent straight away, whatever Windows says next
        }
        ui.set_speaker_busy(true);
        let weak = weak.clone();
        std::thread::spawn(move || {
            let done = speaker::change(on);
            on_ui(&weak, move |ui| {
                ui.set_speaker_busy(false);
                set(&ui, on && done.is_ok());
                if let Err(e) = done {
                    ui.set_toast(if on { e } else { format!("Sound is off, but the Echo Show speaker is still in Windows. {e}") }.into());
                }
            });
        });
    });

    let weak = ui.as_weak();
    ui.on_autostart_toggled(move |on| {
        if prefs::set_autostart(on).is_err() {
            if let Some(ui) = weak.upgrade() {
                ui.set_autostart(!on);
                ui.set_toast("Could not change the startup setting.".into());
            }
        }
    });

    // Closing the window hides it to the tray, or quits if that option is off.
    let weak = ui.as_weak();
    ui.window().on_close_requested(move || {
        if weak.upgrade().is_some_and(|ui| !ui.get_close_to_tray()) {
            let _ = slint::quit_event_loop();
        }
        slint::CloseRequestResponse::HideWindow
    });
    let settings = shared.settings.clone();
    ui.on_toggle_mute(move || {
        let mut s = settings.lock().unwrap();
        let muted = s.mute().unwrap_or_else(|| s.status.as_ref().is_some_and(|st| st.muted));
        s.ask_mute(!muted);
    });
    let settings = shared.settings.clone();
    ui.on_test_alarm_released(move || settings.lock().unwrap().release_test());

    if let Some(dir) = snapshot_dir {
        return snapshots::run(&ui, &shared, std::path::Path::new(&dir));
    }
    // The tray menu is a window of its own, styled like the app (see TrayMenu in ui/tray_menu.slint).
    let menu = TrayMenu::new()?;
    tray::prepare_menu(&menu)?;
    let icon = TrayIconBuilder::new()
        .with_tooltip("HomeDeck Companion")
        .with_icon(tray::tray_icon_image())
        .build()?;
    tray::wire(&ui, &menu);
    status::follow(&ui, &menu, icon, &shared);

    // After "Restart to update" the window comes back, even when it normally starts in the tray.
    let started_with = |flag: &str| std::env::args().any(|a| a == flag);
    if !started_with("--minimized") && (started_with("--updated") || !ui.get_start_in_tray()) {
        ui.show()?;
    }
    // Only now: a new version that can't get this far must not take the last working one with it.
    updater::cleanup_old();
    slint::run_event_loop_until_quit()?;
    shared.screen.close();
    Ok(())
}

/// One companion at a time: launching it again opens the running one's window instead of a
/// second copy that can't listen. After an update the new copy waits for the old one to exit.
fn single_instance(weak: slint::Weak<AppWindow>) -> bool {
    use windows::core::w;
    use windows::Win32::Foundation::{CloseHandle, GetLastError, ERROR_ALREADY_EXISTS, HANDLE, WAIT_OBJECT_0};
    use windows::Win32::System::Threading::{CreateEventW, SetEvent, WaitForSingleObject, INFINITE};
    let updated = std::env::args().any(|a| a == "--updated");
    for _ in 0..50 {
        let Ok(event) = (unsafe { CreateEventW(None, false, false, w!("Local\\HomeDeckCompanionShow")) }) else { return true };
        if unsafe { GetLastError() } != ERROR_ALREADY_EXISTS {
            let handle = event.0 as usize;
            std::thread::spawn(move || {
                while unsafe { WaitForSingleObject(HANDLE(handle as *mut _), INFINITE) } == WAIT_OBJECT_0 {
                    on_ui(&weak, |ui| tray::bring_forward(&ui));
                }
            });
            return true;
        }
        if !updated {
            // A login-time start stays quiet; anything else brings the running window forward.
            if !std::env::args().any(|a| a == "--minimized") {
                // This copy was just launched by the user, so it may hand them the foreground.
                use windows::Win32::UI::WindowsAndMessaging::{AllowSetForegroundWindow, ASFW_ANY};
                let _ = unsafe { AllowSetForegroundWindow(ASFW_ANY) };
                let _ = unsafe { SetEvent(event) };
            }
            return false;
        }
        let _ = unsafe { CloseHandle(event) };
        std::thread::sleep(Duration::from_millis(200));
    }
    true
}
