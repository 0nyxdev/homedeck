# Architecture

Two programs that pair over the home network. The Android app (`app/`) runs on the Echo Show and does everything that matters, glucose and alarms included, without the PC. The Windows companion (`companion/`) adds media, buttons, games, sound and updates.

## App: `com.homedeck`

Kotlin, Jetpack Compose, Room, DataStore, OkHttp, kotlinx.serialization. One Gradle module, no DI container: `HomeDeckApp` creates and connects everything.

| Package | What it does |
|---|---|
| (root) | `HomeDeckApp`: wiring, alarm inputs, mute, phone presence, weather. `MainActivity`: brightness, screen off, and the pager (Game wheel, Games, PC, Clock, Glucose, Home, Quick). `HomeOverlays`: Settings and the quick page |
| `glucose` | `LibreLinkUpClient` (HTTP), `GlucoseRepository` (session, Room history, the one `GlucoseState`), `GlucosePollService` (foreground poll loop and backoff), `demo/` |
| `alarm` | `AlarmFeed` (what the rules are given) and `AlarmEvaluator` (the rules), both pure; `AlarmController` (sound, wake lock, notification), `AlarmActivity`, `PhonePresence` |
| `settings` | `Settings` (and what makes one valid), `Schedules` (quiet and alarm hours), `StoredSettings` (each setting's place in the file, listed once), `SettingsRepository` (DataStore, logins), `SecretStore` (Keystore), screens, `ConfigIO` (files), `RemoteSettings` (every setting the companion can edit, listed once) |
| `media` | The companion's client: `PcClient`, `PcTls` (pinning), `PcDoor` (where the companion connects), `PcDiscovery`, `CompanionSync`, and the PC, Games and Game wheel pages |
| `home` | The Home page: `HomeState` (Home Assistant tiles), `Kuma` (status page), `HaSignIn`, `HomeAssistantClient` |
| `ui`, `widget`, `device`, `diagnostics`, `update`, `admin` | Panels and theme; room light; diagnostics; self-update; remote support |

```
LibreLinkUp --> GlucoseRepository.poll() --> Room history --> charts
                      |
                 GlucoseState --> screens, companion
                      |
    + settings, pauses, 30 s tick --> HomeDeckApp --> AlarmFeed --> AlarmController (asks AlarmEvaluator, plays)
```

- One poll loop, serialised by a `Mutex`. The alarm bridge runs on `Dispatchers.Default` in `HomeDeckApp`; `AlarmController` is one object with one lock.
- Inconsistent thresholds fall back to the defaults, so a bad combination never silences alarms.
- Every page stays composed, and "screen off" is a black cover over them. Anything that polls or animates must check that it can be seen.

## Companion

Rust and Slint; see [its README](../companion/README.md) for the protocol. The window's code runs on the UI thread and shares `server::Shared` with the server. Never hold one of its locks during network, adb or Windows calls: both the window and the Show's requests wait on them.
