package com.production.monitoring;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.ClipData;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.provider.MediaStore;
import android.provider.Settings;
import android.view.View;
import android.webkit.WebView;
import android.widget.Toast;

import androidx.core.content.FileProvider;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Проверка обновлений через GitHub Releases, надёжное скачивание и установка APK (Телефон + Android TV).
 */
public class AppUpdater {

    private static final String GITHUB_LATEST_RELEASE_API =
            "https://api.github.com/repos/ivanporud-cpu/monitoring/releases/latest";
    private static final String GITHUB_RELEASES_LIST_API =
            "https://api.github.com/repos/ivanporud-cpu/monitoring/releases?per_page=8";
    private static final String APK_MIME = "application/vnd.android.package-archive";
    private static final String USER_AGENT = "ProductionMonitoringApp";

    public interface UpdateBannerListener {
        void onUpdateAvailable(String versionTag, String changelog);
    }

    public interface ProgressCallback {
        void onProgress(long downloadedBytes, long totalBytes);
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

    public static int getPackageVersionCode(Context ctx) {
        try {
            PackageInfo pi = ctx.getPackageManager().getPackageInfo(ctx.getPackageName(), 0);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                return (int) pi.getLongVersionCode();
            }
            return pi.versionCode;
        } catch (Exception e) {
            return 1;
        }
    }

    public int getCurrentVersionCode() {
        return getPackageVersionCode(activity);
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
        if (System.currentTimeMillis() - pendingInstallRequestedAtMs > 180_000L) {
            pendingInstallApkAfterPerm = null;
            return;
        }
        if (!canInstallPackages(activity)) {
            return;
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
                int remoteBuild = parseBuildNumberStatic(tagName);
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

    public static int parseBuildNumberStatic(String tag) {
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
        return isValidApkFileStatic(activity, apkFile);
    }

    public static boolean isValidApkFileStatic(Context ctx, File apkFile) {
        if (ctx == null || apkFile == null || !apkFile.isFile() || apkFile.length() < 100_000L) {
            return false;
        }
        try {
            PackageManager pm = ctx.getPackageManager();
            PackageInfo info = pm.getPackageArchiveInfo(apkFile.getAbsolutePath(), 0);
            if (info == null) return false;
            String pkg = info.packageName;
            return pkg == null || pkg.isEmpty() || pkg.equals(ctx.getPackageName());
        } catch (Exception e) {
            return false;
        }
    }

    private static HttpURLConnection openConnectionFollowingRedirects(String initialUrl) throws IOException {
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
            }
        }

        launchApkInstallOrDowngrade(activity, apkFile, pendingUpdateTag);
    }

    // ==================== ХЕЛПЕРЫ ДЛЯ RECOVERY / ОТКАТА ЧЕРЕЗ GITHUB RELEASES ====================

    public static boolean canInstallPackages(Context ctx) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            try {
                return ctx.getPackageManager().canRequestPackageInstalls();
            } catch (Exception ignored) {
            }
        }
        return true;
    }

    public static JSONArray fetchGitHubReleasesHistoryBlocking(int maxCount) {
        HttpURLConnection conn = null;
        try {
            URL url = new URL(GITHUB_RELEASES_LIST_API);
            conn = (HttpURLConnection) url.openConnection();
            conn.setRequestMethod("GET");
            conn.setConnectTimeout(8000);
            conn.setReadTimeout(10000);
            conn.setRequestProperty("Accept", "application/vnd.github+json");
            conn.setRequestProperty("User-Agent", USER_AGENT);
            if (conn.getResponseCode() != 200) return null;

            StringBuilder sb = new StringBuilder();
            try (BufferedReader br = new BufferedReader(
                    new InputStreamReader(conn.getInputStream(), StandardCharsets.UTF_8))) {
                String line;
                while ((line = br.readLine()) != null) sb.append(line);
            }
            JSONArray rawArr = new JSONArray(sb.toString());
            JSONArray out = new JSONArray();
            for (int i = 0; i < rawArr.length() && out.length() < maxCount; i++) {
                JSONObject rel = rawArr.optJSONObject(i);
                if (rel == null || rel.optBoolean("draft", false)) continue;
                String tag = rel.optString("tag_name", rel.optString("name", "")).trim();
                JSONArray assets = rel.optJSONArray("assets");
                JSONObject apkAsset = null;
                if (assets != null) {
                    for (int j = 0; j < assets.length(); j++) {
                        JSONObject a = assets.optJSONObject(j);
                        if (a != null && a.optString("name", "").toLowerCase(Locale.US).endsWith(".apk")) {
                            apkAsset = a;
                            break;
                        }
                    }
                }
                if (apkAsset == null) continue;
                String dlUrl = apkAsset.optString("browser_download_url", "").trim();
                if (dlUrl.isEmpty()) continue;

                JSONObject item = new JSONObject();
                item.put("tag", tag);
                item.put("version_code", parseBuildNumberStatic(tag));
                item.put("apk_url", dlUrl);
                item.put("size", apkAsset.optLong("size", 0L));
                item.put("published_at", rel.optString("published_at", ""));
                item.put("changelog", rel.optString("body", "").trim());
                out.put(item);
            }
            return out;
        } catch (Exception e) {
            return null;
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    public static boolean downloadHttpApkBlocking(
            Context ctx,
            String apkUrl,
            File destFile,
            ProgressCallback cb
    ) {
        if (ctx == null || apkUrl == null || apkUrl.trim().isEmpty() || destFile == null) return false;
        File parent = destFile.getParentFile();
        if (parent != null && !parent.exists()) {
            //noinspection ResultOfMethodCallIgnored
            parent.mkdirs();
        }
        File partFile = new File(parent, destFile.getName() + ".part");
        HttpURLConnection conn = null;
        try {
            if (partFile.exists()) {
                //noinspection ResultOfMethodCallIgnored
                partFile.delete();
            }
            conn = openConnectionFollowingRedirects(apkUrl.trim());
            long total = conn.getContentLengthLong();
            long dl = 0L;
            try (InputStream in = conn.getInputStream();
                 FileOutputStream out = new FileOutputStream(partFile)) {
                byte[] buf = new byte[16384];
                int len;
                while ((len = in.read(buf)) != -1) {
                    out.write(buf, 0, len);
                    dl += len;
                    if (cb != null) cb.onProgress(dl, total);
                }
                out.flush();
            }
            if ((total > 0 && dl < total) || !isValidApkFileStatic(ctx, partFile)) {
                //noinspection ResultOfMethodCallIgnored
                partFile.delete();
                return false;
            }
            if (destFile.exists()) {
                //noinspection ResultOfMethodCallIgnored
                destFile.delete();
            }
            return partFile.renameTo(destFile);
        } catch (Exception e) {
            if (partFile.exists()) {
                //noinspection ResultOfMethodCallIgnored
                partFile.delete();
            }
            return false;
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    public static boolean launchApkInstallOrDowngrade(final Activity act, final File apkFile, final String tag) {
        if (act == null || apkFile == null || !apkFile.isFile()) return false;
        try {
            PackageInfo archive = act.getPackageManager().getPackageArchiveInfo(apkFile.getAbsolutePath(), 0);
            int targetVc = 0;
            if (archive != null) {
                targetVc = (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P)
                        ? (int) archive.getLongVersionCode()
                        : archive.versionCode;
            }
            int currentVc = getPackageVersionCode(act);
            if (targetVc > 0 && targetVc < currentVc) {
                String fName = "monitoring_" + (tag != null && !tag.isEmpty() ? tag : String.valueOf(targetVc)) + ".apk";
                String savedPath = saveApkToDownloads(act, apkFile, fName);
                String msg = "Выбрана более ранняя сборка #" + targetVc + " (текущая: #" + currentVc + ").\n\n"
                        + "Стандартный Android запрещает откат поверх новой версии.\n"
                        + (savedPath != null
                        ? ("APK сохранён в Загрузки: " + savedPath + "\nУдалите текущую версию и откройте файл из Загрузок, либо попробуйте прямую установку.")
                        : "Удалите текущую версию или попробуйте прямую установку.");
                new AlertDialog.Builder(act)
                        .setTitle("Откат версии приложения")
                        .setMessage(msg)
                        .setPositiveButton("Удалить текущую", (d, w) -> {
                            try {
                                act.startActivity(new Intent(
                                        Intent.ACTION_DELETE,
                                        Uri.parse("package:" + act.getPackageName())));
                            } catch (Exception e) {
                                Toast.makeText(act, "Ошибка: " + e.getMessage(), Toast.LENGTH_LONG).show();
                            }
                        })
                        .setNeutralButton("Попробовать установить", (d, w) -> launchFileProviderInstaller(act, apkFile))
                        .setNegativeButton("Закрыть", null)
                        .show();
                return true;
            }
            return launchFileProviderInstaller(act, apkFile);
        } catch (Exception e) {
            Toast.makeText(act, "Ошибка установки: " + e.getMessage(), Toast.LENGTH_LONG).show();
            return false;
        }
    }

    private static boolean launchFileProviderInstaller(Activity act, File apkFile) {
        try {
            Uri apkUri = FileProvider.getUriForFile(
                    act,
                    act.getPackageName() + ".fileprovider",
                    apkFile
            );
            Intent viewIntent = buildInstallIntentStatic(Intent.ACTION_VIEW, apkUri, false);
            grantUriToResolvedInstallersStatic(act, viewIntent, apkUri);
            try {
                act.startActivity(viewIntent);
                return true;
            } catch (ActivityNotFoundException | SecurityException firstErr) {
                @SuppressWarnings("deprecation")
                Intent installIntent = buildInstallIntentStatic(Intent.ACTION_INSTALL_PACKAGE, apkUri, false);
                installIntent.putExtra(Intent.EXTRA_NOT_UNKNOWN_SOURCE, true);
                grantUriToResolvedInstallersStatic(act, installIntent, apkUri);
                try {
                    act.startActivity(installIntent);
                    return true;
                } catch (Exception secondErr) {
                    Intent fallbackIntent = buildInstallIntentStatic(Intent.ACTION_VIEW, apkUri, true);
                    grantUriToResolvedInstallersStatic(act, fallbackIntent, apkUri);
                    act.startActivity(fallbackIntent);
                    return true;
                }
            }
        } catch (Exception e) {
            Toast.makeText(act, "Не удалось запустить установку: " + e.getMessage(), Toast.LENGTH_LONG).show();
            return false;
        }
    }

    private static Intent buildInstallIntentStatic(String action, Uri apkUri, boolean newTask) {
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

    private static void grantUriToResolvedInstallersStatic(Activity act, Intent intent, Uri apkUri) {
        try {
            List<ResolveInfo> resList = act.getPackageManager()
                    .queryIntentActivities(intent, PackageManager.MATCH_DEFAULT_ONLY);
            if (resList == null) return;
            for (ResolveInfo ri : resList) {
                if (ri != null && ri.activityInfo != null && ri.activityInfo.packageName != null) {
                    act.grantUriPermission(
                            ri.activityInfo.packageName,
                            apkUri,
                            Intent.FLAG_GRANT_READ_URI_PERMISSION
                    );
                }
            }
        } catch (Exception ignored) {
        }
    }

    private static String saveApkToDownloads(Context ctx, File src, String fileName) {
        String safe = fileName.replaceAll("[^a-zA-Z0-9._-]", "_");
        if (!safe.toLowerCase(Locale.US).endsWith(".apk")) safe += ".apk";
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                ContentValues cv = new ContentValues();
                cv.put(MediaStore.Downloads.DISPLAY_NAME, safe);
                cv.put(MediaStore.Downloads.MIME_TYPE, APK_MIME);
                cv.put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS);
                Uri uri = ctx.getContentResolver().insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, cv);
                if (uri != null) {
                    try (InputStream in = new FileInputStream(src);
                         OutputStream out = ctx.getContentResolver().openOutputStream(uri)) {
                        if (out != null) {
                            byte[] buf = new byte[16384];
                            int len;
                            while ((len = in.read(buf)) != -1) out.write(buf, 0, len);
                            return "Download/" + safe;
                        }
                    }
                }
            } else {
                File dir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS);
                if (dir != null) {
                    //noinspection ResultOfMethodCallIgnored
                    dir.mkdirs();
                    File dst = new File(dir, safe);
                    try (InputStream in = new FileInputStream(src);
                         OutputStream out = new FileOutputStream(dst)) {
                        byte[] buf = new byte[16384];
                        int len;
                        while ((len = in.read(buf)) != -1) out.write(buf, 0, len);
                    }
                    return dst.getAbsolutePath();
                }
            }
        } catch (Exception ignored) {
        }
        return null;
    }
}
