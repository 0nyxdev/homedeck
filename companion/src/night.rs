//! The game night friends plan: someone proposes a time, and it is on once everyone they asked has said yes. It is
//! part of the wheel's [`crate::wheel::Doc`], so it reaches the others the same way. There is one at a time.

use crate::action::Action;
use crate::wheel::{Seat, Wheel};
use serde::{Deserialize, Serialize};
use std::collections::{BTreeMap, BTreeSet};
use std::time::{SystemTime, UNIX_EPOCH};
use windows::Win32::Foundation::{FILETIME, SYSTEMTIME};
use windows::Win32::System::Time::{FileTimeToSystemTime, SystemTimeToFileTime, SystemTimeToTzSpecificLocalTimeEx, TzSpecificLocalTimeToSystemTimeEx};

const MAX_GUESTS: usize = 16;
const HOUR: u64 = 3_600_000;
/// It is over, and makes room for the next one, this long after it started.
const SHOWN: u64 = 6 * HOUR;
const LENGTH: u64 = 3 * HOUR;
const FAR: u64 = 366 * 24 * HOUR;

/// Someone may change their mind: the higher `rev` counts.
#[derive(Clone, Debug, Default, PartialEq, Serialize, Deserialize)]
pub struct Answer {
    yes: bool,
    rev: u64,
}

/// The higher (`n`, `by`) wins whole; the same one seen twice gathers answers.
#[derive(Clone, Debug, Default, PartialEq, Serialize, Deserialize)]
pub struct Night {
    n: u64,
    /// Who proposed it, or called it off.
    by: String,
    /// Milliseconds since 1970; 0 when there is none.
    at: u64,
    /// Who was in the group then. Whoever joins later doesn't hold it up.
    asked: BTreeSet<String>,
    answers: BTreeMap<String, Answer>,
}

impl Night {
    fn sound(&self) -> bool {
        self.asked.len() <= MAX_GUESTS && self.answers.len() <= MAX_GUESTS && self.at <= now() + 2 * FAR
    }

    pub fn merge(&mut self, other: &Night) {
        if !other.sound() {
            return;
        }
        if (other.n, &other.by) > (self.n, &self.by) {
            *self = other.clone();
        } else if (other.n, &other.by) == (self.n, &self.by) {
            for (who, theirs) in &other.answers {
                let newer = self.answers.get(who).is_none_or(|ours| (theirs.rev, !theirs.yes) > (ours.rev, !ours.yes));
                if newer && (self.answers.contains_key(who) || self.answers.len() < MAX_GUESTS) {
                    self.answers.insert(who.clone(), theirs.clone());
                }
            }
        }
    }

    /// Nothing, but newer than this one.
    pub fn cleared(&self, by: &str) -> Night {
        Night { n: self.n + 1, by: by.into(), ..Default::default() }
    }

    fn current(&self) -> bool {
        self.at != 0 && self.at + SHOWN > now()
    }
}

fn now() -> u64 {
    SystemTime::now().duration_since(UNIX_EPOCH).map_or(0, |t| t.as_millis() as u64)
}

/// What the Show draws.
#[derive(Serialize)]
pub struct View {
    pub me: String,
    /// Those asked, or everyone in the group while nothing is planned. This one first.
    pub people: Vec<Guest>,
    pub night: Option<Plan>,
}

#[derive(Serialize)]
pub struct Guest {
    pub id: String,
    pub name: String,
    pub answer: Option<bool>,
}

#[derive(Serialize)]
pub struct Plan {
    /// Another one for each proposal.
    pub id: String,
    pub at: u64,
    pub by: String,
    /// "asked" until everyone has answered, "on" once all said yes, and "off" when someone can't.
    pub state: &'static str,
}

impl View {
    pub fn mine(&self) -> Option<bool> {
        self.people.iter().find(|g| g.id == self.me)?.answer
    }

    /// How far it has come, in words.
    pub fn said(&self) -> String {
        let Some(plan) = &self.night else { return "Nothing is planned.".into() };
        let name = |id: &str| match self.people.iter().find(|g| g.id == id) {
            _ if id == self.me => "You".to_string(),
            Some(g) if !g.name.is_empty() => g.name.clone(),
            _ => "Someone".into(),
        };
        let those = |answer| self.people.iter().filter(|g| g.answer == answer).map(|g| name(&g.id)).collect::<Vec<_>>();
        match plan.state {
            "on" => "It's on! Everyone's in.".into(),
            "off" => format!("{} can't make it.", those(Some(false)).join(" and ")),
            _ => format!("{} asked. Waiting for {}.", name(&plan.by), those(None).into_iter().map(|n| if n == "You" { "you".into() } else { n }).collect::<Vec<_>>().join(", ")),
        }
    }
}

impl Wheel {
    pub fn night(&self) -> View {
        let (me, seats, night) = (self.me(), self.people(), self.doc().night);
        let current = night.current();
        let guest = |s: Seat| Guest { answer: night.answers.get(&s.id).filter(|_| current).map(|a| a.yes), id: s.id, name: s.name };
        let people: Vec<Guest> = seats.into_iter()
            .filter(|s| !current || night.asked.contains(&s.id) || night.answers.contains_key(&s.id)).map(guest).collect();
        let state = if people.iter().any(|g| g.answer == Some(false)) { "off" }
            else if people.iter().all(|g| g.answer == Some(true)) { "on" }
            else { "asked" };
        let plan = current.then(|| Plan { id: format!("{}-{}", night.n, night.by.get(..8).unwrap_or(&night.by)), at: night.at, by: night.by, state });
        View { me, people, night: plan }
    }

    /// Asks everyone in the group, in place of what was planned. Whoever proposes it is in.
    pub fn propose_night(&self, at: u64) -> bool {
        if at <= now() || at > now() + FAR {
            return false;
        }
        let asked: BTreeSet<String> = self.people().into_iter().map(|s| s.id).take(MAX_GUESTS).collect();
        self.edit_night(|night, me| {
            *night = Night { at, asked, answers: [(me.into(), Answer { yes: true, rev: 1 })].into(), ..night.cleared(me) };
            true
        })
    }

    pub fn answer_night(&self, yes: bool) -> bool {
        self.edit_night(|night, me| {
            let old = night.answers.get(me).cloned().unwrap_or_default();
            let can = night.current() && (old.rev == 0 || old.yes != yes);
            if can {
                night.answers.insert(me.into(), Answer { yes, rev: old.rev + 1 });
            }
            can
        })
    }

    pub fn cancel_night(&self) -> bool {
        self.edit_night(|night, me| {
            let can = night.current();
            if can {
                *night = night.cleared(me);
            }
            can
        })
    }

    /// The website's own page for a new event, filled in. Whoever is signed in there only has to save it, and no
    /// calendar has to let HomeDeck in.
    pub fn night_calendar(&self, which: &str) -> Option<Action> {
        let view = self.night();
        let plan = view.night?;
        let names: Vec<&str> = view.people.iter().skip(1).map(|g| g.name.as_str()).filter(|n| !n.is_empty()).collect();
        let about = encode(&if names.is_empty() { String::new() } else { format!("With {}.", names.join(", ")) });
        let (from, to) = (plan.at, plan.at + LENGTH);
        let url = match which {
            "google" => {
                let short = |ms| utc(ms).replace(['-', ':'], "");
                format!("https://calendar.google.com/calendar/render?action=TEMPLATE&text=Game%20night&dates={}/{}&details={about}", short(from), short(to))
            }
            "outlook" => format!(
                "https://outlook.live.com/calendar/0/deeplink/compose?path=/calendar/action/compose&rru=addevent&subject=Game%20night&startdt={}&enddt={}&body={about}",
                encode(&utc(from)), encode(&utc(to)),
            ),
            _ => return None,
        };
        Some(Action::Url { url })
    }
}

fn encode(text: &str) -> String {
    text.bytes().map(|b| if b.is_ascii_alphanumeric() || b"-._~".contains(&b) { char::from(b).to_string() } else { format!("%{b:02X}") }).collect()
}

/// 1601, where Windows starts counting, to 1970.
const WINDOWS_EPOCH: u64 = 11_644_473_600_000;

fn date(ms: u64) -> SYSTEMTIME {
    let ticks = (ms + WINDOWS_EPOCH) * 10_000;
    let mut date = SYSTEMTIME::default();
    let _ = unsafe { FileTimeToSystemTime(&FILETIME { dwLowDateTime: ticks as u32, dwHighDateTime: (ticks >> 32) as u32 }, &mut date) };
    date
}

fn millis(date: &SYSTEMTIME) -> Option<u64> {
    let mut ticks = FILETIME::default();
    unsafe { SystemTimeToFileTime(date, &mut ticks) }.ok()?;
    ((u64::from(ticks.dwHighDateTime) << 32 | u64::from(ticks.dwLowDateTime)) / 10_000).checked_sub(WINDOWS_EPOCH)
}

/// "2027-01-08T20:00:00Z"
fn utc(ms: u64) -> String {
    let d = date(ms);
    format!("{:04}-{:02}-{:02}T{:02}:{:02}:{:02}Z", d.wYear, d.wMonth, d.wDay, d.wHour, d.wMinute, d.wSecond)
}

/// What a clock on this PC shows then, summer time included.
fn local(ms: u64) -> SYSTEMTIME {
    let mut shown = SYSTEMTIME::default();
    let _ = unsafe { SystemTimeToTzSpecificLocalTimeEx(None, &date(ms), &mut shown) };
    shown
}

fn from_local(shown: &SYSTEMTIME) -> Option<u64> {
    let mut there = SYSTEMTIME::default();
    unsafe { TzSpecificLocalTimeToSystemTimeEx(None, shown, &mut there) }.ok()?;
    millis(&there)
}

/// "2027-01-08 20:00" on this PC's clock.
pub fn parse_local(text: &str) -> Option<u64> {
    let parts: Vec<u16> = text.trim().split(['-', ' ', 'T', ':']).map(|p| p.parse().ok()).collect::<Option<_>>()?;
    let [year, month, day, hour, minute] = parts[..] else { return None };
    from_local(&SYSTEMTIME { wYear: year, wMonth: month, wDay: day, wHour: hour, wMinute: minute, ..Default::default() })
}

fn day_name(d: &SYSTEMTIME) -> String {
    const DAYS: [&str; 7] = ["Sunday", "Monday", "Tuesday", "Wednesday", "Thursday", "Friday", "Saturday"];
    const MONTHS: [&str; 12] = ["January", "February", "March", "April", "May", "June", "July", "August", "September", "October", "November", "December"];
    format!("{} {} {}", DAYS[usize::from(d.wDayOfWeek) % 7], d.wDay, MONTHS[usize::from(d.wMonth.max(1) - 1) % 12])
}

/// "Friday 8 January, 20:00", on this PC's clock.
pub fn spoken(ms: u64) -> String {
    let d = local(ms);
    format!("{}, {:02}:{:02}", day_name(&d), d.wHour, d.wMinute)
}

/// The days offered, from today, as on the Show.
pub fn days() -> Vec<String> {
    let today = millis(&local(now())).unwrap_or_default();
    (0..14).map(|n| if n == 0 { "Today".into() } else { day_name(&date(today + n * 24 * HOUR)) }).collect()
}

/// `half_hours` after midnight, `day` days from today.
pub fn on_day(day: u64, half_hours: u16) -> Option<u64> {
    let d = date(millis(&local(now()))? + day * 24 * HOUR);
    from_local(&SYSTEMTIME { wHour: half_hours / 2, wMinute: half_hours % 2 * 30, wSecond: 0, wMilliseconds: 0, ..d })
}

#[cfg(test)]
mod tests {
    use super::*;

    fn night(at: u64) -> Night {
        Night { n: 1, by: "a".into(), at, asked: ["a".into(), "b".into()].into(), ..Default::default() }
    }

    #[test]
    fn answers_settle_the_same_way_in_any_order() {
        let (mut one, mut two) = (night(now() + HOUR), night(now() + HOUR));
        two.at = one.at;
        one.answers.insert("b".into(), Answer { yes: true, rev: 1 });
        two.answers.insert("b".into(), Answer { yes: false, rev: 2 });
        two.answers.insert("a".into(), Answer { yes: true, rev: 1 });
        let (before_one, before_two) = (one.clone(), two.clone());
        one.merge(&before_two);
        two.merge(&before_one);
        assert_eq!(one, two);
        assert!(!one.answers["b"].yes, "the later answer counts");
        let called_off = one.cleared("b");
        one.merge(&called_off);
        one.merge(&two);
        assert!(!one.current(), "an old copy doesn't bring it back");
    }

    #[test]
    fn nonsense_is_refused_and_an_old_one_is_over() {
        let mut mine = Night::default();
        mine.merge(&night(u64::MAX));
        assert_eq!(mine, Night::default());
        assert!(night(now() - HOUR).current());
        assert!(!night(now() - SHOWN - 1).current());
    }

    #[test]
    fn writes_dates() {
        assert_eq!(utc(0), "1970-01-01T00:00:00Z");
        assert_eq!(utc(1_709_210_096_000), "2024-02-29T12:34:56Z");
        assert_eq!(utc(1_799_438_400_000), "2027-01-08T20:00:00Z");
        assert_eq!(encode("With Zoë & Jo."), "With%20Zo%C3%AB%20%26%20Jo.");
    }

    #[test]
    fn local_times_go_there_and_back() {
        for text in ["2027-01-08 20:00", "2027-07-09T19:30"] {
            let d = local(parse_local(text).unwrap());
            assert_eq!(format!("{}-{:02}-{:02} {}:{:02}", d.wYear, d.wMonth, d.wDay, d.wHour, d.wMinute), text.replace('T', " "));
        }
        assert_eq!(spoken(parse_local("2027-01-08 20:00").unwrap()), "Friday 8 January, 20:00");
        for bad in ["", "friday", "2027-02-31 20:00", "2027-01-08", "2027-01-08 25:00"] {
            assert_eq!(parse_local(bad), None, "{bad}");
        }
        assert_eq!(days().len(), 14);
        let d = local(on_day(3, 41).unwrap());
        assert_eq!((d.wHour, d.wMinute, day_name(&d)), (20, 30, days()[3].clone()));
    }

    #[test]
    fn says_how_far_it_has_come() {
        let guest = |id: &str, name: &str, answer| Guest { id: id.into(), name: name.into(), answer };
        let mut view = View {
            me: "a".into(),
            people: vec![guest("a", "Ann", Some(true)), guest("b", "Bo", None), guest("c", "", Some(true))],
            night: Some(Plan { id: "1-a".into(), at: 1, by: "a".into(), state: "asked" }),
        };
        assert_eq!(view.said(), "You asked. Waiting for Bo.");
        view.people[1].answer = Some(false);
        view.night.as_mut().unwrap().state = "off";
        assert_eq!(view.said(), "Bo can't make it.");
        view.night = None;
        assert_eq!(view.said(), "Nothing is planned.");
    }

    #[test]
    fn matches_the_contract() {
        let view = View {
            me: "p1".into(),
            people: vec![Guest { id: "p1".into(), name: "Ann".into(), answer: Some(true) }],
            night: Some(Plan { id: "3-p1".into(), at: 1_799_438_400_000, by: "p1".into(), state: "on" }),
        };
        assert_eq!(serde_json::to_value(view).unwrap(), serde_json::from_str::<serde_json::Value>(include_str!("../../contract/night.json")).unwrap());
    }
}
