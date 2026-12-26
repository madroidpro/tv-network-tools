# Changelog

All notable changes to this project are documented here.
Format based on [Keep a Changelog](https://keepachangelog.com/en/1.1.0/).

## [2.0] - 2026-12-26

### Added
- **Ad-blocking DNS.** One-press switch between router DNS, AdGuard and AdGuard Family
  using Android's system-wide Private DNS (DNS-over-TLS). It survives reconnects and
  reboots, rolls back automatically if the provider is unreachable, and has a **Test**
  button that shows whether an ad domain is blocked. It needs `WRITE_SECURE_SETTINGS`,
  which is granted once over ADB (`install.sh` does this).
- `uninstall.sh` resets Private DNS to Automatic before removing the app.

### Changed
- Renamed to **TV Network Tools**. The package name is unchanged, so updates install in
  place and keep their settings.
- New remote-friendly UI: cards with large focus rings, ON/OFF pills, a header status
  chip, a status panel showing band, link speed and signal quality, and the activity
  log newest first.
- The capability-probe line is logged once per screen visit instead of on every refresh.
- The prebuilt APK is now `scripts/tv-network-tools.apk`.

## [1.3] - 2026-12-19

### Added
- **Fast path for a switched-off radio.** When Wi-Fi is found *off* (not merely
  without internet), the app re-checks after 20 s and switches it back on after two
  consecutive "off" checks — typically within 20–80 s instead of ~5 minutes. Turning
  the radio on cannot interrupt playback, so this path skips the 5-strike wait, the
  cooldown and the media guard, and never toggles a working radio.
- Motivation: on Android 9 sticks (Broadcom `dhd` driver) the Wi-Fi firmware can crash
  repeatedly. Android restarts it, but after 2 restarts in an hour it gives up and
  leaves Wi-Fi **off**.

## [1.2] - 2025-10-23

### Added
- Live media state shown on the status screen.

### Fixed
- Cosmetic `<unknown ssid>` display. Android only reveals the SSID to apps holding a
  location permission; rather than request one, the UI now shows "connected".

## [1.1]

### Added
- **Media guard.** `AudioManager.isMusicActive()` now vetoes a repair. If audio is
  playing, packets are flowing, so a "no internet" verdict must be wrong — this makes it
  impossible for a false positive to interrupt playback.

### Fixed
- **Capability probe had a side effect.** It called `setWifiEnabled(true)`
  unconditionally, silently re-enabling Wi-Fi the user had deliberately turned off. It
  now returns "unknown" when Wi-Fi is off and never changes radio state.
- **Monitoring loop could fail to start.** `onStartCommand` returned early when the
  first intent received was `ACTION_HEAL_NOW`, so the loop was never scheduled. The loop
  now starts unconditionally before any intent-specific branching.

## [1.0]

Initial release.

### Added
- 60-second monitoring loop in a foreground service, classifying the connection as
  `OK` / `WIFI OFF` / `DISCONNECTED` / `NO INTERNET`.
- Active internet probing that ignores `NET_CAPABILITY_VALIDATED`, since that flag is
  precisely what lies during this bug.
- Automatic repair by cycling the Wi-Fi radio, using the `targetSdk ≤ 28` carve-out that
  preserves legacy `setWifiEnabled()` behaviour — no root required.
- Runtime capability probe logging whether the framework permits radio control.
- Boot persistence via `BootReceiver`, plus a repeating `AlarmReceiver` as a backstop.
- On-TV status UI with a Repair-now button and a scrollable log.
- Persistent 64 KB file log that survives reboots and upgrades, readable on the device.

### Fixed during development
- **Probe chaining caused false positives.** The HTTP check was gated behind a TCP
  connect to port 53. Some routers block outbound port 53, so on those networks the app
  declared "no internet" on a healthy device and toggled the radio needlessly. Probes
  are now fully independent and OR'd.
- Raised the strike threshold from 3 to 5 consecutive failures.
