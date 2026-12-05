# Roadmap

Definition: **done** = code exists and is unit-tested. Anything that needs the physical device, live credentials, or a hardware path is **OUTSTANDING/UNVERIFIED** until actually run.

Last reviewed at commit `5c57613`. Test status is from reading the test sources, not from a run recorded here.

## Done (code exists and unit-tested)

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
- [x] Deck button JSON round-trip, `domain.service` split - `DeckButtonTest`

## Code exists, not unit-tested

- [ ] `GlucoseRepository` poll, session renewal, error state
- [ ] `GlucosePollService` backoff (`backoffMs`) and loop
- [ ] `SecretStore` (needs Android Keystore; not JVM-testable)
- [ ] `SettingsRepository` (DataStore)
- [ ] Room DAO / database
- [ ] `AlarmController` (MediaPlayer, wake lock, notifications)
- [ ] `HomeAssistantClient.callService` / `isOn` execution path

## Not implemented

- [ ] Glucose chart (Compose Canvas) - `GlucosePanel` is text only
- [ ] Clock panel beyond the basic layout; glucose indicator on clock
- [ ] Wiring: start `GlucosePollService` (UI or Application), set `credentialsProvider`, drive `AlarmController.update()`
- [ ] Reconcile threshold defaults (180 vs 250 mg/dL; 15 vs 20 min stale)
- [ ] Launcher resources: icon and strings (no `res/` directory)
- [ ] Quick controls overlay, app drawer, system settings access
- [ ] Deck grid UI, button editor, HA WebSocket state, HTTP actions, Wake-on-LAN, Android app launch, open URL
- [ ] Demo glucose source and simulated Stream Deck states
- [ ] Config import/export, diagnostics screen, sanitised export
- [ ] Brightness control, night mode, inactivity behaviour
- [ ] Bundled alarm sounds (currently system alarm ringtone)
- [ ] Backup exclusion for glucose DB and DataStore
- [ ] CI release workflow, release signing (no signed APK exists)

## OUTSTANDING / UNVERIFIED (physical or live)

- [ ] OUTSTANDING: physical-device validation (install, launcher selection, touch, landscape, boot start, Wi-Fi reconnect)
- [ ] OUTSTANDING: live LibreLinkUp authentication against a real follower account (including terms-acceptance handling)
- [ ] UNVERIFIED: backlight sysfs path and permissions on LineageOS (not guessed; TWRP tree does not give it)
- [ ] UNVERIFIED: ambient light sensor presence
- [ ] UNVERIFIED: real speaker alarm volume and audibility
- [ ] UNVERIFIED: 32-bit ARM runtime of the built APK on device
- [ ] OUTSTANDING: 7-day soak test, memory/CPU measurements
- [ ] OUTSTANDING: alarm behaviour with screen off, after reboot, Do Not Disturb interaction
