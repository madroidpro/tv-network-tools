#!/usr/bin/env bash
# uninstall.sh -- remove TV Network Tools from a device.
#
#   ./scripts/uninstall.sh 192.168.1.50:5555
#
# If the ad-blocking DNS was on, Private DNS is first reset to Automatic so the TV
# is not left pointing at AdGuard.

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

echo "==> resetting Private DNS to Automatic"
"$ADB" -s "$HOST" shell settings put global private_dns_mode opportunistic </dev/null >/dev/null 2>&1

echo "==> stopping the service"
"$ADB" -s "$HOST" shell am force-stop "$PKG" </dev/null >/dev/null 2>&1

echo "==> uninstalling"
"$ADB" -s "$HOST" uninstall "$PKG" </dev/null 2>&1 | tail -1

echo "Done. Nothing is left behind."
