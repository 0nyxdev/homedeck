//! What a button, or a game, does on this PC.

use crate::keys;
use serde::{Deserialize, Serialize};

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

/// Does it, on this PC.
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
}
