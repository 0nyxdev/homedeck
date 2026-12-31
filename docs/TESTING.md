# Testing

## App

```
./gradlew testDebugUnitTest                                  # seconds once built
./gradlew assembleDebug testDebugUnitTest lintDebug          # CI runs the tests and lint, and builds the release
./gradlew testDebugUnitTest --tests '*AlarmEvaluatorTest'    # one class
```

Needs JDK 21 (`JAVA_HOME`) and `sdk.dir` in `local.properties`; Gradle downloads the SDK parts it needs.

Instrumented tests (`app/src/androidTest`) cover Room, DataStore, the Keystore, alarm sound, the pager and the companion's protocol. They need an API 30+ emulator or device, and **CI does not run them**:

```
./gradlew connectedDebugAndroidTest
./gradlew compileDebugAndroidTestKotlin                      # without a device: at least they still compile
```

Glucose and alarm rules are plain Kotlin, tested with explicit timestamps and the synthetic fixtures in `app/src/test/resources/librelinkup`. Never add real account responses or readings.

### Alarms

CI runs all but the last of these. A change to an alarm should break or extend one of them.

| Tests | Prove |
|---|---|
| `AlarmEvaluatorTest`, `StartupGatingTest` | Which alarm sounds for a reading: levels, hysteresis, priority, snooze |
| `AlarmFeedTest` | What reaches those rules: whose reading, mute, pauses and alarm hours, missing data, offline, switching person, a jumping clock |
| `AlarmControllerTest` | The real `AlarmController` on simulated Android 11 (Robolectric): it plays, loops, retries, survives a restart, and gives volume and wake lock back |
| `LibreLinkUpAlarmPipelineTest` | A LibreLinkUp reply to an alarm, also with a broken database |
| `GlucoseAlarmFlowTest`, `AlarmSoundTest` (instrumented) | The alarm screen and real playback, on a device |

The first run downloads Robolectric's Android image (about 120 MB) to `~/.m2`.

### Echo power button

With glucose and screen-and-media mute disabled, press the top button from HomeDeck. An ADB power key exercises the same Android sleep broadcast. The hardware press also changes the physical mic light and needs a separate check.

```sh
adb -s <echo> shell input keyevent KEYCODE_POWER
adb -s <echo> shell dumpsys power
adb -s <echo> shell input keyevent KEYCODE_WAKEUP
```

Look for `Display Power: state=OFF` before waking, then check that HomeDeck is visible. If LineageOS keeps the panel on in `Dozing`, turn off Always-on display for that Echo with `adb -s <echo> shell settings put secure doze_always_on 0` and repeat.

## Companion

On Windows: `cd companion && cargo test`, as CI does. On Linux, `scripts/companion-test.sh` builds the same tests for Windows and runs them under Wine; it lists what to install. Media, sound, tray and driver code still needs a real PC.

Tests marked `live` use GitHub or a real Show and run only on purpose: see `companion/src/updater.rs`.

## Low on memory

Gradle and Kotlin daemons keep 3 GB or more after a build. On a machine with 8 GB, run `./gradlew --stop` before building the companion, or both crawl.

## Not verified by any test

Behaviour on the physical Echo Show: screen-off polling, Bluetooth presence, alarm loudness, a 7-day soak. State it as OUTSTANDING rather than claim it works.
