# Troubleshooting

Commands are PowerShell-compatible.

## Glucose shows nothing / monitoring never starts

- `HomeDeckApp` starts `GlucosePollService` at launch when LibreLinkUp credentials are stored, and `BootReceiver` starts it after boot. If credentials are missing, the service stops with "not configured" and does not retry.
- Check the service: `adb shell dumpsys activity services com.homedeck`.

## Login fails with "rejected the email or password"

- Confirm the follower account (not the sensor owner) and that the password is correct in the official LibreLinkUp app.
- Check the follower has accepted any terms in the official app. HomeDeck does not detect this yet.
- If it worked before and now fails, the session or account may have been revoked. Re-enter the credentials.

## "No glucose sharing connections on this account"

The follower has no patient connection. Re-send or accept the invite from the official Libre app.

## Rate limited (429)

Wait for the `Retry-After` period. The service backs off automatically. Do not shorten the poll interval to test.

## Network or Abbott endpoint errors (5xx, malformed JSON)

Unofficial API. Endpoints may have changed. Compare with the reference projects listed in `GLUCOSE_INTEGRATION.md`. Do not guess new endpoints.

## Alarms do not sound

- Check they aren't paused: the mute button, a pause on the quick page, alarm hours, and a paired phone that is away all leave only urgent low.
- Check the alarm volume is not zero and the device is not in Do Not Disturb.
- Check the status for `playbackFailed`.

## Home Assistant button fails

- The HA base URL must be the full `http(s)://host:port`. Invalid URLs are rejected.
- Expired or revoked long-lived token shows as auth rejected. Create a new token and re-enter it.
- Plain `http://` sends the token unencrypted on the network.

## Stuck in the launcher / cannot get back to the original launcher

Re-enable the original launcher and choose it as Home:

```
adb shell pm enable --user 0 <lineage-launcher-package>
adb shell cmd package set-home-activity <lineage-launcher-component>
```

If the screen is unusable, use `adb shell am start -a android.intent.action.MAIN -c android.intent.category.HOME` or uninstall HomeDeck with `adb uninstall com.homedeck`.

## Screen too dark to see

Raise the brightness with ADB:

```
adb shell settings put system screen_brightness 128
```

Backlight sysfs control is UNVERIFIED on this device; do not write to sysfs paths from guesses.

## Collecting logs

```
adb logcat -s HomeDeck
```

The app does not log credentials, tokens, or glucose values. Do not paste logs that contain personal data into public issues.
