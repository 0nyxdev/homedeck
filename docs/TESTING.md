# Testing

## Run

```
./gradlew testDebugUnitTest
./gradlew assembleDebug lintDebug
```

CI (`.github/workflows/ci.yml`) runs `assembleDebug testDebugUnitTest lintDebug` on push and pull request on `ubuntu-latest` with JDK 21.

Results of local runs are not recorded in this document. Re-run before claiming a pass.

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

- Instrumented (`androidTest`) tests: none.
- UI tests on a landscape emulator: none.
- Physical-device validation: OUTSTANDING.
- 7-day soak test: OUTSTANDING.
- Live LibreLinkUp authentication: OUTSTANDING. Never run with real credentials in CI.

## Simulated data

Demo glucose source is not implemented. Until it is, use the synthetic JSON fixtures and direct calls to `AlarmEvaluator.evaluate` with explicit timestamps. Do not use real glucose readings in tests or screenshots.
