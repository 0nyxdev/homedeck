# Architecture

Three programs that pair over the home network. The Android app (`app/`) runs on the Echo Show and does everything that matters, glucose and alarms included, without the PC. The Windows companion (`companion/`) adds media, buttons, games, sound and updates. The phone app (`phone/`) changes the Show's settings and page.

## App: `com.homedeck`

Kotlin, Jetpack Compose, Room, DataStore, OkHttp, kotlinx.serialization. No DI container: `HomeDeckApp` creates and connects everything.

| Package | What it does |
|---|---|
| (root) | `HomeDeckApp`: wiring, alarm inputs, mute, weather. `CompanionSync`: reports to the companion and applies its edits. `MainActivity`: screen off, day or night, and the pager. `Pages` (which pages, in what order) and `Brightness` are pure. `HomeOverlays`: Settings and the quick page |
| `glucose` | `LibreLinkUpClient` (HTTP), `GlucoseRepository` (session, Room history, the one `GlucoseState`), `GlucosePollService` (foreground poll loop and backoff), `Readings` and `GlucoseUnit` (trend, bands, units; pure), `demo/` |
| `alarm` | `AlarmFeed` (what the rules are given) and `AlarmEvaluator` (the rules), both pure; `AlarmController` (sound, wake lock, notification), `AlarmActivity`, `PhoneWatch` (is the phone away?) and `PhonePresence` (asking it over Bluetooth) |
| `settings` | `Settings` (and what makes one valid), `Schedules` (quiet and alarm hours), `StoredSettings` (each setting's place in the file, listed once), `SettingsRepository` (DataStore, logins), `SecretStore` (Keystore), screens, `ConfigIO` (files), `RemoteSettings` (every setting the companion can edit, listed once) |
| `media` | The companion's client: `PcClient` and `PcMessages` (all that is sent), `PcTls` (pinning), `PcDoor` (where the companion connects), `PcDiscovery`, and the PC page |
| `remote` | `PhoneDoor` (where the phone app connects) and pairing with it; `PhoneSync` in the root answers |
| `pet` | A pixel dog or cat to look after, drawn in code and kept in `pet.json` on the Show |
| `games`, `wheel` | The Games page and the Game Night Wheel, both through `PcClient` |
| `home` | The Home page: `HomeState` (Home Assistant tiles), `Kuma` (status page), `HaSignIn`, `HomeAssistantClient` |
| `ui`, `widget`, `device`, `diagnostics`, `update`, `admin` | Panels and theme; room light; diagnostics; self-update; remote support |

Which package may use which is listed in `BoundariesTest`, and fails there when it changes. Only the root package knows them all.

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

## Phone app: `com.homedeck.phone`

Asks, and the Show answers: settings, status and pages, every two seconds while it is open. `link/` holds what both sides share: the messages (`Wire`), certificate pinning, and the phone's end of the connection (`PhoneLink`), which the app's `PhoneDoorTest` runs against the real `PhoneDoor`. The phone app itself is `EchoModel` (the connection), `Layout` (where each setting goes; its test reads `RemoteSettings.kt`), `Picture` (cuts a photo to the Show's screen), and the screens. It makes no sound and sends no notifications. It is published to its own `phone` release, never next to the Show's APK.

## Companion

Rust and Slint; see [its README](../companion/README.md) for the protocol, and [`contract/`](../contract) for an example of each message, which the tests of both sides read. The window's code runs on the UI thread and shares `server::Shared` with the server. Never hold one of its locks during network, adb or Windows calls: both the window and the Show's requests wait on them.
