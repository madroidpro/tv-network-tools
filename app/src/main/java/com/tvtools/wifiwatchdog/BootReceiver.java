package com.tvtools.wifiwatchdog;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/** Brings the watchdog back after a reboot or an app update. */
public class BootReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context context, Intent intent) {
        String action = intent == null ? "null" : intent.getAction();
        Healer.log(context, "boot/update broadcast: " + action);
        if (WatchdogService.isEnabled(context)) {
            WatchdogService.start(context);
        }
        AlarmReceiver.schedule(context);
    }
}
