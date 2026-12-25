//! `--snapshot DIR`: renders each tab, the button editor and a few states to PNGs, then exits.
//! For the README and visual checks; it runs without the server, beside the real companion.

use crate::{server, AppWindow};
use slint::ComponentHandle;
use std::time::Duration;

/// A named state of the window for `--snapshot`: sets it up, then the window is captured.
type SnapshotStep = (&'static str, Box<dyn Fn(&AppWindow)>);

pub fn run(ui: &AppWindow, shared: &server::Shared, dir: &std::path::Path) -> Result<(), Box<dyn std::error::Error>> {
    // A sample of what the Show reports, so the Configuration tab has something to draw.
    let sample = r#"{"fields":[
        {"key":"themeMode","section":"Display","label":"Theme","type":"choice","value":"AUTO","options":[{"value":"AUTO","label":"Auto (quiet hours)"},{"value":"DAY","label":"Always day"}]},
        {"key":"dayBrightnessPercent","section":"Display","label":"Day brightness","type":"number","value":"100","unit":"%"},
        {"key":"quietDays","section":"Display","label":"Quiet hours on","type":"days","value":"1111100"},
        {"key":"clock24h","section":"Display","label":"24-hour clock","type":"bool","value":"true"},
        {"key":"inactivityDimMinutes","section":"Display","label":"Dim when idle after (0 = off)","type":"number","value":"5","unit":"min"},
        {"key":"clockColorRgb","section":"Display","label":"Clock colour (hex RRGGBB, blank = theme)","type":"text","value":""},
        {"key":"clockShowGlucose","section":"Display","label":"Glucose on clock","type":"bool","value":"true"},
        {"key":"lowMgDl","section":"Glucose","label":"Low","type":"text","value":"3.9","unit":"mmol/L"},
        {"key":"alarmEnabled","section":"Alarms","label":"Glucose alarms","type":"bool","value":"true"},
        {"key":"alarmVolumePercent","section":"Alarms","label":"Alarm volume","type":"number","value":"100","unit":"%"},        {"key":"alarmSoundURGENT_LOW","section":"Alarms","label":"Urgent low sound","type":"choice","value":"","options":[{"value":"","label":"HomeDeck beep"},{"value":"Libre high.mp3","label":"Libre high"},{"value":"Libre low.mp3","label":"Libre low"},{"value":"Libre signal loss.mp3","label":"Libre signal loss"}]},
        {"key":"alarmSoundLOW","section":"Alarms","label":"Low sound","type":"choice","value":"Libre low.mp3","options":[{"value":"","label":"HomeDeck beep"},{"value":"Libre high.mp3","label":"Libre high"},{"value":"Libre low.mp3","label":"Libre low"},{"value":"Libre signal loss.mp3","label":"Libre signal loss"}]},
        {"key":"alarmSoundHIGH","section":"Alarms","label":"High sound","type":"choice","value":"Libre high.mp3","options":[{"value":"","label":"HomeDeck beep"},{"value":"Libre high.mp3","label":"Libre high"},{"value":"Libre low.mp3","label":"Libre low"},{"value":"Libre signal loss.mp3","label":"Libre signal loss"}]},
        {"key":"alarmSoundSTALE","section":"Alarms","label":"No data sound","type":"choice","value":"Libre signal loss.mp3","options":[{"value":"","label":"HomeDeck beep"},{"value":"Libre high.mp3","label":"Libre high"},{"value":"Libre low.mp3","label":"Libre low"},{"value":"Libre signal loss.mp3","label":"Libre signal loss"}]}]}"#;
    shared.settings.lock().unwrap().report(serde_json::from_str(sample)?);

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
        ("button-editor", Box::new(|ui: &AppWindow| {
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
        ("show-settings-alarms", Box::new(|ui: &AppWindow| {
            ui.set_search("".into());
            ui.invoke_search_changed("".into());
            ui.set_section(2);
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
