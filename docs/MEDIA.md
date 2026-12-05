# Media

Screenshots and a screen recording of HomeDeck running on the Echo Show 5 emulator (`cronos`, Android 11) in demo mode. Everything here is simulated glucose data, not a real reading.

Full recording: [docs/media/tour.mp4](media/tour.mp4) (about 60 s, 4 Mbps). A 480 px GIF of the same tour is at [docs/media/tour.gif](media/tour.gif) when it was generated with ffmpeg.

## Setup

![Setup 1 of 5: LibreLinkUp follower account](media/01-onboarding-1-follower.png)
*Setup step 1: what the follower account is and how it is invited.*

![Setup 2 of 5: follower login](media/02-onboarding-2-login.png)
*Setup step 2: follower login. Left blank here; nothing is saved.*

![Setup 3 of 5: alarm thresholds](media/03-onboarding-3-thresholds.png)
*Setup step 3: alarm thresholds in mmol/L, with the placeholder warning.*

![Thresholds confirmed](media/04-onboarding-3-thresholds-confirmed.png)
*Step 3 with the care-team confirmation ticked. Next is only enabled then.*

![Setup 4 of 5: test alarm](media/05-onboarding-4-test-alarm.png)
*Setup step 4: play the test alarm.*

![Test alarm screen](media/06-alarm-test-mode.png)
*The yellow TEST banner shows the alarm screen. No reading exists yet during setup, so it says so.*

![Setup 5 of 5: confirm](media/07-onboarding-5-confirm.png)
*Setup step 5: confirm the settings and finish.*

## Clock and glucose

![Clock page](media/08-clock.png)
*Clock page with the latest glucose and trend in the corner.*

![Glucose chart, 3 hours](media/09-glucose-3h.png)
*Glucose page, default 3-hour window.*

![Glucose chart, 1 hour](media/10-glucose-1h.png)
*Same chart at the 1-hour window.*

![Glucose chart, 6 hours](media/11-glucose-6h.png)
*Same chart at the 6-hour window.*

![Glucose chart, 24 hours](media/12-glucose-24h.png)
*Same chart at the 24-hour window. The demo curve drifts slowly, rises after three meals a day and stays flat overnight.*

![Chart inspection](media/13-glucose-inspect.png)
*Long-press and drag on the chart shows the reading under the finger.*

## Deck

![Empty deck](media/14-deck-empty.png)
*Deck with no buttons yet.*

![Deck with sample buttons](media/15-deck-buttons.png)
*Sample buttons. "—" means no state: no Home Assistant is connected in the demo.*

## Settings and diagnostics

![Settings](media/16-settings.png)
*Settings, opened by long-pressing the clock. Back stays pinned at the top; the sections scroll. Export and import are under Configuration, and Diagnostics is near the bottom.*

![Diagnostics](media/17-diagnostics.png)
*Diagnostics in demo mode. Back stays pinned at the top and the rows scroll.*

![Night theme clock](media/18-clock-night.png)
*Night theme: dimmed red palette on the clock.*

## Alarms (demo scenarios)

![Low glucose alarm](media/19-alarm-low.png)
*LOW scenario: low glucose alarm with reading, trend and Snooze / Dismiss.*

![Urgent low alarm](media/20-alarm-urgent-low.png)
*URGENT_LOW scenario.*

![High glucose alarm](media/21-alarm-high.png)
*HIGH scenario: the demo curve sits at about 265 mg/dL at the latest reading, above the default 250 mg/dL high threshold.*

![Stale data alarm](media/22-alarm-stale.png)
*STALE scenario: the last reading is 30 minutes old.*

## Regenerating

Requires a debug build on a connected device or emulator (`adb devices`), JDK 21, and the Android SDK. `ffmpeg` is optional and only adds the GIF.

```
scripts/capture-media.sh
```

The script:

1. Installs the debug and androidTest APKs.
2. Starts `adb shell screenrecord` on the device.
3. Runs `MediaTourTest` with `-e mediaTour true`. Without that argument the test is skipped, so normal test runs are unaffected.
4. Stops the recording and copies the PNGs and `tour.mp4` into `docs/media/`, replacing the previous files.

PNGs are read from the app's private files directory with `run-as`, because adb cannot read the app's external storage on this device. That is why the capture needs the debuggable build. Set `ADB=` if adb is not at `C:/Android/Sdk/platform-tools/adb.exe`, and `HOMEDECK_JAVA_HOME=` if JDK 21 is elsewhere.

## Web dashboard (PC browser)

Captured by `scripts/capture-media.sh` with headless Edge through `adb forward tcp:18080 tcp:8080`, using demo data.

| Glucose | Deck | Settings |
|---|---|---|
| ![](media/web-glucose.png) | ![](media/web-deck.png) | ![](media/web-settings.png) |
