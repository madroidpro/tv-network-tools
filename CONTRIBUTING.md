# Contributing

Thanks for taking a look. This started as a fix for one annoying device and is shared in
case it helps others with the same problem.

## The most useful contribution: test reports

This is confirmed working on a **Chromecast with Google TV (4K), Android 14** and a
**Nokia Android TV Stick (SDMC), Android 9**. It should
work on other Android TV / Google TV hardware, but that is untested.

If you try it elsewhere, please [open an issue](../../issues) with:

- device model and Android version (**Settings → System → About**)
- the `capability probe` line from the log — `ALLOWED` or `REFUSED`
- whether a repair actually restored the connection

**`REFUSED` reports are just as valuable as working ones.** They tell us where Google has
closed the `targetSdk ≤ 28` carve-out.

## Reporting bugs

Include:

- device model and Android version
- app version (shown on the status screen)
- relevant log output — `adb logcat -s TvWifiWatchdog`, or the on-screen log
- what you expected versus what happened

False positives (it repaired when the internet was fine) are especially important.
Please include which probes failed.

## Development setup

Requires **JDK 17** and the Android SDK. JDK 21 fails with *"Unsupported class file
major version"*.

```sh
export JAVA_HOME=$(/usr/libexec/java_home -v 17)   # macOS
export ANDROID_HOME=$HOME/Library/Android/sdk      # or ~/Android/Sdk on Linux

./gradlew assembleRelease
./scripts/install.sh <ip>:<port>
```

A ~1 second `BUILD SUCCESSFUL` means it was cached — `rm -rf app/build` to force a real
compile.

## Rules the code must keep

These come from real bugs. Please do not regress them:

1. **`targetSdk` stays at 28.** This is load-bearing: the entire no-root mechanism
   depends on it. Raising it silently breaks auto-repair while everything still compiles
   and runs.
2. **Never gate one probe behind another.** Probes must be independent and OR'd. Chaining
   caused a false positive on networks that block port 53.
3. **Never exit with the radio off.** A streaming dongle has no Ethernet; it would become
   unreachable. Every exit path — including failures and exceptions — must re-enable it.
4. **Diagnostics must not change state.** The capability probe must never flip the radio
   as a side effect.
5. **Don't request a location permission.** It would reveal the SSID, but demanding
   location access for a cosmetic label is a bad trade.
6. **Keep it dependency-free.** No analytics, no third-party libraries. Easy to audit is
   a feature for an app that controls your network connection.

## Pull requests

- One logical change per PR.
- Explain *why*, not just *what* — especially for timing or threshold changes.
- Test on real hardware and say which device in the PR description.
- Match the existing style: plain Java, no added dependencies, comments only where
  something is non-obvious.

## Ideas that would be welcome

- Test reports from other devices (most valuable).
- Configurable thresholds in the UI.
- Optional reboot-as-last-resort after repeated repair failures.
- Translations.
- An F-Droid-compatible reproducible build.
