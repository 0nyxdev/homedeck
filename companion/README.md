# HomeDeck Companion (Windows)

A small tray app (Rust + Slint, about 35 MB RAM) that lets the Echo Show control whatever is playing on the PC: Spotify, browsers, VLC and anything else that shows up in the Windows media overlay. HomeDeck shows the track, the album art and Previous / Play-Pause / Next on the clock and on a full media screen.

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
