//! Where each Echo Show setting goes in the window: pages in the sidebar, titled groups on a page. The grouping
//! follows the Show's own settings screen. A setting this list doesn't know still appears, under "More" on the page
//! nearest its section, so a newer Show never has a setting that can't be found here.

use crate::show_settings::Field;

pub struct Page {
    pub name: &'static str,
    /// Segoe Fluent Icons.
    pub glyph: &'static str,
    pub about: &'static str,
    groups: &'static [Group],
}

struct Group {
    title: &'static str,
    hint: &'static str,
    keys: &'static [&'static str],
}

const fn group(title: &'static str, hint: &'static str, keys: &'static [&'static str]) -> Group {
    Group { title, hint, keys }
}

pub const PAGES: &[Page] = &[
    Page { name: "Screen", glyph: "\u{E706}", about: "Theme, brightness, and when the screen dims or turns off", groups: &[
        group("Appearance", "", &["themeMode", "nightStyle", "animationsEnabled"]),
        group("Brightness", "", &["dayBrightnessPercent", "nightBrightness"]),
        group("Camera cover", "The night look and brightness, at any hour. Alarms keep their own brightness.", &["cameraCoverDims"]),
        group("When someone is here", "The camera looks for a person. Pictures are never saved or sent.", &["presenceBright", "presenceHoldMinutes"]),
        group("When idle", "", &["inactivityDimMinutes", "screenTimeoutMinutes"]),
        group("Room light", "Uses the light sensor above the Echo Show's screen.",
            &["ambientDim", "litRoomOverridesNight", "darkScreenOff", "darkScreenOffMinutes", "darkLux", "fullLux"]),
    ] },
    Page { name: "Quiet hours", glyph: "\u{E708}", about: "When the screen dims or turns off for the night", groups: &[
        group("Schedule", "Days are the nights quiet hours start on, so Friday covers early Saturday.",
            &["nightDimStartHour", "nightDimEndHour", "quietDays", "quietWeekendSeparate", "quietWeekendStartHour", "quietWeekendEndHour"]),
        group("During quiet hours", "", &["blankDuringQuietHours"]),
        group("Off hours", "The screen is completely off. The top button wakes it for a minute, and a lit room keeps it on.",
            &["offHours", "offStartHour", "offEndHour"]),
    ] },
    Page { name: "Clock", glyph: "\u{E823}", about: "How the clock looks and what it shows", groups: &[
        group("Time", "", &["clock24h", "clockShowSeconds", "clockLeadingZero"]),
        group("Style", "", &["clockStyle", "clockFont", "clockBold", "clockColorRgb"]),
        group("Seasons", "Snow, petals, rain or leaves that pile up, by day. Tapping the clock shows a button for it too.", &["clockSeasonOn", "clockSeason"]),
        group("Background", "A pattern or your own picture, behind the pages you choose.",
            &["clockBackdrop", "backgroundCLOCK", "backgroundPC", "backgroundHOME", "backgroundGLUCOSE", "backgroundGAMES", "backgroundWHEEL", "backgroundQUICK"]),
        group("Shown with the clock", "", &["clockShowGlucose", "clockMediaControls", "clockWeather", "haWeatherEntity", "calendars"]),
    ] },
    Page { name: "Glucose", glyph: "\u{E95E}", about: "Readings, units, and the levels that count as low or high", groups: &[
        group("Readings", "The LibreLinkUp login is entered on the Echo Show itself.", &["glucoseEnabled", "lluPatientId"]),
        group("Levels", "", &["units", "urgentLowMgDl", "lowMgDl", "highMgDl"]),
        group("Advanced", "", &["staleMinutes", "hysteresisMgDl", "pollIntervalSeconds", "historyRetentionDays"]),
    ] },
    Page { name: "Alarms", glyph: "\u{EA8F}", about: "When glucose alarms sound, and how", groups: &[
        group("Glucose alarms", "Whatever is off here, urgent low still sounds.", &["alarmEnabled", "alarmHigh", "alarmNoData"]),
        group("When alarms sound", "", &["alarmHoursMode", "alarmFromHour", "alarmToHour", "alarmWeekendSeparate", "alarmWeekendFromHour", "alarmWeekendToHour"]),
        group("Volume and screen", "An urgent low is never snoozed for more than 15 minutes.", &["alarmVolumePercent", "alarmStartFull", "alarmBrightnessPercent", "alarmSnoozeMinutes"]),
        group(SOUNDS, "Your own sound files are added on the Echo Show, under Alarms.", &["alarmSoundURGENT_LOW", "alarmSoundLOW", "alarmSoundHIGH", "alarmSoundSTALE"]),
        group("Mute button", "The button on top of the Echo Show. Urgent low still sounds.", &["muteHours", "mutedBrightnessPercent", "muteScreenControl"]),
        group("Phone in the room", "Other alarms pause while the phone is out of Bluetooth range. Urgent low always sounds.", &["alarmPhoneBluetooth", "alarmPhoneCheckSeconds"]),
    ] },
    Page { name: "Pages", glyph: "\u{E7C3}", about: "The start page, and moving between pages", groups: &[
        group("Navigation", "", &["defaultPanel", "autoReturnMinutes", "showPageIndicators"]),
        group("Pages shown", "With every page off, quick controls still show.", &["clockPage", "pcPage", "quickPage", "glucosePage", "gamesPage", "wheelPage", "petPage"]),
        group("Order", "", &["pageOrder"]),
        group("Now playing", "The music on this PC, full screen. It opens from the clock.", &["musicPage", "musicOpens", "musicBars", "musicLyrics"]),
        group("NerdoChat", "Draw and write to the friends on your game wheel. Invite them under Game wheel.", &["nerdoChatPage", "nerdoChatOpens", "nerdoChatSounds", "nerdoChatColour"]),
        group("Home page", "Sign in to Home Assistant under Connections first. Uptime Kuma needs a published status page.",
            &["homePage", "homeEntities", "homeGroups", "kumaUrl"]),
    ] },
    Page { name: CONNECTIONS, glyph: "\u{E71B}", about: "This PC, Home Assistant and updates", groups: &[
        group("This PC", "", &["volumeKeysPc"]),
        group(HOME_ASSISTANT, "", &["haBaseUrl"]),
        group("Updates", "", &["autoUpdate"]),
        group("Remote support", "", &["remoteSupport"]),
    ] },
];

pub const CONNECTIONS: &str = "Connections";

/// The group the window adds signing in to.
pub const HOME_ASSISTANT: &str = "Home Assistant";

/// The group the window adds its sound tests to.
pub const SOUNDS: &str = "Alarm sounds";

/// One titled group with the fields a Show reported, as indexes into its list.
#[derive(Debug, PartialEq)]
pub struct Placed {
    pub page: usize,
    pub title: &'static str,
    pub hint: &'static str,
    pub fields: Vec<usize>,
}

/// Every reported field in its group, in page order. Groups the Show has nothing for are left out.
pub fn place(fields: &[Field]) -> Vec<Placed> {
    let known = |f: &Field| PAGES.iter().flat_map(|p| p.groups).any(|g| g.keys.contains(&f.key.as_str()));
    let mut placed = Vec::new();
    for (page, p) in PAGES.iter().enumerate() {
        for g in p.groups {
            let found: Vec<usize> = g.keys.iter().filter_map(|k| fields.iter().position(|f| f.key == *k)).collect();
            if !found.is_empty() {
                placed.push(Placed { page, title: g.title, hint: g.hint, fields: found });
            }
        }
        let more: Vec<usize> = (0..fields.len()).filter(|&i| !known(&fields[i]) && nearest_page(&fields[i].section) == p.name).collect();
        if !more.is_empty() {
            placed.push(Placed { page, title: "More", hint: "", fields: more });
        }
    }
    placed
}

/// The page for a setting only its section is known of.
fn nearest_page(section: &str) -> &'static str {
    match section {
        "Display" => "Screen",
        "Glucose" => "Glucose",
        "Alarms" => "Alarms",
        "Screens" => "Pages",
        _ => "Connections",
    }
}

/// The setting `key` depends on, when that one's value means `key` does nothing. The same rules as the Show's screen.
pub fn idle_because(key: &str, value: impl Fn(&str) -> Option<String>) -> Option<&'static str> {
    // A Show that doesn't report the other setting gives no reason to hide this one.
    let is_not = |k: &str, wanted: &str| value(k).is_some_and(|v| v != wanted);
    let off = |k: &str| is_not(k, "true");
    match key {
        "quietWeekendStartHour" | "quietWeekendEndHour" if off("quietWeekendSeparate") => Some("quietWeekendSeparate"),
        "presenceHoldMinutes" if off("presenceBright") => Some("presenceBright"),
        "darkScreenOffMinutes" if off("darkScreenOff") => Some("darkScreenOff"),
        "offStartHour" | "offEndHour" if off("offHours") => Some("offHours"),
        "darkLux" | "fullLux" if off("ambientDim") && off("darkScreenOff") && off("litRoomOverridesNight") => Some("ambientDim"),
        "alarmFromHour" | "alarmToHour" | "alarmWeekendSeparate" | "alarmWeekendFromHour" | "alarmWeekendToHour"
            if is_not("alarmHoursMode", "SET_HOURS") => Some("alarmHoursMode"),
        "alarmWeekendFromHour" | "alarmWeekendToHour" if off("alarmWeekendSeparate") => Some("alarmWeekendSeparate"),
        "alarmPhoneCheckSeconds" if value("alarmPhoneBluetooth").is_some_and(|v| v.is_empty()) => Some("alarmPhoneBluetooth"),
        "alarmHigh" | "alarmNoData" if off("alarmEnabled") => Some("alarmEnabled"),
        "homeEntities" | "homeGroups" | "kumaUrl" if off("homePage") => Some("homePage"),
        "musicOpens" | "musicBars" | "musicLyrics" if off("musicPage") => Some("musicPage"),
        "nerdoChatOpens" | "nerdoChatSounds" | "nerdoChatColour" if off("nerdoChatPage") => Some("nerdoChatPage"),
        "clockFont" | "clockBold" if is_not("clockStyle", "PLAIN") => Some("clockStyle"),
        "clockSeason" if off("clockSeasonOn") => Some("clockSeasonOn"),
        "haWeatherEntity" if off("clockWeather") => Some("clockWeather"),
        k if k.starts_with("background") && value("clockBackdrop").is_some_and(|v| v == "NONE") => Some("clockBackdrop"),
        _ => None,
    }
}

/// Settings drawn indented, under the one they depend on.
pub fn is_child(key: &str) -> bool {
    key.starts_with("background") || matches!(key, "offStartHour" | "offEndHour" | "quietWeekendStartHour" | "quietWeekendEndHour" | "darkScreenOffMinutes" | "presenceHoldMinutes" | "alarmFromHour" | "alarmToHour"
        | "alarmWeekendSeparate" | "alarmWeekendFromHour" | "alarmWeekendToHour" | "alarmPhoneCheckSeconds" | "alarmHigh" | "alarmNoData" | "homeEntities" | "homeGroups" | "kumaUrl" | "haWeatherEntity" | "clockSeason" | "clockFont" | "clockBold" | "musicOpens" | "musicBars" | "musicLyrics" | "nerdoChatOpens" | "nerdoChatSounds" | "nerdoChatColour")
}

/// Words people look for that the label doesn't use.
fn also_called(key: &str) -> &'static str {
    match key {
        "themeMode" => "dark mode light mode night",
        "nightDimStartHour" | "nightDimEndHour" | "quietDays" => "night bedtime sleep schedule",
        "blankDuringQuietHours" | "offHours" | "offStartHour" | "offEndHour" => "night bedtime sleep black",
        "ambientDim" | "darkLux" | "fullLux" => "sensor brightness ambient",
        "inactivityDimMinutes" | "screenTimeoutMinutes" => "timeout sleep",
        "clock24h" => "12-hour am pm time format",
        "clockColorRgb" => "color",
        "clockSeasonOn" | "clockSeason" => "seasonal winter spring summer autumn snow leaves weather",
        "clockStyle" => "face theme digital retro",
        "clockBackdrop" => "wallpaper picture image",
        "clockMediaControls" => "music spotify",
        "units" => "mmol mgdl",
        "staleMinutes" => "no data old",
        "alarmNoData" => "stale missing signal loss",
        "pollIntervalSeconds" => "refresh interval",
        "lluPatientId" => "librelinkup libre login password email account",
        "alarmPhoneBluetooth" => "bluetooth nearby away",
        "defaultPanel" => "home page default",
        "haBaseUrl" => "ha smart home token",
        "musicPage" => "spotify song album art full screen",
        "nerdoChatPage" => "pictochat draw friends chat message",
        "petPage" => "dog cat puppy kitten tamagotchi",
        "musicBars" => "visualiser visualizer spectrum",
        "homeGroups" => "ha smart home rooms area",
        "homePage" | "homeEntities" => "ha smart home lights heating",
        "calendars" => "google outlook ics events agenda appointments",
        "kumaUrl" => "monitor services down",
        _ => "",
    }
}

/// Which fields a search finds: those with every word in their own text or their group's title.
/// A page's name finds the whole page, but only when nothing on any page says it itself.
pub fn search(query: &str, fields: &[Field], placed: &[Placed]) -> Vec<bool> {
    let mut found = vec![false; fields.len()];
    if words(query).is_empty() {
        return found;
    }
    for with_page in [false, true] {
        for g in placed {
            for &i in &g.fields {
                let f = &fields[i];
                // Not the times and numbers in a list: "10" would find every hour.
                let options = f.options.iter().map(|o| o.label.as_str()).filter(|l| !l.starts_with(|c: char| c.is_ascii_digit()));
                let mut text: Vec<&str> = vec![&f.label, g.title, also_called(&f.key)];
                text.extend(options);
                if with_page {
                    text.push(PAGES[g.page].name);
                }
                found[i] = has_words(query, &text.join(" "));
            }
        }
        if found.contains(&true) {
            break;
        }
    }
    found
}

const BUTTONS: &str = "Buttons";
const APP: &str = "App settings";

/// This PC's own settings: the page each is on, what it is called there, and what else finds it.
const APP_SETTINGS: &[(&str, &str, &str)] = &[
    (BUTTONS, "Buttons on the PC page", "shortcut command launch tile deck"),
    (BUTTONS, "Music card", "media album art playing spotify"),
    (APP, "Start with Windows", "startup boot sign in autostart launch"),
    (APP, "Close to tray", "quit exit background"),
    (APP, "Start in tray", "startup minimized hidden background"),
    (APP, "Glucose in tray", "icon reading taskbar"),
    (APP, "Play PC sound on the Echo Show", "audio speaker music experimental"),
    (APP, "Use the Echo Show as a PC screen", "extra second monitor display virtual mirror wireless"),
    (APP, "Frame rate", "fps smooth pc screen monitor display hz 60 30"),
    (APP, "Hardware video", "h264 jpeg quality color text decoder pc screen"),
    (APP, "Keep it connected", "pc screen monitor display virtual persistent stay"),
    (APP, "Let AI apps change settings", "mcp claude llm chatgpt codex agent assistant"),
    (APP, "Update automatically", "updates version check release"),
    (APP, "Pairing code", "pair connect connection unpair address"),
];

/// The page and title of each of this PC's settings a search finds.
pub fn search_app(query: &str) -> Vec<(&'static str, &'static str)> {
    if words(query).is_empty() {
        return Vec::new();
    }
    APP_SETTINGS.iter().filter(|(_, title, also)| has_words(query, &format!("{title} {also}"))).map(|(page, title, _)| (*page, *title)).collect()
}

fn words(query: &str) -> Vec<String> {
    query.split_whitespace().map(str::to_lowercase).collect()
}

fn has_words(query: &str, text: &str) -> bool {
    let text = text.to_lowercase();
    words(query).iter().all(|w| text.contains(w.as_str()))
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::show_settings::Report;
    use std::collections::BTreeMap;

    fn sample() -> Vec<Field> {
        serde_json::from_str::<Report>(include_str!("sample_show.json")).unwrap().fields
    }

    fn found(query: &str) -> Vec<String> {
        let fields = sample();
        let hits = search(query, &fields, &place(&fields));
        fields.iter().zip(hits).filter(|(_, hit)| *hit).map(|(f, _)| f.key.clone()).collect()
    }

    #[test]
    fn every_setting_has_one_place_of_its_own() {
        let fields = sample();
        let placed = place(&fields);
        let mut seen: Vec<usize> = placed.iter().flat_map(|g| g.fields.clone()).collect();
        seen.sort();
        assert_eq!(seen, (0..fields.len()).collect::<Vec<_>>());
        assert!(placed.iter().all(|g| g.title != "More"), "a setting is missing from PAGES");
        // And nothing in PAGES is misspelt or gone from the Show.
        for key in PAGES.iter().flat_map(|p| p.groups).flat_map(|g| g.keys) {
            assert!(fields.iter().any(|f| f.key == *key), "{key} is not a setting");
        }
    }

    /// Reads the Show's own list, so a setting added there without a place here fails in CI.
    #[test]
    fn the_sample_has_every_setting_the_show_reports() {
        let kotlin = include_str!("../../app/src/main/java/com/homedeck/settings/RemoteSettings.kt");
        let list = kotlin.split("private val specs").nth(1).unwrap().split("internal fun remoteFields").next().unwrap();
        let mut keys: Vec<String> = Vec::new();
        for line in list.lines().filter(|l| l.starts_with("    ") && !l.starts_with("     ")) {
            if let Some(kind) = line.trim().strip_prefix("sound(AlarmType.") {
                keys.push(format!("alarmSound{}", kind.split(',').next().unwrap()));
            } else if let Some((_, rest)) = line.split_once("(\"") {
                keys.push(rest.split('"').next().unwrap().into());
            }
        }
        assert!(keys.len() > 60, "found only {} settings", keys.len());
        assert_eq!(keys, sample().into_iter().map(|f| f.key).collect::<Vec<_>>());
    }

    #[test]
    fn a_setting_from_a_newer_show_still_appears() {
        let mut fields = sample();
        fields.truncate(1);
        for (key, section) in [("new1", "Alarms"), ("new2", "Something new")] {
            fields.push(Field { key: key.into(), section: section.into(), ..fields[0].clone() });
        }
        let more: Vec<_> = place(&fields).into_iter().filter(|g| g.title == "More").map(|g| (PAGES[g.page].name, g.fields)).collect();
        assert_eq!(more, [("Alarms", vec![1]), ("Connections", vec![2])]);
    }

    #[test]
    fn settings_that_do_nothing_say_which_one_turns_them_on() {
        let with = |pairs: &[(&str, &str)]| {
            let values: BTreeMap<String, String> = pairs.iter().map(|(k, v)| (k.to_string(), v.to_string())).collect();
            move |k: &str| values.get(k).cloned()
        };
        assert_eq!(idle_because("kumaUrl", with(&[("homePage", "false")])), Some("homePage"));
        assert_eq!(idle_because("kumaUrl", with(&[("homePage", "true")])), None);
        assert_eq!(idle_because("kumaUrl", with(&[])), None, "an older Show may not report it");
        // The light levels matter to any of the three.
        let light = |a, b, c| idle_because("darkLux", with(&[("ambientDim", a), ("darkScreenOff", b), ("litRoomOverridesNight", c)]));
        assert_eq!((light("false", "false", "false"), light("false", "true", "false"), light("false", "false", "true")), (Some("ambientDim"), None, None));
        let weekend = |mode, separate| idle_because("alarmWeekendFromHour", with(&[("alarmHoursMode", mode), ("alarmWeekendSeparate", separate)]));
        assert_eq!(weekend("ALL_DAY", "true"), Some("alarmHoursMode"));
        assert_eq!(weekend("SET_HOURS", "false"), Some("alarmWeekendSeparate"));
        assert_eq!(weekend("SET_HOURS", "true"), None);
        assert_eq!(idle_because("alarmPhoneCheckSeconds", with(&[("alarmPhoneBluetooth", "")])), Some("alarmPhoneBluetooth"));
    }

    /// A switch added to the window without a line in APP_SETTINGS can't be searched for.
    #[test]
    fn every_switch_of_this_app_can_be_found() {
        let ui: String = std::fs::read_dir("ui").unwrap().map(|f| std::fs::read_to_string(f.unwrap().path()).unwrap()).collect();
        let switches: Vec<_> = ui.split("SettingRow {").skip(1).filter(|row| row.split("}\n").next().unwrap().contains("Switch {")).collect();
        assert!(switches.len() >= 5, "found only {} switches: has the window moved out of ui/?", switches.len());
        for title in switches {
            let title = title.split("title: \"").nth(1).unwrap().split('"').next().unwrap();
            assert!(search_app(title).contains(&(APP, title)), "{title} is not in APP_SETTINGS");
        }
    }

    #[test]
    fn search_finds_words_in_any_order_and_other_names() {
        assert_eq!(found("brightness night"), ["nightBrightness"]);
        assert_eq!(found("AM PM"), ["clock24h"]);
        assert!(found("bedtime").contains(&"nightDimStartHour".into()));
        assert_eq!(found("aurora"), ["clockBackdrop"], "a choice's name finds the setting");
        assert_eq!(found("22"), Vec::<String>::new(), "hours in a list are not");
        assert_eq!(found("  "), Vec::<String>::new());
        assert_eq!(found("connections").len(), 4, "a page's name finds the page");
        assert_eq!(search_app("startup"), [(APP, "Start with Windows"), (APP, "Start in tray")]);
        assert_eq!(search_app("music card"), [(BUTTONS, "Music card")]);
    }
}
