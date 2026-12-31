//! Echo Show settings, edited in the companion. The Show reports its fields and values
//! every few seconds; edits wait here until the Show collects them, applies and acknowledges.

use serde::{Deserialize, Serialize};
use std::collections::BTreeMap;
use std::time::{Duration, Instant};

#[derive(Deserialize, Serialize, Clone, PartialEq, Debug)]
pub struct Field {
    pub key: String,
    pub section: String,
    pub label: String,
    /// bool, number, text, choice, days or order.
    #[serde(rename = "type")]
    pub kind: String,
    pub value: String,
    #[serde(default)]
    pub unit: String,
    #[serde(default)]
    pub options: Vec<Choice>,
    /// What a number may be. Older Shows send neither.
    #[serde(default)]
    pub min: Option<i64>,
    #[serde(default)]
    pub max: Option<i64>,
}

#[derive(Deserialize, Serialize, Clone, PartialEq, Debug)]
pub struct Choice {
    pub value: String,
    pub label: String,
}

impl Field {
    /// "Dim when idle after (0 = off)" -> ("Dim when idle after", "0 = off").
    pub fn title_and_note(&self) -> (&str, &str) {
        match self.label.strip_suffix(')').and_then(|l| l.split_once(" (")) {
            Some((title, note)) => (title, note),
            None => (&self.label, ""),
        }
    }

    /// Typed numbers: whole numbers, or a decimal for text fields with a unit (glucose thresholds).
    pub fn numeric(&self) -> bool {
        self.kind == "number" || (self.kind == "text" && !self.unit.is_empty())
    }

    pub fn colour(&self) -> bool {
        self.kind == "text" && self.key.ends_with("ColorRgb")
    }

    /// Why `value` can't be sent, caught here so a typo doesn't wait on a round trip to the Show.
    pub fn problem(&self, value: &str) -> Option<String> {
        let v = value.trim();
        let problem = if self.kind == "number" {
            let Ok(n) = v.parse::<i64>() else { return Some("Enter a whole number".into()) };
            return match (self.min, self.max) {
                (Some(min), Some(max)) if !(min..=max).contains(&n) => Some(format!("Enter {min} to {max}")),
                _ => None,
            };
        } else if self.numeric() && self.kind == "text" && v.parse::<f64>().is_err() {
            Some("Enter a number")
        } else if self.colour() && hex_rgb(v).is_none() && !v.is_empty() {
            Some("Six hex digits, like FFAA00, or blank")
        } else {
            None
        };
        problem.map(Into::into)
    }

    /// The value one step up or down: tenths for decimals, otherwise snapped to multiples of 5 for
    /// percentages and 1 for the rest. Never below 0, nor past the limits.
    pub fn step(&self, value: &str, up: bool) -> Option<String> {
        let v = value.trim();
        if v.contains('.') {
            let tenths = (v.parse::<f64>().ok()? * 10.0).round() as i64 + if up { 1 } else { -1 };
            let t = tenths.max(0);
            return Some(format!("{}.{}", t / 10, t % 10));
        }
        let (x, by) = (v.parse::<i64>().ok()?, if self.unit == "%" { 5 } else { 1 });
        let n = if up { (x.div_euclid(by) + 1) * by } else { ((x + by - 1).div_euclid(by) - 1) * by };
        Some(n.max(self.min.unwrap_or(0)).min(self.max.unwrap_or(i64::MAX)).to_string())
    }
}

impl Field {
    /// An order field's options as `value` puts them, any it doesn't name at the end. Blank is the order they come in.
    pub fn ordered(&self, value: &str) -> Vec<&Choice> {
        let mut all: Vec<&Choice> = self.options.iter().collect();
        all.sort_by_key(|o| value.split(',').position(|v| v == o.value).unwrap_or(usize::MAX));
        all
    }

    /// The order with the option drawn at `i` and the one after it swapped. Pages not shown keep their place.
    pub fn swapped(&self, value: &str, i: usize) -> Option<String> {
        let shown = self.ordered(value);
        let (a, b) = (&shown.get(i)?.value, &shown.get(i + 1)?.value);
        let mut names: Vec<&str> = value.split(',').filter(|v| !v.is_empty()).collect();
        for o in &shown {
            if !names.contains(&o.value.as_str()) {
                names.push(&o.value);
            }
        }
        let at = |v: &str| names.iter().position(|n| *n == v);
        let (a, b) = (at(a)?, at(b)?);
        names.swap(a, b);
        Some(names.join(","))
    }
}

/// Flips one day (0 = Monday) of a "1111100" days value; anything malformed counts as every day.
pub fn flip_day(value: &str, day: usize) -> String {
    let mut days: Vec<u8> = if value.len() == 7 && value.bytes().all(|b| b == b'0' || b == b'1') { value.bytes().collect() } else { vec![b'1'; 7] };
    if let Some(d) = days.get_mut(day) {
        *d = if *d == b'1' { b'0' } else { b'1' };
    }
    String::from_utf8(days).unwrap_or_default()
}

/// "FFAA00" or "#ffaa00" as 0xRRGGBB.
pub fn hex_rgb(v: &str) -> Option<u32> {
    let h = v.trim().trim_start_matches('#');
    (h.len() == 6).then(|| u32::from_str_radix(h, 16).ok()).flatten()
}

#[derive(Deserialize)]
pub struct Report {
    pub fields: Vec<Field>,
    #[serde(default)]
    pub applied: u64,
    pub error: Option<String>,
    /// Older Shows send none.
    #[serde(default)]
    pub status: Option<Status>,
    #[serde(rename = "haEntities")]
    pub ha_entities: Option<HaEntities>,
}

#[derive(Clone, Deserialize)]
pub struct HomeEntity {
    pub id: String,
    pub name: String,
}

#[derive(Deserialize)]
pub struct HaEntities {
    pub request: u64,
    #[serde(default)]
    pub devices: Vec<HomeEntity>,
    pub error: Option<String>,
}

/// What the Show is doing right now, for the device card and the tray icon.
#[derive(Deserialize, Clone, PartialEq, Debug, Default)]
#[serde(default)]
pub struct Status {
    /// Latest reading as shown, e.g. "5.2"; blank when there is no recent one.
    pub glucose: String,
    pub unit: String,
    pub trend: String,
    /// urgent, low, high, ok or stale.
    pub level: String,
    pub muted: bool,
    /// "Muted until 07:00" or "Muted"; blank when not muted.
    pub mute: String,
    pub alarms: String,
    /// 0-100, or -1 when unknown.
    pub brightness: i32,
    pub lux: Option<f32>,
    /// How signing in to Home Assistant stands, e.g. "Signed in". Blank from older Shows, which can't be signed in from here.
    pub ha: String,
}

#[derive(Serialize, PartialEq, Debug)]
#[serde(rename_all = "camelCase")]
pub struct Edits {
    pub id: u64,
    pub edits: BTreeMap<String, String>,
    /// Mute mode asked for here, until the Show reports it.
    #[serde(skip_serializing_if = "Option::is_none")]
    pub mute: Option<bool>,
    /// An alarm type to test once on the Show; sent in one reply only.
    #[serde(skip_serializing_if = "Option::is_none")]
    pub test_alarm: Option<String>,
    /// Unsaved volume and sound to test with; left out, the Show uses its saved ones.
    #[serde(skip_serializing_if = "Option::is_none")]
    pub test_volume: Option<i64>,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub test_sound: Option<String>,
    /// The Show should play this PC's sound.
    #[serde(skip_serializing_if = "std::ops::Not::not")]
    pub audio: bool,
    /// Home Assistant's one-time code; sent in one reply only.
    #[serde(skip_serializing_if = "Option::is_none")]
    pub ha_sign_in: Option<HaCode>,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub ha_entities: Option<u64>,
    /// This PC's network cards, for the Show to wake it by.
    #[serde(skip_serializing_if = "Vec::is_empty")]
    pub macs: Vec<String>,
    /// The picture for behind the clock, by its hash.
    #[serde(skip_serializing_if = "Option::is_none")]
    pub wallpaper: Option<String>,
    /// The Show has a page for this PC's screen; see [`crate::screen`].
    #[serde(skip_serializing_if = "std::ops::Not::not")]
    pub screen: bool,
    /// Its picture is kept ready on the other pages too.
    #[serde(skip_serializing_if = "std::ops::Not::not")]
    pub screen_keep: bool,
}

/// From Home Assistant's sign-in page, and the address that page was opened for. The Show turns it into a token, which
/// never comes here.
#[derive(Serialize, Clone, PartialEq, Debug)]
#[serde(rename_all = "camelCase")]
pub struct HaCode {
    pub code: String,
    pub client_id: String,
    pub base_url: String,
}

#[derive(Default)]
pub struct ShowSettings {
    pub fields: Vec<Field>,
    pending: Option<Edits>,
    next_id: u64,
    /// Outcome of the last edits: None while none finished, Some("") saved, Some(reason) rejected.
    pub outcome: Option<String>,
    /// Bumped when fields or outcome change, so the window rebuilds the form. Not for status, which it doesn't show:
    /// room light alone changes that every few seconds.
    pub revision: u64,
    pub status: Option<Status>,
    /// Mute mode the user asked for here, and when; cleared once the Show reports it.
    mute: Option<(bool, Instant)>,
    /// Alarm test asked for here, and when; handed to the Show with the next reply, once.
    test_alarm: Option<(String, Instant)>,
    /// Unsaved volume and sound to go with [`Self::test_alarm`].
    test_volume: Option<i64>,
    test_sound: Option<String>,
    /// For the Show's next reply, once.
    pub ha_sign_in: Option<HaCode>,
    ha_request: Option<(u64, Instant)>,
    pub ha_devices: Option<Result<Vec<HomeEntity>, String>>,
    pub ha_revision: u64,
}

/// How long a mute or alarm test waits for the Show. Collected hours later, back from a power cut, it would silence
/// alarms, or sound one, long after anyone meant it.
const ASK_WAIT: Duration = Duration::from_secs(30);

impl ShowSettings {
    pub fn ask_ha_devices(&mut self) {
        self.ha_revision += 1;
        self.ha_request = Some((self.next_request_id(), Instant::now()));
        self.ha_devices = None;
    }

    pub fn expire_ha_request(&mut self) {
        if self.ha_request.is_some_and(|(_, asked)| asked.elapsed() >= ASK_WAIT) {
            self.ha_request = None;
            self.ha_devices = Some(Err("The Echo Show did not return devices. Try again.".into()));
            self.ha_revision += 1;
        }
    }

    pub fn ask_mute(&mut self, on: bool) {
        self.mute = Some((on, Instant::now()));
    }

    /// The mute mode asked for here that the Show has yet to confirm.
    pub fn mute(&self) -> Option<bool> {
        self.mute.filter(|(_, asked)| asked.elapsed() < ASK_WAIT).map(|(on, _)| on)
    }

    /// Asks for a test of one alarm, with the volume and sound in `drafts` where they have unsaved edits.
    pub fn start_test(&mut self, kind: &str, drafts: &BTreeMap<String, String>) {
        self.test_volume = drafts.get("alarmVolumePercent").and_then(|v| v.trim().parse().ok()).filter(|v| (0..=100).contains(v));
        self.test_sound = drafts.get(&format!("alarmSound{kind}")).cloned();
        self.test_alarm = Some((kind.into(), Instant::now()));
    }

    /// Queues edits for the Show, on top of any it has not confirmed yet, and returns their number.
    pub fn submit(&mut self, edits: BTreeMap<String, String>) -> u64 {
        let mut all = self.pending.take().map(|p| p.edits).unwrap_or_default();
        all.extend(edits);
        let id = self.next_request_id();
        self.pending = Some(Edits { id, edits: all, mute: None, test_alarm: None, test_volume: None, test_sound: None, audio: false, ha_sign_in: None, ha_entities: None, macs: Vec::new(), wallpaper: None, screen: false, screen_keep: false });
        self.outcome = None;
        id
    }

    /// Takes back edits the Show hasn't confirmed, unless more were added since.
    pub fn withdraw(&mut self, id: u64) {
        self.pending.take_if(|p| p.id == id);
    }

    fn next_request_id(&mut self) -> u64 {
        // Time-based, so the Show can still distinguish requests after the companion restarts.
        let now = std::time::SystemTime::now().duration_since(std::time::UNIX_EPOCH).map_or(0, |d| d.as_millis() as u64);
        self.next_id = now.max(self.next_id + 1);
        self.next_id
    }

    /// Ends a held test. A click too quick for the Show to have collected the test leaves it to play its 10 seconds.
    pub fn release_test(&mut self) {
        if self.test_alarm.is_none() {
            self.test_alarm = Some(("STOP".into(), Instant::now()));
        }
    }

    pub fn waiting(&self) -> bool {
        self.pending.is_some()
    }

    /// Takes a report from the Show and answers with the edits it should apply.
    pub fn report(&mut self, report: Report) -> Edits {
        if self.pending.as_ref().is_some_and(|p| p.id == report.applied) {
            self.pending = None;
            self.outcome = Some(report.error.unwrap_or_default());
            self.revision += 1;
        }
        self.expire_ha_request();
        fn base_url(fields: &[Field]) -> Option<&str> {
            fields.iter().find(|f| f.key == "haBaseUrl").map(|f| f.value.as_str())
        }
        if base_url(&report.fields) != base_url(&self.fields) {
            self.ha_request = None;
            self.ha_devices = None;
            self.ha_revision += 1;
        }
        if let Some(reply) = report.ha_entities.filter(|reply| self.ha_request.is_some_and(|(id, _)| reply.request == id)) {
            self.ha_request = None;
            self.ha_devices = Some(reply.error.map_or(Ok(reply.devices), Err));
            self.ha_revision += 1;
        }
        if report.fields != self.fields {
            self.fields = report.fields;
            self.revision += 1;
        }
        self.status = report.status;
        if self.status.as_ref().is_some_and(|s| Some(s.muted) == self.mute()) {
            self.mute = None;
        }
        let (id, edits) = match &self.pending {
            Some(p) => (p.id, p.edits.clone()),
            None => (0, BTreeMap::new()),
        };
        let test_alarm = self.test_alarm.take().filter(|(_, asked)| asked.elapsed() < ASK_WAIT).map(|(kind, _)| kind);
        Edits { id, edits, mute: self.mute(), test_alarm, test_volume: self.test_volume.take(), test_sound: self.test_sound.take(), audio: false, ha_sign_in: self.ha_sign_in.take(), ha_entities: self.ha_request.map(|(id, _)| id), macs: Vec::new(), wallpaper: None, screen: false, screen_keep: false }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn device_catalog_waits_for_the_matching_show_response() {
        let mut store = ShowSettings::default();
        store.report(report(0, None, "true"));
        store.ask_ha_devices();
        let old = store.report(report(0, None, "true")).ha_entities.unwrap();
        store.ask_ha_devices();
        let requested = store.report(report(0, None, "true")).ha_entities.unwrap();
        let mut stale = report(0, None, "true");
        stale.ha_entities = Some(HaEntities { request: old, devices: vec![], error: Some("old error".into()) });
        assert_eq!(store.report(stale).ha_entities, Some(requested));
        assert!(store.ha_devices.is_none());

        let mut answer = report(0, None, "true");
        answer.ha_entities = Some(serde_json::from_str(&format!(
            r#"{{"request":{requested},"devices":[{{"id":"light.desk","name":"Desk"}}]}}"#
        )).unwrap());
        assert_eq!(store.report(answer).ha_entities, None);
        let devices = store.ha_devices.unwrap().unwrap();
        assert_eq!(devices[0].id, "light.desk");
    }

    fn report(applied: u64, error: Option<&str>, value: &str) -> Report {
        let field = Field { key: "clock24h".into(), section: "Display".into(), label: "24-hour".into(), kind: "bool".into(), value: value.into(), unit: String::new(), options: vec![], min: None, max: None };
        Report { fields: vec![field], applied, error: error.map(Into::into), status: None, ha_entities: None }
    }

    #[test]
    fn edits_wait_until_the_show_acknowledges_them() {
        let mut s = ShowSettings::default();
        assert_eq!(s.report(report(0, None, "true")).id, 0);
        assert_eq!(s.revision, 1);

        s.submit(BTreeMap::from([("clock24h".into(), "false".into())]));
        let edits = s.report(report(0, None, "true"));
        assert!(edits.id > 1_700_000_000_000, "ids are wall-clock based");
        assert_eq!(edits.edits["clock24h"], "false");
        // A lost reply means the Show asks again and gets the same edits.
        assert_eq!(s.report(report(0, None, "true")).id, edits.id);
        assert!(s.waiting());

        assert_eq!(s.report(report(edits.id, Some(""), "false")).id, 0);
        assert!(!s.waiting());
        assert_eq!(s.outcome.as_deref(), Some(""));
        assert_eq!(s.fields[0].value, "false");
    }

    #[test]
    fn rejected_edits_report_the_reason_and_stale_acks_are_ignored() {
        let mut s = ShowSettings::default();
        s.submit(BTreeMap::from([("a".into(), "1".into())]));
        let first = s.report(report(0, None, "true")).id;
        s.submit(BTreeMap::from([("a".into(), "2".into())]));
        let second = s.report(report(0, None, "true")).id;
        assert!(second > first);
        // An acknowledgement for the replaced edits does not clear the newer ones.
        assert_eq!(s.report(report(first, Some(""), "true")).id, second);
        assert_eq!(s.outcome, None);
        s.report(report(second, Some("Brightness must be 1-100"), "true"));
        assert_eq!(s.outcome.as_deref(), Some("Brightness must be 1-100"));
    }

    #[test]
    fn a_second_save_keeps_the_first_while_the_show_is_away() {
        let mut s = ShowSettings::default();
        s.submit(BTreeMap::from([("a".into(), "1".into()), ("b".into(), "1".into())]));
        s.submit(BTreeMap::from([("b".into(), "2".into())]));
        let sent = s.report(report(0, None, "true"));
        assert_eq!(sent.edits, BTreeMap::from([("a".into(), "1".into()), ("b".into(), "2".into())]));
        // Once confirmed, they are done with.
        s.report(report(sent.id, Some(""), "true"));
        s.submit(BTreeMap::from([("c".into(), "3".into())]));
        assert_eq!(s.report(report(0, None, "true")).edits.len(), 1);
    }

    #[test]
    fn numbers_keep_to_the_shows_limits() {
        let mut poll = field("pollIntervalSeconds", "number", "sec", "Check every");
        assert_eq!(poll.problem("10"), None, "an older Show sends no limits");
        (poll.min, poll.max) = (Some(30), Some(300));
        assert_eq!(poll.problem("10").as_deref(), Some("Enter 30 to 300"));
        assert!(poll.problem("30").is_none() && poll.problem("300").is_none() && poll.problem("301").is_some());
        assert_eq!((poll.step("30", false).as_deref(), poll.step("300", true).as_deref(), poll.step("10", true).as_deref()), (Some("30"), Some("300"), Some("30")));
    }

    fn field(key: &str, kind: &str, unit: &str, label: &str) -> Field {
        Field { key: key.into(), section: "S".into(), label: label.into(), kind: kind.into(), value: String::new(), unit: unit.into(), options: vec![], min: None, max: None }
    }

    #[test]
    fn labels_split_validate_and_step() {
        let idle = field("inactivityDimMinutes", "number", "min", "Dim when idle after (0 = off)");
        assert_eq!(idle.title_and_note(), ("Dim when idle after", "0 = off"));
        assert_eq!(field("a", "bool", "", "Page dots").title_and_note(), ("Page dots", ""));
        assert_eq!(idle.problem("12"), None);
        assert!(idle.problem("1.5").is_some() && idle.problem("").is_some());
        assert_eq!(idle.step("0", false).as_deref(), Some("0"));
        assert_eq!(idle.step("7", true).as_deref(), Some("8"));

        let pct = field("dayBrightnessPercent", "number", "%", "Day brightness");
        assert_eq!(pct.step("47", true).as_deref(), Some("50"));
        assert_eq!(pct.step("47", false).as_deref(), Some("45"));
        assert_eq!(pct.step("50", false).as_deref(), Some("45"));

        let low = field("lowMgDl", "text", "mmol/L", "Low");
        assert!(low.numeric() && low.problem("3.9").is_none() && low.problem("x").is_some());
        assert_eq!(low.step("3.9", true).as_deref(), Some("4.0"));
        assert_eq!(low.step("0.0", false).as_deref(), Some("0.0"));

        let colour = field("clockColorRgb", "text", "", "Clock colour (hex RRGGBB, blank = theme)");
        assert!(colour.colour() && !colour.numeric());
        assert_eq!(colour.problem(""), None);
        assert_eq!(colour.problem("#ffaa00"), None);
        assert!(colour.problem("ffaa0").is_some());
        assert_eq!(hex_rgb("FFAA00"), Some(0xFFAA00));
    }

    #[test]
    fn pages_move_past_their_neighbour() {
        let mut order = field("pageOrder", "order", "", "Page order");
        order.options = ["PC", "CLOCK", "QUICK"].map(|v| Choice { value: v.into(), label: v.into() }).to_vec();
        assert_eq!(order.swapped("", 1).unwrap(), "PC,QUICK,CLOCK");
        assert_eq!(order.swapped("QUICK,HOME,PC", 0).unwrap(), "PC,HOME,QUICK,CLOCK", "hidden pages stay put, new ones go last");
        assert_eq!(order.swapped("", 2), None);
    }

    #[test]
    fn days_flip_one_at_a_time() {
        assert_eq!(flip_day("1111111", 5), "1111101");
        assert_eq!(flip_day("1111101", 5), "1111111");
        assert_eq!(flip_day("junk", 0), "0111111");
    }

    #[test]
    fn parses_the_shows_report() {
        let r: Report = serde_json::from_str(r#"{"fields":[{"key":"units","section":"Glucose","label":"Units","type":"choice","value":"MMOL","options":[{"value":"MMOL","label":"mmol/L"}]}]}"#).unwrap();
        assert_eq!(r.fields[0].options[0].label, "mmol/L");
        assert_eq!(r.applied, 0);
        assert_eq!(r.status, None);
    }

    #[test]
    fn mute_requests_last_until_the_show_reports_them() {
        let mut s = ShowSettings::default();
        s.ask_mute(true);
        let status = |muted| Some(Status { muted, glucose: "5.2".into(), ..Default::default() });
        let mut r = report(0, None, "true");
        r.status = status(false);
        let reply = s.report(r);
        assert_eq!(reply.mute, Some(true));
        assert_eq!(serde_json::to_value(&reply).unwrap()["mute"], true);
        let mut r = report(0, None, "true");
        r.status = status(true);
        assert_eq!(s.report(r).mute, None);
        assert_eq!(s.status.as_ref().map(|s| s.glucose.as_str()), Some("5.2"));
    }

    #[test]
    fn a_mute_the_show_never_collected_is_dropped() {
        let Some(long_ago) = Instant::now().checked_sub(ASK_WAIT) else { return };
        let mut s = ShowSettings { mute: Some((true, long_ago)), ..Default::default() };
        assert_eq!(s.mute(), None);
        assert_eq!(s.report(report(0, None, "true")).mute, None);
    }

    #[test]
    fn a_status_change_does_not_rebuild_the_form() {
        let mut s = ShowSettings::default();
        s.report(report(0, None, "true"));
        let before = s.revision;
        let mut r = report(0, None, "true");
        r.status = Some(Status { lux: Some(12.5), ..Default::default() });
        s.report(r);
        assert_eq!(s.revision, before);
        assert_eq!(s.status.as_ref().and_then(|s| s.lux), Some(12.5));
    }

    #[test]
    fn alarm_tests_use_unsaved_sound_and_volume() {
        let mut s = ShowSettings::default();
        let drafts = BTreeMap::from([("alarmVolumePercent".into(), "40".into()), ("alarmSoundLOW".into(), String::new())]);
        s.start_test("LOW", &drafts);
        let sent = serde_json::to_value(s.report(report(0, None, "true"))).unwrap();
        assert_eq!((&sent["testAlarm"], &sent["testVolume"], &sent["testSound"]), (&"LOW".into(), &40.into(), &"".into()));
        // Another alarm's edit, or a half-typed volume, is not sent.
        s.start_test("HIGH", &BTreeMap::from([("alarmVolumePercent".into(), "4x".into()), ("alarmSoundLOW".into(), "a.mp3".into())]));
        let sent = serde_json::to_value(s.report(report(0, None, "true"))).unwrap();
        assert!(sent["testAlarm"] == "HIGH" && sent.get("testVolume").is_none() && sent.get("testSound").is_none());
    }

    #[test]
    fn alarm_tests_are_sent_once() {
        let mut s = ShowSettings { test_alarm: Some(("URGENT_LOW".into(), Instant::now())), ..Default::default() };
        let reply = s.report(report(0, None, "true"));
        assert_eq!(serde_json::to_value(&reply).unwrap()["testAlarm"], "URGENT_LOW");
        let again = s.report(report(0, None, "true"));
        assert!(serde_json::to_value(&again).unwrap().get("testAlarm").is_none());
        // Held past a collection, release stops it; a quick click is left to play.
        s.release_test();
        assert_eq!(s.report(report(0, None, "true")).test_alarm.as_deref(), Some("STOP"));
        s.test_alarm = Some(("LOW".into(), Instant::now()));
        s.release_test();
        assert_eq!(s.report(report(0, None, "true")).test_alarm.as_deref(), Some("LOW"));
        s.test_alarm = Instant::now().checked_sub(ASK_WAIT).map(|asked| ("LOW".into(), asked));
        assert_eq!(s.report(report(0, None, "true")).test_alarm, None, "one nobody collected in time never sounds");
    }

    #[test]
    fn matches_the_contract() {
        let edits = Edits {
            id: 8, edits: BTreeMap::from([("nightBrightness".into(), "10".into())]), mute: Some(true), test_alarm: Some("LOW".into()),
            test_volume: Some(50), test_sound: Some("low.mp3".into()), audio: true,
            ha_sign_in: Some(HaCode { code: "c".into(), client_id: "http://localhost".into(), base_url: "http://ha.example.test:8123".into() }),
            ha_entities: Some(3),
            macs: vec!["02:00:5e:10:00:ff".into()],
            wallpaper: Some("ab12".into()),
            screen: true,
            screen_keep: true,
        };
        assert_eq!(serde_json::to_value(edits).unwrap(), serde_json::from_str::<serde_json::Value>(include_str!("../../contract/settings-edits.json")).unwrap());

        let report: Report = serde_json::from_str(include_str!("../../contract/settings-report.json")).unwrap();
        assert_eq!(report.fields, [Field {
            key: "nightBrightness".into(), section: "Screen".into(), label: "Night brightness".into(), kind: "number".into(), value: "5".into(),
            unit: "%".into(), options: vec![Choice { value: "5".into(), label: "Five".into() }], min: Some(1), max: Some(100),
        }]);
        assert_eq!((report.applied, report.error.as_deref()), (7, Some("Need urgent low < low < high")));
        assert_eq!(report.status, Some(Status {
            glucose: "5.2".into(), unit: "mmol/L".into(), trend: "→".into(), level: "ok".into(), muted: true, mute: "Muted until 07:00".into(),
            alarms: "Alarms on".into(), brightness: 40, lux: Some(12.5), ha: "Signed in".into(),
        }));
        let found = report.ha_entities.unwrap();
        assert_eq!((found.request, found.error.as_deref()), (3, Some("Home Assistant can't be reached")));
        assert_eq!((found.devices[0].id.as_str(), found.devices[0].name.as_str()), ("light.desk", "Desk"));
    }
}
