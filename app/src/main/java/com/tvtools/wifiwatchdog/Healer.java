package com.tvtools.wifiwatchdog;

import android.content.Context;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.NetworkInfo;
import android.net.wifi.WifiManager;
import android.os.Build;
import android.os.SystemClock;

import java.io.File;
import java.io.FileWriter;
import java.io.IOException;
import java.net.HttpURLConnection;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.URL;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * All the Wi-Fi state inspection and repair logic.
 *
 * Why this app targets SDK 28: since Android 10, WifiManager.setWifiEnabled()
 * is a no-op returning false for apps that target Q or higher. The legacy
 * behaviour is preserved for apps targeting 28 or lower, which is what lets an
 * unrooted app repair Wi-Fi here. See app/build.gradle.
 */
public final class Healer {

    /** Nothing is wrong. */
    public static final int STATE_OK = 0;
    /** The Wi-Fi radio is switched off entirely. */
    public static final int STATE_WIFI_OFF = 1;
    /** Radio on, but not associated with any access point. */
    public static final int STATE_DISCONNECTED = 2;
    /** Associated to the AP but no working internet -- the classic Chromecast dropout. */
    public static final int STATE_NO_INTERNET = 3;

    private static final String LOG_FILE = "watchdog.log";
    private static final long LOG_MAX_BYTES = 64 * 1024;

    private Healer() {
    }

    static WifiManager wifi(Context c) {
        return (WifiManager) c.getApplicationContext().getSystemService(Context.WIFI_SERVICE);
    }

    static ConnectivityManager conn(Context c) {
        return (ConnectivityManager) c.getApplicationContext()
                .getSystemService(Context.CONNECTIVITY_SERVICE);
    }

    public static boolean wifiEnabled(Context c) {
        WifiManager w = wifi(c);
        return w != null && w.isWifiEnabled();
    }

    /** True when the system itself believes the active network has verified internet. */
    public static boolean validated(Context c) {
        ConnectivityManager cm = conn(c);
        if (cm == null) {
            return false;
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            Network n = cm.getActiveNetwork();
            if (n == null) {
                return false;
            }
            NetworkCapabilities caps = cm.getNetworkCapabilities(n);
            return caps != null
                    && caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                    && caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED);
        }
        NetworkInfo ni = cm.getActiveNetworkInfo();
        return ni != null && ni.isConnected();
    }

    public static boolean associated(Context c) {
        ConnectivityManager cm = conn(c);
        if (cm == null) {
            return false;
        }
        NetworkInfo ni = cm.getActiveNetworkInfo();
        return ni != null && ni.isConnected();
    }

    /**
     * Best-effort network name.
     *
     * Android withholds the SSID unless the app holds a location permission, so
     * this often returns "<unknown ssid>". We deliberately do NOT request
     * location access just to pretty up a label -- it is a privacy-sensitive
     * permission and the watchdog does not otherwise need it. Instead we fall
     * back to a neutral word.
     */
    public static String ssid(Context c) {
        try {
            WifiManager w = wifi(c);
            if (w == null || w.getConnectionInfo() == null) {
                return "connected";
            }
            String s = w.getConnectionInfo().getSSID();
            if (s == null) {
                return "connected";
            }
            s = s.replace("\"", "").trim();
            if (s.isEmpty() || s.equalsIgnoreCase("<unknown ssid>") || s.equals("0x")) {
                return "connected";
            }
            return s;
        } catch (Throwable t) {
            return "connected";
        }
    }

    public static int rssi(Context c) {
        try {
            WifiManager w = wifi(c);
            return w == null || w.getConnectionInfo() == null ? 0 : w.getConnectionInfo().getRssi();
        } catch (Throwable t) {
            return 0;
        }
    }

    /**
     * Actively confirms internet rather than trusting the system flag, because the
     * dropout bug frequently leaves NET_CAPABILITY_VALIDATED stale. Tries a plain
     * TCP connect first (cheap, no DNS) and then an HTTP 204 probe (catches the
     * case where routing works but DNS is dead).
     */
    public static boolean probeInternet() {
        return probeInternet(null);
    }

    /**
     * Any single success proves we have internet, so these are OR'd and each is
     * tried independently.
     *
     * An earlier version required a TCP connect to port 53 to succeed before it
     * would even attempt the HTTP check. Many routers block outbound DNS to
     * external resolvers, so that made a perfectly healthy TV look offline and
     * triggered needless radio toggles. Never gate one probe behind another.
     *
     * @param how optional buffer that receives the name of the method that worked
     */
    public static boolean probeInternet(StringBuilder how) {
        // Mirrors how Android itself validates a network.
        if (httpProbe("http://connectivitycheck.gstatic.com/generate_204")) {
            note(how, "http:gstatic");
            return true;
        }
        if (httpProbe("http://clients3.google.com/generate_204")) {
            note(how, "http:clients3");
            return true;
        }
        // Port 443 to a literal IP: no DNS needed, and rarely firewalled.
        if (tcpProbe("1.1.1.1", 443, 3000)) {
            note(how, "tcp:1.1.1.1:443");
            return true;
        }
        if (tcpProbe("8.8.8.8", 443, 3000)) {
            note(how, "tcp:8.8.8.8:443");
            return true;
        }
        if (tcpProbe("8.8.8.8", 53, 3000)) {
            note(how, "tcp:8.8.8.8:53");
            return true;
        }
        note(how, "none");
        return false;
    }

    private static void note(StringBuilder sb, String s) {
        if (sb != null) {
            sb.setLength(0);
            sb.append(s);
        }
    }

    private static boolean tcpProbe(String host, int port, int timeoutMs) {
        Socket s = null;
        try {
            s = new Socket();
            s.connect(new InetSocketAddress(host, port), timeoutMs);
            return true;
        } catch (Throwable t) {
            return false;
        } finally {
            if (s != null) {
                try {
                    s.close();
                } catch (IOException ignored) {
                }
            }
        }
    }

    private static boolean httpProbe(String url) {
        HttpURLConnection c = null;
        try {
            URL u = new URL(url);
            c = (HttpURLConnection) u.openConnection();
            c.setInstanceFollowRedirects(false);
            c.setConnectTimeout(4000);
            c.setReadTimeout(4000);
            c.setUseCaches(false);
            c.connect();
            int code = c.getResponseCode();
            return code == 204 || code == 200;
        } catch (Throwable t) {
            return false;
        } finally {
            if (c != null) {
                c.disconnect();
            }
        }
    }

    /** Classifies the current situation. Does a live probe only when needed. */
    public static int diagnose(Context c) {
        return diagnose(c, false);
    }

    public static int diagnose(Context c, boolean verbose) {
        if (!wifiEnabled(c)) {
            return STATE_WIFI_OFF;
        }
        if (!associated(c)) {
            return STATE_DISCONNECTED;
        }
        StringBuilder how = new StringBuilder();
        boolean reachable = probeInternet(how);
        // Only record the detail when something is wrong, to keep the log readable.
        if (verbose && !reachable) {
            log(c, "probe failed (" + how + ") validated=" + validated(c)
                    + " rssi=" + rssi(c));
        }
        if (reachable) {
            return STATE_OK;
        }
        return STATE_NO_INTERNET;
    }

    public static String stateName(int state) {
        switch (state) {
            case STATE_OK:
                return "OK";
            case STATE_WIFI_OFF:
                return "WIFI OFF";
            case STATE_DISCONNECTED:
                return "DISCONNECTED";
            case STATE_NO_INTERNET:
                return "NO INTERNET";
            default:
                return "?";
        }
    }

    /**
     * Turns the radio off and on again so the supplicant re-associates and DHCP
     * re-runs. The saved network is owned by the system, so it rejoins by itself.
     *
     * @return true if the toggle calls were accepted by the framework
     */
    public static boolean toggleWifi(Context c, long offMillis) {
        WifiManager w = wifi(c);
        if (w == null) {
            log(c, "toggle: no WifiManager");
            return false;
        }
        boolean offOk;
        boolean onOk;
        try {
            offOk = w.setWifiEnabled(false);
            sleep(offMillis);
            onOk = w.setWifiEnabled(true);
        } catch (Throwable t) {
            log(c, "toggle: threw " + t);
            return false;
        }
        if (!offOk && !onOk) {
            // Both refused: we are being treated as a modern-target app.
            log(c, "toggle: REFUSED by framework (setWifiEnabled returned false)");
            return false;
        }
        return true;
    }

    /**
     * Harmless check of whether the framework will let us drive the radio.
     *
     * Calling setWifiEnabled(true) while Wi-Fi is already on changes nothing but
     * still reveals whether we are being blocked. If the radio is OFF we must not
     * call it at all -- that would switch Wi-Fi on behind the user's back merely
     * because they opened the status screen, ignoring their "Auto-on: OFF"
     * choice. In that case we simply report unknown.
     *
     * @return TRUE allowed, FALSE refused, null not determinable right now
     */
    public static Boolean canControlRadio(Context c) {
        WifiManager w = wifi(c);
        if (w == null) {
            return Boolean.FALSE;
        }
        try {
            if (!w.isWifiEnabled()) {
                return null;
            }
            return w.setWifiEnabled(true);
        } catch (Throwable t) {
            return Boolean.FALSE;
        }
    }

    /**
     * True when audio is actively playing through the device.
     *
     * This is used to veto a repair. The logic is deliberate: if something is
     * genuinely streaming, packets are flowing, so a "no internet" verdict is
     * almost certainly a false alarm -- and toggling the radio would stall
     * playback for ~30 seconds for no reason. Conversely, when Wi-Fi really has
     * dropped, playback stops within seconds, this returns false, and the repair
     * proceeds normally. Local playback from USB is the only case where this
     * delays a real repair, which is harmless.
     */
    public static boolean mediaPlaying(Context c) {
        try {
            android.media.AudioManager am = (android.media.AudioManager)
                    c.getApplicationContext().getSystemService(Context.AUDIO_SERVICE);
            return am != null && am.isMusicActive();
        } catch (Throwable t) {
            return false;
        }
    }

    /** Just switch the radio back on, for the simple "Wi-Fi got turned off" case. */
    public static boolean enableWifi(Context c) {
        WifiManager w = wifi(c);
        if (w == null) {
            return false;
        }
        try {
            return w.setWifiEnabled(true);
        } catch (Throwable t) {
            log(c, "enable: threw " + t);
            return false;
        }
    }

    /**
     * Full repair cycle with escalating patience. Always leaves the radio enabled,
     * because a TV dongle with Wi-Fi off has no other way back.
     *
     * @return true if connectivity was restored
     */
    public static boolean heal(Context c, int maxAttempts) {
        int state = diagnose(c);
        log(c, "heal start, state=" + stateName(state) + " ssid=" + ssid(c) + " rssi=" + rssi(c));

        if (state == STATE_WIFI_OFF) {
            // Simplest case: just switch it back on.
            boolean ok = enableWifi(c);
            log(c, "radio was off; enable accepted=" + ok);
            if (!ok) {
                log(c, "RESULT: cannot control radio, manual fix needed");
                return false;
            }
            if (settleAndCheck(c, 25000)) {
                log(c, "RESULT: recovered by enabling radio");
                return true;
            }
        }

        for (int i = 1; i <= maxAttempts; i++) {
            long settle = 15000L + (i * 5000L);
            log(c, "attempt " + i + "/" + maxAttempts + ": toggling radio");
            boolean accepted = toggleWifi(c, 6000);
            if (!accepted) {
                enableWifi(c);
                log(c, "RESULT: framework refused the toggle, manual fix needed");
                return false;
            }
            if (settleAndCheck(c, settle)) {
                log(c, "RESULT: recovered on attempt " + i);
                return true;
            }
            log(c, "attempt " + i + " did not restore internet");
        }

        // Never leave the radio off.
        enableWifi(c);
        log(c, "RESULT: failed after " + maxAttempts + " attempts; radio left on");
        return false;
    }

    /** Waits for the stack to settle, polling so we return as soon as it is good. */
    private static boolean settleAndCheck(Context c, long maxWaitMs) {
        long deadline = SystemClock.elapsedRealtime() + maxWaitMs;
        while (SystemClock.elapsedRealtime() < deadline) {
            sleep(3000);
            if (wifiEnabled(c) && associated(c) && probeInternet()) {
                return true;
            }
        }
        return false;
    }

    static void sleep(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    // ---- logging -------------------------------------------------------

    public static synchronized void log(Context c, String msg) {
        String line = new SimpleDateFormat("MM-dd HH:mm:ss", Locale.US).format(new Date())
                + "  " + msg + "\n";
        android.util.Log.i("TvWifiWatchdog", msg);
        try {
            File f = new File(c.getApplicationContext().getFilesDir(), LOG_FILE);
            if (f.length() > LOG_MAX_BYTES) {
                trim(f);
            }
            FileWriter fw = new FileWriter(f, true);
            fw.write(line);
            fw.close();
        } catch (Throwable ignored) {
        }
    }

    private static void trim(File f) {
        try {
            String all = readFile(f);
            int cut = all.length() / 2;
            int nl = all.indexOf('\n', cut);
            String keep = nl < 0 ? "" : all.substring(nl + 1);
            FileWriter fw = new FileWriter(f, false);
            fw.write(keep);
            fw.close();
        } catch (Throwable ignored) {
        }
    }

    public static String readLog(Context c) {
        return readFile(new File(c.getApplicationContext().getFilesDir(), LOG_FILE));
    }

    private static String readFile(File f) {
        if (!f.exists()) {
            return "";
        }
        StringBuilder sb = new StringBuilder();
        try (java.io.BufferedReader r = new java.io.BufferedReader(new java.io.FileReader(f))) {
            String l;
            while ((l = r.readLine()) != null) {
                sb.append(l).append('\n');
            }
        } catch (Throwable ignored) {
        }
        return sb.toString();
    }

    public static String tail(String s, int lines) {
        String[] parts = s.split("\n");
        int from = Math.max(0, parts.length - lines);
        StringBuilder sb = new StringBuilder();
        for (int i = from; i < parts.length; i++) {
            sb.append(parts[i]).append('\n');
        }
        return sb.toString();
    }
}
