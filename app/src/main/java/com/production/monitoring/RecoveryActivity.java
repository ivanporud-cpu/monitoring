package com.production.monitoring;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.StateListDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.view.Gravity;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.util.Locale;

/**
 * Облегчённый нативный экран восстановления (без WebView).
 * Открывается Watchdog'ом при циклическом сбое/таймауте 40 сек: позволяет перезапустить
 * приложение, переключить режим (Нативный ↔ WebView), очистить кэш или выбрать сборку на GitHub.
 */
public class RecoveryActivity extends Activity {

    private static final String APK_RECOVERY_FILENAME = "recovery_github_apk.apk";

    private SharedPreferences prefs;
    private TextView statusView;
    private LinearLayout versionsContainer;
    private volatile boolean busy = false;
    private volatile File pendingInstallApk = null;
    private volatile String pendingInstallTag = null;
    private volatile boolean waitingInstallPermission = false;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        prefs = getSharedPreferences(MainActivity.PREFS_NAME, MODE_PRIVATE);

        boolean isTv = NewDayWorker.isAndroidTvContext(this);
        boolean forceWv = prefs.getBoolean(MainActivity.KEY_TV_FORCE_WEBVIEW, false);
        int curVc = AppUpdater.getPackageVersionCode(this);
        String clientId = DeviceIdentity.getOrCreateStableClientId(this, prefs);
        String reason = StartupWatchdog.getLastFailureReason(this);

        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(Color.parseColor("#0F172A"));
        scroll.setFillViewport(true);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        int pad = dp(isTv ? 28 : 18);
        root.setPadding(pad, pad, pad, pad);
        scroll.addView(root, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        TextView title = new TextView(this);
        title.setText("🛡 МСК-Технологии — Режим восстановления");
        title.setTextColor(Color.parseColor("#F8FAFC"));
        title.setTextSize(isTv ? 24f : 20f);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        root.addView(title);

        TextView meta = new TextView(this);
        String modeLabel = (isTv ? "Android TV" : "Смартфон")
                + (forceWv ? " (WebView)" : " (Нативный режим)");
        meta.setText("Сборка #" + curVc + "  •  ID: " + clientId + "\nРежим: " + modeLabel);
        meta.setTextColor(Color.parseColor("#94A3B8"));
        meta.setTextSize(13f);
        meta.setPadding(0, dp(6), 0, dp(10));
        root.addView(meta);

        if (reason != null && !reason.trim().isEmpty()) {
            TextView diagBox = new TextView(this);
            diagBox.setText("Причина остановки:\n" + reason.trim());
            diagBox.setTextColor(Color.parseColor("#FCA5A5"));
            diagBox.setTextSize(12.5f);
            diagBox.setPadding(dp(12), dp(10), dp(12), dp(10));
            GradientDrawable diagBg = new GradientDrawable();
            diagBg.setColor(Color.parseColor("#3F1D2B"));
            diagBg.setCornerRadius(dp(10));
            diagBg.setStroke(dp(1), Color.parseColor("#7F1D1D"));
            diagBox.setBackground(diagBg);
            LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            dlp.bottomMargin = dp(12);
            root.addView(diagBox, dlp);
        }

        statusView = new TextView(this);
        statusView.setText("Готов к действию. Можно перезапустить приложение, сменить режим (Нативный/WebView) или выбрать сборку на GitHub.");
        statusView.setTextColor(Color.parseColor("#E2E8F0"));
        statusView.setTextSize(13.5f);
        statusView.setPadding(dp(12), dp(10), dp(12), dp(10));
        GradientDrawable stBg = new GradientDrawable();
        stBg.setColor(Color.parseColor("#1E293B"));
        stBg.setCornerRadius(dp(10));
        statusView.setBackground(stBg);
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        slp.bottomMargin = dp(14);
        root.addView(statusView, slp);

        Button retryBtn = createActionButton("🔄 Запустить основное приложение", "#E07A22", "#FFFFFF");
        retryBtn.setOnClickListener(v -> {
            StartupWatchdog.reset(this);
            Intent i = new Intent(this, MainActivity.class);
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK);
            startActivity(i);
            finish();
        });
        root.addView(retryBtn);
        retryBtn.requestFocus();

        Button swBtn = createActionButton(
                forceWv ? "📱 Переключить на Нативный экран и запустить"
                        : "🌐 Переключить на WebView-режим и запустить",
                "#2563EB", "#FFFFFF");
        swBtn.setOnClickListener(v -> {
            boolean nowForceWv = !prefs.getBoolean(MainActivity.KEY_TV_FORCE_WEBVIEW, false);
            prefs.edit().putBoolean(MainActivity.KEY_TV_FORCE_WEBVIEW, nowForceWv).apply();
            StartupWatchdog.reset(this);
            Intent i = new Intent(this, MainActivity.class);
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK);
            startActivity(i);
            finish();
        });
        root.addView(swBtn);

        Button cacheBtn = createActionButton("🧹 Очистить кэш интерфейса (сохраняя сервер и токен)", "#334155", "#F8FAFC");
        cacheBtn.setOnClickListener(v -> clearSafeCache());
        root.addView(cacheBtn);

        Button fetchBtn = createActionButton("📦 Загрузить список релизов с GitHub (до 6)", "#0F766E", "#FFFFFF");
        fetchBtn.setOnClickListener(v -> loadGitHubReleasesAsync());
        root.addView(fetchBtn);

        TextView listHeader = new TextView(this);
        listHeader.setText("Релизы приложения на GitHub (обновление или откат):");
        listHeader.setTextColor(Color.parseColor("#CBD5E1"));
        listHeader.setTextSize(14f);
        listHeader.setTypeface(Typeface.DEFAULT_BOLD);
        listHeader.setPadding(0, dp(10), 0, dp(8));
        root.addView(listHeader);

        versionsContainer = new LinearLayout(this);
        versionsContainer.setOrientation(LinearLayout.VERTICAL);
        root.addView(versionsContainer, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        setContentView(scroll);
        loadGitHubReleasesAsync();
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (waitingInstallPermission) {
            waitingInstallPermission = false;
            File f = pendingInstallApk;
            String tag = pendingInstallTag;
            if (f != null && f.exists() && AppUpdater.canInstallPackages(this)) {
                pendingInstallApk = null;
                pendingInstallTag = null;
                AppUpdater.launchApkInstallOrDowngrade(this, f, tag);
            }
        }
    }

    private void clearSafeCache() {
        try {
            deleteDirContents(getCacheDir());
            deleteDirContents(getExternalCacheDir());
            File webDir = getDir("webview", Context.MODE_PRIVATE);
            if (webDir != null && webDir.exists()) {
                deleteDirContents(new File(webDir, "Cache"));
                deleteDirContents(new File(webDir, "Code Cache"));
            }
            prefs.edit().remove(NewDayWorker.KEY_PENDING_DAYS).apply();
            statusView.setText("✅ Кэш очищен! Настройки сервера, токен Яндекс Диска и Client ID сохранены. Нажмите «Запустить основное приложение».");
            Toast.makeText(this, "Кэш безопасно очищен", Toast.LENGTH_SHORT).show();
        } catch (Exception e) {
            statusView.setText("⚠ Ошибка очистки кэша: " + e.getMessage());
        }
    }

    private void loadGitHubReleasesAsync() {
        if (busy) return;
        statusView.setText("⏳ Получение последних сборок с GitHub Releases...");
        new Thread(() -> {
            JSONArray hist = AppUpdater.fetchGitHubReleasesHistoryBlocking(6);
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                versionsContainer.removeAllViews();
                if (hist == null || hist.length() == 0) {
                    statusView.setText("⚠ Не удалось загрузить список релизов с GitHub.");
                    return;
                }
                int curVc = AppUpdater.getPackageVersionCode(this);
                statusView.setText("✅ Получено релизов с GitHub: " + hist.length() + ". Выберите версию для установки или отката.");
                for (int i = 0; i < hist.length(); i++) {
                    JSONObject item = hist.optJSONObject(i);
                    if (item == null) continue;
                    int vc = item.optInt("version_code", 0);
                    String tag = item.optString("tag", "#" + vc);
                    long sz = item.optLong("size", 0L);
                    String relLabel;
                    if (vc == curVc) relLabel = " [ТЕКУЩАЯ]";
                    else if (vc > 0 && vc < curVc) relLabel = " [ОТКАТ]";
                    else relLabel = " [ОБНОВЛЕНИЕ]";

                    String txt = String.format(
                            Locale.US,
                            "%s%s (сборка #%d) • %.1f МБ",
                            tag, relLabel, vc, sz / 1048576.0
                    );
                    Button b = createActionButton(txt, vc == curVc ? "#334155" : "#1D4ED8", "#FFFFFF");
                    b.setOnClickListener(v -> promptOrInstallItem(item));
                    versionsContainer.addView(b);
                }
            });
        }).start();
    }

    private void promptOrInstallItem(final JSONObject item) {
        if (busy || item == null) return;
        int targetVc = item.optInt("version_code", 0);
        int curVc = AppUpdater.getPackageVersionCode(this);
        String tag = item.optString("tag", "#" + targetVc);
        String notes = item.optString("changelog", "").trim();
        if (notes.isEmpty()) notes = "• Релиз на GitHub";
        String title = (targetVc > 0 && targetVc < curVc)
                ? ("Откат на версию " + tag)
                : ("Установка " + tag);
        new AlertDialog.Builder(this)
                .setTitle(title)
                .setMessage("Текущая сборка: #" + curVc + "\nВыбранная: " + tag + " (#" + targetVc + ")\n\n" + notes)
                .setPositiveButton("Скачать и установить", (d, w) -> startDownloadAndInstall(item))
                .setNegativeButton("Отмена", null)
                .show();
    }

    private void startDownloadAndInstall(final JSONObject item) {
        if (busy || item == null) return;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !AppUpdater.canInstallPackages(this)) {
            new AlertDialog.Builder(this)
                    .setTitle("Разрешение на установку")
                    .setMessage("Разрешите установку APK для этого приложения, чтобы продолжить.")
                    .setPositiveButton("Настройки", (d, w) -> {
                        waitingInstallPermission = true;
                        try {
                            startActivity(new Intent(
                                    Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                                    Uri.parse("package:" + getPackageName())));
                        } catch (Exception ignored) {
                        }
                    })
                    .setNegativeButton("Отмена", null)
                    .show();
            return;
        }

        busy = true;
        final String tag = item.optString("tag", "#" + item.optInt("version_code", 0));
        final String apkUrl = item.optString("apk_url", "");
        statusView.setText("⏳ Скачивание " + tag + " с GitHub...");

        new Thread(() -> {
            try {
                File updatesDir = new File(getCacheDir(), "apk_updates");
                if (!updatesDir.exists()) {
                    //noinspection ResultOfMethodCallIgnored
                    updatesDir.mkdirs();
                }
                File apkFile = new File(updatesDir, APK_RECOVERY_FILENAME);
                if (apkFile.exists()) {
                    //noinspection ResultOfMethodCallIgnored
                    apkFile.delete();
                }
                final long[] lastUi = {0L};
                boolean ok = AppUpdater.downloadHttpApkBlocking(
                        this,
                        apkUrl,
                        apkFile,
                        (dl, tot) -> {
                            long now = System.currentTimeMillis();
                            if (now - lastUi[0] < 220) return;
                            lastUi[0] = now;
                            runOnUiThread(() -> {
                                if (tot > 0) {
                                    int pct = (int) Math.min(100, (dl * 100L) / tot);
                                    statusView.setText(String.format(
                                            Locale.US, "⏳ Скачивание %s: %d%% (%.1f / %.1f МБ)",
                                            tag, pct, dl / 1048576.0, tot / 1048576.0));
                                } else {
                                    statusView.setText(String.format(
                                            Locale.US, "⏳ Скачивание %s: %.1f МБ...", tag, dl / 1048576.0));
                                }
                            });
                        }
                );
                runOnUiThread(() -> {
                    busy = false;
                    if (!ok || !apkFile.exists()) {
                        statusView.setText("❌ Ошибка загрузки APK с GitHub.");
                        return;
                    }
                    StartupWatchdog.reset(this);
                    statusView.setText("✅ APK загружен! Запуск системного установщика...");
                    if (!AppUpdater.canInstallPackages(this)) {
                        pendingInstallApk = apkFile;
                        pendingInstallTag = tag;
                        waitingInstallPermission = true;
                        try {
                            startActivity(new Intent(
                                    Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                                    Uri.parse("package:" + getPackageName())));
                        } catch (Exception ignored) {
                        }
                        return;
                    }
                    AppUpdater.launchApkInstallOrDowngrade(this, apkFile, tag);
                });
            } catch (Exception e) {
                runOnUiThread(() -> {
                    busy = false;
                    statusView.setText("❌ Ошибка: " + e.getMessage());
                });
            }
        }).start();
    }

    private Button createActionButton(String text, String normalHex, String textHex) {
        Button btn = new Button(this);
        btn.setText(text);
        btn.setAllCaps(false);
        btn.setTextColor(Color.parseColor(textHex));
        btn.setTextSize(14f);
        btn.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        btn.setPadding(dp(14), dp(12), dp(14), dp(12));
        btn.setFocusable(true);
        btn.setFocusableInTouchMode(false);

        GradientDrawable normal = new GradientDrawable();
        normal.setColor(Color.parseColor(normalHex));
        normal.setCornerRadius(dp(10));

        GradientDrawable focused = new GradientDrawable();
        focused.setColor(Color.parseColor(normalHex));
        focused.setCornerRadius(dp(10));
        focused.setStroke(dp(3), Color.parseColor("#F59E0B"));

        StateListDrawable sld = new StateListDrawable();
        sld.addState(new int[]{android.R.attr.state_focused}, focused);
        sld.addState(new int[]{android.R.attr.state_pressed}, focused);
        sld.addState(new int[]{}, normal);
        btn.setBackground(sld);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
            btn.setStateListAnimator(null);
        }

        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(10);
        btn.setLayoutParams(lp);
        return btn;
    }

    private static void deleteDirContents(File dir) {
        if (dir == null || !dir.exists() || !dir.isDirectory()) return;
        File[] children = dir.listFiles();
        if (children == null) return;
        for (File c : children) {
            if (c.isDirectory()) {
                deleteDirContents(c);
            }
            //noinspection ResultOfMethodCallIgnored
            c.delete();
        }
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }
}
