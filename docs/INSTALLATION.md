# Installation

Assumes the Echo Show 5 2nd gen is already rooted and running LineageOS 18.1, and that you have a debug build (`app/build/outputs/apk/debug/app-debug.apk`). No signed release APK exists yet.

Commands are PowerShell-compatible. Steps marked UNVERIFIED have not been run on the device.

## 1. Check the device

```
adb devices
adb shell getprop ro.product.device        # expect cronos
adb shell getprop ro.build.version.release # expect 11
adb shell getprop ro.product.cpu.abilist   # note ABIs
```

## 2. Enable ADB

Settings > About > tap Build number 7 times, then Settings > Developer options > USB debugging. Connect by USB, or use network ADB if enabled. Accept the RSA prompt on the device.

## 3. Install

```
adb install -r app-debug.apk
```

## 4. Set as default home (UNVERIFIED on device)

```
adb shell cmd package set-home-activity com.homedeck/.MainActivity
```

Or: press Home and choose HomeDeck, then "Always".

Find the LineageOS launcher package if you want to disable it:

```
adb shell cmd package resolve-activity --brief -c android.intent.category.HOME
```

Disable it for the user (reversible):

```
adb shell pm disable-user --user 0 <lineage-launcher-package>
```

Re-enable: `adb shell pm enable --user 0 <lineage-launcher-package>`.

Keep the original launcher enabled until HomeDeck works. Otherwise you can lose the way back; use the Home chooser or ADB to recover.

## 5. Battery and Doze (UNVERIFIED)

The app is a foreground service, but Doze can still delay work. If glucose polling stalls, exempt it:

```
adb shell cmd deviceidle whitelist +com.homedeck
```

Undo: `adb shell cmd deviceidle whitelist -com.homedeck`.

Also check Settings > Apps > HomeDeck > Battery and set to unrestricted if the option exists.

## 5a. Trim LineageOS (optional)

`scripts/show-debloat.sh apply` disables the LineageOS apps the Show never uses (browser, music,
camera, gallery, calendar, contacts, clock, print, wallpaper pickers, screensavers, OTA updater,
backup). They cannot start or run background jobs, which leaves about 40 MB more memory for HomeDeck.
It uses `pm disable-user`, so nothing is deleted and no root is needed; `restore` re-enables them and
`status` lists them. Launcher3, Settings, the keyboard and telephony are kept, so the Show always has a
fallback home screen. Set `SHOW=<ip>:5555` if the Show is not at the default address.

## 5b. Remote support switch (optional)

With Tailscale installed, HomeDeck can stop and start it from Settings > Connections > Remote support (and the
companion). Off hides the app, which frees its memory and keeps its login. This needs HomeDeck as device owner,
set once with no accounts on the device:

```
adb shell dpm set-device-owner com.homedeck/.admin.HomeDeckAdmin
```

Device owner also lets off hours turn the display off for real; without it the screen only goes black. After updating from a
version without off hours, restart the Show once, or run `adb shell dpm set-active-admin com.homedeck/.admin.HomeDeckAdmin`.

Android refuses `pm clear` on the device owner. For a full reset, release ownership first (this also turns
Tailscale back on), then clear, then set the owner again:

```
adb shell am broadcast -n com.homedeck/.admin.ReleaseOwnerReceiver
adb shell pm clear com.homedeck
adb shell dpm set-device-owner com.homedeck/.admin.HomeDeckAdmin
```

## 6. Configure

Open the Glucose settings to enter LibreLinkUp follower credentials (see `GLUCOSE_INTEGRATION.md`). Set alarm thresholds explicitly; the app does not impose clinical thresholds for you. Test the alarm before relying on it.

## 7. Updating, backup, removing

- Update: HomeDeck does it by itself, or `adb install -r new.apk`. Settings are kept.
- Android runs a freshly installed app slowly until it has compiled it. While the PC is on and automatic updates are on in the companion, the companion has the Show compile it (HomeDeck and its alarms keep running) and then restarts HomeDeck, once no alarm is active and nobody has touched the screen for 10 minutes. By hand: `adb shell cmd package compile -m speed -f com.homedeck`, then reopen HomeDeck.
- Remove credentials: use the clear-credentials action in Settings. `adb shell pm clear com.homedeck` wipes all app data.
- Uninstall: `adb uninstall com.homedeck`. Re-enable the original launcher first.
- Backup and restore of settings: not implemented.
