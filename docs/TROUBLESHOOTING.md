# Troubleshooting

## Installing

### `adb: device unauthorized` / `failed to authenticate`

Wireless debugging needs an explicit pairing step. Re-pair:

```sh
adb pair <ip>:<PAIRING-port>     # the pairing screen's port
```

The **pairing** port and the **connect** port are different numbers on different screens.

### `cannot connect ... Connection refused`

Almost always one of:

- Wireless debugging got turned off (it can reset after an OS update).
- The port changed — it changes on **every reboot**. Re-read it from
  **Settings → System → Developer options → Wireless debugging**.
- Device and computer are on different networks — check for a guest VLAN or a
  2.4/5 GHz split with client isolation.

### `INSTALL_FAILED_UPDATE_INCOMPATIBLE`

A build signed with a different key is already installed:

```sh
adb -s <ip>:<port> uninstall com.tvtools.wifiwatchdog
adb -s <ip>:<port> install -r scripts/tv-network-tools.apk
```

### I can't find the app on the TV

Many Google TV launchers hide sideloaded apps. Launch it directly:

```sh
adb -s <ip>:<port> shell am start -n com.tvtools.wifiwatchdog/.MainActivity
```

Or install a sideload-friendly launcher (e.g. *TV App Repo*, *Projectivy*, *FLauncher*).

---

## Running

### `capability probe: radio control REFUSED`

The `targetSdk ≤ 28` carve-out is not working on your device. Either:

- **the APK was built with a raised `targetSdk`** — check `app/build.gradle` says
  `targetSdk 28`, then rebuild; or
- **your Android version closed the carve-out**, in which case auto-repair cannot work
  without root on that device.

Confirm what is actually installed:

```sh
adb -s <ip>:<port> shell dumpsys package com.tvtools.wifiwatchdog | grep targetSdk
```

Must print `targetSdk=28`. Please [open an issue](../../issues) with your device model
and OS version if it is 28 and you still see `REFUSED` — that is valuable data.

### It toggled Wi-Fi when the internet was fine

Check the log on the TV (or `adb logcat -s TvWifiWatchdog`) for which probes failed.

If **all five** probes fail while other devices are fine, your network probably blocks
Google's connectivity-check endpoints and Cloudflare. This is common with Pi-hole,
strict firewalls, or some VPN routers. Fix by allowlisting any one of:

```
connectivitycheck.gstatic.com
clients3.google.com
1.1.1.1:443
8.8.8.8:443
8.8.8.8:53
```

Any single reachable endpoint is enough to count as healthy.

### It did nothing when Wi-Fi really was broken

Work through:

1. **Is the watchdog ON?** Check the TV screen — the master switch may be off.
2. **Did it have time?** It needs 5 consecutive failures, about 5 minutes. (If Wi-Fi was
   switched *off*, it acts faster — within about a minute.)
3. **Was media playing?** The media guard vetoes repairs while audio is flowing. The log
   will show the deferral.
4. **Was it in cooldown?** After a repair cycle it waits 10 minutes.
5. **Is the service alive?**
   ```sh
   adb -s <ip>:<port> shell dumpsys activity services com.tvtools.wifiwatchdog
   ```
   Look for `isForeground=true`.

### It didn't restart after a reboot

Make sure the **Watchdog** row shows **ON** in the app.

Some devices suppress `BOOT_COMPLETED` for apps that have never been launched by the
user, or that are under battery/startup restrictions. Open the app once manually after
installing. The 15-minute `AlarmReceiver` is a backstop, so give it up to 15 minutes.

Confirm boot handling actually fired — the app's on-screen log records
`BOOT_COMPLETED` entries and, unlike logcat, **survives the reboot**.

### My ADB connection dies whenever it repairs

Expected and unavoidable without root. Toggling the Wi-Fi radio tears down
ADB-over-Wi-Fi, and `persist.adb.tcp.port` cannot be made persistent without root.

Reconnect with the current port from the Wireless debugging screen. The watchdog itself
is unaffected — it does not need ADB to run.

### The status says "connected" instead of my network name

Intentional. Android only exposes the SSID to apps holding a location permission, and
this app deliberately does not request one. Cosmetic only.

---

## Reading the logs

Live, from a computer:

```sh
adb -s <ip>:<port> logcat -s TvWifiWatchdog
```

On the TV itself: open the app — the scrollable log at the bottom is the persistent
file log, which survives reboots and upgrades.

What normal, healthy output looks like:

```
capability probe: radio control ALLOWED
check: OK ssid=connected rssi=-52
check: OK ssid=connected rssi=-54
```

What a genuine repair looks like:

```
bad check 1/5 state=WIFI OFF
bad check 2/5 state=WIFI OFF
heal start, state=WIFI OFF ssid=connected rssi=-127
radio was off; enable accepted=true
RESULT: recovered by enabling radio
```

---

## Building

### `Unsupported class file major version 65`

You are on JDK 21. This project needs **JDK 17**:

```sh
export JAVA_HOME=$(/usr/libexec/java_home -v 17)    # macOS
./gradlew assembleRelease
```

### `SDK location not found`

```sh
export ANDROID_HOME=$HOME/Library/Android/sdk       # macOS
export ANDROID_HOME=$HOME/Android/Sdk               # Linux
```

or create `local.properties` with `sdk.dir=/path/to/sdk`.

### Build succeeds suspiciously fast

A ~1 second `BUILD SUCCESSFUL` means everything was cached. Force a real compile:

```sh
rm -rf app/build && ./gradlew assembleRelease
```

### Gradle can't download dependencies

If you have a warm Gradle cache you can build offline:

```sh
./gradlew assembleRelease --offline
```

---

## Still stuck?

[Open an issue](../../issues) with:

- device model and Android version (**Settings → System → About**)
- the `capability probe` line from the log
- relevant log output
- what you expected versus what happened
