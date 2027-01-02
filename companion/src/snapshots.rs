//! `--snapshot DIR`: renders each tab, the button editor and a few states to PNGs, then exits.
//! For the README and visual checks; it runs without the server, beside the real companion.

use crate::{server, show_settings, AppWindow, NightRow, WheelGame, WheelPerson};
use slint::ComponentHandle;
use std::time::Duration;

/// A named state of the window for `--snapshot`: sets it up, then the window is captured.
type SnapshotStep = (&'static str, Box<dyn Fn(&AppWindow)>);

pub fn run(ui: &AppWindow, shared: &server::Shared, dir: &std::path::Path) -> Result<(), Box<dyn std::error::Error>> {
    // Every setting a Show reports, so the pages look as full as they really are.
    let sample = include_str!("sample_show.json");
    let report: show_settings::Report = serde_json::from_str(sample)?;
    let keys: &'static [String] = report.fields.iter().map(|f| f.key.clone()).collect::<Vec<_>>().leak(); // for this one run
    let at = move |key: &str| keys.iter().position(|k| k == key).unwrap_or_default() as i32;
    shared.settings.lock().unwrap().report(report);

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
            ui.set_latest_version("2026.12.99".into());
            ui.set_companion_update(true);
            ui.set_pair_request("".into());
            ui.set_pair_open(false);
            ui.set_tab(1);
        })),
        ("update-prompt", Box::new(|ui: &AppWindow| {
            let notes: Vec<slint::SharedString> = include_str!("../../WHATSNEW.md").lines().filter_map(|l| l.strip_prefix("- ")).map(Into::into).collect();
            ui.set_companion_notes(slint::ModelRc::new(slint::VecModel::from(notes)));
            ui.set_update_prompt("companion".into());
        })),
        ("button-editor", Box::new(|ui: &AppWindow| {
            ui.set_update_prompt("".into());
            ui.set_companion_update(false);
            ui.invoke_edit_button(0);
        })),
        ("button-new", Box::new(|ui: &AppWindow| {
            ui.invoke_add_button();
            ui.set_edit_label("Mute mic".into());
            ui.set_edit_kind(3);
            ui.set_edit_value("ctrl+shift+m".into());
            ui.set_edit_color(slint::Color::from_rgb_u8(0x40, 0xc8, 0xb0));
            ui.set_edit_half(true);
        })),
        ("button-colour", Box::new(|ui: &AppWindow| ui.invoke_show_wheel())),
        ("show-overview", Box::new(|ui: &AppWindow| {
            ui.set_editing(false);
            ui.set_tab(0);
            ui.set_show_connected(true);
            ui.set_st_known(true);
            ui.set_st_glucose("5.2 mmol/L →".into());
            ui.set_st_level("ok".into());
            ui.set_st_alarms("Alarms on".into());
            ui.set_st_screen("Screen 40% · room 12 lux".into());
        })),
        ("show-glucose-off", Box::new(|ui: &AppWindow| {
            ui.set_st_glucose("".into());
            ui.set_st_level("stale".into());
            ui.set_st_alarms("Glucose off".into());
        })),
        ("show-status-muted", Box::new(|ui: &AppWindow| {
            ui.set_st_muted(true);
            ui.set_st_mute("Muted until 07:00".into());
            ui.set_st_alarms("Alarms paused · urgent low still sounds".into());
            ui.set_st_glucose("3.6 mmol/L ↓".into());
            ui.set_st_level("low".into());
        })),
        ("show-screen", Box::new(|ui: &AppWindow| ui.set_page(0))),
        ("show-screen-edited", Box::new(move |ui: &AppWindow| {
            ui.invoke_field_step(at("dayBrightnessPercent"), false);
            ui.invoke_field_edited(at("nightBrightness"), "5x".into());
            ui.invoke_field_edited(at("clockColorRgb"), "FF9F0A".into());
        })),
        ("show-quiet-hours", Box::new(move |ui: &AppWindow| {
            ui.invoke_field_reset(at("nightBrightness"));
            ui.set_page(1);
        })),
        ("show-quiet-hours-weekend", Box::new(move |ui: &AppWindow| ui.invoke_field_edited(at("quietWeekendSeparate"), "true".into()))),
        ("show-clock", Box::new(|ui: &AppWindow| ui.set_page(2))),
        ("show-glucose", Box::new(|ui: &AppWindow| {
            ui.invoke_discard_show_settings();
            ui.set_page(3);
        })),
        ("show-refused", Box::new(move |ui: &AppWindow| {
            ui.invoke_field_edited(at("lowMgDl"), "12.0".into());
            ui.set_refusal("The Echo Show did not save that: Need urgent low < low < high".into());
        })),
        ("show-out-of-range", Box::new(move |ui: &AppWindow| {
            ui.invoke_discard_show_settings();
            ui.invoke_field_edited(at("pollIntervalSeconds"), "10".into());
        })),
        ("show-alarms", Box::new(|ui: &AppWindow| {
            ui.invoke_discard_show_settings();
            ui.set_page(4);
        })),
        ("show-pages", Box::new(|ui: &AppWindow| ui.set_page(5))),
        ("show-connections", Box::new(|ui: &AppWindow| {
            ui.set_st_ha("Not signed in".into());
            ui.set_page(6);
        })),
        ("show-connections-devices", Box::new(|ui: &AppWindow| ui.set_ha_picker_open(true))),
        ("search", Box::new(|ui: &AppWindow| {
            ui.set_search("weekend".into());
            ui.invoke_search_changed("weekend".into());
        })),
        ("search-everywhere", Box::new(|ui: &AppWindow| {
            ui.set_search("music".into());
            ui.invoke_search_changed("music".into());
        })),
        ("search-nothing", Box::new(|ui: &AppWindow| {
            ui.set_search("toaster".into());
            ui.invoke_search_changed("toaster".into());
        })),
        ("wheel", Box::new(|ui: &AppWindow| {
            ui.invoke_clear_search();
            let person = |name: &str, state: &str, online, here| WheelPerson { name: name.into(), state: state.into(), online, here };
            ui.set_wheel_people(slint::ModelRc::new(slint::VecModel::from(vec![person("Alex", "Has the wheel open", true, true), person("Sam", "Online", true, false)])));
            let game = |name: &str, detail: &str| WheelGame { id: name.into(), name: name.into(), detail: detail.into(), link: "".into() };
            ui.set_wheel_games(slint::ModelRc::new(slint::VecModel::from(vec![game("Broforce", "Installed on this PC"), game("Gang Beasts", "On Steam, not installed on this PC"), game("Monaco", "Installed on this PC")])));
            ui.set_wheel_group(true);
            ui.set_wheel_name("Jo".into());
            ui.set_wheel_name_edit("Jo".into());
            ui.set_wheel_editing("Gang Beasts".into());
            ui.set_tab(3);
        })),
        ("wheel-night", Box::new(|ui: &AppWindow| {
            ui.set_night(NightRow { when: "Friday 8 January, 20:00".into(), said: "It's on! Everyone's in.".into(), on: true, r#in: true, out: false });
        })),
        ("settings", Box::new(|ui: &AppWindow| {
            ui.set_tab(2);
        })),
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
