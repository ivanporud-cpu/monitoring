package com.production.monitoring;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Build;
import android.util.Log;

import java.io.PrintWriter;
import java.io.StringWriter;

/**
 * Автономный сторожевой механизм запуска (40 секунд) и защиты от циклических падений.
 * Работает на SharedPreferences.commit() до инициализации WebView и тяжёлых TV-вью.
 */
public final class StartupWatchdog {

    public static final long WATCHDOG_TIMEOUT_MS = 40_000L;

    private static final String PREFS_WD = "startup_watchdog_v1";
    private static final String KEY_CRASH_STREAK = "crash_streak";
    private static final String KEY_PENDING_BOOT = "pending_boot";
    private static final String KEY_BOOT_STARTED_MS = "boot_started_ms";
    private static final String KEY_LAST_FAILURE = "last_failure_reason";
    private static final String KEY_LAST_MODE = "last_mode";

    private static volatile boolean sBootHealthyThisProcess = false;
    private static volatile boolean sHandlerInstalled = false;

    private StartupWatchdog() {
    }

    public static void installUncaughtExceptionHandler(final Context appCtx) {
        if (sHandlerInstalled || appCtx == null) return;
        sHandlerInstalled = true;
        final Thread.UncaughtExceptionHandler prev = Thread.getDefaultUncaughtExceptionHandler();
        Thread.setDefaultUncaughtExceptionHandler((t, e) -> {
            try {
                if (!sBootHealthyThisProcess) {
                    StringWriter sw = new StringWriter();
                    e.printStackTrace(new PrintWriter(sw));
                    String trace = sw.toString();
                    if (trace.length() > 600) trace = trace.substring(0, 600) + "...";
                    SharedPreferences sp = appCtx.getSharedPreferences(PREFS_WD, Context.MODE_PRIVATE);
                    int streak = sp.getInt(KEY_CRASH_STREAK, 0) + 1;
                    sp.edit()
                            .putInt(KEY_CRASH_STREAK, streak)
                            .putBoolean(KEY_PENDING_BOOT, false)
                            .putString(KEY_LAST_FAILURE, "Сбой (" + e.getClass().getSimpleName() + "): "
                                    + (e.getMessage() != null ? e.getMessage() : "") + "\n" + trace)
                            .commit();
                }
            } catch (Throwable ignored) {
            }
            if (prev != null) {
                prev.uncaughtException(t, e);
            }
        });
    }

    /**
     * Вызывается в самом начале MainActivity.onCreate ДО создания WebView / TV UI.
     * Если зафиксировано >= 2 неудачных запусков подряд (краш или зависание), сразу переводит в RecoveryActivity.
     */
    public static boolean shouldEnterRecoveryBeforeUi(Context ctx) {
        if (ctx == null) return false;
        SharedPreferences sp = ctx.getSharedPreferences(PREFS_WD, Context.MODE_PRIVATE);
        int streak = sp.getInt(KEY_CRASH_STREAK, 0);
        boolean wasPending = sp.getBoolean(KEY_PENDING_BOOT, false);
        long startedMs = sp.getLong(KEY_BOOT_STARTED_MS, 0L);

        if (wasPending) {
            long age = System.currentTimeMillis() - startedMs;
            if (startedMs > 0 && age < 180_000L) {
                streak += 1;
                String prevReason = sp.getString(KEY_LAST_FAILURE, "");
                String mode = sp.getString(KEY_LAST_MODE, "");
                if (prevReason == null || prevReason.trim().isEmpty()) {
                    prevReason = "Предыдущий запуск оборвался до завершения загрузки (" + mode + ")";
                }
                sp.edit()
                        .putInt(KEY_CRASH_STREAK, streak)
                        .putBoolean(KEY_PENDING_BOOT, false)
                        .putString(KEY_LAST_FAILURE, prevReason)
                        .commit();
            } else {
                sp.edit().putBoolean(KEY_PENDING_BOOT, false).commit();
            }
        }
        return streak >= 2;
    }

    public static void markBootAttemptStarted(Context ctx, String mode) {
        if (ctx == null) return;
        sBootHealthyThisProcess = false;
        SharedPreferences sp = ctx.getSharedPreferences(PREFS_WD, Context.MODE_PRIVATE);
        sp.edit()
                .putBoolean(KEY_PENDING_BOOT, true)
                .putLong(KEY_BOOT_STARTED_MS, System.currentTimeMillis())
                .putString(KEY_LAST_MODE, mode != null ? mode : "")
                .commit();
    }

    public static void markBootHealthy(Context ctx) {
        if (ctx == null) return;
        sBootHealthyThisProcess = true;
        SharedPreferences sp = ctx.getSharedPreferences(PREFS_WD, Context.MODE_PRIVATE);
        sp.edit()
                .putInt(KEY_CRASH_STREAK, 0)
                .putBoolean(KEY_PENDING_BOOT, false)
                .apply();
    }

    public static void clearPendingOnCleanExit(Context ctx) {
        if (ctx == null) return;
        SharedPreferences sp = ctx.getSharedPreferences(PREFS_WD, Context.MODE_PRIVATE);
        if (sp.getBoolean(KEY_PENDING_BOOT, false)) {
            sp.edit().putBoolean(KEY_PENDING_BOOT, false).commit();
        }
    }

    public static void triggerTimeoutRecovery(Activity act, String reason) {
        if (act == null || act.isFinishing() || act.isDestroyed()) return;
        try {
            SharedPreferences sp = act.getSharedPreferences(PREFS_WD, Context.MODE_PRIVATE);
            int nextStreak = Math.max(2, sp.getInt(KEY_CRASH_STREAK, 0) + 1);
            sp.edit()
                    .putInt(KEY_CRASH_STREAK, nextStreak)
                    .putBoolean(KEY_PENDING_BOOT, false)
                    .putString(KEY_LAST_FAILURE, reason != null ? reason : "Превышен 40-секундный лимит запуска")
                    .commit();
            Intent i = new Intent(act, RecoveryActivity.class);
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
            act.startActivity(i);
            act.finish();
        } catch (Throwable t) {
            Log.e("StartupWatchdog", "Failed to launch recovery", t);
        }
    }

    public static void reset(Context ctx) {
        if (ctx == null) return;
        sBootHealthyThisProcess = false;
        SharedPreferences sp = ctx.getSharedPreferences(PREFS_WD, Context.MODE_PRIVATE);
        sp.edit()
                .putInt(KEY_CRASH_STREAK, 0)
                .putBoolean(KEY_PENDING_BOOT, false)
                .putString(KEY_LAST_FAILURE, "")
                .commit();
    }

    public static String getLastFailureReason(Context ctx) {
        if (ctx == null) return "";
        return ctx.getSharedPreferences(PREFS_WD, Context.MODE_PRIVATE).getString(KEY_LAST_FAILURE, "");
    }

    public static int getCrashStreak(Context ctx) {
        if (ctx == null) return 0;
        return ctx.getSharedPreferences(PREFS_WD, Context.MODE_PRIVATE).getInt(KEY_CRASH_STREAK, 0);
    }

    public static boolean isTvHardware(Context ctx) {
        return Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP && NewDayWorker.isAndroidTvContext(ctx);
    }
}
