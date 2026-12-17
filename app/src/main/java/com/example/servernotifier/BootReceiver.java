package com.example.servernotifier;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.util.Log;

/** Restores the listener after a reboot or an app update, if the user enabled it. */
public final class BootReceiver extends BroadcastReceiver {
    private static final String TAG = "BootReceiver";

    @Override
    public void onReceive(Context context, Intent intent) {
        if (intent == null) {
            return;
        }
        String action = intent.getAction();
        if (!Intent.ACTION_BOOT_COMPLETED.equals(action)
                && !Intent.ACTION_MY_PACKAGE_REPLACED.equals(action)) {
            return;
        }

        ConfigStore config = new ConfigStore(context);
        if (!config.isConfigured() || !config.isEnabled()) {
            return;
        }

        try {
            context.startForegroundService(
                    new Intent(context, NotifierService.class)
                            .setAction(NotifierService.ACTION_START));
        } catch (RuntimeException e) {
            Log.w(TAG, "Could not start the notifier service", e);
        }
    }
}
