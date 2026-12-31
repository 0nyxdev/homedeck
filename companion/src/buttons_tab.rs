//! The Buttons tab: the custom buttons the Show displays, edited and tried here.

use crate::action::{self, Action};
use crate::buttons::{self, Button, COLORS};
use crate::{color_hex, hex_color, on_ui, server, AppWindow, ButtonRow, TileRect};
use slint::{ComponentHandle, ModelRc, SharedString, VecModel};
use std::path::PathBuf;
use std::rc::Rc;
use std::sync::atomic::{AtomicBool, Ordering};
use std::sync::{Arc, Mutex};

/// A stored button picture for the UI (decoded here: slint is built without image decoders).
fn picture(hash: Option<&str>) -> Option<slint::Image> {
    let rgba = image::open(buttons::image_path(hash?)?).ok()?.to_rgba8();
    Some(slint::Image::from_rgba8(slint::SharedPixelBuffer::clone_from_slice(rgba.as_raw(), rgba.width(), rgba.height())))
}

/// Hue around, saturation outwards; antialiased at the rim.
fn color_wheel(size: u32) -> slint::Image {
    let mut pixels = slint::SharedPixelBuffer::<slint::Rgba8Pixel>::new(size, size);
    let r = size as f32 / 2.0;
    for (i, px) in pixels.make_mut_slice().iter_mut().enumerate() {
        let (x, y) = ((i as u32 % size) as f32 + 0.5 - r, (i as u32 / size) as f32 + 0.5 - r);
        let d = x.hypot(y);
        let c = slint::Color::from_hsva(y.atan2(x).to_degrees().rem_euclid(360.0), (d / r).min(1.0), 1.0, 1.0);
        *px = slint::Rgba8Pixel { r: c.red(), g: c.green(), b: c.blue(), a: ((r - d).clamp(0.0, 1.0) * 255.0) as u8 };
    }
    slint::Image::from_rgba8(pixels)
}

/// Asks for a file, then runs `then` with it. Both off the UI thread: Windows can take seconds to open the
/// picker (network drives, shell extensions) and the window froze meanwhile. The window owns the picker, so
/// it opens in front and the editor can't change underneath it.
pub fn pick_file(ui: &AppWindow, dialog: rfd::FileDialog, then: impl FnOnce(PathBuf) + Send + 'static) {
    static OPEN: AtomicBool = AtomicBool::new(false);
    if OPEN.swap(true, Ordering::Relaxed) {
        return; // a second click while the first picker is still opening
    }
    let dialog = dialog.set_parent(&ui.window().window_handle());
    std::thread::spawn(move || {
        let path = dialog.pick_file();
        OPEN.store(false, Ordering::Relaxed);
        if let Some(path) = path {
            then(path);
        }
    });
}

/// The Buttons tab: list, reorder, add, edit, delete and try. Every change is saved at once
/// and the Show picks it up on its next refresh.
pub fn button_editor(ui: &AppWindow, shared: &server::Shared) {
    let rows: Rc<VecModel<ButtonRow>> = Rc::new(VecModel::default());
    ui.set_buttons(ModelRc::from(rows.clone()));
    ui.set_kinds(ModelRc::new(VecModel::from(Action::KINDS.iter().map(|(_, l)| SharedString::from(*l)).collect::<Vec<_>>())));
    ui.set_placeholders(ModelRc::new(VecModel::from(
        ["C:\\Windows\\System32\\notepad.exe", "https://example.com", "shutdown /a", "ctrl+shift+m"].map(SharedString::from).to_vec(),
    )));
    ui.set_colors(ModelRc::new(VecModel::from(COLORS.iter().map(|c| hex_color(c)).collect::<Vec<_>>())));
    ui.set_captions(ModelRc::new(VecModel::from(Action::KINDS.iter().map(|(k, _)| SharedString::from(Action::kind_caption(k))).collect::<Vec<_>>())));
    ui.on_record_key(|key, ctrl, alt, shift, win| chord(&key, ctrl, alt, shift, win).unwrap_or_default().into());
    let weak = ui.as_weak();
    ui.on_browse_target(move || {
        let Some(ui) = weak.upgrade() else { return };
        let weak = weak.clone();
        pick_file(&ui, rfd::FileDialog::new().set_title("Choose what the button opens"), move |path| {
            on_ui(&weak, move |ui| ui.set_edit_value(path.display().to_string().into()));
        });
    });

    ui.set_wheel(color_wheel(320));

    // Tile positions in the preview. `editing` is the tile whose width is `half` for now: -1 the new one, -2 none.
    let store = shared.buttons.clone();
    let tiles = Rc::new(move |cols: i32, editing: i32, half: bool| {
        let mut halves: Vec<bool> = store.read().unwrap().iter().map(|b| b.half).collect();
        halves.push(false);
        let at = if editing == -1 { halves.len() - 1 } else { editing as usize };
        if let Some(h) = halves.get_mut(at) {
            *h = half;
        }
        buttons::layout(&halves, cols as usize, if cols == 2 { 580.0 } else { 896.0 })
    });
    let t = tiles.clone();
    ui.on_place(move |i, cols, editing, half, _| {
        let (x, y, w, h) = t(cols, editing, half).get(i as usize).copied().unwrap_or_default();
        TileRect { x, y, w, h }
    });
    ui.on_slot_at(move |x, y, cols, editing, half| {
        let tiles = tiles(cols, editing, half);
        let far = |t: &(f32, f32, f32, f32)| (x - x.clamp(t.0, t.0 + t.2)).hypot(y - y.clamp(t.1, t.1 + t.3));
        // The last tile is "Add button", not a slot.
        (0..tiles.len() - 1).min_by(|a, b| far(&tiles[*a]).total_cmp(&far(&tiles[*b]))).unwrap_or(0) as i32
    });

    let refresh = {
        let (rows, store, weak) = (rows.clone(), shared.buttons.clone(), ui.as_weak());
        move || {
            if let Some(ui) = weak.upgrade() {
                ui.set_layout_rev(ui.get_layout_rev() + 1);
            }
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
                        half: b.half,
                    })
                    .collect::<Vec<_>>(),
            );
        }
    };
    refresh();
    let refresh = Rc::new(refresh);
    let r = refresh.clone();
    ui.on_reload_buttons(move || r());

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
    let editing_picture: Arc<Mutex<Option<String>>> = Arc::default();
    let show_picture = |ui: &AppWindow, hash: Option<&str>| {
        ui.set_edit_has_picture(hash.is_some());
        ui.set_edit_picture(picture(hash).unwrap_or_default());
    };

    let (weak, pic) = (ui.as_weak(), editing_picture.clone());
    ui.on_choose_picture(move || {
        let Some(ui) = weak.upgrade() else { return };
        let (weak, pic, index) = (weak.clone(), pic.clone(), ui.get_edit_index());
        let dialog = rfd::FileDialog::new().add_filter("Pictures", &["png", "jpg", "jpeg", "bmp", "ico"]);
        pick_file(&ui, dialog, move |path| {
            let stored = buttons::store_image(&path);
            on_ui(&weak, move |ui| {
                if !ui.get_editing() || ui.get_edit_index() != index {
                    return; // a big picture takes a moment; the editor has moved on
                }
                match stored {
                    Ok(hash) => {
                        show_picture(&ui, Some(&hash));
                        *pic.lock().unwrap() = Some(hash);
                    }
                    Err(e) => ui.set_edit_error(e.into()),
                }
            });
        });
    });
    let (weak, pic) = (ui.as_weak(), editing_picture.clone());
    ui.on_clear_picture(move || {
        let Some(ui) = weak.upgrade() else { return };
        show_picture(&ui, None);
        *pic.lock().unwrap() = None;
    });

    let (weak, pic) = (ui.as_weak(), editing_picture.clone());
    ui.on_add_button(move || {
        let Some(ui) = weak.upgrade() else { return };
        *pic.lock().unwrap() = None;
        show_picture(&ui, None);
        ui.set_edit_index(-1);
        ui.set_edit_label("".into());
        ui.set_edit_kind(0);
        ui.set_edit_value("".into());
        ui.set_edit_color(hex_color(COLORS[0]));
        ui.set_edit_half(false);
        ui.set_edit_error("".into());
        ui.set_confirm_delete(false);
        ui.set_editing(true);
    });

    let (weak, store, pic) = (ui.as_weak(), shared.buttons.clone(), editing_picture.clone());
    ui.on_edit_button(move |i| {
        let (Some(ui), Some(b)) = (weak.upgrade(), store.read().unwrap().get(i as usize).cloned()) else { return };
        show_picture(&ui, b.image.as_deref());
        *pic.lock().unwrap() = b.image.clone();
        ui.set_edit_index(i);
        ui.set_edit_label(b.label.into());
        ui.set_edit_kind(Action::KINDS.iter().position(|(k, _)| *k == b.action.kind()).unwrap_or(0) as i32);
        ui.set_edit_value(b.action.value().into());
        ui.set_edit_color(hex_color(&b.color));
        ui.set_edit_half(b.half);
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
        Ok((label, action, color_hex(ui.get_edit_color())))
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
                let button = Button { id, label, color, action, image: pic.lock().unwrap().clone(), half: ui.get_edit_half() };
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
        match edited(&ui).and_then(|(label, action, _)| action::run(&action).map(|()| label)) {
            Ok(label) => {
                ui.set_edit_error("".into());
                ui.set_toast(format!("Ran \u{201c}{label}\u{201d} on this PC.").into());
            }
            Err(e) => ui.set_edit_error(e.into()),
        }
    });
}

/// A key press caught by the shortcut recorder as a chord `keys::parse` reads, or None while only
/// modifiers are down. `key` is the window's key text: a character, or a Slint special-key code.
fn chord(key: &str, ctrl: bool, alt: bool, shift: bool, win: bool) -> Option<String> {
    use slint::platform::Key;
    let special = |k: Key| key == slint::SharedString::from(k).as_str();
    let named = [
        (Key::Return, "enter"), (Key::Escape, "esc"), (Key::Tab, "tab"), (Key::Space, "space"),
        (Key::Backspace, "backspace"), (Key::Delete, "delete"), (Key::Insert, "insert"), (Key::Home, "home"),
        (Key::End, "end"), (Key::PageUp, "pageup"), (Key::PageDown, "pagedown"), (Key::LeftArrow, "left"),
        (Key::RightArrow, "right"), (Key::UpArrow, "up"), (Key::DownArrow, "down"),
    ];
    let functions = [Key::F1, Key::F2, Key::F3, Key::F4, Key::F5, Key::F6, Key::F7, Key::F8, Key::F9, Key::F10,
        Key::F11, Key::F12, Key::F13, Key::F14, Key::F15, Key::F16, Key::F17, Key::F18, Key::F19, Key::F20,
        Key::F21, Key::F22, Key::F23, Key::F24];
    let name = if let Some((_, n)) = named.iter().find(|(k, _)| special(*k)) {
        n.to_string()
    } else if let Some(i) = functions.iter().position(|k| special(*k)) {
        format!("f{}", i + 1)
    } else {
        let c = key.chars().next()?;
        match c {
            // Shift turns digits into symbols (US layout); the recorder wants the key, not the symbol.
            _ if ")!@#$%^&*(".contains(c) => (b'0' + ")!@#$%^&*(".find(c)? as u8) as char,
            _ if c.is_ascii_alphanumeric() => c.to_ascii_lowercase(),
            _ => return None,
        }
        .to_string()
    };
    let mods = [(ctrl, "ctrl"), (alt, "alt"), (shift, "shift"), (win, "win")];
    let mut parts: Vec<&str> = mods.iter().filter(|(on, _)| *on).map(|(_, m)| *m).collect();
    parts.push(&name);
    Some(parts.join("+"))
}

#[cfg(test)]
mod tests {
    use super::chord;
    use crate::keys::parse;

    #[test]
    fn records_chords_that_parse() {
        let f4 = slint::SharedString::from(slint::platform::Key::F4);
        let left = slint::SharedString::from(slint::platform::Key::LeftArrow);
        let shift = slint::SharedString::from(slint::platform::Key::Shift);
        for (got, want) in [
            (chord("M", true, false, true, false), "ctrl+shift+m"),
            (chord(&f4, false, true, false, false), "alt+f4"),
            (chord(&left, false, false, false, true), "win+left"),
            (chord("!", true, false, true, false), "ctrl+shift+1"),
        ] {
            assert_eq!(got.as_deref(), Some(want));
            assert!(parse(want).is_ok());
        }
        assert_eq!(chord(&shift, false, false, true, false), None, "a lone modifier waits for the key");
        let ctrl = slint::SharedString::from(slint::platform::Key::Control);
        assert_eq!(chord(&ctrl, true, false, false, false), None);
    }
}
