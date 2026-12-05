# Architecture

Single Android module `app`, package `com.homedeck`. Kotlin, Jetpack Compose, Room, DataStore, OkHttp, kotlinx.serialization.

## Packages (as implemented)

| Package | Contents | State |
|---|---|---|
| `com.homedeck` | `HomeDeckApp` (wiring, no DI container), `MainActivity`: landscape, immersive, `HorizontalPager` with 3 pages (Clock, Glucose, Deck), night palette and window brightness | Wired; device run OUTSTANDING |
| `glucose` | `LibreLinkUpClient` (HTTP), `GlucoseRepository` (poll, session cache, Room writes), `GlucosePollService` (foreground service, 60 s loop with backoff), `BootReceiver`, Room `HomeDeckDatabase` / `GlucoseDao` / `GlucoseEntity`, `GlucoseReading` + `Trend` | Started by `HomeDeckApp` (when credentials exist) and by `BootReceiver` |
| `alarm` | `AlarmEvaluator` (pure function), `AlarmController` (sound, wake lock, full-screen notification), `AlarmActivity` | Evaluator tested; controller driven by `HomeDeckApp` |
| `deck` | `DeckButton` (model), `DeckRepository`, `HomeAssistantClient` (REST: service call, state read) | Model and REST client tested; `DeckPanel` calls them from `MainActivity` |
| `settings` | `SettingsRepository` (DataStore `homedeck`), `SecretStore` (Android Keystore AES-GCM), `SettingsScreen` | Wired; DataStore not unit-tested |
| `ui` | `Theme` (day/night palettes, `isNightAt`), `ui/clock` (`ClockPanel`), `ui/glucose` (`GlucosePanel` with Canvas chart), `ui/deck` (`DeckPanel`) | Wired |

Not present yet: quick controls, app drawer, demo source, Wake-on-LAN, WebSocket, config import/export, diagnostics, launcher resources (no `res/` directory, so no icon or strings), Room DAO tests.

## Data flow

```
LibreLinkUp API --HTTPS--> LibreLinkUpClient --> GlucoseRepository.poll()
                                                   |-- Room (glucose history)
                                                   |-- StateFlow<GlucoseState> (UI, alarms)
GlucosePollService loop (60 s) --calls--> GlucoseRepository.poll()
HomeDeckApp: glucose.state + settings + 30 s tick
                 --> AlarmController.update(latest reading, AlarmSettings)
                 --> AlarmEvaluator.evaluate (pure) --> sound / notification
```

`HomeDeckApp.applyAlarms` falls back to default thresholds (keeping the enabled flag) when the stored thresholds are inconsistent, so a bad combination does not silence alarms.

## Threading

- Network calls run on `Dispatchers.IO` inside `LibreLinkUpClient.send`.
- `GlucoseRepository` serialises polls with a `Mutex` and caches the LibreLinkUp session in memory.
- `AlarmController` is a Kotlin `object` with `@Synchronized` methods and a `StateFlow` status. Simple, with one global lock (see the `ponytail:` note in the source).
- Poll loop is one coroutine in a `SupervisorJob` scope; repeated `onStartCommand` calls do not start a second loop.
- Alarm bridge runs on `Dispatchers.Default` in `HomeDeckApp`.

## Settings and secrets

- Non-secret settings: DataStore preferences.
- Secrets (LibreLinkUp email and password, Home Assistant token): encrypted with `SecretStore` before being written to DataStore. See `docs/SECURITY.md`.

## Known inconsistencies

- Default thresholds: `Settings` and `AlarmSettings` default to 250 mg/dL high and 20 min stale, but `SettingsRepository` reads a missing stored value as 180 mg/dL and 15 min. The fallbacks in `SettingsRepository` still need reconciling.
- Glucose database and DataStore are not excluded from Android backup (`allowBackup` not set in the manifest; default is true at targetSdk 30).
- Evaluator does not reject future-dated readings as stale (see `docs/ALARM_BEHAVIOUR.md`).
