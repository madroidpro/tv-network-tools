# AGENTS.md

Instructions for AI coding agents (Copilot, Claude Code, Codex, Cursor, etc.) working on
this repository or setting it up on a user's TV. Humans should start with `README.md`.

## What this project is

**TV Network Tools** is a small, dependency-free Android app for Android TV / Google TV
devices (Chromecast with Google TV, TV sticks, smart TVs). It has two features:

1. **Wi-Fi Watchdog.** A foreground service checks connectivity every 60 s and repairs
   the "connected but no internet" state by cycling the Wi-Fi radio. If the radio switches
   itself off (a firmware crash on some sticks), it turns it back on within about 20–80 s.
2. **Ad-blocking DNS.** One press switches the system-wide Private DNS (DNS-over-TLS)
   between Off, AdGuard and AdGuard Family. It rolls back if the provider can't be reached.

It is sideloaded over ADB. It is **not** on the Play Store and cannot be, because of
`targetSdk 28` (see below).

## Hard rules (do not break these)

| Rule | Why |
|---|---|
| `targetSdk` **must stay 28** in `app/build.gradle` | Android 10+ ignores `WifiManager.setWifiEnabled()` for apps targeting ≥ 29. The legacy exemption for ≤ 28 is the only no-root way to toggle Wi-Fi. Raising it compiles and runs fine but silently breaks repairs. |
| Package name stays `com.tvtools.wifiwatchdog` | Existing installs upgrade in place and keep settings and the granted permission. |
| Never leave the Wi-Fi radio off on any code path | TV dongles have no Ethernet. An off radio makes the device unreachable. |
| Diagnostics must not change state | The capability probe must not toggle the radio. |
| Never set Private DNS to a hostname without validating it | Strict mode has no fallback: an unreachable host means *no DNS at all*. `PrivateDns.test()` + rollback handle this. |
| No new dependencies, no analytics, no location permission | Easy to audit; SSID isn't worth a location prompt. |
| UI is built in code (`MainActivity.java`), no XML layouts | Keep it that way for consistency. |
| Never commit keystores, `local.properties`, or device-specific data (IPs, serials, SSIDs) | Public repo. Use `192.168.1.50` as the example address. |

## Repository map

| Path | Purpose |
|---|---|
| `app/src/main/java/com/tvtools/wifiwatchdog/Healer.java` | Detection and repair logic, logging (`TvWifiWatchdog` tag) |
| `.../WatchdogService.java` | Foreground service loop, strike counting, cooldown, media veto. Timing constants live here |
| `.../PrivateDns.java` | Read/write `private_dns_mode` / `private_dns_specifier`, validation, ad-block test |
| `.../MainActivity.java` | Remote-friendly TV UI (cards, pills, status panel, log) |
| `.../BootReceiver.java`, `AlarmReceiver.java` | Restart after boot/upgrade; periodic backstop |
| `app/src/main/AndroidManifest.xml` | Permissions incl. `WRITE_SECURE_SETTINGS` (granted via ADB) |
| `tools/make_icons.py` | Regenerates launcher icons and the 16:9 TV banner (needs Pillow + Roboto TTF) |
| `scripts/install.sh`, `scripts/uninstall.sh` | One-command deploy / removal over ADB |
| `scripts/tv-network-tools.apk` | Prebuilt APK so users don't need a toolchain |
| `docs/` | `INSTALL.md`, `HOW-IT-WORKS.md`, `TROUBLESHOOTING.md`, screenshots |
| `.github/workflows/build.yml` | CI build, uploads the APK artifact |

## Building

Requires **JDK 17** (JDK 21 fails with "Unsupported class file major version") and the
Android SDK (compileSdk 34).

```sh
export JAVA_HOME=$(/usr/libexec/java_home -v 17)      # macOS; on Linux point to a JDK 17
echo "sdk.dir=$HOME/Library/Android/sdk" > local.properties   # or ~/Android/Sdk on Linux
./gradlew -q assembleRelease
```

Output: `app/build/outputs/apk/release/app-release.apk` (signed with the debug key on
purpose, so sideloaded upgrades just work).

**Always verify targetSdk after building:**

```sh
"$(ls -d $ANDROID_HOME/build-tools/*/ | tail -1)aapt2" dump badging \
  app/build/outputs/apk/release/app-release.apk | grep -E "targetSdk|versionName"
# expect: targetSdkVersion:'28'
```

There are no unit tests; verification is on a real device (below).

## Setting the app up on a user's TV (agent playbook)

Ask the user before installing anything on their device. Every step below is reversible.

### 1. Prerequisites the user must do on the TV

- **Settings → System → About → Android TV OS build**: press OK 7 times to enable Developer options.
- **Settings → System → Developer options**:
  - Android 11+ (e.g. Chromecast with Google TV): turn on **Wireless debugging**.
  - Android 9/10 sticks: turn on **USB debugging** / **Network debugging** (uses port 5555).
- The computer and TV must be on the same network, without client isolation (guest networks usually isolate clients).

### 2. Find and connect to the device

```sh
export PATH=$PATH:$HOME/Library/Android/sdk/platform-tools   # if adb isn't on PATH
ADB_MDNS_OPENSCREEN=1 adb mdns services   # lists _adb-tls-pairing / _adb-tls-connect with ip:port
```

- **First time (Android 11+):** on the TV choose *Pair device with pairing code*, then
  `adb pair <ip>:<pairing-port> <6-digit-code>`. The pairing port is different from the connect port.
- **Connect:** `adb connect <ip>:<connect-port>` (Android 9/10: `<ip>:5555`).
- `failed to connect` while the port is open (`nc -z <ip> <port>`) means the TV forgot the
  pairing; pair again.
- No ARP/ping reply usually means the TV is asleep (Chromecasts drop Wi-Fi in standby) or on
  another network. Ask the user to wake it and confirm the IP.
- The connect port **changes on every reboot**. Rediscover it with `adb mdns services`.

Sanity check:

```sh
adb -s <ip:port> shell 'getprop ro.product.model; getprop ro.build.version.sdk' </dev/null
```

### 3. Install

```sh
./scripts/install.sh <ip:port>
```

This installs (or upgrades) the APK, confirms `targetSdk=28`, grants
`WRITE_SECURE_SETTINGS`, starts the app and prints the **capability probe**:

- `radio control ALLOWED`: everything works.
- `radio control REFUSED`: this device/OS closed the exemption. The DNS feature
  still works; report this to the user.

### 4. Verify

```sh
D=<ip:port>
adb -s $D shell dumpsys package com.tvtools.wifiwatchdog </dev/null | grep -E "versionName|WRITE_SECURE_SETTINGS: granted"
adb -s $D shell dumpsys activity services com.tvtools.wifiwatchdog </dev/null | grep -c ServiceRecord   # expect >= 1
adb -s $D logcat -d -s TvWifiWatchdog </dev/null | tail -20
adb -s $D exec-out screencap -p > /tmp/tv.png      # look at the UI
```

### 5. Ad-blocking DNS (only if the user asks)

Prefer letting the user pick it in the app (it tests and rolls back). The equivalent shell commands are:

```sh
adb -s $D shell settings put global private_dns_specifier dns.adguard-dns.com   # or family.adguard-dns.com
adb -s $D shell settings put global private_dns_mode hostname
# verify: an ad domain should resolve to 0.0.0.0 (some builds show 127.0.0.1); a normal domain to a real IP
adb -s $D shell ping -c1 doubleclick.net </dev/null | head -1
# turn off (back to router DNS, Android default):
adb -s $D shell settings put global private_dns_mode opportunistic
```

### 6. Remove

```sh
./scripts/uninstall.sh <ip:port>   # resets Private DNS to automatic, then uninstalls
```

## ADB gotchas for agents

- With multiple devices attached, **always pass `-s <ip:port>`**.
- In shell loops, add `</dev/null` to `adb shell` or it will swallow the loop's stdin.
- A watchdog repair toggles Wi-Fi, which **drops the ADB connection**. That's expected;
  reconnect after ~30 s.
- `adb tcpip 5555` does not persist across reboots without root.
- Reading the SSID needs location permission, so the app shows band and link speed instead.
  Don't "fix" this by adding the permission.

## Making changes

1. Edit code; keep the hard rules above.
2. Bump `versionCode` (+1) and `versionName` in `app/build.gradle`.
3. Add an entry at the top of `CHANGELOG.md` (Keep a Changelog format).
4. Build, check targetSdk with aapt2, and test on a device if one is available.
5. Copy the APK: `cp app/build/outputs/apk/release/app-release.apk scripts/tv-network-tools.apk`.
6. If you changed icons: `python3 tools/make_icons.py --font /path/to/Roboto.ttf`.
7. Update `README.md` / `docs/` if behaviour or UI changed (refresh `docs/screenshot.png` if the UI changed).

Timing knobs (in `WatchdogService.java`): `CHECK_INTERVAL_MS` (60 s),
`STRIKES_BEFORE_HEAL` (5), `HEAL_COOLDOWN_MS` (10 min), `RADIO_OFF_CHECK_MS` (20 s),
`RADIO_OFF_STRIKES` (2). Explain the reason for any change in the commit/PR.

## Tested devices

| Device | Android | Radio control | Private DNS |
|---|---|---|---|
| Chromecast with Google TV 4K | 14 (SDK 34) | ALLOWED | works |
| Nokia Android TV Stick (SDMC DV6068H) | 9 (SDK 28) | ALLOWED | works |
