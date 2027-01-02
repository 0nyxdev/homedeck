# HomeDeck Companion (Windows)

A small tray app (Rust + Slint, about 35 MB RAM) that lets the Echo Show control whatever is playing on the PC: Spotify, browsers, VLC and anything else that shows up in the Windows media overlay. HomeDeck shows the track, the album art, Previous / Play-Pause / Next and the PC volume on the clock and on its PC page, left of the clock.

It also:

- **Echo Show**: pairing, and every HomeDeck setting, editable from the PC, on pages in the sidebar (Screen, Quiet hours, Clock, Glucose, Alarms, Pages, Connections). Settings that do nothing until another one is on stay hidden until it is. The search box (Ctrl+F) finds any setting, here or in App settings, and says which page it is on. The Show shares its settings every 2 seconds and applies your changes with the same checks as its own settings screen. Logins and tokens are never sent; enter those on the Show.
- **Buttons**: custom buttons for the Show's PC page (open an app, file or website, run a command, send a shortcut, change the volume, lock or sleep), each with a colour (presets or a colour wheel) and an optional picture, full width or half width. Drag tiles to reorder them. The Show only sees each button's label, colour, picture and a short caption; what it does stays on the PC.
- **Games**: with *Games page* turned on (HomeDeck settings → Connections on the Show, or Pages here; off by default), the Show gets a page left of the PC page with the games installed on this PC, most recently played first. Tap one to start it here. Finds Steam, Epic, GOG and Ubisoft Connect games; covers come from Steam's own files, and other games show their name.
- **Game wheel**: with *Game wheel page* turned on (off by default), friends share one list of games and spin for what to play: someone on the page is picked at random to spin, everyone votes, and a game that is voted down is off the wheel for that session. Each person has their own PC and Show. One of them selects *Copy invite code* under Game wheel here and the others paste it; anyone in the group can then change the list, or import a wheelofnames.com file. *Launch* starts the game on the PC paired with the Show that was tapped, or opens its Steam page.
- **PC sound (experimental, off by default)**: App settings → *Play PC sound on the Echo Show* sends what this PC plays to the Show, over the same pinned, token-protected connection. Expect a short delay and the odd dropout. A glucose alarm stops it at once, and it stays off until the alarm ends. If Steam is on the PC, turning it on also adds an output named "Echo Show" to Windows, to pick for everything or for one app. It uses the virtual speaker driver that Steam installs, which Microsoft has signed, but as a device of its own, so the speaker Steam or Sunshine uses is left alone. Turning it off (or uninstalling the companion) removes it again; Windows asks for permission each time. Without Steam it copies the default output.
- **App settings**: start with Windows, and updates. It checks for releases at start and every 6 hours (see Releases; no GitHub login needed), updates itself, and can install the matching HomeDeck on the Show over wireless adb (it refuses while an alarm is showing). The Show also updates itself: see its Settings → Tools, or **Update the Echo Show by itself** here.

## Install

Download `HomeDeckCompanionSetup-<version>.exe` from the latest release and run it. It installs for your Windows user only (no admin), adds HomeDeck Companion to the Start menu, and offers:

- **Start with Windows** (in the tray), on by default. The same switch is in the companion's App settings.
- A desktop shortcut, off by default.

Upgrading closes the running companion first. Uninstalling (Settings → Apps) removes the startup entry, and the firewall rule older versions added, but keeps the pairing in `%LOCALAPPDATA%\HomeDeck\Companion`, so a reinstall stays paired.

## Build and run

```
cd companion
cargo build --release
target\release\homedeck-companion.exe
```

Closing the window keeps it in the tray (turn off **Close to tray** to make closing quit). Click the tray icon, or launch it again, to bring the window to the front; only one copy runs at a time. Right-click it for the menu: the Show's reading and alarm state, **Open**, **Mute / Unmute Echo Show alarms**, **Edit buttons**, **Pair an Echo Show**, **Check for updates**, a **Start with Windows** switch and **Quit**. It closes on Esc or a click anywhere else. **Start with Windows** launches it in the tray at sign-in, and **Start in tray** does the same for every launch.

While the Show is connected, the **Echo Show** page shows its reading, alarm and mute state, screen brightness and room light, with a **Mute** / **Unmute** button. The tray icon shows the reading (red when low, orange when high), and the tooltip spells it out with the trend. Turn off **Glucose in tray** in Settings to keep the reading off the PC.

A **Mute microphone** button mutes the PC's default microphone; its tile on the Show turns red while it is muted.

Keyboard: **Ctrl+S** applies Echo Show settings or saves the button being edited, **Ctrl+F** searches settings, **Esc** closes the editor or setup guide.

## Pair

1. On the Echo Show, swipe right from the clock. The PC page waits for a companion to find it, which takes up to a minute, and asks the first PC that does. A companion that already has an Echo Show only looks for another while **Pair an Echo Show** (tray menu) is open.
2. On the PC, select **Allow** in the prompt that pops up. Nothing pairs without it.

If they don't find each other (another subnet), open **Other ways to pair** in the companion and enter the Echo Show's address, shown under **Pair another way** on its PC page. With that page open, the Show then asks to pair; with wireless debugging on, the companion pairs over adb, the connection updates use. Cancelling on the Show takes the prompt off the PC. As a last resort, copy the pairing code and paste it on the Show.

The code holds the HTTPS address, the certificate's SHA-256 fingerprint and a 256-bit token. HomeDeck pins the certificate and sends the token on every request. **New code** issues a new token, so every paired device must pair again.

**Changing addresses.** DHCP can move either device and nothing needs re-pairing. The companion remembers where its Shows were (`shows.json`) and tries there every 5 seconds; while one is missing it also searches its own /24, at first after 15 seconds and then less often, down to every 15 minutes.

Credentials live in `%LOCALAPPDATA%\HomeDeck\Companion`.

## Network

The companion connects to the Echo Show on TCP 8766, so the PC needs no firewall rule. It keeps three spare connections to each Show; the Show sends its HTTPS requests down those, with the companion as the server (`src/dial.rs`, and `PcDoor.kt` in the app). On connecting, the Show sends `HomeDeck1` and 16 random bytes, and the companion proves it has the token with their HMAC-SHA256. Until paired, it can only connect while the Show is looking for a PC.

It also listens on TCP 8765, for Shows with an older HomeDeck: on every interface if Windows Firewall has a rule that lets this exe in, as older installers added, and otherwise only on this PC itself.

If the Echo Show is on a separate IoT network, the router must allow the PC to reach it on TCP 8766 (and 5555 for updates over adb).

## API

All requests need `Authorization: Bearer <token>`, except the pairing routes marked "No token". [`contract/`](../contract) has an example of each message, tested by both sides. A 503 means Windows was busy for 3 seconds (a permission prompt on the PC, say) and the request was given up.

| Method | Path | Result |
|---|---|---|
| GET | `/v1/media` | `{available, source, title, artist, playing, canToggle, canPrevious, canNext, artId, muted?, hideCard?}`; `muted` is absent when the PC has no speakers |
| GET | `/v1/media/art` | Album art bytes, 404 when none |
| POST | `/v1/media/{toggle,previous,next}` | 204 done, 409 refused by the player |
| POST | `/v1/media/{volume-up,volume-down,mute}` | 204 done, 500 `{error}` |
| GET | `/v1/buttons` | `[{id, label, color, caption, image?, active?, half?}]`; `image` is a hash that changes with the picture, `active` is true while a microphone button's mic is muted |
| GET | `/v1/buttons/{id}/image` | The button's picture as PNG, 404 when none |
| POST | `/v1/buttons/{id}` | 204 ran, 404 unknown, 500 `{error}` |
| GET | `/v1/hello` | No token: `{app, name}`, how the Show finds the PC |
| POST | `/v1/pair` | No token: body `{device}`; `{id}`, and the PC shows an Allow prompt (409 while another Show is asking) |
| GET | `/v1/pair/{id}` | No token: 202 waiting, 200 `{token}` once allowed (handed over once), 403 denied, 404 expired after 2 minutes |
| DELETE | `/v1/pair/{id}` | No token: takes the prompt off the PC; 204 |
| POST | `/v1/settings` | Body `{fields, applied, error?, status?, haEntities?}` from the Show; replies `{id, edits, mute?, testAlarm?, testVolume?, testSound?, audio?, haSignIn?, haEntities?, macs?, wallpaper?, screen?}` (id 0: nothing to apply; `mute` until the Show's status matches; `audio` while PC sound is turned on) |
| GET | `/v1/games` | `{ready, games: [{id, name, store, cover}]}`, most recently played first; `ready` is false during the first scan |
| GET | `/v1/games/{id}/cover` | 160×240 JPEG, or 404 |
| POST | `/v1/games/{id}` | Starts it: 204, 404 unknown, 500 `{error}` |
| GET | `/v1/screen/{after}` | This PC's screen once it differs from picture number `after`: 8 bytes of number, then a JPEG; 204 when nothing changed for a second, 404 while switched off |
| POST | `/v1/screen/touch` | Body `{x, y, action: tap/hold/scroll, lines?}`, `x` and `y` from 0 to 1 |
| GET | `/v1/wallpaper` | The picture for behind the clock (JPEG), or 404; `wallpaper` above is its hash |
| GET | `/v1/wheel` | The wheel as this PC sees it: `{me, group, people, slices, round?}`. Asking counts as having the page open |
| GET | `/v1/wheel/cover` | Cover of the game it landed on, or 404 |
| POST | `/v1/wheel/{start,spin,yes,no,finish}` | Moves the round on: 200 with the wheel as it is now, 409 when it can't be done now |
| POST | `/v1/wheel/leave` | This Show closed the page: 204 |
| POST | `/v1/wheel/launch` | Starts the game it landed on here, or opens its Steam page: 204, 404 nothing to start, 500 `{error}` |
| POST | `/v1/wheel/name` | Body `{name}`: what the others see |
| POST | `/v1/wheel/games/{id}` | Adds an installed Steam game: 204, 404 unknown, 409 `{error}` already listed or full |
| GET | `/v1/night` | The game night the group plans: `{me, people, night?}`. It is on once everyone asked said yes |
| POST | `/v1/night` | Body `{at}`, in milliseconds since 1970: proposes one in place of the last. 200 with the plan, 409 when it is in the past |
| POST | `/v1/night/{yes,no,cancel}` | Answers it or calls it off: 200 with the plan, 409 when it can't be done now |
| POST | `/v1/night/calendar/{google,outlook}` | Opens that website's page for a new event here, filled in: 204 |
| GET | `/v1/nerdochat/{rev}`, `/v1/nerdochat/room/{rev}` | Messages that arrived after `rev` (0: all), and who is there: `{rev, me, group, people, messages}`. `room` counts as having the page open |
| POST | `/v1/nerdochat` | Body `{colour, png}`: sends one, 208 by 80 in base64. 204, or 400 when it isn't one |
| POST | `/v1/nerdochat/leave` | This Show closed the page: 204 |
| GET | `/v1/audio` | What the PC is playing, as endless 48 kHz stereo 16-bit little-endian PCM; 404 while turned off |

## AI apps (MCP)

With "Let AI apps change settings" on (App settings, off by default), AI apps on this PC can change the settings of the Echo Show and the companion over the Model Context Protocol. An app runs `homedeck-companion.exe --mcp`; for Claude Code:

```
claude mcp add --scope user homedeck -- "%LOCALAPPDATA%\Programs\HomeDeck Companion\homedeck-companion.exe" --mcp
```

Tools: `get_settings`, `change_settings`, `set_background_picture`, `get_buttons`, `set_buttons`, `get_wheel`, `change_wheel`, `get_game_night`, `plan_game_night`, `get_nerdochat`, `send_nerdochat` (`src/mcp.rs`). The messages go to the running companion through a named pipe only the same Windows user can write to; nothing listens on the network. Logins, the patient ID and glucose readings are never given out. Changes on the Glucose and Alarms pages are refused until the app says the user confirmed them. Buttons that run commands can't be made this way.

## Releases

Every push to `main` that touches the app or the companion runs `.github/workflows/ci.yml`: it tests and builds both side by side, then, once every check passes, publishes `vYYYY.M.N` (N counts releases that month) with `homedeck-<version>.apk`, `homedeck-companion-<version>.exe` and `HomeDeckCompanionSetup-<version>.exe` (built from `installer/HomeDeckCompanion.iss` with Inno Setup).

The updater reads releases from this repo without a login. The APK is signed with the key in the `HOMEDECK_KEYSTORE_*` secrets, which must match the key the Show's install was signed with, or Android refuses the update.
