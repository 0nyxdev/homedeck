//! The Buttons tab: the custom buttons the Show displays, edited and tried here.

use crate::buttons::{self, Action, Button, COLORS};
use crate::{hex_color, keys, server, AppWindow, ButtonRow};
use slint::{ComponentHandle, ModelRc, SharedString, VecModel};
use std::cell::RefCell;
use std::rc::Rc;

/// A stored button picture for the UI (decoded here: slint is built without image decoders).
fn picture(hash: Option<&str>) -> Option<slint::Image> {
    let rgba = image::open(buttons::image_path(hash?)?).ok()?.to_rgba8();
    Some(slint::Image::from_rgba8(slint::SharedPixelBuffer::clone_from_slice(rgba.as_raw(), rgba.width(), rgba.height())))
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
