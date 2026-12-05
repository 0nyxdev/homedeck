# Alarm behaviour

HomeDeck is a **supplementary** display and alarm device. It is not a certified medical device and must never replace the primary phone, official glucose alarms, or diabetes care. Alarms depend on the LibreLinkUp data path, network, Android power management and audio routing, any of which can fail silently.

Source of truth: `app/src/main/java/com/homedeck/alarm/AlarmEvaluator.kt`. Pure Kotlin, no Android dependency, unit-tested in `AlarmEvaluatorTest`.

## Defaults (`AlarmSettings`)

| Setting | Default |
|---|---|
| Urgent low | 55 mg/dL |
| Low | 70 mg/dL |
| High | 250 mg/dL |
| Hysteresis | 5 mg/dL |
| Stale after | 20 min |
| Snooze: urgent low / low / high / stale | 15 / 10 / 30 / 15 min |

`Settings` and `AlarmSettings` agree on these defaults. **Known gap:** `SettingsRepository` still reads a missing stored high threshold as 180 mg/dL and a missing stale limit as 15 min. Reconcile those fallbacks. Users must set medical thresholds explicitly; the app should not silently impose them.

Validation: `thresholdsConsistent()` requires urgent low < low < high, hysteresis >= 0, stale > 0.

## Alarm types and priority

Declaration order is priority: **URGENT_LOW > LOW > STALE > HIGH**.

- URGENT_LOW: reading <= urgent-low threshold. Cannot be disabled.
- LOW: reading <= low threshold. Suppressed while URGENT_LOW is active.
- HIGH: reading >= high threshold. Only when alarms are enabled.
- STALE: no reading, or the latest reading is older than the stale limit. Only when alarms are enabled.

Only one sound plays: the highest-priority active type that is not acknowledged.

## Hysteresis

A condition raised stays raised until the value moves back past the threshold by the hysteresis amount:

- Low clears at >= low + hysteresis.
- Urgent low clears at >= urgent low + hysteresis.
- High clears at <= high - hysteresis.

## Acknowledge and snooze

- **Acknowledge** silences the current sound for that type while the condition persists. It clears any pending snooze. It does not mean glucose is back in range.
- **Snooze** acknowledges and sets an expiry (per-type snooze duration). When it expires, the acknowledgement is dropped and the alarm re-fires if still active.
- **Urgent low cap:** urgent-low snooze is capped at 15 min regardless of configuration. If urgent low is acknowledged without a snooze, it gets a 15 min snooze. It cannot be silenced indefinitely.
- When a condition resolves, its acknowledgement and snooze are forgotten.

## Stale data

- Stale is raised when there is no reading or the reading age exceeds `staleMinutes`.
- A stale historical reading never raises LOW or HIGH.
- Known gap: a reading timestamped in the future is treated as fresh by the evaluator (`nowMillis - timestamp` is negative and passes the check). `GlucoseState` in the repository does reject clearly future timestamps, but the evaluator does not. Fix before relying on it.

## Playback (`AlarmController`)

- Sound: the device's default alarm ringtone (`RingtoneManager.TYPE_ALARM`), looping, `USAGE_ALARM`. Bundled sounds are not implemented.
- Volume: sets the alarm stream to the configured percentage of its maximum. Check on device that this never exceeds the user's intent (UNVERIFIED).
- Partial wake lock held while sounding, auto-released after 10 min.
- Full-screen notification (`AlarmActivity`) when a sound starts. Playback failure is reported in status (`playbackFailed`).
- Do Not Disturb and muted-audio bypass are **not** verified. Do not assume alarms sound through DND.

## Driving and state

- `HomeDeckApp` calls `AlarmController.update()` on every glucose state or settings change and every 30 s, so staleness fires without a new reading.
- Alarm state (acknowledge, snooze) is in memory only. A process restart clears it. Persistence is on the roadmap.
- Snooze and acknowledge from `AlarmActivity` are wired through `AlarmController`; the activity is not yet verified on device.
- No demo-mode alarm labelling.
- UNVERIFIED on device: speaker audibility, screen wake, screen-off behaviour, reboot recovery, and Do Not Disturb interaction (OUTSTANDING).
