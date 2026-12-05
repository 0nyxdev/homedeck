# Architecture

Single Android module `app`, package `com.homedeck`. Kotlin, Jetpack Compose, Room, DataStore, OkHttp, kotlinx.serialization.

## Packages (as implemented)

| Package | Contents | State |
|---|---|---|
| `com.homedeck` | `MainActivity`: landscape, immersive, `HorizontalPager` with 3 pages (Clock, Glucose, Deck) | Partial |
| `glucose` | `LibreLinkUpClient` (HTTP), `GlucoseRepository` (poll, session cache, Room writes), `GlucosePollService` (foreground service, 60 s loop with backoff), `BootReceiver`, Room `HomeDeckDatabase` / `GlucoseDao` / `GlucoseEntity`, `GlucoseReading` + `Trend` | Logic present; not started by the app |
| `alarm` | `AlarmEvaluator` (pure function), `AlarmController` (sound, wake lock, full-screen notification), `AlarmActivity` | Evaluator tested; controller not driven |
| `deck` | `DeckButton` (model), `HomeAssistantClient` (REST: service call, state read) | Model and REST client tested; no UI wiring |
| `settings` | `SettingsRepository` (DataStore `homedeck`), `SecretStore` (Android Keystore AES-GCM), `SettingsScreen` | Storage present; UI not reviewed for wiring |
| `ui/clock`, `ui/deck`, `ui/glucose` | Compose panels | `GlucosePanel` is a placeholder; others partial |

Not present yet: `HomeDeckApplication`, chart, quick controls, app drawer, demo source, Wake-on-LAN, WebSocket, config import/export, diagnostics, launcher resources (no `res/` directory, so no icon or strings).

## Data flow (intended)

```
LibreLinkUp API --HTTPS--> LibreLinkUpClient --> GlucoseRepository.poll()
                                                   |-- Room (glucose history)
                                                   |-- StateFlow<GlucoseState> (UI)
GlucosePollService loop (60 s) --calls--> GlucoseRepository.poll()
UI/Service --> AlarmController.update(latest reading, AlarmSettings)
                 --> AlarmEvaluator.evaluate (pure) --> sound / notification
```

The middle arrow for alarms is missing: nothing calls `AlarmController.update()` yet.

## Threading

- Network calls run on `Dispatchers.IO` inside `LibreLinkUpClient.send`.
- `GlucoseRepository` serialises polls with a `Mutex` and caches the LibreLinkUp session in memory.
- `AlarmController` is a Kotlin `object` with `@Synchronized` methods and a `StateFlow` status. Simple, with one global lock (see the `ponytail:` note in the source).
- Poll loop is one coroutine in a `SupervisorJob` scope; repeated `onStartCommand` calls do not start a second loop.

## Settings and secrets

- Non-secret settings: DataStore preferences.
- Secrets (LibreLinkUp email and password, Home Assistant token): encrypted with `SecretStore` before being written to DataStore. See `docs/SECURITY.md`.

## Known inconsistencies

- Default high threshold: `SettingsRepository` uses 180 mg/dL and stale 15 min; `AlarmSettings` defaults are 250 mg/dL and 20 min. These must be reconciled before alarms are wired.
- Glucose database and DataStore are not excluded from Android backup (`allowBackup` not set in the manifest; default is true at targetSdk 30).
- Evaluator does not reject future-dated readings as stale (see `docs/ALARM_BEHAVIOUR.md`).
