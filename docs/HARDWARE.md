# Hardware

## Target

Amazon Echo Show 5, 2nd generation (2021), codename `cronos`. Only supported device.

## Facts used (from sources)

| Item | Value | Source |
|---|---|---|
| Codename | `cronos` | Task spec; TWRP device tree |
| Architecture (userspace) | `TARGET_ARCH arm`, `armv7-a-neon`, `armeabi-v7a` | `R0rt1z2/twrp_device_amazon_cronos` BoardConfig.mk |
| Display | 960 x 480 landscape | Task spec |
| Display size | approx. 5.5 in | Task spec |
| OS | LineageOS 18.1, Android 11 (API 30) | Task spec |
| Speaker | integrated | Task spec |
| Connectivity | Wi-Fi | Task spec |
| Camera cover | `gpio-499`, "Camera Lens Cover", in `/sys/kernel/debug/gpio`; readable by any app. LineageOS disables its switch event (`disabled_switches 9` in `init.echoparts.rc`) | Read on a `cronos` |

Architecture note: the device CPU may be 64-bit capable, but the TWRP tree indicates 32-bit ARM userspace. The app currently has no native code, so the ABI risk is in dependencies only. Not verified on device.

## Unverified

- That a low `gpio-499` means the camera cover is closed: the device tree marks it active low, and it changed when the cover was moved.
- SoC: MT8163 is the expected class, not confirmed for this device.
- Screen density (dpi): not verified. Do not assume 960 px = 960 dp.
- Backlight control path (sysfs or other): not verified. Do not use a guessed path.
- Ambient light sensor: not verified; presence unknown. Automatic brightness is omitted unless verified.
- Speaker output level and audibility under LineageOS: not verified.
- Touch, Wi-Fi reconnect, boot behaviour, screen-off behaviour: not verified.

## Not relevant

The `HuskerMinion/techo5` project is an Alpine Linux project, not an Android source, so it does not inform this app.
