//! Custom buttons: defined on the PC, shown on the Echo Show's PC page, run on the PC.
//! The Show only ever sees id, label, colour and a short kind; what a button does stays here.

use crate::keys;
use serde::{Deserialize, Serialize};
use std::fs;
use std::io;
use std::path::PathBuf;

#[derive(Serialize, Deserialize, Clone, Debug, PartialEq)]
#[serde(tag = "type", rename_all = "snake_case")]
pub enum Action {
    /// Opens a program, document or shortcut (ShellExecute "open").
    Launch { target: String, #[serde(default)] args: String },
    Url { url: String },
    /// Runs through `cmd /C`, without a console window.
    Command { command: String },
    /// Key chord such as `ctrl+shift+m`, `win+d` or `volumeup`.
    Hotkey { keys: String },
    Lock,
    Sleep,
    /// Mutes or unmutes this PC's default microphone.
    MicMute,
}

impl Action {
    /// Kinds offered in the editor, in order, with the label shown for each.
    pub const KINDS: [(&'static str, &'static str); 10] = [
        ("launch", "Open app or file"),
        ("url", "Open website"),
        ("command", "Run command"),
        ("hotkey", "Keyboard shortcut"),
        ("volume_up", "Volume up"),
        ("volume_down", "Volume down"),
        ("mute", "Mute"),
        ("mic_mute", "Mute microphone"),
        ("lock", "Lock PC"),
        ("sleep", "Sleep PC"),
    ];

    /// Editor kind for this action; volume keys are hotkeys under the hood.
    pub fn kind(&self) -> &'static str {
        match self {
            Action::Launch { .. } => "launch",
            Action::Url { .. } => "url",
            Action::Command { .. } => "command",
            Action::Hotkey { keys } if keys == "volumeup" => "volume_up",
            Action::Hotkey { keys } if keys == "volumedown" => "volume_down",
            Action::Hotkey { keys } if keys == "volumemute" => "mute",
            Action::Hotkey { .. } => "hotkey",
            Action::Lock => "lock",
            Action::Sleep => "sleep",
            Action::MicMute => "mic_mute",
        }
    }

    pub fn value(&self) -> String {
        match self {
            Action::Launch { target, .. } => target.clone(),
            Action::Url { url } => url.clone(),
            Action::Command { command } => command.clone(),
            Action::Hotkey { keys } if self.kind() == "hotkey" => keys.clone(),
            _ => String::new(),
        }
    }

    /// Builds an action from the editor's kind and value, or says what is wrong.
    pub fn from_editor(kind: &str, value: &str) -> Result<Action, String> {
        let value = value.trim();
        let need = |what: &str| if value.is_empty() { Err(format!("Enter {what}.")) } else { Ok(value.to_string()) };
        Ok(match kind {
            "launch" => Action::Launch { target: need("the app or file path")?, args: String::new() },
            "url" => {
                let url = need("the website address")?;
                let url = if url.contains("://") { url } else { format!("https://{url}") };
                if !(url.starts_with("http://") || url.starts_with("https://")) {
                    return Err("Websites must start with http:// or https://.".into());
                }
                Action::Url { url }
            }
            "command" => Action::Command { command: need("the command")? },
            "hotkey" => {
                let keys = need("the shortcut, like ctrl+shift+m")?.to_ascii_lowercase();
                keys::parse(&keys)?;
                Action::Hotkey { keys }
            }
            "volume_up" => Action::Hotkey { keys: "volumeup".into() },
            "volume_down" => Action::Hotkey { keys: "volumedown".into() },
            "mute" => Action::Hotkey { keys: "volumemute".into() },
            "lock" => Action::Lock,
            "sleep" => Action::Sleep,
            "mic_mute" => Action::MicMute,
            _ => return Err("Choose what the button does.".into()),
        })
    }

    /// Short label for the Show, e.g. "Shortcut".
    pub fn caption(&self) -> &'static str {
        Self::kind_caption(self.kind())
    }

    pub fn kind_caption(kind: &str) -> &'static str {
        match kind {
            "launch" => "App",
            "url" => "Website",
            "command" => "Command",
            "hotkey" => "Shortcut",
            "volume_up" | "volume_down" | "mute" => "Volume",
            "lock" => "Lock",
            "mic_mute" => "Microphone",
            _ => "Sleep",
        }
    }
}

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

/// Runs a button's action on this PC.
#[cfg(windows)]
pub fn run(action: &Action) -> Result<(), String> {
    use std::os::windows::process::CommandExt;
    use windows::core::{HSTRING, PCWSTR};
    use windows::Win32::UI::Shell::ShellExecuteW;
    use windows::Win32::UI::WindowsAndMessaging::SW_SHOWNORMAL;

    let open = |target: &str, args: &str| -> Result<(), String> {
        // A program starts in its own folder, as from Explorer: some games look for their files there.
        let folder = std::path::Path::new(target).parent().filter(|p| p.is_absolute()).map(HSTRING::from);
        let folder = folder.as_ref().map_or(PCWSTR::null(), |f| PCWSTR(f.as_ptr()));
        let (target, args) = (HSTRING::from(target), HSTRING::from(args));
        // ShellExecute returns a value > 32 on success.
        let r = unsafe { ShellExecuteW(None, &HSTRING::from("open"), &target, if args.is_empty() { PCWSTR::null() } else { PCWSTR(args.as_ptr()) }, folder, SW_SHOWNORMAL) };
        if r.0 as isize > 32 { Ok(()) } else { Err(format!("Windows could not open it (code {})", r.0 as isize)) }
    };
    match action {
        Action::Launch { target, args } => open(target, args),
        Action::Url { url } => open(url, ""),
        Action::Command { command } => {
            const CREATE_NO_WINDOW: u32 = 0x0800_0000;
            std::process::Command::new("cmd")
                // As typed: cmd doesn't understand the \" that args() turns quotes into. Without /S, so that a bare
                // program path with spaces in it still runs.
                .raw_arg(format!("/C \"{command}\""))
                .creation_flags(CREATE_NO_WINDOW)
                .spawn()
                .map(|_| ())
                .map_err(|e| e.to_string())
        }
        Action::Hotkey { keys } if matches!(keys.as_str(), "volumeup" | "volumedown" | "volumemute") => volume(keys),
        Action::Hotkey { keys } => keys::send(&keys::parse(keys)?),
        Action::Lock => unsafe { windows::Win32::System::Shutdown::LockWorkStation() }.map_err(|e| e.to_string()),
        Action::Sleep => {
            // Returns only once the PC is awake again, far too late to answer the Show; a refusal comes at once.
            let (done, result) = std::sync::mpsc::channel();
            std::thread::spawn(move || done.send(unsafe { windows::Win32::System::Power::SetSuspendState(0, 0, 0) }));
            match result.recv_timeout(std::time::Duration::from_millis(500)) {
                Ok(0) => Err("Windows refused to sleep".into()),
                _ => Ok(()),
            }
        }
        Action::MicMute => {
            let mic = endpoint(true)?;
            unsafe { mic.SetMute(!mic.GetMute().map_err(|e| e.to_string())?.as_bool(), std::ptr::null()) }.map_err(|e| e.to_string())
        }
    }
}

/// Volume through Core Audio rather than media keys, so it works even when Windows
/// refuses synthetic input (locked or disconnected session).
fn volume(keys: &str) -> Result<(), String> {
    let none = std::ptr::null();
    let endpoint = endpoint(false)?;
    unsafe {
        match keys {
            "volumeup" => endpoint.VolumeStepUp(none),
            "volumedown" => endpoint.VolumeStepDown(none),
            _ => endpoint.SetMute(!endpoint.GetMute().map_err(|e| e.to_string())?.as_bool(), none),
        }
        .map_err(|e| e.to_string())
    }
}

/// Whether the default speakers are muted, or None when there are none.
pub fn muted() -> Option<bool> {
    unsafe { endpoint(false).ok()?.GetMute().ok().map(|m| m.as_bool()) }
}

/// Whether the default microphone is muted, or None when there is none.
pub fn mic_muted() -> Option<bool> {
    unsafe { endpoint(true).ok()?.GetMute().ok().map(|m| m.as_bool()) }
}

/// The default speakers, or with `capture` the default microphone.
fn endpoint(capture: bool) -> Result<windows::Win32::Media::Audio::Endpoints::IAudioEndpointVolume, String> {
    use windows::Win32::Media::Audio::{eCapture, eConsole, eRender, IMMDeviceEnumerator, MMDeviceEnumerator};
    use windows::Win32::System::Com::{CoCreateInstance, CoInitializeEx, CLSCTX_ALL, COINIT_MULTITHREADED};
    unsafe {
        let _ = CoInitializeEx(None, COINIT_MULTITHREADED);
        let devices: IMMDeviceEnumerator = CoCreateInstance(&MMDeviceEnumerator, None, CLSCTX_ALL).map_err(|e| e.to_string())?;
        let device = if capture {
            devices.GetDefaultAudioEndpoint(eCapture, eConsole).map_err(|_| "No microphone is connected.")?
        } else {
            devices.GetDefaultAudioEndpoint(eRender, eConsole).map_err(|_| "No speakers or headphones are connected.")?
        };
        device.Activate(CLSCTX_ALL, None).map_err(|e| e.to_string())
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn commands_keep_their_quotes() {
        let out = std::env::temp_dir().join(format!("homedeck command {}.txt", std::process::id()));
        run(&Action::Command { command: format!("echo done> \"{}\"", out.display()) }).unwrap();
        let written = (0..100).any(|_| {
            std::thread::sleep(std::time::Duration::from_millis(50));
            std::fs::read_to_string(&out).is_ok_and(|s| s.trim() == "done")
        });
        assert!(written, "a quoted path with a space reaches cmd as typed");
        let _ = std::fs::remove_file(out);

        // A program's bare path, spaces and all, as people paste it.
        let folder = std::env::temp_dir().join(format!("homedeck folder {}", std::process::id()));
        std::fs::create_dir_all(&folder).unwrap();
        let (program, out) = (folder.join("my tool.bat"), folder.join("ran.txt"));
        std::fs::write(&program, "@echo done> \"%~dp0ran.txt\"").unwrap();
        run(&Action::Command { command: program.display().to_string() }).unwrap();
        let ran = (0..100).any(|_| {
            std::thread::sleep(std::time::Duration::from_millis(50));
            out.exists()
        });
        assert!(ran, "a path with spaces runs without quotes");
        let _ = std::fs::remove_dir_all(folder);
    }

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
    fn editor_round_trips_every_kind() {
        for (kind, _) in Action::KINDS {
            let value = match kind {
                "launch" => "notepad.exe",
                "url" => "https://example.com",
                "command" => "echo hi",
                "hotkey" => "ctrl+shift+m",
                _ => "",
            };
            let action = Action::from_editor(kind, value).unwrap();
            assert_eq!(action.kind(), kind);
            assert_eq!(action.value(), value);
        }
    }

    #[test]
    fn editor_rejects_bad_input() {
        assert!(Action::from_editor("launch", "  ").is_err());
        assert!(Action::from_editor("hotkey", "ctrl+banana").is_err());
        assert!(Action::from_editor("url", "ftp://x").is_err());
        assert!(Action::from_editor("nope", "x").is_err());
        assert_eq!(Action::from_editor("url", "example.com").unwrap(), Action::Url { url: "https://example.com".into() });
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
}
