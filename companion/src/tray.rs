//! The tray icon and its menu. The menu is a Slint window of its own (TrayMenu in ui/tray_menu.slint), shown and
//! hidden through Win32 so it can look like the app and still behave like a menu.

use crate::{keys, on_ui, AppWindow, TrayMenu};
use slint::ComponentHandle;
use std::time::Duration;
use tray_icon::{Icon, MouseButton, MouseButtonState, TrayIconEvent};

/// The HomeDeck house, shared with the exe's resource icon (build.rs).
pub fn app_icon(size: u32) -> image::RgbaImage {
    let icon = image::load_from_memory(include_bytes!("../assets/icon.png")).expect("valid icon");
    icon.resize(size, size, image::imageops::FilterType::Lanczos3).to_rgba8()
}

pub fn tray_icon_image() -> Icon {
    let rgba = app_icon(32);
    Icon::from_rgba(rgba.into_raw(), 32, 32).expect("valid icon")
}

/// One of this process's windows by title.
pub fn own_window(title: windows::core::PCWSTR) -> Option<windows::Win32::Foundation::HWND> {
    use windows::Win32::UI::WindowsAndMessaging::{FindWindowW, GetWindowThreadProcessId};
    unsafe {
        let hwnd = FindWindowW(None, title).ok()?;
        let mut pid = 0;
        GetWindowThreadProcessId(hwnd, Some(&mut pid));
        (pid == std::process::id()).then_some(hwnd)
    }
}

/// Makes the menu window once, off screen, to give it rounded corners and keep it off the taskbar.
/// From then on it is only shown and hidden by Windows: Slint's hide would drop those styles.
pub fn prepare_menu(menu: &TrayMenu) -> Result<(), slint::PlatformError> {
    use windows::Win32::Graphics::Dwm::{DwmSetWindowAttribute, DWMWA_WINDOW_CORNER_PREFERENCE, DWMWCP_ROUND};
    use windows::Win32::UI::WindowsAndMessaging::*;
    menu.window().set_position(slint::PhysicalPosition::new(-32000, -32000));
    menu.show()?;
    // The window itself only appears once the event loop runs.
    slint::Timer::single_shot(Duration::from_millis(400), || {
        if let Some(hwnd) = own_window(windows::core::w!("HomeDeck menu")) {
            unsafe {
                let _ = ShowWindow(hwnd, SW_HIDE);
                let style = GetWindowLongPtrW(hwnd, GWL_EXSTYLE);
                SetWindowLongPtrW(hwnd, GWL_EXSTYLE, (style | WS_EX_TOOLWINDOW.0 as isize) & !(WS_EX_APPWINDOW.0 as isize));
                let round = DWMWCP_ROUND;
                let _ = DwmSetWindowAttribute(hwnd, DWMWA_WINDOW_CORNER_PREFERENCE, &round as *const _ as _, std::mem::size_of_val(&round) as u32);
            }
        }
    });
    Ok(())
}

pub fn hide_menu() {
    use windows::Win32::UI::WindowsAndMessaging::{ShowWindow, SW_HIDE};
    if let Some(hwnd) = own_window(windows::core::w!("HomeDeck menu")) {
        let _ = unsafe { ShowWindow(hwnd, SW_HIDE) };
    }
}

thread_local! {
    static MENU_WATCH: slint::Timer = slint::Timer::default();
}

/// Closes the menu once it loses focus or the mouse is pressed anywhere else, like a real menu. Runs only while it is open.
fn watch_menu() {
    let mut had_focus = false;
    MENU_WATCH.with(|t| t.start(slint::TimerMode::Repeated, Duration::from_millis(80), move || {
        use windows::Win32::UI::Input::KeyboardAndMouse::{GetAsyncKeyState, VK_LBUTTON, VK_RBUTTON};
        use windows::Win32::UI::WindowsAndMessaging::{GetCursorPos, GetForegroundWindow, GetWindowRect, IsWindowVisible};
        let Some(hwnd) = own_window(windows::core::w!("HomeDeck menu")).filter(|&h| unsafe { IsWindowVisible(h) }.as_bool()) else {
            MENU_WATCH.with(slint::Timer::stop);
            return;
        };
        let (focused, pressed_outside) = unsafe {
            let (mut rect, mut at) = (Default::default(), Default::default());
            let _ = GetWindowRect(hwnd, &mut rect);
            let _ = GetCursorPos(&mut at);
            let inside = at.x >= rect.left && at.x < rect.right && at.y >= rect.top && at.y < rect.bottom;
            let pressed = GetAsyncKeyState(VK_LBUTTON.0 as i32) < 0 || GetAsyncKeyState(VK_RBUTTON.0 as i32) < 0;
            (GetForegroundWindow() == hwnd, pressed && !inside)
        };
        had_focus |= focused;
        if pressed_outside || (had_focus && !focused) {
            hide_menu();
        }
    }));
}

/// Shows the tray menu with a corner at the pointer, kept inside the work area whichever edge the taskbar is on.
pub fn open_menu(menu: &TrayMenu, x: i32, y: i32) {
    use windows::Win32::Foundation::RECT;
    use windows::Win32::UI::WindowsAndMessaging::*;
    let size = menu.window().size();
    let (w, h) = (size.width as i32, size.height as i32);
    let mut work = RECT::default();
    // ponytail: primary monitor's work area, where the tray lives; per-monitor if the taskbar moves.
    let _ = unsafe { SystemParametersInfoW(SPI_GETWORKAREA, 0, Some(&mut work as *mut _ as _), Default::default()) };
    let left = x.min(work.right - w).max(work.left);
    let top = if y - h >= work.top { y.min(work.bottom) - h } else { y.max(work.top) };
    menu.window().set_position(slint::PhysicalPosition::new(left, top));
    if let Some(hwnd) = own_window(windows::core::w!("HomeDeck menu")) {
        unsafe {
            let _ = ShowWindow(hwnd, SW_SHOW);
            let _ = SetForegroundWindow(hwnd);
        }
        watch_menu();
    }
}

/// Shows the window, restores it if minimised and brings it in front of other windows.
pub fn bring_forward(ui: &AppWindow) {
    use windows::Win32::UI::WindowsAndMessaging::*;
    let _ = ui.show();
    unsafe {
        let Some(hwnd) = own_window(windows::core::w!("HomeDeck Companion")) else { return };
        if IsIconic(hwnd).as_bool() {
            let _ = ShowWindow(hwnd, SW_RESTORE);
        }
        if !SetForegroundWindow(hwnd).as_bool() || GetForegroundWindow() != hwnd {
            // Windows only hands focus to the app that had the last input; a tapped Alt counts.
            let _ = keys::send(&[0x12]);
            let _ = SetForegroundWindow(hwnd);
        }
    }
}

/// Menu choices, closing the menu like a real one, and the icon's clicks: one left click opens the
/// window, a right click opens the menu at the pointer.
pub fn wire(ui: &AppWindow, menu: &TrayMenu) {
    let (weak, menu_weak) = (ui.as_weak(), menu.as_weak());
    menu.on_chosen(move |what| {
        let Some(ui) = weak.upgrade() else { return };
        // Start with Windows is a switch: the menu stays open to show it flip.
        if what != "autostart" {
            hide_menu();
        }
        match what.as_str() {
            "quit" => {
                let _ = slint::quit_event_loop();
            }
            "mute" => ui.invoke_toggle_mute(),
            "autostart" => {
                let on = !ui.get_autostart();
                ui.set_autostart(on);
                ui.invoke_autostart_toggled(on);
                if let Some(m) = menu_weak.upgrade() {
                    m.set_autostart(ui.get_autostart());
                }
            }
            "open" | "buttons" | "pair" | "updates" => {
                ui.invoke_clear_search();
                match what.as_str() {
                    "buttons" => ui.set_tab(1),
                    "pair" => {
                        ui.set_tab(0);
                        ui.set_pair_open(true);
                    }
                    "updates" => {
                        ui.set_tab(2);
                        ui.invoke_check_updates();
                    }
                    _ => {}
                }
                bring_forward(&ui);
            }
            _ => {}
        }
    });
    // One left click opens the window; a right click opens the menu at the pointer.
    let (weak, menu_weak) = (ui.as_weak(), menu.as_weak());
    TrayIconEvent::set_event_handler(Some(move |event: TrayIconEvent| match event {
        TrayIconEvent::Click { button: MouseButton::Left, button_state: MouseButtonState::Up, .. }
        | TrayIconEvent::DoubleClick { button: MouseButton::Left, .. } => on_ui(&weak, |ui| bring_forward(&ui)),
        TrayIconEvent::Click { button: MouseButton::Right, button_state: MouseButtonState::Up, position, .. } => {
            let menu_weak = menu_weak.clone();
            let _ = slint::invoke_from_event_loop(move || {
                if let Some(m) = menu_weak.upgrade() {
                    open_menu(&m, position.x as i32, position.y as i32);
                }
            });
        }
        _ => {}
    }));
}
