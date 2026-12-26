package com.tvtools.wifiwatchdog;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.StateListDrawable;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * On-TV control panel for both tools: the Wi-Fi watchdog and the ad-blocking
 * Private DNS switch. Built for a remote: every control is a large focusable
 * row or chip with a clear focus outline.
 */
public class MainActivity extends Activity {

    // Palette
    private static final int BG = Color.parseColor("#0E1116");
    private static final int CARD = Color.parseColor("#171B22");
    private static final int CARD_FOCUS = Color.parseColor("#232A35");
    private static final int CHIP = Color.parseColor("#262D38");
    private static final int TEXT = Color.parseColor("#E8EDF2");
    private static final int MUTED = Color.parseColor("#8B95A1");
    private static final int ACCENT = Color.parseColor("#4C8DFF");
    private static final int GREEN = Color.parseColor("#3DDC84");
    private static final int AMBER = Color.parseColor("#F5B942");
    private static final int RED = Color.parseColor("#FF6B6B");
    private static final int FOCUS_RING = Color.WHITE;

    private static final long TICK_MS = 10_000;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final AtomicBoolean refreshing = new AtomicBoolean();
    private boolean probeLogged;
    private boolean dnsBusy;

    // Header
    private TextView chipDot;
    private TextView chipText;

    // Watchdog card
    private TextView watchdogValue;
    private TextView autoOnValue;

    // DNS card
    private TextView[] dnsSegments;
    private TextView dnsStatus;
    private TextView dnsResult;
    private TextView dnsSetup;

    // Status card
    private TextView statusBody;
    private TextView logView;

    private final Runnable ticker = new Runnable() {
        @Override
        public void run() {
            refresh();
            handler.postDelayed(this, TICK_MS);
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(BG);
        root.setPadding(dp(40), dp(22), dp(40), dp(20));

        root.addView(buildHeader());

        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams bodyLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
        bodyLp.topMargin = dp(16);
        root.addView(body, bodyLp);

        // Left: the controls. Scrolls if the screen is short; focus moves keep it in view.
        ScrollView leftScroll = new ScrollView(this);
        leftScroll.setVerticalScrollBarEnabled(false);
        LinearLayout left = new LinearLayout(this);
        left.setOrientation(LinearLayout.VERTICAL);
        left.addView(buildWatchdogCard());
        left.addView(buildDnsCard(), topMargin(dp(14)));
        leftScroll.addView(left);
        body.addView(leftScroll, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.MATCH_PARENT, 1.25f));

        // Right: read-only status and activity log.
        LinearLayout right = buildStatusCard();
        LinearLayout.LayoutParams rightLp = new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.MATCH_PARENT, 1f);
        rightLp.leftMargin = dp(20);
        body.addView(right, rightLp);

        setContentView(root);

        if (WatchdogService.isEnabled(this)) {
            WatchdogService.start(this);
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        handler.post(ticker);
    }

    @Override
    protected void onPause() {
        super.onPause();
        handler.removeCallbacks(ticker);
    }

    // ---- sections ---------------------------------------------------------

    private View buildHeader() {
        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);

        LinearLayout titles = new LinearLayout(this);
        titles.setOrientation(LinearLayout.VERTICAL);
        TextView title = text("TV Network Tools", 24, TEXT);
        title.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        titles.addView(title);
        titles.addView(text("Wi-Fi Watchdog  ·  Ad-blocking DNS", 13, MUTED));
        header.addView(titles, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        LinearLayout chip = new LinearLayout(this);
        chip.setOrientation(LinearLayout.HORIZONTAL);
        chip.setGravity(Gravity.CENTER_VERTICAL);
        chip.setPadding(dp(14), dp(8), dp(16), dp(8));
        chip.setBackground(rounded(CARD, 0, dp(20)));
        chipDot = text("●", 14, MUTED);
        chipDot.setPadding(0, 0, dp(8), 0);
        chip.addView(chipDot);
        chipText = text("Checking…", 14, TEXT);
        chip.addView(chipText);
        header.addView(chip);
        return header;
    }

    private View buildWatchdogCard() {
        LinearLayout card = card();
        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.addView(cardTitle("Wi-Fi Watchdog", "Keeps the TV online"),
                new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        card.addView(head);

        View[] w = toggleRow("Watchdog",
                "Checks every minute; repairs wait while video plays",
                v -> {
                    boolean now = !WatchdogService.isEnabled(this);
                    WatchdogService.prefs(this).edit()
                            .putBoolean(WatchdogService.KEY_ENABLED, now).apply();
                    if (now) {
                        WatchdogService.start(this);
                    } else {
                        stopService(new Intent(this, WatchdogService.class));
                    }
                    refresh();
                });
        watchdogValue = (TextView) w[1];
        card.addView(w[0], topMargin(dp(10)));

        View[] a = toggleRow("Turn Wi-Fi back on",
                "If Wi-Fi switches itself off, re-enable it within ~40 s",
                v -> {
                    boolean now = !radioFixOn();
                    WatchdogService.prefs(this).edit()
                            .putBoolean(WatchdogService.KEY_FIX_RADIO_OFF, now).apply();
                    refresh();
                });
        autoOnValue = (TextView) a[1];
        card.addView(a[0], topMargin(dp(4)));

        head.addView(chipButton("Repair now", v -> {
            Toast.makeText(this, "Repairing Wi-Fi, this takes up to a minute…",
                    Toast.LENGTH_LONG).show();
            Intent i = new Intent(this, WatchdogService.class);
            i.setAction(WatchdogService.ACTION_HEAL_NOW);
            WatchdogService.start(this);
            startService(i);
            handler.postDelayed(this::refresh, 8000);
        }));
        head.addView(chipButton("Wi-Fi settings", v -> {
            try {
                startActivity(new Intent(Settings.ACTION_WIFI_SETTINGS));
            } catch (Throwable t) {
                Toast.makeText(this, "Could not open Wi-Fi settings", Toast.LENGTH_SHORT).show();
            }
        }), leftMargin(dp(10)));

        w[0].post(w[0]::requestFocus);
        return card;
    }

    private View buildDnsCard() {
        LinearLayout card = card();
        card.addView(cardTitle("Ad-blocking DNS",
                "Encrypted DNS for every app. Survives reconnects and reboots."));

        if (!PrivateDns.supported()) {
            card.addView(text("Needs Android 9 or newer.", 14, MUTED), topMargin(dp(12)));
            return card;
        }

        LinearLayout seg = new LinearLayout(this);
        seg.setOrientation(LinearLayout.HORIZONTAL);
        String[] labels = {"Off", "AdGuard", "AdGuard Family"};
        String[] hosts = {null, PrivateDns.ADGUARD, PrivateDns.ADGUARD_FAMILY};
        dnsSegments = new TextView[labels.length];
        for (int i = 0; i < labels.length; i++) {
            final String host = hosts[i];
            TextView s = text(labels[i], 15, TEXT);
            s.setGravity(Gravity.CENTER);
            s.setPadding(dp(12), dp(12), dp(12), dp(12));
            s.setFocusable(true);
            s.setClickable(true);
            s.setOnClickListener(v -> selectDns(host));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0,
                    ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            if (i > 0) lp.leftMargin = dp(8);
            seg.addView(s, lp);
            dnsSegments[i] = s;
        }
        card.addView(seg, topMargin(dp(12)));

        dnsStatus = text("", 14, MUTED);
        card.addView(dnsStatus, topMargin(dp(10)));

        LinearLayout actions = new LinearLayout(this);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        actions.setGravity(Gravity.CENTER_VERTICAL);
        actions.addView(chipButton("Test", v -> runDnsTest(null)));
        dnsResult = text("", 12, MUTED);
        dnsResult.setPadding(dp(14), 0, 0, 0);
        actions.addView(dnsResult, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        card.addView(actions, topMargin(dp(10)));

        dnsSetup = text("One-time setup needed. From a computer run:\nadb shell pm grant "
                + getPackageName() + " android.permission.WRITE_SECURE_SETTINGS", 12, AMBER);
        dnsSetup.setVisibility(View.GONE);
        card.addView(dnsSetup, topMargin(dp(10)));
        return card;
    }

    private LinearLayout buildStatusCard() {
        LinearLayout card = card();
        card.addView(text("Status", 17, TEXT));

        LinearLayout kv = new LinearLayout(this);
        kv.setOrientation(LinearLayout.HORIZONTAL);
        TextView keys = text("Network\nWi-Fi\nSignal\nMedia\nRepairs\nRadio control", 13, MUTED);
        keys.setLineSpacing(dp(3), 1f);
        kv.addView(keys);
        statusBody = text("", 13, TEXT);
        statusBody.setLineSpacing(dp(3), 1f);
        statusBody.setPadding(dp(16), 0, 0, 0);
        kv.addView(statusBody, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        card.addView(kv, topMargin(dp(10)));

        TextView logTitle = text("Recent activity", 13, MUTED);
        logTitle.setTypeface(Typeface.DEFAULT_BOLD);
        card.addView(logTitle, topMargin(dp(16)));

        logView = text("", 11, Color.parseColor("#9FB0BD"));
        logView.setTypeface(Typeface.MONOSPACE);
        ScrollView sv = new ScrollView(this);
        sv.setFocusable(true);
        sv.setBackground(focusBg(Color.TRANSPARENT, dp(8)));
        sv.setPadding(dp(6), dp(6), dp(6), dp(6));
        sv.addView(logView);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
        lp.topMargin = dp(6);
        card.addView(sv, lp);
        return card;
    }

    // ---- DNS actions ------------------------------------------------------

    private void selectDns(String host) {
        if (dnsBusy || !PrivateDns.canWrite(this)) return;
        if (host == null) {
            PrivateDns.useAutomatic(this);
            dnsResult.setText("Using the router's DNS.");
            refreshDns();
            return;
        }
        String prevMode = PrivateDns.mode(this);
        String prevHost = PrivateDns.specifier(this);
        PrivateDns.useHost(this, host);
        Healer.log(this, "dns: switched to " + host);
        refreshDns();
        // Strict mode with an unreachable provider means no DNS at all.
        // Never leave the TV in that state: roll back if the test fails.
        runDnsTest(() -> {
            PrivateDns.restore(this, prevMode, prevHost);
            Healer.log(this, "dns: " + host + " unreachable, rolled back");
        });
    }

    private void runDnsTest(Runnable onFail) {
        if (dnsBusy) return;
        dnsBusy = true;
        dnsResult.setText("Testing…");
        new Thread(() -> {
            PrivateDns.TestResult r = PrivateDns.test(this);
            handler.post(() -> {
                dnsBusy = false;
                if (!r.ok && onFail != null) {
                    onFail.run();
                    dnsResult.setText(r.text + "\nSwitched back to the previous setting.");
                } else {
                    dnsResult.setText(r.text);
                }
                refreshDns();
            });
        }).start();
    }

    // ---- refresh ----------------------------------------------------------

    private boolean radioFixOn() {
        return WatchdogService.prefs(this).getBoolean(WatchdogService.KEY_FIX_RADIO_OFF, true);
    }

    private void refreshDns() {
        if (dnsSegments == null) return;
        boolean writable = PrivateDns.canWrite(this);
        String host = PrivateDns.host(this);
        int selected = host == null ? 0
                : PrivateDns.ADGUARD.equals(host) ? 1
                : PrivateDns.ADGUARD_FAMILY.equals(host) ? 2 : -1;
        for (int i = 0; i < dnsSegments.length; i++) {
            TextView s = dnsSegments[i];
            boolean on = i == selected;
            s.setBackground(focusBg(on ? ACCENT : CHIP, dp(10)));
            s.setTextColor(on ? Color.WHITE : TEXT);
            s.setTypeface(on ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
            s.setEnabled(writable);
            s.setAlpha(writable ? 1f : 0.45f);
        }
        dnsSetup.setVisibility(writable ? View.GONE : View.VISIBLE);

        if (host == null) {
            dnsStatus.setText("Using the router's DNS");
            dnsStatus.setTextColor(MUTED);
        } else if (host.equals(PrivateDns.activeServer(this))) {
            dnsStatus.setText("●  Connected to " + host);
            dnsStatus.setTextColor(GREEN);
        } else {
            dnsStatus.setText("●  Connecting to " + host + "…");
            dnsStatus.setTextColor(AMBER);
        }
    }

    private void refresh() {
        boolean enabled = WatchdogService.isEnabled(this);
        boolean radioFix = radioFixOn();
        setPill(watchdogValue, enabled);
        setPill(autoOnValue, radioFix);
        refreshDns();

        if (!refreshing.compareAndSet(false, true)) return;
        new Thread(() -> {
            try {
                int state = Healer.diagnose(this);
                String ssid = Healer.ssid(this);
                // SSID needs location permission; fall back to band + link speed.
                String link = linkInfo();
                String name = "connected".equals(ssid) ? link : ssid + "  ·  " + link;
                int rssi = Healer.rssi(this);
                long last = WatchdogService.prefs(this).getLong(WatchdogService.KEY_LAST_HEAL, 0);
                int count = WatchdogService.prefs(this).getInt(WatchdogService.KEY_HEAL_COUNT, 0);
                Boolean canControl = Healer.canControlRadio(this);
                boolean playing = Healer.mediaPlaying(this);
                if (canControl != null && !probeLogged) {
                    probeLogged = true;
                    Healer.log(this, "capability probe: radio control "
                            + (canControl ? "ALLOWED" : "REFUSED"));
                }
                String log = newestFirst(Healer.tail(Healer.readLog(this), 40));

                String lastText = last == 0 ? "never"
                        : new SimpleDateFormat("MMM d, HH:mm", Locale.US).format(new Date(last));
                String body = niceState(state)
                        + "\n" + (state == Healer.STATE_WIFI_OFF ? "-" : name)
                        + "\n" + (rssi != 0 ? rssi + " dBm (" + signalWord(rssi) + ")" : "-")
                        + "\n" + (playing ? "playing" : "idle")
                        + "\n" + count + "  (last " + lastText + ")"
                        + "\n" + (canControl == null ? "unknown (Wi-Fi off)"
                        : canControl ? "allowed" : "refused, manual fix only");

                handler.post(() -> {
                    setChip(state, name);
                    statusBody.setText(body);
                    logView.setText(TextUtils.isEmpty(log) ? "(nothing yet)" : log);
                });
            } finally {
                refreshing.set(false);
            }
        }).start();
    }

    private void setChip(int state, String name) {
        int color;
        String label;
        switch (state) {
            case Healer.STATE_OK:
                color = GREEN;
                label = "Online  ·  " + name;
                break;
            case Healer.STATE_NO_INTERNET:
                color = AMBER;
                label = "No internet  ·  " + name;
                break;
            case Healer.STATE_DISCONNECTED:
                color = AMBER;
                label = "Not connected";
                break;
            default:
                color = RED;
                label = "Wi-Fi off";
        }
        chipDot.setTextColor(color);
        chipText.setText(label);
    }

    private static String niceState(int state) {
        switch (state) {
            case Healer.STATE_OK:
                return "online";
            case Healer.STATE_NO_INTERNET:
                return "connected, no internet";
            case Healer.STATE_DISCONNECTED:
                return "not connected";
            default:
                return "Wi-Fi off";
        }
    }

    private String linkInfo() {
        try {
            android.net.wifi.WifiInfo i = ((android.net.wifi.WifiManager) getApplicationContext()
                    .getSystemService(WIFI_SERVICE)).getConnectionInfo();
            int f = i == null ? 0 : i.getFrequency();
            if (f <= 0) return "connected";
            String band = f >= 5900 ? "6 GHz" : f >= 4900 ? "5 GHz" : "2.4 GHz";
            int mbps = i.getLinkSpeed();
            return mbps > 0 ? band + ", " + mbps + " Mbps" : band;
        } catch (Throwable t) {
            return "connected";
        }
    }

    private static String newestFirst(String log) {
        if (TextUtils.isEmpty(log)) return log;
        String[] lines = log.trim().split("\n");
        StringBuilder sb = new StringBuilder();
        for (int i = lines.length - 1; i >= 0; i--) {
            sb.append(lines[i]).append('\n');
        }
        return sb.toString().trim();
    }

    private static String signalWord(int rssi) {
        if (rssi >= -55) return "excellent";
        if (rssi >= -67) return "good";
        if (rssi >= -75) return "fair";
        return "weak";
    }

    // ---- ui building blocks -----------------------------------------------

    private LinearLayout card() {
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setBackground(rounded(CARD, 0, dp(16)));
        c.setPadding(dp(22), dp(16), dp(22), dp(16));
        return c;
    }

    private View cardTitle(String title, String subtitle) {
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.VERTICAL);
        TextView t = text(title, 18, TEXT);
        t.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        l.addView(t);
        TextView s = text(subtitle, 13, MUTED);
        s.setPadding(0, dp(2), 0, 0);
        l.addView(s);
        return l;
    }

    /** Returns {row, valuePill}. */
    private View[] toggleRow(String title, String desc, View.OnClickListener l) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setFocusable(true);
        row.setClickable(true);
        row.setOnClickListener(l);
        row.setBackground(focusBg(Color.TRANSPARENT, dp(12)));
        row.setPadding(dp(14), dp(8), dp(14), dp(8));

        LinearLayout texts = new LinearLayout(this);
        texts.setOrientation(LinearLayout.VERTICAL);
        texts.addView(text(title, 16, TEXT));
        texts.addView(text(desc, 12, MUTED));
        row.addView(texts, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView pill = text("", 13, Color.WHITE);
        pill.setGravity(Gravity.CENTER);
        pill.setMinWidth(dp(56));
        pill.setPadding(dp(12), dp(5), dp(12), dp(5));
        pill.setTypeface(Typeface.DEFAULT_BOLD);
        row.addView(pill);
        return new View[]{row, pill};
    }

    private void setPill(TextView pill, boolean on) {
        pill.setText(on ? "ON" : "OFF");
        pill.setTextColor(on ? Color.parseColor("#0E1116") : MUTED);
        pill.setBackground(rounded(on ? GREEN : CHIP, 0, dp(14)));
    }

    private TextView chipButton(String label, View.OnClickListener l) {
        TextView b = text(label, 14, TEXT);
        b.setGravity(Gravity.CENTER);
        b.setPadding(dp(18), dp(10), dp(18), dp(10));
        b.setFocusable(true);
        b.setClickable(true);
        b.setOnClickListener(l);
        b.setBackground(focusBg(CHIP, dp(10)));
        return b;
    }

    private TextView text(String s, int sp, int color) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        t.setTextColor(color);
        return t;
    }

    /** Background that gets a lighter fill and a white ring when focused. */
    private StateListDrawable focusBg(int fill, int radius) {
        StateListDrawable s = new StateListDrawable();
        int focusedFill = fill == Color.TRANSPARENT ? CARD_FOCUS : fill;
        s.addState(new int[]{android.R.attr.state_focused},
                rounded(focusedFill, FOCUS_RING, radius));
        s.addState(new int[]{}, rounded(fill, 0, radius));
        return s;
    }

    private GradientDrawable rounded(int fill, int stroke, int radius) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(fill);
        g.setCornerRadius(radius);
        if (stroke != 0) g.setStroke(dp(2), stroke);
        return g;
    }

    private LinearLayout.LayoutParams topMargin(int px) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = px;
        return lp;
    }

    private LinearLayout.LayoutParams leftMargin(int px) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.leftMargin = px;
        return lp;
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }
}
