# HomeDeck Companion (Windows)

A small tray app (Rust + Slint, about 35 MB RAM) that lets the Echo Show control whatever is playing on the PC: Spotify, browsers, VLC and anything else that shows up in the Windows media overlay. HomeDeck shows the track, the album art, Previous / Play-Pause / Next and the PC volume on the clock and on its PC page, left of the clock.

It also:

- **Echo Show**: pairing, and every HomeDeck setting, editable from the PC. The Show shares its settings every 2 seconds and applies your changes with the same checks as its own settings screen. Logins and tokens are never sent; enter those on the Show.
- **Buttons**: custom buttons for the Show's PC page (open an app, file or website, run a command, send a shortcut, change the volume, lock or sleep), each with a colour and an optional picture. Drag tiles to reorder them. The Show only sees each button's label, colour, picture and a short caption; what it does stays on the PC.
- **Settings**: start with Windows, and updates. It checks GitHub releases at start and every 6 hours, updates itself, and installs the matching HomeDeck on the Show over wireless adb (it refuses while an alarm is showing).

## Build and run

```
cd companion
cargo build --release
target\release\homedeck-companion.exe
```

Closing the window keeps it in the tray (turn off **Close to tray** to make closing quit). Double-click the tray icon, or launch it again, to bring the window to the front; only one copy runs at a time. **Start with Windows** launches it in the tray at sign-in, and **Start in tray** does the same for every launch.

While the Show is connected, the **Echo Show** page shows its reading, alarm and mute state, screen brightness and room light, with a **Mute** / **Unmute** button. The tray icon shows the reading (red when low, orange when high), and the tooltip spells it out with the trend. Turn off **Glucose in tray** in Settings to keep the reading off the PC.

A **Mute microphone** button mutes the PC's default microphone; its tile on the Show turns red while it is muted.

Keyboard: **Ctrl+S** applies Echo Show settings or saves the button being edited, **Ctrl+F** searches settings, **Esc** closes the editor or setup guide.

## Pair

1. On the Echo Show, swipe right from the clock. The PC page looks for the companion by itself (port 8765 on the Show's own /24, 192.168.1.x and 192.168.0.x) and asks the first PC it finds.
2. On the PC, select **Allow** in the prompt that pops up. Nothing pairs without it.

If the Show can't find the PC (another subnet), use **Other ways to pair** in the companion: enter the Show's address and select **Pair** (over wireless adb, the connection updates use), or **Settings → Pairing code → Copy** and paste it under **Pair with a code instead** on the Show.

The code holds the HTTPS address, the certificate's SHA-256 fingerprint and a 256-bit token. HomeDeck pins the certificate and sends the token on every request. **New code** issues a new token, so every paired device must pair again. If the PC's LAN address changes, a new certificate is made and you pair again.

Credentials live in `%LOCALAPPDATA%\HomeDeck\Companion`.

## Network

The companion listens on TCP 8765 on the PC's LAN address. Windows Firewall must allow inbound TCP 8765 from the Echo Show, ideally scoped to its address only:

```
New-NetFirewallRule -DisplayName "HomeDeck Companion (Echo Show)" -Direction Inbound -Action Allow -Protocol TCP -LocalPort 8765 -RemoteAddress <echo-show-ip> -Program <path-to>\homedeck-companion.exe
```

If the Echo Show is on a separate IoT network, the router must also allow it to reach the PC on that port.

## API

All requests need `Authorization: Bearer <token>`, except the three pairing routes marked "No token".

| Method | Path | Result |
|---|---|---|
| GET | `/v1/media` | `{available, source, title, artist, playing, canToggle, canPrevious, canNext, artId, muted}`; `muted` is absent when the PC has no speakers |
| GET | `/v1/media/art` | Album art bytes, 404 when none |
| POST | `/v1/media/{toggle,previous,next}` | 204 done, 409 refused by the player |
| POST | `/v1/media/{volume-up,volume-down,mute}` | 204 done, 500 `{error}` |
| GET | `/v1/buttons` | `[{id, label, color, caption, image?, active?}]`; `image` is a hash that changes with the picture, `active` is true while a microphone button's mic is muted |
| GET | `/v1/buttons/{id}/image` | The button's picture as PNG, 404 when none |
| POST | `/v1/buttons/{id}` | 204 ran, 404 unknown, 500 `{error}` |
| GET | `/v1/hello` | No token: `{app, name}`, how the Show finds the PC |
| POST | `/v1/pair` | No token: body `{device}`; `{id}`, and the PC shows an Allow prompt (409 while another Show is asking) |
| GET | `/v1/pair/{id}` | No token: 202 waiting, 200 `{token}` once allowed (handed over once), 403 denied, 404 expired after 2 minutes |
| POST | `/v1/settings` | Body `{fields, applied, error, status?}` from the Show; replies `{id, edits, mute?}` (id 0: nothing to apply; `mute` until the Show's status matches) |

## Releases

Every push to `main` that touches the app or the companion runs `.github/workflows/release.yml`: it tests both, then publishes `vYYYY.M.N` (N counts releases that month) with `homedeck-<version>.apk` and `homedeck-companion-<version>.exe`. The APK is signed with the key in the `HOMEDECK_KEYSTORE_*` secrets, which must match the key the Show's install was signed with, or Android refuses the update.
