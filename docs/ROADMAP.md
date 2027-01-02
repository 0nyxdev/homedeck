# Roadmap

Definition: **done** = code exists and is unit-tested, or is wired into the running app. Anything that needs the physical device, live credentials, or a hardware path is **OUTSTANDING/UNVERIFIED** until actually run.

Last reviewed at commit `0c1d9dd` (app wiring). Test status is from reading the test sources, not from a run recorded here.

See the [glucose alert audit](GLUCOSE_ALERT_AUDIT.md) for the December 2026 emulator results and open reliability findings.

## Done (code exists and unit-tested)

- [x] Clock glance, mmol/L value and chart share configured alarm thresholds. The emulator checks the rendered green, red and amber states.
- [x] Windows companion (Rust, Slint): media controls for any player on the clock and a dedicated screen. See [companion](../companion/README.md).
- [x] Home page (off by default): Home Assistant tiles, drag-to-dim lights, heating with boost, and an Uptime Kuma line. Sign in on the Show or from the companion, then choose tiles in the companion. - `HomeStateTest`
- [x] Pet page: one of 16 pixel dogs and cats to name, feed, stroke, play with and put to bed.
- [x] Game wheel page: friends, each with their own PC and Echo Show, spin and vote for what to play. UNVERIFIED: companions in separate homes (tested on one network, and with iroh forced through its relay).

- [x] Distinct missing-data and connection warnings, repeat reminders and a bounded persistent monitoring audit. See [alarm behavior](ALARM_BEHAVIOUR.md#monitoring-interruptions).

- [x] Glucose unit conversion (mmol/L <-> mg/dL) - `AlarmEvaluatorTest.unitConversion`
- [x] Alarm threshold evaluation (urgent low, low, high, boundaries) - `AlarmEvaluatorTest`
- [x] Alarm prioritisation and urgent-low pre-emption of low - `AlarmEvaluatorTest`
- [x] Hysteresis on low, urgent low and high - `AlarmEvaluatorTest`
- [x] Acknowledgement and snooze, including expiry re-fire - `AlarmEvaluatorTest`
- [x] Urgent-low dismissal capped at 15 min - `AlarmEvaluatorTest.dismissedUrgentLowRefiresAfterCap`
- [x] Historical reading does not trigger high/low - `AlarmEvaluatorTest.importedHistoricalReadingDoesNotTriggerHighOrLow`
- [x] Threshold consistency check - `AlarmEvaluatorTest.thresholdConsistency`
- [x] Stale-data threshold and reading age - `GlucoseStateTest`
- [x] LibreLinkUp login, regional redirect (and rejection of repeated redirect), graph parsing, connections, UTC timestamp parsing, trend arrow mapping - `LibreLinkUpClientTest` (MockWebServer, synthetic JSON fixtures)
- [x] Home Assistant service request building, base URL validation - `HomeAssistantClientTest`
- [x] Night window wrap-around past midnight - `RoomSensorsTest`

## Wired into the app (code exists; device run still OUTSTANDING)

- [x] Start `GlucosePollService` from `HomeDeckApp.onCreate` when credentials exist, and from `BootReceiver`; `credentialsProvider` set in `HomeDeckApp`
- [x] Drive `AlarmController.update()` from glucose state and settings changes, plus a 30 s tick for staleness (`HomeDeckApp.bridgeGlucoseToAlarms`)
- [x] Glucose chart (Compose Canvas) with high/low lines - `ui/glucose/GlucosePanel.kt`
- [x] Clock panel with corner glucose indicator, tap opens glucose page - `ui/clock/ClockPanel.kt`
- [x] Night dimming: palette swap and window brightness from settings - `MainActivity`, `ui/Theme.kt`
- [x] Deck grid UI (`DeckPanel`) with HA service calls and state reads - `MainActivity`, `DeckPanel.kt`
- [x] Settings screen with night dimming and alarm thresholds - `settings/SettingsScreen.kt`

## Code exists, not unit-tested

- [ ] `GlucoseRepository` poll, session renewal, error state
- [ ] `GlucosePollService` backoff (`backoffMs`) and loop
- [ ] `SecretStore` (needs Android Keystore; not JVM-testable)
- [ ] `SettingsRepository` (DataStore)
- [ ] Room DAO / database
- [ ] `AlarmController` (MediaPlayer, wake lock, notifications)
- [ ] `HomeAssistantClient.callService` / `isOn` execution path
- [ ] Compose UI (no `androidTest` or Robolectric tests)

## Remaining

- [x] Alarm state persistence across process restart - `AlarmStateStoreTest`
- [ ] Multi-connection selection (first `patientId` is used today)
- [ ] Room DAO tests (JVM or instrumented, with fakes)
- [x] Chart long-press and drag to inspect a point
- [x] Glucose change per 5 minutes, beside the reading
- [x] Wake PC button on the PC page while the PC is away (Wake on LAN, same network only) - `WakePcTest`. UNVERIFIED: waking a real PC.
- [x] Background picture behind any page, chosen in the PC companion - `ClockWallpaperTest`, `wallpaper.rs` tests. Checked on a real Show.
- [x] The Show as a PC screen: an extra one through Virtual Display Driver, or a copy of the main one, with touch - `screen.rs`, `ContractTest`.
- [x] Hardware H.264 decoding for the PC screen, with JPEG fallback and a companion switch for fine colored details - `screen_video.rs`, `PcScreenVideo.kt`. Checked on a real Show with a 960 × 480 Windows test fixture.
- [x] Page order: the clock in the middle, or your own order, on the Show and in the companion - `Pages.kt`, `ScreenTest`.
- [x] Weather on the clock from Home Assistant, off by default - `HomeAssistantClientTest`
- [ ] Quick controls overlay, app drawer, system settings access
- [x] Signed APK release workflow: merging to `main` publishes one
- [ ] On-device validation (see OUTSTANDING below)

## Known inconsistencies

- [ ] Alarm evaluator does not reject future-dated readings as stale (see `docs/ALARM_BEHAVIOUR.md`).

## Not implemented

- [ ] Demo glucose source and simulated Stream Deck states
- [ ] Deck WebSocket state, Wake-on-LAN, Android app launch, open URL
- [ ] Config import/export, diagnostics screen, sanitised export
- [ ] Brightness control via sysfs and automatic brightness (see UNVERIFIED)
- [ ] Bundled alarm sounds (currently system alarm ringtone)
- [ ] Backup exclusion for glucose DB and DataStore
- [ ] Launcher icon and strings (no `res/` directory)

## OUTSTANDING / UNVERIFIED (physical or live)

- [ ] OUTSTANDING: physical-device validation (install, launcher selection, touch, landscape, boot start, Wi-Fi reconnect)
- [ ] OUTSTANDING: live LibreLinkUp authentication against a real follower account (including terms-acceptance handling)
- [ ] UNVERIFIED: backlight sysfs path and permissions on LineageOS (not guessed; TWRP tree does not give it). Night dimming uses window brightness only.
- [ ] UNVERIFIED: ambient light sensor presence
- [ ] UNVERIFIED: brighten when someone is here (`device/HumanPresence.kt`) seeing a real person, in HomeDeck itself. Camera, model and brightness bar run on the device
- [ ] UNVERIFIED: real speaker alarm volume and audibility
- [ ] UNVERIFIED: 32-bit ARM runtime of the built APK on device
- [ ] OUTSTANDING: 7-day soak test, memory/CPU measurements
- [ ] OUTSTANDING: alarm behaviour with screen off, after reboot, Do Not Disturb interaction
