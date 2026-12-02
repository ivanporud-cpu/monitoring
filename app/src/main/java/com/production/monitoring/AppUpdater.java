package com.production.monitoring;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.net.Uri;
import android.os.Build;
import android.webkit.WebView;
import android.widget.Toast;

import androidx.core.content.FileProvider;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.Locale;

/**
 * Проверка обновлений через GitHub Releases, скачивание и установка APK.
 */
public class AppUpdater {

    private static final String GITHUB_LATEST_RELEASE_API =
            "https://api.github.com/repos/ivanporud-cpu/monitoring/releases/latest";

    private final Activity activity;
    private volatile String pendingUpdateApkUrl = "";
    private volatile String pendingUpdateTag = "";
    private volatile String pendingUpdateNotes = "";

    public AppUpdater(Activity activity) {
        this.activity = activity;
    }

    public int getCurrentVersionCode() {
        try {
            PackageInfo pi = activity.getPackageManager().getPackageInfo(activity.getPackageName(), 0);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                return (int) pi.getLongVersionCode();
            }
            return pi.versionCode;
        } catch (Exception e) {
            return 1;
        }
    }

    public String getCurrentVersionName() {
        try {
            PackageInfo pi = activity.getPackageManager().getPackageInfo(activity.getPackageName(), 0);
            if (pi.versionName != null && !pi.versionName.trim().isEmpty()) {
                return pi.versionName.trim();
            }
        } catch (Exception ignored) {
        }
        return "1." + getCurrentVersionCode();
    }

    public String getFormattedVersion() {
        return "v" + getCurrentVersionName() + " (сборка #" + getCurrentVersionCode() + ")";
    }

    public void checkForAppUpdate(final WebView webView, final boolean manual) {
        if (manual) {
            activity.runOnUiThread(() -> Toast.makeText(activity, "Проверка обновлений...", Toast.LENGTH_SHORT).show());
        }
        new Thread(() -> {
            HttpURLConnection conn = null;
            try {
                URL url = new URL(GITHUB_LATEST_RELEASE_API);
                conn = (HttpURLConnection) url.openConnection();
                conn.setRequestMethod("GET");
                conn.setConnectTimeout(6000);
                conn.setReadTimeout(6000);
                conn.setRequestProperty("Accept", "application/vnd.github+json");
                conn.setRequestProperty("User-Agent", "ProductionMonitoringApp");

                int code = conn.getResponseCode();
                if (code != 200) {
                    if (manual) {
                        activity.runOnUiThread(() -> Toast.makeText(activity,
                                "Не удалось проверить обновления (HTTP " + code + ")", Toast.LENGTH_LONG).show());
                    }
                    return;
                }

                StringBuilder sb = new StringBuilder();
                try (BufferedReader br = new BufferedReader(
                        new InputStreamReader(conn.getInputStream(), StandardCharsets.UTF_8))) {
                    String line;
                    while ((line = br.readLine()) != null) sb.append(line);
                }

                JSONObject json = new JSONObject(sb.toString());
                String tagName = json.optString("tag_name", "");
                int remoteBuild = parseBuildNumber(tagName);
                int localBuild = getCurrentVersionCode();

                if (remoteBuild <= localBuild) {
                    if (manual) {
                        final String curVer = getCurrentVersionName();
                        activity.runOnUiThread(() -> {
                            if (activity.isFinishing() || activity.isDestroyed()) return;
                            new AlertDialog.Builder(activity)
                                    .setTitle("Обновлений нет")
                                    .setMessage("У вас установлена актуальная версия приложения: v" + curVer + " (сборка #" + localBuild + ").")
                                    .setPositiveButton("ОК", null)
                                    .show();
                        });
                    }
                    return;
                }

                String apkUrl = null;
                JSONArray assets = json.optJSONArray("assets");
                if (assets != null) {
                    for (int i = 0; i < assets.length(); i++) {
                        JSONObject asset = assets.getJSONObject(i);
                        String name = asset.optString("name", "");
                        if (name.toLowerCase(Locale.US).endsWith(".apk")) {
                            apkUrl = asset.optString("browser_download_url", null);
                            break;
                        }
                    }
                }
                if (apkUrl == null || apkUrl.isEmpty()) {
                    if (manual) {
                        activity.runOnUiThread(() -> Toast.makeText(activity,
                                "В релизе " + tagName + " ещё нет APK-файла", Toast.LENGTH_LONG).show());
                    }
                    return;
                }

                String rawBody = json.optString("body", "").trim();
                if (rawBody.length() > 1600) {
                    rawBody = rawBody.substring(0, 1600) + "...";
                }
                final String finalChangelog = rawBody.isEmpty()
                        ? "• Улучшена стабильность работы и исправлены ошибки"
                        : rawBody;
                final String finalApkUrl = apkUrl;
                final String finalTag = tagName;
                pendingUpdateApkUrl = finalApkUrl;
                pendingUpdateTag = finalTag;
                pendingUpdateNotes = finalChangelog;

                activity.runOnUiThread(() -> {
                    if (activity.isFinishing() || activity.isDestroyed()) return;
                    if (webView != null) {
                        String jsCall = "if (window.__showAppUpdateBanner) window.__showAppUpdateBanner("
                                + JSONObject.quote(finalTag) + ", "
                                + JSONObject.quote(finalChangelog) + ", "
                                + JSONObject.quote(finalApkUrl) + ");";
                        webView.evaluateJavascript(jsCall, null);
                    }
                    String dialogMsg = "Текущая версия: v" + getCurrentVersionName()
                            + "\nНовая версия: " + finalTag
                            + "\n\nЧто нового:\n" + finalChangelog
                            + "\n\nСкачать и установить сейчас?";
                    new AlertDialog.Builder(activity)
                            .setTitle("Доступно обновление " + finalTag)
                            .setMessage(dialogMsg)
                            .setPositiveButton("Обновить", (d, w) -> downloadAndInstallApk(finalApkUrl))
                            .setNegativeButton("Позже", null)
                            .show();
                });
            } catch (Exception e) {
                if (manual) {
                    activity.runOnUiThread(() -> Toast.makeText(activity,
                            "Нет связи с GitHub для проверки обновлений", Toast.LENGTH_LONG).show());
                }
            } finally {
                if (conn != null) conn.disconnect();
            }
        }).start();
    }

    public void startPendingAppUpdate(final WebView webView) {
        final String url = pendingUpdateApkUrl;
        if (url != null && !url.isEmpty()) {
            activity.runOnUiThread(() -> {
                if (!activity.isFinishing() && !activity.isDestroyed()) {
                    downloadAndInstallApk(url);
                }
            });
        } else {
            checkForAppUpdate(webView, true);
        }
    }

    private int parseBuildNumber(String tag) {
        if (tag == null) return 0;
        int dot = tag.lastIndexOf('.');
        String numPart = (dot >= 0) ? tag.substring(dot + 1) : tag.replaceAll("[^0-9]", "");
        try {
            return Integer.parseInt(numPart.replaceAll("[^0-9]", ""));
        } catch (Exception e) {
            return 0;
        }
    }

    public void downloadAndInstallApk(final String apkUrl) {
        final AlertDialog progressDialog = new AlertDialog.Builder(activity)
                .setTitle("Загрузка обновления")
                .setMessage("Скачивание APK с GitHub...")
                .setCancelable(false)
                .create();
        progressDialog.show();

        new Thread(() -> {
            HttpURLConnection conn = null;
            try {
                URL url = new URL(apkUrl);
                conn = (HttpURLConnection) url.openConnection();
                conn.setInstanceFollowRedirects(true);
                conn.setConnectTimeout(15000);
                conn.setReadTimeout(30000);
                conn.connect();

                File apkFile = new File(activity.getCacheDir(), "update.apk");
                try (InputStream in = conn.getInputStream();
                     FileOutputStream out = new FileOutputStream(apkFile)) {
                    byte[] buf = new byte[8192];
                    int len;
                    while ((len = in.read(buf)) != -1) {
                        out.write(buf, 0, len);
                    }
                }

                activity.runOnUiThread(() -> {
                    try { progressDialog.dismiss(); } catch (Exception ignored) {}
                    Uri apkUri = FileProvider.getUriForFile(
                            activity,
                            activity.getPackageName() + ".fileprovider",
                            apkFile
                    );
                    Intent intent = new Intent(Intent.ACTION_VIEW);
                    intent.setDataAndType(apkUri, "application/vnd.android.package-archive");
                    intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
                    activity.startActivity(intent);
                });
            } catch (Exception e) {
                activity.runOnUiThread(() -> {
                    try { progressDialog.dismiss(); } catch (Exception ignored) {}
                    Toast.makeText(activity, "Ошибка загрузки: " + e.getMessage(), Toast.LENGTH_LONG).show();
                });
            } finally {
                if (conn != null) conn.disconnect();
            }
        }).start();
    }
}
