#!/usr/bin/env bash
# uninstall.sh -- remove the TV Wi-Fi Watchdog from a device.
#
#   ./scripts/uninstall.sh 192.168.1.50:5555
#
# The app modifies no system settings, so nothing is left behind.

set -uo pipefail

ADB="${ADB:-$(command -v adb || true)}"
HOST="${1:-}"
PKG="com.tvtools.wifiwatchdog"

if [ -z "$HOST" ]; then
    echo "usage: $0 <ip:port>    e.g. $0 192.168.1.50:5555"
    exit 1
fi

if [ -z "$ADB" ] || ! command -v "$ADB" >/dev/null 2>&1; then
    echo "ERROR: adb not found. Install platform-tools, or set ADB=/path/to/adb"
    exit 1
fi

echo "==> connecting to $HOST"
"$ADB" connect "$HOST" >/dev/null 2>&1
sleep 2
if ! "$ADB" -s "$HOST" shell echo ok </dev/null >/dev/null 2>&1; then
    echo "ERROR: cannot reach $HOST"
    exit 1
fi

echo "==> stopping the service"
"$ADB" -s "$HOST" shell am force-stop "$PKG" </dev/null >/dev/null 2>&1

echo "==> uninstalling"
"$ADB" -s "$HOST" uninstall "$PKG" </dev/null 2>&1 | tail -1

echo "Done. No system settings were changed, so nothing is left behind."
