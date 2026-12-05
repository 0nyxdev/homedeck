# HomeDeck requirements audit

Audit of `app/src/**` against `docs/SPEC.md` (sections 1-33). Docs were not treated as evidence except where the requirement is the existence of a file. Status is strict:

- **Done**: code implements the requirement, with evidence in code or a test.
- **Partial**: some of the requirement is implemented; the notes say what is missing.
- **Missing**: not implemented.
- **Needs hardware**: needs the physical Echo Show, a live LibreLinkUp or Home Assistant account, GitHub, or a device-side measurement to verify.

Evidence paths are relative to the repo root. Line numbers refer to the current tree at commit `655aefe`.

## S1 Project objective

| ID | Requirement | Status | Evidence | Notes |
|---|---|---|---|---|
| S1.1 | Native Android home launcher covering clock, glucose, Stream Deck, navigation | Partial | `app/src/main/java/com/homedeck/MainActivity.kt:58-61` | Three panels exist; launcher, settings access, drawer, quick controls and demo mode are incomplete. |
| S1.2 | No subscriptions, mandatory hosting, Play Services or Amazon dependencies | Done | `app/build.gradle.kts` dependencies block | Only AndroidX, Compose, Room, OkHttp, kotlinx. |

## S2 Repository and project management

| ID | Requirement | Status | Evidence | Notes |
|---|---|---|---|---|
| S2.1 | Private GitHub repo named `homedeck` | Needs hardware | n/a | External account state; not verifiable from the tree. |
| S2.2 | Meaningful milestone commits | Done | `git log`: 5 milestone commits | |
| S2.3 | Never commit secrets | Done | `.gitignore` excludes `local.properties`, `*.jks`, `*.keystore`; `git ls-files` has no secret files | |
| S2.4 | Required docs exist (README, AGENTS, ARCHITECTURE, ROADMAP, HARDWARE, INSTALLATION, GLUCOSE_INTEGRATION, ALARM_BEHAVIOUR, TESTING, TROUBLESHOOTING, SECURITY) | Done | `git ls-files` | Existence only. Content not audited against code. |
| S2.5 | Maintain checklist of done and outstanding work | Partial | `docs/ROADMAP.md` (79 lines) | Not audited. |
| S2.6 | Implement the application, not only docs | Partial | whole tree | Core glucose and alarm paths exist; many MVP items absent. |

## S3 Target hardware

| ID | Requirement | Status | Evidence | Notes |
|---|---|---|---|---|
| S3.1 | Target only Echo Show 5 2nd gen (cronos), LineageOS 18.1 | Needs hardware | n/a | No device gating; nothing to gate. |
| S3.2 | Verify hardware specs against documentation | Partial | `docs/HARDWARE.md` | Exists, not audited. |
| S3.3 | ABI-safe dependencies (32-bit ARM userspace) | Needs hardware | `app/build.gradle.kts` | No NDK or native code declared. APK ABI unverified. |
| S3.4 | Explicitly identify unverified hardware capabilities | Partial | `docs/HARDWARE.md` | Not audited. |
| S3.5 | No support for other devices | Done | n/a | |
| S3.6 | No custom ROM work | Done | n/a | |

## S4 Engineering principles

| ID | Requirement | Status | Evidence | Notes |
|---|---|---|---|---|
| S4.1 | Single application module | Done | `settings.gradle.kts`; `app/` only | |
| S4.2 | Lightweight wiring, no DI framework | Done | `app/src/main/java/com/homedeck/HomeDeckApp.kt:30-33` | Lazy singletons. |
| S4.3 | No backend, microservices, JS UI or embedded browser | Done | whole tree | |
| S4.4 | No root required for ordinary functionality | Done | no `su` or root code | |
| S4.5 | Root only narrowly scoped and optional | Done | none implemented | |
| S4.6 | Sensible defaults, straightforward config | Partial | `app/src/main/java/com/homedeck/settings/SettingsRepository.kt:77-90` | Defaults exist; config UI is narrow. |

## S5 Technology stack

| ID | Requirement | Status | Evidence | Notes |
|---|---|---|---|---|
| S5.1 | Kotlin, Compose, Canvas, coroutines, StateFlow | Done | `app/src/main/java/com/homedeck/ui/glucose/GlucosePanel.kt:193-278` | |
| S5.2 | Compose HorizontalPager | Done | `MainActivity.kt:135` | |
| S5.3 | Room for glucose history | Done | `glucose/HomeDeckDatabase.kt:8`, `glucose/GlucoseDao.kt` | |
| S5.4 | Jetpack DataStore for settings | Done | `settings/SettingsRepository.kt:72` | |
| S5.5 | OkHttp and kotlinx.serialization | Done | `glucose/LibreLinkUpClient.kt`, `deck/HomeAssistantClient.kt` | |
| S5.6 | Foreground service and Keystore encryption | Done | `glucose/GlucosePollService.kt:47`, `settings/SecretStore.kt` | |
| S5.7 | Gradle KTS, version catalog, GitHub Actions CI | Done | `gradle/libs.versions.toml`, `.github/workflows/ci.yml` | |
| S5.8 | minSdk 30 | Done | `app/build.gradle.kts:15` | |
| S5.9 | Current compileSdk | Done | `app/build.gradle.kts:11` | compileSdk 35. |
| S5.10 | Assess targetSdk behaviour for FGS, alarms, notifications on Android 11 | Partial | `app/build.gradle.kts:17,38-39` | targetSdk pinned to 30 with a comment. No assessment in code. |
| S5.11 | Dependencies compatible with Android 11 and the device ABI | Needs hardware | `gradle/libs.versions.toml` | Not verifiable without a device build. |

## S6 Application structure

| ID | Requirement | Status | Evidence | Notes |
|---|---|---|---|---|
| S6.1 | Package layout approximating spec (launcher, core, glucose, panels, integrations, hardware, diagnostics) | Partial | `app/src/main/java/com/homedeck/` | Actual packages: alarm, deck, glucose, settings, ui. No launcher, core, integrations, hardware or diagnostics. |
| S6.2 | `HomeDeckApplication` class | Partial | `HomeDeckApp.kt:29` | Named `HomeDeckApp`. Spec allows adjustment. |
| S6.3 | `res/` resources (icon, strings, sounds) | Missing | no `app/src/main/res` directory | No launcher icon, no strings, no alarm sounds. |
| S6.4 | `androidTest/` source set | Missing | none | |
| S6.5 | Constructor injection, no DI framework | Done | `HomeDeckApp.kt` | |

## S7 Android launcher functionality

| ID | Requirement | Status | Evidence | Notes |
|---|---|---|---|---|
| S7.1 | Intent filters MAIN, HOME, DEFAULT | Done | `AndroidManifest.xml:22-27` | |
| S7.2 | Normal app launcher entry | Done | `AndroidManifest.xml:26` | LAUNCHER category. |
| S7.3 | Landscape-only orientation | Done | `AndroidManifest.xml:21`, `:35` | |
| S7.4 | Fullscreen immersive, hide system bars | Partial | `MainActivity.kt:66-71` | Bars hidden in `onCreate` only. |
| S7.5 | Restore immersive mode when appropriate | Missing | `MainActivity.kt` | No `onResume` or focus-change handling. |
| S7.6 | Handle system Home actions | Partial | `AndroidManifest.xml:20` singleTask | No `onNewIntent`; Home does not reset to clock panel. |
| S7.7 | Selectable as default launcher | Needs hardware | `AndroidManifest.xml` | Manifest is correct; selection is a device step. |
| S7.8 | Appears after boot once default | Needs hardware | `glucose/BootReceiver.kt:9` | BootReceiver restarts the glucose service only. Launcher behaviour is OS-side. |
| S7.9 | Preserve selected panel across recreation | Partial | `MainActivity.kt:118` | `rememberPagerState` is not saved. Only `settingsOpen` is saved (`:120`). |
| S7.10 | Configurable default startup panel | Missing | `MainActivity.kt:118` | Hard-coded to clock. |
| S7.11 | Access to Android system settings | Missing | none | |
| S7.12 | Application drawer | Missing | none | |
| S7.13 | Way to switch back to the original launcher | Missing | none | Only ADB, documented in `docs/INSTALLATION.md`. |
| S7.14 | Never trap the user in unrecoverable kiosk | Partial | `MainActivity.kt:127-132` | Back is consumed on the clock page and there is no in-app exit. |
| S7.15 | Document ADB install and default-launcher setup | Done | `docs/INSTALLATION.md` contains `set-home-activity` | Package and activity names match the manifest. Content not audited. |

## S8 Main user interface

| ID | Requirement | Status | Evidence | Notes |
|---|---|---|---|---|
| S8.1 | Designed for 960x480 landscape | Needs hardware | n/a | No device-specific layout check. |
| S8.2 | Not a portrait app rotated | Done | `AndroidManifest.xml:21` | |
| S8.3 | Dark by default | Done | `MainActivity.kt:97-106`, `ui/Theme.kt:30` | |
| S8.4 | Large, high-contrast type | Done | `ui/clock/ClockPanel.kt:173` (170sp), `ui/glucose/GlucosePanel.kt:136` (96sp) | |
| S8.5 | Readable from 1-3 m | Needs hardware | n/a | |
| S8.6 | Use device density (dp/sp, not px) | Done | all `ui/**` files | |
| S8.7 | Shared theme and reusable components | Partial | `ui/Theme.kt` | Palettes shared. Panels each build their own components. |
| S8.8 | Day and night themes | Partial | `ui/Theme.kt:29-45` | Day and night palettes exist. No user choice; day is black only. |
| S8.9 | Three swipeable panels: clock, glucose, Stream Deck | Done | `MainActivity.kt:58-61,135-151` | |
| S8.10 | Clock is default panel | Done | `MainActivity.kt:118` | |
| S8.11 | Additional deck pages | Done | `ui/deck/DeckPanel.kt:63-71,124-145` | |
| S8.12 | Swipe left and right | Done | `MainActivity.kt:135` | |
| S8.13 | Small page indicators near the bottom | Done | `MainActivity.kt:155-170` | |
| S8.14 | Tap indicators to navigate | Done | `MainActivity.kt:167` | |
| S8.15 | Smooth short transitions, ideally 60 FPS | Needs hardware | `MainActivity.kt:123` | Default pager animation. Frame rate unmeasured. |
| S8.16 | No mandatory gesture tutorial | Done | n/a | |
| S8.17 | Optional auto-return to default panel after inactivity | Missing | none | |
| S8.18 | Tap clock glucose indicator opens glucose panel | Done | `ui/clock/ClockPanel.kt:199`, `MainActivity.kt:140` | |
| S8.19 | Long-press deck button enters editing | Done | `ui/deck/DeckPanel.kt:104-107` | |
| S8.20 | Swipe down from top opens quick controls | Missing | none | |
| S8.21 | Alarm overlay takes priority over navigation | Done | `alarm/AlarmController.kt:163-184`, `alarm/AlarmActivity.kt` | Full-screen intent launches overlay. |
| S8.22 | Monitoring continues across navigation and other apps | Done | `glucose/GlucosePollService.kt:47` | Foreground service. |
| S8.23 | Long-press before entering chart inspection | Done | `ui/glucose/GlucosePanel.kt` (`detectDragGesturesAfterLongPress`) | Long press then drag shows nearest reading time and value. Release clears. |
| S8.24 | Quick controls: brightness, media volume, alarm test, night mode, Wi-Fi, glucose status, settings, drawer, system settings | Missing | none | No overlay. |
| S8.25 | No accidental disabling of critical monitoring | Done | `settings/SettingsScreen.kt` | Confirm dialogs for alarm off, credential delete and history clear. |

## S9 FreeStyle Libre glucose architecture

| ID | Requirement | Status | Evidence | Notes |
|---|---|---|---|---|
| S9.1 | LibreLinkUp is the only glucose source | Done | `glucose/LibreLinkUpClient.kt` | |
| S9.2 | No Nightscout, xDrip, Juggluco, BLE or custom server | Done | whole tree | |
| S9.3 | Never pairs with the sensor | Done | no BLE code | |
| S9.4 | Uses a separate follower account | Done | `settings/SettingsScreen.kt`, `settings/Onboarding.kt` | Follower guidance in settings and onboarding. |
| S9.5 | Does not interfere with phone app | Done | design; read-only API calls | |
| S9.6 | Cloud HTTPS path to LibreLinkUp | Done | `glucose/LibreLinkUpClient.kt:56-58` | |
| S9.7 | Documented as unofficial, may change | Done | `glucose/LibreLinkUpClient.kt:21`, `docs/GLUCOSE_INTEGRATION.md:7` | |
| S9.8 | Verify endpoints, headers, ToU, rate limits, licences | Needs hardware | `glucose/LibreLinkUpClient.kt:22-23` | Needs live credentials. Only `llu.android` 4.16.0 headers used. |
| S9.9 | No fabricated endpoints or credential harvesting | Done | `glucose/LibreLinkUpClient.kt` | |
| S9.10 | Onboarding: explain follower account | Done | `settings/Onboarding.kt` | Follower step explains the account. |
| S9.11 | Onboarding: explain how to invite follower | Done | `settings/Onboarding.kt` | Follower step explains how to invite. |
| S9.12 | Onboarding: collect email and password | Done | `settings/Onboarding.kt`, `settings/SettingsScreen.kt` | Onboarding collects login. Settings form also kept. |
| S9.13 | Secure authentication | Done | `glucose/LibreLinkUpClient.kt:62-96` | |
| S9.14 | Regional endpoint selection | Done | `glucose/LibreLinkUpClient.kt:81-85`, `:58` | Single redirect followed. |
| S9.15 | Retrieve connections and select the person | Partial | `settings/SettingsRepository.kt` (`lluPatientId`), `settings/SettingsScreen.kt` | Field and UI exist. `GlucoseRepository` still takes the first connection. |
| S9.16 | Test retrieving a reading | Partial | `settings/SettingsScreen.kt`, `settings/Onboarding.kt` | Test-connection callback. Caller must wire the fetch. |
| S9.17 | Display measurement timestamp and current glucose | Done | `ui/glucose/GlucosePanel.kt:113-137` | |
| S9.18 | Configure display units | Done | `settings/SettingsScreen.kt:77-79` | |
| S9.19 | Configure alarm thresholds from care settings | Partial | `settings/SettingsRepository.kt:85-87` | Fields exist. Defaults applied silently. |
| S9.20 | Audible alarm test during setup | Partial | `settings/SettingsScreen.kt`, `settings/Onboarding.kt` | Test-alarm callback in both. Caller must wire `AlarmController.test()`. |
| S9.21 | Confirm successful setup | Partial | `settings/Onboarding.kt` | Confirm step shows a summary. No check that a reading arrived. |
| S9.22 | Do not accept legal terms; instruct user on ToU | Partial | `settings/Onboarding.kt` | Tells user to accept terms in the LibreLinkUp app. Error mapping still in client. |
| S9.23 | Allow disabling and reconfiguring the integration | Partial | `settings/SettingsScreen.kt:132`, `MainActivity.kt:181-190` | Reconfigure and delete exist. No disable toggle. |
| S9.24 | Encrypt passwords and tokens with Keystore | Done | `settings/SecretStore.kt:17-57`, `settings/SettingsRepository.kt:131-132` | AES/GCM in AndroidKeyStore. |
| S9.25 | No plaintext credentials in DataStore | Done | `settings/SettingsRepository.kt:131-150` | |
| S9.26 | Never log credentials or auth headers | Done | no `Log.*` calls; `glucose/LibreLinkUpClient.kt:27,38` | `toString` is redacted. |
| S9.27 | Never disable TLS verification | Done | no TrustManager or hostname verifier overrides | |
| S9.28 | Token expiry and session renewal | Done | `glucose/GlucoseRepository.kt:89-102`, `glucose/LibreLinkUpClient.kt:92` | 60 s renew margin. Session dropped on 401 and retried once. |
| S9.29 | Avoid repeated login attempts | Done | `glucose/GlucoseRepository.kt:99-102` | Session cached. Invalid credentials stop the service (`GlucosePollService.kt:74-77`). |
| S9.30 | Handle revoked credentials | Done | `ui/glucose/GlucosePanel.kt` (`freshness` message) | Service stops. Panel shows "SIGN-IN NEEDED" with a settings prompt. |
| S9.31 | Distinguish invalid credentials from connectivity failures | Done | `glucose/GlucoseRepository.kt:70-75` | `authRequired` flag and separate messages. |
| S9.32 | Delete all stored authentication | Done | `settings/SettingsRepository.kt:153-159`, `settings/SettingsScreen.kt:132` | |
| S9.33 | Reading model: id, connectionId, measuredAt, receivedAt, mgdl, trend, source | Done | `glucose/GlucoseReading.kt`, `glucose/GlucoseEntity.kt`, `glucose/HomeDeckDatabase.kt` (`MIGRATION_1_2`) | Key is (timestamp, source). connectionId set from patientId; receivedAt set on store. |
| S9.34 | mg/dL canonical internal unit | Done | `glucose/GlucoseReading.kt`, `glucose/GlucoseEntity.kt:9` | |
| S9.35 | Standard mmol/L conversion | Done | `alarm/AlarmEvaluator.kt:7` (18.0182) | |
| S9.36 | UI defaults to mmol/L | Done | `settings/SettingsRepository.kt:78,97` | |
| S9.37 | UTC internal, local presentation | Done | `glucose/LibreLinkUpClient.kt:143-147`, `ui/Theme.kt:69` | |
| S9.38 | Unknown trend stays unknown, no inferred arrow | Done | `ui/Theme.kt:79-86`, `glucose/GlucoseReading.kt:12` | |
| S9.39 | Distinguish calculated delta from provider trend | Done | `ui/glucose/GlucosePanel.kt`, `ui/glucose/GlucoseMath.kt` (`formatDelta`) | Shows "+x per 5 min (calc)" beside the arrow, from `GlucoseState.deltaPerMinute`. Hidden when not current. |
| S9.40 | Foreground monitoring service independent of UI | Done | `glucose/GlucosePollService.kt:29,47` | |
| S9.41 | Monitoring continues when UI changes or other apps open | Done | `glucose/GlucosePollService.kt` | Runtime behaviour: Needs hardware for confirmation. |
| S9.42 | Coroutine loop, not WorkManager, for polling | Done | `glucose/GlucosePollService.kt:61-87` | |
| S9.43 | No overlapping requests or duplicate loops | Done | `glucose/GlucosePollService.kt:52`, `glucose/GlucoseRepository.kt:47,54` | Loop guard and mutex. |
| S9.44 | Polling interval about 60 s | Done | `glucose/GlucosePollService.kt:90` | |
| S9.45 | Configurable polling interval within safe limits | Partial | `settings/SettingsRepository.kt` (`pollIntervalSeconds`), `settings/SettingsScreen.kt` | Setting 30-300 s. Poll loop still uses a constant. |
| S9.46 | Retry with exponential backoff and jitter | Done | `glucose/GlucosePollService.kt` (`backoffMs`) | Unit tested in `test/.../glucose/poll/PollPolicyTest.kt`. |
| S9.47 | Respect Retry-After | Done | `glucose/GlucosePollService.kt:78-80`, `glucose/LibreLinkUpClient.kt` (`retryAfterSeconds`) | Tested by `http429CarriesRetryAfter` and `retryAfterAcceptsHttpDate`. |
| S9.48 | Authentication refresh | Done | `glucose/GlucoseRepository.kt:89-97` | |
| S9.49 | Connection status | Done | `ui/glucose/GlucosePanel.kt`, `ui/glucose/GlucoseMath.kt` (`freshnessLabel`) | LIVE, DELAYED, STALE, NO DATA, CONNECTING, OFFLINE, SIGN-IN NEEDED, NOT SET UP each with own text and colour. |
| S9.50 | Network availability detection | Partial | `glucose/NetworkMonitor.kt`, `glucose/GlucosePollService.kt` | ConnectivityManager default-network callback wakes backoff. Needs `ACCESS_NETWORK_STATE` in manifest (else timer-only). |
| S9.51 | Automatic recovery after outages | Partial | `glucose/GlucosePollService.kt` (`waitOrWake`) | Backoff retries plus network wake. Recovery untested on device. |
| S9.52 | Persistent monitoring settings | Done | `settings/SettingsRepository.kt` | DataStore. |
| S9.53 | Foreground notification | Done | `glucose/GlucosePollService.kt:41-47` | |
| S9.54 | Service health diagnostics | Partial | `glucose/GlucosePollService.kt` (`health`, `PollHealth`) | Snapshot of failure streak and next attempt. Not shown in UI. |
| S9.55 | Handle foreground-service startup restrictions by Android version | Done | `glucose/GlucosePollService.kt` (`start`) | Catches `IllegalStateException` (superclass of `ForegroundServiceStartNotAllowedException`). Runtime: Needs hardware. |
| S9.56 | No unnecessary permanent wake locks | Done | `alarm/AlarmController.kt:34,156-160` | Wake lock only while alarm sounds, 10 min cap. |
| S9.57 | Documented battery-optimisation exemption if needed | Needs hardware | `docs/TROUBLESHOOTING.md` | Needs device testing. |
| S9.58 | Boot receiver restores monitoring | Done | `glucose/BootReceiver.kt:9`, `AndroidManifest.xml:42-49` | Runtime: Needs hardware. |
| S9.59 | Document actual restart behaviour, no guarantees | Partial | `docs/` | Not audited. |

## S10 Glucose panel

| ID | Requirement | Status | Evidence | Notes |
|---|---|---|---|---|
| S10.1 | Top: current time | Missing | `ui/glucose/GlucosePanel.kt:102-116` | |
| S10.2 | Top: connection status | Done | `ui/glucose/GlucosePanel.kt` | See S9.49. |
| S10.3 | Top: selected person's name | Missing | none | |
| S10.4 | Top: last measurement age | Done | `ui/glucose/GlucosePanel.kt:113-115` | |
| S10.5 | Main: very large current reading | Done | `ui/glucose/GlucosePanel.kt:131-137` | |
| S10.6 | Main: mmol/L or mg/dL label | Done | `ui/glucose/GlucosePanel.kt:146` | |
| S10.7 | Main: large trend arrow | Done | `ui/glucose/GlucosePanel.kt:140-145` | Provider trend only. |
| S10.8 | Main: recent glucose change | Done | `ui/glucose/GlucosePanel.kt`, `ui/glucose/GlucoseMath.kt` (`formatDelta`) | Calculated, labelled "(calc)". |
| S10.9 | Main: clear textual status | Done | `ui/glucose/GlucosePanel.kt:103-128` | "LIVE", "STALE", "Last reading is N min old. Not current." |
| S10.10 | Bottom: historical graph | Done | `ui/glucose/GlucosePanel.kt:150-174,214-278` | |
| S10.11 | Target-range shading | Done | `ui/glucose/GlucosePanel.kt:236-240` | |
| S10.12 | Current glucose marker | Done | `ui/glucose/GlucosePanel.kt:260-267` | |
| S10.13 | Time axis | Done | `ui/glucose/GlucosePanel.kt:272-277` | Three labels. |
| S10.14 | Glucose axis | Done | `ui/glucose/GlucoseMath.kt` (`chartScale`, `chartTicks`) | Round ticks in user units, plus bold low and high labels. |
| S10.15 | Compact time-range selection | Done | `ui/glucose/GlucosePanel.kt` | 1h/3h/6h/12h/24h chips. Selected range highlighted. |
| S10.16 | Green, amber, red, grey colour semantics | Done | `ui/glucose/GlucosePanel.kt:88-93`, `ui/Theme.kt:29-45` | |
| S10.17 | Not colour alone | Done | `ui/glucose/GlucosePanel.kt` | Status words, DEMO badge and warning text carry state without colour. |
| S10.18 | Native Compose Canvas chart, no WebView | Done | `ui/glucose/GlucosePanel.kt:214` | |
| S10.19 | 1, 3, 6, 12, 24 h windows | Done | `ui/glucose/GlucosePanel.kt:60` | |
| S10.20 | Default 3 h | Done | `ui/glucose/GlucosePanel.kt:61` | |
| S10.21 | Real timestamps and accurate scaling | Done | `ui/glucose/GlucosePanel.kt:231-232` | |
| S10.22 | Configurable target-range shading | Partial | `ui/glucose/GlucosePanel.kt:161-162` | Uses the alarm low and high. No separate display range. |
| S10.23 | Clear low and high boundaries | Done | `ui/glucose/GlucosePanel.kt:243-244` | |
| S10.24 | Sensible axis labels | Done | `ui/glucose/GlucoseMath.kt` (`chartScale`) | Auto-scaled, round ticks. |
| S10.25 | Clear missing-data gaps | Done | `ui/glucose/GlucosePanel.kt:64,252` | 20 min gap breaks the line. |
| S10.26 | Optional inspection mode | Done | `ui/glucose/GlucosePanel.kt` | Long press and drag. Time and value label at nearest real reading, never interpolated. |
| S10.27 | Efficient drawing, no per-frame recalculation | Done | `ui/glucose/GlucosePanel.kt` (`buildGeometry` in `remember`) | Path, dots, gaps and ticks precomputed. Recomputed only on data, size or window change. |
| S10.28 | No interpolation, no smoothing | Done | `ui/glucose/GlucosePanel.kt:249-254` | |
| S10.29 | No readings | Done | `ui/glucose/GlucosePanel.kt:222-225` | |
| S10.30 | One reading | Done | `ui/glucose/GlucosePanel.kt:258` | |
| S10.31 | Irregular sample intervals | Done | `ui/glucose/GlucosePanel.kt:252` | |
| S10.32 | Duplicate readings | Done | `glucose/GlucoseEntity.kt:8`, `glucose/GlucoseDao.kt:10` | Upsert on timestamp primary key. |
| S10.33 | Out-of-order readings | Done | `glucose/GlucoseDao.kt:16` | ORDER BY timestamp ASC. |
| S10.34 | Long disconnected periods | Done | `ui/glucose/GlucosePanel.kt:252` | |
| S10.35 | Extreme values | Done | `ui/glucose/GlucosePanel.kt:229-230` | Axis widens to include values. |
| S10.36 | Unit changes | Done | `ui/glucose/GlucosePanel.kt:133`, `ui/Theme.kt:72-76` | |
| S10.37 | Date boundaries | Partial | `ui/glucose/GlucosePanel.kt:208-210` | Labels are HH:mm only. Multi-day ranges are ambiguous. |
| S10.38 | Daylight saving changes | Done | `ui/glucose/GlucosePanel.kt:208` | Epoch-based x axis, system zone labels. |
| S10.39 | Avoid expensive per-frame work | Done | `ui/glucose/GlucosePanel.kt` | See S10.27. |
| S10.40 | No medical recommendations | Done | n/a | |
| S10.41 | Stretch: time in range, min/max, average, summaries | Missing | none | Stretch goal. |

## S11 Supplementary glucose alarms

| ID | Requirement | Status | Evidence | Notes |
|---|---|---|---|---|
| S11.1 | Not presented as medical device or replacement | Partial | docs only | No in-app disclaimer. |
| S11.2 | Alarm engine independently testable, no Compose or Activity | Done | `alarm/AlarmEvaluator.kt:72-132`, `test/.../alarm/AlarmEvaluatorTest.kt` | |
| S11.3 | Low, high and urgent-low alarms | Done | `alarm/AlarmEvaluator.kt:104-117` | |
| S11.4 | Missing or stale data alarm | Done | `alarm/AlarmEvaluator.kt:99-101` | |
| S11.5 | Prolonged service or connectivity failure alarm | Missing | none | Only data age is evaluated. |
| S11.6 | Optional rapid-fall alert | Missing | none | Optional. |
| S11.7 | No predictive algorithms | Done | `alarm/AlarmEvaluator.kt` | |
| S11.8 | Configure low, high, urgent-low thresholds | Done | `settings/SettingsScreen.kt:83-86`, `settings/SettingsRepository.kt:85-87` | |
| S11.9 | Configure alarm enablement | Done | `settings/SettingsScreen.kt:81`, `alarm/AlarmEvaluator.kt:101,108,113` | Urgent low cannot be disabled, by design (`:104`). |
| S11.10 | Configure alarm sounds | Missing | none | |
| S11.11 | Configure alarm volume | Partial | `settings/SettingsRepository.kt` (`alarmVolumePercent`), `settings/SettingsScreen.kt` | Setting and UI. `AlarmController` does not read it yet. |
| S11.12 | Configure repeat behaviour | Partial | `settings/SettingsRepository.kt` (`alarmRepeatMinutes`), `settings/SettingsScreen.kt` | Setting and UI. Not consumed. |
| S11.13 | Configure snooze duration | Partial | `settings/SettingsRepository.kt` (`alarmSnoozeMinutes`), `settings/SettingsScreen.kt` | Setting and UI. Not consumed. |
| S11.14 | Configure data-loss timeout | Done | `settings/SettingsScreen.kt:87` | |
| S11.15 | Explicit threshold configuration during onboarding | Done | `settings/Onboarding.kt` | Threshold step needs explicit confirmation. MainActivity wiring pending. |
| S11.16 | Do not silently impose treatment thresholds | Partial | `settings/Onboarding.kt`, `settings/SettingsRepository.kt` | Onboarding requires confirmation. Code defaults still apply until the caller gates alarms on `onboardingComplete`. |
| S11.17 | Validate threshold consistency | Done | `settings/SettingsScreen.kt:147-151`, `alarm/AlarmEvaluator.kt:35-36`, `HomeDeckApp.kt:81-83` | |
| S11.18 | Display units correctly in alarm overlay | Partial | `alarm/AlarmActivity.kt` `AlarmScreen`, `AlarmController.Display.mmol` | Overlay honours `display.mmol`. Callers must pass the units preference (HomeDeckApp not yet wired). |
| S11.19 | Explicit alarm state machine | Partial | `alarm/AlarmEvaluator.kt:50-64` | Implicit via sets, no state enum. |
| S11.20 | Keep condition, sound, acknowledgement, snooze and resolution separate | Done | `alarm/AlarmEvaluator.kt:50-70` | |
| S11.21 | Acknowledgement does not mean back in range | Done | `test/.../AlarmEvaluatorTest.kt` `acknowledgementResetsOnResolution` | |
| S11.22 | Alarm deduplication | Done | `alarm/AlarmController.kt:105-112` | |
| S11.23 | Repetition policies | Missing | `alarm/AlarmController.kt:133` | Looping only. No repeat policy. |
| S11.24 | Configurable hysteresis | Partial | `settings/SettingsRepository.kt` (`hysteresisMgDl`), `settings/SettingsScreen.kt` | Setting and UI. `AlarmEvaluator` default still used. |
| S11.25 | Persistent alarm state | Done | `alarm/AlarmStateStore.kt`, `alarm/AlarmController.kt` `init`/`apply`, test `runtime/AlarmRuntimeTest.kt` | Acks, snoozes and last reading saved as JSON in SharedPreferences and restored in `init`. Round trip tested; device restart not run. |
| S11.26 | Priority handling | Done | `alarm/AlarmEvaluator.kt:9-10,127-129` | |
| S11.27 | Safe restart recovery | Partial | `alarm/AlarmController.kt` `init`, `HomeDeckApp.kt:60-70` | Acknowledgements and snoozes now restored. Latest reading still not hydrated from Room (gap 11, WP-D). |
| S11.28 | Independent stale-data alarm | Partial | `alarm/AlarmEvaluator.kt:101` | Stale is suppressed when alarms are disabled. |
| S11.29 | Overlapping conditions | Done | `test/.../AlarmEvaluatorTest.kt` `overlappingUrgentAndLow_soundsUrgentOnly` | |
| S11.30 | Historical import never triggers current alarm | Done | `alarm/AlarmEvaluator.kt:99`; test `importedHistoricalReadingDoesNotTriggerHighOrLow` | Only `latest` is evaluated. |
| S11.31 | Stale reading never presented as current low or high | Done | `alarm/AlarmEvaluator.kt:99-101`; test `oldLowReadingDoesNotRaiseLow` | |
| S11.32 | Future timestamps flagged in alarm engine | Done | `alarm/AlarmEvaluator.kt` (`FUTURE_TOLERANCE_MILLIS`); test `alarm/StartupGatingTest.kt` future-reading cases | Same 5 min tolerance as `GlucoseState.isStale`. |
| S11.33 | Use ALARM audio attributes | Done | `alarm/AlarmController.kt:126-131` | |
| S11.34 | Bundled offline alarm sounds | Done | `alarm/AlarmController.kt` `AlarmTones` | Tones generated in code as PCM, offline. No res/raw files needed. |
| S11.35 | Distinct sounds per alarm type | Done | `alarm/AlarmController.kt` `AlarmTones.samples`, test `runtime/AlarmRuntimeTest.kt` | Four distinct rhythms and pitches; test asserts they differ. |
| S11.36 | Looping playback | Done | `alarm/AlarmController.kt:133` | |
| S11.37 | Alarm volume never raised beyond configured level | Done | `alarm/AlarmController.kt` `startSound`, `AlarmTones.escalatedVolume` | STREAM_ALARM no longer forced. AudioTrack volume climbs from 20% to the configured ceiling over 60 s. |
| S11.38 | Audio focus handling | Done | `alarm/AlarmController.kt` `requestFocus` | Transient focus request with alarm attributes, abandoned on stop. Focus loss is ignored so the alarm is never ducked or paused. |
| S11.39 | Alarm test functionality | Partial | `alarm/AlarmController.kt` `test(type)` | Entry point plays a 10 s tone without touching state. Settings button not wired (WP-G). |
| S11.40 | Clear indication if playback fails | Done | `alarm/AlarmController.kt:107,109`, `alarm/AlarmActivity.kt:127-133` | |
| S11.41 | Verify speaker output on device | Needs hardware | n/a | |
| S11.42 | Investigate DND; no bypass claims | Needs hardware | n/a | No bypass claims made in code. |
| S11.43 | Overlay interrupts visible panel | Done | `alarm/AlarmController.kt:163-184`, `alarm/AlarmActivity.kt:36-55` | |
| S11.44 | Prominent full-screen alert | Done | `alarm/AlarmActivity.kt:81-149` | |
| S11.45 | Show reading and its age | Done | `alarm/AlarmActivity.kt:103-125` | |
| S11.46 | Show alarm type | Done | `alarm/AlarmActivity.kt:96-101` | |
| S11.47 | Show trend if available | Partial | `alarm/AlarmActivity.kt` `AlarmScreen`, `AlarmController.Display.trend` | Overlay shows caller-supplied trend label. HomeDeckApp does not pass it yet. |
| S11.48 | Large acknowledge and snooze buttons | Done | `alarm/AlarmActivity.kt:139-147` | Labelled "Dismiss", not "Acknowledge". |
| S11.49 | Brightness raised to configured alarm brightness | Partial | `alarm/AlarmActivity.kt` `onCreate`, `AlarmController.Display.brightness` | Reads brightness from Display (default 1.0). No settings field yet (S13.4, WP-G). |
| S11.50 | Wake screen where supported | Done | `alarm/AlarmActivity.kt:39-41` | Runtime: Needs hardware. |
| S11.51 | Play the alarm sound | Done | `alarm/AlarmController.kt:116-143` | |
| S11.52 | Readable at night | Needs hardware | `alarm/AlarmActivity.kt` `colorFor`, `AlarmScreen` | Black screen, per-type accent, 160 sp value and 120 dp buttons. Device check needed. |
| S11.53 | Full-screen notification when another app is foreground | Done | `alarm/AlarmController.kt:163-184`, `AndroidManifest.xml:9` | |
| S11.54 | No reliance on background activity launch | Done | `alarm/AlarmController.kt:163-184` | Full-screen intent only. |
| S11.55 | No rapid screen flashing | Done | `alarm/AlarmActivity.kt` | Static background. |
| S11.56 | Return to panel after acknowledge, keep unresolved indication | Partial | `alarm/AlarmActivity.kt:51` | `finish()` returns. No persistent indication on panels. |
| S11.57 | Reliability test matrix (13 scenarios) | Needs hardware | `docs/ALARM_BEHAVIOUR.md` | Most scenarios need device or emulator. |
| S11.58 | Document alarm limitations | Partial | `docs/ALARM_BEHAVIOUR.md` | Not audited. |
| S11.59 | High-importance notification channel | Done | `alarm/AlarmController.kt:53-61` | |
| S11.60 | Alarm pipeline fed on every state change and periodically | Done | `HomeDeckApp.kt:60-70` | 30 s tick. |
| S11.61 | Alarm reliable during state changes in the UI | Done | `alarm/AlarmController.kt` `@Synchronized` | |
| S11.62 | No alarm before the app has a reading or any integration configured | Done | `alarm/AlarmEvaluator.kt` (`glucoseConfigured`, `monitoringStartedMillis`), `HomeDeckApp.kt` `applyAlarms`; test `alarm/StartupGatingTest.kt` | No credentials: no alarms. No reading: STALE waits staleMinutes from process start. Present-but-old reading still stale at once. |

## S12 Clock panel

| ID | Requirement | Status | Evidence | Notes |
|---|---|---|---|---|
| S12.1 | Large digital time | Done | `ui/clock/ClockPanel.kt:169-175` | |
| S12.2 | 24-hour default | Done | `settings/SettingsRepository.kt:100` | |
| S12.3 | Optional 12-hour | Done | `ui/clock/ClockPanel.kt:149-153,175-182` | |
| S12.4 | Optional seconds | Missing | `ui/clock/ClockPanel.kt:149-153` | |
| S12.5 | Configurable font | Missing | `ui/clock/ClockPanel.kt` | |
| S12.6 | Configurable font weight | Missing | `ui/clock/ClockPanel.kt:172` | Fixed Light. |
| S12.7 | Date display | Done | `ui/clock/ClockPanel.kt:154,184` | |
| S12.8 | Configurable text colour | Missing | `ui/clock/ClockPanel.kt` | |
| S12.9 | Optional leading zero | Missing | `ui/clock/ClockPanel.kt:149-153` | |
| S12.10 | Local timezone and DST | Done | `ui/clock/ClockPanel.kt:136,140` | `LocalDateTime.now()`. |
| S12.11 | Large minimal centred clock | Done | `ui/clock/ClockPanel.kt:156-166` | |
| S12.12 | Discreet glucose indicator below the clock | Partial | `ui/clock/ClockPanel.kt:195-199` | Bottom-right corner, not below the clock. |
| S12.13 | Indicator shows reading, unit, trend, stale state | Done | `ui/clock/ClockPanel.kt:202-219` | |
| S12.14 | Tapping indicator opens glucose panel | Done | `ui/clock/ClockPanel.kt:199` | |
| S12.15 | Option to hide glucose entirely | Missing | `ui/clock/ClockPanel.kt:187-220` | Always shown. |
| S12.16 | Stale values not presented as current | Done | `ui/clock/ClockPanel.kt:188-205` | |
| S12.17 | Clock style: minimal digital | Partial | `ui/clock/ClockPanel.kt` | Single layout, no style selection. |
| S12.18 | Clock style: digital with glucose indicator | Partial | `ui/clock/ClockPanel.kt:187-220` | Always on, no selection. |
| S12.19 | Clock style: ultra-dim night clock | Partial | `ui/Theme.kt:38-45`, `MainActivity.kt:87-95` | Night palette and brightness only. No dedicated appearance. |
| S12.20 | Clock independent of glucose and smart-home connectivity | Done | `ui/clock/ClockPanel.kt` | |
| S12.21 | No weather dependency | Done | n/a | |
| S12.22 | Stretch: analogue, weather, temperature, custom background | Missing | none | Stretch goal. |
| S12.23 | Stretch: wake-up alarms | Missing | none | Stretch goal. |

## S13 Display brightness and night mode

| ID | Requirement | Status | Evidence | Notes |
|---|---|---|---|---|
| S13.1 | Manual brightness slider | Missing | none | |
| S13.2 | Day brightness setting | Missing | `MainActivity.kt:93` | Day uses system brightness. |
| S13.3 | Night brightness | Done | `MainActivity.kt:87-95`, `settings/SettingsScreen.kt:92` | |
| S13.4 | Alarm brightness setting | Missing | `alarm/AlarmActivity.kt:42` | |
| S13.5 | Night schedule configurable | Done | `settings/SettingsScreen.kt:90-91`, `ui/Theme.kt:63-67` | Test: `NightModeTest`. |
| S13.6 | Inactivity dimming | Missing | none | |
| S13.7 | Screen-off after inactivity | Missing | `MainActivity.kt:66` | Screen kept on always. |
| S13.8 | Tap-to-wake | Missing | none | |
| S13.9 | Automatic restoration of normal brightness | Done | `MainActivity.kt:92-93` | |
| S13.10 | Ultra-dim clock appearance | Partial | see S12.19 | |
| S13.11 | Standard Android brightness APIs | Done | `MainActivity.kt:89-95` | Window-level `screenBrightness`. |
| S13.12 | Investigate per-window, sensor, minimum brightness, wake behaviour | Needs hardware | n/a | |
| S13.13 | Optional root-backed brightness adapter if needed | Needs hardware | none | Conditional. Not implemented. |
| S13.14 | Do not guess sysfs paths | Done | no sysfs access | |
| S13.15 | Omit ambient brightness without a sensor | Done | none simulated | |

## S14 Stream Deck panel

| ID | Requirement | Status | Evidence | Notes |
|---|---|---|---|---|
| S14.1 | Landscape, 4 columns, 2 rows, eight buttons | Done | `ui/deck/DeckPanel.kt:58-59` | |
| S14.2 | Large icons | Missing | none | |
| S14.3 | Readable labels | Done | `ui/deck/DeckPanel.kt:211-217` | |
| S14.4 | Optional status text | Done | `ui/deck/DeckPanel.kt:218` | |
| S14.5 | Clear pressed feedback | Done | `ui/deck/DeckPanel.kt:93-103,186-195` | |
| S14.6 | Clear active and inactive states | Partial | `ui/deck/DeckPanel.kt:181-185` | Colour from theme. Not configurable. |
| S14.7 | Minimal surrounding interface | Done | `ui/deck/DeckPanel.kt:73-146` | |
| S14.8 | Configurable grid sizes 3x2, 4x2, 5x2 | Missing | `ui/deck/DeckPanel.kt:58-59` | Parameters exist. No user setting. |
| S14.9 | Buttons comfortably touchable | Needs hardware | n/a | |
| S14.10 | Multiple deck pages | Done | `ui/deck/DeckPanel.kt:63-71,124-145` | |
| S14.11 | Button identifier and label | Done | `deck/DeckButton.kt:17-24` | |
| S14.12 | Button icon | Partial | `deck/DeckButton.kt:20` | Field exists, never rendered. |
| S14.13 | Custom image | Missing | none | |
| S14.14 | Background, foreground and active colours | Partial | `deck/DeckButton.kt` (`color`), `ui/deck/DeckPanel.kt` (`DeckTile`), `ui/deck/DeckLogic.kt` (`colorArgb`) | Per-button background from swatches. Foreground picked by luminance. Active colour not separate. |
| S14.15 | Typed action model (sealed class) | Done | `deck/DeckAction.kt`, `deck/DeckButton.kt:19-31` | Sealed `DeckAction`. Legacy buttons resolve to `HaService` via `resolvedAction`. |
| S14.16 | Action-specific configuration | Done | `deck/DeckAction.kt` | Per-action fields: HA, HTTP, webhook, WoL, device actions. |
| S14.17 | Confirmation requirement | Partial | `deck/DeckButton.kt` (`confirm`) | Flag stored. UI must show the prompt (WP-L). |
| S14.18 | Optional state binding | Partial | `ui/deck/DeckPanel.kt:91` | Bound implicitly through `entityId`. |
| S14.19 | Optional long-press action | Missing | `ui/deck/DeckPanel.kt:104-107` | Long-press is edit only. |
| S14.20 | Display position | Partial | list order | Implied, not stored. |
| S14.21 | No arbitrary scripts | Done | n/a | |
| S14.22 | MVP action 1: HA entity toggle | Done | `deck/HomeAssistantClient.kt:32-33,65-75` | Via `light.toggle` etc. |
| S14.23 | MVP action 2: HA service invocation | Done | `deck/HomeAssistantClient.kt:32-33` | |
| S14.24 | MVP action 3: HA scene activation | Done | generic service path | `scene.turn_on`. Not scene-specific, not device-tested. |
| S14.25 | MVP action 4: HA script invocation | Done | generic service path | `script.<name>`. Not script-specific. |
| S14.26 | MVP action 5: HTTP GET, POST, PUT | Done | `deck/ActionRunner.kt` | Runtime only. Editor is WP-L. Timeout, headers, body, expected status. |
| S14.27 | MVP action 6: webhook | Missing | none | |
| S14.28 | MVP action 7: Wake-on-LAN | Done | `deck/WakeOnLan.kt` | Runtime only. Name, MAC, broadcast, port. |
| S14.29 | MVP action 8: Android app launch | Done | `MainActivity.kt` (`DeckPage` local handler, `LaunchApp`), `AndroidManifest.xml` (`<queries>`) | `getLaunchIntentForPackage`. Editor takes a package name; no app picker. |
| S14.30 | MVP action 9: open URL | Done | `MainActivity.kt` (`DeckPage` local handler, `OpenUrl`) | ACTION_VIEW intent. |
| S14.31 | MVP action 10: navigate to panel | Done | `MainActivity.kt` (`DeckPage` local handler, `OpenPanel`) | Clock, glucose or deck. |
| S14.32 | MVP action 11: adjust brightness | Partial | `MainActivity.kt` (`DeckPage` local handler, `Brightness`) | Window brightness only. The night/dim effect in `HomeContent` overrides it when those inputs change. |
| S14.33 | MVP action 12: adjust media volume | Done | `MainActivity.kt` (`DeckPage` local handler, `MediaVolume`) | `AudioManager` STREAM_MUSIC, percent of max. |
| S14.34 | MVP action 13: enable night mode | Done | `MainActivity.kt` (`DeckPage` local handler, `NightMode`) | Saves `themeMode` NIGHT on, AUTO off. |
| S14.35 | MVP action 14: open another deck page | Done | `MainActivity.kt` (`DeckPage` local handler, `OpenPage`) | Pager navigation. |
| S14.36 | States Idle, Active, Inactive | Done | `ui/deck/DeckPanel.kt:181-195` | On, Off, Unknown. |
| S14.37 | States Executing, Success, Failed | Done | `ui/deck/DeckPanel.kt:40,93-103` | Working, Done, Failed. |
| S14.38 | Unavailable state | Partial | `deck/HomeAssistantClient.kt` (`EntityState.Unavailable`) | Model only. UI must render it. |
| S14.39 | No optimistic state shown indefinitely | Done | `ui/deck/DeckPanel.kt:98-101` | Feedback cleared after 1.5 s. |
| S14.40 | Lightweight loading indicator | Partial | `ui/deck/DeckPanel.kt:187` | Text only. |
| S14.41 | Avoid repeated taps | Done | `ui/deck/DeckPanel.kt:95` | |
| S14.42 | Do not silently retry non-idempotent commands | Done | `ui/deck/DeckPanel.kt:97-101` | |
| S14.43 | HTTP config: URL, method, headers, body, timeout, expected response | Done | `deck/DeckAction.kt` (`Http`), `deck/ActionRunner.kt` | Runtime only. Editor is WP-L. |
| S14.44 | Redact secret header values | Partial | `deck/DeckAction.kt` (`Http.toString`) | Header values hidden in toString. Response bodies never logged. No diagnostics export yet. |
| S14.45 | Confirmation for sensitive or destructive actions | Partial | `deck/DeckButton.kt` (`confirm`) | Flag only. UI must prompt. |
| S14.46 | Edit: add, edit, delete | Done | `ui/deck/DeckPanel.kt:109-117,148-169,236-284` | |
| S14.47 | Edit: duplicate, move, reorder | Missing | none | |
| S14.48 | Edit: choose icon, colours, action type | Partial | `ui/deck/ButtonEditor.kt` (`IconPicker`, `ColorPicker`, `ActionTypePicker`) | Icon and colour swatches and action type dropdown. No custom hex entry. |
| S14.49 | Edit: test action explicitly | Missing | none | |
| S14.50 | Built-in icons, offline | Missing | none | |
| S14.51 | Custom icons stored locally and resized | Missing | none | |
| S14.52 | No external icon CDN | Done | n/a | |

## S15 Home Assistant integration

| ID | Requirement | Status | Evidence | Notes |
|---|---|---|---|---|
| S15.1 | Works without Home Assistant configured | Done | `MainActivity.kt:209,221-224` | |
| S15.2 | Configurable base URL | Done | `settings/SettingsScreen.kt:94-99` | |
| S15.3 | Secure token storage | Done | `settings/SettingsRepository.kt:143-150`, `settings/SecretStore.kt` | |
| S15.4 | Connection test | Partial | `deck/HomeAssistantClient.kt` (`ping`) | Client only. Settings UI button missing. |
| S15.5 | Entity discovery, filtering, search | Missing | none | Entity IDs typed by hand. |
| S15.6 | Service and action invocation | Done | `deck/HomeAssistantClient.kt:32-33,65-75` | |
| S15.7 | Scene and script activation | Done | generic service path | |
| S15.8 | Current entity state | Done | `deck/HomeAssistantClient.kt` (`entityState`) | On, Off, Unavailable, Unknown. |
| S15.9 | Real-time state via WebSocket | Missing | none | |
| S15.10 | Single shared WebSocket | Missing | none | |
| S15.11 | REST for operations | Done | `deck/HomeAssistantClient.kt` | |
| S15.12 | WebSocket reconnection | Missing | none | |
| S15.13 | Authentication failures handled | Partial | `deck/HomeAssistantClient.kt:44-46` | `authRejected` set. Shown only as a Failed tile. |
| S15.14 | Unavailable entities | Partial | `ui/deck/DeckPanel.kt:190-194` | Shown as Unknown. |
| S15.15 | Server restart and network interruption | Partial | `deck/HomeAssistantClient.kt`, `deck/ActionRunner.kt` (`isOffline`) | Offline flag on errors. No recovery loop. Polling retries. |
| S15.16 | Invalid configuration reported | Partial | `deck/HomeAssistantClient.kt:84-86`, `MainActivity.kt:221-224` | Failure result with no user message. |
| S15.17 | Physical switch changes update button automatically | Partial | `MainActivity.kt:207-216` | Updates within 15 s by REST poll. |
| S15.18 | Avoid constant REST polling | Partial | `MainActivity.kt:207-216` | Polls every 15 s per entity while the deck page is shown. |
| S15.19 | TLS verification | Done | `deck/HomeAssistantClient.kt:24-29` | OkHttp default. |
| S15.20 | Warn when local HTTP is used | Done | `settings/SettingsScreen.kt` | Warning shown for `http://`. |
| S15.21 | Never disable certificate verification | Done | none | |

## S16 Additional smart-home capabilities

| ID | Requirement | Status | Evidence | Notes |
|---|---|---|---|---|
| S16.1 | Wake-on-LAN magic packets | Done | `deck/WakeOnLan.kt` | UDP broadcast, 6xFF + 16 MAC. |
| S16.2 | WoL: device name, MAC, broadcast, UDP port, MAC validation | Done | `deck/WakeOnLan.kt`, `deck/DeckAction.kt` | MAC validated, port 1-65535. |
| S16.3 | WoL: distinguish sent from woke | Done | `deck/WakeOnLan.kt` | Result means sent. UI must not claim woke. |
| S16.4 | Stretch: host status check | Missing | none | Stretch goal. |
| S16.5 | MQTT | Missing | none | Stretch goal. |
| S16.6 | No MQTT broker inside HomeDeck | Done | n/a | |
| S16.7 | Windows PC companion | Missing | none | Future stretch. |

## S17 App drawer

| ID | Requirement | Status | Evidence | Notes |
|---|---|---|---|---|
| S17.1 | Simple landscape app drawer | Missing | none | |
| S17.2 | Installed apps, icons, alphabetical, tap to launch | Missing | none | |
| S17.3 | Optional favourites | Missing | none | |
| S17.4 | Return to HomeDeck via Android Home | Needs hardware | `AndroidManifest.xml:20-26` | |
| S17.5 | Access to system settings | Missing | none | |
| S17.6 | Do not enumerate unrelated packages | Done | n/a | |

## S18 Settings

| ID | Requirement | Status | Evidence | Notes |
|---|---|---|---|---|
| S18.1 | General: default panel | Partial | `settings/SettingsRepository.kt` (`defaultPanel`), `settings/SettingsScreen.kt` | Setting and UI. MainActivity still starts on the clock. |
| S18.2 | General: enabled panels | Partial | `settings/SettingsRepository.kt` (`enabledPanels`), `settings/SettingsScreen.kt` | Setting and UI. Not consumed. |
| S18.3 | General: panel order | Partial | `settings/SettingsRepository.kt` (`panelOrder`), `settings/SettingsScreen.kt` | Setting cycles six orders. Not consumed. |
| S18.4 | General: automatic return to default | Partial | `settings/SettingsRepository.kt` (`autoReturnMinutes`), `settings/SettingsScreen.kt` | Setting and UI. Not consumed. |
| S18.5 | General: inactivity timeout | Partial | `settings/SettingsRepository.kt` (`autoReturnMinutes`), `settings/SettingsScreen.kt` | Same field as S18.4. Not consumed. |
| S18.6 | General: startup behaviour | Partial | `settings/SettingsRepository.kt` (`startOnLastPanel`), `settings/SettingsScreen.kt` | Setting and UI. Not consumed. |
| S18.7 | Appearance: theme selection | Partial | `settings/SettingsRepository.kt` (`themeMode`), `settings/SettingsScreen.kt` | Auto, day, night setting. Not consumed by Theme. |
| S18.8 | Appearance: font | Partial | `settings/SettingsRepository.kt` (`clockFont`), `settings/SettingsScreen.kt` | Setting and UI. Not consumed by ClockPanel. |
| S18.9 | Appearance: clock style | Missing | none | No clock style setting yet. |
| S18.10 | Appearance: clock colour | Partial | `settings/SettingsRepository.kt` (`clockColorRgb`), `settings/SettingsScreen.kt` | Hex setting and UI. Not consumed. |
| S18.11 | Appearance: page indicators | Partial | `settings/SettingsRepository.kt` (`showPageIndicators`), `settings/SettingsScreen.kt` | Setting and UI. Not consumed. |
| S18.12 | Appearance: animation enablement | Partial | `settings/SettingsRepository.kt` (`animationsEnabled`), `settings/SettingsScreen.kt` | Setting and UI. Not consumed. |
| S18.13 | Display: day brightness | Partial | `settings/SettingsRepository.kt` (`dayBrightnessPercent`), `settings/SettingsScreen.kt` | Setting and UI. Not consumed by MainActivity. |
| S18.14 | Display: night brightness | Done | `settings/SettingsScreen.kt:92` | |
| S18.15 | Display: alarm brightness | Partial | `settings/SettingsRepository.kt` (`alarmBrightnessPercent`), `settings/SettingsScreen.kt` | Setting and UI. Not consumed. |
| S18.16 | Display: night schedule | Done | `settings/SettingsScreen.kt:90-91` | |
| S18.17 | Display: inactivity dimming | Partial | `settings/SettingsRepository.kt` (`inactivityDimMinutes`), `settings/SettingsScreen.kt` | Setting and UI. Not consumed. |
| S18.18 | Display: screen timeout | Partial | `settings/SettingsRepository.kt` (`screenTimeoutMinutes`), `settings/SettingsScreen.kt` | Setting and UI. Not consumed. |
| S18.19 | Display: root hardware control enablement | Missing | none | Optional. |
| S18.20 | Glucose: LibreLinkUp configuration | Done | `settings/SettingsScreen.kt:112-132` | |
| S18.21 | Glucose: selected connection | Partial | `settings/SettingsRepository.kt` (`lluPatientId`), `settings/SettingsScreen.kt` | Field exists. Repository does not read it yet. |
| S18.22 | Glucose: units | Done | `settings/SettingsScreen.kt:77-79` | |
| S18.23 | Glucose: chart range | Done | `ui/glucose/GlucosePanel.kt` | Visible range chips replace tap-cycle. |
| S18.24 | Glucose: display target range | Partial | `ui/glucose/GlucosePanel.kt:161-162` | Shares alarm thresholds. |
| S18.25 | Glucose: polling configuration | Partial | `settings/SettingsRepository.kt` (`pollIntervalSeconds`), `settings/SettingsScreen.kt` | Setting and UI. Poll loop not yet reading it. |
| S18.26 | Glucose: history retention | Partial | `settings/SettingsRepository.kt` (`historyRetentionDays`), `settings/SettingsScreen.kt` | Setting and UI. `GlucoseRepository` still fixed at 30 days. |
| S18.27 | Glucose: connection test | Partial | `settings/SettingsScreen.kt`, `settings/Onboarding.kt` | Connection-test callback. Caller wires the fetch. |
| S18.28 | Glucose: clear history | Partial | `settings/SettingsScreen.kt` | Clear-history callback behind confirm. Caller wires `deleteAll`. |
| S18.29 | Alarms: thresholds | Done | `settings/SettingsScreen.kt:83-86` | |
| S18.30 | Alarms: enablement | Done | `settings/SettingsScreen.kt:81` | |
| S18.31 | Alarms: sounds | Missing | none | |
| S18.32 | Alarms: volume | Partial | `settings/SettingsRepository.kt` (`alarmVolumePercent`), `settings/SettingsScreen.kt` | Setting and UI. Not consumed. |
| S18.33 | Alarms: snooze | Partial | `settings/SettingsRepository.kt` (`alarmSnoozeMinutes`), `settings/SettingsScreen.kt` | Setting and UI. Not consumed. |
| S18.34 | Alarms: repetition | Partial | `settings/SettingsRepository.kt` (`alarmRepeatMinutes`), `settings/SettingsScreen.kt` | Setting and UI. Not consumed. |
| S18.35 | Alarms: data-loss notifications | Partial | `settings/SettingsRepository.kt` (`dataLossNotifications`), `settings/SettingsScreen.kt` | Toggle and UI. Not consumed. |
| S18.36 | Alarms: alarm test | Partial | `settings/SettingsScreen.kt`, `settings/Onboarding.kt` | Test-alarm button shown only when callback is wired. |
| S18.37 | Alarms: current monitoring status | Missing | none | |
| S18.38 | Stream Deck: grid layout | Missing | none | |
| S18.39 | Stream Deck: deck pages | Partial | `ui/deck/DeckPanel.kt:63-71` | Created by adding buttons. No page management. |
| S18.40 | Stream Deck: button configuration | Done | `ui/deck/DeckPanel.kt:236-284` | |
| S18.41 | Stream Deck: button ordering | Missing | none | |
| S18.42 | Stream Deck: integration settings | Partial | `settings/SettingsScreen.kt:94-110` | HA URL and token only. |
| S18.43 | System: device info, app version, Android version, ABI, memory | Missing | none | |
| S18.44 | System: service status, network status | Missing | none | |
| S18.45 | System: diagnostics | Missing | none | |
| S18.46 | System: export and import configuration | Missing | none | |
| S18.47 | System: Android settings and default-launcher settings access | Missing | none | |
| S18.48 | Controls usable on a small screen | Needs hardware | `settings/SettingsScreen.kt`, `settings/Onboarding.kt` | Scrollable, 56 dp touch targets. Fit at 960x480 unverified on device. |
| S18.49 | Sensible input validation | Done | `settings/SettingsRepository.kt` (`validationError`), `settings/SettingsScreen.kt` | Ranges, ordering, URL scheme, hex colour, panel rules. LibreLinkUp email check is '@' only. |

## S19 Configuration import and export

| ID | Requirement | Status | Evidence | Notes |
|---|---|---|---|---|
| S19.1 | JSON export of UI, clock, display, panels, deck, non-sensitive integration config | Missing | none | |
| S19.2 | Exclude passwords, tokens and medical history from export | Missing | none | Not built. Design requirement. |
| S19.3 | Configuration schema version | Missing | none | |
| S19.4 | Validation and migration on import | Missing | none | |
| S19.5 | Invalid import never corrupts settings | Missing | none | |
| S19.6 | Storage Access Framework | Missing | none | |
| S19.7 | Example configuration files in repo | Missing | none | |
| S19.8 | Stretch: browser remote admin | Missing | none | Stretch goal. |
| S19.9 | No embedded HTTP server | Done | none | |

## S20 Application lifecycle and recovery

| ID | Requirement | Status | Evidence | Notes |
|---|---|---|---|---|
| S20.1 | Reboot recovery | Done | `glucose/BootReceiver.kt:9` | Runtime: Needs hardware. |
| S20.2 | Power interruption | Needs hardware | n/a | |
| S20.3 | Activity recreation | Partial | `MainActivity.kt:118` | Page lost on recreation. |
| S20.4 | Process termination | Partial | `glucose/GlucosePollService.kt:53`, `HomeDeckApp.kt:43-45`, `alarm/AlarmStateStore.kt` | START_STICKY and Application start. Alarm acks and snoozes now persist. Reading hydration still open. |
| S20.5 | Network changes | Partial | `glucose/NetworkMonitor.kt`, `glucose/GlucosePollService.kt` | Network-available wake. Needs manifest `ACCESS_NETWORK_STATE`. |
| S20.6 | Wi-Fi reconnect | Needs hardware | `glucose/NetworkMonitor.kt`, `glucose/GlucosePollService.kt` | Network-available wake cuts backoff short. |
| S20.7 | Internet outage | Partial | `glucose/GlucosePollService.kt` (`backoffMs`, `waitOrWake`) | Backoff and network wake. |
| S20.8 | LibreLinkUp outage | Partial | `glucose/GlucosePollService.kt` (`backoffMs`, `waitOrWake`) | Backoff with Retry-After respected. |
| S20.9 | Home Assistant restart | Partial | `deck/HomeAssistantClient.kt` | Per-call failure only. |
| S20.10 | Authentication expiry | Done | `glucose/GlucoseRepository.kt:89-97` | |
| S20.11 | Database errors | Missing | `glucose/GlucoseRepository.kt:70-75` | Mapped to "Connection problem". No DB handling. |
| S20.12 | Screen dimming and screen-off periods | Needs hardware | `MainActivity.kt:66` | |
| S20.13 | Preserve configuration and history | Done | `settings/SettingsRepository.kt`, `glucose/GlucoseRepository.kt:59` | |
| S20.14 | Restore monitoring after boot and process recovery | Done | `HomeDeckApp.kt:43-45`, `glucose/BootReceiver.kt:9` | |
| S20.15 | No multiple services or polling loops | Done | `glucose/GlucosePollService.kt:52`, `glucose/GlucoseRepository.kt:47` | |
| S20.16 | No crash-restart loops | Done | `glucose/GlucosePollService.kt:64-86` | Generic catch and `stopSelf` on terminal errors. |
| S20.17 | Recoverable problems shown and retried | Partial | `ui/glucose/GlucosePanel.kt:129` | Retry yes. Display is one line of error text. |
| S20.18 | Manual intervention explained | Partial | `glucose/GlucoseRepository.kt:73-74` | Credentials case only. |
| S20.19 | Clock works without glucose or smart-home connectivity | Done | `ui/clock/ClockPanel.kt` | |
| S20.20 | Local smart-home control works without internet | Done | `deck/HomeAssistantClient.kt` | LAN REST; no cloud path. |

## S21 Diagnostics

| ID | Requirement | Status | Evidence | Notes |
|---|---|---|---|---|
| S21.1 | Accessible diagnostics screen | Missing | none | |
| S21.2 | Device and app info: version, commit, codename, Android, ABI, RAM, app memory | Missing | none | |
| S21.3 | Service info: state, uptime, last request, last measurement, age, auth renewal, error category, retry delay | Missing | none | |
| S21.4 | Storage and connection info: DB size, reading count, HA state, network, root, brightness capability, audio test | Missing | none | |
| S21.5 | Bounded diagnostic log | Missing | none | |
| S21.6 | Redaction of passwords, tokens, headers, emails, glucose values | Partial | `glucose/LibreLinkUpClient.kt:27,38` | Credential `toString` redaction only. No log to redact. |
| S21.7 | No analytics, telemetry or crash reporting | Done | `app/build.gradle.kts` | |
| S21.8 | Manual export of sanitised diagnostics | Missing | none | |

## S22 Performance requirements

| ID | Requirement | Status | Evidence | Notes |
|---|---|---|---|---|
| S22.1 | Panel transition ideally 60 FPS | Needs hardware | n/a | |
| S22.2 | Touch response under 100 ms | Needs hardware | n/a | |
| S22.3 | Cold start under 3 s | Needs hardware | n/a | |
| S22.4 | Application RAM under 100-150 MB | Needs hardware | n/a | |
| S22.5 | Idle CPU under 2% | Needs hardware | n/a | |
| S22.6 | Release APK under 25 MB | Needs hardware | n/a | Not minified (S22.20). |
| S22.7 | Chart frame budget about 16 ms | Needs hardware | n/a | |
| S22.8 | Seven-day soak test | Needs hardware | n/a | |
| S22.9 | No continuous background animations | Done | `ui/**` | |
| S22.10 | Update clocks only when necessary | Done | `ui/clock/ClockPanel.kt:138-143`, `MainActivity.kt:84` | Minute tick. Root recomposes every 30 s. |
| S22.11 | Do not recompose whole app every second | Done | `alarm/AlarmActivity.kt:74-79` | One-second ticker only while an alarm shows. |
| S22.12 | Minimise chart allocations, cache drawing values | Done | `ui/glucose/GlucosePanel.kt` | See S10.27. |
| S22.13 | Efficient database queries | Done | `glucose/GlucoseDao.kt:13,16` | Primary-key range. |
| S22.14 | No unbounded caches | Done | none | |
| S22.15 | Bounded log retention | Missing | none | No log. See S21.5. |
| S22.16 | One HTTP client, reused connections | Partial | `glucose/LibreLinkUpClient.kt:56`, `deck/HomeAssistantClient.kt:62` | Two separate OkHttp clients. |
| S22.17 | Avoid polling unrelated integrations | Done | `MainActivity.kt:207-216` | Deck polling only while the deck page is composed. |
| S22.18 | Release builds used for benchmarking | Partial | `app/build.gradle.kts:22-25` | Release type exists, unminified. |
| S22.19 | R8 and resource shrinking | Missing | `app/build.gradle.kts:24` | `isMinifyEnabled = false`. |
| S22.20 | Avoid excessive startup work | Partial | `HomeDeckApp.kt:37-47` | Service start and alarm bridge at launch. Needs measurement. |
| S22.21 | Optional debug performance overlay, off in release | Missing | none | |
| S22.22 | Profile with Android tools and ADB | Needs hardware | n/a | |
| S22.23 | Do not sacrifice alarm reliability for idle CPU | Done | `HomeDeckApp.kt:63-64` | |

## S23 Security and privacy

| ID | Requirement | Status | Evidence | Notes |
|---|---|---|---|---|
| S23.1 | No analytics, ads, telemetry or tracking SDKs | Done | `app/build.gradle.kts` dependencies | |
| S23.2 | No unnecessary cloud services | Done | whole tree | |
| S23.3 | Secure credential storage | Done | `settings/SecretStore.kt` | |
| S23.4 | TLS certificate verification | Done | no overrides | |
| S23.5 | Redacted logs | Done | no `Log.*` calls | No logging at all. |
| S23.6 | Explicit, minimal permissions | Done | `AndroidManifest.xml:4-10` | |
| S23.7 | No unauthenticated remote administration | Done | none | |
| S23.8 | No publicly exposed glucose endpoint | Done | none | |
| S23.9 | No arbitrary root commands from configuration | Done | none | |
| S23.10 | No secrets in Git or config examples | Done | `.gitignore`, `git ls-files` | |
| S23.11 | No automatic public sharing of screenshots | Done | none | |
| S23.12 | Document risks (root, LineageOS, patch levels, unofficial API, HTTP, HA token) | Partial | `docs/SECURITY.md` (31 lines) | Not audited. |
| S23.13 | Recommend network isolation | Partial | `docs/SECURITY.md` | Not audited. |
| S23.14 | Do not claim Keystore protects against root | Partial | `settings/SecretStore.kt:15` | Caveat in code comment. |

## S24 Demo mode

| ID | Requirement | Status | Evidence | Notes |
|---|---|---|---|---|
| S24.1 | Simulated glucose source | Done | `glucose/demo/DemoGlucoseSource.kt`, `glucose/demo/DemoCurve.kt` | Feeds the same repository as the real poll. |
| S24.2 | No LibreLinkUp account needed for demo | Done | `glucose/demo/DemoGlucoseSource.kt` (`enableDemo`), `glucose/GlucoseRepository.kt` (`enterDemo`) | Enabling demo does not read credentials. |
| S24.3 | Scenarios: stable, rising, falling, low, high, urgent low, missing, delayed, duplicate, out-of-order, auth failure, network interruption, recovery | Partial | `glucose/demo/DemoCurve.kt` (`DemoScenario`) | NORMAL, LOW, URGENT_LOW, HIGH, STALE (= missing). Rising and falling come from the sine. Delayed, duplicate, out-of-order, auth failure, network interruption and recovery not simulated. |
| S24.4 | Accelerated scenario playback | Missing | `glucose/demo/DemoGlucoseSource.kt` | Real 5-minute cadence only. |
| S24.5 | Clearly label simulated readings and test alarms | Partial | `ui/glucose/GlucosePanel.kt` ("DEMO - SIMULATED") | Panel labels demo data. Test alarms not separated. |
| S24.6 | Never mix simulated and real history | Done | `glucose/GlucoseEntity.kt` (key includes source), `glucose/GlucoseDao.kt`, `glucose/GlucoseRepository.kt` (`history`, `poll`) | Real poll is a no-op in demo. History reads only the current mode's rows. Test: `store/GlucoseStoreTest`. |
| S24.7 | Never switch real monitoring to demo after error | Done | `glucose/GlucoseRepository.kt` (`enterDemo`, `exitDemo`) | Entered only by explicit call; not persisted across restarts. |
| S24.8 | Simulated Stream Deck device states | Missing | none | |
| S24.9 | Substantially testable without hardware | Partial | `app/src/test/**/glucose/store/*`, `app/src/test/**/glucose/demo/*` | Store and curve are JVM-tested. Room migration and on-device flow not tested. |

## S25 Testing

| ID | Requirement | Status | Evidence | Notes |
|---|---|---|---|---|
| S25.1 | Controllable clock abstraction | Done | `glucose/GlucoseRepository.kt:42`, `alarm/AlarmEvaluator.kt:79-84` | |
| S25.2 | Unit: glucose unit conversion | Done | `test/.../AlarmEvaluatorTest.kt` `unitConversion` | |
| S25.3 | Unit: timestamp parsing | Done | `test/.../LibreLinkUpClientTest.kt` `factoryTimestampIsUtc` | |
| S25.4 | Unit: reading age | Done | `test/.../GlucoseStateTest.kt` | |
| S25.5 | Unit: duplicate detection | Missing | none | |
| S25.6 | Unit: out-of-order measurements | Missing | none | |
| S25.7 | Unit: stale-data detection | Done | `test/.../GlucoseStateTest.kt`, `AlarmEvaluatorTest.kt` | |
| S25.8 | Unit: alarm threshold evaluation | Done | `test/.../AlarmEvaluatorTest.kt` | |
| S25.9 | Unit: alarm prioritisation | Done | `test/.../AlarmEvaluatorTest.kt` | |
| S25.10 | Unit: alarm acknowledgement | Done | `test/.../AlarmEvaluatorTest.kt` | |
| S25.11 | Unit: snooze | Done | `test/.../AlarmEvaluatorTest.kt` | |
| S25.12 | Unit: alarm repetition | Missing | none | No repetition logic. |
| S25.13 | Unit: hysteresis | Done | `test/.../AlarmEvaluatorTest.kt` | |
| S25.14 | Unit: historical import handling | Partial | `test/.../AlarmEvaluatorTest.kt` | Evaluator only. No import path. |
| S25.15 | Unit: authentication state | Partial | `test/.../LibreLinkUpClientTest.kt` | Client only. Repository state untested. |
| S25.16 | Unit: retry policies | Done | `test/.../glucose/poll/PollPolicyTest.kt` | Covers `backoffMs`, interval clamp, network-wake rule. |
| S25.17 | Unit: configuration validation | Missing | none | Validation lives in a composable. |
| S25.18 | Unit: configuration migration | Missing | none | No configuration format. |
| S25.19 | Unit: deck action validation | Partial | `test/.../DeckButtonTest.kt:35-46` | `splitService` only. |
| S25.20 | HTTP: successful authentication | Done | `test/.../LibreLinkUpClientTest.kt:45-60` | |
| S25.21 | HTTP: regional redirect | Done | `test/.../LibreLinkUpClientTest.kt:62-75` | |
| S25.22 | HTTP: token expiration | Done | `test/.../LibreLinkUpClientTest.kt:129-141` | |
| S25.23 | HTTP: invalid credentials | Done | `test/.../LibreLinkUpClientTest.kt:86-103` | |
| S25.24 | HTTP: successful reading retrieval | Done | `test/.../LibreLinkUpClientTest.kt:104-128` | |
| S25.25 | HTTP: empty connections | Missing | none | |
| S25.26 | HTTP: missing trend | Partial | `test/.../LibreLinkUpClientTest.kt:196-206` | Mapping only. |
| S25.27 | HTTP: malformed JSON | Missing | none | |
| S25.28 | HTTP: 401 | Done | `test/.../LibreLinkUpClientTest.kt:95-103` | |
| S25.29 | HTTP: 403 | Missing | none | |
| S25.30 | HTTP: 429 | Done | `test/.../LibreLinkUpClientTest.kt:155-168` | |
| S25.31 | HTTP: 500 | Missing | none | |
| S25.32 | HTTP: network timeout | Missing | none | |
| S25.33 | HTTP: duplicate readings | Missing | none | |
| S25.34 | HTTP: unchanged readings | Missing | none | |
| S25.35 | HTTP: API schema changes | Missing | none | |
| S25.36 | CI never requires real credentials | Done | `app/src/test/resources/librelinkup/` | |
| S25.37 | UI tests (13 scenarios) | Missing | none | No `androidTest`. |
| S25.38 | Landscape emulator, about 2:1 | Missing | none | |
| S25.39 | Physical Echo Show validation list | Needs hardware | n/a | |
| S25.40 | Seven-day soak | Needs hardware | n/a | |
| S25.41 | Simulated scenarios for threshold testing | Missing | none | See S24. |

## S26 GitHub Actions

| ID | Requirement | Status | Evidence | Notes |
|---|---|---|---|---|
| S26.1 | Gradle build | Done | `.github/workflows/ci.yml` | |
| S26.2 | Kotlin compilation | Done | `ci.yml` `assembleDebug` | |
| S26.3 | Unit tests | Done | `ci.yml` `testDebugUnitTest` | |
| S26.4 | Android lint | Done | `ci.yml` `lintDebug` | `ExpiredTargetSdkVersion` disabled (`app/build.gradle.kts:39`). |
| S26.5 | Debug APK generation | Done | `ci.yml` | |
| S26.6 | Release APK when signing configured | Missing | `app/build.gradle.kts` | No signing config. |
| S26.7 | Upload build artifacts | Missing | `.github/workflows/ci.yml` | |
| S26.8 | Maintained official actions | Done | `ci.yml` | checkout, setup-java, setup-gradle. |
| S26.9 | Pin action versions appropriately | Partial | `ci.yml` | Major tags only. |
| S26.10 | Gradle dependency caching | Done | `ci.yml` `setup-gradle@v4` | |
| S26.11 | Release workflow on version tags | Missing | `.github/workflows/` | Only `ci.yml` exists. |
| S26.12 | Publish APK to private GitHub Releases | Missing | none | |
| S26.13 | Repository not public | Needs hardware | n/a | External setting. |
| S26.14 | Document local and CI signing | Missing | none | No signing config to document. |
| S26.15 | Never commit keystores | Done | `.gitignore` (`*.jks`, `*.keystore`) | |
| S26.16 | Do not claim a signed APK exists | Done | n/a | |

## S27 Installation and maintenance

| ID | Requirement | Status | Evidence | Notes |
|---|---|---|---|---|
| S27.1 | Complete installation guide | Partial | `docs/INSTALLATION.md` | Not audited. |
| S27.2 | PowerShell-compatible ADB commands | Partial | `docs/INSTALLATION.md` | Not audited. |
| S27.3 | Standard Android mechanisms, no firmware changes | Done | n/a | |
| S27.4 | Guide covers the 22 listed topics | Partial | `docs/INSTALLATION.md` | Not audited. |
| S27.5 | Backup and restore settings | Missing | none | No export. |
| S27.6 | Recovery from wrong display brightness | Partial | `docs/INSTALLATION.md` | No in-app control. Doc only. |

## S28 MVP definition

| ID | Requirement | Status | Evidence | Notes |
|---|---|---|---|---|
| S28.1 | MVP launcher: native, landscape, immersive, three panels, navigation, default config, app drawer, system settings | Partial | see S7, S8 | Drawer, system settings, default config missing. |
| S28.2 | MVP glucose: auth, regional, connection selection, retrieval, history, DB, live display, trends, chart, range, freshness, recovery, demo | Partial | see S9, S10 | Connection selection, demo mode missing. |
| S28.3 | MVP alarms: service, low, high, urgent low, stale, audio, overlay, ack, snooze, repetition, test, boot recovery | Partial | see S11 | Repetition, test, configurable snooze missing. |
| S28.4 | MVP clock: digital, date, glucose indicator, appearance, night, manual and scheduled brightness, alarm brightness | Partial | see S12, S13 | Manual brightness, configurable appearance missing. |
| S28.5 | MVP Stream Deck: 8 buttons, configurable, pages, icons, HA actions, live state, HTTP, WoL, app shortcuts, local actions | Partial | see S14, S15 | HTTP, WoL, app shortcuts, icons missing. |
| S28.6 | MVP administration: settings, secure storage, import/export, diagnostics, errors, build docs, CI, private repo, APK | Partial | see S18, S19, S21, S26 | Import/export, diagnostics missing. |

## S29 Stretch goals

| ID | Requirement | Status | Evidence | Notes |
|---|---|---|---|---|
| S29.1 | Stretch goals (analogue clock, wake-up alarms, weather, room sensors, MQTT, media, Spotify, dashboards, photo frame, etc.) | Missing | none | Out of MVP scope. None started, as the spec requires. |

## S30 Implementation phases

| ID | Requirement | Status | Evidence | Notes |
|---|---|---|---|---|
| S30.0 | Phase 0: research, environment, repo, decisions | Partial | `docs/` | Docs exist, content not audited. |
| S30.1 | Phase 1: launcher foundation | Partial | `MainActivity.kt`, `AndroidManifest.xml` | Settings foundation exists, drawer missing. |
| S30.2 | Phase 2: glucose integration | Partial | `glucose/**` | Simulated data and connection selection missing. |
| S30.3 | Phase 3: monitoring and alarms | Partial | `glucose/GlucosePollService.kt`, `alarm/**` | Recovery, playback and test items incomplete. |
| S30.4 | Phase 4: clock and hardware behaviour | Partial | `ui/clock/**`, `MainActivity.kt` | Brightness management and quick settings missing. |
| S30.5 | Phase 5: Stream Deck | Partial | `ui/deck/**`, `deck/**` | HA REST only. No WebSocket, no typed actions. |
| S30.6 | Phase 6: reliability and polish | Missing | none | Diagnostics, import/export, R8, release CI missing. |
| S30.7 | Phase 7: physical device verification | Needs hardware | n/a | |

## S31 Development workflow

| ID | Requirement | Status | Evidence | Notes |
|---|---|---|---|---|
| S31.1 | Compile, test, lint after each phase | Partial | `ci.yml` | CI exists. Per-phase process not verifiable. |
| S31.2 | Update roadmap after each phase | Partial | `docs/ROADMAP.md` | Not audited. |
| S31.3 | Commit and push completed work | Partial | `git log` | Local commits exist. Push not verifiable. |
| S31.4 | No placeholder implementations in completed MVP features | Partial | `deck/DeckButton.kt:20`, `app/src/test/java/com/homedeck/ExampleUnitTest.kt` | `icon` field unused. Template test left in place. |

## S32 Final acceptance criteria

| ID | Requirement | Status | Evidence | Notes |
|---|---|---|---|---|
| S32.1 | Boots into LineageOS and opens HomeDeck automatically | Needs hardware | see S7.8 | |
| S32.2 | Attractive, minimal bedside clock | Partial | `ui/clock/ClockPanel.kt` | Functional. Not device-verified. |
| S32.3 | Swipe to live glucose, trend, graph | Needs hardware | `ui/glucose/GlucosePanel.kt` | Code path present. Needs live account. |
| S32.4 | Swipe to smart-home deck | Partial | `ui/deck/DeckPanel.kt` | HA service calls only. |
| S32.5 | Phone keeps receiving readings | Needs hardware | n/a | Design property. |
| S32.6 | HomeDeck retrieves LibreLinkUp data independently | Needs hardware | `glucose/GlucosePollService.kt` | |
| S32.7 | Alarm wakes display, shows overlay, plays sound | Partial | `alarm/**` | Volume, brightness and sound gaps. See S11. |
| S32.8 | Stale data clearly reported | Done | `ui/clock/ClockPanel.kt:188-205`, `ui/glucose/GlucosePanel.kt:103-128`, `alarm/AlarmEvaluator.kt:99-101` | |
| S32.9 | Night display dims physically | Needs hardware | `MainActivity.kt:87-95` | |
| S32.10 | Clock and local controls work during internet outage | Needs hardware | `ui/clock/ClockPanel.kt`, `deck/HomeAssistantClient.kt` | |
| S32.11 | Glucose monitoring recovers automatically | Needs hardware | `glucose/GlucosePollService.kt` | |
| S32.12 | No subscription, server, extra hardware or Google services | Done | `app/build.gradle.kts` | |
| S32.13 | Responsive, polished, designed for the device | Partial | whole UI | Not device-verified. Several panels incomplete. |
| S32.14 | Code in private GitHub repo | Needs hardware | n/a | External. |
| S32.15 | Updates via APK releases | Partial | `ci.yml` | Debug APK built. No release workflow. |

## S33 Begin work

| ID | Requirement | Status | Evidence | Notes |
|---|---|---|---|---|
| S33.1 | Inspect environment, research, create repo | Needs hardware | n/a | External. |
| S33.2 | Proceed with implementation | Partial | whole tree | |
| S33.3 | Use emulators and simulated data where hardware is absent | Missing | none | No demo mode. See S24. |

---

## Gaps, ranked by spec priority

Priority order from SPEC section 4: reliability, glucose correctness, alarm reliability, performance, usability, maintainability, visual polish. Each gap has a one-line suggestion and the files it touches.

### Reliability

1. **Alarm fires on fresh install and cold start** (S11.62). Gate STALE on "integration configured and at least one poll attempted" in `applyAlarms`. Files: `app/src/main/java/com/homedeck/HomeDeckApp.kt`.
2. **Launcher has no escape hatch** (S7.11-S7.14, S8.24). Add an in-app route to Android settings, a launcher-chooser intent, and a quick-controls overlay with a visible exit. Files: `MainActivity.kt`, `AndroidManifest.xml`, new `ui/launcher/QuickControls.kt`.
3. **Activity recreation and Home intent** (S7.5, S7.6, S7.9). Use `rememberSaveable` for the pager page, add `onNewIntent` to reset to the clock, and re-hide bars in `onWindowFocusChanged`. Files: `MainActivity.kt`.
4. **No network-availability or restart guards** (S9.50, S9.55, S9.54). Add a `ConnectivityManager` callback that wakes the loop, catch `ForegroundServiceStartNotAllowedException`, and add a health snapshot. Files: `glucose/GlucosePollService.kt`, `glucose/BootReceiver.kt`, new `glucose/NetworkMonitor.kt`.
5. **Database errors not handled** (S20.11). Classify Room exceptions separately from network errors. Files: `glucose/GlucoseRepository.kt`, `glucose/HomeDeckDatabase.kt`.
6. **Configurable polling interval** (S9.45). Read the interval from settings, clamp to a safe range. Files: `glucose/GlucosePollService.kt`, `settings/SettingsRepository.kt`, `settings/SettingsScreen.kt`.

### Glucose correctness

7. **Freshness states incomplete** (S9.49, S10.2). Add a `FreshnessState` enum (NotConfigured, Connecting, Live, Delayed, Stale, Disconnected, AuthRequired, Error) computed in the repository and displayed in the panels. Files: `glucose/GlucoseRepository.kt`, `ui/glucose/GlucosePanel.kt`, `ui/clock/ClockPanel.kt`.
8. **Future timestamps disagree between alarm and UI** (S11.32). Reuse the same future-tolerance rule in `AlarmEvaluator`. Files: `alarm/AlarmEvaluator.kt`, `test/.../AlarmEvaluatorTest.kt`.
9. **Reading model incomplete** (S9.33). Add `connectionId`, `receivedAt`, `source`; bump the Room version with a migration. Files: `glucose/GlucoseReading.kt`, `glucose/GlucoseEntity.kt`, `glucose/HomeDeckDatabase.kt`, `glucose/GlucoseRepository.kt`, `glucose/LibreLinkUpClient.kt`.
10. **No connection selection or connection test** (S9.15, S9.16, S18.21, S18.27). Expose `patientIds` and add a test-fetch action. Files: `glucose/GlucoseRepository.kt`, `glucose/LibreLinkUpClient.kt`, `settings/SettingsScreen.kt`.
11. **Latest reading not hydrated from Room at startup** (S11.27). Seed `_state.latest` from the DAO's `latest()` query, which is currently unused. Files: `glucose/GlucoseRepository.kt`.
12. **Terms-of-use status not handled** (S9.22). Map login status 4 to a user-facing "accept terms in the Libre app" error. Files: `glucose/LibreLinkUpClient.kt`, `glucose/GlucoseRepository.kt`.
13. **Calculated delta missing** (S9.39, S10.8). Compute from the last two readings and label it as calculated. Files: `glucose/GlucoseRepository.kt`, `ui/glucose/GlucosePanel.kt`.

### Alarm reliability

14. **Alarm state not persisted** (S11.25, S11.27, S20.4). Persist `AlarmState` and the last reading in DataStore, restore in `AlarmController.init`. Files: `alarm/AlarmController.kt`, new `alarm/AlarmStateStore.kt`.
15. **Alarm volume forced to maximum** (S11.37, S11.11). Use the configured volume and stop forcing `STREAM_ALARM` to max. Add audio focus. Files: `alarm/AlarmController.kt`.
16. **Alarm brightness hard-coded and trend missing** (S11.47, S11.49, S13.4). Read configured alarm brightness; show trend in the overlay; show units from preference. Files: `alarm/AlarmActivity.kt`.
17. **No bundled alarm sounds, no distinct sounds** (S11.34, S11.35). Add per-type audio under `res/raw`; select by `AlarmType`. Files: `alarm/AlarmController.kt`, new `app/src/main/res/raw/*`.
18. **No alarm test entry point** (S11.39, S9.20, S18.36). Expose `AlarmController.test()` and a button in settings. Files: `alarm/AlarmController.kt`, `settings/SettingsScreen.kt`.
19. **Repetition, snooze, hysteresis not configurable** (S11.12, S11.13, S11.24, S18.33-34). Add settings fields and pass them through `AlarmSettings`. Files: `alarm/AlarmEvaluator.kt`, `settings/SettingsRepository.kt`, `settings/SettingsScreen.kt`.
20. **No prolonged service-failure alarm** (S11.5). Feed a "last successful poll" age into the evaluator. Files: `alarm/AlarmEvaluator.kt`, `HomeDeckApp.kt`.
21. **Thresholds silently defaulted, no onboarding** (S11.15, S11.16, S9.10-21). Add an onboarding flow that requires explicit threshold confirmation. Files: new `settings/Onboarding.kt`, `settings/SettingsRepository.kt`, `settings/SettingsScreen.kt`.
22. **No confirmation on destructive actions** (S8.25). Confirm "Delete all stored credentials" and alarm disable. Files: `settings/SettingsScreen.kt`.

### Performance

23. **R8 and resource shrinking disabled** (S22.19, S22.6). Set `isMinifyEnabled = true`, `isShrinkResources = true`, add ProGuard rules. Files: `app/build.gradle.kts`, new `app/proguard-rules.pro`.
24. **Two OkHttp clients** (S22.16). Share one client across LibreLinkUp and Home Assistant. Files: `HomeDeckApp.kt`, `glucose/LibreLinkUpClient.kt`, `deck/HomeAssistantClient.kt`.
25. **Chart allocates per frame** (S10.27, S22.12). Move `Path` building into `remember` keyed on data. Files: `ui/glucose/GlucosePanel.kt`.
26. **Debug performance overlay absent** (S22.21). Add a debug-only overlay, disabled in release. Files: new `ui/debug/PerfOverlay.kt`, `MainActivity.kt`.

### Usability

27. **Glucose chart inspection and range control** (S8.23, S10.15, S10.26, S18.23). Long-press to enter inspection; add visible range buttons. Files: `ui/glucose/GlucosePanel.kt`.
28. **Clock options** (S12.4-12.9, S12.12, S12.15, S12.17-19). Add seconds, font, colour, hide-glucose, and a below-clock indicator. Files: `ui/clock/ClockPanel.kt`, `ui/Theme.kt`, `settings/SettingsRepository.kt`.
29. **Typed deck actions** (S14.15, S14.26-35). Replace flat `DeckButton` with a sealed `DeckAction`; add HTTP, WoL, app launch, URL, navigate, brightness, volume, night mode. Files: `deck/DeckButton.kt`, new `deck/ActionRunner.kt`, new `integrations/http/HttpAction.kt`, new `integrations/wakeonlan/WakeOnLan.kt`.
30. **Home Assistant WebSocket, discovery, connection test** (S15.4, S15.5, S15.9-12). Add one shared socket with reconnect, and an entity list call. Files: new `deck/HaSocket.kt`, `deck/HomeAssistantClient.kt`, `HomeDeckApp.kt`.
31. **Deck editing and feedback** (S14.2, S14.12-14, S14.17, S14.19, S14.38, S14.40, S14.47-51, S8.24). Icons, colours, confirmation, duplicate/move/reorder, test action, unavailable state, grid size. Files: `ui/deck/DeckPanel.kt`.
32. **Quick controls and app drawer** (S8.20, S8.24, S17.1-5). Swipe-down overlay and launcher drawer. Files: new `ui/launcher/QuickControls.kt`, new `ui/launcher/AppDrawer.kt`, `MainActivity.kt`.
33. **Brightness and screen settings** (S13.1-8, S18.13-18). Day, alarm, inactivity dim, screen timeout, tap-to-wake. Files: `MainActivity.kt`, `settings/SettingsRepository.kt`, `settings/SettingsScreen.kt`.
34. **Settings categories incomplete** (S18.1-47). Default panel, enabled panels, clock and appearance, brightness, deck grid, system info. Files: `settings/SettingsRepository.kt`, `settings/SettingsScreen.kt`.
35. **Default panel and inactivity return** (S7.10, S8.17, S18.4-5). Files: `MainActivity.kt`, `settings/SettingsRepository.kt`.
36. **Local HTTP warning** (S15.20). Show a warning when `http://` is entered. Files: `settings/SettingsScreen.kt`.
37. **Demo mode** (S24.1-9, S33.3). Add a simulated glucose source with scenarios and labelled test alarms. Files: new `glucose/demo/DemoGlucoseSource.kt`, `glucose/GlucoseRepository.kt`, `settings/SettingsRepository.kt`.

### Maintainability

38. **Unit tests missing** (S25.5, S25.6, S25.12, S25.16, S25.17, S25.25, S25.27, S25.29, S25.31-35). Add repository, backoff, malformed JSON, 403, 500, timeout and config-validation tests. Files: new `app/src/test/java/com/homedeck/glucose/GlucoseRepositoryTest.kt`, `GlucosePollServiceBackoffTest.kt`, `settings/SettingsValidationTest.kt`.
39. **No UI or instrumented tests** (S6.4, S25.37, S25.38). Files: new `app/src/androidTest/**`.
40. **Configuration import and export** (S19.1-7, S18.46, S27.5). Versioned JSON, SAF, secrets excluded. Files: new `settings/ConfigIO.kt`, new `settings/ConfigSchema.kt`, `settings/SettingsScreen.kt`.
41. **Diagnostics screen and bounded log** (S21.1-8, S18.45, S22.15). Files: new `diagnostics/DiagnosticsScreen.kt`, new `diagnostics/BoundedLog.kt`, `MainActivity.kt`.
42. **Package structure deviates from spec** (S6.1, S6.2). Refactor only after functional work to avoid churn. Files: many.

### Visual polish

43. **No app icon or strings** (S6.3). Add launcher icon and strings. Files: new `app/src/main/res/**`, `AndroidManifest.xml`.
44. **Release CI missing** (S26.6, S26.7, S26.11-14). Add signing config (optional), artifact upload, tag-triggered release workflow. Files: `app/build.gradle.kts`, `.github/workflows/ci.yml`, new `.github/workflows/release.yml`.
45. **Day theme is black-only; clock glucose indicator is in the corner** (S8.8, S12.12). Files: `ui/Theme.kt`, `ui/clock/ClockPanel.kt`.

## Work packages

Packages list the files each agent owns. No file appears in two packages. Packages marked "after" depend on another package for types or settings fields and should start once it lands.

| WP | Owns (files) | Gaps covered | Starts |
|---|---|---|---|
| WP-A Alarm engine and startup gating | `alarm/AlarmEvaluator.kt`, `test/.../alarm/AlarmEvaluatorTest.kt`, `HomeDeckApp.kt` | 1, 8, 19 (evaluator side), 20, 24 (shared client wiring) | now |
| WP-B Poll service | `glucose/GlucosePollService.kt`, `glucose/BootReceiver.kt`, new `glucose/NetworkMonitor.kt` | 4, 6 (loop side) | now |
| WP-C Launcher shell | `MainActivity.kt`, `AndroidManifest.xml`, new `ui/launcher/*.kt`, new `ui/debug/PerfOverlay.kt` | 2, 3, 26, 32, 35, 43 (manifest icon attr) | after WP-G, WP-J (deck dispatch and settings fields) |
| WP-D Glucose store | `glucose/GlucoseRepository.kt`, `glucose/GlucoseReading.kt`, `glucose/GlucoseEntity.kt`, `glucose/GlucoseDao.kt`, `glucose/HomeDeckDatabase.kt` | 5, 7 (state enum), 9, 11, 13 (data side) | now |
| WP-E Glucose panel UI | `ui/glucose/GlucosePanel.kt` | 25, 27, 7 (display), 13 (display) | after WP-D (enum) |
| WP-F LibreLinkUp client | `glucose/LibreLinkUpClient.kt`, `test/.../glucose/LibreLinkUpClientTest.kt`, `src/test/resources/librelinkup/*` | 10 (client), 12, 24 (client side) | now |
| WP-G Settings | `settings/SettingsRepository.kt`, `settings/SettingsScreen.kt`, new `settings/Onboarding.kt` | 6 (settings), 10 (UI), 18, 21, 22, 33, 34, 36 | now (hub: others depend on its fields) |
| WP-H Alarm runtime | `alarm/AlarmController.kt`, `alarm/AlarmActivity.kt`, new `alarm/AlarmStateStore.kt`, `app/src/main/res/raw/*` | 14, 15, 16, 17 | now |
| WP-I Build and release | `app/build.gradle.kts`, new `app/proguard-rules.pro`, `.github/workflows/ci.yml`, new `.github/workflows/release.yml` | 23, 44 | now |
| WP-J Deck model and Home Assistant | `deck/DeckButton.kt`, `deck/HomeAssistantClient.kt`, new `deck/ActionRunner.kt`, new `deck/HaSocket.kt`, new `integrations/http/HttpAction.kt`, new `integrations/wakeonlan/WakeOnLan.kt`, `test/.../deck/*Test.kt` | 29, 30 | now |
| WP-L Deck UI | `ui/deck/DeckPanel.kt` | 31 | after WP-J (model) |
| WP-M Clock and theme UI | `ui/clock/ClockPanel.kt`, `ui/Theme.kt` | 28, 45 | after WP-G (fields) |
| WP-N Tests, new files only | new `app/src/test/java/com/homedeck/glucose/GlucoseRepositoryTest.kt`, `GlucosePollServiceBackoffTest.kt`, `settings/SettingsValidationTest.kt`; new `app/src/androidTest/**` | 38, 39 | now |
| WP-O Configuration I/O | new `settings/ConfigIO.kt`, new `settings/ConfigSchema.kt`, `test/.../settings/ConfigIOTest.kt` | 40 | after WP-G (UI hook) |
| WP-P Diagnostics | new `diagnostics/DiagnosticsScreen.kt`, new `diagnostics/BoundedLog.kt`, new `diagnostics/Sanitiser.kt` | 41 | after WP-C (hook) |
| WP-Q Demo mode | new `glucose/demo/DemoGlucoseSource.kt`, `test/.../glucose/DemoGlucoseSourceTest.kt` | 37 (source side) | after WP-D (repository hook) |
| WP-R Resources | new `app/src/main/res/mipmap-*/*`, `app/src/main/res/values/strings.xml` | 43 (resources) | now |
| WP-S Deferred | package restructure (42) | 42 | last |

Cross-package notes. `MainActivity.kt` has the deck page wiring, so WP-C switches it to `ActionRunner` after WP-J. WP-E reads the enum from WP-D. WP-M reads the clock fields added in WP-G.
