//! Experimental: an "Echo Show" speaker in Windows, for the PC sound switch.
//!
//! It uses the virtual speaker driver that Steam keeps on the PC, which Microsoft has signed. It gets a device
//! of its own, with its own name, so the speaker Steam (or Sunshine) uses is never renamed, shared or removed.

use std::path::PathBuf;
use windows::core::{w, Interface, Result, GUID, HSTRING, PCWSTR};
use windows::Win32::Devices::DeviceAndDriverInstallation::*;
use windows::Win32::Foundation::{CloseHandle, ERROR_FILE_EXISTS, ERROR_NOT_FOUND, HWND};
use windows::Win32::Media::Audio::{eCommunications, eConsole, eMultimedia, eRender, ERole, IMMDeviceEnumerator, MMDeviceEnumerator};
use windows::Win32::System::Com::{CoCreateInstance, CoInitializeEx, CoTaskMemFree, CLSCTX_ALL, COINIT_MULTITHREADED};

/// Our device, and Steam's own.
const DEVICE: PCWSTR = w!("ROOT\\HOMEDECKSPEAKER\\0000");
const STEAMS: PCWSTR = w!("ROOT\\STEAMSTREAMINGSPEAKERS\\0000");
const HARDWARE_ID: &str = "ROOT\\SteamStreamingSpeakers";
const NAME: &str = "Echo Show";
/// Under HKLM: what we added besides our device, see [`note`].
const KEY: &str = "SOFTWARE\\HomeDeck Companion";
const MEDIA_CLASS: GUID = GUID::from_u128(0x4d36e96c_e325_11ce_bfc1_08002be10318);

/// What the elevated copy of this program is started with.
pub const ADD: &str = "--add-speaker";
pub const REMOVE: &str = "--remove-speaker";

/// Steam's own copy. Only administrators can write there, so the elevated step can trust the path.
fn driver() -> Option<PathBuf> {
    let common = std::env::var_os("CommonProgramFiles(x86)")?;
    Some(PathBuf::from(common).join(r"Steam\drivers\Windows10\x64\SteamStreamingSpeakers.inf")).filter(|p| p.exists())
}

pub fn added() -> bool {
    find(DEVICE).is_some()
}

/// The device, even when it is disabled or not started.
fn find(id: PCWSTR) -> Option<u32> {
    let mut node = 0;
    (unsafe { CM_Locate_DevNodeW(&mut node, id, CM_LOCATE_DEVNODE_PHANTOM) } == CR_SUCCESS).then_some(node)
}

pub fn available() -> bool {
    driver().is_some()
}

/// Handles `ADD` and `REMOVE`; returns the exit code when this copy was started for that.
pub fn run_elevated() -> Option<i32> {
    let done = match std::env::args().nth(1)?.as_str() {
        ADD => add(),
        REMOVE => remove(),
        _ => return None,
    };
    Some(done.map_or_else(|e| e.code().0, |_| 0))
}

struct Devices(HDEVINFO);

impl Drop for Devices {
    fn drop(&mut self) {
        let _ = unsafe { SetupDiDestroyDeviceInfoList(self.0) };
    }
}

fn devices() -> Result<(Devices, SP_DEVINFO_DATA)> {
    let list = Devices(unsafe { SetupDiCreateDeviceInfoList(Some(&MEDIA_CLASS), None)? });
    Ok((list, SP_DEVINFO_DATA { cbSize: size_of::<SP_DEVINFO_DATA>() as u32, ..Default::default() }))
}

fn utf16(s: &str) -> Vec<u8> {
    s.encode_utf16().chain([0]).flat_map(u16::to_le_bytes).collect()
}

fn add() -> Result<()> {
    if added() {
        return Ok(());
    }
    let inf = HSTRING::from(driver().ok_or(ERROR_NOT_FOUND.to_hresult())?.as_path());
    let steams = find(STEAMS).is_some();
    let (list, mut device) = devices()?;
    unsafe {
        // Not DiInstallDriver: that would also touch Steam's own device.
        stage(&inf)?;
        SetupDiCreateDeviceInfoW(list.0, DEVICE, &MEDIA_CLASS, &HSTRING::from(NAME), None, SETUP_DI_DEVICE_CREATION_FLAGS(0), Some(&mut device))?;
        let mut ids = utf16(HARDWARE_ID);
        ids.extend([0, 0]);
        SetupDiSetDeviceRegistryPropertyW(list.0, &mut device, SPDRP_HARDWAREID, Some(&ids))?;
        SetupDiCallClassInstaller(DIF_REGISTERDEVICE, list.0, Some(&device))?;
        if let Err(e) = DiInstallDevice(None, list.0, &device, None, DIINSTALLDEVICE_FLAGS(0), None) {
            let _ = DiUninstallDevice(HWND::default(), list.0, &device, 0, None);
            return Err(e);
        }
        // Windows names the speaker after this, but installing clears it, so set it now and start the device again.
        SetupDiSetDeviceRegistryPropertyW(list.0, &mut device, SPDRP_FRIENDLYNAME, Some(&utf16(NAME)))?;
        CM_Disable_DevNode(device.DevInst, 0);
        CM_Enable_DevNode(device.DevInst, 0);
    }
    // The driver's setup file also creates Steam's speaker when there is none. It has to stay while ours is here:
    // with the driver already in Windows, Steam's own installer no longer creates it, and streaming would have none.
    if !steams && find(STEAMS).is_some() {
        note("SteamsSpeaker", "1");
    }
    Ok(())
}

/// Remembers something we added, so [`remove`] takes away that and nothing else.
fn note(name: &str, value: &str) {
    let machine = winreg::RegKey::predef(winreg::enums::HKEY_LOCAL_MACHINE);
    let _ = machine.create_subkey(KEY).and_then(|(k, _)| k.set_value(name, &value));
}

fn uninstall(id: PCWSTR) -> Result<()> {
    let (list, mut device) = devices()?;
    unsafe {
        SetupDiOpenDeviceInfoW(list.0, id, None, 0, Some(&mut device))?;
        DiUninstallDevice(HWND::default(), list.0, &device, 0, None)
    }
}

/// Removes our device, and Windows' copy of the driver if we were the one to add it. Steam's own files stay,
/// and Windows refuses to drop a driver that another device, such as Steam's speaker, still uses.
fn remove() -> Result<()> {
    if added() {
        uninstall(DEVICE)?;
    }
    let machine = winreg::RegKey::predef(winreg::enums::HKEY_LOCAL_MACHINE);
    let Ok(ours) = machine.open_subkey(KEY) else { return Ok(()) };
    // Back to how it was before: Steam's installer works again and makes its own speaker when it needs one.
    if ours.get_value::<String, _>("SteamsSpeaker").is_ok() && find(STEAMS).is_some() {
        uninstall(STEAMS)?;
    }
    if let Ok(inf) = ours.get_value::<String, _>("SpeakerDriver") {
        if unsafe { SetupUninstallOEMInfW(&HSTRING::from(inf), 0, None) }.as_bool() {
            let _ = std::process::Command::new("sc.exe").args(["delete", "SteamStreamingSpeakers"]).output();
        }
    }
    let _ = machine.delete_subkey(KEY);
    Ok(())
}

/// Makes the driver known to Windows, noting its name there if it wasn't already.
fn stage(inf: &HSTRING) -> Result<()> {
    let mut path = [0u16; 260];
    let copy = |style, path: &mut [u16]| unsafe { SetupCopyOEMInfW(inf, None, SPOST_NONE, style, Some(path), None, None) };
    match copy(SP_COPY_NOOVERWRITE, &mut path) {
        Err(e) if e.code() == ERROR_FILE_EXISTS.to_hresult() => Ok(()),
        Err(e) => Err(e),
        Ok(()) => {
            let path = String::from_utf16_lossy(&path);
            let name = path.trim_end_matches('\0').rsplit('\\').next().unwrap_or_default().to_string();
            note("SpeakerDriver", &name);
            Ok(())
        }
    }
}

/// Adds or removes the speaker, after Windows asks for permission. Blocks; keeps the PC's default output.
pub fn change(add: bool) -> std::result::Result<(), String> {
    unsafe {
        let _ = CoInitializeEx(None, COINIT_MULTITHREADED);
    }
    let before = defaults();
    let exe = std::env::current_exe().map_err(|e| e.to_string())?;
    elevate(&HSTRING::from(exe.as_path()), if add { ADD } else { REMOVE })?;
    if add {
        // Windows may switch to a new speaker shortly after it appears.
        for _ in 0..12 {
            std::thread::sleep(std::time::Duration::from_millis(500));
            for ((role, was), (_, now)) in before.iter().zip(defaults()) {
                if let (Some(was), true) = (was, now != *was) {
                    let _ = set_default(was, *role);
                }
            }
        }
    }
    Ok(())
}

fn elevate(exe: &HSTRING, arg: &str) -> std::result::Result<(), String> {
    use windows::Win32::System::Threading::{GetExitCodeProcess, WaitForSingleObject, INFINITE};
    use windows::Win32::UI::Shell::{ShellExecuteExW, SEE_MASK_NOCLOSEPROCESS, SHELLEXECUTEINFOW};
    let arg = HSTRING::from(arg);
    let mut info = SHELLEXECUTEINFOW {
        cbSize: size_of::<SHELLEXECUTEINFOW>() as u32,
        fMask: SEE_MASK_NOCLOSEPROCESS,
        lpVerb: w!("runas"),
        lpFile: PCWSTR(exe.as_ptr()),
        lpParameters: PCWSTR(arg.as_ptr()),
        ..Default::default()
    };
    unsafe {
        ShellExecuteExW(&mut info).map_err(|_| "Windows needs your permission for this.".to_string())?;
        let mut code = 1;
        WaitForSingleObject(info.hProcess, INFINITE);
        let _ = GetExitCodeProcess(info.hProcess, &mut code);
        let _ = CloseHandle(info.hProcess);
        if code == 0 { Ok(()) } else { Err(format!("Windows refused (0x{code:08X}).")) }
    }
}

fn defaults() -> Vec<(ERole, Option<String>)> {
    [eConsole, eMultimedia, eCommunications]
        .map(|role| {
            let id = unsafe {
                CoCreateInstance::<_, IMMDeviceEnumerator>(&MMDeviceEnumerator, None, CLSCTX_ALL)
                    .and_then(|d| d.GetDefaultAudioEndpoint(eRender, role))
                    .and_then(|d| d.GetId())
                    .map(|raw| {
                        let id = raw.to_string().unwrap_or_default();
                        CoTaskMemFree(Some(raw.0 as _));
                        id
                    })
            };
            (role, id.ok())
        })
        .into()
}

/// Windows has no documented call for this; every audio switcher uses this one (IPolicyConfig::SetDefaultEndpoint).
fn set_default(id: &str, role: ERole) -> Result<()> {
    const CLIENT: GUID = GUID::from_u128(0x870af99c_171d_4f9e_af0d_e63df40c2bc9);
    const POLICY: GUID = GUID::from_u128(0xf8679f50_850a_41cf_9c72_430f290290c8);
    type SetDefaultEndpoint = unsafe extern "system" fn(*mut core::ffi::c_void, PCWSTR, ERole) -> windows::core::HRESULT;
    unsafe {
        let client: windows::core::IUnknown = CoCreateInstance(&CLIENT, None, CLSCTX_ALL)?;
        let mut policy = std::ptr::null_mut();
        client.query(&POLICY, &mut policy).ok()?;
        let policy = windows::core::IUnknown::from_raw(policy);
        // The 11th method after IUnknown's three.
        let vtable = *(policy.as_raw() as *const *const *const core::ffi::c_void);
        let set: SetDefaultEndpoint = std::mem::transmute(*vtable.add(13));
        set(policy.as_raw(), PCWSTR(HSTRING::from(id).as_ptr()), role).ok()
    }
}
