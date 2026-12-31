//! The games installed on this PC, for the Show's Games page: Steam, Epic, GOG and Ubisoft Connect.
//!
//! Scanning reads every library drive, and a sleeping one takes seconds to answer, so it runs on its own
//! thread and callers get the last result.

use crate::action::Action;
use serde::Serialize;
use std::collections::{HashMap, HashSet};
use std::path::{Path, PathBuf};
use std::sync::Mutex;
use std::time::{Duration, Instant};
use winreg::enums::{HKEY_CURRENT_USER, HKEY_LOCAL_MACHINE};
use winreg::RegKey;

/// How old a list may get before asking for it scans again.
const FRESH: Duration = Duration::from_secs(120);
/// What the Show draws covers at, near enough: it never has to shrink one itself.
const COVER: (u32, u32) = (160, 240);

#[derive(Clone, Debug, PartialEq, Serialize)]
pub struct Game {
    pub id: String,
    pub name: String,
    pub store: &'static str,
    /// Whether it has a cover to fetch.
    pub cover: bool,
    #[serde(skip)]
    pub launch: Action,
    #[serde(skip)]
    art: Option<PathBuf>,
    /// Seconds since 1970; 0 when never played or not known.
    #[serde(skip)]
    played: u64,
}

impl Game {
    fn new(id: String, name: &str, store: &'static str, target: String, art: Option<PathBuf>, played: u64) -> Game {
        Game { id, name: name.to_string(), store, cover: art.is_some(), launch: Action::Launch { target, args: String::new() }, art, played }
    }
}

#[derive(Default, Serialize)]
pub struct Games {
    /// False until the first scan is done.
    ready: bool,
    games: Vec<Game>,
}

#[derive(Default)]
struct Library {
    games: Vec<Game>,
    scanned: Option<Instant>,
    scanning: bool,
    covers: HashMap<String, Vec<u8>>,
}

static LIBRARY: Mutex<Option<Library>> = Mutex::new(None);

fn library<R>(f: impl FnOnce(&mut Library) -> R) -> R {
    f(LIBRARY.lock().unwrap_or_else(|e| e.into_inner()).get_or_insert_default())
}

/// The last list, most recently played first. Starts a new scan when it is getting old.
pub fn list() -> Games {
    refresh();
    library(|l| Games { ready: l.scanned.is_some(), games: l.games.clone() })
}

fn refresh() {
    library(|l| {
        if !l.scanning && l.scanned.is_none_or(|t| t.elapsed() > FRESH) {
            l.scanning = true;
            std::thread::spawn(|| {
                let found = std::panic::catch_unwind(scan).ok();
                library(|l| {
                    if let Some(games) = found {
                        l.games = games;
                    }
                    l.scanned = Some(Instant::now());
                });
                // Made ahead, so the one thread that serves the Show never waits for a picture.
                for id in library(|l| l.games.iter().filter(|g| g.cover).map(|g| g.id.clone()).collect::<Vec<_>>()) {
                    let _ = std::panic::catch_unwind(|| cover(&id));
                }
                library(|l| l.scanning = false);
            });
        }
    })
}

pub fn find(id: &str) -> Option<Game> {
    library(|l| l.games.iter().find(|g| g.id == id).cloned())
}

/// A game's cover as a small JPEG, kept once made.
pub fn cover(id: &str) -> Option<Vec<u8>> {
    if let Some(jpeg) = library(|l| l.covers.get(id).cloned()) {
        return Some(jpeg);
    }
    let jpeg = shrink(&find(id)?.art?)?;
    library(|l| l.covers.insert(id.to_string(), jpeg.clone()));
    Some(jpeg)
}

/// Waits for the first scan, for a little while.
pub fn wait_for_scan() {
    for _ in 0..40 {
        if list().ready {
            return;
        }
        std::thread::sleep(Duration::from_millis(250));
    }
}

/// How well an installed or store game's name fits what someone typed; None when it's another game.
/// "Schedule 1" is "Schedule I", "Warhammer Vermintide" is "Warhammer: Vermintide 2", "Broforxe" is "Broforce".
fn fits(typed: &str, name: &str) -> Option<usize> {
    let words = |s: &str| -> Vec<String> {
        let clean: String = s.to_lowercase().chars().filter(|c| *c != '\'' && *c != '’')
            .map(|c| if c.is_alphanumeric() { c } else { ' ' }).collect();
        let number = |w: &str| match w { "i" => "1".into(), "ii" => "2".into(), "iii" => "3".into(), "iv" => "4".into(), w => w.to_string() };
        clean.split_whitespace().map(number).collect()
    };
    let (typed, name) = (words(typed), words(name));
    let (joined, whole) = (typed.concat(), name.concat());
    if joined.is_empty() {
        return None;
    }
    if joined == whole {
        return Some(0);
    }
    // Every word typed is there, in order; the fewer others, the better.
    let mut rest = name.iter();
    if typed.iter().all(|w| rest.any(|n| n == w)) || whole.starts_with(&joined) && joined.len() >= 6 {
        return Some(1 + name.len().saturating_sub(typed.len()));
    }
    // Only in longer names: a letter apart, "Golfie" and "Golf It!" are two games.
    (typo(&joined, &whole) <= joined.chars().count() / 8).then_some(20)
}

/// Letters to change, add or drop to turn one into the other.
fn typo(a: &str, b: &str) -> usize {
    let b: Vec<char> = b.chars().collect();
    let mut row: Vec<usize> = (0..=b.len()).collect();
    for (i, ca) in a.chars().enumerate() {
        let mut diagonal = std::mem::replace(&mut row[0], i + 1);
        for (j, cb) in b.iter().enumerate() {
            let changed = diagonal + (ca != *cb) as usize;
            diagonal = row[j + 1];
            row[j + 1] = changed.min(row[j] + 1).min(diagonal + 1);
        }
    }
    row[b.len()]
}

fn best<T>(typed: &str, games: impl IntoIterator<Item = T>, name: impl Fn(&T) -> &str) -> Option<T> {
    games.into_iter().filter_map(|g| Some((fits(typed, name(&g))?, g))).min_by_key(|(score, _)| *score).map(|(_, g)| g)
}

/// The game here that is on the wheel: by its Steam id, or by name when it has none.
pub fn installed(name: &str, steam: u32) -> Option<Game> {
    refresh();
    if steam != 0 {
        return find(&format!("steam-{steam}"));
    }
    library(|l| best(name, l.games.iter(), |g| &g.name).cloned())
}

/// Starts it if it's here, or else opens its Steam page.
pub fn launch(name: &str, steam: u32) -> Option<Action> {
    let store = || (steam != 0).then(|| Action::Launch { target: format!("steam://store/{steam}"), args: String::new() });
    installed(name, steam).map(|g| g.launch).or_else(store)
}

/// The Steam app id for a name someone typed: a game on this PC, or else what the Steam store finds.
pub fn steam_app(name: &str) -> Option<u32> {
    #[derive(serde::Deserialize)]
    struct Item { id: u32, name: String }
    #[derive(serde::Deserialize)]
    struct Found { items: Vec<Item> }
    let here = library(|l| best(name, l.games.iter().filter(|g| g.store == "Steam"), |g| &g.name).and_then(|g| g.id.strip_prefix("steam-")?.parse().ok()));
    if here.is_some() {
        return here;
    }
    let ask = crate::net::agent().get("https://store.steampowered.com/api/storesearch/").query("term", name).query("l", "english").query("cc", "US");
    let found: Found = ask.call().ok()?.body_mut().read_json().ok()?;
    best(name, found.items, |i| &i.name).map(|i| i.id)
}

/// A bigger cover for the reveal: this PC's own, or Steam's for a game that isn't here.
pub fn wheel_cover(name: &str, steam: u32) -> Option<Vec<u8>> {
    let key = format!("wheel-{steam}-{name}");
    if let Some(jpeg) = library(|l| l.covers.get(&key).cloned()) {
        return Some(jpeg);
    }
    let local = installed(name, steam).and_then(|g| g.art).and_then(|a| image::open(a).ok());
    let art = local.or_else(|| {
        let url = format!("https://cdn.cloudflare.steamstatic.com/steam/apps/{steam}/library_600x900.jpg");
        let bytes = (steam != 0).then(|| crate::net::agent().get(url).call().ok()?.body_mut().read_to_vec().ok()).flatten()?;
        image::load_from_memory(&bytes).ok()
    })?;
    let jpeg = jpeg(&art.resize_to_fill(300, 450, image::imageops::FilterType::Triangle))?;
    library(|l| l.covers.insert(key, jpeg.clone()));
    Some(jpeg)
}

fn shrink(art: &Path) -> Option<Vec<u8>> {
    jpeg(&image::open(art).ok()?.resize_to_fill(COVER.0, COVER.1, image::imageops::FilterType::Triangle))
}

fn jpeg(art: &image::DynamicImage) -> Option<Vec<u8>> {
    let mut jpeg = Vec::new();
    image::codecs::jpeg::JpegEncoder::new_with_quality(&mut jpeg, 82).encode_image(&art.to_rgb8()).ok()?;
    Some(jpeg)
}

fn scan() -> Vec<Game> {
    let steam_root = RegKey::predef(HKEY_CURRENT_USER).open_subkey(r"Software\Valve\Steam").and_then(|k| k.get_value::<String, _>("SteamPath"));
    let mut games = steam_root.map(|p| steam(Path::new(&p))).unwrap_or_default();
    let data = std::env::var_os("ProgramData").map(PathBuf::from).unwrap_or_default();
    games.extend(epic(&data.join(r"Epic\EpicGamesLauncher\Data\Manifests")));
    games.extend(gog());
    games.extend(ubisoft());
    tidy(games)
}

/// Most recently played first, then by name; each game once, whichever stores have it.
fn tidy(mut games: Vec<Game>) -> Vec<Game> {
    let mut seen = HashSet::new();
    games.retain(|g| seen.insert(g.id.clone()));
    games.sort_by_cached_key(|g| (std::cmp::Reverse(g.played), g.name.to_lowercase()));
    games
}

/// The `"key" "value"` pairs of a Valve text file, in order, ignoring its nesting.
fn pairs(vdf: &str) -> Vec<(String, String)> {
    vdf.lines()
        .filter_map(|line| {
            let (mut words, mut word, mut open, mut chars) = (Vec::new(), String::new(), false, line.chars());
            while let Some(c) = chars.next() {
                match c {
                    '"' if open => { words.push(std::mem::take(&mut word)); open = false }
                    '"' => open = true,
                    '\\' if open => word.extend(chars.next()),
                    c if open => word.push(c),
                    _ => {}
                }
            }
            let mut words = words.into_iter();
            Some((words.next()?, words.next()?))
        })
        .collect()
}

fn steam(root: &Path) -> Vec<Game> {
    let folders = std::fs::read_to_string(root.join(r"steamapps\libraryfolders.vdf")).unwrap_or_default();
    let mut libraries = vec![root.to_path_buf()];
    for (key, value) in pairs(&folders) {
        // Current Steam stores a "path" per library. Older files use numbered keys.
        let path = PathBuf::from(value);
        if (key.eq_ignore_ascii_case("path") || key.parse::<u32>().is_ok())
            && path.is_absolute()
            && !libraries.iter().any(|known| known.to_string_lossy().eq_ignore_ascii_case(&path.to_string_lossy()))
        {
            libraries.push(path);
        }
    }
    let manifests = libraries.iter().filter_map(|l| std::fs::read_dir(l.join("steamapps")).ok()).flatten().flatten().map(|f| f.path());
    manifests
        .filter(|p| p.file_name().and_then(|name| name.to_str()).is_some_and(|name|
            name.starts_with("appmanifest_") && name.ends_with(".acf")
        ))
        .filter_map(|p| {
            // The first of each key: later ones belong to nested sections.
            let mut app = HashMap::new();
            for (k, v) in pairs(&std::fs::read_to_string(&p).ok()?) {
                app.entry(k.to_ascii_lowercase()).or_insert(v);
            }
            let id: u32 = app.get("appid")?.parse().ok()?;
            let name = app.get("name").filter(|n| !n.is_empty())?;
            let installed = app.get("stateflags").and_then(|f| f.parse::<u32>().ok()).unwrap_or(0) & 4 != 0;
            let tool = id == 228980 || name.starts_with("Proton ") || name.starts_with("Steam Linux Runtime");
            // Steam can clear Fully Installed while an update is pending. The manifest
            // and files can still be present, and Steam handles updating on launch.
            let files_present = app.get("installdir").is_some_and(|dir| {
                let dir = Path::new(dir);
                dir.components().count() == 1
                    && matches!(dir.components().next(), Some(std::path::Component::Normal(_)))
                    && p.parent().is_some_and(|apps| apps.join("common").join(dir).is_dir())
            });
            if (!installed && !files_present) || tool {
                return None;
            }
            let played = app.get("lastplayed").and_then(|t| t.parse().ok()).unwrap_or(0);
            let art = steam_cover(&root.join(r"appcache\librarycache").join(id.to_string()));
            Some(Game::new(format!("steam-{id}"), name, "Steam", format!("steam://rungameid/{id}"), art, played))
        })
        .collect()
}

/// Steam keeps the tall cover beside the others, or in a folder named after its hash.
fn steam_cover(dir: &Path) -> Option<PathBuf> {
    let inner = std::fs::read_dir(dir).ok()?.flatten().map(|f| f.path()).filter(|p| p.is_dir());
    std::iter::once(dir.to_path_buf()).chain(inner).flat_map(|d| ["library_600x900.jpg", "library_capsule.jpg"].map(|f| d.join(f))).find(|p| p.exists())
}

fn epic(manifests: &Path) -> Vec<Game> {
    let files = std::fs::read_dir(manifests).into_iter().flatten().flatten().map(|f| f.path());
    files
        .filter(|p| p.extension().is_some_and(|e| e == "item"))
        .filter_map(|p| {
            let m: serde_json::Value = serde_json::from_str(&std::fs::read_to_string(p).ok()?).ok()?;
            let text = |k: &str| m[k].as_str().filter(|s| !s.is_empty());
            let is_game = m["AppCategories"].as_array()?.iter().any(|c| c == "games");
            if !is_game || m["bIsIncompleteInstall"] == true {
                return None;
            }
            let app = text("AppName")?;
            let target = format!("com.epicgames.launcher://apps/{}%3A{}%3A{app}?action=launch&silent=true", text("CatalogNamespace")?, text("CatalogItemId")?);
            Some(Game::new(format!("epic-{app}"), text("DisplayName")?, "Epic", target, None, 0))
        })
        .collect()
}

/// Every subkey of a 32-bit HKLM key, which is where both of these launchers write.
fn installs(key: &str) -> Vec<(String, RegKey)> {
    let Ok(root) = RegKey::predef(HKEY_LOCAL_MACHINE).open_subkey(format!(r"SOFTWARE\WOW6432Node\{key}")) else { return Vec::new() };
    root.enum_keys().flatten().filter_map(|id| Some((id.clone(), root.open_subkey(&id).ok()?))).collect()
}

fn gog() -> Vec<Game> {
    installs(r"GOG.com\Games")
        .into_iter()
        .filter_map(|(id, k)| {
            let text = |v: &str| k.get_value::<String, _>(v).ok().filter(|s| !s.is_empty());
            // An add-on names the game it depends on.
            if text("dependsOn").is_some() {
                return None;
            }
            let exe = text("exe").filter(|e| Path::new(e).exists())?;
            Some(Game::new(format!("gog-{id}"), &text("gameName")?, "GOG", exe, None, 0))
        })
        .collect()
}

fn ubisoft() -> Vec<Game> {
    installs(r"Ubisoft\Launcher\Installs")
        .into_iter()
        .filter_map(|(id, k)| {
            let dir = k.get_value::<String, _>("InstallDir").ok()?.replace('/', "\\");
            // Bought on Steam: already listed there.
            if dir.to_ascii_lowercase().contains(r"\steamapps\") || !Path::new(&dir).exists() {
                return None;
            }
            let uninstall = format!(r"SOFTWARE\WOW6432Node\Microsoft\Windows\CurrentVersion\Uninstall\Uplay Install {id}");
            let name = RegKey::predef(HKEY_LOCAL_MACHINE).open_subkey(uninstall).and_then(|k| k.get_value::<String, _>("DisplayName"));
            let name = name.ok().or_else(|| Path::new(&dir).file_name().map(|n| n.to_string_lossy().into_owned()))?;
            Some(Game::new(format!("ubisoft-{id}"), &name.replace('_', " "), "Ubisoft", format!("uplay://launch/{id}/0"), None, 0))
        })
        .collect()
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn finds_installed_steam_games_across_libraries() {
        let root = std::env::temp_dir().join(format!("homedeck-games-{}", std::process::id()));
        let other = root.join("Other Drive");
        for d in [root.join("steamapps"), other.join("steamapps"), root.join(r"appcache\librarycache\20\abc")] {
            std::fs::create_dir_all(d).unwrap();
        }
        let escaped = |p: &Path| p.to_string_lossy().replace('\\', "\\\\");
        let folders = format!("\"libraryfolders\"\n{{\n\"0\"\n{{\n\t\"path\"\t\t\"{}\"\n}}\n\"1\"\n{{\n\"path\" \"{}\"\n}}\n}}", escaped(&root), escaped(&other));
        std::fs::write(root.join(r"steamapps\libraryfolders.vdf"), folders).unwrap();
        let app = |dir: &Path, id: u32, name: &str, flags: u32, played: u64| {
            let text = format!("\"AppState\"\n{{\n\"appid\" \"{id}\"\n\"name\" \"{name}\"\n\"StateFlags\" \"{flags}\"\n\"LastPlayed\" \"{played}\"\n\"UserConfig\"\n{{\n\"name\" \"wrong\"\n}}\n}}");
            std::fs::write(dir.join(format!(r"steamapps\appmanifest_{id}.acf")), text).unwrap();
        };
        app(&root, 10, "Old \\\"Quoted\\\" Game", 4, 5);
        app(&other, 20, "New Game", 6, 9);
        app(&other, 30, "Half Downloaded", 1026, 0);
        app(&root, 228980, "Steamworks Common Redistributables", 4, 0);
        std::fs::write(root.join(r"appcache\librarycache\20\abc\library_capsule.jpg"), b"x").unwrap();

        let games = tidy(steam(&root));
        let names: Vec<_> = games.iter().map(|g| (g.id.as_str(), g.name.as_str(), g.cover)).collect();
        assert_eq!(names, [("steam-20", "New Game", true), ("steam-10", "Old \"Quoted\" Game", false)]);
        assert_eq!(games[0].launch, Action::Launch { target: "steam://rungameid/20".into(), args: String::new() });
        let sent = serde_json::to_string(&games[0]).unwrap();
        assert_eq!(sent, r#"{"id":"steam-20","name":"New Game","store":"Steam","cover":true}"#, "no paths or commands leave the PC");
        let _ = std::fs::remove_dir_all(&root);
    }

    #[test]
    fn finds_a_game_by_what_people_call_it() {
        for (typed, name) in [
            ("Schedule 1", "Schedule I"), ("Broforxe", "Broforce"), ("Plate Up", "PlateUp!"), ("Counter Strike", "Counter-Strike 2"),
            ("Warhammer Vermintide", "Warhammer: Vermintide 2"), ("Liar's Bar", "Liar’s Bar"), ("Slapshot", "Slapshot: Rebound"), ("RV there yet", "RV There Yet?"),
        ] {
            assert!(fits(typed, name).is_some(), "{typed} is {name}");
        }
        for (typed, name) in [("Halo - Reclaimer", "Halo Infinite"), ("Golfie", "Golf It!"), ("Lort", "Fort"), ("Monaco", "Monopoly"), ("!", "Portal 2")] {
            assert_eq!(fits(typed, name), None, "{typed} is not {name}");
        }
        assert_eq!(best("Portal", ["Portal with RTX", "Portal 2", "Portal"], |g| g), Some("Portal"));
    }

    /// Prints what this PC has: `cargo test this_pc -- --ignored --nocapture`
    #[test]
    #[ignore]
    fn this_pc() {
        let t = Instant::now();
        let games = scan();
        println!("{} games in {:?}", games.len(), t.elapsed());
        for g in &games {
            println!("{:8} {:5} {}", g.store, g.cover, g.name);
        }
        let art: Vec<_> = games.iter().filter_map(|g| g.art.clone()).collect();
        let t = Instant::now();
        let sizes: Vec<_> = art.iter().filter_map(|a| shrink(a)).map(|j| j.len()).collect();
        println!("{} covers, {} bytes on average, {:?} each", sizes.len(), sizes.iter().sum::<usize>() / sizes.len().max(1), t.elapsed() / sizes.len().max(1) as u32);
    }

    #[test]
    fn matches_the_contract() {
        let game = Game::new("steam-20".into(), "Game", "Steam", String::new(), Some(PathBuf::new()), 0);
        assert_eq!(serde_json::to_value(Games { ready: true, games: vec![game] }).unwrap(), serde_json::from_str::<serde_json::Value>(include_str!("../../contract/games.json")).unwrap());
    }
}
