# Installation

You need a computer with **ADB** once, to install the app. After that the watchdog is
completely self-contained on the TV — it restarts itself after reboots and never needs
a computer again.

Budget about 10 minutes the first time, most of it spent in Android's menus.

---

## 1. Install ADB on your computer

**macOS**

```sh
brew install --cask android-platform-tools
```

**Linux**

```sh
sudo apt install adb          # Debian / Ubuntu
sudo pacman -S android-tools  # Arch
```

**Windows** — download the
[SDK Platform Tools](https://developer.android.com/tools/releases/platform-tools),
unzip, and run `adb.exe` from that folder.

Check it works:

```sh
adb version
```

## 2. Enable Developer options on the TV

1. **Settings → System → About**
2. Scroll to **Android TV OS build**
3. Press it **7 times**. A toast says *"You are now a developer"*.

## 3. Enable Wireless debugging

**Settings → System → Developer options → Wireless debugging → On**

Leave this screen open — you need the numbers on it.

> **Note:** "Wireless debugging" and the older "ADB debugging" are different toggles.
> You want **Wireless debugging**.

## 4. Pair (one time only)

On the TV, choose **Pair device with pairing code**. It shows a 6-digit code and an
address like `192.168.1.50:41234`.

On your computer:

```sh
adb pair 192.168.1.50:41234
```

Enter the 6-digit code when prompted. You should see `Successfully paired`.

Pairing is permanent — you only do this once per computer.

## 5. Connect

⚠️ **The connect port is different from the pairing port.** Go back to the main
Wireless debugging screen; the address shown there (e.g. `192.168.1.50:38939`) is the
one to connect to.

```sh
adb connect 192.168.1.50:38939
adb devices        # should list your device
```

> The connect port **changes every reboot**. If reconnecting later fails, just re-read
> the current port from that screen.

## 6. Install the watchdog

Using the helper script (recommended — it also verifies the install):

```sh
./scripts/install.sh 192.168.1.50:38939
```

Or manually:

```sh
adb -s 192.168.1.50:38939 install -r scripts/tv-network-tools.apk
adb -s 192.168.1.50:38939 shell pm grant com.tvtools.wifiwatchdog android.permission.WRITE_SECURE_SETTINGS
```

The script will confirm:

- the APK installed,
- `targetSdk` is still **28** (required for radio control — see
  [HOW-IT-WORKS.md](HOW-IT-WORKS.md)),
- the framework reports `radio control ALLOWED`,
- the DNS permission (`WRITE_SECURE_SETTINGS`) was granted. This is optional; only the
  ad-blocking DNS card needs it.

## 7. Start it on the TV

Open **TV Network Tools** from the TV's apps list.

> Can't find it? Some launchers hide sideloaded apps. Launch it from your computer:
> ```sh
> adb -s 192.168.1.50:38939 shell am start -n com.tvtools.wifiwatchdog/.MainActivity
> ```
> A sideloaded-app launcher such as *TV App Repo* or a custom launcher also works.

You will see:

- **Wi-Fi Watchdog** card
  - **Watchdog: ON / OFF**: the master switch. It also restarts the watchdog after reboots.
  - **Turn Wi-Fi back on: ON / OFF**: re-enables Wi-Fi if the radio switches itself off.
  - **Repair now**: force a radio cycle immediately.
  - **Wi-Fi settings**: jump to the system Wi-Fi settings.
- **Ad-blocking DNS** card: **Off / AdGuard / AdGuard Family**, plus a **Test** button.
- **Status** panel: network state, band and link speed, signal, repairs and the
  activity log (newest first).

**Make sure both watchdog rows show ON.** That's it. Pick a DNS option if you want
ad blocking.

## 8. Verify it is working

On the TV screen the status should read `OK`.

From your computer:

```sh
adb -s 192.168.1.50:38939 logcat -s TvWifiWatchdog
```

You should see a `capability probe` line. **`radio control ALLOWED` means you are good.**
If it says `BLOCKED`, auto-repair will not work on that device — please
[open an issue](../../issues) with your model and OS version.

To prove the repair path end-to-end, press **Repair now** on the TV. Wi-Fi will cycle
and reconnect in 10–15 seconds.

> ⚠️ This also drops your ADB connection, because toggling the radio closes port 5555.
> That is expected. Reconnect with `adb connect <ip>:<port>` using the current port.

---

## Updating

```sh
./scripts/install.sh 192.168.1.50:38939
```

Installs over the top and keeps your settings. The app restarts itself afterwards.

## Uninstalling

```sh
./scripts/uninstall.sh 192.168.1.50:38939
```

or

```sh
adb -s 192.168.1.50:38939 uninstall com.tvtools.wifiwatchdog
```

Nothing is left behind — no system settings are modified at any point.

## Keeping ADB available (optional)

Once connected, this makes future connections use the standard port:

```sh
adb -s 192.168.1.50:38939 tcpip 5555
adb connect 192.168.1.50:5555
```

Port 5555 **does not survive a reboot or a Wi-Fi radio toggle** —
`persist.adb.tcp.port` cannot be set without root. After a reboot, re-enable Wireless
debugging on the TV and repeat.

You do **not** need ADB for the watchdog to run. Leaving Wireless debugging off is the
more secure choice; turn it on only when you want to update the app.
