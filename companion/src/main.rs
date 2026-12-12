#![cfg_attr(not(test), windows_subsystem = "windows")]

mod buttons;
mod keys;
mod media;
mod pairing;
mod server;
mod show_settings;
mod tray_status;
mod updater;

use buttons::{Action, Button, COLORS};
use pairing::Pairing;
use slint::{ComponentHandle, Model, ModelRc, SharedString, VecModel};
use std::cell::RefCell;
use std::rc::Rc;
use std::sync::{Arc, Mutex, RwLock};
use std::time::{Duration, Instant};
use tray_icon::{Icon, MouseButton, MouseButtonState, TrayIconBuilder, TrayIconEvent};

slint::include_modules!();

const RUN_KEY: &str = r"Software\Microsoft\Windows\CurrentVersion\Run";
const RUN_NAME: &str = "HomeDeck Companion";

/// Runs `f` on the UI thread with the window, if it still exists.
fn on_ui(weak: &slint::Weak<AppWindow>, f: impl FnOnce(AppWindow) + Send + 'static) {
    let weak = weak.clone();
    let _ = slint::invoke_from_event_loop(move || {
        if let Some(ui) = weak.upgrade() {
            f(ui)
        }
    });
}

fn hex_color(hex: &str) -> slint::Color {
    let v = u32::from_str_radix(hex.trim_start_matches('#'), 16).unwrap_or(0x3a3a3c);
    slint::Color::from_rgb_u8((v >> 16) as u8, (v >> 8) as u8, v as u8)
}

fn main() -> Result<(), Box<dyn std::error::Error>> {
    updater::cleanup_old();
    let ip = local_ip_address::local_ip()?;
    let pairing = Pairing::load_or_create(ip)?;
    let shared = server::Shared {
        token: Arc::new(RwLock::new(pairing.token.clone())),
        buttons: Arc::new(RwLock::new(buttons::load())),
        show_ip: Arc::new(Mutex::new(None)),
        last_seen: Arc::new(Mutex::new(None)),
        settings: Default::default(),
        pair: Default::default(),
    };

    let ui = AppWindow::new()?;
    let snapshot_dir = std::env::args().skip_while(|a| a != "--snapshot").nth(1);
    if snapshot_dir.is_none() && !single_instance(ui.as_weak()) {
        return Ok(());
    }
    let icon = app_icon(64);
    ui.set_app_icon(slint::Image::from_rgba8(slint::SharedPixelBuffer::clone_from_slice(icon.as_raw(), 64, 64)));
    ui.set_address(format!("{ip}:{}", pairing::PORT).into());
    ui.set_pc_ip(ip.to_string().into());
    ui.set_autostart(autostart_enabled());
    ui.set_close_to_tray(pref("CloseToTray", true));
    ui.set_start_in_tray(pref("StartInTray", false));
    ui.set_tray_glucose(pref("TrayGlucose", true));
    let weak = ui.as_weak();
    ui.on_pref_toggled(move |name, on| {
        if set_pref(&name, on).is_err() {
            if let Some(ui) = weak.upgrade() {
                ui.set_toast("Could not save that setting.".into());
            }
        }
    });
    ui.set_companion_version(updater::VERSION.into());
    ui.set_latest_version("Not checked yet".into());
    if snapshot_dir.is_some() {
        // Docs and visual checks: no server, so it can run beside the real companion.
    } else if let Err(e) = server::spawn(&pairing, shared.clone()) {
        ui.set_serving(false);
        ui.set_server_error(format!("Could not listen on {ip}:{}: {e}", pairing::PORT).into());
    }

    pairing_controls(&ui, &shared, ip, &pairing.fingerprint);
    button_editor(&ui, &shared);
    update_controls(&ui, &shared);
    show_settings_controls(&ui, &shared);

    let weak = ui.as_weak();
    ui.on_autostart_toggled(move |on| {
        if set_autostart(on).is_err() {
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
    // The tray menu is a window of its own, styled like the app (see TrayMenu in app.slint).
    let menu = TrayMenu::new()?;
    prepare_tray_menu(&menu)?;
    let _tray = TrayIconBuilder::new()
        .with_tooltip("HomeDeck Companion")
        .with_icon(tray_icon_image())
        .build()?;

    let settings = shared.settings.clone();
    ui.on_toggle_mute(move || {
        let mut s = settings.lock().unwrap();
        let muted = s.mute.unwrap_or_else(|| s.status.as_ref().is_some_and(|st| st.muted));
        s.mute = Some(!muted);
    });

    // An Echo Show asking to pair: show the Allow prompt in front of everything.
    let pair = shared.pair.clone();
    ui.on_pair_answer({
        let (pair, weak) = (pair.clone(), ui.as_weak());
        move |allow| {
            if let Some(req) = pair.lock().unwrap().as_mut() {
                req.state = if allow { server::PairState::Allowed } else { server::PairState::Denied };
            }
            if let Some(ui) = weak.upgrade() {
                ui.set_pair_request("".into());
                if allow {
                    ui.set_toast("Allowed. The Echo Show connects in a few seconds.".into());
                }
            }
        }
    });
    let weak = ui.as_weak();
    let prompt = slint::Timer::default();
    let mut shown = String::new();
    prompt.start(slint::TimerMode::Repeated, Duration::from_millis(500), move || {
        let Some(ui) = weak.upgrade() else { return };
        let waiting = pair.lock().unwrap().clone().filter(|r| r.state == server::PairState::Waiting && !r.expired());
        match waiting {
            Some(r) if r.id != shown => {
                shown = r.id.clone();
                ui.set_pair_request(match r.ip {
                    Some(ip) => format!("{} at {ip}", r.device),
                    None => r.device.clone(),
                }.into());
                bring_forward(&ui);
            }
            None if !shown.is_empty() => {
                shown.clear();
                ui.set_pair_request("".into());
            }
            _ => {}
        }
    });

    // Connection status: the Show checks in every few seconds while it is paired.
    let weak = ui.as_weak();
    let (seen, show_ip, settings) = (shared.last_seen.clone(), shared.show_ip.clone(), shared.settings.clone());
    let status = slint::Timer::default();
    let mut tooltip = String::new();
    let mut icon_shown = (String::new(), String::new());
    let menu_weak = menu.as_weak();
    // Snapshots draw a made-up status, so the live one stays out of the way.
    let live = snapshot_dir.is_none();
    status.start(slint::TimerMode::Repeated, Duration::from_secs(2), move || {
        let Some(ui) = weak.upgrade().filter(|_| live) else { return };
        let connected = seen.lock().unwrap().is_some_and(|t| t.elapsed() < Duration::from_secs(30));
        ui.set_show_connected(connected);
        let (st, asked) = {
            let s = settings.lock().unwrap();
            (s.status.clone().filter(|_| connected), s.mute)
        };
        ui.set_st_known(st.is_some());
        let reading = st.as_ref().filter(|s| ui.get_tray_glucose() && !s.glucose.is_empty()).map(|s| (s.glucose.clone(), s.level.clone()));
        if let Some(s) = &st {
            ui.set_st_glucose(if s.glucose.is_empty() { "".into() } else { format!("{} {} {}", s.glucose, s.unit, s.trend).trim().into() });
            ui.set_st_level(s.level.clone().into());
            ui.set_st_alarms(s.alarms.clone().into());
            ui.set_st_mute(s.mute.clone().into());
            // A mute asked for here shows straight away; the Show confirms within a few seconds.
            ui.set_st_muted(asked.unwrap_or(s.muted));
            let screen = match s.brightness {
                0 => "Screen off".to_string(),
                b if b > 0 => format!("Screen {b}%"),
                _ => String::new(),
            };
            let room = s.lux.map(|l| format!("room {} lux", if l < 10.0 { format!("{l:.1}") } else { format!("{l:.0}") }));
            ui.set_st_screen([Some(screen).filter(|s| !s.is_empty()), room].into_iter().flatten().collect::<Vec<_>>().join(" · ").into());
        }
        // The reading in the tray: drawn into the icon, and spelled out in the tooltip.
        let shown = reading.clone().unwrap_or_default();
        if shown != icon_shown {
            let icon = reading.as_ref().and_then(|(g, l)| tray_status::glucose_icon(g, l));
            let icon = icon.map(|i| Icon::from_rgba(i.into_raw(), 32, 32).expect("valid icon")).unwrap_or_else(tray_icon_image);
            let _ = _tray.set_icon(Some(icon));
            icon_shown = shown;
        }
        if let Some(ip) = *show_ip.lock().unwrap() {
            ui.set_show_ip(ip.to_string().into());
        }
        // DHCP can move this PC too; the server listens everywhere, so only the shown address needs following.
        if let Ok(ip) = local_ip_address::local_ip() {
            ui.set_address(format!("{ip}:{}", pairing::PORT).into());
            ui.set_pc_ip(ip.to_string().into());
        }
        // Once a fresh pairing connects, the setup guide has done its job.
        if connected && ui.get_pair_open() && ui.get_pair_state() == 2 {
            ui.set_pair_open(false);
            ui.set_pair_state(0);
            ui.set_pair_status("".into());
            ui.set_toast("Echo Show connected.".into());
        }
        let text = match (&st, connected) {
            (Some(s), _) if reading.is_some() => format!("HomeDeck: {} {} {}{}", s.glucose, s.unit, s.trend, if s.muted { " · muted" } else { "" }),
            (_, true) => "HomeDeck Companion: Echo Show connected".to_string(),
            _ => "HomeDeck Companion: Echo Show not connected".to_string(),
        };
        if text != tooltip {
            let _ = _tray.set_tooltip(Some(&text));
            tooltip = text;
        }
        if let Some(m) = menu_weak.upgrade() {
            m.set_connected(connected);
            m.set_glucose(ui.get_st_glucose());
            m.set_level(ui.get_st_level());
            m.set_muted(connected && ui.get_st_muted());
            m.set_detail(if ui.get_st_muted() { format!("{} · {}", ui.get_st_mute(), ui.get_st_alarms()).into() } else { ui.get_st_alarms() });
            m.set_autostart(ui.get_autostart());
        }
    });

    let (weak, menu_weak) = (ui.as_weak(), menu.as_weak());
    menu.on_chosen(move |what| {
        let Some(ui) = weak.upgrade() else { return };
        // Start with Windows is a switch: the menu stays open to show it flip.
        if what != "autostart" {
            hide_tray_menu();
        }
        match what.as_str() {
            "quit" => {
                let _ = slint::quit_event_loop();
            }
            "mute" => ui.invoke_toggle_mute(),
            "autostart" => {
                let on = !ui.get_autostart();
                ui.set_autostart(on);
                ui.invoke_autostart_toggled(on);
                if let Some(m) = menu_weak.upgrade() {
                    m.set_autostart(ui.get_autostart());
                }
            }
            "open" | "buttons" | "pair" | "updates" => {
                match what.as_str() {
                    "buttons" => ui.set_tab(1),
                    "pair" => {
                        ui.set_tab(0);
                        ui.set_pair_open(true);
                    }
                    "updates" => {
                        ui.set_tab(2);
                        ui.invoke_check_updates();
                    }
                    _ => {}
                }
                bring_forward(&ui);
            }
            _ => {}
        }
    });
    // Closes the menu once it loses focus or the mouse is pressed anywhere else, like a real menu.
    let menu_watch = slint::Timer::default();
    let mut had_focus = false;
    menu_watch.start(slint::TimerMode::Repeated, Duration::from_millis(80), move || {
        use windows::Win32::UI::Input::KeyboardAndMouse::{GetAsyncKeyState, VK_LBUTTON, VK_RBUTTON};
        use windows::Win32::UI::WindowsAndMessaging::{GetCursorPos, GetForegroundWindow, GetWindowRect, IsWindowVisible};
        let Some(hwnd) = own_window(windows::core::w!("HomeDeck menu")).filter(|&h| unsafe { IsWindowVisible(h) }.as_bool()) else {
            had_focus = false;
            return;
        };
        let (focused, pressed_outside) = unsafe {
            let (mut rect, mut at) = (Default::default(), Default::default());
            let _ = GetWindowRect(hwnd, &mut rect);
            let _ = GetCursorPos(&mut at);
            let inside = at.x >= rect.left && at.x < rect.right && at.y >= rect.top && at.y < rect.bottom;
            let pressed = GetAsyncKeyState(VK_LBUTTON.0 as i32) < 0 || GetAsyncKeyState(VK_RBUTTON.0 as i32) < 0;
            (GetForegroundWindow() == hwnd, pressed && !inside)
        };
        had_focus |= focused;
        if pressed_outside || (had_focus && !focused) {
            hide_tray_menu();
            had_focus = false;
        }
    });
    // One left click opens the window; a right click opens the menu at the pointer.
    let (weak, menu_weak) = (ui.as_weak(), menu.as_weak());
    TrayIconEvent::set_event_handler(Some(move |event: TrayIconEvent| match event {
        TrayIconEvent::Click { button: MouseButton::Left, button_state: MouseButtonState::Up, .. }
        | TrayIconEvent::DoubleClick { button: MouseButton::Left, .. } => on_ui(&weak, |ui| bring_forward(&ui)),
        TrayIconEvent::Click { button: MouseButton::Right, button_state: MouseButtonState::Up, position, .. } => {
            let menu_weak = menu_weak.clone();
            let _ = slint::invoke_from_event_loop(move || {
                if let Some(m) = menu_weak.upgrade() {
                    open_tray_menu(&m, position.x as i32, position.y as i32);
                }
            });
        }
        _ => {}
    }));

    if let Some(dir) = snapshot_dir {
        // A sample of what the Show reports, so the Echo Show tab has something to draw.
        let sample = r#"{"fields":[
            {"key":"themeMode","section":"Display","label":"Theme","type":"choice","value":"AUTO","options":[{"value":"AUTO","label":"Auto (quiet hours)"},{"value":"DAY","label":"Always day"}]},
            {"key":"dayBrightnessPercent","section":"Display","label":"Day brightness","type":"number","value":"100","unit":"%"},
            {"key":"quietDays","section":"Display","label":"Quiet hours on","type":"days","value":"1111100"},
            {"key":"clock24h","section":"Display","label":"24-hour clock","type":"bool","value":"true"},
            {"key":"inactivityDimMinutes","section":"Display","label":"Dim when idle after (0 = off)","type":"number","value":"5","unit":"min"},
            {"key":"clockColorRgb","section":"Display","label":"Clock colour (hex RRGGBB, blank = theme)","type":"text","value":""},
            {"key":"clockShowGlucose","section":"Display","label":"Glucose on clock","type":"bool","value":"true"},
            {"key":"lowMgDl","section":"Glucose","label":"Low","type":"text","value":"3.9","unit":"mmol/L"},
            {"key":"alarmEnabled","section":"Alarms","label":"Glucose alarms","type":"bool","value":"true"}]}"#;
        shared.settings.lock().unwrap().report(serde_json::from_str(sample)?);
        return snapshots(&ui, std::path::Path::new(&dir));
    }
    if !std::env::args().any(|a| a == "--minimized") && !ui.get_start_in_tray() {
        ui.show()?;
    }
    slint::run_event_loop_until_quit()?;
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
                    on_ui(&weak, |ui| bring_forward(&ui));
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

/// Pairing: copy the code, make a new one, or pair over the Show's wireless debugging.
fn pairing_controls(ui: &AppWindow, shared: &server::Shared, ip: std::net::IpAddr, fingerprint: &str) {
    let (weak, token, fp) = (ui.as_weak(), shared.token.clone(), fingerprint.to_string());
    ui.on_copy_code(move || {
        let code = pairing::code(local_ip_address::local_ip().unwrap_or(ip), &fp, &token.read().unwrap());
        let ok = arboard::Clipboard::new().and_then(|mut c| c.set_text(code)).is_ok();
        if let Some(ui) = weak.upgrade() {
            ui.set_toast(if ok { "Pairing code copied. Keep it private." } else { "Could not copy to the clipboard." }.into());
        }
    });
    let weak = ui.as_weak();
    ui.on_copy_address(move || {
        let Some(ui) = weak.upgrade() else { return };
        let ok = arboard::Clipboard::new().and_then(|mut c| c.set_text(ui.get_pc_ip().to_string())).is_ok();
        ui.set_toast(if ok { "Address copied." } else { "Could not copy to the clipboard." }.into());
    });
    let (weak, token) = (ui.as_weak(), shared.token.clone());
    ui.on_reset_pairing(move || {
        let Some(ui) = weak.upgrade() else { return };
        match Pairing::write_new_token() {
            Ok(new) => {
                *token.write().unwrap() = new.clone();
                ui.set_toast("New code made. Paired devices must pair again.".into());
            }
            Err(e) => ui.set_toast(format!("Could not reset: {e}").into()),
        }
    });
    let (weak, token, fp) = (ui.as_weak(), shared.token.clone(), fingerprint.to_string());
    ui.on_pair_show(move |address| {
        let Some(ui) = weak.upgrade() else { return };
        // "192.168.1.50:5555" (as wireless debugging shows it) works too.
        let address = address.trim();
        let parsed = address.parse::<std::net::SocketAddr>().map(|a| a.ip()).or_else(|_| address.parse::<std::net::IpAddr>());
        let Ok(show) = parsed else {
            ui.set_pair_state(3);
            ui.set_pair_status("That isn't an address. It looks like 192.168.1.50 and is shown on the Echo Show's PC page.".into());
            return;
        };
        ui.set_pairing(true);
        ui.set_pair_state(1);
        ui.set_pair_status("Connecting to the Echo Show…".into());
        let (weak, code) = (weak.clone(), pairing::code(local_ip_address::local_ip().unwrap_or(ip), &fp, &token.read().unwrap()));
        std::thread::spawn(move || {
            let result = updater::pair_show(show, &code);
            on_ui(&weak, move |ui| {
                ui.set_pairing(false);
                ui.set_pair_state(if result.is_ok() { 2 } else { 3 });
                ui.set_pair_status(match result {
                    Ok(()) => "Paired.".into(),
                    Err(e) => e.into(),
                });
            });
        });
    });
}

/// A stored button picture for the UI (decoded here: slint is built without image decoders).
fn picture(hash: Option<&str>) -> Option<slint::Image> {
    let rgba = image::open(buttons::image_path(hash?)?).ok()?.to_rgba8();
    Some(slint::Image::from_rgba8(slint::SharedPixelBuffer::clone_from_slice(rgba.as_raw(), rgba.width(), rgba.height())))
}

/// The Buttons tab: list, reorder, add, edit, delete and try. Every change is saved at once
/// and the Show picks it up on its next refresh.
fn button_editor(ui: &AppWindow, shared: &server::Shared) {
    let rows: Rc<VecModel<ButtonRow>> = Rc::new(VecModel::default());
    ui.set_buttons(ModelRc::from(rows.clone()));
    ui.set_kinds(ModelRc::new(VecModel::from(Action::KINDS.iter().map(|(_, l)| SharedString::from(*l)).collect::<Vec<_>>())));
    ui.set_placeholders(ModelRc::new(VecModel::from(
        ["C:\\Windows\\System32\\notepad.exe", "https://example.com", "shutdown /a", "ctrl+shift+m"].map(SharedString::from).to_vec(),
    )));
    ui.set_colors(ModelRc::new(VecModel::from(COLORS.iter().map(|c| hex_color(c)).collect::<Vec<_>>())));
    ui.set_captions(ModelRc::new(VecModel::from(Action::KINDS.iter().map(|(k, _)| SharedString::from(Action::kind_caption(k))).collect::<Vec<_>>())));
    ui.on_record_key(|key, ctrl, alt, shift, win| keys::chord(&key, ctrl, alt, shift, win).unwrap_or_default().into());
    let weak = ui.as_weak();
    ui.on_browse_target(move || {
        let Some(ui) = weak.upgrade() else { return };
        if let Some(path) = rfd::FileDialog::new().set_title("Choose what the button opens").pick_file() {
            ui.set_edit_value(path.display().to_string().into());
        }
    });

    let refresh = {
        let (rows, store) = (rows.clone(), shared.buttons.clone());
        move || {
            let list = store.read().unwrap();
            rows.set_vec(
                list.iter()
                    .map(|b| ButtonRow {
                        id: b.id.as_str().into(),
                        label: b.label.as_str().into(),
                        color: hex_color(&b.color),
                        caption: b.action.caption().into(),
                        value: b.action.value().into(),
                        picture: picture(b.image.as_deref()).unwrap_or_default(),
                        has_picture: b.image.is_some(),
                    })
                    .collect::<Vec<_>>(),
            );
        }
    };
    refresh();
    let refresh = Rc::new(refresh);

    // Applies a change to the list, saves it and redraws.
    let change = {
        let (store, refresh, weak) = (shared.buttons.clone(), refresh.clone(), ui.as_weak());
        Rc::new(move |f: &dyn Fn(&mut Vec<Button>)| {
            let saved = {
                let mut list = store.write().unwrap();
                f(&mut list);
                buttons::save(&list)
            };
            refresh();
            if let (Err(e), Some(ui)) = (saved, weak.upgrade()) {
                ui.set_toast(format!("Could not save buttons: {e}").into());
            }
        })
    };

    // The picture being edited, as a stored hash; it only reaches the button on Save.
    let editing_picture: Rc<RefCell<Option<String>>> = Rc::default();
    let show_picture = |ui: &AppWindow, hash: Option<&str>| {
        ui.set_edit_has_picture(hash.is_some());
        ui.set_edit_picture(picture(hash).unwrap_or_default());
    };

    let (weak, pic) = (ui.as_weak(), editing_picture.clone());
    ui.on_choose_picture(move || {
        let Some(ui) = weak.upgrade() else { return };
        let Some(path) = rfd::FileDialog::new().add_filter("Pictures", &["png", "jpg", "jpeg", "bmp", "ico"]).pick_file() else { return };
        match buttons::store_image(&path) {
            Ok(hash) => {
                show_picture(&ui, Some(&hash));
                *pic.borrow_mut() = Some(hash);
            }
            Err(e) => ui.set_edit_error(e.into()),
        }
    });
    let (weak, pic) = (ui.as_weak(), editing_picture.clone());
    ui.on_clear_picture(move || {
        let Some(ui) = weak.upgrade() else { return };
        show_picture(&ui, None);
        *pic.borrow_mut() = None;
    });

    let (weak, pic) = (ui.as_weak(), editing_picture.clone());
    ui.on_add_button(move || {
        let Some(ui) = weak.upgrade() else { return };
        *pic.borrow_mut() = None;
        show_picture(&ui, None);
        ui.set_edit_index(-1);
        ui.set_edit_label("".into());
        ui.set_edit_kind(0);
        ui.set_edit_value("".into());
        ui.set_edit_color(0);
        ui.set_edit_error("".into());
        ui.set_confirm_delete(false);
        ui.set_editing(true);
    });

    let (weak, store, pic) = (ui.as_weak(), shared.buttons.clone(), editing_picture.clone());
    ui.on_edit_button(move |i| {
        let (Some(ui), Some(b)) = (weak.upgrade(), store.read().unwrap().get(i as usize).cloned()) else { return };
        show_picture(&ui, b.image.as_deref());
        *pic.borrow_mut() = b.image.clone();
        ui.set_edit_index(i);
        ui.set_edit_label(b.label.into());
        ui.set_edit_kind(Action::KINDS.iter().position(|(k, _)| *k == b.action.kind()).unwrap_or(0) as i32);
        ui.set_edit_value(b.action.value().into());
        ui.set_edit_color(COLORS.iter().position(|c| *c == b.color).unwrap_or(0) as i32);
        ui.set_edit_error("".into());
        ui.set_confirm_delete(false);
        ui.set_editing(true);
    });

    let c = change.clone();
    ui.on_delete_button(move |i| c(&|list| {
        if (i as usize) < list.len() {
            list.remove(i as usize);
        }
    }));

    let c = change.clone();
    // Moves a button `delta` places, as when a tile is dragged to a new slot.
    ui.on_move_button(move |i, delta| c(&|list| {
        let (from, to) = (i as usize, (i + delta) as usize);
        if from < list.len() && to < list.len() {
            let b = list.remove(from);
            list.insert(to, b);
        }
    }));

    // The editor's fields as an action, or the error to show.
    fn edited(ui: &AppWindow) -> Result<(String, Action, String), String> {
        let label = ui.get_edit_label().trim().to_string();
        if label.is_empty() {
            return Err("Give the button a label.".into());
        }
        let kind = Action::KINDS.get(ui.get_edit_kind() as usize).map(|(k, _)| *k).unwrap_or("");
        let action = Action::from_editor(kind, &ui.get_edit_value())?;
        Ok((label, action, COLORS.get(ui.get_edit_color() as usize).unwrap_or(&COLORS[0]).to_string()))
    }

    let (weak, c, store, pic) = (ui.as_weak(), change.clone(), shared.buttons.clone(), editing_picture.clone());
    ui.on_save_button(move || {
        let Some(ui) = weak.upgrade() else { return };
        match edited(&ui) {
            Err(e) => ui.set_edit_error(e.into()),
            Ok((label, action, color)) => {
                let index = ui.get_edit_index();
                let id = if index >= 0 {
                    store.read().unwrap().get(index as usize).map(|b| b.id.clone())
                } else {
                    None
                }
                .unwrap_or_else(|| buttons::new_id(&store.read().unwrap()));
                let button = Button { id, label, color, action, image: pic.borrow().clone() };
                c(&|list| match list.get_mut(index.max(0) as usize) {
                    Some(slot) if index >= 0 => *slot = button.clone(),
                    _ => list.push(button.clone()),
                });
                ui.set_editing(false);
            }
        }
    });

    let weak = ui.as_weak();
    ui.on_try_button(move || {
        let Some(ui) = weak.upgrade() else { return };
        match edited(&ui).and_then(|(label, action, _)| buttons::run(&action).map(|()| label)) {
            Ok(label) => {
                ui.set_edit_error("".into());
                ui.set_toast(format!("Ran \u{201c}{label}\u{201d} on this PC.").into());
            }
            Err(e) => ui.set_edit_error(e.into()),
        }
    });
}

/// One drawn settings row: the Show's field with the value being edited.
fn field_row(f: &show_settings::Field, value: &str, changed: bool, query: &str) -> FieldRow {
    let (title, note) = f.title_and_note();
    let problem = f.problem(value);
    let q = query.trim().to_lowercase();
    FieldRow {
        section: f.section.as_str().into(),
        label: title.into(),
        note: problem.unwrap_or(note).into(),
        invalid: problem.is_some(),
        kind: if f.numeric() { "number" } else if f.colour() { "colour" } else { f.kind.as_str() }.into(),
        value: value.into(),
        unit: f.unit.as_str().into(),
        options: ModelRc::new(VecModel::from(f.options.iter().map(|o| SharedString::from(o.label.as_str())).collect::<Vec<_>>())),
        option_index: f.options.iter().position(|o| o.value == value).map_or(-1, |p| p as i32),
        changed,
        matches: !q.is_empty() && (f.label.to_lowercase().contains(&q) || f.section.to_lowercase().contains(&q)),
        swatch: show_settings::hex_rgb(value).map_or(slint::Color::from_argb_u8(0, 0, 0, 0), |v| hex_color(&format!("{v:06x}"))),
        days: ModelRc::new(VecModel::from(if f.kind == "days" { (0..7).map(|d| value.as_bytes().get(d) == Some(&b'1')).collect() } else { Vec::new() })),
    }
}

/// The Echo Show tab: a form built from the fields the Show reports. Edits collect here
/// until Apply, then wait in the server for the Show to collect and acknowledge them.
fn show_settings_controls(ui: &AppWindow, shared: &server::Shared) {
    use std::collections::BTreeMap;
    let rows: Rc<VecModel<FieldRow>> = Rc::new(VecModel::default());
    ui.set_show_fields(ModelRc::from(rows.clone()));
    let drafts: Rc<RefCell<BTreeMap<String, String>>> = Rc::default();
    // Fields as last drawn, so edits can be compared with the Show's value.
    let drawn: Rc<RefCell<Vec<show_settings::Field>>> = Rc::default();
    let query: Rc<RefCell<String>> = Rc::default();

    // Section chips with how many unsaved changes each holds, plus the totals for the save bar.
    let tally = {
        let (rows, drawn, drafts, weak) = (rows.clone(), drawn.clone(), drafts.clone(), ui.as_weak());
        Rc::new(move || {
            let Some(ui) = weak.upgrade() else { return };
            let (drawn, drafts) = (drawn.borrow(), drafts.borrow());
            let mut sections: Vec<SectionRow> = Vec::new();
            for f in drawn.iter() {
                if sections.last().is_none_or(|s| s.name.as_str() != f.section) {
                    sections.push(SectionRow { name: f.section.as_str().into(), changes: 0 });
                }
                if drafts.contains_key(&f.key) {
                    sections.last_mut().unwrap().changes += 1;
                }
            }
            ui.set_show_sections(ModelRc::new(VecModel::from(sections)));
            ui.set_draft_count(drafts.len() as i32);
            ui.set_invalid_count(rows.iter().filter(|r| r.invalid).count() as i32);
            ui.set_match_count(rows.iter().filter(|r| r.matches).count() as i32);
        })
    };

    let redraw = {
        let (rows, drawn, drafts, query, store, tally) = (rows.clone(), drawn.clone(), drafts.clone(), query.clone(), shared.settings.clone(), tally.clone());
        Rc::new(move || {
            let fields = store.lock().unwrap().fields.clone();
            {
                let (drafts, q) = (drafts.borrow(), query.borrow());
                rows.set_vec(
                    fields
                        .iter()
                        .map(|f| match drafts.get(&f.key) {
                            Some(v) => field_row(f, v, true, &q),
                            None => field_row(f, &f.value, false, &q),
                        })
                        .collect::<Vec<_>>(),
                );
            }
            *drawn.borrow_mut() = fields;
            tally();
        })
    };

    // Records one edit; setting a field back to the Show's value drops it.
    let edit = {
        let (rows, drawn, drafts, query, tally) = (rows.clone(), drawn.clone(), drafts.clone(), query.clone(), tally.clone());
        Rc::new(move |i: usize, value: String| {
            let Some(field) = drawn.borrow().get(i).cloned() else { return };
            let changed = value != field.value;
            if changed {
                drafts.borrow_mut().insert(field.key.clone(), value.clone());
            } else {
                drafts.borrow_mut().remove(&field.key);
            }
            rows.set_row_data(i, field_row(&field, &value, changed, &query.borrow()));
            tally();
        })
    };
    let e = edit.clone();
    ui.on_field_edited(move |i, value| e(i as usize, value.to_string()));
    let (e, d) = (edit.clone(), drawn.clone());
    ui.on_field_chosen(move |i, choice| {
        let value = d.borrow().get(i as usize).and_then(|f| f.options.get(choice as usize)).map(|o| o.value.clone());
        if let Some(value) = value {
            e(i as usize, value);
        }
    });
    let (e, d) = (edit.clone(), drawn.clone());
    ui.on_field_reset(move |i| {
        let value = d.borrow().get(i as usize).map(|f| f.value.clone());
        if let Some(value) = value {
            e(i as usize, value);
        }
    });
    let (e, d, r) = (edit.clone(), drawn.clone(), rows.clone());
    ui.on_field_step(move |i, up| {
        let next = match (d.borrow().get(i as usize), r.row_data(i as usize)) {
            (Some(f), Some(row)) => f.step(&row.value, up),
            _ => None,
        };
        if let Some(value) = next {
            e(i as usize, value);
        }
    });
    let (e, r) = (edit.clone(), rows.clone());
    ui.on_field_day(move |i, day| {
        if let Some(row) = r.row_data(i as usize) {
            e(i as usize, show_settings::flip_day(&row.value, day as usize));
        }
    });
    let (r, d, q, t) = (rows.clone(), drawn.clone(), query.clone(), tally.clone());
    ui.on_search_changed(move |text| {
        *q.borrow_mut() = text.to_string();
        for (i, f) in d.borrow().iter().enumerate() {
            if let Some(mut row) = r.row_data(i) {
                row.matches = field_row(f, &row.value, row.changed, &text).matches;
                r.set_row_data(i, row);
            }
        }
        t();
    });

    let (weak, drafts2, store) = (ui.as_weak(), drafts.clone(), shared.settings.clone());
    ui.on_apply_show_settings(move || {
        let Some(ui) = weak.upgrade() else { return };
        if ui.get_invalid_count() > 0 {
            return;
        }
        let edits = std::mem::take(&mut *drafts2.borrow_mut());
        store.lock().unwrap().submit(edits);
        ui.set_draft_count(0);
        ui.set_show_settings_status("Sending to the Echo Show…".into());
    });
    let (drafts2, r) = (drafts.clone(), redraw.clone());
    ui.on_discard_show_settings(move || {
        drafts2.borrow_mut().clear();
        r();
    });

    // Redraws when the Show reports something new, unless that would throw away edits in progress.
    let (weak, store) = (ui.as_weak(), shared.settings.clone());
    let (mut seen, mut announced) = (0, false);
    let timer = slint::Timer::default();
    timer.start(slint::TimerMode::Repeated, Duration::from_millis(500), move || {
        let Some(ui) = weak.upgrade() else { return };
        let (revision, waiting, outcome) = {
            let s = store.lock().unwrap();
            (s.revision, s.waiting(), s.outcome.clone())
        };
        if revision != seen && drafts.borrow().is_empty() && !waiting {
            seen = revision;
            redraw();
        }
        // A save is announced once and then gets out of the way; a refusal stays until the next edit.
        if waiting || outcome.is_none() {
            announced = false;
        }
        let status = match (waiting, outcome.as_deref()) {
            (true, _) if ui.get_show_connected() => "Sending to the Echo Show…".to_string(),
            (true, _) => "Waiting for the Echo Show. It picks these up as soon as it's back.".to_string(),
            (false, Some("")) => {
                if !announced {
                    announced = true;
                    ui.set_toast("Saved on the Echo Show.".into());
                }
                String::new()
            }
            (false, Some(reason)) => format!("The Echo Show did not save that: {reason}"),
            (false, None) => String::new(),
        };
        ui.set_show_settings_status(status.into());
    });
    std::mem::forget(timer); // lives for the whole run
}

/// The Settings tab's update rows. Checks at start and every 6 hours; installs only on request.
fn update_controls(ui: &AppWindow, shared: &server::Shared) {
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
                let show = show_ip.lock().unwrap().map(updater::show_version);
                let (latest_text, companion_update, mut message) = match &latest {
                    Ok(r) => (r.version.clone(), updater::newer(&r.version, updater::VERSION) && r.exe.is_some(), String::new()),
                    Err(e) => ("Unknown".to_string(), false, e.clone()),
                };
                let (show_text, show_update) = match (&show, &latest) {
                    (None, _) => (String::new(), false),
                    (Some(Ok(v)), Ok(r)) => (v.clone(), updater::newer(&r.version, v) && r.apk.is_some()),
                    (Some(Ok(v)), Err(_)) => (v.clone(), false),
                    (Some(Err(e)), _) => {
                        message = e.clone();
                        (String::new(), false)
                    }
                };
                *release.lock().unwrap() = latest.ok();
                if message.is_empty() {
                    message = if companion_update || show_update { "An update is ready." } else { "Everything is up to date." }.into();
                }
                on_ui(&weak, move |ui| {
                    ui.set_latest_version(latest_text.into());
                    ui.set_show_version(show_text.into());
                    ui.set_companion_update(companion_update);
                    ui.set_show_update(show_update);
                });
                message
            }));
        })
    };
    let c = check.clone();
    ui.on_check_updates(move || c());

    let (start2, weak, rel) = (start.clone(), ui.as_weak(), release.clone());
    ui.on_update_companion(move || {
        let Some(r) = rel.lock().unwrap().clone() else { return };
        let weak = weak.clone();
        start2(Box::new(move || match updater::replace_self(&r) {
            Ok(exe) => {
                // Restart into the new version; it waits for this process to free the port.
                let _ = std::process::Command::new(exe).arg("--updated").spawn();
                on_ui(&weak, |_| {
                    let _ = slint::quit_event_loop();
                });
                format!("Updated to {}. Restarting…", r.version)
            }
            Err(e) => format!("Companion update failed: {e}"),
        }));
    });

    let (start3, rel, show_ip) = (start.clone(), release.clone(), shared.show_ip.clone());
    let weak = ui.as_weak();
    ui.on_update_show(move || {
        let (Some(r), Some(ip)) = (rel.lock().unwrap().clone(), *show_ip.lock().unwrap()) else { return };
        let weak = weak.clone();
        start3(Box::new(move || match updater::install_on_show(ip, &r) {
            Ok(()) => {
                on_ui(&weak, |ui| {
                    ui.set_show_update(false);
                    ui.set_show_version("".into());
                });
                format!("Echo Show updated to {}.", r.version)
            }
            Err(e) => format!("Echo Show update failed: {e}"),
        }));
    });

    // First check shortly after start (the Show has usually connected by then), then every 6 h.
    let first = Instant::now();
    let timer = slint::Timer::default();
    let c = check.clone();
    let mut last: Option<Instant> = None;
    timer.start(slint::TimerMode::Repeated, Duration::from_secs(5), move || {
        let due = match last {
            None => first.elapsed() > Duration::from_secs(10),
            Some(t) => t.elapsed() > Duration::from_secs(6 * 3600),
        };
        if due {
            last = Some(Instant::now());
            c();
        }
    });
    std::mem::forget(timer); // lives for the whole run
}

/// `--snapshot DIR`: renders each tab (and the button editor) to PNGs, then exits.
/// A named state of the window for `--snapshot`: sets it up, then the window is captured.
type SnapshotStep = (&'static str, Box<dyn Fn(&AppWindow)>);

fn snapshots(ui: &AppWindow, dir: &std::path::Path) -> Result<(), Box<dyn std::error::Error>> {
    std::fs::create_dir_all(dir)?;
    ui.window().set_size(slint::LogicalSize::new(840.0, 640.0));
    ui.show()?;
    let steps: Vec<SnapshotStep> = vec![
        ("setup", Box::new(|ui: &AppWindow| {
            ui.set_pair_open(true);
            ui.set_pair_state(3);
            ui.set_pair_status("Couldn't reach the Echo Show at 192.168.1.50. Check the address, that it's on and on the network, and that its wireless debugging is on.".into());
        })),
        ("pair-prompt", Box::new(|ui: &AppWindow| {
            ui.set_pair_request("Echo Show at 192.168.30.136".into());
        })),
        ("buttons", Box::new(|ui: &AppWindow| {
            ui.set_pair_request("".into());
            ui.set_pair_open(false);
            ui.set_tab(1);
        })),
        ("button-editor", Box::new(|ui: &AppWindow| {
            ui.invoke_edit_button(0);
        })),
        ("button-new", Box::new(|ui: &AppWindow| {
            ui.invoke_add_button();
            ui.set_edit_label("Mute mic".into());
            ui.set_edit_kind(3);
            ui.set_edit_value("ctrl+shift+m".into());
            ui.set_edit_color(4);
        })),
        ("show-settings", Box::new(|ui: &AppWindow| {
            ui.set_editing(false);
            ui.set_tab(0);
            ui.set_show_connected(true);
            ui.set_st_known(true);
            ui.set_st_glucose("5.2 mmol/L →".into());
            ui.set_st_level("ok".into());
            ui.set_st_alarms("Alarms on".into());
            ui.set_st_screen("Screen 40% · room 12 lux".into());
        })),
        ("show-status-muted", Box::new(|ui: &AppWindow| {
            ui.set_st_muted(true);
            ui.set_st_mute("Muted until 07:00".into());
            ui.set_st_alarms("Alarms paused · urgent low still sounds".into());
            ui.set_st_glucose("3.6 mmol/L ↓".into());
            ui.set_st_level("low".into());
        })),
        ("show-settings-edited", Box::new(|ui: &AppWindow| {
            ui.invoke_field_step(1, false);
            ui.invoke_field_edited(3, "5x".into());
            ui.invoke_field_edited(4, "FF9F0A".into());
        })),
        ("show-settings-search", Box::new(|ui: &AppWindow| {
            ui.invoke_field_edited(3, "10".into());
            ui.set_search("clock".into());
            ui.invoke_search_changed("clock".into());
        })),
        ("settings", Box::new(|ui: &AppWindow| ui.set_tab(2))),
    ];
    let (weak, dir) = (ui.as_weak(), dir.to_path_buf());
    let step = std::cell::Cell::new(0usize);
    let timer = slint::Timer::default();
    timer.start(slint::TimerMode::Repeated, Duration::from_millis(700), move || {
        let Some(ui) = weak.upgrade() else { return };
        let i = step.get();
        // Each tick saves the previous step's frame, then sets up the next.
        if i > 0 {
            if let Ok(shot) = ui.window().take_snapshot() {
                let name = steps[i - 1].0;
                let _ = image::save_buffer(dir.join(format!("{name}.png")), shot.as_bytes(), shot.width(), shot.height(), image::ExtendedColorType::Rgba8);
            }
        }
        match steps.get(i) {
            Some((_, setup)) => setup(&ui),
            None => {
                let _ = slint::quit_event_loop();
            }
        }
        step.set(i + 1);
    });
    slint::run_event_loop_until_quit()?;
    Ok(())
}

/// The HomeDeck house, shared with the exe's resource icon (build.rs).
fn app_icon(size: u32) -> image::RgbaImage {
    let icon = image::load_from_memory(include_bytes!("../assets/icon.png")).expect("valid icon");
    icon.resize(size, size, image::imageops::FilterType::Lanczos3).to_rgba8()
}

fn tray_icon_image() -> Icon {
    let rgba = app_icon(32);
    Icon::from_rgba(rgba.into_raw(), 32, 32).expect("valid icon")
}

/// Shows the window, restores it if minimised and brings it in front of other windows.
/// One of this process's windows by title.
fn own_window(title: windows::core::PCWSTR) -> Option<windows::Win32::Foundation::HWND> {
    use windows::Win32::UI::WindowsAndMessaging::{FindWindowW, GetWindowThreadProcessId};
    unsafe {
        let hwnd = FindWindowW(None, title).ok()?;
        let mut pid = 0;
        GetWindowThreadProcessId(hwnd, Some(&mut pid));
        (pid == std::process::id()).then_some(hwnd)
    }
}

/// Makes the menu window once, off screen, to give it rounded corners and keep it off the taskbar.
/// From then on it is only shown and hidden by Windows: Slint's hide would drop those styles.
fn prepare_tray_menu(menu: &TrayMenu) -> Result<(), slint::PlatformError> {
    use windows::Win32::Graphics::Dwm::{DwmSetWindowAttribute, DWMWA_WINDOW_CORNER_PREFERENCE, DWMWCP_ROUND};
    use windows::Win32::UI::WindowsAndMessaging::*;
    menu.window().set_position(slint::PhysicalPosition::new(-32000, -32000));
    menu.show()?;
    // The window itself only appears once the event loop runs.
    slint::Timer::single_shot(Duration::from_millis(400), || {
        if let Some(hwnd) = own_window(windows::core::w!("HomeDeck menu")) {
            unsafe {
                let _ = ShowWindow(hwnd, SW_HIDE);
                let style = GetWindowLongPtrW(hwnd, GWL_EXSTYLE);
                SetWindowLongPtrW(hwnd, GWL_EXSTYLE, (style | WS_EX_TOOLWINDOW.0 as isize) & !(WS_EX_APPWINDOW.0 as isize));
                let round = DWMWCP_ROUND;
                let _ = DwmSetWindowAttribute(hwnd, DWMWA_WINDOW_CORNER_PREFERENCE, &round as *const _ as _, std::mem::size_of_val(&round) as u32);
            }
        }
    });
    Ok(())
}

fn hide_tray_menu() {
    use windows::Win32::UI::WindowsAndMessaging::{ShowWindow, SW_HIDE};
    if let Some(hwnd) = own_window(windows::core::w!("HomeDeck menu")) {
        let _ = unsafe { ShowWindow(hwnd, SW_HIDE) };
    }
}

/// Shows the tray menu with a corner at the pointer, kept inside the work area whichever edge the taskbar is on.
fn open_tray_menu(menu: &TrayMenu, x: i32, y: i32) {
    use windows::Win32::Foundation::RECT;
    use windows::Win32::UI::WindowsAndMessaging::*;
    let size = menu.window().size();
    let (w, h) = (size.width as i32, size.height as i32);
    let mut work = RECT::default();
    // ponytail: primary monitor's work area, where the tray lives; per-monitor if the taskbar moves.
    let _ = unsafe { SystemParametersInfoW(SPI_GETWORKAREA, 0, Some(&mut work as *mut _ as _), Default::default()) };
    let left = x.min(work.right - w).max(work.left);
    let top = if y - h >= work.top { y.min(work.bottom) - h } else { y.max(work.top) };
    menu.window().set_position(slint::PhysicalPosition::new(left, top));
    if let Some(hwnd) = own_window(windows::core::w!("HomeDeck menu")) {
        unsafe {
            let _ = ShowWindow(hwnd, SW_SHOW);
            let _ = SetForegroundWindow(hwnd);
        }
    }
}

fn bring_forward(ui: &AppWindow) {
    use windows::Win32::UI::WindowsAndMessaging::*;
    let _ = ui.show();
    unsafe {
        let Some(hwnd) = own_window(windows::core::w!("HomeDeck Companion")) else { return };
        if IsIconic(hwnd).as_bool() {
            let _ = ShowWindow(hwnd, SW_RESTORE);
        }
        if !SetForegroundWindow(hwnd).as_bool() || GetForegroundWindow() != hwnd {
            // Windows only hands focus to the app that had the last input; a tapped Alt counts.
            let _ = keys::send(&[0x12]);
            let _ = SetForegroundWindow(hwnd);
        }
    }
}

const PREFS_KEY: &str = r"Software\HomeDeck Companion";

fn pref(name: &str, default: bool) -> bool {
    winreg::RegKey::predef(winreg::enums::HKEY_CURRENT_USER)
        .open_subkey(PREFS_KEY)
        .and_then(|k| k.get_value::<u32, _>(name))
        .map_or(default, |v| v != 0)
}

fn set_pref(name: &str, on: bool) -> std::io::Result<()> {
    let (key, _) = winreg::RegKey::predef(winreg::enums::HKEY_CURRENT_USER).create_subkey(PREFS_KEY)?;
    key.set_value(name, &(on as u32))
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
