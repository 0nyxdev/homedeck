//! The Configuration tab: the Show's settings as a form, edited here and collected by the Show.

use crate::{hex_color, server, show_settings, AppWindow, FieldRow, SectionRow};
use slint::{ComponentHandle, Model, ModelRc, SharedString, VecModel};
use std::cell::RefCell;
use std::rc::Rc;
use std::time::Duration;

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

/// The Configuration tab: a form built from the fields the Show reports. Edits collect here
/// until Apply, then wait in the server for the Show to collect and acknowledge them.
pub fn show_settings_controls(ui: &AppWindow, shared: &server::Shared) {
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

    let (drafts2, store) = (drafts.clone(), shared.settings.clone());
    ui.on_test_alarm(move |kind| store.lock().unwrap().start_test(&kind, &drafts2.borrow()));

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
