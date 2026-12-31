# Alarm behaviour

HomeDeck is a **supplementary** display and alarm device. It is not a certified medical device and must never replace the primary phone, official glucose alarms, or diabetes care. Alarms depend on the LibreLinkUp data path, network, Android power management and audio routing, any of which can fail silently.

Source of truth: `app/src/main/java/com/homedeck/alarm/AlarmEvaluator.kt`. Pure Kotlin, no Android dependency, unit-tested in `AlarmEvaluatorTest`. `AlarmFeed` decides what it is given (whose reading, which alarms are held back, whether monitoring is in trouble), and `AlarmController` plays the result. See [TESTING.md](TESTING.md#alarms) for what is tested where.

## Glucose turned off

Glucose is optional: setup offers to skip it, and Settings > Glucose (or the companion) turns it off or on. While it is off nothing is polled and **no alarm sounds, urgent low included**. It is on by default, never travels in an exported config, and turning it on with no login saved reopens setup so the alarm levels are confirmed first.

## Defaults (`AlarmSettings`)

| Setting | Default |
|---|---|
| Urgent low | 55 mg/dL |
| Low | 70 mg/dL |
| High | 250 mg/dL |
| Hysteresis | 5 mg/dL |
| Stale after | 20 min |
| Snooze, every type | 15 min |

`Settings`, `AlarmSettings` and the `SettingsRepository` fallbacks all use these defaults.

Validation: `thresholdsConsistent()` requires urgent low < low < high, hysteresis >= 0, stale > 0.

## Alarm types and priority

Alarm audio priority is **URGENT_LOW > LOW > HIGH > STALE**.

- URGENT_LOW: reading <= urgent-low threshold. Cannot be disabled.
- LOW: reading <= low threshold. Suppressed while URGENT_LOW is active.
- HIGH: reading >= high threshold. Only when alarms are enabled, and the high alarm itself is on.
- STALE: missing data or a monitoring interruption. Only when alarms are enabled, and the no-data alarm itself is on. With it off nothing sounds when readings stop, so a low can go unnoticed until they return; the warning on the clock and glucose pages still shows.

High and no-data are on by default, and like all alarm behaviour never travel in an exported config. The companion's status names any that are off ("Alarms on, except no data").

Only one sound plays: the highest-priority active type that is not acknowledged.

## Hysteresis

A condition raised stays raised until the value moves back past the threshold by the hysteresis amount:

- Low clears at >= low + hysteresis.
- Urgent low clears at >= urgent low + hysteresis.
- High clears at <= high - hysteresis.

## Acknowledge and snooze

- **Acknowledge** silences the current sound for that type while the condition persists. It clears any pending snooze. It does not mean glucose is back in range.
- **Snooze** acknowledges and sets an expiry (the one Snooze setting). When it expires, the acknowledgement is dropped and the alarm re-fires if still active.
- **Urgent low cap:** urgent-low snooze is capped at 15 min regardless of configuration. If urgent low is acknowledged without a snooze, it gets a 15 min snooze. It cannot be silenced indefinitely.
- **From the phone app:** the same two, and the same limits. They name the alarm that was on the phone's screen, and do nothing when another is sounding by then, so a low being dismissed can't silence an urgent low. The phone can also switch alarms off or on, pause them for up to 2 h, mute, and test sounds. It never sounds an alarm itself: it only shows the Show's while its app is open.
- When a condition resolves, its acknowledgement and snooze are forgotten.

## Monitoring interruptions

- No reading after startup grace, or a reading older than the configured limit, triggers a missing-data warning. A successful poll of an unchanged reading does not reset its measurement age.
- No Android default network and repeated LibreLinkUp request failures warn after the shorter of two minutes and the configured stale limit. The app evaluates the deadline on its 30-second tick. If data is already stale, it shows the known cause immediately.
- Rejected sign-in, unavailable sharing, and a foreground service start refused by Android warn as soon as detected. Rate limiting has its own warning and respects the provider's retry deadline.
- Fresh glucose threshold alarms have audio priority. A stale reading cannot trigger a glucose threshold alarm.
- Snooze and Dismiss silence the warning for the configured snooze interval. The reason stays visible on the clock and glucose pages while the issue persists. Restoring network connectivity can change the warning to missing data until a fresh reading arrives.
- Open Diagnostics from Settings to see the current warning, the last successful poll and the last new measurement received. The copied report includes the last 100 on-device monitoring transitions across restarts. Entries contain timestamps and fixed state names, with no glucose values, credentials, or follower IDs.
- Demo mode uses simulated measurement freshness without real network warnings or persistent audit entries.

## Playback (`AlarmController`)

- Sound: each alarm type uses the built-in tone (distinct looping PCM) or a chosen sound file, on Android's `USAGE_ALARM`. Choose and test them under Settings > Alarms > Alarm sounds, or on the companion's Alarms section.
- Sound files (mp3, ogg, wav, m4a, flac, up to 10 MB) live on the device only, never in the repo or releases. Put them on the Show (`adb push "My sound.mp3" /sdcard/Download/`), then choose them from Downloads with **Add sounds…**, which keeps its own copy and refuses a file that will not play. App updates keep them; clearing app data or uninstalling removes them.
- A missing, empty or unplayable file falls back to that type's built-in tone, including when it fails while playing.
- Volume: temporarily raises the device alarm stream and applies the configured ceiling to the app track. Cleanup restores the previous stream level if it is still at the level HomeDeck set.
- Alarms start at the full alarm volume. With **Start at full volume** off they begin at 20% and reach it after a minute.
- Partial wake lock held while sounding, auto-released after 10 min.
- Full-screen notification (`AlarmActivity`) when a sound starts. Playback failure is reported in status (`playbackFailed`).
- Android Total Silence muted the emulator alarm stream. The alarm screen flags a muted stream or zero app alarm volume. Physical speaker audibility remains unverified.

## Driving and state

- `HomeDeckApp` runs `AlarmFeed` and passes its result to `AlarmController.update()` on every glucose state or settings change and every 30 s, so staleness fires without a new reading.
- Acknowledgements and snooze deadlines are persisted. Snooze duration uses elapsed time within a running process. On startup, a restored deadline beyond the allowed remaining duration is discarded.
- Snooze and acknowledge from `AlarmActivity` are wired through `AlarmController`; the activity is not yet verified on device.
- UNVERIFIED on device: speaker audibility, screen wake, screen-off behaviour, reboot recovery, and Do Not Disturb interaction (OUTSTANDING).
