//! The game night friends plan: someone proposes a time, and it is on once everyone they asked has said yes. It is
//! part of the wheel's [`crate::wheel::Doc`], so it reaches the others the same way. There is one at a time.

use crate::action::Action;
use crate::wheel::{Seat, Wheel};
use serde::{Deserialize, Serialize};
use std::collections::{BTreeMap, BTreeSet};
use std::time::{SystemTime, UNIX_EPOCH};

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
    me: String,
    /// Those asked, or everyone in the group while nothing is planned. This one first.
    people: Vec<Guest>,
    night: Option<Plan>,
}

#[derive(Serialize)]
struct Guest {
    id: String,
    name: String,
    answer: Option<bool>,
}

#[derive(Serialize)]
struct Plan {
    /// Another one for each proposal.
    id: String,
    at: u64,
    by: String,
    /// "asked" until everyone has answered, "on" once all said yes, and "off" when someone can't.
    state: &'static str,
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

/// "2027-01-08T20:00:00Z". The days-to-date sum is Howard Hinnant's `civil_from_days`.
fn utc(ms: u64) -> String {
    let secs = ms / 1000;
    let days = secs / 86_400 + 719_468;
    let era = days / 146_097;
    let doe = days % 146_097;
    let yoe = (doe - doe / 1460 + doe / 36_524 - doe / 146_096) / 365;
    let doy = doe - (365 * yoe + yoe / 4 - yoe / 100);
    let mp = (5 * doy + 2) / 153;
    let month = if mp < 10 { mp + 3 } else { mp - 9 };
    let year = yoe + era * 400 + u64::from(month <= 2);
    format!("{year:04}-{month:02}-{:02}T{:02}:{:02}:{:02}Z", doy - (153 * mp + 2) / 5 + 1, secs / 3600 % 24, secs / 60 % 60, secs % 60)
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
    fn matches_the_contract() {
        let view = View {
            me: "p1".into(),
            people: vec![Guest { id: "p1".into(), name: "Ann".into(), answer: Some(true) }],
            night: Some(Plan { id: "3-p1".into(), at: 1_799_438_400_000, by: "p1".into(), state: "on" }),
        };
        assert_eq!(serde_json::to_value(view).unwrap(), serde_json::from_str::<serde_json::Value>(include_str!("../../contract/night.json")).unwrap());
    }
}
