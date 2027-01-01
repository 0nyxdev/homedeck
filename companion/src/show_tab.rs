//! The Echo Show's pages: its settings as forms, edited here and collected by the Show.

use crate::{hex_color, server, settings_layout, show_settings, AppMatch, AppWindow, FieldRow, GroupRow, HaDeviceRow, PageRow};
use slint::{ComponentHandle, Model, ModelRc, SharedString, VecModel};
use std::cell::RefCell;
use std::collections::BTreeMap;
use std::rc::Rc;
use std::time::Duration;

/// The clock background that is a picture chosen here.
const PICTURE: &str = "PICTURE";

/// One drawn settings row: the Show's field with the value being edited.
fn field_row(i: usize, f: &show_settings::Field, value: &str, changed: bool) -> FieldRow {
    let (title, note, kind) = match f.key.as_str() {
        "homeEntities" => ("Home panel devices", "Choose which devices appear on this Echo Show.", "ha-devices"),
        _ => {
            let (title, note) = f.title_and_note();
            let kind = if f.numeric() { "number" } else if f.colour() { "colour" } else { f.kind.as_str() };
            (title, note, kind)
        }
    };
    let problem = f.problem(value);
    FieldRow {
        index: i as i32,
        label: title.into(),
        invalid: problem.is_some(),
        note: problem.unwrap_or_else(|| note.into()).into(),
        kind: kind.into(),
        value: value.into(),
        unit: f.unit.as_str().into(),
        options: ModelRc::new(VecModel::from(f.ordered(if f.kind == "order" { value } else { "" }).iter().map(|o| SharedString::from(o.label.as_str())).collect::<Vec<_>>())),
        option_index: f.options.iter().position(|o| o.value == value).map_or(-1, |p| p as i32),
        picture: f.key == "clockBackdrop" && f.options.iter().any(|o| o.value == PICTURE),
        changed,
        child: settings_layout::is_child(&f.key),
        visible: true,
        first: false,
        swatch: show_settings::hex_rgb(value).map_or(slint::Color::from_argb_u8(0, 0, 0, 0), |v| hex_color(&format!("{v:06x}"))),
        days: ModelRc::new(VecModel::from(if f.kind == "days" { (0..7).map(|d| value.as_bytes().get(d) == Some(&b'1')).collect() } else { Vec::new() })),
    }
}

/// What to do for a setting that `parent` keeps from doing anything.
fn needs_note(parent: &show_settings::Field) -> String {
    let title = parent.title_and_note().0;
    match parent.options.iter().find(|o| o.value == "SET_HOURS") {
        _ if parent.kind == "bool" => format!("Only used when \u{201c}{title}\u{201d} is on"),
        Some(hours) => format!("Only used when \u{201c}{title}\u{201d} is \u{201c}{}\u{201d}", hours.label),
        None => format!("Only used with \u{201c}{title}\u{201d}"),
    }
}

/// The Echo Show's settings as the window draws them, and the edits not sent yet.
#[derive(Default)]
struct Form {
    /// Fields as last drawn, so edits can be compared with the Show's value.
    fields: Vec<show_settings::Field>,
    placed: Vec<settings_layout::Placed>,
    drafts: BTreeMap<String, String>,
    /// Edits applied here that the Show has yet to confirm. The form shows them as saved; a refusal makes them drafts again.
    sent: BTreeMap<String, String>,
    query: String,
}

impl Form {
    fn value(&self, i: usize) -> Option<String> {
        let f = self.fields.get(i)?;
        Some(self.drafts.get(&f.key).cloned().unwrap_or(self.saved(i)?))
    }

    /// What undo goes back to: the value on its way to the Show, else the Show's own.
    fn saved(&self, i: usize) -> Option<String> {
        let f = self.fields.get(i)?;
        Some(self.sent.get(&f.key).unwrap_or(&f.value).clone())
    }

    /// Records one edit; setting a field back to its saved value drops it.
    fn edit(&mut self, i: usize, value: String) {
        let (Some(saved), Some(field)) = (self.saved(i), self.fields.get(i)) else { return };
        let key = field.key.clone();
        if value != saved {
            self.drafts.insert(key, value);
        } else {
            self.drafts.remove(&key);
        }
    }

    /// Everything the Show doesn't have yet, sent or not.
    fn unsaved(&self) -> BTreeMap<String, String> {
        let mut all = self.sent.clone();
        all.extend(self.drafts.clone());
        all
    }

    /// Hands the drafts over to be sent.
    fn apply(&mut self) -> BTreeMap<String, String> {
        let edits = std::mem::take(&mut self.drafts);
        self.sent.extend(edits.clone());
        edits
    }

    /// The Show has answered. What it refused is a draft again, so nothing has to be typed twice; anything edited
    /// since wins. What it saved is its value now.
    fn answered(&mut self, refused: bool) {
        for (key, value) in std::mem::take(&mut self.sent) {
            if refused {
                self.drafts.entry(key).or_insert(value);
            } else if let Some(f) = self.fields.iter_mut().find(|f| f.key == key) {
                f.value = value;
            }
        }
        let fields = &self.fields;
        self.drafts.retain(|key, value| fields.iter().any(|f| f.key == *key && f.value != *value));
    }

    fn value_of(&self, key: &str) -> Option<String> {
        self.value(self.fields.iter().position(|f| f.key == key)?)
    }

    /// The groups to draw, for the page being read or the search. A setting that does nothing at the moment is left
    /// off its page, unless it has an unsaved edit; a search still finds it, and says what it needs.
    fn groups(&self) -> Vec<(GroupRow, Vec<FieldRow>)> {
        let searching = !self.query.trim().is_empty();
        let hits = settings_layout::search(&self.query, &self.fields, &self.placed);
        self.placed
            .iter()
            .map(|g| {
                let mut any = false;
                let rows: Vec<FieldRow> = g
                    .fields
                    .iter()
                    .map(|&i| {
                        let f = &self.fields[i];
                        let mut row = field_row(i, f, &self.value(i).unwrap_or_default(), self.drafts.contains_key(&f.key));
                        let needs = settings_layout::idle_because(&f.key, |k| self.value_of(k));
                        row.visible = if searching { hits[i] } else { needs.is_none() || row.changed };
                        if let Some(parent) = needs.and_then(|k| self.fields.iter().find(|f| f.key == k)).filter(|_| !row.invalid) {
                            row.note = needs_note(parent).into();
                        }
                        row.first = row.visible && !any;
                        any |= row.visible;
                        row
                    })
                    .collect();
                let group = GroupRow {
                    page: g.page as i32,
                    title: g.title.into(),
                    hint: g.hint.into(),
                    visible: any,
                    sounds: g.title == settings_layout::SOUNDS,
                    ha: g.title == settings_layout::HOME_ASSISTANT,
                    fields: ModelRc::default(),
                };
                (group, rows)
            })
            .collect()
    }
}

/// The Echo Show's pages: forms built from the fields the Show reports. Edits collect here
/// until Apply, then wait in the server for the Show to collect and acknowledge them.
pub fn show_settings_controls(ui: &AppWindow, shared: &server::Shared) {
    let form: Rc<RefCell<Form>> = Rc::default();
    let groups: Rc<VecModel<GroupRow>> = Rc::default();
    ui.set_show_groups(ModelRc::from(groups.clone()));
    if let Some(page) = settings_layout::PAGES.iter().position(|page| page.name == settings_layout::CONNECTIONS) {
        ui.set_ha_settings_page(page as i32);
    }

    // The sidebar's pages with how many unsaved changes each holds, plus the totals for the save bar.
    let tally = {
        let (form, weak) = (form.clone(), ui.as_weak());
        Rc::new(move || {
            let Some(ui) = weak.upgrade() else { return };
            let form = form.borrow();
            let mut pages: Vec<PageRow> = settings_layout::PAGES
                .iter()
                .map(|p| PageRow { name: p.name.into(), glyph: p.glyph.into(), about: p.about.into(), changes: 0, invalid: 0 })
                .collect();
            for g in &form.placed {
                for f in g.fields.iter().map(|&i| &form.fields[i]) {
                    if let Some(v) = form.drafts.get(&f.key) {
                        pages[g.page].changes += 1;
                        pages[g.page].invalid += f.problem(v).is_some() as i32;
                    }
                }
            }
            ui.set_draft_count(form.drafts.len() as i32);
            ui.set_invalid_count(pages.iter().map(|p| p.invalid).sum());
            ui.set_invalid_page(pages.iter().find(|p| p.invalid > 0).map(|p| p.name.clone()).unwrap_or_default());
            ui.set_show_pages(ModelRc::new(VecModel::from(if form.fields.is_empty() { Vec::new() } else { pages })));
            let found = settings_layout::search(&form.query, &form.fields, &form.placed).iter().filter(|h| **h).count();
            ui.set_match_count(found as i32);
        })
    };

    // Draws every row anew, for new fields or dropped edits. The same settings keep their rows, so the page stays
    // scrolled where it is.
    let redraw = {
        let (form, groups, tally, store) = (form.clone(), groups.clone(), tally.clone(), shared.settings.clone());
        Rc::new(move || {
            let same = {
                let mut form = form.borrow_mut();
                form.fields = store.lock().unwrap().fields.clone();
                let placed = settings_layout::place(&form.fields);
                std::mem::replace(&mut form.placed, placed) == form.placed
            };
            let drawn = form.borrow().groups();
            if same {
                for (n, (group, rows)) in drawn.into_iter().enumerate() {
                    let Some(old) = groups.row_data(n) else { continue };
                    for (r, row) in rows.into_iter().enumerate() {
                        old.fields.set_row_data(r, row);
                    }
                    groups.set_row_data(n, GroupRow { fields: old.fields.clone(), ..group });
                }
                return tally();
            }
            groups.set_vec(drawn.into_iter().map(|(g, rows)| GroupRow { fields: ModelRc::new(VecModel::from(rows)), ..g }).collect::<Vec<_>>());
            tally();
        })
    };

    // Updates the rows and groups that look different now, in place, so what is being typed in keeps its focus.
    let update = {
        let (form, groups, tally) = (form.clone(), groups.clone(), tally.clone());
        Rc::new(move || {
            let drawn = form.borrow().groups();
            for (n, (group, rows)) in drawn.into_iter().enumerate() {
                let Some(old) = groups.row_data(n) else { continue };
                for (r, row) in rows.into_iter().enumerate() {
                    let same = old.fields.row_data(r).is_some_and(|o| {
                        (&o.value, &o.note, o.changed, o.visible, o.first) == (&row.value, &row.note, row.changed, row.visible, row.first)
                    });
                    if !same {
                        old.fields.set_row_data(r, row);
                    }
                }
                if old.visible != group.visible {
                    groups.set_row_data(n, GroupRow { fields: old.fields.clone(), ..group });
                }
            }
            tally();
        })
    };

    let edit = {
        let (form, update, weak) = (form.clone(), update.clone(), ui.as_weak());
        Rc::new(move |i: usize, value: String| {
            form.borrow_mut().edit(i, value);
            if let Some(ui) = weak.upgrade() {
                ui.set_refusal("".into()); // it was about the values before this edit
            }
            update();
        })
    };
    let e = edit.clone();
    ui.on_field_edited(move |i, value| e(i as usize, value.to_string()));
    let (e, f) = (edit.clone(), form.clone());
    ui.on_field_chosen(move |i, choice| {
        let value = f.borrow().fields.get(i as usize).and_then(|f| f.options.get(choice as usize)).map(|o| o.value.clone());
        if let Some(value) = value {
            e(i as usize, value);
        }
    });
    let (weak, f) = (ui.as_weak(), form.clone());
    ui.on_choose_wallpaper(move |i| {
        let Some(ui) = weak.upgrade() else { return };
        let (weak, showing) = (weak.clone(), f.borrow().saved(i as usize).as_deref() == Some(PICTURE));
        let dialog = rfd::FileDialog::new().set_title("Choose a background picture").add_filter("Pictures", &["png", "jpg", "jpeg", "webp", "bmp"]);
        crate::buttons_tab::pick_file(&ui, dialog, move |path| {
            let stored = crate::wallpaper::store(&path);
            crate::on_ui(&weak, move |ui| {
                if stored.is_ok() {
                    ui.invoke_field_edited(i, PICTURE.into());
                }
                ui.set_toast(match stored {
                    Err(e) => e.into(),
                    Ok(()) if showing => "The Echo Show will change its picture in a moment.".into(),
                    Ok(()) => "Select Apply to show it on the Echo Show.".into(),
                });
            });
        });
    });
    let (e, f) = (edit.clone(), form.clone());
    ui.on_field_reset(move |i| {
        let value = f.borrow().saved(i as usize);
        if let Some(value) = value {
            e(i as usize, value);
        }
    });
    let (e, f) = (edit.clone(), form.clone());
    ui.on_field_step(move |i, up| {
        let next = {
            let form = f.borrow();
            form.value(i as usize).and_then(|v| form.fields[i as usize].step(&v, up))
        };
        if let Some(value) = next {
            e(i as usize, value);
        }
    });
    let (e, f) = (edit.clone(), form.clone());
    ui.on_field_day(move |i, day| {
        let value = f.borrow().value(i as usize);
        if let Some(value) = value {
            e(i as usize, show_settings::flip_day(&value, day as usize));
        }
    });
    let (e, f) = (edit.clone(), form.clone());
    ui.on_field_swap(move |i, at| {
        let next = {
            let form = f.borrow();
            form.value(i as usize).and_then(|v| form.fields[i as usize].swapped(&v, at as usize))
        };
        if let Some(value) = next {
            e(i as usize, value);
        }
    });
    let (weak, f, u) = (ui.as_weak(), form.clone(), update.clone());
    ui.on_search_changed(move |text| {
        f.borrow_mut().query = text.to_string();
        u();
        if let Some(ui) = weak.upgrade() {
            let app: Vec<AppMatch> = settings_layout::search_app(&text).into_iter().map(|(page, title)| AppMatch { page: page.into(), title: title.into() }).collect();
            ui.set_app_matches(ModelRc::new(VecModel::from(app)));
        }
    });

    let (f, store) = (form.clone(), shared.settings.clone());
    ui.on_test_alarm(move |kind| store.lock().unwrap().start_test(&kind, &f.borrow().unsaved()));

    let (weak, store) = (ui.as_weak(), shared.settings.clone());
    ui.on_ha_sign_in(move || {
        // The Show signs in at the address it has, so one still being edited here has to be applied first.
        let base = store.lock().unwrap().fields.iter().find(|f| f.key == "haBaseUrl").map(|f| f.value.clone()).unwrap_or_default();
        let said = match crate::ha_sign_in::start(&base, store.clone()) {
            Ok(()) => "Sign in to Home Assistant in your browser.".into(),
            Err(e) => e,
        };
        if let Some(ui) = weak.upgrade() {
            ui.set_toast(said.into());
        }
    });

    let (f, e) = (form.clone(), edit.clone());
    ui.on_ha_device_toggle(move |id| {
        let edit = {
            let form = f.borrow();
            form.fields.iter().position(|field| field.key == "homeEntities").and_then(|i| {
                let mut ids = device_ids(&form.value(i).unwrap_or_default());
                let id = id.to_string();
                if let Some(at) = ids.iter().position(|other| other == &id) {
                    ids.remove(at);
                } else if ids.len() < HOME_TILE_LIMIT {
                    ids.push(id);
                }
                Some((i, ids.join(", ")))
            })
        };
        if let Some((i, value)) = edit {
            e(i, value);
        }
    });
    // The groups as the picker shows them. Typing there updates this, so that it isn't redrawn under the cursor.
    let drawn_groups = Rc::new(RefCell::new(String::new()));
    let (f, e, drawn) = (form.clone(), edit.clone(), drawn_groups.clone());
    ui.on_ha_device_group(move |id, name| {
        let edit = {
            let form = f.borrow();
            form.fields.iter().position(|field| field.key == "homeGroups").map(|i| (i, with_group(&form.value(i).unwrap_or_default(), &id, &name)))
        };
        if let Some((i, value)) = edit {
            *drawn.borrow_mut() = value.clone();
            e(i, value);
        }
    });
    let store = shared.settings.clone();
    ui.on_ha_load_devices(move || store.lock().unwrap().ask_ha_devices());

    let (weak, f, u, store) = (ui.as_weak(), form.clone(), update.clone(), shared.settings.clone());
    ui.on_apply_show_settings(move || {
        let Some(ui) = weak.upgrade() else { return };
        if ui.get_invalid_count() > 0 {
            return;
        }
        let edits = f.borrow_mut().apply();
        store.lock().unwrap().submit(edits);
        u();
        ui.set_refusal("".into());
        ui.set_show_settings_status("Sending to the Echo Show…".into());
    });
    let (weak, f, r) = (ui.as_weak(), form.clone(), redraw.clone());
    ui.on_discard_show_settings(move || {
        f.borrow_mut().drafts.clear();
        if let Some(ui) = weak.upgrade() {
            ui.set_refusal("".into());
        }
        r();
    });

    // Redraws when the Show reports something new, unless that would throw away edits in progress.
    let (weak, store) = (ui.as_weak(), shared.settings.clone());
    let (mut seen, mut announced) = (0, false);
    let mut last_picker = None;
    let timer = slint::Timer::default();
    timer.start(slint::TimerMode::Repeated, Duration::from_millis(500), move || {
        let Some(ui) = weak.upgrade() else { return };
        let (revision, waiting, outcome) = {
            let s = store.lock().unwrap();
            (s.revision, s.waiting(), s.outcome.clone())
        };
        if !waiting && !form.borrow().sent.is_empty() {
            let reason = outcome.as_deref().unwrap_or_default();
            form.borrow_mut().answered(!reason.is_empty());
            update();
            if !reason.is_empty() {
                ui.set_refusal(format!("The Echo Show did not save that: {reason}").into());
            }
        }
        if revision != seen && form.borrow().drafts.is_empty() && !waiting {
            seen = revision;
            redraw();
        }
        if ui.get_ha_picker_open() {
            let selected = device_ids(&form.borrow().value_of("homeEntities").unwrap_or_default());
            let groups = form.borrow().value_of("homeGroups");
            let query = ui.get_ha_device_query().trim().to_lowercase();
            let mut store = store.lock().unwrap();
            store.expire_ha_request();
            let basis = (store.ha_revision, selected, query);
            ui.set_ha_can_group(groups.is_some());
            let groups = groups.unwrap_or_default();
            if last_picker.as_ref() != Some(&basis) || *drawn_groups.borrow() != groups {
                draw_device_picker(&ui, store.ha_devices.as_ref(), &basis.1, &basis.2, &groups);
                *drawn_groups.borrow_mut() = groups;
                last_picker = Some(basis);
            }
        }
        // A save is announced once and then gets out of the way.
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
            (false, _) => String::new(),
        };
        ui.set_show_settings_status(status.into());
    });
    std::mem::forget(timer); // lives for the whole run
}

// The Show accepts up to 24 tiles, across multiple pages.
const HOME_TILE_LIMIT: usize = 24;
const DEVICE_RESULTS: usize = 12;

fn device_ids(value: &str) -> Vec<String> {
    let mut ids = Vec::new();
    for id in value.split(|c: char| c == ',' || c.is_ascii_whitespace()).filter(|s| !s.is_empty()) {
        let id = id.to_owned();
        if !ids.contains(&id) {
            ids.push(id);
        }
    }
    ids
}

/// Groups written as "Office: light.desk, light.ceiling; Bedroom: switch.lamp", as the Show reads them.
fn device_groups(value: &str) -> Vec<(String, Vec<String>)> {
    value.split([';', '\n']).filter_map(|g| g.split_once(':')).map(|(name, ids)| (name.trim().to_owned(), device_ids(ids))).collect()
}

/// `value` with the device moved to the group called `name`, or to none when that is blank.
fn with_group(value: &str, id: &str, name: &str) -> String {
    let name = name.replace([':', ';', '\n'], " ");
    let name = name.trim();
    let mut groups = device_groups(value);
    let mut place = groups.len();
    for (at, (_, ids)) in groups.iter_mut().enumerate() {
        if ids.iter().any(|other| other == id) {
            ids.retain(|other| other != id);
            // A group of its own is renamed where it is, as happens with every letter typed.
            if ids.is_empty() {
                place = place.min(at);
            }
        }
    }
    if !name.is_empty() {
        match groups.iter_mut().find(|(other, ids)| other == name && !ids.is_empty()) {
            Some((_, ids)) => ids.push(id.to_owned()),
            None => groups.insert(place, (name.to_owned(), vec![id.to_owned()])),
        }
    }
    groups.iter().filter(|(_, ids)| !ids.is_empty()).map(|(name, ids)| format!("{name}: {}", ids.join(", "))).collect::<Vec<_>>().join("; ")
}

fn readable_device_name(id: &str) -> String {
    let name = id.rsplit('.').next().unwrap_or_default().replace('_', " ");
    let mut characters = name.chars();
    match characters.next() {
        Some(first) => first.to_uppercase().chain(characters).collect(),
        None => "Unnamed device".into(),
    }
}

fn draw_device_picker(ui: &AppWindow, catalog: Option<&Result<Vec<show_settings::HomeEntity>, String>>, selected: &[String], query: &str, groups: &str) {
    let groups = device_groups(groups);
    let devices = catalog.and_then(|result| result.as_ref().ok()).map(Vec::as_slice).unwrap_or_default();
    let mut name_counts = BTreeMap::new();
    for device in devices {
        *name_counts.entry(device.name.to_lowercase()).or_insert(0) += 1;
    }
    let row = |id: &str, device: Option<&show_settings::HomeEntity>| {
        let name = device.map_or_else(|| readable_device_name(id), |device| {
            let name = &device.name;
            let aliases = name_counts.get(&name.to_lowercase()).copied().unwrap_or(0);
            if aliases > 1 {
                let label = readable_device_name(id);
                if name.to_lowercase() != label.to_lowercase() {
                    return format!("{name} ({label})");
                }
            }
            name.clone()
        });
        let group = groups.iter().find(|(_, ids)| ids.iter().any(|other| other == id)).map_or("", |(name, _)| name.as_str());
        HaDeviceRow { id: id.into(), name: name.into(), group: group.into() }
    };
    ui.set_ha_selected_devices(ModelRc::new(VecModel::from(selected.iter().map(|id| {
        row(id, devices.iter().find(|device| &device.id == id))
    }).collect::<Vec<_>>())));
    let mut matches = devices.iter().filter(|device| {
        !selected.contains(&device.id) && (device.name.to_lowercase().contains(query) || device.id.contains(query))
    });
    let available: Vec<_> = matches.by_ref().take(DEVICE_RESULTS).map(|device| row(&device.id, Some(device))).collect();
    let message = match catalog {
        None => "Loading devices from the Echo Show…",
        Some(Err(error)) => error,
        Some(Ok(devices)) if devices.is_empty() => "Home Assistant returned no supported devices.",
        Some(Ok(_)) if available.is_empty() => "No other devices match.",
        Some(Ok(_)) if matches.next().is_some() => "Showing the first 12 matches. Search by name to find more.",
        Some(Ok(_)) => "",
    };
    ui.set_ha_devices_message(message.into());
    ui.set_ha_available_devices(ModelRc::new(VecModel::from(available)));
    ui.set_ha_can_add_device(selected.len() < HOME_TILE_LIMIT);
}

#[cfg(test)]
mod tests {
    use super::*;

    fn form() -> Form {
        let fields = serde_json::from_str::<show_settings::Report>(include_str!("sample_show.json")).unwrap().fields;
        Form { placed: settings_layout::place(&fields), fields, ..Default::default() }
    }

    fn at(f: &Form, key: &str) -> usize {
        f.fields.iter().position(|x| x.key == key).unwrap()
    }

    fn drafts(f: &Form) -> Vec<(&str, &str)> {
        f.drafts.iter().map(|(k, v)| (k.as_str(), v.as_str())).collect()
    }

    #[test]
    fn devices_move_between_groups() {
        let value = with_group("Office: light.a, light.b; Bedroom: switch.c", "light.b", "Bedroom");
        assert_eq!(value, "Office: light.a; Bedroom: switch.c, light.b");
        assert_eq!(with_group(&value, "light.a", "Of: fice "), "Of  fice: light.a; Bedroom: switch.c, light.b", "renamed in place");
        assert_eq!(with_group(&value, "light.a", " "), "Bedroom: switch.c, light.b");
        assert_eq!(with_group("", "light.a", "Office"), "Office: light.a");
    }

    #[test]
    fn a_refusal_gives_every_edit_back() {
        let mut f = form();
        let (low, high, bold) = (at(&f, "lowMgDl"), at(&f, "highMgDl"), at(&f, "clockBold"));
        f.edit(low, "12.0".into());
        f.edit(bold, "false".into());
        assert_eq!(f.apply().len(), 2);
        assert!(f.drafts.is_empty());
        assert_eq!(f.value(low).as_deref(), Some("12.0"), "shown as saved while it is on its way");
        // Edited while waiting: the newer value wins.
        f.edit(bold, "true".into());
        f.edit(high, "13.0".into());
        f.answered(true);
        assert_eq!(drafts(&f), [("highMgDl", "13.0"), ("lowMgDl", "12.0")], "back to the Show's own value is no edit");
        assert!(f.sent.is_empty());
    }

    #[test]
    fn a_save_leaves_only_what_was_edited_since() {
        let mut f = form();
        let (low, bold) = (at(&f, "lowMgDl"), at(&f, "clockBold"));
        f.edit(low, "4.0".into());
        f.apply();
        // Undo while waiting goes back to the value being sent.
        f.edit(low, "4.2".into());
        f.edit(low, f.saved(low).unwrap());
        assert!(f.drafts.is_empty());
        f.edit(bold, "false".into());
        f.answered(false);
        assert_eq!(f.fields[low].value, "4.0");
        assert_eq!(drafts(&f), [("clockBold", "false")]);
    }

    #[test]
    fn settings_that_do_nothing_are_hidden_until_they_do() {
        let mut f = form();
        let shown = |f: &Form, key: &str| f.groups().iter().flat_map(|(_, rows)| rows).any(|r| r.visible && f.fields[r.index as usize].key == key);
        assert!(shown(&f, "alarmHigh") && shown(&f, "homeEntities"));
        f.edit(at(&f, "alarmEnabled"), "false".into());
        f.edit(at(&f, "homePage"), "false".into());
        assert!(!shown(&f, "alarmHigh") && !shown(&f, "homeEntities"));
        // An edited one stays in sight, or a bad value could block saving from nowhere.
        f.edit(at(&f, "homeEntities"), "x".into());
        assert!(shown(&f, "homeEntities"));
    }
}
