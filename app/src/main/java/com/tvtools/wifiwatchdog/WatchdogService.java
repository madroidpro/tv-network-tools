package com.tvtools.wifiwatchdog;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Build;
import android.os.IBinder;
import android.os.PowerManager;
import android.os.SystemClock;

/**
 * Long-running foreground service that watches connectivity and repairs it.
 *
 * Runs entirely on the TV. Nothing here needs a computer attached; BootReceiver
 * restarts it after a power cycle and AlarmReceiver revives it if it is killed.
 */
public class WatchdogService extends Service {

    public static final String PREFS = "watchdog";
    public static final String KEY_ENABLED = "enabled";
    public static final String KEY_FIX_RADIO_OFF = "fix_radio_off";
    public static final String KEY_LAST_HEAL = "last_heal";
    public static final String KEY_HEAL_COUNT = "heal_count";

    public static final String ACTION_HEAL_NOW = "com.tvtools.wifiwatchdog.HEAL_NOW";

    private static final String CHANNEL = "watchdog";
    private static final int NOTIF_ID = 42;

    /** How often to look at the network. */
    private static final long CHECK_INTERVAL_MS = 60_000L;
    /**
     * Consecutive bad checks before repairing. Five minutes of confirmed failure
     * is deliberately conservative: a needless radio toggle would interrupt
     * whatever is streaming, whereas the dropout bug leaves Wi-Fi dead
     * indefinitely, so waiting a few extra minutes costs nothing.
     */
    private static final int STRIKES_BEFORE_HEAL = 5;
    /** Minimum gap between repair cycles, to avoid thrashing the radio. */
    private static final long HEAL_COOLDOWN_MS = 10 * 60_000L;

    /**
     * Fast path for a switched-off radio. "Wi-Fi off" is unambiguous and turning
     * it back on cannot interrupt anything, so it needs neither the 5-strike
     * wait, the cooldown nor the media veto. Two checks 20 s apart (repair within
     * 20-80 s of the drop) still give the framework's own driver-restart a chance
     * to finish first; Android 9 gives up and leaves Wi-Fi off after 2 such
     * restarts per hour.
     */
    private static final long RADIO_OFF_CHECK_MS = 20_000L;
    private static final int RADIO_OFF_STRIKES = 2;

    private volatile boolean running;
    private Thread worker;
    private PowerManager.WakeLock wakeLock;
    private int strikes;
    private int radioOffStrikes;
    private long lastHealAt;

    public static void start(Context c) {
        Intent i = new Intent(c, WatchdogService.class);
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                c.startForegroundService(i);
            } else {
                c.startService(i);
            }
        } catch (Throwable t) {
            Healer.log(c, "service start failed: " + t);
        }
    }

    public static boolean isEnabled(Context c) {
        return prefs(c).getBoolean(KEY_ENABLED, true);
    }

    public static SharedPreferences prefs(Context c) {
        return c.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    @Override
    public void onCreate() {
        super.onCreate();
        startForeground(NOTIF_ID, buildNotification("Watching Wi-Fi"));
        PowerManager pm = (PowerManager) getSystemService(Context.POWER_SERVICE);
        if (pm != null) {
            wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "watchdog:loop");
            wakeLock.setReferenceCounted(false);
        }
        AlarmReceiver.schedule(this);
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        // Always make sure the monitoring loop is alive, even when this start was
        // only a one-off repair request. Returning early here used to leave the
        // service running with no loop if ACTION_HEAL_NOW happened to be the
        // first intent delivered.
        if (!running) {
            running = true;
            worker = new Thread(this::loop, "watchdog-loop");
            worker.setDaemon(true);
            worker.start();
            Healer.log(this, "watchdog service started");
        }
        if (intent != null && ACTION_HEAL_NOW.equals(intent.getAction())) {
            runHealInBackground(true);
        }
        return START_STICKY;
    }

    private void loop() {
        while (running) {
            try {
                if (isEnabled(this)) {
                    check();
                }
            } catch (Throwable t) {
                Healer.log(this, "loop error: " + t);
            }
            Healer.sleep(radioOffStrikes > 0 ? RADIO_OFF_CHECK_MS : CHECK_INTERVAL_MS);
        }
    }

    private void check() {
        int state = Healer.diagnose(this, true);

        if (state == Healer.STATE_OK) {
            if (strikes > 0) {
                Healer.log(this, "recovered on its own after " + strikes + " bad check(s)");
            }
            strikes = 0;
            radioOffStrikes = 0;
            updateNotification("Wi-Fi OK - " + Healer.ssid(this));
            return;
        }

        // Respect the user's choice to leave Wi-Fi switched off.
        if (state == Healer.STATE_WIFI_OFF
                && !prefs(this).getBoolean(KEY_FIX_RADIO_OFF, true)) {
            radioOffStrikes = 0;
            updateNotification("Wi-Fi off (auto-fix disabled)");
            return;
        }

        if (state == Healer.STATE_WIFI_OFF) {
            radioOffStrikes++;
            Healer.log(this, "radio off " + radioOffStrikes + "/" + RADIO_OFF_STRIKES);
            if (radioOffStrikes < RADIO_OFF_STRIKES) {
                updateNotification("Wi-Fi off (" + radioOffStrikes + "/" + RADIO_OFF_STRIKES + ")");
                return;
            }
            radioOffStrikes = 0;
            boolean ok = Healer.enableWifi(this);
            Healer.log(this, "--- fast repair --- radio was off; enable accepted=" + ok);
            if (ok) {
                strikes = 0;
                SharedPreferences.Editor e = prefs(this).edit();
                e.putLong(KEY_LAST_HEAL, System.currentTimeMillis());
                e.putInt(KEY_HEAL_COUNT, prefs(this).getInt(KEY_HEAL_COUNT, 0) + 1);
                e.apply();
                updateNotification("Wi-Fi switched back on");
                return;
            }
            // Radio control refused: fall through to the normal strike path.
        } else {
            radioOffStrikes = 0;
        }

        strikes++;
        updateNotification(Healer.stateName(state) + " (" + strikes + "/" + STRIKES_BEFORE_HEAL + ")");
        Healer.log(this, "bad check " + strikes + "/" + STRIKES_BEFORE_HEAL
                + " state=" + Healer.stateName(state));

        if (strikes < STRIKES_BEFORE_HEAL) {
            return;
        }

        long since = SystemClock.elapsedRealtime() - lastHealAt;
        if (lastHealAt != 0 && since < HEAL_COOLDOWN_MS) {
            Healer.log(this, "in cooldown, " + ((HEAL_COOLDOWN_MS - since) / 1000) + "s left");
            return;
        }

        // Never interrupt active playback: if audio is flowing, the network is
        // working and our verdict is wrong. A real dropout stops playback within
        // seconds, after which this guard clears and the repair runs.
        if (Healer.mediaPlaying(this)) {
            Healer.log(this, "repair deferred: media is playing, so the network is alive");
            updateNotification("Deferred - media playing");
            strikes = 0;
            return;
        }

        runHeal(false);
    }

    private void runHealInBackground(boolean manual) {
        Thread t = new Thread(() -> runHeal(manual), "watchdog-heal");
        t.setDaemon(true);
        t.start();
    }

    private synchronized void runHeal(boolean manual) {
        lastHealAt = SystemClock.elapsedRealtime();
        strikes = 0;
        updateNotification("Repairing Wi-Fi...");
        if (wakeLock != null && !wakeLock.isHeld()) {
            wakeLock.acquire(5 * 60_000L);
        }
        try {
            Healer.log(this, manual ? "--- manual repair requested ---" : "--- automatic repair ---");
            boolean ok = Healer.heal(this, 3);
            SharedPreferences.Editor e = prefs(this).edit();
            e.putLong(KEY_LAST_HEAL, System.currentTimeMillis());
            e.putInt(KEY_HEAL_COUNT, prefs(this).getInt(KEY_HEAL_COUNT, 0) + 1);
            e.apply();
            updateNotification(ok ? "Repaired - " + Healer.ssid(this) : "Repair failed");
        } finally {
            if (wakeLock != null && wakeLock.isHeld()) {
                wakeLock.release();
            }
        }
    }

    private Notification buildNotification(String text) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationManager nm = getSystemService(NotificationManager.class);
            if (nm != null && nm.getNotificationChannel(CHANNEL) == null) {
                NotificationChannel ch = new NotificationChannel(
                        CHANNEL, "Wi-Fi watchdog", NotificationManager.IMPORTANCE_MIN);
                ch.setShowBadge(false);
                nm.createNotificationChannel(ch);
            }
            return new Notification.Builder(this, CHANNEL)
                    .setContentTitle("Wi-Fi watchdog")
                    .setContentText(text)
                    .setSmallIcon(android.R.drawable.stat_sys_data_bluetooth)
                    .setOngoing(true)
                    .build();
        }
        return new Notification.Builder(this)
                .setContentTitle("Wi-Fi watchdog")
                .setContentText(text)
                .setSmallIcon(android.R.drawable.stat_sys_data_bluetooth)
                .setOngoing(true)
                .build();
    }

    private void updateNotification(String text) {
        try {
            NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            if (nm != null) {
                nm.notify(NOTIF_ID, buildNotification(text));
            }
        } catch (Throwable ignored) {
        }
    }

    @Override
    public void onDestroy() {
        running = false;
        if (worker != null) {
            worker.interrupt();
        }
        if (wakeLock != null && wakeLock.isHeld()) {
            wakeLock.release();
        }
        Healer.log(this, "watchdog service stopped");
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
