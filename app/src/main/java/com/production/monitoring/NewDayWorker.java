package com.production.monitoring;

import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.UiModeManager;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.res.Configuration;
import android.graphics.Color;
import android.os.Build;

import androidx.annotation.NonNull;
import androidx.core.app.NotificationCompat;
import androidx.core.app.NotificationManagerCompat;
import androidx.core.content.ContextCompat;
import androidx.work.Constraints;
import androidx.work.ExistingWorkPolicy;
import androidx.work.NetworkType;
import androidx.work.OneTimeWorkRequest;
import androidx.work.WorkManager;
import androidx.work.Worker;
import androidx.work.WorkerParameters;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Фоновый WorkManager-воркер: проверка новых смен и срочных объявлений администрации.
 * Сетевые операции делегированы в YandexDiskClient и ServerDiscovery.
 */
public class NewDayWorker extends Worker {

    public static final String PREFS_NAME = "monitoring_prefs";
    public static final String KEY_SERVER_URL = ServerDiscovery.KEY_SERVER_URL;
    public static final String KEY_LINES_CONFIG = "lines_config_json";
    public static final String KEY_NOTIFY_ENABLED = "notify_enabled";
    public static final String KEY_PENDING_DAYS = "pending_new_days";
    public static final String KEY_LAST_ALERT_MS = "last_new_day_alert_ms";
    public static final String KEY_YANDEX_TOKEN = "yandex_oauth_token";
    public static final String KEY_YANDEX_ENABLED = "yandex_disk_enabled";
    public static final String KEY_CLIENT_ID = "client_uid_v1";
    public static final String EXTRA_OPEN_LINE_IDX = "extra_open_line_idx";

    public static final String DEFAULT_YANDEX_TOKEN = YandexDiskClient.DEFAULT_YANDEX_TOKEN;
    public static final String CHANNEL_ID = "new_day_channel";
    public static final int NOTIFICATION_ID = 7701;
    public static final String URGENT_CHANNEL_ID = "urgent_broadcast_channel";
    public static final int URGENT_NOTIFICATION_ID = 7702;
    public static final int UPDATE_NOTIFICATION_ID = 7703;
    public static final String KEY_LAST_URGENT_BC_KEY = "last_urgent_bc_key";
    public static final String KEY_LAST_NOTIFIED_CMD_ID = "updates_notified_cmd_id_v1";
    public static final String EXTRA_AUTO_UPDATE_CMD = "extra_auto_update_cmd";
    private static final String FOLLOWUP_WORK_NAME = "new_day_followup_work";

    private static final String[] MONTHS_RU = {
            "январь", "февраль", "март", "апрель", "май", "июнь",
            "июль", "август", "сентябрь", "октябрь", "ноябрь", "декабрь"
    };

    private static final Pattern[] MONTH_RE = {
            Pattern.compile("январ"), Pattern.compile("феврал"), Pattern.compile("март"),
            Pattern.compile("апрел"), Pattern.compile("ма[йя]"), Pattern.compile("июн"),
            Pattern.compile("июл"), Pattern.compile("август"), Pattern.compile("сентябр"),
            Pattern.compile("октябр"), Pattern.compile("ноябр"), Pattern.compile("декабр")
    };

    public NewDayWorker(@NonNull Context context, @NonNull WorkerParameters params) {
        super(context, params);
    }

    @NonNull
    @Override
    public Result doWork() {
        Context ctx = getApplicationContext();
        SharedPreferences prefs = ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);

        String serverUrl = null;
        JSONObject yandexCache = null;

        if (ServerDiscovery.isWifiOrLanConnected(ctx)) {
            List<String> servers = ServerDiscovery.findWorkingServers(ctx, prefs, false);
            if (!servers.isEmpty()) {
                serverUrl = servers.get(0);
            }
        }

        String yandexToken = prefs.getString(KEY_YANDEX_TOKEN, DEFAULT_YANDEX_TOKEN);
        if (yandexToken == null || yandexToken.trim().isEmpty()) {
            yandexToken = DEFAULT_YANDEX_TOKEN;
        }
        String cleanToken = yandexToken.trim();
        boolean yandexAllowed = prefs.getBoolean(KEY_YANDEX_ENABLED, true);

        if (serverUrl == null && yandexAllowed) {
            try {
                String raw = YandexDiskClient.downloadStringOrThrow("app:/cache.json", cleanToken);
                if (raw != null && !raw.trim().isEmpty()) {
                    yandexCache = new JSONObject(raw);
                }
            } catch (Exception ignored) {
            }
        }

        if (!isDeviceAccessApproved(ctx, prefs, serverUrl, cleanToken)) {
            clearPendingNotifications(ctx);
            return Result.success();
        }

        checkUrgentBroadcastInBackground(ctx, prefs, serverUrl, yandexAllowed ? cleanToken : "", yandexCache);
        checkDispatchedUpdateInBackground(ctx, prefs, serverUrl);

        if (!prefs.getBoolean(KEY_NOTIFY_ENABLED, true)) {
            return Result.success();
        }

        String configJson = prefs.getString(KEY_LINES_CONFIG, "");
        if (configJson == null || configJson.trim().isEmpty()) {
            return Result.success();
        }

        if (serverUrl == null && yandexCache == null) {
            return Result.success();
        }

        try {
            JSONArray lines = new JSONArray(configJson);
            int configuredCount = 0;
            List<NewDayEvent> foundInRun = new ArrayList<>();

            for (int i = 0; i < lines.length(); i++) {
                JSONObject lineObj = lines.optJSONObject(i);
                if (lineObj == null) continue;

                int idx = lineObj.optInt("idx", i);
                String name = lineObj.optString("name", "").trim();
                String rawPath = lineObj.optString("path", "").trim();
                String pattern = lineObj.optString("pattern", "").trim();

                if (name.isEmpty()) continue;
                String basePath = !pattern.isEmpty() ? resolveMacros(pattern) : rawPath;
                if (basePath.isEmpty() && yandexCache == null) continue;

                configuredCount++;

                List<String> dayFolders;
                if (serverUrl != null) {
                    dayFolders = fetchCurrentDayFolders(serverUrl, basePath);
                } else {
                    dayFolders = extractDayFoldersFromYandexCache(yandexCache, name, basePath, pattern);
                }
                if (dayFolders == null) {
                    continue;
                }

                String knownKey = "known_days_" + idx;
                String baselineKey = "baseline_ready_" + idx;
                Set<String> knownSet = loadStringSet(prefs, knownKey);
                boolean baselineReady = prefs.getBoolean(baselineKey, false);

                if (!baselineReady) {
                    for (String f : dayFolders) {
                        knownSet.add(f.toLowerCase(Locale.ROOT));
                    }
                    saveStringSet(prefs, knownKey, knownSet);
                    prefs.edit().putBoolean(baselineKey, true).apply();
                    continue;
                }

                boolean updated = false;
                for (String f : dayFolders) {
                    String norm = f.toLowerCase(Locale.ROOT);
                    if (!knownSet.contains(norm)) {
                        knownSet.add(norm);
                        updated = true;
                        foundInRun.add(new NewDayEvent(idx, name, f, System.currentTimeMillis()));
                    }
                }
                if (updated) {
                    saveStringSet(prefs, knownKey, knownSet);
                }
            }

            if (!foundInRun.isEmpty()) {
                appendAndShowUnifiedNotification(ctx, prefs, foundInRun);

                Set<Integer> notifiedLines = new HashSet<>();
                JSONArray pending = loadPendingArray(prefs);
                for (int i = 0; i < pending.length(); i++) {
                    JSONObject o = pending.optJSONObject(i);
                    if (o != null) notifiedLines.add(o.optInt("lineIdx", -1));
                }
                if (configuredCount > 1 && notifiedLines.size() < configuredCount) {
                    scheduleFollowUpCheck(ctx);
                }
            }
        } catch (Exception ignored) {
        }

        return Result.success();
    }

    private static boolean isDeviceAccessApproved(Context ctx, SharedPreferences prefs, String serverUrl, String yandexToken) {
        String clientId = DeviceIdentity.getOrCreateStableClientId(ctx, prefs);
        if (clientId == null || clientId.trim().isEmpty()) {
            return false;
        }
        String cid = clientId.trim();

        if (serverUrl != null && !serverUrl.trim().isEmpty()) {
            try {
                String encodedCid = URLEncoder.encode(cid, "UTF-8");
                String resp = YandexDiskClient.httpGetString(serverUrl + "api/auth/status?client_id=" + encodedCid, null, 3500, 5000);
                if (resp != null && !resp.trim().isEmpty()) {
                    JSONObject obj = new JSONObject(resp);
                    String status = obj.optString("status", "");
                    if (!status.isEmpty()) {
                        return "approved".equalsIgnoreCase(status);
                    }
                }
            } catch (Exception ignored) {
            }
        }

        if (prefs.getBoolean(KEY_YANDEX_ENABLED, true) && yandexToken != null && !yandexToken.isEmpty()) {
            try {
                String raw = YandexDiskClient.downloadStringOrThrow("app:/access.json", yandexToken);
                if (raw != null && !raw.trim().isEmpty()) {
                    JSONObject obj = new JSONObject(raw);
                    JSONObject devices = obj.optJSONObject("devices");
                    if (devices != null) {
                        JSONObject dev = devices.optJSONObject(cid);
                        if (dev != null) {
                            return "approved".equalsIgnoreCase(dev.optString("status", ""));
                        }
                        return false;
                    }
                }
            } catch (Exception ignored) {
            }
        }

        return false;
    }

    private List<String> extractDayFoldersFromYandexCache(JSONObject cacheJson, String lineName, String basePath, String pattern) {
        if (cacheJson == null) return null;
        JSONArray linesArr = cacheJson.optJSONArray("lines");
        if (linesArr == null || linesArr.length() == 0) return null;

        String normBase = normalizePathForCompare(basePath);
        String normLineName = lineName != null ? lineName.trim().toLowerCase(Locale.ROOT) : "";
        String lineFolderHint = extractLineFolderHint(basePath, pattern);

        List<String> matchedFolders = new ArrayList<>();
        Set<String> seen = new HashSet<>();

        for (int i = 0; i < linesArr.length(); i++) {
            JSONObject entry = linesArr.optJSONObject(i);
            if (entry == null) continue;
            String entryDir = normalizePathForCompare(entry.optString("directory", ""));
            String entryName = entry.optString("name", "").trim().toLowerCase(Locale.ROOT);

            boolean matches = false;
            if (!normBase.isEmpty() && !entryDir.isEmpty()) {
                if (entryDir.equals(normBase) || entryDir.startsWith(normBase + "/") || normBase.startsWith(entryDir + "/")) {
                    matches = true;
                }
            }
            if (!matches && !lineFolderHint.isEmpty() && entryDir.contains("/" + lineFolderHint + "/")) {
                matches = true;
            }
            if (!matches && !normLineName.isEmpty() && (entryName.equals(normLineName) || entryName.contains(normLineName))) {
                matches = true;
            }

            if (matches) {
                JSONArray blocks = entry.optJSONArray("blocks");
                if (blocks != null) {
                    for (int j = 0; j < blocks.length(); j++) {
                        JSONObject b = blocks.optJSONObject(j);
                        if (b == null) continue;
                        String fn = b.optString("folder_name", "").trim();
                        if (!fn.isEmpty() && seen.add(fn.toLowerCase(Locale.ROOT))) {
                            matchedFolders.add(fn);
                        }
                    }
                }
            }
        }
        return matchedFolders.isEmpty() ? null : matchedFolders;
    }

    private String normalizePathForCompare(String p) {
        if (p == null) return "";
        return p.trim().replace('\\', '/').replaceAll("/+$", "").toLowerCase(Locale.ROOT);
    }

    private String extractLineFolderHint(String basePath, String pattern) {
        String candidate = normalizePathForCompare(basePath);
        if (candidate.isEmpty()) return "";
        String[] parts = candidate.split("/");
        for (int i = parts.length - 1; i >= 0; i--) {
            String seg = parts[i].trim();
            if (seg.isEmpty()) continue;
            if (getMonthIndexFromName(seg) >= 0) continue;
            if (seg.matches("^20\\d{2}$")) continue;
            return seg;
        }
        return "";
    }

    // ==================== УВЕДОМЛЕНИЯ О НОВЫХ СМЕНАХ ====================

    private static class NewDayEvent {
        final int lineIdx;
        final String lineName;
        final String folderName;
        final long ts;

        NewDayEvent(int lineIdx, String lineName, String folderName, long ts) {
            this.lineIdx = lineIdx;
            this.lineName = lineName;
            this.folderName = folderName;
            this.ts = ts;
        }
    }

    private void appendAndShowUnifiedNotification(Context ctx, SharedPreferences prefs, List<NewDayEvent> newEvents) {
        if (Build.VERSION.SDK_INT >= 33) {
            if (ContextCompat.checkSelfPermission(ctx, "android.permission.POST_NOTIFICATIONS")
                    != PackageManager.PERMISSION_GRANTED) {
                return;
            }
        }

        ensureNotificationChannel(ctx);

        JSONArray pending = loadPendingArray(prefs);
        boolean hadPrevious = pending.length() > 0;

        Set<String> dedup = new HashSet<>();
        for (int i = 0; i < pending.length(); i++) {
            JSONObject o = pending.optJSONObject(i);
            if (o != null) {
                dedup.add(o.optInt("lineIdx", -1) + "|" + o.optString("folderName", "").toLowerCase(Locale.ROOT));
            }
        }

        for (NewDayEvent ev : newEvents) {
            String key = ev.lineIdx + "|" + ev.folderName.toLowerCase(Locale.ROOT);
            if (dedup.contains(key)) continue;
            dedup.add(key);
            try {
                JSONObject o = new JSONObject();
                o.put("lineIdx", ev.lineIdx);
                o.put("lineName", ev.lineName);
                o.put("folderName", ev.folderName);
                o.put("ts", ev.ts);
                pending.put(o);
            } catch (Exception ignored) {
            }
        }

        prefs.edit().putString(KEY_PENDING_DAYS, pending.toString()).apply();
        appendNotificationHistory(prefs, newEvents);

        int count = pending.length();
        if (count == 0) return;

        long now = System.currentTimeMillis();
        long lastAlertMs = prefs.getLong(KEY_LAST_ALERT_MS, 0L);
        boolean silentUpdate = hadPrevious && (now - lastAlertMs < 15 * 60 * 1000L);
        if (!silentUpdate) {
            prefs.edit().putLong(KEY_LAST_ALERT_MS, now).apply();
        }

        String title;
        String summaryText;
        NotificationCompat.InboxStyle inboxStyle = new NotificationCompat.InboxStyle();

        int firstLineIdx = -1;
        List<String> inlineParts = new ArrayList<>();

        for (int i = 0; i < count; i++) {
            JSONObject o = pending.optJSONObject(i);
            if (o == null) continue;
            int lIdx = o.optInt("lineIdx", 0);
            String lName = o.optString("lineName", "Линия");
            String fName = o.optString("folderName", "");
            if (firstLineIdx < 0) firstLineIdx = lIdx;
            inlineParts.add(lName + ": " + fName);
            inboxStyle.addLine(lName + " — смена " + fName);
        }

        if (count == 1) {
            JSONObject single = pending.optJSONObject(0);
            String lName = single != null ? single.optString("lineName", "Линия") : "Линия";
            String fName = single != null ? single.optString("folderName", "") : "";
            title = "Новая смена: " + lName;
            summaryText = "Появилась смена " + fName;
        } else {
            title = "Новые смены на производстве (" + count + ")";
            summaryText = joinStrings(" • ", inlineParts);
            inboxStyle.setBigContentTitle(title);
        }

        Intent openIntent = new Intent(ctx, MainActivity.class);
        openIntent.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        if (firstLineIdx >= 0) {
            openIntent.putExtra(EXTRA_OPEN_LINE_IDX, firstLineIdx);
        }

        PendingIntent contentPendingIntent = PendingIntent.getActivity(
                ctx,
                NOTIFICATION_ID,
                openIntent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE
        );

        Intent dismissIntent = new Intent(ctx, NotificationDismissReceiver.class);
        PendingIntent deletePendingIntent = PendingIntent.getBroadcast(
                ctx,
                NOTIFICATION_ID + 1,
                dismissIntent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE
        );

        NotificationCompat.Builder builder = new NotificationCompat.Builder(ctx, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_stat_monitoring)
                .setColor(Color.parseColor("#E07A22"))
                .setContentTitle(title)
                .setContentText(summaryText)
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setCategory(NotificationCompat.CATEGORY_STATUS)
                .setAutoCancel(true)
                .setOnlyAlertOnce(silentUpdate)
                .setContentIntent(contentPendingIntent)
                .setDeleteIntent(deletePendingIntent);

        if (count > 1) {
            builder.setStyle(inboxStyle);
        }

        NotificationManagerCompat.from(ctx).notify(NOTIFICATION_ID, builder.build());
    }

    private void scheduleFollowUpCheck(Context ctx) {
        Constraints constraints = new Constraints.Builder()
                .setRequiredNetworkType(NetworkType.CONNECTED)
                .build();

        OneTimeWorkRequest followUp = new OneTimeWorkRequest.Builder(NewDayWorker.class)
                .setInitialDelay(6, TimeUnit.MINUTES)
                .setConstraints(constraints)
                .build();

        WorkManager.getInstance(ctx).enqueueUniqueWork(
                FOLLOWUP_WORK_NAME,
                ExistingWorkPolicy.REPLACE,
                followUp
        );
    }

    private List<String> fetchCurrentDayFolders(String serverUrl, String basePath) {
        try {
            JSONObject info = requestFilesApi(serverUrl, basePath);
            if (info == null) return null;

            List<DirItem> dirs = extractDirs(info);
            String ownName = baseName(basePath);
            int ownMonthIdx = getMonthIndexFromName(ownName);

            List<DirItem> targetDirs = dirs;

            String parentPath = info.optString("parent_path", "");
            if (ownMonthIdx >= 0 && !parentPath.isEmpty()) {
                JSONObject parentInfo = requestFilesApi(serverUrl, parentPath);
                if (parentInfo != null) {
                    List<DirItem> parentDirs = extractDirs(parentInfo);
                    int bestMonthIdx = ownMonthIdx;
                    String bestMonthPath = basePath;
                    for (DirItem d : parentDirs) {
                        int mIdx = getMonthIndexFromName(d.name);
                        if (mIdx > bestMonthIdx) {
                            bestMonthIdx = mIdx;
                            bestMonthPath = d.path;
                        }
                    }
                    if (!bestMonthPath.equals(basePath)) {
                        JSONObject newerInfo = requestFilesApi(serverUrl, bestMonthPath);
                        if (newerInfo != null) {
                            targetDirs = extractDirs(newerInfo);
                        }
                    }
                }
            } else {
                int bestMonthIdx = -1;
                String bestMonthPath = null;
                for (DirItem d : dirs) {
                    int mIdx = getMonthIndexFromName(d.name);
                    if (mIdx > bestMonthIdx) {
                        bestMonthIdx = mIdx;
                        bestMonthPath = d.path;
                    }
                }
                if (bestMonthPath != null) {
                    JSONObject monthInfo = requestFilesApi(serverUrl, bestMonthPath);
                    if (monthInfo != null) {
                        targetDirs = extractDirs(monthInfo);
                    }
                }
            }

            List<String> result = new ArrayList<>();
            for (DirItem d : targetDirs) {
                if (!d.name.isEmpty()) {
                    result.add(d.name);
                }
            }
            return result;
        } catch (Exception e) {
            return null;
        }
    }

    private static class DirItem {
        final String name;
        final String path;

        DirItem(String name, String path) {
            this.name = name;
            this.path = path;
        }
    }

    private List<DirItem> extractDirs(JSONObject info) {
        List<DirItem> list = new ArrayList<>();
        JSONArray items = info.optJSONArray("items");
        if (items == null) return list;
        for (int i = 0; i < items.length(); i++) {
            JSONObject item = items.optJSONObject(i);
            if (item != null && item.optBoolean("is_directory", false)) {
                String n = item.optString("name", "").trim();
                String p = item.optString("path", "").trim();
                if (!n.isEmpty() && !p.isEmpty()) {
                    list.add(new DirItem(n, p));
                }
            }
        }
        return list;
    }

    private JSONObject requestFilesApi(String serverUrl, String path) {
        HttpURLConnection conn = null;
        try {
            String encoded = URLEncoder.encode(path, "UTF-8");
            URL url = new URL(serverUrl + "api/files?path=" + encoded);
            conn = (HttpURLConnection) url.openConnection();
            conn.setRequestMethod("GET");
            conn.setConnectTimeout(8000);
            conn.setReadTimeout(10000);

            if (conn.getResponseCode() != 200) return null;

            StringBuilder sb = new StringBuilder();
            try (BufferedReader br = new BufferedReader(
                    new InputStreamReader(conn.getInputStream(), StandardCharsets.UTF_8))) {
                String line;
                while ((line = br.readLine()) != null) sb.append(line);
            }
            JSONObject json = new JSONObject(sb.toString());
            if (json.has("error") && !json.isNull("error")) return null;
            return json;
        } catch (Exception e) {
            return null;
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    private String resolveMacros(String pattern) {
        Calendar cal = Calendar.getInstance();
        int year = cal.get(Calendar.YEAR);
        int monthIdx = cal.get(Calendar.MONTH);
        String monthName = MONTHS_RU[monthIdx];
        String monthNum = String.format(Locale.US, "%02d", monthIdx + 1);
        return pattern
                .replace("{YEAR}", String.valueOf(year))
                .replace("{MONTH}", monthName)
                .replace("{MONTH_NUM}", monthNum);
    }

    private int getMonthIndexFromName(String name) {
        if (name == null) return -1;
        String n = name.toLowerCase(Locale.ROOT).trim();
        if (n.matches("^\\d{1,2}[.\\-]\\d{1,2}.*") || n.matches(".*\\d{4}-\\d{2}-\\d{2}.*")) {
            return -1;
        }
        for (int i = 0; i < 12; i++) {
            Matcher m = MONTH_RE[i].matcher(n);
            if (m.find()) {
                int start = m.start();
                if (start == 0 || !Character.isLetter(n.charAt(start - 1))) {
                    return i;
                }
            }
        }
        Matcher num = Pattern.compile("^(\\d{1,2})(?!\\d)").matcher(n);
        if (num.find()) {
            try {
                int v = Integer.parseInt(num.group(1));
                if (v >= 1 && v <= 12) return v - 1;
            } catch (Exception ignored) {
            }
        }
        return -1;
    }

    private String baseName(String path) {
        if (path == null) return "";
        String[] parts = path.split("[\\\\/]");
        for (int i = parts.length - 1; i >= 0; i--) {
            if (!parts[i].trim().isEmpty()) return parts[i].trim();
        }
        return "";
    }

    private static JSONArray loadPendingArray(SharedPreferences prefs) {
        String raw = prefs.getString(KEY_PENDING_DAYS, "[]");
        try {
            return new JSONArray(raw);
        } catch (Exception e) {
            return new JSONArray();
        }
    }

    public static Set<String> loadStringSet(SharedPreferences prefs, String key) {
        Set<String> set = new HashSet<>();
        String raw = prefs.getString(key, "[]");
        try {
            JSONArray arr = new JSONArray(raw);
            for (int i = 0; i < arr.length(); i++) {
                String v = arr.optString(i, "");
                if (!v.isEmpty()) set.add(v);
            }
        } catch (Exception ignored) {
        }
        return set;
    }

    public static void saveStringSet(SharedPreferences prefs, String key, Set<String> set) {
        List<String> list = new ArrayList<>(set);
        Collections.sort(list);
        JSONArray arr = new JSONArray();
        for (String s : list) arr.put(s);
        prefs.edit().putString(key, arr.toString()).apply();
    }

    public static void ensureNotificationChannel(Context ctx) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationManager nm = ctx.getSystemService(NotificationManager.class);
            if (nm != null) {
                if (nm.getNotificationChannel(CHANNEL_ID) == null) {
                    NotificationChannel channel = new NotificationChannel(
                            CHANNEL_ID,
                            "Новые смены на производстве",
                            NotificationManager.IMPORTANCE_HIGH
                    );
                    channel.setDescription("Уведомления о появлении новых смен на производстве");
                    nm.createNotificationChannel(channel);
                }
                if (nm.getNotificationChannel(URGENT_CHANNEL_ID) == null) {
                    NotificationChannel urgentCh = new NotificationChannel(
                            URGENT_CHANNEL_ID,
                            "Срочные объявления",
                            NotificationManager.IMPORTANCE_HIGH
                    );
                    urgentCh.setDescription("Срочные оповещения от администрации");
                    urgentCh.enableLights(true);
                    urgentCh.setLightColor(Color.RED);
                    urgentCh.enableVibration(true);
                    nm.createNotificationChannel(urgentCh);
                }
            }
        }
    }

    public static boolean isAndroidTvContext(Context ctx) {
        if (ctx == null) return false;
        try {
            UiModeManager um = (UiModeManager) ctx.getSystemService(Context.UI_MODE_SERVICE);
            if (um != null && um.getCurrentModeType() == Configuration.UI_MODE_TYPE_TELEVISION) {
                return true;
            }
        } catch (Exception ignored) {
        }
        try {
            PackageManager pm = ctx.getPackageManager();
            if (pm != null) {
                if (pm.hasSystemFeature(PackageManager.FEATURE_LEANBACK)
                        || pm.hasSystemFeature(PackageManager.FEATURE_TELEVISION)) {
                    return true;
                }
                if (!pm.hasSystemFeature(PackageManager.FEATURE_TOUCHSCREEN)) {
                    return true;
                }
            }
        } catch (Exception ignored) {
        }
        return false;
    }

    private static JSONObject fetchUiConfigFromLocalServer(String serverUrl) {
        if (serverUrl == null || serverUrl.trim().isEmpty()) return null;
        HttpURLConnection conn = null;
        try {
            URL url = new URL(ServerDiscovery.normalizeBaseUrl(serverUrl) + "api/ui-config");
            conn = (HttpURLConnection) url.openConnection();
            conn.setRequestMethod("GET");
            conn.setConnectTimeout(3500);
            conn.setReadTimeout(4500);
            if (conn.getResponseCode() != 200) return null;
            StringBuilder sb = new StringBuilder();
            try (BufferedReader br = new BufferedReader(
                    new InputStreamReader(conn.getInputStream(), StandardCharsets.UTF_8))) {
                String line;
                while ((line = br.readLine()) != null) sb.append(line);
            }
            return new JSONObject(sb.toString());
        } catch (Exception ignored) {
            return null;
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    private static void checkUrgentBroadcastInBackground(
            Context ctx,
            SharedPreferences prefs,
            String serverUrl,
            String yandexToken,
            JSONObject yandexCache
    ) {
        if (ctx == null || prefs == null || isAndroidTvContext(ctx)) return;
        try {
            JSONObject uiObj = null;
            if (serverUrl != null && !serverUrl.trim().isEmpty()) {
                uiObj = fetchUiConfigFromLocalServer(serverUrl);
            }
            if (uiObj == null && yandexToken != null && !yandexToken.trim().isEmpty()) {
                try {
                    String rawUi = YandexDiskClient.downloadStringOrThrow("app:/ui_config.json", yandexToken.trim());
                    if (rawUi != null && !rawUi.trim().isEmpty()) {
                        uiObj = new JSONObject(rawUi);
                    }
                } catch (Exception ignored) {
                }
            }
            JSONObject bc = null;
            if (uiObj != null) {
                bc = uiObj.optJSONObject("broadcast_banner");
                if (bc == null && uiObj.optJSONObject("ui_config") != null) {
                    bc = uiObj.optJSONObject("ui_config").optJSONObject("broadcast_banner");
                }
            }
            if (bc == null && yandexCache != null) {
                bc = yandexCache.optJSONObject("broadcast_banner");
                if (bc == null && yandexCache.optJSONObject("ui_config") != null) {
                    bc = yandexCache.optJSONObject("ui_config").optJSONObject("broadcast_banner");
                }
            }
            if (bc == null) return;

            String style = bc.optString("style", "info").trim().toLowerCase(Locale.ROOT);
            if (!"urgent".equals(style)) return;

            boolean phoneEnabled = bc.optBoolean("enabled", false);
            JSONObject phoneObj = bc.optJSONObject("phone");
            if (phoneObj != null) {
                phoneEnabled = phoneObj.optBoolean("enabled", phoneEnabled);
            }
            if (!phoneEnabled) return;

            String msg = bc.optString("message", "").trim();
            JSONArray media = bc.optJSONArray("media");
            boolean hasMedia = media != null && media.length() > 0;
            if (msg.isEmpty() && !hasMedia) return;

            long updatedTs = bc.optLong("updated_ts", 0L);
            String dedupeKey = updatedTs + "|" + msg;
            String bodyText = msg.isEmpty() ? "Срочное оповещение (фото/видео/PDF)" : msg;
            long tsMs = updatedTs > 0 ? updatedTs * 1000L : System.currentTimeMillis();
            showUrgentBroadcastNotificationIfNeeded(ctx, prefs, bodyText, dedupeKey, tsMs);
        } catch (Exception ignored) {
        }
    }

    public static void showUrgentBroadcastNotificationIfNeeded(
            Context ctx,
            SharedPreferences prefs,
            String message,
            String dedupeKey,
            long tsMs
    ) {
        if (ctx == null || prefs == null || isAndroidTvContext(ctx)) return;
        String cleanKey = (dedupeKey != null) ? dedupeKey.trim() : "";
        if (cleanKey.isEmpty()) return;

        String prevKey = prefs.getString(KEY_LAST_URGENT_BC_KEY, "");
        if (cleanKey.equals(prevKey)) {
            return;
        }
        prefs.edit().putString(KEY_LAST_URGENT_BC_KEY, cleanKey).apply();

        String body = (message != null && !message.trim().isEmpty())
                ? message.trim()
                : "Срочное оповещение от администрации";
        long whenMs = tsMs > 0 ? tsMs : System.currentTimeMillis();

        try {
            String raw = prefs.getString(MainActivity.KEY_NOTIF_HISTORY, "[]");
            JSONArray existing = new JSONArray(raw != null ? raw : "[]");
            JSONArray updated = new JSONArray();
            String histId = "bc_" + cleanKey;
            JSONObject item = new JSONObject();
            item.put("id", histId);
            item.put("title", "Срочное объявление");
            item.put("body", body);
            item.put("kind", "urgent");
            item.put("ts", whenMs);
            updated.put(item);
            for (int i = 0; i < existing.length() && updated.length() < 100; i++) {
                JSONObject prev = existing.optJSONObject(i);
                if (prev == null) continue;
                if (histId.equals(prev.optString("id", ""))) continue;
                updated.put(prev);
            }
            prefs.edit().putString(MainActivity.KEY_NOTIF_HISTORY, updated.toString()).apply();
        } catch (Exception ignored) {
        }

        ensureNotificationChannel(ctx);

        if (Build.VERSION.SDK_INT >= 33) {
            if (ContextCompat.checkSelfPermission(ctx, "android.permission.POST_NOTIFICATIONS")
                    != PackageManager.PERMISSION_GRANTED) {
                return;
            }
        }

        Intent openIntent = new Intent(ctx, MainActivity.class);
        openIntent.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        int piFlags = PendingIntent.FLAG_UPDATE_CURRENT;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            piFlags |= PendingIntent.FLAG_IMMUTABLE;
        }
        PendingIntent contentPendingIntent = PendingIntent.getActivity(ctx, 210, openIntent, piFlags);

        NotificationCompat.Builder builder = new NotificationCompat.Builder(ctx, URGENT_CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_stat_monitoring)
                .setColor(Color.parseColor("#EF4444"))
                .setContentTitle("Срочное объявление")
                .setContentText(body)
                .setStyle(new NotificationCompat.BigTextStyle().bigText(body))
                .setPriority(NotificationCompat.PRIORITY_MAX)
                .setCategory(NotificationCompat.CATEGORY_MESSAGE)
                .setDefaults(NotificationCompat.DEFAULT_ALL)
                .setAutoCancel(true)
                .setContentIntent(contentPendingIntent);

        NotificationManagerCompat.from(ctx).notify(URGENT_NOTIFICATION_ID, builder.build());
    }

    private static void checkDispatchedUpdateInBackground(
            Context ctx,
            SharedPreferences prefs,
            String serverUrl
    ) {
        if (ctx == null || prefs == null) return;
        try {
            JSONObject wrapper = AppUpdater.fetchUpdatesManifestBlocking(ctx, prefs, serverUrl);
            if (wrapper == null) return;
            JSONObject cmd = wrapper.optJSONObject("pending_command");
            if (cmd == null) {
                String cid = DeviceIdentity.getOrCreateStableClientId(ctx, prefs);
                cmd = AppUpdater.resolvePendingCommandForClient(wrapper.optJSONObject("manifest"), cid);
            }
            if (cmd == null) return;

            String cmdId = cmd.optString("command_id", "").trim();
            int targetVc = cmd.optInt("version_code", 0);
            int curVc = AppUpdater.getPackageVersionCode(ctx);
            if (targetVc <= 0 || targetVc == curVc) return;

            String handled = prefs.getString(AppUpdater.PREF_HANDLED_CMD_ID, "");
            String notified = prefs.getString(KEY_LAST_NOTIFIED_CMD_ID, "");
            if (!cmdId.isEmpty() && (cmdId.equals(handled) || cmdId.equals(notified))) {
                return;
            }
            if (!cmdId.isEmpty()) {
                prefs.edit().putString(KEY_LAST_NOTIFIED_CMD_ID, cmdId).apply();
            }

            ensureNotificationChannel(ctx);
            if (Build.VERSION.SDK_INT >= 33) {
                if (ContextCompat.checkSelfPermission(ctx, "android.permission.POST_NOTIFICATIONS")
                        != PackageManager.PERMISSION_GRANTED) {
                    return;
                }
            }

            String tag = cmd.optString("tag", "#" + targetVc);
            String title = (targetVc < curVc)
                    ? ("Откат версии " + tag)
                    : ("Обновление от сервера: " + tag);
            String body = "Нажмите, чтобы скачать APK (" + tag + ") с сервера или Яндекс Диска и установить.";

            Intent updIntent = new Intent(ctx, RecoveryActivity.class);
            updIntent.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
            updIntent.putExtra(EXTRA_AUTO_UPDATE_CMD, cmd.toString());
            int piFlags = PendingIntent.FLAG_UPDATE_CURRENT;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                piFlags |= PendingIntent.FLAG_IMMUTABLE;
            }
            PendingIntent pi = PendingIntent.getActivity(ctx, 211, updIntent, piFlags);

            NotificationCompat.Builder builder = new NotificationCompat.Builder(ctx, URGENT_CHANNEL_ID)
                    .setSmallIcon(R.drawable.ic_stat_monitoring)
                    .setColor(Color.parseColor("#E07A22"))
                    .setContentTitle(title)
                    .setContentText(body)
                    .setStyle(new NotificationCompat.BigTextStyle().bigText(body))
                    .setPriority(NotificationCompat.PRIORITY_HIGH)
                    .setCategory(NotificationCompat.CATEGORY_STATUS)
                    .setAutoCancel(true)
                    .setContentIntent(pi);

            NotificationManagerCompat.from(ctx).notify(UPDATE_NOTIFICATION_ID, builder.build());
        } catch (Exception ignored) {
        }
    }

    public static void clearPendingNotifications(Context ctx) {
        SharedPreferences prefs = ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        prefs.edit()
                .remove(KEY_PENDING_DAYS)
                .remove(KEY_LAST_ALERT_MS)
                .apply();
        NotificationManagerCompat.from(ctx).cancel(NOTIFICATION_ID);
    }

    public static void appendNotificationHistory(SharedPreferences prefs, List<NewDayEvent> events) {
        if (prefs == null || events == null || events.isEmpty()) return;
        try {
            String raw = prefs.getString(MainActivity.KEY_NOTIF_HISTORY, "[]");
            JSONArray existing = new JSONArray(raw != null ? raw : "[]");
            JSONArray updated = new JSONArray();
            Set<String> seenIds = new HashSet<>();

            for (NewDayEvent ev : events) {
                if (ev == null) continue;
                String folder = ev.folderName != null ? ev.folderName.trim() : "";
                String id = "day_" + ev.lineIdx + "_" + folder + "_" + (ev.ts / 60000L);
                if (seenIds.contains(id)) continue;
                seenIds.add(id);
                JSONObject item = new JSONObject();
                item.put("id", id);
                item.put("title", "Новая смена: " + (ev.lineName != null ? ev.lineName : "Линия"));
                item.put("body", "Появилась смена " + folder);
                item.put("kind", "new_day");
                item.put("ts", ev.ts > 0 ? ev.ts : System.currentTimeMillis());
                updated.put(item);
            }

            for (int i = 0; i < existing.length() && updated.length() < 100; i++) {
                JSONObject prev = existing.optJSONObject(i);
                if (prev == null) continue;
                String pid = prev.optString("id", "");
                if (!pid.isEmpty() && seenIds.contains(pid)) continue;
                if (!pid.isEmpty()) seenIds.add(pid);
                updated.put(prev);
            }

            prefs.edit().putString(MainActivity.KEY_NOTIF_HISTORY, updated.toString()).apply();
        } catch (Exception ignored) {
        }
    }

    private static String joinStrings(String delimiter, List<String> items) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < items.size(); i++) {
            if (i > 0) sb.append(delimiter);
            sb.append(items.get(i));
        }
        return sb.toString();
    }
}
