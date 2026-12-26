<img src="docs/icon-512.png" width="96" align="right" alt="App icon">

# TV Network Tools

**Automatically recovers your Android TV / Google TV device when Wi-Fi silently dies, and
switches the whole TV to ad-blocking DNS with one press. Everything runs on the device,
with no computer, no root and no subscription.**

![TV Network Tools on a TV](docs/screenshot.png)

If you own a **Chromecast with Google TV** you have probably met this bug: the stream
freezes, the device still claims it is connected to Wi-Fi, but nothing loads. The only
fix is to walk over, dig into Settings, toggle Wi-Fi off and on, or pull the power. It
has been reported for years and is still not fixed.

This app watches the connection and performs that toggle for you, automatically, within
about five minutes — usually before you have found the remote.

```
         Wi-Fi silently dies                    Watchdog notices,
         (device still says "connected")        toggles the radio
                     │                                  │
   ──────────────────┴──────────────────────────────────┴──────────────►
                     ✗ nothing loads                    ✓ back online
                     └───────── ~5 minutes ─────────────┘
```

---

## Table of contents

- [Why this exists](#why-this-exists)
- [What it does](#what-it-does)
- [Ad-blocking DNS](#ad-blocking-dns)
- [Does it work without root?](#does-it-work-without-root)
- [Quick start](#quick-start)
- [Building from source](#building-from-source)
- [Tested on](#tested-on)
- [Safety rules this app follows](#safety-rules-this-app-follows)
- [Known limitations](#known-limitations)
- [Documentation](#documentation)
- [Contributing](#contributing)
- [License](#license)

---

## Why this exists

The Chromecast with Google TV (both HD and 4K) has a long-standing, widely reported
Wi-Fi dropout bug. Threads on the Google TV help forums, r/Chromecast and the Google
issue tracker go back years. The failure has a very specific signature:

- The device's own status screen still says **Connected**.
- Android's connectivity flags still report the network as validated.
- Nothing actually loads. DNS fails, HTTP hangs, apps spin forever.
- Toggling the Wi-Fi radio off and on fixes it instantly.

Because the OS believes it is online, **Android never tries to self-heal**. Nothing in
the system notices, so the device sits there, broken, until a human intervenes.

That is the gap this app fills.

## What it does

A small foreground service wakes up **every 60 seconds** and classifies the connection:

| State | Meaning |
|---|---|
| `OK` | Internet genuinely reachable |
| `WIFI OFF` | Radio is off |
| `DISCONNECTED` | Radio on, not associated with any network |
| `NO INTERNET` | Associated, but nothing actually gets through ← **the bug** |

Crucially it does **not** trust `NET_CAPABILITY_VALIDATED`, because during this bug that
flag lies. Instead it *actively probes* the internet, using several independent checks
that are OR'd together, so one blocked route cannot cause a false alarm:

```
http://connectivitycheck.gstatic.com/generate_204   (HTTP 204)
http://clients3.google.com/generate_204             (HTTP 204)
TCP connect 1.1.1.1:443
TCP connect 8.8.8.8:443
TCP connect 8.8.8.8:53
```

If Wi-Fi is found **switched off** (e.g. Android gave up after repeated driver crashes),
it simply switches it back on after two checks 20 s apart — usually within a minute.

If **5 consecutive checks** fail (≈5 minutes), it cycles the Wi-Fi radio, waits for the
saved network to re-associate, and re-probes. Up to 3 attempts with increasing settle
time, then a 10-minute cooldown so it can never thrash.

It also puts a **control screen on the TV itself** (watchdog switches, "Repair now",
the DNS switch, live network status with band and signal, and the activity log) so you
can see what it has been doing without plugging in a computer.

## Ad-blocking DNS

The second card on the screen sets Android's system-wide **Private DNS**
(DNS-over-TLS, Android 9+):

| Option | DNS server |
|---|---|
| **Off** | the router's DNS (Android default, "Automatic") |
| **AdGuard** | `dns.adguard-dns.com`: blocks ads and trackers |
| **AdGuard Family** | `family.adguard-dns.com`: also blocks adult sites and forces SafeSearch |

Unlike DNS typed into a Wi-Fi network's settings, Private DNS is global, so it **survives
Wi-Fi reconnects, DHCP changes and reboots**. After you switch it on, the app waits for
Android to validate the encrypted connection and resolves a test domain. If that fails
(for example, the network blocks port 853), it **rolls back automatically** so the TV
is never left without DNS. **Test** shows whether a known ad domain is blocked.

Writing this setting needs `WRITE_SECURE_SETTINGS`, which `install.sh` grants once
over ADB. Without it the watchdog still works and the DNS card shows the command to run.
DNS can't block ads inside YouTube, because they come from the same servers as the
videos.

## Does it work without root?

**Yes** — and the reason is worth understanding, because it is the whole trick.

Since Android 10, `WifiManager.setWifiEnabled()` is a no-op that always returns `false`
for third-party apps. That would normally make this app impossible.

But **the restriction is keyed to the app's `targetSdk`, not to the OS version.** Apps
that target **API 28 or lower** keep the legacy behaviour, even on Android 14. So this
app deliberately pins:

```gradle
targetSdk 28   // CRITICAL — raising this silently breaks auto-repair
```

That is the entire mechanism. There is:

- ❌ no root
- ❌ no `WRITE_SECURE_SETTINGS`
- ❌ no device owner / ADB-granted special permission
- ❌ no Settings hack or UI automation
- ✅ just the public `WifiManager` API and the ordinary `CHANGE_WIFI_STATE` permission

The app verifies this at runtime on first launch and logs
`capability probe: radio control ALLOWED` (or `REFUSED`) so you know immediately whether
the carve-out still works on your device.

> **Heads-up for the future:** Google could close this carve-out in a later Android
> release. If `capability probe` ever logs `REFUSED`, auto-repair will not work on that
> device and the app will say so rather than pretending.

Because it can only *cycle the radio*, it cannot enter a password or switch networks —
it relies on your saved network auto-rejoining, which is exactly what happens in practice.

## Quick start

**You need ADB once, to install.** After that the app is fully self-contained — it
survives reboots and never needs a computer again.

```sh
# 1. On the TV: Settings → System → About → tap "Android TV OS build" 7×
#    then Settings → System → Developer options → enable "Wireless debugging"

# 2. Pair (one time) — use the pairing port shown on the TV
adb pair 192.168.1.50:41234        # enter the 6-digit code

# 3. Connect — note this is the *other* port, also shown on the TV
adb connect 192.168.1.50:38939

# 4. Install
./scripts/install.sh 192.168.1.50:38939
```

Then open **TV Network Tools** from the TV's apps list. The watchdog is already ON; pick
**AdGuard** under Ad-blocking DNS if you want it.
Full walkthrough with screenshots of each menu: **[docs/INSTALL.md](docs/INSTALL.md)**.

Prefer not to build? Grab `tv-network-tools.apk` from the
[Releases](../../releases) page, then:

```sh
adb install -r tv-network-tools.apk
adb shell pm grant com.tvtools.wifiwatchdog android.permission.WRITE_SECURE_SETTINGS
```

## Building from source

Requires **JDK 17** and the Android SDK. JDK 21 will fail with
*"Unsupported class file major version"*.

```sh
git clone https://github.com/<you>/chromecast-wifi-watchdog.git
cd chromecast-wifi-watchdog

export JAVA_HOME=$(/usr/libexec/java_home -v 17)   # macOS
export ANDROID_HOME=$HOME/Library/Android/sdk      # or ~/Android/Sdk on Linux

./gradlew assembleRelease
```

Output: `app/build/outputs/apk/release/app-release.apk`

The release build is signed with the local debug key on purpose — this app is sideloaded
over ADB and never published to Play, and a debug key keeps installs friction-free.

## Tested on

| | |
|---|---|
| Device | Chromecast with Google TV (4K) |
| OS | Android 14, build `UTTC.250917.004` |
| Cast firmware | `3.72.446070` |
| Result | `capability probe: radio control ALLOWED` ✅ |

Verified behaviour on that device:

| Check | Result |
|---|---|
| Builds and installs with `targetSdk 28` preserved | ✅ |
| Framework permits radio control on Android 14 | ✅ |
| Radio toggle genuinely restores a dead connection | ✅ recovered in 13 s, first attempt |
| Survives a real power cycle and restarts itself | ✅ confirmed on multiple reboots |
| Recovered a **real, unplanned** Wi-Fi drop unattended | ✅ see below |
| False positives while healthy | ✅ none observed |

A genuine unplanned outage, straight from the device's own log — the Wi-Fi radio dropped,
and the watchdog brought it back with no human involved:

```
18:56:38  bad check 1/5 state=WIFI OFF
18:57:38  bad check 2/5 state=WIFI OFF
18:57:59  heal start, state=WIFI OFF ssid=connected rssi=-127
18:57:59  radio was off; enable accepted=true
18:58:02  RESULT: recovered by enabling radio
```

It should work on any Android TV / Google TV device, but the above is what has actually
been confirmed. Reports from other hardware are very welcome — please
[open an issue](../../issues) with your model and the `capability probe` line.

## Safety rules this app follows

These are deliberate design decisions, learned partly the hard way:

1. **Never exit with the radio off.** A streaming dongle has no Ethernet — leaving Wi-Fi
   off would make it unreachable and unfixable without the remote.
2. **Never interrupt playback.** If `AudioManager.isMusicActive()` reports audio is
   flowing, a repair is vetoed. Rationale: if audio is playing, packets are arriving, so
   a "no internet" verdict must be wrong. A real dropout stops playback within seconds
   and the guard clears on its own.
3. **Never gate one probe behind another.** An early version checked HTTP only after a
   TCP connect to port 53 succeeded. Some routers block port 53 outright — causing a
   false "no internet" on a perfectly healthy device, and a needless radio toggle. Probes
   are now fully independent and OR'd.
4. **Never silently re-enable Wi-Fi the user turned off.** The startup capability probe
   reports "unknown" rather than flipping the radio on behind your back.
5. **Require 5 consecutive failures.** Slow enough to ignore transient blips, fast enough
   that you rarely notice the outage.
6. **Request no location permission.** Android only reveals the SSID to apps holding a
   location permission. This app does not ask, and simply displays "connected" instead.
   Your location is never read.

Everything it does is local. No analytics, no network calls other than the connectivity
probes listed above, no accounts.

## Known limitations

- **A repair closes ADB port 5555.** Toggling the radio drops the ADB-over-Wi-Fi session,
  and `persist.adb.tcp.port` cannot be set without root. Expected; only affects you if
  you were mid-ADB-session. The watchdog itself is unaffected.
- **Only cycles the radio.** Cannot enter passwords or switch networks. If your router
  is the thing that is down, nothing here can help.
- **Router-level problems are out of scope.** This targets the specific client-side bug
  where the device believes it is online but is not.
- **Battery/standby:** irrelevant for mains-powered TV devices, which is the target.
- **The package name is still `com.tvtools.wifiwatchdog`** so existing installs upgrade
  in place and keep their settings.

## Documentation

| Document | What's in it |
|---|---|
| [docs/INSTALL.md](docs/INSTALL.md) | Step-by-step install, including ADB pairing |
| [docs/HOW-IT-WORKS.md](docs/HOW-IT-WORKS.md) | Architecture, detection logic, the SDK-28 carve-out |
| [docs/TROUBLESHOOTING.md](docs/TROUBLESHOOTING.md) | Common problems and fixes |
| [CHANGELOG.md](CHANGELOG.md) | Version history |
| [CONTRIBUTING.md](CONTRIBUTING.md) | How to help |
| [AGENTS.md](AGENTS.md) | Instructions for AI coding agents: rules, build, and a step-by-step TV setup playbook |

## Setting up with an AI agent

If you use an AI coding agent (GitHub Copilot, Claude Code, Codex, Cursor…), open this repo
and ask it to *"install TV Network Tools on my TV at <ip>"*. [`AGENTS.md`](AGENTS.md) gives it
the full playbook: pairing over Wireless debugging, installing, granting the DNS permission
and verifying. You only need to enable Developer options and read out the pairing code.

## Contributing

Issues and pull requests are welcome — especially **test reports from other devices**.
If you try this on hardware not listed above, please open an issue with your model, OS
version, and whether the capability probe said `ALLOWED` or `REFUSED`. See
[CONTRIBUTING.md](CONTRIBUTING.md).

## License

[Apache License 2.0](LICENSE) — free to use, modify and redistribute.

## Disclaimer

Provided as-is, with no warranty. It uses only public Android APIs and requires no root,
but you install it at your own risk. Not affiliated with, endorsed by, or connected to
Google. "Chromecast", "Google TV" and "Android TV" are trademarks of Google LLC.
