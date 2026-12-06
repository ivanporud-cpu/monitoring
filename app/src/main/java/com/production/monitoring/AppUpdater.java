package com.production.monitoring;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.ClipData;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.net.Uri;
import android.os.Build;
import android.provider.Settings;
import android.view.View;
import android.webkit.WebView;
import android.widget.Toast;

import androidx.core.content.FileProvider;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Проверка обновлений через GitHub Releases, надёжное скачивание и установка APK (включая Android TV).
 */
public class AppUpdater {

    private static final String GITHUB_LATEST_RELEASE_API =
            "https://api.github.com/repos/ivanporud-cpu/monitoring/releases/latest";
    private static final String APK_MIME = "application/vnd.android.package-archive";
    private static final String USER_AGENT = "ProductionMonitoringApp";

    public interface UpdateBannerListener {
        void onUpdateAvailable(String versionTag, String changelog);
    }

    private final Activity activity;
    private final AtomicBoolean isChecking = new AtomicBoolean(false);
    private final AtomicBoolean isDownloading = new AtomicBoolean(false);
    private volatile UpdateBannerListener bannerListener = null;

    public void setUpdateBannerListener(UpdateBannerListener listener) {
        this.bannerListener = listener;
    }

    private volatile String pendingUpdateApkUrl = "";
    private volatile String pendingUpdateTag = "";
    private volatile String pendingUpdateNotes = "";
    private volatile File pendingInstallApkAfterPerm = null;
    private volatile long pendingInstallRequestedAtMs = 0L;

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

    /**
     * Вызывается из MainActivity.onResume(): если пользователь только что выдал
     * разрешение «Установка из неизвестных источников», сразу продолжаем установку
     * уже скачанного APK без повторной загрузки.
     */
    public void onActivityResume() {
        final File pending = pendingInstallApkAfterPerm;
        if (pending == null) return;
        // Сбрасываем ожидание, если прошло больше 3 минут
        if (System.currentTimeMillis() - pendingInstallRequestedAtMs > 180_000L) {
            pendingInstallApkAfterPerm = null;
            return;
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            try {
                if (!activity.getPackageManager().canRequestPackageInstalls()) {
                    return;
                }
            } catch (Exception ignored) {
            }
        }
        pendingInstallApkAfterPerm = null;
        if (pending.isFile() && isValidApkFile(pending)) {
            postInstallLaunch(pending, 280L);
        }
    }

    public void checkForAppUpdate(final WebView webView, final boolean manual) {
        if (isDownloading.get()) {
            if (manual) {
                activity.runOnUiThread(() -> Toast.makeText(activity, "Обновление уже загружается...", Toast.LENGTH_SHORT).show());
            }
            return;
        }
        if (!isChecking.compareAndSet(false, true)) {
            return;
        }
        if (manual) {
            activity.runOnUiThread(() -> Toast.makeText(activity, "Проверка обновлений...", Toast.LENGTH_SHORT).show());
        }
        new Thread(() -> {
            HttpURLConnection conn = null;
            try {
                URL url = new URL(GITHUB_LATEST_RELEASE_API);
                conn = (HttpURLConnection) url.openConnection();
                conn.setRequestMethod("GET");
                conn.setConnectTimeout(8000);
                conn.setReadTimeout(8000);
                conn.setRequestProperty("Accept", "application/vnd.github+json");
                conn.setRequestProperty("User-Agent", USER_AGENT);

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
                    UpdateBannerListener lst = bannerListener;
                    if (lst != null) {
                        lst.onUpdateAvailable(finalTag, finalChangelog);
                    }
                    String dialogMsg = "Текущая версия: v" + getCurrentVersionName()
                            + "\nНовая версия: " + finalTag
                            + "\n\nЧто нового:\n" + finalChangelog
                            + "\n\nСкачать и установить сейчас?";
                    new AlertDialog.Builder(activity)
                            .setTitle("Доступно обновление " + finalTag)
                            .setMessage(dialogMsg)
                            .setPositiveButton("Обновить", (d, w) -> downloadAndInstallApk(finalApkUrl, finalTag))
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
                isChecking.set(false);
            }
        }).start();
    }

    public void startPendingAppUpdate(final WebView webView) {
        final String url = pendingUpdateApkUrl;
        final String tag = pendingUpdateTag;
        if (url != null && !url.isEmpty()) {
            activity.runOnUiThread(() -> {
                if (!activity.isFinishing() && !activity.isDestroyed()) {
                    downloadAndInstallApk(url, tag);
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

    private File getUpdatesDir() {
        File dir = new File(activity.getCacheDir(), "apk_updates");
        if (!dir.exists()) {
            //noinspection ResultOfMethodCallIgnored
            dir.mkdirs();
        }
        return dir;
    }

    private File getTargetApkFile(String tag) {
        String safeTag = (tag != null ? tag : "").replaceAll("[^a-zA-Z0-9._-]", "_");
        if (safeTag.isEmpty()) {
            safeTag = "latest";
        }
        return new File(getUpdatesDir(), "update_" + safeTag + ".apk");
    }

    private void cleanupOldUpdateFiles(File keepFile) {
        try {
            File dir = getUpdatesDir();
            File[] files = dir.listFiles();
            if (files == null) return;
            for (File f : files) {
                if (keepFile != null && f.equals(keepFile)) continue;
                //noinspection ResultOfMethodCallIgnored
                f.delete();
            }
        } catch (Exception ignored) {
        }
    }

    private boolean isValidApkFile(File apkFile) {
        if (apkFile == null || !apkFile.isFile() || apkFile.length() < 100_000L) {
            return false;
        }
        try {
            PackageManager pm = activity.getPackageManager();
            PackageInfo info = pm.getPackageArchiveInfo(apkFile.getAbsolutePath(), 0);
            if (info == null) return false;
            String pkg = info.packageName;
            return pkg == null || pkg.isEmpty() || pkg.equals(activity.getPackageName());
        } catch (Exception e) {
            return false;
        }
    }

    /**
     * Открывает соединение с ручным прохождением HTTP-редиректов (в т.ч. GitHub -> objects.githubusercontent.com).
     */
    private HttpURLConnection openConnectionFollowingRedirects(String initialUrl) throws IOException {
        String currentUrl = initialUrl;
        for (int hops = 0; hops < 6; hops++) {
            URL url = new URL(currentUrl);
            HttpURLConnection conn = (HttpURLConnection) url.openConnection();
            conn.setInstanceFollowRedirects(false);
            conn.setConnectTimeout(15000);
            conn.setReadTimeout(45000);
            conn.setRequestProperty("User-Agent", USER_AGENT);
            conn.setRequestProperty("Accept", "application/octet-stream, */*");
            conn.setRequestProperty("Accept-Encoding", "identity");
            conn.connect();

            int code = conn.getResponseCode();
            if (code == HttpURLConnection.HTTP_MOVED_PERM
                    || code == HttpURLConnection.HTTP_MOVED_TEMP
                    || code == HttpURLConnection.HTTP_SEE_OTHER
                    || code == 307
                    || code == 308) {
                String loc = conn.getHeaderField("Location");
                conn.disconnect();
                if (loc == null || loc.trim().isEmpty()) {
                    throw new IOException("Пустой редирект HTTP " + code);
                }
                currentUrl = new URL(url, loc.trim()).toString();
                continue;
            }
            if (code != HttpURLConnection.HTTP_OK) {
                conn.disconnect();
                throw new IOException("Сервер вернул HTTP " + code);
            }
            return conn;
        }
        throw new IOException("Слишком много перенаправлений при загрузке APK");
    }

    public void downloadAndInstallApk(final String apkUrl) {
        downloadAndInstallApk(apkUrl, pendingUpdateTag);
    }

    public void downloadAndInstallApk(final String apkUrl, final String tag) {
        if (apkUrl == null || apkUrl.trim().isEmpty()) return;

        final File targetApk = getTargetApkFile(tag);
        // Если валидный APK для этой же версии уже скачан — сразу запускаем установку без повторной загрузки
        if (isValidApkFile(targetApk)) {
            if (!isDownloading.get()) {
                postInstallLaunch(targetApk, 120L);
            }
            return;
        }

        if (!isDownloading.compareAndSet(false, true)) {
            Toast.makeText(activity, "Загрузка обновления уже идёт...", Toast.LENGTH_SHORT).show();
            return;
        }

        final AlertDialog progressDialog = new AlertDialog.Builder(activity)
                .setTitle("Загрузка обновления")
                .setMessage("Подключение к GitHub...")
                .setCancelable(false)
                .create();
        try {
            progressDialog.show();
        } catch (Exception ignored) {
        }

        new Thread(() -> {
            Exception lastError = null;
            File readyApk = null;
            try {
                // До 2 попыток загрузки на случай обрыва первого холодного TLS-соединения на ТВ
                for (int attempt = 1; attempt <= 2; attempt++) {
                    HttpURLConnection conn = null;
                    File partFile = new File(getUpdatesDir(), targetApk.getName() + ".part");
                    try {
                        if (partFile.exists()) {
                            //noinspection ResultOfMethodCallIgnored
                            partFile.delete();
                        }
                        final int curAttempt = attempt;
                        activity.runOnUiThread(() -> {
                            if (progressDialog.isShowing()) {
                                progressDialog.setMessage(curAttempt == 1
                                        ? "Скачивание APK с GitHub..."
                                        : "Повторное скачивание APK (попытка 2)...");
                            }
                        });

                        conn = openConnectionFollowingRedirects(apkUrl);
                        final long totalBytes = conn.getContentLengthLong();
                        long downloaded = 0L;
                        long lastUiUpdateMs = 0L;

                        try (InputStream in = conn.getInputStream();
                             FileOutputStream out = new FileOutputStream(partFile)) {
                            byte[] buf = new byte[16384];
                            int len;
                            while ((len = in.read(buf)) != -1) {
                                out.write(buf, 0, len);
                                downloaded += len;
                                long now = System.currentTimeMillis();
                                if (now - lastUiUpdateMs >= 250L) {
                                    lastUiUpdateMs = now;
                                    final long dlSnap = downloaded;
                                    activity.runOnUiThread(() -> {
                                        if (!progressDialog.isShowing()) return;
                                        if (totalBytes > 0) {
                                            int pct = (int) Math.min(100L, (dlSnap * 100L) / totalBytes);
                                            progressDialog.setMessage(String.format(
                                                    Locale.US,
                                                    "Скачивание APK: %d%% (%.1f / %.1f МБ)",
                                                    pct,
                                                    dlSnap / (1024.0 * 1024.0),
                                                    totalBytes / (1024.0 * 1024.0)
                                            ));
                                        } else {
                                            progressDialog.setMessage(String.format(
                                                    Locale.US,
                                                    "Скачивание APK: %.1f МБ...",
                                                    dlSnap / (1024.0 * 1024.0)
                                            ));
                                        }
                                    });
                                }
                            }
                            out.flush();
                            try {
                                out.getFD().sync();
                            } catch (Exception ignored) {
                            }
                        }

                        if (totalBytes > 0 && downloaded < totalBytes) {
                            throw new IOException("Файл скачан не полностью (" + downloaded + " из " + totalBytes + " байт)");
                        }
                        if (!isValidApkFile(partFile)) {
                            throw new IOException("Скачанный APK повреждён или неполный");
                        }

                        if (targetApk.exists()) {
                            //noinspection ResultOfMethodCallIgnored
                            targetApk.delete();
                        }
                        if (!partFile.renameTo(targetApk)) {
                            throw new IOException("Не удалось подготовить файл обновления");
                        }
                        cleanupOldUpdateFiles(targetApk);
                        readyApk = targetApk;
                        lastError = null;
                        break;
                    } catch (Exception e) {
                        lastError = e;
                        if (partFile.exists()) {
                            //noinspection ResultOfMethodCallIgnored
                            partFile.delete();
                        }
                        if (attempt < 2) {
                            try { Thread.sleep(700L); } catch (InterruptedException ignored) {}
                        }
                    } finally {
                        if (conn != null) conn.disconnect();
                    }
                }

                final File finalReadyApk = readyApk;
                final Exception finalErr = lastError;
                activity.runOnUiThread(() -> {
                    try {
                        if (progressDialog.isShowing()) progressDialog.dismiss();
                    } catch (Exception ignored) {
                    }
                    isDownloading.set(false);

                    if (finalReadyApk != null && isValidApkFile(finalReadyApk)) {
                        // Небольшая пауза после закрытия AlertDialog, чтобы на Android TV
                        // окно MainActivity вернуло фокус перед запуском системного PackageInstaller
                        postInstallLaunch(finalReadyApk, 280L);
                    } else {
                        String msg = (finalErr != null && finalErr.getMessage() != null)
                                ? finalErr.getMessage()
                                : "Неизвестная ошибка загрузки";
                        Toast.makeText(activity, "Ошибка загрузки: " + msg, Toast.LENGTH_LONG).show();
                    }
                });
            } catch (Throwable t) {
                activity.runOnUiThread(() -> {
                    try {
                        if (progressDialog.isShowing()) progressDialog.dismiss();
                    } catch (Exception ignored) {
                    }
                    isDownloading.set(false);
                    Toast.makeText(activity, "Ошибка загрузки: " + t.getMessage(), Toast.LENGTH_LONG).show();
                });
            }
        }).start();
    }

    private void postInstallLaunch(final File apkFile, final long delayMs) {
        Runnable launchTask = () -> {
            if (activity.isFinishing() || activity.isDestroyed()) return;
            launchApkInstaller(apkFile);
        };
        try {
            View decor = activity.getWindow() != null ? activity.getWindow().getDecorView() : null;
            if (decor != null) {
                decor.postDelayed(launchTask, delayMs);
                return;
            }
        } catch (Exception ignored) {
        }
        activity.runOnUiThread(launchTask);
    }

    private void launchApkInstaller(final File apkFile) {
        if (apkFile == null || !apkFile.isFile()) {
            Toast.makeText(activity, "Файл обновления не найден", Toast.LENGTH_LONG).show();
            return;
        }

        // Android 8+: проверяем разрешение на установку из неизвестных источников
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            try {
                if (!activity.getPackageManager().canRequestPackageInstalls()) {
                    pendingInstallApkAfterPerm = apkFile;
                    pendingInstallRequestedAtMs = System.currentTimeMillis();
                    Toast.makeText(
                            activity,
                            "Разрешите установку обновлений для приложения, затем вернитесь назад",
                            Toast.LENGTH_LONG
                    ).show();
                    Intent permIntent = new Intent(
                            Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                            Uri.parse("package:" + activity.getPackageName())
                    );
                    activity.startActivity(permIntent);
                    return;
                }
            } catch (Exception ignored) {
                // На некоторых ТВ-прошивках экран настроек недоступен — пробуем системный установщик напрямую
            }
        }

        try {
            Uri apkUri = FileProvider.getUriForFile(
                    activity,
                    activity.getPackageName() + ".fileprovider",
                    apkFile
            );

            // ВАЖНО для Android TV: запускаем без FLAG_ACTIVITY_NEW_TASK из активного Activity,
            // чтобы установщик не сбрасывался при переключении задач, и явно выдаём права на URI
            Intent viewIntent = buildInstallIntent(Intent.ACTION_VIEW, apkUri, false);
            grantUriToResolvedInstallers(viewIntent, apkUri);
            try {
                activity.startActivity(viewIntent);
                return;
            } catch (ActivityNotFoundException | SecurityException firstErr) {
                @SuppressWarnings("deprecation")
                Intent installIntent = buildInstallIntent(Intent.ACTION_INSTALL_PACKAGE, apkUri, false);
                installIntent.putExtra(Intent.EXTRA_NOT_UNKNOWN_SOURCE, true);
                grantUriToResolvedInstallers(installIntent, apkUri);
                try {
                    activity.startActivity(installIntent);
                    return;
                } catch (Exception secondErr) {
                    Intent fallbackIntent = buildInstallIntent(Intent.ACTION_VIEW, apkUri, true);
                    grantUriToResolvedInstallers(fallbackIntent, apkUri);
                    activity.startActivity(fallbackIntent);
                }
            }
        } catch (Exception e) {
            Toast.makeText(activity, "Не удалось запустить установку: " + e.getMessage(), Toast.LENGTH_LONG).show();
        }
    }

    private Intent buildInstallIntent(String action, Uri apkUri, boolean newTask) {
        Intent intent = new Intent(action);
        intent.setDataAndType(apkUri, APK_MIME);
        intent.setClipData(ClipData.newRawUri("apk", apkUri));
        int flags = Intent.FLAG_GRANT_READ_URI_PERMISSION;
        if (newTask) {
            flags |= Intent.FLAG_ACTIVITY_NEW_TASK;
        }
        intent.addFlags(flags);
        return intent;
    }

    private void grantUriToResolvedInstallers(Intent intent, Uri apkUri) {
        try {
            List<ResolveInfo> resList = activity.getPackageManager()
                    .queryIntentActivities(intent, PackageManager.MATCH_DEFAULT_ONLY);
            if (resList == null) return;
            for (ResolveInfo ri : resList) {
                if (ri != null && ri.activityInfo != null && ri.activityInfo.packageName != null) {
                    activity.grantUriPermission(
                            ri.activityInfo.packageName,
                            apkUri,
                            Intent.FLAG_GRANT_READ_URI_PERMISSION
                    );
                }
            }
        } catch (Exception ignored) {
        }
    }
}
