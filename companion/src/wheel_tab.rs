//! The Game wheel page: who is in the group, and the list of games everyone in it can change.

use crate::{games, on_ui, server, wheel, AppWindow, WheelGame, WheelPerson};
use slint::{ComponentHandle, ModelRc, SharedString, VecModel};
use std::rc::Rc;
use std::time::Duration;

pub fn wheel_controls(ui: &AppWindow, shared: &server::Shared) {
    let (games_shown, people_shown) = (Rc::new(VecModel::<WheelGame>::default()), Rc::new(VecModel::<WheelPerson>::default()));
    ui.set_wheel_games(ModelRc::from(games_shown.clone()));
    ui.set_wheel_people(ModelRc::from(people_shown.clone()));

    let refresh = {
        let (weak, wheel) = (ui.as_weak(), shared.wheel.clone());
        let (mut last_games, mut last_people) = (Vec::new(), Vec::new());
        move || {
            let Some(ui) = weak.upgrade() else { return };
            let list: Vec<WheelGame> = wheel.list().into_iter().map(|g| WheelGame {
                detail: match g.steam {
                    _ if games::installed(&g.name, g.steam.unwrap_or(0)).is_some() => "Installed on this PC",
                    None => "Not found on Steam. Select Edit to add a link.",
                    Some(0) => "Not on Steam",
                    Some(_) => "On Steam, not installed on this PC",
                }.into(),
                link: g.steam.map(|s| if s == 0 { "0".into() } else { format!("https://store.steampowered.com/app/{s}") }).unwrap_or_default().into(),
                id: g.id.into(),
                name: g.name.into(),
            }).collect();
            // Only what changed is drawn again, or a field being typed in would lose its place.
            if list != last_games {
                games_shown.set_vec(list.clone());
                last_games = list;
            }
            let me = wheel.me();
            let people: Vec<WheelPerson> = wheel.people().into_iter().filter(|p| p.id != me).map(|p| WheelPerson {
                name: if p.name.is_empty() { if p.online { "No name yet" } else { "Connecting…" }.into() } else { p.name.into() },
                state: if p.here { "Has the wheel open" } else if p.online { "Online" } else { "Offline" }.into(),
                online: p.online,
                here: p.here,
            }).collect();
            if people != last_people {
                people_shown.set_vec(people.clone());
                last_people = people;
            }
            ui.set_wheel_group(wheel.group().is_some());
            let name = SharedString::from(wheel.name());
            if name != ui.get_wheel_name() {
                // Set on the Echo Show, or by the first look here. What is being typed stays unless it was untouched.
                if ui.get_wheel_name_edit() == ui.get_wheel_name() {
                    ui.set_wheel_name_edit(name.clone());
                }
                ui.set_wheel_name(name);
            }
        }
    };
    let refresh = Rc::new(std::cell::RefCell::new(refresh));
    let again = move || refresh.borrow_mut()();
    again();
    let timer = slint::Timer::default();
    timer.start(slint::TimerMode::Repeated, Duration::from_secs(1), {
        let (again, weak) = (again.clone(), ui.as_weak());
        move || {
            if weak.upgrade().is_some_and(|ui| ui.get_tab() == 3 && ui.window().is_visible()) {
                again();
            }
        }
    });
    std::mem::forget(timer); // lives for the whole run

    let toast = {
        let weak = ui.as_weak();
        move |text: &str| {
            if let Some(ui) = weak.upgrade() {
                ui.set_toast(text.into());
            }
        }
    };

    let (wheel, show, say) = (shared.wheel.clone(), again.clone(), toast.clone());
    ui.on_wheel_save_name(move |name| {
        say(if wheel.set_name(&name) { "Name saved." } else { "Type a name first." });
        show();
    });

    let (wheel, show, say) = (shared.wheel.clone(), again.clone(), toast.clone());
    ui.on_wheel_copy_invite(move || {
        let code = wheel.invite();
        let copied = arboard::Clipboard::new().and_then(|mut c| c.set_text(code)).is_ok();
        say(if copied { "Invite code copied. Send it only to friends: it lets them change the list." } else { "Could not copy the invite code." });
        show();
    });

    let (wheel, show, say) = (shared.wheel.clone(), again.clone(), toast.clone());
    ui.on_wheel_join(move |code| {
        let joined = wheel.join(&code);
        say(joined.err().unwrap_or("Joined. The list arrives once a friend's PC answers."));
        show();
        joined.is_ok()
    });

    let (wheel, show) = (shared.wheel.clone(), again.clone());
    ui.on_wheel_leave(move || {
        wheel.say_goodbye();
        let wheel = wheel.clone();
        // Long enough for the others to hear it.
        std::thread::spawn(move || {
            std::thread::sleep(Duration::from_secs(2));
            wheel.forget();
        });
        show();
    });

    let (wheel, show, say) = (shared.wheel.clone(), again.clone(), toast.clone());
    ui.on_wheel_add(move |name| {
        let added = wheel.add([name.to_string()]) > 0;
        if !added {
            say("That game is already on the list.");
        }
        show();
        added
    });

    let (wheel, show) = (shared.wheel.clone(), again.clone());
    ui.on_wheel_remove(move |id| {
        wheel.remove(&id);
        show();
    });

    let (wheel, show, say) = (shared.wheel.clone(), again.clone(), toast);
    ui.on_wheel_update(move |id, name, link| {
        let saved = wheel.update(&id, &name, &link);
        if let Err(why) = saved {
            say(why);
        }
        show();
        saved.is_ok()
    });

    let (wheel, weak) = (shared.wheel.clone(), ui.as_weak());
    ui.on_wheel_import(move || {
        let Some(ui) = weak.upgrade() else { return };
        let dialog = rfd::FileDialog::new().set_title("Choose a wheel file").add_filter("wheelofnames.com wheel", &["wheel"]);
        let (wheel, weak) = (wheel.clone(), weak.clone());
        crate::buttons_tab::pick_file(&ui, dialog, move |path| {
            let names = std::fs::read_to_string(path).ok().and_then(|json| wheel::wheel_file(&json));
            let said = match names.map(|n| wheel.add(n)) {
                None => "That file has no wheel in it.".to_string(),
                Some(0) => "Those games are already on the list.".to_string(),
                Some(n) => format!("Added {n} game{}.", if n == 1 { "" } else { "s" }),
            };
            on_ui(&weak, move |ui| ui.set_toast(said.into()));
        });
    });
}
