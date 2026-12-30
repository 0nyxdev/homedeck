//! Pairing: the code, the PC's address to type on the Show, pairing over wireless debugging, and the
//! Allow prompt when a Show asks to pair.

use crate::dial::Welcome;
use crate::{on_ui, pairing, server, tray::bring_forward, updater, AppWindow};
use pairing::Pairing;
use slint::ComponentHandle;
use std::time::Duration;

/// Pairing: copy the code, make a new one, or pair over the Show's wireless debugging.
pub fn pairing_controls(ui: &AppWindow, shared: &server::Shared, ip: std::net::IpAddr, fingerprint: &str) {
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
    let dialer = shared.dialer.clone();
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
        let dialer = dialer.clone();
        std::thread::spawn(move || {
            // A Show on its Connect a PC page asks this PC by itself once it can be reached.
            if dialer.get().and_then(|d| d.reach(show)) == Some(Welcome::Pairing) {
                return on_ui(&weak, |ui| {
                    ui.set_pairing(false);
                    ui.set_pair_status("Found it. Select Allow when this PC asks.".into());
                });
            }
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

    // An Echo Show asking to pair: show the Allow prompt in front of everything.
    let pair = shared.pair.clone();
    let shown = std::rc::Rc::new(std::cell::RefCell::new(String::new()));
    ui.on_pair_answer({
        let (pair, weak, shown) = (pair.clone(), ui.as_weak(), shown.clone());
        move |allow| {
            // Only the request on screen: another may have taken its place since the prompt was drawn.
            let mut pair = pair.lock().unwrap();
            let asked = pair.as_mut().filter(|r| r.id == *shown.borrow());
            let answered = asked.is_some();
            if let Some(req) = asked {
                req.state = if allow { server::PairState::Allowed } else { server::PairState::Denied };
            }
            if let Some(ui) = weak.upgrade() {
                ui.set_pair_request("".into());
                if allow && answered {
                    ui.set_toast("Allowed. The Echo Show connects in a few seconds.".into());
                }
            }
        }
    });
    let weak = ui.as_weak();
    let prompt = slint::Timer::default();
    prompt.start(slint::TimerMode::Repeated, Duration::from_millis(500), move || {
        let Some(ui) = weak.upgrade() else { return };
        let waiting = pair.lock().unwrap().clone().filter(|r| r.state == server::PairState::Waiting && !r.expired());
        match waiting {
            Some(r) if r.id != *shown.borrow() => {
                *shown.borrow_mut() = r.id.clone();
                ui.set_pair_request(match r.ip {
                    Some(ip) => format!("{} at {ip}", r.device),
                    None => r.device.clone(),
                }.into());
                bring_forward(&ui);
            }
            None if !shown.borrow().is_empty() => {
                shown.borrow_mut().clear();
                ui.set_pair_request("".into());
            }
            _ => {}
        }
    });
    std::mem::forget(prompt); // lives for the whole run
}
