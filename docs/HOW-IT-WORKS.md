# How it works

## The bug being solved

The Chromecast with Google TV loses internet while still believing it is connected.
That distinction matters enormously:

| | Normal Wi-Fi failure | This bug |
|---|---|---|
| Device status | "Not connected" | **"Connected"** |
| `NET_CAPABILITY_VALIDATED` | cleared | **still set** |
| Android's reaction | retries, reconnects, roams | **nothing — it sees no problem** |
| Actual traffic | none | none |

Android has plenty of built-in recovery machinery, but all of it is triggered by the
system *noticing* a failure. Here the system never notices, so none of it ever fires.
The connection sits in a zombie state indefinitely.

The only reliable fix is to cycle the Wi-Fi radio, which tears down the stale state and
forces a clean re-association.

## The central trick: `targetSdk 28`

To cycle the radio, an app calls:

```java
wifiManager.setWifiEnabled(false);
wifiManager.setWifiEnabled(true);
```

Since **Android 10 (API 29)** this is a no-op that always returns `false` for
third-party apps. Google's intent was to stop apps from yanking users off Wi-Fi.

**But the restriction is gated on the calling app's `targetSdk`, not on the OS version.**
Apps targeting **API 28 or lower** retain the legacy behaviour — including on Android 14.
This is a standard Android compatibility carve-out: behaviour changes apply only once an
app opts in by raising its target.

So the app pins:

```gradle
// app/build.gradle
targetSdk 28   // CRITICAL — raising this silently breaks auto-repair
```

This is the single most important line in the project. Raise it and the app still
compiles, still installs, still runs, and silently stops being able to fix anything.

What this is **not**:

- not root
- not `WRITE_SECURE_SETTINGS` or any ADB-granted permission
- not device owner / MDM
- not a Settings hack, accessibility service, or UI automation
- not a private or hidden API

It is the **public** `WifiManager` API with the ordinary `CHANGE_WIFI_STATE` permission.

### Verifying the carve-out at runtime

Rather than assuming, the app probes on first launch and logs the result:

```
capability probe: radio control ALLOWED
```

`setWifiEnabled()` returns a boolean, so the app can tell whether the call was honoured
or silently dropped. If a future Android release closes this carve-out, the probe will
report `REFUSED` and the app will say so instead of pretending to work.

The probe is careful never to change your radio state as a side effect. If Wi-Fi is
currently off it returns *unknown* rather than switching it on — an early version
switched it on unconditionally, which overrode a deliberate user choice.

## Detection

Every **60 seconds** the service classifies the connection:

```
          ┌─ Wi-Fi enabled? ──── no ──► WIFI OFF
          │
          ├─ Associated? ─────── no ──► DISCONNECTED
          │
          └─ probeInternet() ─── no ──► NO INTERNET   ← the bug
                   │
                  yes ──► OK
```

The critical part is `probeInternet()`. It **ignores** `NET_CAPABILITY_VALIDATED`,
because during this bug that flag is exactly what is wrong. Instead it actively tests,
with five independent checks:

```
1. HTTP 204 from connectivitycheck.gstatic.com
2. HTTP 204 from clients3.google.com
3. TCP connect 1.1.1.1:443
4. TCP connect 8.8.8.8:443
5. TCP connect 8.8.8.8:53
```

**Any single success means the internet is fine.** They are OR'd, never chained.

> This rule exists because of a real bug in an early version. The HTTP check was gated
> behind a TCP connect to port 53 — if port 53 failed, HTTP was never tried. Plenty of
> routers block outbound port 53 to force their own DNS. On such a network the app
> declared "no internet" on a perfectly healthy device and toggled the radio for nothing.
> **Never gate one probe behind another.**

## Repair

**Fast path — radio switched off.** If the radio is *off* rather than up-but-broken, the
app re-checks after 20 s and, if it is still off, just switches it on. No toggle, no
cooldown, no media veto: turning a dead radio on cannot interrupt anything. This exists
because Android 9's `SelfRecovery` restarts a crashed Wi-Fi driver at most twice an hour
and then leaves Wi-Fi disabled — a common failure on cheap Broadcom-based sticks.

**Normal path — radio on, no internet:**

```
5 consecutive failures (~5 min)
        │
        ├─ is audio playing? ──── yes ──► veto, try again later
        │
        └─ no
             │
             ├─ attempt 1: toggle radio, wait, re-probe ──► recovered? done
             ├─ attempt 2: toggle radio, wait longer ────► recovered? done
             ├─ attempt 3: toggle radio, wait longer ────► recovered? done
             │
             └─ give up, 10-minute cooldown, radio left ON
```

**Why 5 strikes?** A single failed probe means little — a blip, a slow DNS response, a
momentarily busy device. Five consecutive failures over five minutes is a real outage.
Slow enough to avoid false positives, fast enough that you rarely notice.

**The media guard.** If `AudioManager.isMusicActive()` says audio is flowing, a repair is
vetoed. The reasoning: audio playing means packets are arriving, so a "no internet"
verdict must be wrong. And if the dropout *is* real, playback stops within seconds and
the guard clears itself. This exists so a false positive can never interrupt your show.

**Never ends with the radio off.** A streaming dongle has no Ethernet. If the app ever
left Wi-Fi disabled, the device would be unreachable — fixable only by navigating the
TV's own menus. Every exit path, including failures and exceptions, re-enables the radio.

**Cooldown.** After a failed repair cycle the app waits 10 minutes. Without this, a
genuine outage (your router is unplugged) would cause endless radio thrashing.

## Surviving reboots

Three independent mechanisms, because this must work unattended:

1. **`BootReceiver`** — listens for `BOOT_COMPLETED`, `LOCKED_BOOT_COMPLETED`,
   `QUICKBOOT_POWERON` and `MY_PACKAGE_REPLACED`. Multiple actions because vendors are
   inconsistent about which they broadcast.
2. **Foreground service** — `WatchdogService` runs in the foreground, making it very
   unlikely to be killed for memory.
3. **`AlarmReceiver`** — a repeating 15-minute alarm that restarts the service if it
   ever died anyway. A backstop for the backstop.

## Logging

Two logs:

- **logcat** under tag `TvWifiWatchdog` — convenient while you have ADB attached.
- **a persistent file** in the app's private storage, capped at 64 KB with trimming.

The file log matters because **logcat is wiped on reboot** — and reboots are exactly when
something interesting happened. The file log survives reboots *and* app upgrades, and is
readable on the TV itself through the app's own UI. This is what makes it possible to
answer "did it misfire while I was asleep?" without a computer attached.

## Privacy

- No analytics, telemetry, accounts, or crash reporting.
- The only network traffic is the connectivity probes listed above.
- **No location permission is requested.** Android reveals the Wi-Fi SSID only to apps
  holding one; this app deliberately does not ask, and shows "connected" instead of the
  network name. A cosmetic cost for not demanding an invasive permission.
- No system settings are modified — only the Wi-Fi radio is toggled.

## Ad-blocking DNS (Private DNS)

Android 9 added system-wide DNS-over-TLS, stored in two global settings:

```
private_dns_mode       off | opportunistic (default, "Automatic") | hostname (strict)
private_dns_specifier  e.g. dns.adguard-dns.com
```

`ConnectivityService` observes both keys and applies them to every network immediately.
That is why the setting survives reconnects, unlike per-network static DNS.

Normal apps can't write `Settings.Global`. `WRITE_SECURE_SETTINGS` is a *development*
permission, though, so `adb shell pm grant` can give it to a sideloaded app. The grant
survives reboots and upgrades and is revoked on uninstall. Many Google TV builds hide
the Private DNS screen, which makes this the only on-screen way to change it.

Strict mode has no fallback: if the provider can't be reached, every lookup fails. So
after switching, `PrivateDns.test()`:

1. polls `LinkProperties.getPrivateDnsServerName()` for up to 15 s until Android reports
   that host as validated and active;
2. resolves `www.google.com` (must succeed) and `doubleclick.net` (AdGuard answers
   `0.0.0.0`, which proves blocking works).

If step 1 or the first lookup fails, the previous mode and host are restored.

## Source layout

| File | Responsibility |
|---|---|
| `Healer.java` | All detection and repair logic: `probeInternet()`, `diagnose()`, `canControlRadio()`, `mediaPlaying()`, `heal()`, `toggleWifi()`, file logging |
| `WatchdogService.java` | Foreground service, the 60-second loop, strike counting, cooldown, media veto |
| `MainActivity.java` | On-TV UI (two cards plus status panel), built programmatically (no XML layout) |
| `PrivateDns.java` | Read and write Private DNS, validation and the ad-block test |
| `BootReceiver.java` | Restart after boot or app upgrade |
| `AlarmReceiver.java` | Periodic resurrection backstop |
| `tools/make_icons.py` | Generates the launcher icons (`mipmap-*`) and TV banner (`drawable-*/banner.png`); run with `--font` pointing to Roboto |

Key constants in `WatchdogService.java`:

```java
CHECK_INTERVAL_MS    = 60_000;      // check every minute
STRIKES_BEFORE_HEAL  = 5;           // ~5 minutes before acting
HEAL_COOLDOWN_MS     = 600_000;     // 10 minutes between repair cycles
RADIO_OFF_CHECK_MS   = 20_000;      // re-check interval while the radio is off
RADIO_OFF_STRIKES    = 2;           // "off" checks before switching it back on
```

## Bugs found during development

Recorded because each one taught a rule now enforced in the code:

1. **Probe chaining** — HTTP gated behind TCP port 53, which some routers block. Caused
   a false positive and a needless toggle. → *Probes must be independent and OR'd.*
2. **Capability probe side effect** — it called `setWifiEnabled(true)` unconditionally,
   silently re-enabling Wi-Fi the user had deliberately turned off. → *Diagnostics must
   never change state.*
3. **Loop never started** — `onStartCommand` returned early when the first intent it
   received was `ACTION_HEAL_NOW`, so the monitoring loop was never scheduled. → *Start
   the loop unconditionally, before any intent-specific branching.*
4. **`<unknown ssid>`** — cosmetic; Android withholds the SSID without location
   permission. → *Fall back to "connected" rather than requesting the permission.*
