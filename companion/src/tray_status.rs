//! The Echo Show's status on the PC: glucose drawn into the tray icon, and whether the PC is "on air".

use winreg::enums::HKEY_CURRENT_USER;
use winreg::RegKey;

const CONSENT: &str = r"Software\Microsoft\Windows\CurrentVersion\CapabilityAccessManager\ConsentStore";

/// Whether an app is using the microphone or camera right now. Windows records each app's last use under
/// the privacy consent store; an entry that started and has no stop time is still in use.
pub fn on_air() -> bool {
    let Ok(store) = RegKey::predef(HKEY_CURRENT_USER).open_subkey(CONSENT) else { return false };
    ["microphone", "webcam"].iter().any(|cap| store.open_subkey(cap).is_ok_and(|k| in_use(&k, true)))
}

fn in_use(key: &RegKey, top: bool) -> bool {
    key.enum_keys().flatten().any(|name| {
        let Ok(app) = key.open_subkey(&name) else { return false };
        // Desktop apps sit one level down, under NonPackaged.
        if top && name == "NonPackaged" {
            return in_use(&app, false);
        }
        let value = |n: &str| app.get_value::<u64, _>(n).ok();
        value("LastUsedTimeStop") == Some(0) && value("LastUsedTimeStart").is_some_and(|v| v != 0)
    })
}

/// 3x5 digits, each row 3 bits wide, most significant bit on the left.
const DIGITS: [[u8; 5]; 10] = [
    [7, 5, 5, 5, 7],
    [2, 6, 2, 2, 7],
    [7, 1, 7, 4, 7],
    [7, 1, 7, 1, 7],
    [5, 5, 7, 1, 1],
    [7, 4, 7, 1, 7],
    [7, 4, 7, 5, 7],
    [7, 1, 1, 1, 1],
    [7, 5, 7, 5, 7],
    [7, 5, 7, 1, 7],
];

/// A 32x32 tray icon showing a reading such as "5.2" or "180" on a background for its level,
/// or None when the text isn't a number.
pub fn glucose_icon(text: &str, level: &str) -> Option<image::RgbaImage> {
    if text.is_empty() || !text.chars().all(|c| c.is_ascii_digit() || c == '.') {
        return None;
    }
    // Width in font columns: 3 per digit, 1 per point, 1 between characters.
    let width: u32 = text.chars().map(|c| if c == '.' { 1 } else { 3 }).sum::<u32>() + text.len() as u32 - 1;
    let sx = 30 / width;
    if sx == 0 {
        return None;
    }
    let sy = (sx * 2).min(6);
    let background = match level {
        "urgent" | "low" => [255, 59, 48, 255],
        "high" => [255, 159, 10, 255],
        _ => [48, 48, 52, 255],
    };
    let mut img = image::RgbaImage::new(32, 32);
    for (x, y, p) in img.enumerate_pixels_mut() {
        // Rounded square: clip the corners.
        let corner = |v: u32| v.min(31 - v);
        let (cx, cy) = (corner(x), corner(y));
        if cx + cy >= 3 {
            *p = image::Rgba(background);
        }
    }
    let (mut x0, y0) = ((32 - width * sx) / 2, (32 - 5 * sy) / 2);
    for c in text.chars() {
        let (rows, cols) = match c {
            '.' => ([0, 0, 0, 0, 1], 1),
            d => (DIGITS[d.to_digit(10)? as usize], 3),
        };
        for (row, bits) in rows.iter().enumerate() {
            for col in 0..cols {
                if bits >> (cols - 1 - col) & 1 == 1 {
                    for dy in 0..sy {
                        for dx in 0..sx {
                            img.put_pixel(x0 + col * sx + dx, y0 + row as u32 * sy + dy, image::Rgba([255, 255, 255, 255]));
                        }
                    }
                }
            }
        }
        x0 += (cols + 1) * sx;
    }
    Some(img)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn readings_fit_the_tray_icon() {
        let white = |img: &image::RgbaImage| img.pixels().filter(|p| p.0 == [255, 255, 255, 255]).count();
        for text in ["5.2", "12.4", "180", "40", "3.9"] {
            let img = glucose_icon(text, "ok").unwrap_or_else(|| panic!("{text} should draw"));
            assert!(white(&img) > 20, "{text} draws digits");
        }
        // "1" is narrower than "8", so it lights fewer pixels.
        assert!(white(&glucose_icon("1.1", "ok").unwrap()) < white(&glucose_icon("8.8", "ok").unwrap()));
        assert_eq!(glucose_icon("12.4", "low").unwrap().get_pixel(16, 1).0, [255, 59, 48, 255]);
        assert!(glucose_icon("", "ok").is_none());
        assert!(glucose_icon("HI", "high").is_none());
        assert!(glucose_icon("123456789.0", "ok").is_none());
    }
}
