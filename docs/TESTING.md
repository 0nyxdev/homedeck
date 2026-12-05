# Testing

## Run

```
./gradlew testDebugUnitTest
./gradlew assembleDebug lintDebug
```

CI (`.github/workflows/ci.yml`) runs `assembleDebug testDebugUnitTest lintDebug` on push and pull request on `ubuntu-latest` with JDK 21.

Results of local runs are not recorded in this document. Re-run before claiming a pass.

Instrumented tests (`app/src/androidTest/**`) need a running emulator or device, API 30+:

```
./gradlew connectedDebugAndroidTest
```

Last local run: 16 tests on an Android 11 emulator (API 30), 16 passed, 0 failed. Re-run before claiming a pass.

Covers Room DAO (in-memory), MIGRATION_1_2 (raw SQL, see below), SecretStore Keystore round-trip, AlarmStateStore save/load, SettingsRepository DataStore round-trip, and a MainActivity pager swipe across 3 pages.

Notes:
- `MigrationTestHelper` is not used: `HomeDeckDatabase` has `exportSchema = false`, so no schema JSON exists. Enable export and add the `room.schemaLocation` ksp arg to switch to the helper.
- The Gradle daemon needs JDK 21. On this machine the default JDK 25 fails with `IllegalArgumentException: 25.0.4.1`. Set `JAVA_HOME` to a JDK 21 install.
- The pager test finds pages by their text, not test tags. Update it if the layouts change.

## Unit tests present

| File | Covers | Count |
|---|---|---|
| `alarm/AlarmEvaluatorTest.kt` | thresholds, priority, hysteresis, stale, snooze, urgent-low cap, historical import, unit conversion | 31 |
| `glucose/LibreLinkUpClientTest.kt` | login, regional redirect, repeated redirect, graph parsing, connections, UTC timestamps, trend mapping (MockWebServer) | 12 |
| `glucose/GlucoseStateTest.kt` | stale threshold, future timestamps in repository state | 5 |
| `deck/DeckButtonTest.kt` | JSON round-trip, unknown fields, service split | 4 |
| `deck/HomeAssistantClientTest.kt` | service request shape, trailing slash, invalid URL | 4 |
| `ui/NightModeTest.kt` | night window wrap-around past midnight | 3 |
| `ExampleUnitTest.kt` | template placeholder | 1 |

Fixtures: `app/src/test/resources/librelinkup/*.json` are synthetic. Do not add real account responses or real readings.

## Not unit-tested

Repository poll and session logic, poll-service backoff, `SecretStore` (Keystore), DataStore settings, Room DAO, `AlarmController`, HA execution path, `HomeDeckApp` wiring, all Compose UI (including the chart). These need instrumented or JVM tests with fakes, or physical checks.

## Not done

- Instrumented (`androidTest`) tests: 16 present, see Run. Room migration via MigrationTestHelper still needs schema export.
- UI tests on a landscape emulator: none.
- Physical-device validation: OUTSTANDING.
- 7-day soak test: OUTSTANDING.
- Live LibreLinkUp authentication: OUTSTANDING. Never run with real credentials in CI.

## Simulated data

Demo glucose source is not implemented. Until it is, use the synthetic JSON fixtures and direct calls to `AlarmEvaluator.evaluate` with explicit timestamps. Do not use real glucose readings in tests or screenshots.
