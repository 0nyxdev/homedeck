//! Keyboard shortcuts: "ctrl+shift+m" -> virtual-key codes, sent with SendInput.

/// Virtual-key code for one key name, lower-case.
fn vk(name: &str) -> Option<u16> {
    let simple = match name {
        "ctrl" | "control" => 0x11,
        "alt" => 0x12,
        "shift" => 0x10,
        "win" | "windows" | "super" => 0x5B,
        "enter" | "return" => 0x0D,
        "esc" | "escape" => 0x1B,
        "tab" => 0x09,
        "space" => 0x20,
        "backspace" => 0x08,
        "delete" | "del" => 0x2E,
        "insert" => 0x2D,
        "home" => 0x24,
        "end" => 0x23,
        "pageup" => 0x21,
        "pagedown" => 0x22,
        "left" => 0x25,
        "up" => 0x26,
        "right" => 0x27,
        "down" => 0x28,
        "printscreen" => 0x2C,
        "volumemute" | "mute" => 0xAD,
        "volumedown" => 0xAE,
        "volumeup" => 0xAF,
        "nexttrack" => 0xB0,
        "prevtrack" => 0xB1,
        "playpause" => 0xB3,
        _ => 0,
    };
    if simple != 0 {
        return Some(simple);
    }
    let bytes = name.as_bytes();
    match bytes {
        [c] if c.is_ascii_lowercase() => Some(c.to_ascii_uppercase() as u16),
        [c] if c.is_ascii_digit() => Some(*c as u16),
        [b'f', rest @ ..] => std::str::from_utf8(rest).ok()?.parse::<u16>().ok().filter(|n| (1..=24).contains(n)).map(|n| 0x6F + n),
        _ => None,
    }
}

/// Key codes in press order, or a message naming the key that isn't recognised.
pub fn parse(chord: &str) -> Result<Vec<u16>, String> {
    let parts: Vec<&str> = chord.split('+').map(str::trim).filter(|p| !p.is_empty()).collect();
    if parts.is_empty() {
        return Err("Enter a shortcut, like ctrl+shift+m.".into());
    }
    parts
        .iter()
        .map(|p| vk(&p.to_ascii_lowercase()).ok_or_else(|| format!("\"{p}\" isn't a key I know.")))
        .collect()
}

/// A key press caught by the shortcut recorder as a chord `parse` reads, or None while only
/// modifiers are down. `key` is the window's key text: a character, or a Slint special-key code.
pub fn chord(key: &str, ctrl: bool, alt: bool, shift: bool, win: bool) -> Option<String> {
    use slint::platform::Key;
    let special = |k: Key| key == slint::SharedString::from(k).as_str();
    let named = [
        (Key::Return, "enter"), (Key::Escape, "esc"), (Key::Tab, "tab"), (Key::Space, "space"),
        (Key::Backspace, "backspace"), (Key::Delete, "delete"), (Key::Insert, "insert"), (Key::Home, "home"),
        (Key::End, "end"), (Key::PageUp, "pageup"), (Key::PageDown, "pagedown"), (Key::LeftArrow, "left"),
        (Key::RightArrow, "right"), (Key::UpArrow, "up"), (Key::DownArrow, "down"),
    ];
    let functions = [Key::F1, Key::F2, Key::F3, Key::F4, Key::F5, Key::F6, Key::F7, Key::F8, Key::F9, Key::F10,
        Key::F11, Key::F12, Key::F13, Key::F14, Key::F15, Key::F16, Key::F17, Key::F18, Key::F19, Key::F20,
        Key::F21, Key::F22, Key::F23, Key::F24];
    let name = if let Some((_, n)) = named.iter().find(|(k, _)| special(*k)) {
        n.to_string()
    } else if let Some(i) = functions.iter().position(|k| special(*k)) {
        format!("f{}", i + 1)
    } else {
        let c = key.chars().next()?;
        match c {
            // Shift turns digits into symbols (US layout); the recorder wants the key, not the symbol.
            _ if ")!@#$%^&*(".contains(c) => (b'0' + ")!@#$%^&*(".find(c)? as u8) as char,
            _ if c.is_ascii_alphanumeric() => c.to_ascii_lowercase(),
            _ => return None,
        }
        .to_string()
    };
    let mods = [(ctrl, "ctrl"), (alt, "alt"), (shift, "shift"), (win, "win")];
    let mut parts: Vec<&str> = mods.iter().filter(|(on, _)| *on).map(|(_, m)| *m).collect();
    parts.push(&name);
    Some(parts.join("+"))
}

/// Presses the keys in order, then releases them in reverse.
#[cfg(windows)]
pub fn send(codes: &[u16]) -> Result<(), String> {
    use windows::Win32::UI::Input::KeyboardAndMouse::*;
    let event = |code: u16, up: bool| INPUT {
        r#type: INPUT_KEYBOARD,
        Anonymous: INPUT_0 {
            ki: KEYBDINPUT {
                wVk: VIRTUAL_KEY(code),
                wScan: 0,
                // Arrows, navigation and media keys are "extended" keys.
                dwFlags: (if up { KEYEVENTF_KEYUP } else { KEYBD_EVENT_FLAGS(0) })
                    | (if matches!(code, 0x21..=0x28 | 0x2D | 0x2E | 0x5B | 0xAD..=0xB3) { KEYEVENTF_EXTENDEDKEY } else { KEYBD_EVENT_FLAGS(0) }),
                time: 0,
                dwExtraInfo: 0,
            },
        },
    };
    let inputs: Vec<INPUT> = codes.iter().map(|&c| event(c, false)).chain(codes.iter().rev().map(|&c| event(c, true))).collect();
    let sent = unsafe { SendInput(&inputs, std::mem::size_of::<INPUT>() as i32) };
    if sent as usize == inputs.len() { Ok(()) } else { Err("Windows blocked the key presses".into()) }
}

#[cfg(test)]
mod tests {
    use super::{chord, parse};

    #[test]
    fn records_chords_that_parse() {
        let f4 = slint::SharedString::from(slint::platform::Key::F4);
        let left = slint::SharedString::from(slint::platform::Key::LeftArrow);
        let shift = slint::SharedString::from(slint::platform::Key::Shift);
        for (got, want) in [
            (chord("M", true, false, true, false), "ctrl+shift+m"),
            (chord(&f4, false, true, false, false), "alt+f4"),
            (chord(&left, false, false, false, true), "win+left"),
            (chord("!", true, false, true, false), "ctrl+shift+1"),
        ] {
            assert_eq!(got.as_deref(), Some(want));
            assert!(parse(want).is_ok());
        }
        assert_eq!(chord(&shift, false, false, true, false), None, "a lone modifier waits for the key");
        let ctrl = slint::SharedString::from(slint::platform::Key::Control);
        assert_eq!(chord(&ctrl, true, false, false, false), None);
    }

    #[test]
    fn parses_chords() {
        assert_eq!(parse("ctrl+shift+m").unwrap(), vec![0x11, 0x10, 0x4D]);
        assert_eq!(parse("Win + D").unwrap(), vec![0x5B, 0x44]);
        assert_eq!(parse("alt+f4").unwrap(), vec![0x12, 0x73]);
        assert_eq!(parse("f24").unwrap(), vec![0x87]);
        assert_eq!(parse("volumeup").unwrap(), vec![0xAF]);
        assert_eq!(parse("ctrl+1").unwrap(), vec![0x11, 0x31]);
    }

    #[test]
    fn rejects_unknown_keys() {
        assert!(parse("").is_err());
        assert!(parse("ctrl+banana").unwrap_err().contains("banana"));
        assert!(parse("f25").is_err());
        assert!(parse("f0").is_err());
    }
}
