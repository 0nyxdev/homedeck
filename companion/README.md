# HomeDeck Companion (Windows)

A small tray app (Rust + Slint, about 35 MB RAM) that lets the Echo Show control whatever is playing on the PC: Spotify, browsers, VLC and anything else that shows up in the Windows media overlay. HomeDeck shows the track, the album art and Previous / Play-Pause / Next on the clock and on a full media screen.

It also:

- **Buttons**: custom buttons for the Show's PC screen (open an app, file or website, run a command, send a shortcut, change the volume, lock or sleep). The Show only sees each button's label and colour; what it does stays on the PC.
- **Echo Show**: every HomeDeck setting, editable from the PC. The Show shares its settings every 5 seconds and applies your changes with the same checks as its own settings screen. Logins and tokens are never sent; enter those on the Show.
- **Companion**: start with Windows, and updates. It checks GitHub releases at start and every 6 hours, updates itself, and installs the matching HomeDeck on the Show over wireless adb (it refuses while an alarm is showing).

## Build and run

```
cd companion
cargo build --release
target\release\homedeck-companion.exe
```

Closing the window keeps it in the tray; double-click the tray icon to reopen it. Turn on **Start with Windows** to launch it minimised at sign-in.

## Pair

1. In the companion, select **Copy code**.
2. On the Echo Show, hold the clock to open Settings → Connections → PC companion, paste the code and select **Pair PC**.

The code holds the HTTPS address, the certificate's SHA-256 fingerprint and a 256-bit token. HomeDeck pins the certificate and sends the token on every request. **Reset** issues a new token, so every paired device must pair again. If the PC's LAN address changes, a new certificate is made and you pair again.

Credentials live in `%LOCALAPPDATA%\HomeDeck\Companion`.

## Network

The companion listens on TCP 8765 on the PC's LAN address. Windows Firewall must allow inbound TCP 8765 from the Echo Show, ideally scoped to its address only:

```
New-NetFirewallRule -DisplayName "HomeDeck Companion (Echo Show)" -Direction Inbound -Action Allow -Protocol TCP -LocalPort 8765 -RemoteAddress <echo-show-ip> -Program <path-to>\homedeck-companion.exe
```

If the Echo Show is on a separate IoT network, the router must also allow it to reach the PC on that port.

## API

All requests need `Authorization: Bearer <token>`.

| Method | Path | Result |
|---|---|---|
| GET | `/v1/media` | `{available, source, title, artist, playing, canToggle, canPrevious, canNext, artId}` |
| GET | `/v1/media/art` | Album art bytes, 404 when none |
| POST | `/v1/media/{toggle,previous,next}` | 204 done, 409 refused by the player |
| GET | `/v1/buttons` | `[{id, label, color, caption}]` |
| POST | `/v1/buttons/{id}` | 204 ran, 404 unknown, 500 `{error}` |
| POST | `/v1/settings` | Body `{fields, applied, error}` from the Show; replies `{id, edits}` (id 0: nothing to apply) |

## Releases

Every push to `main` that touches the app or the companion runs `.github/workflows/release.yml`: it tests both, then publishes `vYYYY.M.N` (N counts releases that month) with `homedeck-<version>.apk` and `homedeck-companion-<version>.exe`. The APK is signed with the key in the `HOMEDECK_KEYSTORE_*` secrets, which must match the key the Show's install was signed with, or Android refuses the update.
