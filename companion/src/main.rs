#![cfg_attr(not(test), windows_subsystem = "windows")]

mod media;
mod pairing;
mod server;

use pairing::Pairing;
use std::sync::mpsc;
use std::sync::{Arc, RwLock};
use std::time::Duration;
use tray_icon::menu::{Menu, MenuEvent, MenuItem};
use tray_icon::{Icon, MouseButton, TrayIconBuilder, TrayIconEvent};

slint::include_modules!();

const RUN_KEY: &str = r"Software\Microsoft\Windows\CurrentVersion\Run";
const RUN_NAME: &str = "HomeDeck Companion";

fn main() -> Result<(), Box<dyn std::error::Error>> {
    let ip = local_ip_address::local_ip()?;
    let pairing = Pairing::load_or_create(ip)?;
    let token = Arc::new(RwLock::new(pairing.token.clone()));

    let ui = AppWindow::new()?;
    ui.set_address(format!("{ip}:{}", pairing::PORT).into());
    ui.set_pairing_code(pairing::code(ip, &pairing.fingerprint, &pairing.token).into());
    ui.set_autostart(autostart_enabled());
    if let Err(e) = server::spawn(ip, &pairing, token.clone()) {
        ui.set_serving(false);
        ui.set_server_error(format!("Could not listen on {ip}:{}: {e}", pairing::PORT).into());
    }

    // Media preview: polled off the UI thread, buttons go back over a channel.
    let (send_action, actions) = mpsc::channel::<String>();
    let weak = ui.as_weak();
    std::thread::spawn(move || {
        let Ok(media) = media::Media::new() else { return };
        let mut last = media::Playback { title: "\u{0}".into(), ..Default::default() };
        let mut last_art = String::new();
        loop {
            while let Ok(action) = actions.try_recv() {
                media.send(&action);
            }
            let now = media.playback();
            let art = (now.art_id != last_art && !now.art_id.is_empty()).then(|| media.art()).flatten()
                .and_then(|(bytes, _)| image::load_from_memory(&bytes).ok())
                .map(|img| {
                    let rgba = img.thumbnail(224, 224).to_rgba8();
                    slint::SharedPixelBuffer::<slint::Rgba8Pixel>::clone_from_slice(rgba.as_raw(), rgba.width(), rgba.height())
                });
            let art_changed = now.art_id != last_art;
            if now != last || art_changed {
                last_art = now.art_id.clone();
                last = now.clone();
                let weak = weak.clone();
                let _ = slint::invoke_from_event_loop(move || {
                    let Some(ui) = weak.upgrade() else { return };
                    ui.set_available(now.available);
                    ui.set_source(now.source.into());
                    ui.set_track_title(now.title.into());
                    ui.set_artist(now.artist.into());
                    ui.set_playing(now.playing);
                    ui.set_can_toggle(now.can_toggle);
                    ui.set_can_previous(now.can_previous);
                    ui.set_can_next(now.can_next);
                    if art_changed {
                        ui.set_has_art(art.is_some());
                        if let Some(buffer) = art {
                            ui.set_art(slint::Image::from_rgba8(buffer));
                        }
                    }
                });
            }
            // Wake early for button presses so the preview updates promptly.
            if let Ok(action) = actions.recv_timeout(Duration::from_millis(1_000)) {
                media.send(&action);
            }
        }
    });
    ui.on_media(move |action| {
        let _ = send_action.send(action.to_string());
    });

    let weak = ui.as_weak();
    let code_token = token.clone();
    let code_fingerprint = pairing.fingerprint.clone();
    ui.on_copy_code(move || {
        let code = pairing::code(ip, &code_fingerprint, &code_token.read().unwrap());
        let ok = arboard::Clipboard::new().and_then(|mut c| c.set_text(code)).is_ok();
        if let Some(ui) = weak.upgrade() {
            ui.set_toast(if ok { "Pairing code copied. Keep it private." } else { "Could not copy to the clipboard." }.into());
        }
    });

    let weak = ui.as_weak();
    let fingerprint = pairing.fingerprint.clone();
    ui.on_reset_pairing(move || {
        let Some(ui) = weak.upgrade() else { return };
        match Pairing::write_new_token() {
            Ok(new) => {
                *token.write().unwrap() = new.clone();
                ui.set_pairing_code(pairing::code(ip, &fingerprint, &new).into());
                ui.set_toast("New code made. Paired devices must pair again.".into());
            }
            Err(e) => ui.set_toast(format!("Could not reset: {e}").into()),
        }
    });

    let weak = ui.as_weak();
    ui.on_autostart_toggled(move |on| {
        let ok = set_autostart(on).is_ok();
        if let Some(ui) = weak.upgrade() {
            if !ok {
                ui.set_autostart(!on);
                ui.set_toast("Could not change the startup setting.".into());
            }
        }
    });

    // Closing the window hides it; the tray icon reopens it or quits.
    ui.window().on_close_requested(|| slint::CloseRequestResponse::HideWindow);
    let open = MenuItem::new("Open HomeDeck Companion", true, None);
    let quit = MenuItem::new("Quit", true, None);
    let menu = Menu::new();
    menu.append(&open)?;
    menu.append(&quit)?;
    let _tray = TrayIconBuilder::new()
        .with_tooltip("HomeDeck Companion")
        .with_icon(tray_icon_image())
        .with_menu(Box::new(menu))
        .build()?;
    let (open_id, quit_id) = (open.id().clone(), quit.id().clone());
    let weak = ui.as_weak();
    MenuEvent::set_event_handler(Some(move |event: MenuEvent| {
        let weak = weak.clone();
        let (open, quit) = (event.id == open_id, event.id == quit_id);
        let _ = slint::invoke_from_event_loop(move || {
            if quit {
                let _ = slint::quit_event_loop();
            } else if open {
                if let Some(ui) = weak.upgrade() {
                    let _ = ui.show();
                }
            }
        });
    }));
    let weak = ui.as_weak();
    TrayIconEvent::set_event_handler(Some(move |event: TrayIconEvent| {
        if let TrayIconEvent::DoubleClick { button: MouseButton::Left, .. } = event {
            let weak = weak.clone();
            let _ = slint::invoke_from_event_loop(move || {
                if let Some(ui) = weak.upgrade() {
                    let _ = ui.show();
                }
            });
        }
    }));

    if !std::env::args().any(|a| a == "--minimized") {
        ui.show()?;
    }
    slint::run_event_loop_until_quit()?;
    Ok(())
}

/// A white rounded square with a dark play triangle, drawn in code so no asset file is needed.
fn tray_icon_image() -> Icon {
    const N: u32 = 32;
    let mut rgba = vec![0u8; (N * N * 4) as usize];
    for y in 0..N {
        for x in 0..N {
            let (fx, fy) = (x as f32 + 0.5, y as f32 + 0.5);
            let corner = 8.0f32;
            let dx = (corner - fx).max(fx - (N as f32 - corner)).max(0.0);
            let dy = (corner - fy).max(fy - (N as f32 - corner)).max(0.0);
            let inside = dx * dx + dy * dy <= corner * corner;
            let play = fx >= 12.0 && fx <= 23.0 && (fy - 16.0).abs() <= (23.0 - fx) * 0.6;
            let i = ((y * N + x) * 4) as usize;
            if inside {
                let v = if play { 24 } else { 245 };
                rgba[i..i + 4].copy_from_slice(&[v, v, v, 255]);
            }
        }
    }
    Icon::from_rgba(rgba, N, N).expect("valid icon")
}

fn autostart_enabled() -> bool {
    winreg::RegKey::predef(winreg::enums::HKEY_CURRENT_USER)
        .open_subkey(RUN_KEY)
        .and_then(|k| k.get_value::<String, _>(RUN_NAME))
        .is_ok()
}

fn set_autostart(on: bool) -> std::io::Result<()> {
    let (key, _) = winreg::RegKey::predef(winreg::enums::HKEY_CURRENT_USER).create_subkey(RUN_KEY)?;
    if on {
        let exe = std::env::current_exe()?;
        key.set_value(RUN_NAME, &format!("\"{}\" --minimized", exe.display()))
    } else {
        key.delete_value(RUN_NAME).or_else(|e| if e.kind() == std::io::ErrorKind::NotFound { Ok(()) } else { Err(e) })
    }
}
