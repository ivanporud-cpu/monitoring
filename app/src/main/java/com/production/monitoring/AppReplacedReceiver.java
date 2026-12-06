package com.production.monitoring;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/**
 * Автоматически перезапускает приложение сразу после завершения установки обновления APK
 * (особенно важно для Android TV после тихого обновления по команде из админки).
 */
public class AppReplacedReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context context, Intent intent) {
        if (context == null || intent == null) return;
        if (!Intent.ACTION_MY_PACKAGE_REPLACED.equals(intent.getAction())) return;
        try {
            Intent launch = new Intent(context, MainActivity.class);
            launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK
                    | Intent.FLAG_ACTIVITY_CLEAR_TOP
                    | Intent.FLAG_ACTIVITY_SINGLE_TOP);
            context.startActivity(launch);
        } catch (Exception ignored) {
        }
    }
}
