//! The companion's own preferences and its Start with Windows entry, kept in the user's registry.

const RUN_KEY: &str = r"Software\Microsoft\Windows\CurrentVersion\Run";

const RUN_NAME: &str = "HomeDeck Companion";

const PREFS_KEY: &str = r"Software\HomeDeck Companion";

pub fn pref(name: &str, default: bool) -> bool {
    winreg::RegKey::predef(winreg::enums::HKEY_CURRENT_USER)
        .open_subkey(PREFS_KEY)
        .and_then(|k| k.get_value::<u32, _>(name))
        .map_or(default, |v| v != 0)
}

pub fn set_pref(name: &str, on: bool) -> std::io::Result<()> {
    let (key, _) = winreg::RegKey::predef(winreg::enums::HKEY_CURRENT_USER).create_subkey(PREFS_KEY)?;
    key.set_value(name, &(on as u32))
}

pub fn autostart_enabled() -> bool {
    winreg::RegKey::predef(winreg::enums::HKEY_CURRENT_USER)
        .open_subkey(RUN_KEY)
        .and_then(|k| k.get_value::<String, _>(RUN_NAME))
        .is_ok()
}

pub fn set_autostart(on: bool) -> std::io::Result<()> {
    let (key, _) = winreg::RegKey::predef(winreg::enums::HKEY_CURRENT_USER).create_subkey(RUN_KEY)?;
    if on {
        let exe = std::env::current_exe()?;
        key.set_value(RUN_NAME, &format!("\"{}\" --minimized", exe.display()))
    } else {
        key.delete_value(RUN_NAME).or_else(|e| if e.kind() == std::io::ErrorKind::NotFound { Ok(()) } else { Err(e) })
    }
}
