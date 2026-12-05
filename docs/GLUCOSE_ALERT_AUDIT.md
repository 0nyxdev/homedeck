# Glucose alert audit

Audited production code at `f1d7698` on an Android 11 x86_64 emulator configured to 960 × 480 at 160 dpi. All measurements and follower responses were synthetic. HomeDeck provides supplementary alerts. Keep the primary glucose monitor and its official alarms active.

## Follow-up hardening

The follow-up adds cause-specific monitoring warnings, bounded dismissals, a persistent monitoring transition log, and regression coverage for corrected readings and selected follower changes. The original findings below describe the audited baseline. See [current alarm behavior](ALARM_BEHAVIOUR.md#monitoring-interruptions) and the [opt-in Android disconnect test](../app/src/androidTest/java/com/homedeck/glucose/MonitoringDisconnectTest.kt).

Follow-up verification passed 187 JVM tests and 20 Android 11 emulator tests with the network test enabled. The emulator lost both Wi-Fi and mobile data, showed an offline warning, and recorded it in the audit. After network restoration, the warning changed to missing data until a reading was available. The separate mock HTTP pipeline verified provider recovery and urgent-low alerting on new data.

## Findings

| Priority | Finding | Evidence |
| --- | --- | --- |
| High | The previous follower can remain the active alarm source after a change of selected follower. | A mock HTTP probe fetched a 52 mg/dL reading for follower B after switching from follower A. The repository still exposed follower A because A's measurement timestamp was newer. History and restored readings are scoped by source type, and alarm state is scoped by alarm type. See [repository session and merge](../app/src/main/java/com/homedeck/glucose/GlucoseRepository.kt#L156) and [source change handler](../app/src/main/java/com/homedeck/MainActivity.kt#L327). |
| High | A provider correction at the same timestamp can miss an urgent-low alert. | A mock HTTP probe first returned 104 mg/dL, then corrected the same measurement to 52 mg/dL. Both the poll result and the stored row held 52 mg/dL. The live state feeding alarms still held 104 mg/dL. See [store and merge](../app/src/main/java/com/homedeck/glucose/GlucoseRepository.kt#L163). |
| High | The startup bridge can discard a restored snooze, or defer evaluation of cached readings until the first poll hydrates the repository. | Code review. The controller loads its snapshot and the bridge immediately evaluates the repository's initially empty reading. Evaluating an empty state during startup grace clears acknowledgements and snoozes. Outcome depends on startup ordering. See [restore and update](../app/src/main/java/com/homedeck/alarm/AlarmController.kt#L85), [app bridge](../app/src/main/java/com/homedeck/HomeDeckApp.kt#L131) and [repository hydration](../app/src/main/java/com/homedeck/glucose/GlucoseRepository.kt#L156). |
| High | Clock rollback can extend a snooze beyond the configured duration, including the urgent-low cap. | Code review. The deadline and expiry use wall-clock time. See [snooze](../app/src/main/java/com/homedeck/alarm/AlarmEvaluator.kt#L64) and [expiry](../app/src/main/java/com/homedeck/alarm/AlarmEvaluator.kt#L94). |
| High | Android Total Silence can mute glucose alarms while the warning remains visible. | Emulator test. With Total Silence active, the High glucose screen opened and Android reported `STREAM_ALARM` muted. With Alarms Only enabled, urgent low woke the screen from Android Settings and Android reported a started `USAGE_ALARM` track. |
| Medium | Starting an alarm changes the device-wide alarm stream to maximum and leaves it there. | Code review. Track volume is controlled separately and cleanup releases playback resources without restoring the system stream setting. See [start and stop playback](../app/src/main/java/com/homedeck/alarm/AlarmController.kt#L193). |
| Medium | Android backup remains enabled for app data. | The installed package declared `ALLOW_BACKUP`. The manifest omits an explicit backup policy, so Room and preferences are eligible for backup under Android's defaults. No backup or restore of personal data was performed. See [application manifest](../app/src/main/AndroidManifest.xml#L22). |
| Medium | A successful poll and a genuinely new measurement are not tracked separately in diagnostics. | Code review. `lastSuccessMillis` advances on success and rows are upserted with the receive time on repeated fetches. Alert staleness still uses the sensor measurement timestamp. See [poll result](../app/src/main/java/com/homedeck/glucose/GlucoseRepository.kt#L100) and [store](../app/src/main/java/com/homedeck/glucose/GlucoseRepository.kt#L163). |

The two mock HTTP probes above failed their expected-correctness assertions. They were run separately from the committed passing suite. Production behavior was reviewed and exercised without corrective changes in this audit.

## Verification

| Check | Result |
| --- | --- |
| `assembleDebug`, `lintDebug`, `assembleRelease` | Passed. Lint reported 0 errors and 41 warnings, including the exported debug-only demo receiver. The release APK is unsigned. The packaged release manifest contains the boot receiver and full-screen alarm permission and excludes the debug demo receiver. |
| `testDebugUnitTest` | 183 passed. Includes threshold, hysteresis, priority, age, snooze expiry, playback tone generation and polling policy tests. The [new mock HTTP test](../app/src/test/java/com/homedeck/glucose/LibreLinkUpAlarmPipelineTest.kt) covers a 503 outage, aging into stale, a 401 followed by reauthentication, then recovery with an urgent-low measurement. |
| `connectedDebugAndroidTest` | 19 passed. The media tour is opt-in. The [new emulator tests](../app/src/androidTest/java/com/homedeck/alarm/GlucoseAlarmFlowTest.kt) drive synthetic repository input through Room, the app bridge, alarm evaluation, playback setup and real UI controls. They verify low snooze, urgent-low escalation and screen wake, trend labels, urgent-low dismissal cap, high dismissal and rearming, a stale alarm on the 30-second tick and recovery on a fresh measurement. |
| Opt-in `MediaTourTest` | Passed separately. Exercised setup, the test alarm, main panels, settings, diagnostics and all four demo alarm screens. |
| Background delivery and DND | With Android Settings foregrounded and the display asleep, an urgent-low demo woke the screen, opened the warning and started an Android alarm track in Alarms Only mode. Total Silence muted the alarm stream while the warning still appeared. |
| Reboot with HomeDeck confirmed as the Android Home role holder | HomeDeck resumed after a real emulator reboot and the boot broadcast records included HomeDeck's receiver. No LibreLinkUp account was configured for this run. |

Live sensor-to-phone-to-LibreLinkUp delivery, an authenticated foreground service recovering from actual network loss or reboot, production firmware audio routing and audibility, signed installation on the Echo Show, and extended unattended operation remain unverified. The emulator is evidence for Android behavior under the conditions above. It cannot substitute for those checks.
