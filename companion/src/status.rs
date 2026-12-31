//! Keeps the window's Echo Show card, the tray icon and tooltip, and the tray menu in step with what the Show reports.

use crate::{pairing, server, tray, tray_status, AppWindow, TrayMenu};
use slint::ComponentHandle;
use std::time::Duration;
use tray_icon::{Icon, TrayIcon};

/// Every 2 s; the Show checks in every few seconds while it is paired.
pub fn follow(ui: &AppWindow, menu: &TrayMenu, handle: TrayIcon, shared: &server::Shared) {
    let weak = ui.as_weak();
    let (seen, show_ip, settings) = (shared.last_seen.clone(), shared.show_ip.clone(), shared.settings.clone());
    let dialer = shared.dialer.clone();
    let status = slint::Timer::default();
    let mut tooltip = String::new();
    let mut icon_shown = (String::new(), String::new());
    let menu = menu.as_weak();
    status.start(slint::TimerMode::Repeated, Duration::from_secs(2), move || {
        let Some(ui) = weak.upgrade() else { return };
        let connected = seen.lock().unwrap().is_some_and(|t| t.elapsed() < Duration::from_secs(30));
        ui.set_show_connected(connected);
        if ui.window().is_visible() {
            ui.set_pc_screen_driver(crate::screen::has_driver()); // installed meanwhile, or back from Remote Desktop
        }
        if let Some(d) = dialer.get() {
            d.looking.store(ui.get_pair_open(), std::sync::atomic::Ordering::Relaxed);
        }
        let (st, asked) = {
            let s = settings.lock().unwrap();
            (s.status.clone().filter(|_| connected), s.mute())
        };
        ui.set_st_known(st.is_some());
        let reading = st.as_ref().filter(|s| ui.get_tray_glucose() && !s.glucose.is_empty()).map(|s| (s.glucose.clone(), s.level.clone()));
        if let Some(s) = &st {
            ui.set_st_glucose(if s.glucose.is_empty() { "".into() } else { format!("{} {} {}", s.glucose, s.unit, s.trend).trim().into() });
            ui.set_st_level(s.level.clone().into());
            ui.set_st_alarms(s.alarms.clone().into());
            ui.set_st_mute(s.mute.clone().into());
            ui.set_st_ha(s.ha.clone().into());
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
            let icon = icon.map(|i| Icon::from_rgba(i.into_raw(), 32, 32).expect("valid icon")).unwrap_or_else(tray::tray_icon_image);
            let _ = handle.set_icon(Some(icon));
            icon_shown = shown;
        }
        if let Some(ip) = *show_ip.lock().unwrap() {
            ui.set_show_ip(ip.to_string().into());
        }
        // DHCP can move this PC too; the server listens everywhere, so only the shown address needs following.
        if let Ok(ip) = local_ip_address::local_ip() {
            ui.set_address(format!("{ip}:{}", pairing::port()).into());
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
            let _ = handle.set_tooltip(Some(&text));
            tooltip = text;
        }
        if let Some(m) = menu.upgrade() {
            m.set_connected(connected);
            m.set_glucose(ui.get_st_glucose());
            m.set_level(ui.get_st_level());
            m.set_muted(connected && ui.get_st_muted());
            m.set_detail(if ui.get_st_muted() { format!("{} · {}", ui.get_st_mute(), ui.get_st_alarms()).into() } else { ui.get_st_alarms() });
            m.set_autostart(ui.get_autostart());
        }
    });
    std::mem::forget(status); // lives for the whole run
}
