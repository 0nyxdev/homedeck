#![cfg_attr(not(test), windows_subsystem = "windows")]

mod buttons;
mod keys;
mod media;
mod pairing;
mod server;
mod show_settings;
mod updater;

use buttons::{Action, Button, COLORS};
use pairing::Pairing;
use slint::{ComponentHandle, Model, ModelRc, SharedString, VecModel};
use std::cell::RefCell;
use std::rc::Rc;
use std::sync::{Arc, Mutex, RwLock};
use std::time::{Duration, Instant};
use tray_icon::menu::{Menu, MenuEvent, MenuItem};
use tray_icon::{Icon, MouseButton, TrayIconBuilder, TrayIconEvent};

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
    };

    let ui = AppWindow::new()?;
    ui.set_address(format!("{ip}:{}", pairing::PORT).into());
    ui.set_autostart(autostart_enabled());
    ui.set_companion_version(updater::VERSION.into());
    ui.set_latest_version("Not checked yet".into());
    let snapshot_dir = std::env::args().skip_while(|a| a != "--snapshot").nth(1);
    if snapshot_dir.is_some() {
        // Docs and visual checks: no server, so it can run beside the real companion.
    } else if let Err(e) = server::spawn(ip, &pairing, shared.clone()) {
        ui.set_serving(false);
        ui.set_server_error(format!("Could not listen on {ip}:{}: {e}", pairing::PORT).into());
    }

    pairing_controls(&ui, &shared, ip, &pairing.fingerprint);
    button_editor(&ui, &shared);
    update_controls(&ui, &shared);
    show_settings_controls(&ui, &shared);

    // Connection status: the Show checks in every few seconds while it is paired.
    let weak = ui.as_weak();
    let (seen, show_ip) = (shared.last_seen.clone(), shared.show_ip.clone());
    let status = slint::Timer::default();
    status.start(slint::TimerMode::Repeated, Duration::from_secs(2), move || {
        if let Some(ui) = weak.upgrade() {
            ui.set_show_connected(seen.lock().unwrap().is_some_and(|t| t.elapsed() < Duration::from_secs(30)));
            if let Some(ip) = *show_ip.lock().unwrap() {
                ui.set_show_ip(ip.to_string().into());
            }
        }
    });

    let weak = ui.as_weak();
    ui.on_autostart_toggled(move |on| {
        if set_autostart(on).is_err() {
            if let Some(ui) = weak.upgrade() {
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
        .with_menu_on_left_click(false)
        .build()?;
    let (open_id, quit_id) = (open.id().clone(), quit.id().clone());
    let weak = ui.as_weak();
    MenuEvent::set_event_handler(Some(move |event: MenuEvent| {
        if event.id == quit_id {
            let _ = slint::invoke_from_event_loop(|| {
                let _ = slint::quit_event_loop();
            });
        } else if event.id == open_id {
            on_ui(&weak, |ui| {
                let _ = ui.show();
            });
        }
    }));
    let weak = ui.as_weak();
    TrayIconEvent::set_event_handler(Some(move |event: TrayIconEvent| {
        if let TrayIconEvent::DoubleClick { button: MouseButton::Left, .. } = event {
            on_ui(&weak, |ui| {
                let _ = ui.show();
            });
        }
    }));

    if let Some(dir) = snapshot_dir {
        // A sample of what the Show reports, so the Echo Show tab has something to draw.
        let sample = r#"{"fields":[
            {"key":"themeMode","section":"Display","label":"Theme","type":"choice","value":"AUTO","options":[{"value":"AUTO","label":"Auto (quiet hours)"},{"value":"DAY","label":"Always day"}]},
            {"key":"dayBrightnessPercent","section":"Display","label":"Day brightness","type":"number","value":"100","unit":"%"},
            {"key":"clock24h","section":"Display","label":"24-hour clock","type":"bool","value":"true"},
            {"key":"clockColorRgb","section":"Display","label":"Clock colour (hex RRGGBB, blank = theme)","type":"text","value":""},
            {"key":"lowMgDl","section":"Glucose","label":"Low","type":"text","value":"3.9","unit":"mmol/L"},
            {"key":"alarmEnabled","section":"Alarms","label":"Glucose alarms","type":"bool","value":"true"}]}"#;
        shared.settings.lock().unwrap().report(serde_json::from_str(sample)?);
        return snapshots(&ui, std::path::Path::new(&dir));
    }
    if !std::env::args().any(|a| a == "--minimized") {
        ui.show()?;
    }
    slint::run_event_loop_until_quit()?;
    Ok(())
}

/// Polls the Windows media session off the UI thread; the window's buttons go back over a channel.
fn pairing_controls(ui: &AppWindow, shared: &server::Shared, ip: std::net::IpAddr, fingerprint: &str) {
    let (weak, token, fp) = (ui.as_weak(), shared.token.clone(), fingerprint.to_string());
    ui.on_copy_code(move || {
        let code = pairing::code(ip, &fp, &token.read().unwrap());
        let ok = arboard::Clipboard::new().and_then(|mut c| c.set_text(code)).is_ok();
        if let Some(ui) = weak.upgrade() {
            ui.set_toast(if ok { "Pairing code copied. Keep it private." } else { "Could not copy to the clipboard." }.into());
        }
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
        let Ok(show) = address.trim().parse::<std::net::IpAddr>() else {
            ui.set_pair_state(3);
            ui.set_pair_status("That isn't an address. It looks like 192.168.1.50 and is shown on the Echo Show's PC page.".into());
            return;
        };
        ui.set_pairing(true);
        ui.set_pair_state(1);
        ui.set_pair_status("Connecting to the Echo Show…".into());
        let (weak, code) = (weak.clone(), pairing::code(ip, &fp, &token.read().unwrap()));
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

/// The Buttons tab: list, reorder, add, edit, delete and try. Every change is saved at once
/// and the Show picks it up on its next refresh.
/// A stored button picture for the UI (decoded here: slint is built without image decoders).
fn picture(hash: Option<&str>) -> Option<slint::Image> {
    let rgba = image::open(buttons::image_path(hash?)?).ok()?.to_rgba8();
    Some(slint::Image::from_rgba8(slint::SharedPixelBuffer::clone_from_slice(rgba.as_raw(), rgba.width(), rgba.height())))
}

fn button_editor(ui: &AppWindow, shared: &server::Shared) {
    let rows: Rc<VecModel<ButtonRow>> = Rc::new(VecModel::default());
    ui.set_buttons(ModelRc::from(rows.clone()));
    ui.set_kinds(ModelRc::new(VecModel::from(Action::KINDS.iter().map(|(_, l)| SharedString::from(*l)).collect::<Vec<_>>())));
    ui.set_placeholders(ModelRc::new(VecModel::from(
        ["C:\\Windows\\System32\\notepad.exe", "https://example.com", "shutdown /a", "ctrl+shift+m"].map(SharedString::from).to_vec(),
    )));
    ui.set_colors(ModelRc::new(VecModel::from(COLORS.iter().map(|c| hex_color(c)).collect::<Vec<_>>())));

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
        match edited(&ui).and_then(|(_, action, _)| buttons::run(&action)) {
            Ok(()) => ui.set_edit_error("".into()),
            Err(e) => ui.set_edit_error(e.into()),
        }
    });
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

    let redraw = {
        let (rows, drawn, store, weak) = (rows.clone(), drawn.clone(), shared.settings.clone(), ui.as_weak());
        Rc::new(move || {
            let fields = store.lock().unwrap().fields.clone();
            let mut sections: Vec<SharedString> = Vec::new();
            for f in &fields {
                if sections.last().is_none_or(|s| s.as_str() != f.section) {
                    sections.push(f.section.as_str().into());
                }
            }
            if let Some(ui) = weak.upgrade() {
                ui.set_show_sections(ModelRc::new(VecModel::from(sections)));
            }
            rows.set_vec(
                fields
                    .iter()
                    .enumerate()
                    .map(|(i, f)| FieldRow {
                        section: f.section.as_str().into(),
                        header: i == 0 || fields[i - 1].section != f.section,
                        label: f.label.as_str().into(),
                        kind: f.kind.as_str().into(),
                        value: f.value.as_str().into(),
                        unit: f.unit.as_str().into(),
                        options: ModelRc::new(VecModel::from(f.options.iter().map(|o| SharedString::from(o.label.as_str())).collect::<Vec<_>>())),
                        option_index: f.options.iter().position(|o| o.value == f.value).map_or(-1, |p| p as i32),
                        changed: false,
                    })
                    .collect::<Vec<_>>(),
            );
            *drawn.borrow_mut() = fields;
        })
    };

    // Records one edit; setting a field back to the Show's value drops it.
    let edit = {
        let (rows, drawn, drafts, weak) = (rows.clone(), drawn.clone(), drafts.clone(), ui.as_weak());
        Rc::new(move |i: usize, value: String| {
            let Some(field) = drawn.borrow().get(i).cloned() else { return };
            let changed = value != field.value;
            if changed {
                drafts.borrow_mut().insert(field.key.clone(), value.clone());
            } else {
                drafts.borrow_mut().remove(&field.key);
            }
            if let Some(mut row) = rows.row_data(i) {
                row.value = value.into();
                row.changed = changed;
                row.option_index = field.options.iter().position(|o| o.value == row.value.as_str()).map_or(-1, |p| p as i32);
                rows.set_row_data(i, row);
            }
            if let Some(ui) = weak.upgrade() {
                ui.set_draft_count(drafts.borrow().len() as i32);
            }
        })
    };
    let e = edit.clone();
    ui.on_field_edited(move |i, value| e(i as usize, value.to_string()));
    let (e, drawn2) = (edit.clone(), drawn.clone());
    ui.on_field_chosen(move |i, choice| {
        let value = drawn2.borrow().get(i as usize).and_then(|f| f.options.get(choice as usize)).map(|o| o.value.clone());
        if let Some(value) = value {
            e(i as usize, value);
        }
    });

    let (weak, drafts2, store) = (ui.as_weak(), drafts.clone(), shared.settings.clone());
    ui.on_apply_show_settings(move || {
        let edits = std::mem::take(&mut *drafts2.borrow_mut());
        store.lock().unwrap().submit(edits);
        if let Some(ui) = weak.upgrade() {
            ui.set_draft_count(0);
            ui.set_show_settings_status("Sending to the Echo Show…".into());
        }
    });
    let (weak, drafts2, r) = (ui.as_weak(), drafts.clone(), redraw.clone());
    ui.on_discard_show_settings(move || {
        drafts2.borrow_mut().clear();
        r();
        if let Some(ui) = weak.upgrade() {
            ui.set_draft_count(0);
        }
    });

    // Redraws when the Show reports something new, unless that would throw away edits in progress.
    let (weak, store) = (ui.as_weak(), shared.settings.clone());
    let mut seen = 0;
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
        let status = match (waiting, outcome.as_deref()) {
            (true, _) => "Sending to the Echo Show…".to_string(),
            (false, Some("")) => "Saved on the Echo Show.".to_string(),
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
fn snapshots(ui: &AppWindow, dir: &std::path::Path) -> Result<(), Box<dyn std::error::Error>> {
    std::fs::create_dir_all(dir)?;
    ui.window().set_size(slint::LogicalSize::new(840.0, 640.0));
    ui.show()?;
    let steps: Vec<(&str, Box<dyn Fn(&AppWindow)>)> = vec![
        ("setup", Box::new(|ui: &AppWindow| {
            ui.set_pair_open(true);
            ui.set_pair_state(3);
            ui.set_pair_status("Couldn't reach the Echo Show at 192.168.1.50. Check the address, that it's on and on the network, and that its wireless debugging is on.".into());
        })),
        ("buttons", Box::new(|ui: &AppWindow| {
            ui.set_pair_open(false);
            ui.set_tab(1);
        })),
        ("button-editor", Box::new(|ui: &AppWindow| {
            ui.invoke_edit_button(0);
        })),
        ("show-settings", Box::new(|ui: &AppWindow| {
            ui.set_editing(false);
            ui.set_tab(0);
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
            let play = (12.0..=23.0).contains(&fx) && (fy - 16.0).abs() <= (23.0 - fx) * 0.6;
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
