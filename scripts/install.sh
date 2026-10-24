#!/usr/bin/env bash
# install.sh -- deploy the TV Wi-Fi Watchdog to an Android TV / Google TV device.
#
#   ./scripts/install.sh 192.168.1.50:5555
#
# After this runs the watchdog is fully self-contained on the TV: it survives
# reboots and needs no computer. You only need ADB again to update or remove it.
#
# Set ADB=/path/to/adb to override adb discovery.

set -uo pipefail

ADB="${ADB:-$(command -v adb || true)}"
HOST="${1:-}"
HERE="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
ROOT="$(dirname "$HERE")"
PKG="com.tvtools.wifiwatchdog"

if [ -z "$HOST" ]; then
    cat <<EOF
usage: $0 <ip:port>

  e.g. $0 192.168.1.50:5555

Find the address under Settings > System > Developer options > Wireless debugging.
Note the connect port differs from the pairing port, and changes on every reboot.
EOF
    exit 1
fi

if [ -z "$ADB" ] || ! command -v "$ADB" >/dev/null 2>&1; then
    echo "ERROR: adb not found. Install the Android platform-tools, or set ADB=/path/to/adb"
    echo "  macOS: brew install --cask android-platform-tools"
    echo "  Linux: sudo apt install adb"
    exit 1
fi

# Prefer a freshly built APK; fall back to the prebuilt one shipped in the repo.
BUILT="$ROOT/app/build/outputs/apk/release/app-release.apk"
PREBUILT="$HERE/wifi-watchdog.apk"
if [ -f "$BUILT" ]; then
    APK="$BUILT"
    echo "==> using freshly built APK"
elif [ -f "$PREBUILT" ]; then
    APK="$PREBUILT"
    echo "==> using prebuilt APK"
else
    echo "ERROR: no APK found. Build one first:"
    echo "  ./gradlew assembleRelease"
    exit 1
fi

echo "==> connecting to $HOST"
"$ADB" connect "$HOST" >/dev/null 2>&1
sleep 2
if ! "$ADB" -s "$HOST" shell echo ok </dev/null >/dev/null 2>&1; then
    cat <<EOF
ERROR: cannot reach $HOST

If this used to work, the device probably rebooted: the wireless-debugging port
changes every boot, and port 5555 does not persist without root.

Re-check Settings > System > Developer options > Wireless debugging for the
current address, then retry. If it was never paired:

  adb pair <ip>:<pairing-port>
EOF
    exit 1
fi

echo "==> installing"
if ! "$ADB" -s "$HOST" install -r "$APK" </dev/null 2>&1 | tail -2; then
    echo "ERROR: install failed."
    echo "If it says INSTALL_FAILED_UPDATE_INCOMPATIBLE, remove the old build first:"
    echo "  $ADB -s $HOST uninstall $PKG"
    exit 1
fi

echo "==> confirming targetSdk is still 28 (required for radio control)"
TSDK=$("$ADB" -s "$HOST" shell dumpsys package "$PKG" </dev/null 2>&1 \
        | grep -o 'targetSdk=[0-9]*' | head -1 | cut -d= -f2)
echo "    targetSdk=${TSDK:-unknown}"
if [ "${TSDK:-}" != "28" ]; then
    echo "    WARNING: expected 28. Auto-repair will NOT work."
    echo "    See docs/HOW-IT-WORKS.md for why this matters."
fi

echo "==> starting the watchdog"
"$ADB" -s "$HOST" shell am start -n "$PKG/.MainActivity" </dev/null >/dev/null 2>&1
sleep 6

echo "==> checking that the framework allows radio control"
PROBE=$("$ADB" -s "$HOST" logcat -d -s TvWifiWatchdog </dev/null 2>&1 \
        | grep -i 'capability probe' | tail -1)
if [ -n "$PROBE" ]; then
    echo "    $PROBE"
else
    echo "    (no probe line yet - open the app on the TV and check its on-screen log)"
fi

cat <<EOF

Done.

On the TV, open "Wi-Fi Watchdog" from the apps list. Press "Start watchdog" and
make sure "Auto-on" is ON so it comes back after a reboot.

Watch what it is doing:
  $ADB -s $HOST logcat -s TvWifiWatchdog

NOTE: a repair toggles the Wi-Fi radio, which closes the ADB connection
(persist.adb.tcp.port cannot be set without root). That is expected and does not
affect the watchdog.
EOF
