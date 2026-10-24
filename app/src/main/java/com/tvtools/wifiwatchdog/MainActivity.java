package com.tvtools.wifiwatchdog;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Color;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * On-TV control panel. Everything the user needs can be done here with the
 * remote: see the current state, turn the watchdog on or off, and force a
 * repair to prove it works.
 */
public class MainActivity extends Activity {

    private TextView status;
    private TextView logView;
    private Button btnEnabled;
    private Button btnRadioFix;
    private final Handler handler = new Handler(Looper.getMainLooper());

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Color.parseColor("#101214"));
        int pad = dp(28);
        root.setPadding(pad, pad, pad, pad);

        TextView title = new TextView(this);
        title.setText("Wi-Fi Watchdog");
        title.setTextColor(Color.WHITE);
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 26);
        root.addView(title);

        status = new TextView(this);
        status.setTextColor(Color.parseColor("#C8D0D8"));
        status.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        status.setPadding(0, dp(12), 0, dp(16));
        root.addView(status);

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);

        btnEnabled = addButton(row, "Watchdog", v -> {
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

        btnRadioFix = addButton(row, "Auto-on", v -> {
            boolean now = !WatchdogService.prefs(this)
                    .getBoolean(WatchdogService.KEY_FIX_RADIO_OFF, true);
            WatchdogService.prefs(this).edit()
                    .putBoolean(WatchdogService.KEY_FIX_RADIO_OFF, now).apply();
            refresh();
        });

        addButton(row, "Repair now", v -> {
            Toast.makeText(this, "Repairing Wi-Fi, this takes up to a minute...",
                    Toast.LENGTH_LONG).show();
            Intent i = new Intent(this, WatchdogService.class);
            i.setAction(WatchdogService.ACTION_HEAL_NOW);
            WatchdogService.start(this);
            startService(i);
            handler.postDelayed(this::refresh, 8000);
        });

        addButton(row, "Wi-Fi settings", v -> {
            try {
                startActivity(new Intent(Settings.ACTION_WIFI_SETTINGS));
            } catch (Throwable t) {
                Toast.makeText(this, "Could not open Wi-Fi settings",
                        Toast.LENGTH_SHORT).show();
            }
        });

        addButton(row, "Refresh", v -> refresh());

        root.addView(row);

        TextView logLabel = new TextView(this);
        logLabel.setText("Recent activity");
        logLabel.setTextColor(Color.parseColor("#7A8691"));
        logLabel.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        logLabel.setPadding(0, dp(20), 0, dp(6));
        root.addView(logLabel);

        logView = new TextView(this);
        logView.setTextColor(Color.parseColor("#9FB0BD"));
        logView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        logView.setTypeface(android.graphics.Typeface.MONOSPACE);

        ScrollView sv = new ScrollView(this);
        sv.addView(logView);
        sv.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        root.addView(sv);

        setContentView(root);

        if (WatchdogService.isEnabled(this)) {
            WatchdogService.start(this);
        }
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    private Button addButton(ViewGroup parent, String text, View.OnClickListener l) {
        Button b = new Button(this);
        b.setText(text);
        b.setAllCaps(false);
        b.setFocusable(true);
        b.setOnClickListener(l);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.rightMargin = dp(10);
        b.setLayoutParams(lp);
        b.setGravity(Gravity.CENTER);
        parent.addView(b);
        return b;
    }

    @Override
    protected void onResume() {
        super.onResume();
        refresh();
    }

    private void refresh() {
        new Thread(() -> {
            boolean enabled = WatchdogService.isEnabled(this);
            boolean radioFix = WatchdogService.prefs(this)
                    .getBoolean(WatchdogService.KEY_FIX_RADIO_OFF, true);
            int state = Healer.diagnose(this);
            String ssid = Healer.ssid(this);
            int rssi = Healer.rssi(this);
            long last = WatchdogService.prefs(this).getLong(WatchdogService.KEY_LAST_HEAL, 0);
            int count = WatchdogService.prefs(this).getInt(WatchdogService.KEY_HEAL_COUNT, 0);
            String log = Healer.tail(Healer.readLog(this), 40);
            Boolean canControl = Healer.canControlRadio(this);
            boolean playing = Healer.mediaPlaying(this);

            String lastText = last == 0 ? "never"
                    : new SimpleDateFormat("MMM d, HH:mm", Locale.US).format(new Date(last));

            StringBuilder sb = new StringBuilder();
            sb.append("Network    : ").append(Healer.stateName(state)).append('\n');
            sb.append("Wi-Fi      : ").append(ssid)
                    .append(rssi != 0 ? "  (" + rssi + " dBm)" : "").append('\n');
            sb.append("Watchdog   : ").append(enabled ? "ON - checking every minute" : "OFF").append('\n');
            sb.append("Radio auto-on: ").append(radioFix ? "ON" : "OFF").append('\n');
            sb.append("Media        : ").append(playing
                    ? "playing - repairs deferred" : "idle").append('\n');
            sb.append("Repairs    : ").append(count).append("   last: ").append(lastText).append('\n');
            sb.append("Radio control: ").append(canControl == null
                    ? "unknown (Wi-Fi is off)"
                    : (canControl ? "ALLOWED (auto-repair works)"
                                  : "REFUSED (manual fix only)"));
            if (canControl != null) {
                Healer.log(this, "capability probe: radio control "
                        + (canControl ? "ALLOWED" : "REFUSED"));
            }

            handler.post(() -> {
                status.setText(sb.toString());
                btnEnabled.setText(enabled ? "Watchdog: ON" : "Watchdog: OFF");
                btnRadioFix.setText(radioFix ? "Auto-on: ON" : "Auto-on: OFF");
                logView.setText(TextUtils.isEmpty(log) ? "(nothing yet)" : log);
            });
        }).start();
    }
}
