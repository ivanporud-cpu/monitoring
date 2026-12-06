package com.production.monitoring;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.provider.MediaStore;
import android.provider.Settings;
import android.webkit.WebView;
import android.widget.Toast;

import androidx.core.content.FileProvider;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.security.MessageDigest;
import java.util.List;
import java.util.Locale;

/**
 * Централизованный клиентский загрузчик обновлений и откатов.
 * Клиент НЕ обращается к GitHub — получает команды от ПК-сервера или из Яндекс Диска
 * (app:/updates/updates_manifest.json) при целевой/массовой рассылке.
 */
public class AppUpdater {

    public interface UpdateBannerListener {
        void onUpdateAvailable(String versionTag, String notes);
    }

    public interface ProgressCallback {
        void onProgress(long downloadedBytes, long totalBytes);
    }

    public static final String UPDATES_MANIFEST_PATH = "app:/updates/updates_manifest.json";
    public static final String PREF_HANDLED_CMD_ID = "updates_handled_cmd_id_v1";
    public static final String PREF_DISMISSED_CMD_ID = "updates_dismissed_cmd_id_v1";
    private static final String APK_CACHE_FILENAME = "server_pushed_update.apk";

    private final Activity activity;
    private volatile JSONObject pendingCommand = null;
    private volatile File pendingInstallFile = null;
    private volatile String pendingInstallTag = null;
    private volatile boolean awaitingInstallPermission = false;
    private volatile boolean checkingNow = false;
    private volatile boolean downloadingNow = false;
    private UpdateBannerListener bannerListener;

    public AppUpdater(Activity activity) {
        this.activity = activity;
    }

    public void setUpdateBannerListener(UpdateBannerListener listener) {
        this.bannerListener = listener;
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
        return "1.0";
    }

    public String getFormattedVersion() {
        return "v" + getCurrentVersionName() + " (#" + getCurrentVersionCode() + ")";
    }

    /**
     * Проверяет назначенную ПК-сервером / Админкой команду обновления (только LAN-сервер и Яндекс Диск).
     */
    public void checkForAppUpdate(final WebView webView, final boolean manual) {
        checkForServerDispatchedUpdate(webView, manual);
    }

    public void checkForServerDispatchedUpdate(final WebView webView, final boolean interactive) {
        if (checkingNow || activity == null || activity.isFinishing() || activity.isDestroyed()) return;
        checkingNow = true;

        new Thread(() -> {
            try {
                SharedPreferences prefs = activity.getSharedPreferences(NewDayWorker.PREFS_NAME, Context.MODE_PRIVATE);
                String baseUrl = prefs.getString(ServerDiscovery.KEY_SERVER_URL, "");
                JSONObject wrapper = fetchUpdatesManifestBlocking(activity, prefs, baseUrl);
                if (wrapper == null) {
                    if (interactive) {
                        runOnUiSafe(() -> Toast.makeText(
                                activity, "Нет связи с ПК-сервером и Яндекс Диском", Toast.LENGTH_SHORT).show());
                    }
                    return;
                }

                JSONObject cmd = wrapper.optJSONObject("pending_command");
                if (cmd == null) {
                    JSONObject manifest = wrapper.optJSONObject("manifest");
                    String cid = DeviceIdentity.getOrCreateStableClientId(activity, prefs);
                    cmd = resolvePendingCommandForClient(manifest, cid);
                }

                if (cmd == null) {
                    if (interactive) {
                        runOnUiSafe(() -> Toast.makeText(
                                activity, "Назначенных обновлений от сервера нет (" + getFormattedVersion() + ")",
                                Toast.LENGTH_SHORT).show());
                    }
                    return;
                }

                final JSONObject finalCmd = cmd;
                final String cmdId = finalCmd.optString("command_id", "").trim();
                final int targetVc = finalCmd.optInt("version_code", 0);
                final int currentVc = getCurrentVersionCode();
                final String tag = finalCmd.optString("tag", "#" + targetVc);
                String notes = finalCmd.optString("changelog", finalCmd.optString("notes", "")).trim();
                if (notes.length() > 1600) notes = notes.substring(0, 1600) + "...";
                final String changelog = notes.isEmpty()
                        ? "• Обновление отправлено администратором"
                        : notes;

                if (targetVc <= 0 || targetVc == currentVc) {
                    return;
                }

                String handledId = prefs.getString(PREF_HANDLED_CMD_ID, "");
                if (!interactive && !cmdId.isEmpty() && cmdId.equals(handledId)) {
                    return;
                }

                pendingCommand = finalCmd;

                UpdateBannerListener l = bannerListener;
                if (l != null) {
                    try {
                        l.onUpdateAvailable(tag, changelog);
                    } catch (Exception ignored) {
                    }
                }

                if (webView != null) {
                    final String js = "if (typeof window.onAppUpdateAvailable === 'function') {" +
                            "window.onAppUpdateAvailable(" + JSONObject.quote(tag) + "," + JSONObject.quote(changelog) + ");}";
                    runOnUiSafe(() -> {
                        if (!activity.isFinishing() && !activity.isDestroyed()) {
                            webView.evaluateJavascript(js, null);
                        }
                    });
                }

                String dismissedId = prefs.getString(PREF_DISMISSED_CMD_ID, "");
                if (interactive || (!cmdId.isEmpty() && !cmdId.equals(dismissedId))) {
                    final boolean isRollback = targetVc < currentVc;
                    runOnUiSafe(() -> {
                        if (activity.isFinishing() || activity.isDestroyed()) return;
                        String title = isRollback
                                ? ("Откат на версию " + tag)
                                : ("Доступно обновление " + tag);
                        String body = "Команда от: " + finalCmd.optString("target_name", "Администратор")
                                + "\nТекущая версия: " + getFormattedVersion()
                                + "\nЦелевая сборка: " + tag + " (#" + targetVc + ")"
                                + "\n\nИзменения:\n" + changelog;
                        new AlertDialog.Builder(activity)
                                .setTitle(title)
                                .setMessage(body)
                                .setPositiveButton("Установить", (d, w) -> downloadAndInstallCommand(finalCmd))
                                .setNegativeButton("Позже", (d, w) -> {
                                    if (!cmdId.isEmpty()) {
                                        prefs.edit().putString(PREF_DISMISSED_CMD_ID, cmdId).apply();
                                    }
                                })
                                .show();
                    });
                }
            } catch (Exception ignored) {
            } finally {
                checkingNow = false;
            }
        }).start();
    }

    public void startPendingAppUpdate(final WebView webView) {
        JSONObject cmd = pendingCommand;
        if (cmd != null) {
            downloadAndInstallCommand(cmd);
        } else {
            checkForServerDispatchedUpdate(webView, true);
        }
    }

    public void onActivityResume() {
        if (!awaitingInstallPermission) return;
        awaitingInstallPermission = false;
        File file = pendingInstallFile;
        String tag = pendingInstallTag;
        if (file != null && file.exists() && canInstallPackages(activity)) {
            pendingInstallFile = null;
            pendingInstallTag = null;
            launchApkInstallOrDowngrade(activity, file, tag);
        }
    }

    private void downloadAndInstallCommand(final JSONObject cmd) {
        if (downloadingNow || cmd == null || activity == null || activity.isFinishing() || activity.isDestroyed()) {
            return;
        }
        downloadingNow = true;
        final String tag = cmd.optString("tag", "#" + cmd.optInt("version_code", 0));
        final String cmdId = cmd.optString("command_id", "").trim();

        runOnUiSafe(() -> {
            if (activity.isFinishing() || activity.isDestroyed()) {
                downloadingNow = false;
                return;
            }

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !canInstallPackages(activity)) {
                new AlertDialog.Builder(activity)
                        .setTitle("Разрешите установку обновлений")
                        .setMessage("Чтобы автоматически устанавливать обновления от сервера, разрешите установку из этого источника.")
                        .setPositiveButton("Открыть настройки", (d, w) -> {
                            awaitingInstallPermission = true;
                            downloadingNow = false;
                            try {
                                Intent i = new Intent(
                                        Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                                        Uri.parse("package:" + activity.getPackageName()));
                                activity.startActivity(i);
                            } catch (Exception ignored) {
                            }
                        })
                        .setNegativeButton("Позже", (d, w) -> downloadingNow = false)
                        .setOnCancelListener(d -> downloadingNow = false)
                        .show();
                return;
            }

            final AlertDialog progressDialog = new AlertDialog.Builder(activity)
                    .setTitle("Загрузка обновления " + tag)
                    .setMessage("Подготовка скачивания с сервера / Яндекс Диска...")
                    .setCancelable(false)
                    .create();
            progressDialog.show();

            new Thread(() -> {
                try {
                    SharedPreferences prefs = activity.getSharedPreferences(NewDayWorker.PREFS_NAME, Context.MODE_PRIVATE);
                    String baseUrl = prefs.getString(ServerDiscovery.KEY_SERVER_URL, "");
                    File apkFile = new File(activity.getCacheDir(), APK_CACHE_FILENAME);
                    if (apkFile.exists()) {
                        //noinspection ResultOfMethodCallIgnored
                        apkFile.delete();
                    }

                    final long[] lastTick = {0L};
                    boolean ok = downloadApkForCommandBlocking(
                            activity,
                            prefs,
                            cmd,
                            baseUrl,
                            apkFile,
                            (dl, tot) -> {
                                long now = System.currentTimeMillis();
                                if (now - lastTick[0] < 220) return;
                                lastTick[0] = now;
                                runOnUiSafe(() -> {
                                    if (!progressDialog.isShowing()) return;
                                    if (tot > 0) {
                                        int pct = (int) Math.min(100, (dl * 100L) / tot);
                                        progressDialog.setMessage(String.format(
                                                Locale.US, "Скачивание APK: %d%% (%.1f / %.1f МБ)",
                                                pct, dl / 1048576.0, tot / 1048576.0));
                                    } else {
                                        progressDialog.setMessage(String.format(
                                                Locale.US, "Скачивание APK: %.1f МБ...", dl / 1048576.0));
                                    }
                                });
                            }
                    );

                    runOnUiSafe(() -> {
                        try { progressDialog.dismiss(); } catch (Exception ignored) {}
                        if (!ok || !apkFile.exists()) {
                            Toast.makeText(activity, "Не удалось скачать или проверить APK", Toast.LENGTH_LONG).show();
                            return;
                        }
                        if (!cmdId.isEmpty()) {
                            prefs.edit().putString(PREF_HANDLED_CMD_ID, cmdId).apply();
                        }
                        if (!canInstallPackages(activity)) {
                            pendingInstallFile = apkFile;
                            pendingInstallTag = tag;
                            awaitingInstallPermission = true;
                            try {
                                Intent i = new Intent(
                                        Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                                        Uri.parse("package:" + activity.getPackageName()));
                                activity.startActivity(i);
                            } catch (Exception ignored) {
                            }
                            return;
                        }
                        launchApkInstallOrDowngrade(activity, apkFile, tag);
                    });
                } finally {
                    downloadingNow = false;
                }
            }).start();
        });
    }

    // ==================== ОБЩИЕ БЛОКИРУЮЩИЕ ХЕЛПЕРЫ (для RecoveryActivity и NewDayWorker) ====================

    public static JSONObject fetchUpdatesManifestBlocking(
            Context ctx,
            SharedPreferences prefs,
            String baseUrl
    ) {
        if (ctx == null || prefs == null) return null;
        String cid = DeviceIdentity.getOrCreateStableClientId(ctx, prefs);

        // 1. Сначала пробуем локальный ПК-сервер
        if (baseUrl != null && !baseUrl.trim().isEmpty()) {
            String cleanBase = baseUrl.trim().replaceAll("/+$", "");
            if (cleanBase.startsWith("http")) {
                try {
                    String qCid = URLEncoder.encode(cid, "UTF-8");
                    String raw = YandexDiskClient.httpGetString(
                            cleanBase + "/api/updates/status?client_id=" + qCid,
                            null,
                            2500,
                            3500
                    );
                    if (raw != null && !raw.trim().isEmpty()) {
                        JSONObject obj = new JSONObject(raw);
                        if (obj.has("manifest")) {
                            return obj;
                        }
                    }
                } catch (Exception ignored) {
                }
            }
        }

        // 2. Резерв — напрямую Яндекс Диск (app:/updates/updates_manifest.json)
        boolean yandexAllowed = prefs.getBoolean(NewDayWorker.KEY_YANDEX_ENABLED, true);
        String tok = prefs.getString(NewDayWorker.KEY_YANDEX_TOKEN, YandexDiskClient.DEFAULT_YANDEX_TOKEN);
        if (tok == null || tok.trim().isEmpty()) tok = YandexDiskClient.DEFAULT_YANDEX_TOKEN;
        if (!yandexAllowed) return null;
        try {
            String rawManifest = YandexDiskClient.downloadStringOrThrow(UPDATES_MANIFEST_PATH, tok.trim());
            if (rawManifest != null && !rawManifest.trim().isEmpty()) {
                JSONObject manifest = new JSONObject(rawManifest);
                JSONObject wrap = new JSONObject();
                wrap.put("manifest", manifest);
                JSONObject cmd = resolvePendingCommandForClient(manifest, cid);
                if (cmd != null) wrap.put("pending_command", cmd);
                return wrap;
            }
        } catch (Exception ignored) {
        }
        return null;
    }

    public static JSONObject resolvePendingCommandForClient(JSONObject manifest, String clientId) {
        if (manifest == null) return null;
        JSONObject tgts = manifest.optJSONObject("client_targets");
        if (tgts == null) return null;
        JSONObject globCmd = tgts.optJSONObject("global");
        JSONObject devCmd = null;
        JSONObject devs = tgts.optJSONObject("devices");
        if (devs != null && clientId != null && !clientId.trim().isEmpty()) {
            devCmd = devs.optJSONObject(clientId.trim());
        }
        if (devCmd != null && globCmd != null) {
            long devTs = devCmd.optLong("issued_ts", 0L);
            long globTs = globCmd.optLong("issued_ts", 0L);
            return (devTs >= globTs) ? devCmd : globCmd;
        }
        return (devCmd != null) ? devCmd : globCmd;
    }

    public static boolean downloadApkForCommandBlocking(
            Context ctx,
            SharedPreferences prefs,
            JSONObject item,
            String baseUrl,
            File destFile,
            ProgressCallback cb
    ) {
        if (ctx == null || prefs == null || item == null || destFile == null) return false;
        File parent = destFile.getParentFile();
        if (parent != null && !parent.exists()) {
            //noinspection ResultOfMethodCallIgnored
            parent.mkdirs();
        }
        File partFile = new File(parent, destFile.getName() + ".part");
        String expectedSha = item.optString("sha256", "").trim().toLowerCase(Locale.US);

        // 1. Пробуем быстрый локальный ПК-сервер
        String localPath = item.optString("local_path", "").trim();
        if (!localPath.isEmpty() && baseUrl != null && !baseUrl.trim().isEmpty()) {
            String cleanBase = baseUrl.trim().replaceAll("/+$", "");
            if (cleanBase.startsWith("http")) {
                String url = cleanBase + (localPath.startsWith("/") ? localPath : ("/" + localPath));
                try {
                    downloadHttpWithProgress(url, partFile, 3000, 45000, cb);
                    if (finalizeDownloadedApk(ctx, partFile, destFile, expectedSha)) {
                        return true;
                    }
                } catch (Exception ignored) {
                }
            }
        }

        // 2. Яндекс Диск
        String yandexPath = item.optString("yandex_path", "").trim();
        String tok = prefs.getString(NewDayWorker.KEY_YANDEX_TOKEN, YandexDiskClient.DEFAULT_YANDEX_TOKEN);
        if (tok == null || tok.trim().isEmpty()) tok = YandexDiskClient.DEFAULT_YANDEX_TOKEN;
        if (!yandexPath.isEmpty()) {
            try {
                String href = YandexDiskClient.getDownloadHrefOrThrow(yandexPath, tok.trim());
                downloadHttpWithProgress(href, partFile, 12000, 60000, cb);
                if (finalizeDownloadedApk(ctx, partFile, destFile, expectedSha)) {
                    return true;
                }
            } catch (Exception ignored) {
            }
        }

        if (partFile.exists()) {
            //noinspection ResultOfMethodCallIgnored
            partFile.delete();
        }
        return false;
    }

    private static void downloadHttpWithProgress(
            String urlStr,
            File dstFile,
            int connTimeout,
            int readTimeout,
            ProgressCallback cb
    ) throws IOException {
        if (dstFile.exists()) {
            //noinspection ResultOfMethodCallIgnored
            dstFile.delete();
        }
        String current = urlStr;
        HttpURLConnection conn = null;
        try {
            for (int hop = 0; hop < 6; hop++) {
                URL url = new URL(current);
                conn = (HttpURLConnection) url.openConnection();
                conn.setInstanceFollowRedirects(false);
                conn.setConnectTimeout(connTimeout);
                conn.setReadTimeout(readTimeout);
                conn.setRequestProperty("User-Agent", "MonitoringClientApp");
                int code = conn.getResponseCode();
                if (code >= 300 && code < 400) {
                    String loc = conn.getHeaderField("Location");
                    conn.disconnect();
                    conn = null;
                    if (loc == null || loc.trim().isEmpty()) throw new IOException("HTTP " + code);
                    current = new URL(url, loc).toString();
                    continue;
                }
                if (code < 200 || code >= 300) throw new IOException("HTTP " + code);

                long total = conn.getContentLengthLong();
                long dl = 0;
                try (InputStream in = conn.getInputStream();
                     FileOutputStream out = new FileOutputStream(dstFile)) {
                    byte[] buf = new byte[16384];
                    int len;
                    while ((len = in.read(buf)) != -1) {
                        out.write(buf, 0, len);
                        dl += len;
                        if (cb != null) cb.onProgress(dl, total);
                    }
                }
                if (dl < 100 * 1024L) throw new IOException("Файл APK неполный");
                return;
            }
            throw new IOException("Слишком много редиректов");
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    private static boolean finalizeDownloadedApk(Context ctx, File partFile, File destFile, String expectedSha) {
        if (!partFile.exists() || partFile.length() < 100 * 1024L) return false;
        if (expectedSha != null && !expectedSha.isEmpty()) {
            String actualSha = computeSha256Hex(partFile);
            if (!expectedSha.equalsIgnoreCase(actualSha)) return false;
        }
        if (!isValidApkFile(ctx, partFile)) return false;
        if (destFile.exists()) {
            //noinspection ResultOfMethodCallIgnored
            destFile.delete();
        }
        return partFile.renameTo(destFile);
    }

    private static String computeSha256Hex(File f) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            try (InputStream in = new FileInputStream(f)) {
                byte[] buf = new byte[16384];
                int len;
                while ((len = in.read(buf)) != -1) {
                    md.update(buf, 0, len);
                }
            }
            byte[] dig = md.digest();
            StringBuilder sb = new StringBuilder(dig.length * 2);
            for (byte b : dig) {
                sb.append(String.format(Locale.US, "%02x", b & 0xFF));
            }
            return sb.toString();
        } catch (Exception e) {
            return "";
        }
    }

    public static boolean isValidApkFile(Context ctx, File apkFile) {
        if (ctx == null || apkFile == null || !apkFile.exists() || apkFile.length() < 100 * 1024L) {
            return false;
        }
        try {
            PackageInfo archive = ctx.getPackageManager().getPackageArchiveInfo(apkFile.getAbsolutePath(), 0);
            if (archive == null || archive.packageName == null) return false;
            return ctx.getPackageName().equals(archive.packageName);
        } catch (Exception e) {
            return false;
        }
    }

    public static boolean canInstallPackages(Context ctx) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            try {
                return ctx.getPackageManager().canRequestPackageInstalls();
            } catch (Exception ignored) {
            }
        }
        return true;
    }

    public static boolean launchApkInstallOrDowngrade(final Activity act, final File apkFile, final String tag) {
        if (act == null || apkFile == null || !apkFile.exists()) return false;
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
                        + "Стандартный Android не разрешает перезаписать новую версию старой напрямую.\n"
                        + (savedPath != null
                        ? ("APK сохранён в Загрузки: " + savedPath + "\nУдалите текущую версию и запустите файл из Загрузок, либо попробуйте прямую установку.")
                        : "Удалите текущую версию или попробуйте прямую установку (на части ТВ-приставок срабатывает).");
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
            Toast.makeText(act, "Ошибка запуска установщика: " + e.getMessage(), Toast.LENGTH_LONG).show();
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
            Intent intent = new Intent(Intent.ACTION_VIEW);
            intent.setDataAndType(apkUri, "application/vnd.android.package-archive");
            intent.setClipData(ClipData.newRawUri("apk", apkUri));
            intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            List<ResolveInfo> infos = act.getPackageManager().queryIntentActivities(
                    intent, PackageManager.MATCH_DEFAULT_ONLY);
            for (ResolveInfo ri : infos) {
                act.grantUriPermission(
                        ri.activityInfo.packageName, apkUri, Intent.FLAG_GRANT_READ_URI_PERMISSION);
            }
            act.startActivity(intent);
            return true;
        } catch (Exception e) {
            Toast.makeText(act, "Не удалось открыть установщик: " + e.getMessage(), Toast.LENGTH_LONG).show();
            return false;
        }
    }

    private static String saveApkToDownloads(Context ctx, File src, String fileName) {
        String safe = fileName.replaceAll("[^a-zA-Z0-9._-]", "_");
        if (!safe.toLowerCase(Locale.US).endsWith(".apk")) safe += ".apk";
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                ContentValues cv = new ContentValues();
                cv.put(MediaStore.Downloads.DISPLAY_NAME, safe);
                cv.put(MediaStore.Downloads.MIME_TYPE, "application/vnd.android.package-archive");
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

    private void runOnUiSafe(Runnable r) {
        if (activity != null && !activity.isFinishing() && !activity.isDestroyed()) {
            activity.runOnUiThread(r);
        }
    }
}
