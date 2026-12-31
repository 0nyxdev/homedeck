//! Custom buttons: defined on the PC, shown on the Echo Show's PC page, run on the PC.
//! The Show only ever sees id, label, colour and a short kind; what a button does stays here.

use crate::action::{mic_muted, Action};
use serde::{Deserialize, Serialize};
use std::fs;
use std::io;
use std::path::PathBuf;

#[derive(Serialize, Deserialize, Clone, Debug, PartialEq)]
pub struct Button {
    pub id: String,
    pub label: String,
    /// `#rrggbb`.
    pub color: String,
    pub action: Action,
    /// Content hash of the button's picture in the images folder, if it has one.
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub image: Option<String>,
    /// Half as wide on the Show.
    #[serde(default, skip_serializing_if = "std::ops::Not::not")]
    pub half: bool,
}

/// What the Show receives for each button.
#[derive(Serialize, Debug, PartialEq)]
pub struct PublicButton<'a> {
    pub id: &'a str,
    pub label: &'a str,
    pub color: &'a str,
    pub caption: &'static str,
    /// Changes whenever the picture does, so the Show knows when to fetch it again.
    #[serde(skip_serializing_if = "Option::is_none")]
    pub image: Option<&'a str>,
    /// For toggles such as the microphone: true while it is muted, so the Show can colour the tile.
    #[serde(skip_serializing_if = "Option::is_none")]
    pub active: Option<bool>,
    #[serde(skip_serializing_if = "std::ops::Not::not")]
    pub half: bool,
}

/// Where each tile sits on the Show, as (x, y, width, height) in its dp: in order, starting a new row when one
/// doesn't fit. Must match packRows and PcButtonGrid in the Show app.
pub fn layout(half: &[bool], cols: usize, width: f32) -> Vec<(f32, f32, f32, f32)> {
    const GAP: f32 = 10.0;
    const HEIGHT: f32 = 84.0;
    let units = cols * 2;
    let narrow = (width - GAP * (units - 1) as f32) / units as f32;
    let (mut out, mut y, mut i) = (Vec::with_capacity(half.len()), 0.0, 0);
    while i < half.len() {
        let (start, mut used) = (i, 0);
        while i < half.len() && used + if half[i] { 1 } else { 2 } <= units {
            used += if half[i] { 1 } else { 2 };
            i += 1;
        }
        let mut x = 0.0;
        for h in &half[start..i] {
            let w = if *h { narrow } else { narrow * 2.0 + GAP };
            out.push((x, y, w, HEIGHT));
            x += w + GAP;
        }
        y += HEIGHT + GAP;
    }
    out
}

pub const COLORS: [&str; 6] = ["#3a3a3c", "#0a84ff", "#30d158", "#ff9f0a", "#ff453a", "#bf5af2"];

pub fn defaults() -> Vec<Button> {
    // Volume is built into the Show's PC page, so it isn't a default button. Nothing here needs setting up.
    let b = |id: &str, label: &str, color: usize, action: Action| Button { id: id.into(), label: label.into(), color: COLORS[color].into(), action, image: None, half: false };
    let keys = |k: &str| Action::Hotkey { keys: k.into() };
    vec![
        b("lock", "Lock PC", 1, Action::Lock),
        b("mic", "Microphone", 0, Action::MicMute),
        b("desktop", "Show desktop", 0, keys("win+d")),
        b("snip", "Screenshot", 5, keys("win+shift+s")),
        b("taskmgr", "Task Manager", 3, keys("ctrl+shift+esc")),
        b("sleep", "Sleep PC", 0, Action::Sleep),
    ]
}

pub fn public(buttons: &[Button]) -> Vec<PublicButton<'_>> {
    let mic = buttons.iter().any(|b| b.action == Action::MicMute).then(mic_muted).flatten();
    buttons
        .iter()
        .map(|b| PublicButton {
            id: &b.id,
            label: &b.label,
            color: &b.color,
            caption: b.action.caption(),
            image: b.image.as_deref(),
            active: if b.action == Action::MicMute { mic } else { None },
            half: b.half,
        })
        .collect()
}

pub fn new_id(buttons: &[Button]) -> String {
    (1..).map(|n| format!("b{n}")).find(|id| buttons.iter().all(|b| &b.id != id)).unwrap()
}

fn file() -> PathBuf {
    crate::pairing::data_dir().join("buttons.json")
}

fn damaged() -> PathBuf {
    file().with_extension("bad")
}

/// The saved buttons, or the usual ones on a first run.
pub fn load() -> Vec<Button> {
    let Ok(saved) = fs::read(file()) else { return defaults() };
    serde_json::from_slice(&saved).unwrap_or_else(|_| {
        // Kept beside the new file, so a damaged one can still be repaired by hand.
        let _ = fs::rename(file(), damaged());
        defaults()
    })
}

pub fn save(buttons: &[Button]) -> io::Result<()> {
    fs::create_dir_all(crate::pairing::data_dir())?;
    crate::pairing::write_file(&file(), serde_json::to_string_pretty(buttons)?)
}

/// Removes pictures no button uses any more. Only as the one running companion starts: later, its editor may hold a
/// picture not saved yet. Goes by the file itself: one that is damaged or can't be read keeps the pictures it may name.
pub fn remove_unused_images() {
    if damaged().exists() {
        return;
    }
    let Some(buttons) = fs::read(file()).ok().and_then(|saved| serde_json::from_slice::<Vec<Button>>(&saved).ok()) else { return };
    for entry in fs::read_dir(images_dir()).into_iter().flatten().flatten() {
        let name = entry.file_name().to_string_lossy().to_string();
        if !buttons.iter().any(|b| b.image.as_deref().is_some_and(|h| name == format!("{h}.png"))) {
            let _ = fs::remove_file(entry.path());
        }
    }
}

fn images_dir() -> PathBuf {
    crate::pairing::data_dir().join("button-images")
}

/// The stored picture for a hash, if it exists. Only hex hashes, so a path can't escape the folder.
pub fn image_path(hash: &str) -> Option<PathBuf> {
    if hash.is_empty() || !hash.bytes().all(|c| c.is_ascii_hexdigit()) {
        return None;
    }
    Some(images_dir().join(format!("{hash}.png"))).filter(|p| p.exists())
}

/// Copies a picture in as a small PNG (it only needs to look sharp on a tile) and returns its hash.
pub fn store_image(source: &std::path::Path) -> Result<String, String> {
    let picture = image::open(source).map_err(|_| "That file isn't a picture HomeDeck can read (PNG, JPEG, BMP or ICO).".to_string())?;
    let mut png = Vec::new();
    picture.thumbnail(160, 160).write_to(&mut io::Cursor::new(&mut png), image::ImageFormat::Png).map_err(|e| e.to_string())?;
    use sha2::Digest;
    let hash = hex::encode(&sha2::Sha256::digest(&png)[..8]);
    fs::create_dir_all(images_dir()).map_err(|e| e.to_string())?;
    fs::write(images_dir().join(format!("{hash}.png")), &png).map_err(|e| e.to_string())?;
    Ok(hash)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn picture_hashes_cannot_name_other_files() {
        assert_eq!(image_path("../../pairing"), None);
        assert_eq!(image_path(""), None);
        assert_eq!(image_path("abc/def"), None);
    }

    #[test]
    fn half_width_tiles_share_rows_and_wrap() {
        // Beside the music card: 580 wide, four half-width tiles across.
        let t = layout(&[true, true, false, false, true, false], 2, 580.0);
        assert_eq!(t[0], (0.0, 0.0, 137.5, 84.0));
        assert_eq!(t[1].0, 147.5);
        assert_eq!(t[2], (295.0, 0.0, 285.0, 84.0));
        assert_eq!(t[3], (0.0, 94.0, 285.0, 84.0));
        assert_eq!(t[4].0, 295.0);
        assert_eq!(t[5], (0.0, 188.0, 285.0, 84.0)); // one unit was left: next row
        assert_eq!(layout(&[true; 7], 3, 896.0)[6].0, 0.0);
    }

    #[test]
    fn show_never_sees_the_action() {
        let buttons = vec![Button { id: "b1".into(), label: "Secret".into(), color: COLORS[0].into(), action: Action::Command { command: "del important".into() }, image: None, half: false }];
        let json = serde_json::to_string(&public(&buttons)).unwrap();
        assert_eq!(json, r##"[{"id":"b1","label":"Secret","color":"#3a3a3c","caption":"Command"}]"##);
        assert!(!json.contains("del important"));
    }

    #[test]
    fn saved_buttons_round_trip_and_ids_are_unique() {
        let json = serde_json::to_string(&defaults()).unwrap();
        let back: Vec<Button> = serde_json::from_str(&json).unwrap();
        assert_eq!(back, defaults());
        for b in &back {
            if let Action::Hotkey { keys } = &b.action {
                crate::keys::parse(keys).unwrap();
            }
        }
        assert_eq!(new_id(&back), "b1");
        let mut more = back.clone();
        more.push(Button { id: "b1".into(), ..back[0].clone() });
        assert_eq!(new_id(&more), "b2");
    }

    #[test]
    fn matches_the_contract() {
        let mic = PublicButton { id: "mic", label: "Microphone", color: "#3a3a3c", caption: Action::MicMute.caption(), image: Some("ab12"), active: Some(true), half: true };
        let app = Action::Launch { target: String::new(), args: String::new() }.caption();
        let notes = PublicButton { id: "b1", label: "Notes", color: "#0a84ff", caption: app, image: None, active: None, half: false };
        assert_eq!(serde_json::to_value([mic, notes]).unwrap(), serde_json::from_str::<serde_json::Value>(include_str!("../../contract/buttons.json")).unwrap());
    }
}
