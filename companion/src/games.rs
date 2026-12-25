//! The games installed on this PC, for the Show's Games page: Steam, Epic, GOG and Ubisoft Connect.
//!
//! Scanning reads every library drive, and a sleeping one takes seconds to answer, so it runs on its own
//! thread and callers get the last result.

use crate::buttons::Action;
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
        Games { ready: l.scanned.is_some(), games: l.games.clone() }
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

fn shrink(art: &Path) -> Option<Vec<u8>> {
    let art = image::open(art).ok()?.resize_to_fill(COVER.0, COVER.1, image::imageops::FilterType::Triangle);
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
    let mut libraries: Vec<PathBuf> = pairs(&folders).into_iter().filter(|(k, _)| k == "path").map(|(_, v)| v.into()).collect();
    if libraries.is_empty() {
        libraries.push(root.to_path_buf());
    }
    let manifests = libraries.iter().filter_map(|l| std::fs::read_dir(l.join("steamapps")).ok()).flatten().flatten().map(|f| f.path());
    manifests
        .filter(|p| p.extension().is_some_and(|e| e == "acf"))
        .filter_map(|p| {
            // The first of each key: later ones belong to nested sections.
            let mut app = HashMap::new();
            for (k, v) in pairs(&std::fs::read_to_string(p).ok()?) {
                app.entry(k.to_ascii_lowercase()).or_insert(v);
            }
            let id: u32 = app.get("appid")?.parse().ok()?;
            let name = app.get("name").filter(|n| !n.is_empty())?;
            let installed = app.get("stateflags").and_then(|f| f.parse::<u32>().ok()).unwrap_or(0) & 4 != 0;
            let tool = id == 228980 || name.starts_with("Proton ") || name.starts_with("Steam Linux Runtime");
            if !installed || tool {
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
}
