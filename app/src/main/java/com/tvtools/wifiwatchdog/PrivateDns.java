package com.tvtools.wifiwatchdog;

import android.Manifest;
import android.content.ContentResolver;
import android.content.Context;
import android.content.pm.PackageManager;
import android.net.ConnectivityManager;
import android.net.LinkProperties;
import android.net.Network;
import android.os.Build;
import android.provider.Settings;

import java.net.InetAddress;

/**
 * System-wide Private DNS (DNS-over-TLS, Android 9+).
 *
 * The setting lives in Settings.Global and Android applies it to every
 * network, so it survives Wi-Fi reconnects, DHCP changes and reboots - unlike
 * DNS typed into a Wi-Fi network's static-IP settings. Writing it needs
 * WRITE_SECURE_SETTINGS, which can only be granted once over ADB.
 */
final class PrivateDns {

    static final String MODE = "private_dns_mode";
    static final String SPECIFIER = "private_dns_specifier";
    static final String MODE_HOSTNAME = "hostname";
    static final String MODE_AUTOMATIC = "opportunistic";

    static final String ADGUARD = "dns.adguard-dns.com";
    static final String ADGUARD_FAMILY = "family.adguard-dns.com";

    /** Known ad domain: AdGuard answers 0.0.0.0, which proves blocking works. */
    static final String AD_PROBE = "doubleclick.net";
    static final String OK_PROBE = "www.google.com";
    static final long VALIDATE_TIMEOUT_MS = 15_000;

    private PrivateDns() {
    }

    static boolean supported() {
        return Build.VERSION.SDK_INT >= 28;
    }

    static boolean canWrite(Context c) {
        return c.checkSelfPermission(Manifest.permission.WRITE_SECURE_SETTINGS)
                == PackageManager.PERMISSION_GRANTED;
    }

    /** The configured strict-mode host, or null when not in strict mode. */
    static String host(Context c) {
        ContentResolver r = c.getContentResolver();
        return MODE_HOSTNAME.equals(Settings.Global.getString(r, MODE))
                ? Settings.Global.getString(r, SPECIFIER) : null;
    }

    static String mode(Context c) {
        return Settings.Global.getString(c.getContentResolver(), MODE);
    }

    static String specifier(Context c) {
        return Settings.Global.getString(c.getContentResolver(), SPECIFIER);
    }

    static void useHost(Context c, String host) {
        ContentResolver r = c.getContentResolver();
        Settings.Global.putString(r, SPECIFIER, host);
        Settings.Global.putString(r, MODE, MODE_HOSTNAME);
    }

    static void useAutomatic(Context c) {
        Settings.Global.putString(c.getContentResolver(), MODE, MODE_AUTOMATIC);
    }

    /** Puts back a mode/host pair captured earlier (used to roll back a failed switch). */
    static void restore(Context c, String mode, String host) {
        if (MODE_HOSTNAME.equals(mode) && host != null) {
            useHost(c, host);
        } else if (mode == null || MODE_HOSTNAME.equals(mode)) {
            useAutomatic(c);
        } else {
            Settings.Global.putString(c.getContentResolver(), MODE, mode);
        }
    }

    /** Hostname Android has validated and is actively using, or null. */
    static String activeServer(Context c) {
        if (!supported()) return null;
        ConnectivityManager cm = (ConnectivityManager) c.getSystemService(Context.CONNECTIVITY_SERVICE);
        Network n = cm == null ? null : cm.getActiveNetwork();
        if (n == null) return null;
        LinkProperties lp = cm.getLinkProperties(n);
        if (lp == null || !lp.isPrivateDnsActive()) return null;
        return lp.getPrivateDnsServerName();
    }

    static String label(String host) {
        if (ADGUARD.equals(host)) return "AdGuard";
        if (ADGUARD_FAMILY.equals(host)) return "AdGuard Family";
        return host;
    }

    static String resolve(String name) {
        try {
            return InetAddress.getByName(name).getHostAddress();
        } catch (Exception e) {
            return null;
        }
    }

    /** Result of {@link #test(Context)}. */
    static final class TestResult {
        boolean ok = true;
        String text;
    }

    /**
     * Blocking. Waits for Android to validate the TLS connection (strict mode
     * only), then resolves a normal domain and a known ad domain.
     */
    static TestResult test(Context c) {
        TestResult r = new TestResult();
        StringBuilder sb = new StringBuilder();
        String host = host(c);
        if (host != null) {
            long deadline = System.currentTimeMillis() + VALIDATE_TIMEOUT_MS;
            while (!host.equals(activeServer(c)) && System.currentTimeMillis() < deadline) {
                Healer.sleep(500);
            }
            if (host.equals(activeServer(c))) {
                sb.append("Encrypted connection: OK\n");
            } else {
                sb.append("Cannot reach ").append(host).append(" (port 853 blocked?)\n");
                r.ok = false;
            }
        }
        String good = resolve(OK_PROBE);
        sb.append(OK_PROBE).append("  →  ").append(good == null ? "failed" : good).append('\n');
        if (good == null) r.ok = false;

        String ad = resolve(AD_PROBE);
        boolean blocked = ad == null || ad.equals("0.0.0.0") || ad.equals("::");
        sb.append(AD_PROBE).append("  →  ").append(ad == null ? "no answer" : ad)
                .append(blocked ? "   ads blocked" : "   ads not blocked");
        r.text = sb.toString();
        return r;
    }
}
