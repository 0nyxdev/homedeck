#!/usr/bin/env bash
# Disables LineageOS apps the Echo Show never uses, so they cannot start, hold memory or run jobs.
# Reversible: `restore` enables them again. Uses `pm disable-user`, so no root and nothing is deleted.
#
#   scripts/show-debloat.sh apply|restore|status
#   SHOW=192.168.30.136:5555 scripts/show-debloat.sh apply   # adb serial, default as shown
#
# Deliberately kept: launcher3 (fallback home if HomeDeck is ever uninstalled), Settings, SystemUI,
# the keyboard, package installer, permission controller, Bluetooth, Wi-Fi, WebView, DocumentsUI,
# every content provider, telephony (phone, mms, smspush) and the setup wizard.
set -euo pipefail

SHOW="${SHOW:-192.168.30.136:5555}"
adb() { MSYS_NO_PATHCONV=1 command adb -s "$SHOW" "$@"; }

PACKAGES=(
  org.lineageos.jelly                     # browser
  org.lineageos.eleven                    # music player
  org.lineageos.etar                      # calendar
  org.lineageos.recorder                  # sound recorder
  org.lineageos.audiofx                   # equaliser
  org.lineageos.backgrounds               # wallpaper app
  org.lineageos.updater                   # OTA updater; this build is flashed by hand
  com.android.gallery3d
  com.android.camera2
  com.android.calculator2
  com.android.deskclock                   # HomeDeck runs its own alarms
  com.android.contacts
  com.android.dreams.basic                # screensavers; HomeDeck has its own
  com.android.dreams.phototable
  com.android.egg
  com.android.printspooler
  com.android.printservice.recommendation
  com.android.bips                        # built-in print service
  com.android.wallpaper                   # wallpaper and style picker
  com.android.wallpaper.livepicker
  com.android.wallpapercropper
  com.android.bookmarkprovider
  com.android.htmlviewer
  com.android.dynsystem                   # dynamic system updates
  com.android.bluetoothmidiservice
  com.android.traceur                     # system tracing app; atrace still works without it
  com.stevesoltys.seedvault               # backup
  org.calyxos.backup.contacts
)

case "${1:-status}" in
  apply)
    for p in "${PACKAGES[@]}"; do
      adb shell pm disable-user --user 0 "$p" >/dev/null 2>&1 && echo "disabled $p" || echo "skipped  $p (not installed)"
    done ;;
  restore)
    for p in "${PACKAGES[@]}"; do
      adb shell pm enable "$p" >/dev/null 2>&1 && echo "enabled  $p" || echo "skipped  $p (not installed)"
    done ;;
  status)
    disabled=$(adb shell pm list packages -d | tr -d '\r')
    for p in "${PACKAGES[@]}"; do
      grep -qx "package:$p" <<<"$disabled" && echo "disabled $p" || echo "enabled  $p"
    done ;;
  *) echo "usage: $0 apply|restore|status" >&2; exit 2 ;;
esac
