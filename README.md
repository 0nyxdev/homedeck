# HomeDeck

A native Android home launcher for a rooted Amazon Echo Show 5 (2nd gen, codename `cronos`) running LineageOS 18.1 (Android 11). It turns the device into a bedside display with a clock, a LibreLinkUp glucose panel with supplementary alarms, and a Stream Deck-style smart-home control panel.

Personal project. Private repository. Not a medical device.

## Status

Early. The codebase has the glucose data layer, alarm evaluation, Home Assistant client and settings storage, with unit tests for most of the pure logic. Several pieces are not yet wired together and the UI is largely placeholder. See [docs/ROADMAP.md](docs/ROADMAP.md) for the honest checklist.

Known integration gaps at this commit:

- Nothing starts `GlucosePollService` except `BootReceiver`, and `GlucosePollService.credentialsProvider` is never set, so monitoring cannot start.
- `AlarmController.update()` has no callers, so glucose alarms are not driven by readings yet.
- `GlucosePanel` is a text placeholder; there is no chart.
- Physical-device validation has not been done.

## Documentation

- [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md): packages, data flow, threading.
- [docs/HARDWARE.md](docs/HARDWARE.md): target device facts and what is unverified.
- [docs/INSTALLATION.md](docs/INSTALLATION.md): adb install, default launcher, battery settings.
- [docs/GLUCOSE_INTEGRATION.md](docs/GLUCOSE_INTEGRATION.md): LibreLinkUp (unofficial) API details.
- [docs/ALARM_BEHAVIOUR.md](docs/ALARM_BEHAVIOUR.md): alarm thresholds, priority, snooze.
- [docs/TESTING.md](docs/TESTING.md): what is tested and how to run it.
- [docs/TROUBLESHOOTING.md](docs/TROUBLESHOOTING.md)
- [docs/SECURITY.md](docs/SECURITY.md)
- [docs/SPEC.md](docs/SPEC.md): the full requirements.

## Build

Requires JDK 21. Android SDK path goes in `local.properties` (not committed).

```
./gradlew assembleDebug testDebugUnitTest lintDebug
```

Release signing is not configured; no signed APK exists.

## Licence

Not yet decided. Treat as private.
