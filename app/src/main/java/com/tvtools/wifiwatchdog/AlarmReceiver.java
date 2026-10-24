package com.tvtools.wifiwatchdog;

import android.app.AlarmManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.os.SystemClock;

/**
 * Safety net. Android can kill a long-running service; this repeating alarm
 * simply starts it again, so the watchdog cannot quietly disappear.
 */
public class AlarmReceiver extends BroadcastReceiver {

    private static final long INTERVAL_MS = 15 * 60_000L;
    private static final int REQUEST = 7;

    public static void schedule(Context context) {
        AlarmManager am = (AlarmManager) context.getSystemService(Context.ALARM_SERVICE);
        if (am == null) {
            return;
        }
        int flags = PendingIntent.FLAG_UPDATE_CURRENT;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            flags |= PendingIntent.FLAG_IMMUTABLE;
        }
        PendingIntent pi = PendingIntent.getBroadcast(
                context.getApplicationContext(), REQUEST,
                new Intent(context.getApplicationContext(), AlarmReceiver.class), flags);
        am.setInexactRepeating(
                AlarmManager.ELAPSED_REALTIME_WAKEUP,
                SystemClock.elapsedRealtime() + INTERVAL_MS,
                INTERVAL_MS,
                pi);
    }

    @Override
    public void onReceive(Context context, Intent intent) {
        if (WatchdogService.isEnabled(context)) {
            WatchdogService.start(context);
        }
    }
}
