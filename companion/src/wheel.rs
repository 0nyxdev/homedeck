//! The game wheel: a list of games a few friends share, and the round being played with it. Someone at random spins,
//! everyone votes on where it lands, and a game that is voted down sits out while someone else spins.
//!
//! Every companion holds the whole [`Doc`] and sends it to the others when it changes ([`crate::wheel_net`]). There is
//! no host: copies are merged, and [`Doc::merge`] gives the same answer in any order, so they always end up equal.

use crate::{games, pairing};
use serde::{Deserialize, Serialize};
use std::collections::{BTreeMap, BTreeSet, HashMap};
use std::sync::{Arc, Mutex, MutexGuard};
use std::time::{Duration, Instant};

const MAX_GAMES: usize = 200;
const MAX_PEOPLE: usize = 16;
const MAX_NAME: usize = 60;
/// The Show polls a few times a second while its wheel page is open.
const HERE: Duration = Duration::from_secs(3);
/// The others say so every few seconds while theirs is.
const PEER_HERE: Duration = Duration::from_secs(9);
pub const PEER_ONLINE: Duration = Duration::from_secs(50);
/// How long the spinner has to spin before anyone may do it for them.
const SPINNER_AWAY: Duration = Duration::from_secs(15);
/// The Show spends about the first 11 s of this on the spin and the reveal.
const VOTE_TIME: Duration = Duration::from_secs(45);
/// The voted-down game is shown leaving before the next spinner is drawn.
const FAILED_SHOWN: Duration = Duration::from_millis(3_000);
const ABANDONED: Duration = Duration::from_secs(120);

/// One game on the shared list. The newer (`rev`, `by`) wins; removed ones stay as `gone`, or another copy would
/// bring them back.
#[derive(Clone, Debug, Default, PartialEq, Serialize, Deserialize)]
pub struct Entry {
    pub name: String,
    /// Its Steam app id: 0 when someone said it isn't on Steam, None when not looked up yet.
    #[serde(default)]
    pub steam: Option<u32>,
    #[serde(default)]
    pub gone: bool,
    rev: u64,
    by: String,
}

#[derive(Clone, Debug, Default, PartialEq, Serialize, Deserialize)]
pub struct Person {
    pub name: String,
    #[serde(default)]
    pub gone: bool,
    rev: u64,
}

/// A game as it was when it went on the wheel, so an edit to the list can't move the slices under a spin.
#[derive(Clone, Debug, Default, PartialEq, Serialize, Deserialize)]
pub struct Slice {
    pub id: String,
    pub name: String,
    #[serde(default)]
    pub steam: u32,
}

/// Where the round is. The higher (`n`, `by`) wins whole; the same one seen twice only gathers votes.
#[derive(Clone, Debug, Default, PartialEq, Serialize, Deserialize)]
pub struct Round {
    n: u64,
    by: String,
    /// Empty between games.
    pub players: Vec<String>,
    pub spinner: String,
    pub slices: Vec<Slice>,
    /// Which slice it lands on, once spun, and how far across that slice (0 to 1).
    pub pick: Option<usize>,
    pub land: f32,
    pub votes: BTreeMap<String, bool>,
    /// Voting ran out of time: whoever hasn't voted doesn't count.
    closed: bool,
    /// Voted down since the lobby.
    pub out: BTreeSet<String>,
}

impl Round {
    fn newer_than(&self, other: &Round) -> bool {
        (self.n, &self.by) > (other.n, &other.by)
    }

    /// Whether the game was voted in, once that can't change any more.
    pub fn outcome(&self) -> Option<bool> {
        self.pick?;
        let yes = self.votes.values().filter(|v| **v).count();
        let no = self.votes.len() - yes;
        let needed = self.players.len() / 2 + 1;
        if self.closed {
            Some(yes > no)
        } else if yes >= needed {
            Some(true)
        } else if self.players.len() - no < needed {
            Some(false)
        } else {
            None
        }
    }

    /// Nothing another copy sends may point outside itself.
    fn sound(&self) -> bool {
        self.pick.is_none_or(|p| p < self.slices.len())
            && self.land.is_finite()
            && self.slices.len() <= MAX_GAMES
            && self.players.len() <= MAX_PEOPLE
            && self.votes.keys().all(|v| self.players.contains(v))
    }
}

#[derive(Clone, Debug, Default, PartialEq, Serialize, Deserialize)]
pub struct Doc {
    pub games: BTreeMap<String, Entry>,
    pub people: BTreeMap<String, Person>,
    pub round: Round,
    /// Older companions leave it out, and skip it.
    #[serde(default)]
    pub night: crate::night::Night,
}

impl Doc {
    /// Takes in another copy. Returns whether anything here changed.
    pub fn merge(&mut self, other: &Doc) -> bool {
        let before = self.clone();
        for (id, theirs) in &other.games {
            let newer = self.games.get(id).is_none_or(|ours| (theirs.rev, &theirs.by) > (ours.rev, &ours.by));
            if newer && (self.games.contains_key(id) || self.games.len() < MAX_GAMES * 4) {
                self.games.insert(id.clone(), Entry { name: tidy(&theirs.name), ..theirs.clone() });
            }
        }
        for (id, theirs) in &other.people {
            let newer = self.people.get(id).is_none_or(|ours| theirs.rev > ours.rev);
            if newer && (self.people.contains_key(id) || self.people.len() < MAX_PEOPLE * 4) {
                self.people.insert(id.clone(), Person { name: tidy(&theirs.name), ..theirs.clone() });
            }
        }
        if other.round.sound() {
            if other.round.newer_than(&self.round) {
                self.round = other.round.clone();
            } else if !self.round.newer_than(&other.round) {
                for (who, yes) in &other.round.votes {
                    if self.round.players.contains(who) {
                        self.round.votes.entry(who.clone()).or_insert(*yes);
                    }
                }
            }
        }
        self.night.merge(&other.night);
        *self != before
    }

    fn listed(&self) -> impl Iterator<Item = (&String, &Entry)> {
        self.games.iter().filter(|(_, g)| !g.gone)
    }

    fn slices(&self) -> Vec<Slice> {
        self.listed().take(MAX_GAMES).map(|(id, g)| Slice { id: id.clone(), name: g.name.clone(), steam: g.steam.unwrap_or(0) }).collect()
    }
}

/// One line, no control characters, not too long.
pub fn tidy(name: &str) -> String {
    let one_line: String = name.chars().filter(|c| !c.is_control()).take(MAX_NAME).collect();
    one_line.trim().to_string()
}

fn random() -> u64 {
    let mut bytes = [0u8; 8];
    // Windows' generator doesn't fail in practice; a zero would only make a dull spin.
    let _ = getrandom::fill(&mut bytes);
    u64::from_le_bytes(bytes)
}

pub fn random_hex<const N: usize>() -> String {
    let mut bytes = [0u8; N];
    getrandom::fill(&mut bytes).expect("Windows random numbers");
    hex::encode(bytes)
}

/// What is kept between runs.
#[derive(Clone, Default, Serialize, Deserialize)]
struct Saved {
    /// This companion's iroh key, in hex. Its public half is who it is to the others.
    key: String,
    /// What the group shares; None until one is made or joined, and until then nothing goes over the network.
    group: Option<String>,
    doc: Doc,
}

struct Peer {
    heard: Instant,
    here: Option<Instant>,
}

#[derive(Default)]
struct Inner {
    saved: Saved,
    me: String,
    /// When the Show last asked for the wheel: its page is open.
    asked: Option<Instant>,
    peers: HashMap<String, Peer>,
    /// The round these two are about, by its (n, by).
    shown: (u64, String),
    since: Option<Instant>,
    decided: Option<Instant>,
    dirty: bool,
}

impl Inner {
    fn here(&self) -> bool {
        self.asked.is_some_and(|t| t.elapsed() < HERE)
    }

    /// Everyone with the wheel open, this one's Show included, in an order all copies agree on.
    fn active(&self) -> Vec<String> {
        let near = self.peers.iter().filter(|(id, p)| {
            p.here.is_some_and(|t| t.elapsed() < PEER_HERE) && self.saved.doc.people.get(*id).is_some_and(|p| !p.gone)
        });
        let mut ids: Vec<String> = near.map(|(id, _)| id.clone()).chain(self.here().then(|| self.me.clone())).collect();
        ids.sort();
        ids.truncate(MAX_PEOPLE);
        ids
    }

    /// Notes when the round last moved on, by this PC's own clock: the others' clocks may be wrong.
    fn follow(&mut self) {
        let round = &self.saved.doc.round;
        let key = (round.n, round.by.clone());
        if self.since.is_none() || self.shown != key {
            self.shown = key;
            self.since = Some(Instant::now());
            self.decided = None;
        }
        if self.decided.is_none() && round.outcome().is_some() {
            self.decided = Some(Instant::now());
        }
    }

    fn age(&self) -> Duration {
        self.since.map_or(Duration::ZERO, |t| t.elapsed())
    }

    fn advance(&mut self, change: impl FnOnce(&mut Round)) {
        let me = self.me.clone();
        let round = &mut self.saved.doc.round;
        change(round);
        round.n += 1;
        round.by = me;
    }

    /// Draws who spins, and puts every game that isn't out on the wheel.
    fn draw(&mut self, mut out: BTreeSet<String>) -> bool {
        let players = self.active();
        let all = self.saved.doc.slices();
        if players.is_empty() || all.is_empty() {
            return false;
        }
        let mut slices: Vec<Slice> = all.iter().filter(|s| !out.contains(&s.id)).cloned().collect();
        if slices.is_empty() {
            // Everything has been voted down. Start over rather than stop.
            out.clear();
            slices = all;
        }
        for i in (1..slices.len()).rev() {
            slices.swap(i, (random() % (i as u64 + 1)) as usize);
        }
        let spinner = players[(random() % players.len() as u64) as usize].clone();
        self.advance(|r| *r = Round { n: r.n, players, spinner, slices, out, ..Default::default() });
        true
    }

    fn lobby(&mut self) {
        self.advance(|r| *r = Round { n: r.n, ..Default::default() });
    }

    /// What has to happen without anyone tapping. Every copy would do the same, so they take turns by rank; if two
    /// still do it at once, merging keeps one.
    fn tick(&mut self) -> bool {
        self.follow();
        let round = &self.saved.doc.round;
        if round.players.is_empty() {
            return false;
        }
        let active = self.active();
        if active.is_empty() {
            let abandoned = self.age() > ABANDONED;
            if abandoned {
                self.lobby();
            }
            return abandoned;
        }
        let Some(rank) = active.iter().position(|id| *id == self.me) else { return false };
        let turn = Duration::from_secs(2) * rank as u32;
        match round.outcome() {
            None if round.pick.is_some() && self.age() > VOTE_TIME + turn => {
                self.advance(|r| r.closed = true);
                true
            }
            Some(false) if self.decided.is_some_and(|t| t.elapsed() > FAILED_SHOWN + turn) => {
                let mut out = round.out.clone();
                out.extend(round.pick.map(|p| round.slices[p].id.clone()));
                if !self.draw(out) {
                    self.lobby();
                }
                true
            }
            _ => false,
        }
    }
}

/// What the Show draws.
#[derive(Serialize)]
#[serde(rename_all = "camelCase")]
pub struct View {
    me: String,
    /// Whether it is shared with anyone yet.
    group: bool,
    people: Vec<Seat>,
    /// What is on the wheel: the whole list between games.
    slices: Vec<Slice>,
    round: Option<RoundView>,
}

#[derive(Clone, Serialize)]
pub struct Seat {
    pub id: String,
    pub name: String,
    /// Has the wheel open.
    pub here: bool,
    /// Their companion is running.
    pub online: bool,
}

#[derive(Serialize)]
#[serde(rename_all = "camelCase")]
struct RoundView {
    /// Changes each time the round moves on.
    n: String,
    /// How long ago it did.
    age_ms: u64,
    players: Vec<String>,
    spinner: String,
    can_spin: bool,
    pick: Option<usize>,
    land: f32,
    votes: BTreeMap<String, bool>,
    vote_ms: u64,
    outcome: Option<bool>,
    decided_ms: u64,
    /// "installed", "store" when only its Steam page can be opened, or "" when there is nothing to open.
    launch: &'static str,
}

/// A game as the window lists it.
pub struct Listed {
    pub id: String,
    pub name: String,
    pub steam: Option<u32>,
}

#[derive(Default)]
pub struct Wheel {
    inner: Mutex<Inner>,
    /// Told of every change here that the others should hear about.
    pub changed: tokio::sync::watch::Sender<u64>,
    /// What the same friends draw for each other.
    pub nerdochat: crate::nerdochat::NerdoChat,
}

impl Wheel {
    pub fn load() -> Arc<Wheel> {
        let read = std::fs::read(file()).ok().map(|b| serde_json::from_slice::<Saved>(&b));
        if let Some(Err(_)) = read {
            // Unreadable: keep it to be looked at rather than write over it.
            let _ = std::fs::rename(file(), file().with_extension("bad"));
        }
        let mut wheel = Wheel::from(read.and_then(Result::ok).unwrap_or_default());
        wheel.nerdochat = crate::nerdochat::NerdoChat::load();
        Arc::new(wheel)
    }

    fn from(mut saved: Saved) -> Wheel {
        let mut dirty = false;
        if key_bytes(&saved.key).is_none() {
            saved.key = random_hex::<32>();
            dirty = true;
        }
        let me = iroh::SecretKey::from_bytes(&key_bytes(&saved.key).unwrap_or_default()).public().to_string();
        let inner = Inner { saved, me, dirty, ..Default::default() };
        Wheel { inner: Mutex::new(inner), ..Default::default() }
    }

    /// Moves rounds along and writes changes down, for as long as the companion runs.
    pub fn run(self: &Arc<Self>) {
        // Repair the spelling and store link on older imported wheel entries.
        self.edit(|inner| {
            let mut changed = false;
            for game in inner.saved.doc.games.values_mut() {
                if !game.gone && (game.name.eq_ignore_ascii_case("Bro Force") || game.name.eq_ignore_ascii_case("Broforce"))
                    && (game.name != "Broforce" || game.steam != Some(274190))
                {
                    game.name = "Broforce".into();
                    game.steam = Some(274190);
                    game.rev += 1;
                    game.by = inner.me.clone();
                    changed = true;
                }
            }
            changed
        });
        // Those added while Steam couldn't be reached.
        self.look_up(self.list().into_iter().filter(|g| g.steam.is_none()).map(|g| (g.id, g.name)).collect());
        let wheel = self.clone();
        std::thread::spawn(move || loop {
            std::thread::sleep(Duration::from_millis(250));
            wheel.edit(Inner::tick);
            let save = {
                let mut inner = wheel.lock();
                std::mem::take(&mut inner.dirty).then(|| inner.saved.clone())
            };
            if let Some(json) = save.and_then(|s| serde_json::to_vec(&s).ok()) {
                if pairing::write_file(&file(), json).is_err() {
                    wheel.lock().dirty = true; // try again
                }
            }
        });
    }

    fn lock(&self) -> MutexGuard<'_, Inner> {
        self.inner.lock().unwrap_or_else(|e| e.into_inner())
    }

    /// Makes a change; when `f` says it did, it is saved and sent on.
    fn edit(&self, f: impl FnOnce(&mut Inner) -> bool) -> bool {
        let mut inner = self.lock();
        let done = f(&mut inner);
        if done {
            inner.follow();
            inner.dirty = true;
            drop(inner);
            self.changed.send_modify(|n| *n += 1);
        }
        done
    }

    // ---- The Show ----

    /// Asking counts as having the page open.
    pub fn view(&self) -> View {
        let was_here = {
            let mut inner = self.lock();
            let was = inner.here();
            inner.asked = Some(Instant::now());
            was
        };
        if !was_here {
            self.changed.send_modify(|n| *n += 1);
        }
        let inner = self.lock();
        let round = &inner.saved.doc.round;
        let playing = !round.players.is_empty();
        let slices = if playing { round.slices.clone() } else { inner.saved.doc.slices() };
        let round = playing.then(|| RoundView {
            n: format!("{}-{}", round.n, round.by.get(..8).unwrap_or_default()),
            age_ms: inner.age().as_millis() as u64,
            players: round.players.clone(),
            spinner: round.spinner.clone(),
            can_spin: inner.can_spin(),
            pick: round.pick,
            land: round.land,
            votes: round.votes.clone(),
            vote_ms: VOTE_TIME.as_millis() as u64,
            outcome: round.outcome(),
            decided_ms: inner.decided.map_or(0, |t| t.elapsed().as_millis() as u64),
            launch: round.pick.map_or("", |p| {
                let s = &round.slices[p];
                if games::installed(&s.name, s.steam).is_some() { "installed" } else if s.steam != 0 { "store" } else { "" }
            }),
        });
        View { me: inner.me.clone(), group: inner.saved.group.is_some(), people: inner.seats(), slices, round }
    }

    /// Stops counting this Show as on the page, without waiting for it to go quiet.
    pub fn left(&self) {
        self.lock().asked = None;
        self.changed.send_modify(|n| *n += 1);
    }

    /// From the lobby, or "Spin again" after a vote that passed, which keeps out what was voted down.
    pub fn start(&self) -> bool {
        self.edit(|i| {
            let round = &i.saved.doc.round;
            match (round.players.is_empty(), round.outcome()) {
                (true, _) => i.draw(BTreeSet::new()),
                // Only rejected games sit out. A game voted in stays eligible for the next spin.
                (_, Some(true)) => i.draw(round.out.clone()),
                _ => false,
            }
        })
    }

    pub fn spin(&self) -> bool {
        self.edit(|i| {
            if !i.can_spin() {
                return false;
            }
            let pick = (random() % i.saved.doc.round.slices.len() as u64) as usize;
            // Kept off the lines between slices, so nobody argues about where it stopped.
            let land = 0.12 + 0.76 * (random() % 1_000) as f32 / 1_000.0;
            i.advance(|r| (r.pick, r.land) = (Some(pick), land));
            true
        })
    }

    pub fn vote(&self, yes: bool) -> bool {
        self.edit(|i| {
            let me = i.me.clone();
            let round = &mut i.saved.doc.round;
            let allowed = round.pick.is_some() && round.outcome().is_none() && round.players.contains(&me) && !round.votes.contains_key(&me);
            if allowed {
                round.votes.insert(me, yes);
            }
            allowed
        })
    }

    pub fn finish(&self) -> bool {
        self.edit(|i| {
            let playing = !i.saved.doc.round.players.is_empty();
            if playing {
                i.lobby();
            }
            playing
        })
    }

    pub fn picked(&self) -> Option<Slice> {
        let inner = self.lock();
        let round = &inner.saved.doc.round;
        round.pick.map(|p| round.slices[p].clone())
    }

    // ---- The list, from any companion ----

    pub fn list(&self) -> Vec<Listed> {
        let mut games: Vec<Listed> = self.lock().saved.doc.listed()
            .map(|(id, g)| Listed { id: id.clone(), name: g.name.clone(), steam: g.steam }).collect();
        games.sort_by_cached_key(|g| g.name.to_lowercase());
        games
    }

    /// Adds games the list doesn't have yet, and looks them up on Steam in the background. Returns how many.
    pub fn add(self: &Arc<Self>, names: impl IntoIterator<Item = String>) -> usize {
        let mut added = Vec::new();
        self.edit(|i| {
            let me = i.me.clone();
            for name in names {
                let name = tidy(&name);
                let known = i.saved.doc.listed().any(|(_, g)| g.name.to_lowercase() == name.to_lowercase());
                if name.is_empty() || known || i.saved.doc.listed().count() >= MAX_GAMES {
                    continue;
                }
                let id = random_hex::<8>();
                i.saved.doc.games.insert(id.clone(), Entry { name: name.clone(), rev: 1, by: me.clone(), ..Default::default() });
                added.push((id, name));
            }
            !added.is_empty()
        });
        let count = added.len();
        self.look_up(added);
        count
    }

    fn look_up(self: &Arc<Self>, games: Vec<(String, String)>) {
        if games.is_empty() {
            return;
        }
        let wheel = self.clone();
        std::thread::spawn(move || {
            games::wait_for_scan();
            for (id, name) in games {
                if let Some(app) = games::steam_app(&name) {
                    // Unless someone set it, renamed it or removed it in the meantime.
                    wheel.change(&id, |g| (g.steam.is_none() && g.name == name).then(|| g.steam = Some(app)).is_some());
                }
            }
        });
    }

    fn change(&self, id: &str, f: impl FnOnce(&mut Entry) -> bool) -> bool {
        self.edit(|i| {
            let me = i.me.clone();
            let Some(g) = i.saved.doc.games.get_mut(id).filter(|g| !g.gone) else { return false };
            let done = f(g);
            if done {
                g.rev += 1;
                g.by = me;
            }
            done
        })
    }

    pub fn remove(&self, id: &str) -> bool {
        self.change(id, |g| {
            g.gone = true;
            true
        })
    }

    /// `link` is a Steam store address or an app id; blank looks the new name up again.
    pub fn update(self: &Arc<Self>, id: &str, name: &str, link: &str) -> Result<(), &'static str> {
        let name = tidy(name);
        if name.is_empty() {
            return Err("Give the game a name.");
        }
        let steam = match link.trim() {
            "" => None,
            link => Some(app_id(link).ok_or("That isn't a Steam store link. It looks like store.steampowered.com/app/274190.")?),
        };
        self.change(id, |g| {
            (g.name, g.steam) = (name.clone(), steam);
            true
        });
        if steam.is_none() {
            self.look_up(vec![(id.to_string(), name)]);
        }
        Ok(())
    }

    /// Changes what is planned; `f` also gets who this is.
    pub fn edit_night(&self, f: impl FnOnce(&mut crate::night::Night, &str) -> bool) -> bool {
        self.edit(|i| f(&mut i.saved.doc.night, &i.me))
    }

    // ---- People and the group ----

    pub fn people(&self) -> Vec<Seat> {
        self.lock().seats()
    }

    pub fn me(&self) -> String {
        self.lock().me.clone()
    }

    pub fn name(&self) -> String {
        let inner = self.lock();
        inner.saved.doc.people.get(&inner.me).map(|p| p.name.clone()).unwrap_or_default()
    }

    pub fn set_name(&self, name: &str) -> bool {
        let name = tidy(name);
        !name.is_empty() && self.edit(|i| {
            let me = i.me.clone();
            let person = i.saved.doc.people.entry(me).or_default();
            let changed = person.name != name;
            if changed {
                *person = Person { name: name.clone(), gone: false, rev: person.rev + 1 };
            }
            changed
        })
    }

    pub fn group(&self) -> Option<String> {
        self.lock().saved.group.clone()
    }

    pub fn key(&self) -> [u8; 32] {
        key_bytes(&self.lock().saved.key).unwrap_or_default()
    }

    /// What a friend pastes to join: who to call, and the secret that lets them in. Makes the group the first time.
    pub fn invite(&self) -> String {
        self.edit(|i| {
            let new = i.saved.group.is_none();
            if new {
                i.saved.group = Some(random_hex::<16>());
            }
            i.saved.doc.people.entry(i.me.clone()).or_default();
            new
        });
        let inner = self.lock();
        format!("{}-{}", inner.me, inner.saved.group.as_deref().unwrap_or_default())
    }

    /// Takes up the group's list in place of this one's.
    pub fn join(&self, code: &str) -> Result<(), &'static str> {
        let bad = "That isn't an invite code. Copy it again from a friend's companion.";
        let (host, secret) = code.trim().split_once('-').ok_or(bad)?;
        if key_bytes(host).is_none() || host.parse::<iroh::EndpointId>().is_err() || secret.len() != 32 || hex::decode(secret).is_err() {
            return Err(bad);
        }
        let (host, secret) = (host.to_lowercase(), secret.to_lowercase());
        self.edit(|i| {
            if host == i.me || i.saved.group.as_ref() == Some(&secret) {
                return false;
            }
            let me = i.me.clone();
            let mut mine = i.saved.doc.people.remove(&me).unwrap_or_default();
            (mine.gone, mine.rev) = (false, mine.rev + 1);
            // The host's name arrives with their list; until then they are only somebody to call.
            i.saved.doc = Doc { people: [(me, mine), (host.clone(), Person::default())].into(), ..Default::default() };
            i.saved.group = Some(secret);
            i.peers.clear();
            self.nerdochat.clear();
            true
        }).then_some(()).ok_or("You're already in that group.")
    }

    /// Tells the others, then keeps the list as this PC's own. [`Self::forget`] follows once they have heard.
    pub fn say_goodbye(&self) {
        self.edit(|i| {
            let me = i.me.clone();
            let person = i.saved.doc.people.entry(me).or_default();
            (person.gone, person.rev) = (true, person.rev + 1);
            true
        });
    }

    pub fn forget(&self) {
        self.edit(|i| {
            let me = i.me.clone();
            i.saved.group = None;
            i.saved.doc.people.retain(|id, _| *id == me);
            if let Some(p) = i.saved.doc.people.get_mut(&me) {
                (p.gone, p.rev) = (false, p.rev + 1);
            }
            i.saved.doc.round = Round { n: i.saved.doc.round.n, ..Default::default() };
            i.saved.doc.night = i.saved.doc.night.cleared(&me);
            i.peers.clear();
            self.nerdochat.clear();
            true
        });
    }

    // ---- The other companions ----

    /// Who to stay connected to.
    pub fn others(&self) -> Vec<String> {
        let inner = self.lock();
        inner.saved.doc.people.iter().filter(|(id, p)| **id != inner.me && !p.gone).map(|(id, _)| id.clone()).collect()
    }

    pub fn doc(&self) -> Doc {
        self.lock().saved.doc.clone()
    }

    pub fn here(&self) -> bool {
        self.lock().here()
    }

    /// A message from someone in the group.
    pub fn hear(&self, from: &str, here: bool, doc: Option<&Doc>) {
        self.edit(|i| {
            let now = Instant::now();
            i.peers.insert(from.to_string(), Peer { heard: now, here: here.then_some(now) });
            doc.is_some_and(|d| i.saved.doc.merge(d))
        });
    }
}

impl Inner {
    fn can_spin(&self) -> bool {
        let round = &self.saved.doc.round;
        !round.slices.is_empty() && round.pick.is_none() && round.players.contains(&self.me)
            && (round.spinner == self.me || self.age() > SPINNER_AWAY)
    }

    /// This one first, then by name.
    fn seats(&self) -> Vec<Seat> {
        let active = self.active();
        let mut seats: Vec<Seat> = self.saved.doc.people.iter().filter(|(id, p)| !p.gone || **id == self.me).map(|(id, p)| Seat {
            id: id.clone(),
            name: p.name.clone(),
            here: active.contains(id),
            online: *id == self.me || self.peers.get(id).is_some_and(|p| p.heard.elapsed() < PEER_ONLINE),
        }).collect();
        if !seats.iter().any(|s| s.id == self.me) {
            seats.push(Seat { id: self.me.clone(), name: String::new(), here: self.here(), online: true });
        }
        seats.sort_by_cached_key(|s| (s.id != self.me, s.name.to_lowercase(), s.id.clone()));
        seats
    }
}

fn file() -> std::path::PathBuf {
    pairing::data_dir().join("wheel.json")
}

fn key_bytes(hex: &str) -> Option<[u8; 32]> {
    hex::decode(hex).ok()?.try_into().ok()
}

/// "https://store.steampowered.com/app/274190/Broforce/" or just "274190"; 0 means not on Steam.
fn app_id(link: &str) -> Option<u32> {
    let digits = match link.split_once("/app/") {
        Some((_, rest)) => rest.split(|c: char| !c.is_ascii_digit()).next()?,
        None => link,
    };
    digits.parse().ok()
}

/// The names in a wheelofnames.com file.
pub fn wheel_file(json: &str) -> Option<Vec<String>> {
    let file: serde_json::Value = serde_json::from_str(json).ok()?;
    let names: Vec<String> = file["wheelConfigs"].as_array()?.iter()
        .flat_map(|w| w["entries"].as_array().into_iter().flatten())
        .filter_map(|e| e["text"].as_str().map(str::to_string)).collect();
    (!names.is_empty()).then_some(names)
}

#[cfg(test)]
mod tests {
    use super::*;

    /// Three companions with the page open, and a way to pass what one knows to the others.
    struct Friends(Vec<Arc<Wheel>>);

    impl Friends {
        fn new(games: usize) -> Friends {
            let wheels: Vec<_> = ["Ann", "Bob", "Cat"].map(|name| {
                let w = Arc::new(Wheel::from(Saved::default()));
                assert!(w.set_name(name));
                w
            }).into();
            let code = wheels[0].invite();
            // Straight into the list: add() would look them up on the real Steam.
            wheels[0].edit(|i| {
                for g in 0..games {
                    i.saved.doc.games.insert(format!("g{g}"), Entry { name: format!("Game {g}"), rev: 1, ..Default::default() });
                }
                true
            });
            wheels[1].join(&code).unwrap();
            wheels[2].join(&code).unwrap();
            for w in &wheels {
                w.view();
            }
            let f = Friends(wheels);
            f.sync();
            f.sync();
            f
        }
        fn sync(&self) {
            for from in &self.0 {
                for to in &self.0 {
                    if !Arc::ptr_eq(from, to) {
                        to.hear(&from.me(), from.here(), Some(&from.doc()));
                    }
                }
            }
            assert!(self.0.windows(2).all(|w| w[0].doc() == w[1].doc()), "every copy ends up the same");
        }
        fn round(&self) -> Round {
            self.0[0].doc().round
        }
        fn spinner(&self) -> &Arc<Wheel> {
            let round = self.round();
            self.0.iter().find(|w| w.me() == round.spinner).unwrap()
        }
        fn spin(&self) {
            assert!(self.spinner().spin());
            self.sync();
        }
        /// As if everyone had waited this long.
        fn wait(&self, by: Duration) {
            for w in &self.0 {
                let mut i = w.lock();
                i.since = i.since.map(|t| t - by);
                i.decided = i.decided.map(|t| t - by);
            }
        }
        fn tick(&self) {
            for w in &self.0 {
                w.edit(Inner::tick);
            }
            self.sync();
        }
    }

    /// Over the real network: `cargo test -- --ignored nerdochat_reaches`.
    #[test]
    #[ignore]
    fn nerdochat_reaches_a_friend_and_wait_for_one_who_was_off() {
        let [ann, bob] = ["Ann", "Bob"].map(|name| {
            let w = Arc::new(Wheel::from(Saved::default()));
            w.set_name(name);
            w
        });
        bob.join(&ann.invite()).unwrap();
        let png = || crate::nerdochat::draw(&[vec![(9, 30), (90, 60)]], None).unwrap();
        assert!(ann.send_nerdochat(3, png(), "before".into()));
        crate::wheel_net::spawn(ann.clone());
        crate::wheel_net::spawn(bob.clone());
        let wait = |what: &str, done: &dyn Fn() -> bool| {
            let until = Instant::now() + Duration::from_secs(40);
            while !done() {
                assert!(Instant::now() < until, "{what}");
                std::thread::sleep(Duration::from_millis(100));
            }
        };
        wait("the one sent while Bob was off", &|| bob.nerdochat.all().iter().any(|d| d.text == "before" && d.name == "Ann"));
        assert!(bob.send_nerdochat(4, png(), String::new()));
        wait("Bob's answer", &|| ann.nerdochat.all().len() == 2);
        bob.nerdochat_after(0);
        bob.nerdochat.enter(true);
        bob.changed.send_modify(|n| *n += 1);
        wait("Bob coming in", &|| ann.nerdochat_after(0).people.iter().any(|p| p.name == "Bob" && p.here));
        let state = |w: &Wheel| serde_json::to_value(w.night()).unwrap()["night"]["state"].clone();
        let soon = std::time::SystemTime::now().duration_since(std::time::UNIX_EPOCH).unwrap().as_millis() as u64 + 3_600_000;
        assert!(ann.propose_night(soon));
        wait("the game night", &|| state(&bob) == "asked");
        assert!(bob.answer_night(true));
        wait("Bob's yes", &|| state(&ann) == "on");
    }

    #[test]
    fn everyone_gets_the_list_and_may_change_it() {
        let f = Friends::new(3);
        assert_eq!(f.0[2].list().len(), 3);
        assert_eq!(f.0[1].people().iter().map(|s| s.name.as_str()).collect::<Vec<_>>(), ["Bob", "Ann", "Cat"]);
        assert!(f.0[2].people().iter().all(|s| s.here && s.online));
        f.0[2].remove("g1");
        f.0[1].change("g2", |g| { g.name = "Renamed".into(); true });
        f.sync();
        assert_eq!(f.0[0].list().iter().map(|g| g.name.as_str()).collect::<Vec<_>>(), ["Game 0", "Renamed"]);
    }

    #[test]
    fn two_edits_at_once_settle_the_same_way_everywhere() {
        let f = Friends::new(1);
        f.0[0].change("g0", |g| { g.name = "Left".into(); true });
        f.0[1].change("g0", |g| { g.name = "Right".into(); true });
        f.sync();
        f.sync();
        assert!(f.0[0].start() && f.0[1].start(), "both pressed Start");
        f.sync();
        assert_eq!(f.round().players.len(), 3);
    }

    #[test]
    fn a_failed_vote_takes_the_game_off_and_someone_spins_again() {
        let f = Friends::new(4);
        assert!(f.0[1].start());
        f.sync();
        let waiting = f.0.iter().find(|w| w.me() != f.round().spinner).unwrap();
        assert!(!waiting.spin(), "only the one drawn may spin");
        assert!(!waiting.vote(true), "nothing to vote on yet");
        f.spin();
        let landed = f.0[0].picked().unwrap();
        assert!(f.0[0].vote(false));
        assert!(!f.0[0].vote(true), "a vote stands");
        f.sync();
        assert_eq!(f.round().outcome(), None, "one of three isn't a majority");
        f.0[1].vote(true);
        f.0[2].vote(false);
        f.sync();
        assert_eq!(f.round().outcome(), Some(false));
        f.tick();
        assert_eq!(f.round().slices.len(), 4, "shown for a moment first");
        f.wait(FAILED_SHOWN + Duration::from_millis(100));
        f.tick();
        let next = f.round();
        assert_eq!((next.slices.len(), next.pick, next.votes.len()), (3, None, 0));
        assert!(!next.slices.contains(&landed));
        assert_eq!(f.0[0].list().len(), 4, "still on the list");
    }

    #[test]
    fn a_passed_vote_stays_until_someone_moves_on() {
        let f = Friends::new(2);
        f.0[0].start();
        f.sync();
        f.spin();
        f.0[0].vote(true);
        f.0[2].vote(true);
        f.sync();
        assert_eq!(f.round().outcome(), Some(true), "two of three is enough");
        f.wait(Duration::from_secs(60));
        f.tick();
        assert_eq!(f.round().outcome(), Some(true));
        assert!(f.0[1].finish());
        f.sync();
        assert!(f.round().players.is_empty());
    }

    #[test]
    fn votes_cast_at_the_same_moment_all_count() {
        let f = Friends::new(2);
        f.0[0].start();
        f.sync();
        f.spin();
        for w in &f.0 {
            w.vote(true);
        }
        f.sync();
        assert_eq!(f.round().votes.len(), 3);
    }

    #[test]
    fn nobody_can_hold_the_wheel_up() {
        let f = Friends::new(2);
        f.0[0].start();
        f.sync();
        f.wait(SPINNER_AWAY + Duration::from_secs(1));
        let other = f.0.iter().find(|w| w.me() != f.round().spinner).unwrap();
        assert!(other.spin(), "someone else may, once the spinner has had their time");
        f.sync();
        f.0[0].vote(true);
        f.sync();
        f.wait(VOTE_TIME + Duration::from_secs(10));
        f.tick();
        assert_eq!(f.round().outcome(), Some(true), "those who voted decide");
    }

    #[test]
    fn majorities() {
        let round = |players: usize, votes: &[bool]| Round {
            players: (0..players).map(|p| p.to_string()).collect(),
            slices: vec![Slice::default()],
            pick: Some(0),
            votes: votes.iter().enumerate().map(|(i, v)| (i.to_string(), *v)).collect(),
            ..Default::default()
        }.outcome();
        assert_eq!(round(1, &[true]), Some(true));
        assert_eq!(round(2, &[true]), None);
        assert_eq!(round(2, &[true, false]), Some(false), "a tie is not a majority");
        assert_eq!(round(3, &[true, false]), None);
        assert_eq!(round(3, &[true, false, true]), Some(true));
    }

    #[test]
    fn when_every_game_is_voted_down_they_all_come_back() {
        let f = Friends::new(1);
        f.0[0].start();
        f.sync();
        f.spin();
        for w in &f.0 {
            w.vote(false);
        }
        f.sync();
        f.wait(FAILED_SHOWN + Duration::from_millis(100));
        f.tick();
        assert_eq!((f.round().slices.len(), f.round().out.len()), (1, 0));
    }

    #[test]
    fn leaving_is_heard_by_the_others_and_keeps_the_list() {
        let f = Friends::new(2);
        f.0[2].say_goodbye();
        f.sync();
        assert_eq!(f.0[0].people().len(), 2);
        assert_eq!(f.0[0].others().len(), 1);
        f.0[2].forget();
        assert_eq!((f.0[2].list().len(), f.0[2].others().len(), f.0[2].group()), (2, 0, None));
    }

    #[test]
    fn a_game_night_is_on_once_everyone_said_yes() {
        let f = Friends::new(1);
        let view = |w: usize| serde_json::to_value(f.0[w].night()).unwrap();
        let soon = std::time::SystemTime::now().duration_since(std::time::UNIX_EPOCH).unwrap().as_millis() as u64 + 3_600_000;
        assert!(view(0)["night"].is_null());
        assert!(!f.0[0].propose_night(5), "in the past");
        assert!(f.0[0].propose_night(soon));
        f.sync();
        assert!(f.0[1].answer_night(true));
        assert!(!f.0[1].answer_night(true), "said already");
        f.sync();
        assert_eq!((view(2)["night"]["state"].clone(), view(2)["people"].as_array().unwrap().len()), ("asked".into(), 3));
        assert!(f.0[2].answer_night(false));
        f.sync();
        assert_eq!(view(0)["night"]["state"], "off");
        assert!(f.0[2].answer_night(true), "may change their mind");
        f.sync();
        assert_eq!(view(0)["night"]["state"], "on");
        let Some(crate::action::Action::Url { url }) = f.0[0].night_calendar("google") else { panic!() };
        assert!(url.starts_with("https://calendar.google.com/") && url.ends_with("With%20Bob%2C%20Cat."), "{url}");
        assert!(f.0[0].night_calendar("other").is_none());
        // Two at once: everybody ends up with the same one.
        assert!(f.0[0].propose_night(soon + 1) && f.0[1].propose_night(soon + 2));
        f.sync();
        assert_eq!(view(0)["night"], view(1)["night"]);
        assert!(f.0[1].cancel_night());
        f.sync();
        assert!(view(0)["night"].is_null());
    }

    #[test]
    fn a_list_from_an_older_companion_has_no_game_night() {
        let old: Doc = serde_json::from_str(r#"{"games":{},"people":{},"round":{"n":1,"by":"","players":[],"spinner":"","slices":[],"pick":null,"land":0,"votes":{},"closed":false,"out":[]}}"#).unwrap();
        let f = Friends::new(1);
        f.0[0].propose_night(std::time::SystemTime::now().duration_since(std::time::UNIX_EPOCH).unwrap().as_millis() as u64 + 60_000);
        f.0[0].hear("x", false, Some(&old));
        assert!(serde_json::to_value(f.0[0].night()).unwrap()["night"].is_object());
    }

    #[test]
    fn nonsense_from_another_copy_is_refused() {
        let w = Wheel::from(Saved::default());
        let mut bad = Doc::default();
        bad.round = Round { n: 9, pick: Some(3), players: vec!["x".into()], ..Default::default() };
        bad.games.insert("a".into(), Entry { name: format!("a\nb{}", "c".repeat(500)), rev: 1, ..Default::default() });
        w.hear("x", true, Some(&bad));
        let doc = w.doc();
        assert_eq!(doc.round, Round::default());
        assert_eq!(doc.games["a"].name.len(), MAX_NAME);
        assert!(doc.games["a"].name.starts_with("abc"));
        assert!(w.join("hello").is_err());
        assert!(w.join(&format!("{}-{}", "zz".repeat(32), "0".repeat(32))).is_err());
        assert!(w.join(&w.invite()).is_err(), "your own code");
    }

    #[test]
    fn reads_steam_links_and_wheel_files() {
        assert_eq!(app_id("https://store.steampowered.com/app/274190/Broforce/"), Some(274190));
        assert_eq!(app_id("274190"), Some(274190));
        assert_eq!(app_id("https://example.com"), None);
        let file = r#"{"wheelConfigs":[{"entries":[{"text":"Broforce","id":"x"},{"text":"Monaco"}]}]}"#;
        assert_eq!(wheel_file(file).unwrap(), ["Broforce", "Monaco"]);
        assert!(wheel_file("{}").is_none());
    }

    #[test]
    fn matches_the_contract() {
        let round = RoundView {
            n: "3-p1".into(), age_ms: 1200, players: vec!["p1".into()], spinner: "p1".into(), can_spin: true, pick: Some(1), land: 0.25,
            votes: BTreeMap::from([("p1".into(), true)]), vote_ms: 30_000, outcome: Some(true), decided_ms: 400, launch: "installed",
        };
        let view = View {
            me: "p1".into(),
            group: true,
            people: vec![Seat { id: "p1".into(), name: "Ann".into(), here: true, online: true }],
            slices: vec![Slice { id: "g1".into(), name: "Game".into(), steam: 20 }],
            round: Some(round),
        };
        assert_eq!(serde_json::to_value(view).unwrap(), serde_json::from_str::<serde_json::Value>(include_str!("../../contract/wheel.json")).unwrap());
    }
}
