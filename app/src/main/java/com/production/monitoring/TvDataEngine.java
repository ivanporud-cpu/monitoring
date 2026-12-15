package com.production.monitoring;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Build;
import android.util.LruCache;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Collections;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TimeZone;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Нативный движок данных, синхронизации, авторизации, весов, погоды, оповещений и CSV для Android TV.
 * Работает полностью в фоновых потоках без WebView и localStorage.
 */
public class TvDataEngine {

    public static final int LINE_COUNT = 3;
    public static final String[] DEFAULT_LINE_NAMES = {"Основная линия", "Не стандарт", "Ламинация"};
    public static final String[] DEFAULT_LINE_SUFFIXES = {"Мурат Стандарт", "Мурат Нестандарт", "Ламинация"};
    public static final double[][] DEFAULT_WEIGHTS = {
            {0.67, 0.92, 0.44, 0.0},
            {0.40, 1.85, 0.50, 0.0},
            {0.95, 1.17, 0.52, 0.0}
    };

    private static final String KEY_TV_SETTINGS_JSON = "tv_native_settings_v1";
    private static final String KEY_TV_WEIGHTS_JSON = "tv_native_weights_v1";
    private static final String KEY_TV_WEIGHTS_TS = "tv_native_weights_ts_v1";
    private static final String KEY_TV_HOLIDAY_RAW = "tv_native_holiday_raw_v1";
    private static final String KEY_TV_HOLIDAY_TS = "tv_native_holiday_ts_v1";
    private static final String KEY_TV_BROADCAST_JSON = "tv_native_broadcast_v1";
    private static final String KEY_TV_BROADCAST_CYCLE = "tv_native_bc_cycle_v1";
    private static final TimeZone TZ_SARATOV = TimeZone.getTimeZone("Europe/Saratov");

    private static final String[] MONTHS_RU = {
            "январь", "февраль", "март", "апрель", "май", "июнь",
            "июль", "август", "сентябрь", "октябрь", "ноябрь", "декабрь"
    };

    private static final Pattern PAT_ISO_DATE = Pattern.compile("(\\d{4})-(\\d{2})-(\\d{2})");
    private static final Pattern PAT_DMY4 = Pattern.compile("(?<!\\d)(\\d{1,2})[.\\-](\\d{1,2})[.\\-](\\d{4})(?!\\d)");
    private static final Pattern PAT_DMY2 = Pattern.compile("(?<!\\d)(\\d{1,2})\\.(\\d{1,2})\\.(\\d{2})(?!\\d)");
    private static final Pattern PAT_DM = Pattern.compile("(?<!\\d)(\\d{1,2})\\.(\\d{1,2})(?!\\d)");
    private static final Pattern PAT_YEAR_PATH = Pattern.compile("(?:^|[\\\\/])(20\\d{2})(?=[\\\\/]|$)");

    public static final class WindowCalcResult {
        public final int windows;
        public final int zap;

        public WindowCalcResult(int windows, int zap) {
            this.windows = windows;
            this.zap = zap;
        }
    }

    public static final class ShiftFileItem {
        public String filename = "";
        public String fileKey = "";
        public String filePath = "";
        public int imposts = 0;
        public int sashes = 0;
        public int frames = 0;
        public List<String> orders = new ArrayList<>();
    }

    public static final class ShiftBlock {
        public String folderName = "";
        public String lineName = "";
        public int lineIndex = 0;
        public String sourcePath = "";
        public String packId = "";
        public String weekday = "";
        public String fullWeekday = "";
        public String dayNight = "";
        public boolean processed = true;
        public boolean isLaminated = false;
        public String error = "";
        public long dateMs = 0L;
        public int imposts = 0;
        public int sashes = 0;
        public int frames = 0;
        public int zap = 0;
        public List<ShiftFileItem> files = new ArrayList<>();
    }

    public static final class BroadcastMediaItem {
        public String name = "";
        public String type = "image"; // image, video, pdf
        public String path = "";
        public String url = "";
        public int durationSec = 8;
        public boolean enabled = true;
    }

    public static final class BroadcastState {
        public boolean enabled = false;
        public boolean fullscreen = true;
        public String message = "";
        public String style = "info"; // info, warning, urgent
        public int fontSize = 28;
        public int slideDurationSec = 8;
        public String mode = "always"; // always, interval, daily
        public int intervalMin = 60;
        public int durationMin = 10;
        public String dailyTimes = "11:00";
        public long updatedTs = 0L;
        public List<BroadcastMediaItem> media = new ArrayList<>();
        public List<String> allMediaNames = new ArrayList<>();
    }

    public static final class BroadcastEval {
        public boolean active = false;
        public String windowId = "";
    }

    public static final class AuthState {
        public String status = "unregistered"; // approved, pending, blocked, rejected, unregistered
        public String employeeName = "";
        public String department = "";
        public String firstName = "";
        public String lastName = "";
        public String reason = "";
        public long verifiedAt = 0L;
    }

    public static final class DailyWeather {
        public String isoDate = "";
        public String condition = "clear";
        public String conditionRu = "Ясно";
        public Integer tempMaxC = null;
        public Integer tempMinC = null;
        public int windMs = 0;
    }

    public static final class WeatherState {
        public String condition = "clear";
        public String conditionRu = "Ясно";
        public Integer tempC = null;
        public int windMs = 0;
        public String timeOfDay = "day";
        public String season = "summer";
        public int sunriseMin = -1;
        public int sunsetMin = -1;
        public double moonPhase01 = 0.5;
        public String moonPhaseRu = "";
    }

    public static final class TvSettings {
        public String[] lineNames = {DEFAULT_LINE_NAMES[0], DEFAULT_LINE_NAMES[1], DEFAULT_LINE_NAMES[2]};
        public String[] lineDirs = {"", "", ""};
        public boolean autoSwitchEnabled = true;
        public int switchIntervalSec = 30;
        public int refreshIntervalMin = 10;
        public int blockLimit = 20;
        public boolean showChart = false;
        public boolean autoScrollTiles = true;
        public boolean autoThemeByTime = true;
        public int scalePercent = 100;
        public int fontDateTitle = 20;
        public int fontWeekday = 17;
        public int fontLineName = 13;
        public int fontCountValue = 18;
    }

    private final Context context;
    private final SharedPreferences prefs;
    public final boolean isTvDevice;
    public final TvSettings settings = new TvSettings();
    public final double[][] weights = new double[LINE_COUNT][4];
    public final List<List<ShiftBlock>> blocksByLine = new CopyOnWriteArrayList<>();
    public final long[] lastScanMs = new long[LINE_COUNT];
    public final WeatherState weather = new WeatherState();
    public final ConcurrentHashMap<String, DailyWeather> dailyWeatherByDate = new ConcurrentHashMap<>();
    public final AuthState auth = new AuthState();

    public volatile String lastDataSource = "yandex";
    public volatile String lastUpdatedLabel = "";
    public volatile long weightsUpdatedTs = 0L;
    public volatile long holidayUpdatedTs = 0L;
    public volatile String holidayRaw = "none";
    public volatile String holidayEffective = "none";
    public volatile BroadcastState broadcast = new BroadcastState();

    private final LruCache<String, JSONObject> packCache = new LruCache<>(8);
    private final LruCache<String, String> csvCache = new LruCache<>(60);

    // Состояние цикла interval-оповещения
    private String bcCycleSig = "";
    private String bcCyclePhase = "showing";
    private long bcCyclePhaseStartMs = 0L;
    private int bcCycleRunSeq = 0;

    public TvDataEngine(Context context, SharedPreferences prefs) {
        this.context = context.getApplicationContext();
        this.prefs = prefs;
        this.isTvDevice = NewDayWorker.isAndroidTvContext(this.context);
        for (int i = 0; i < LINE_COUNT; i++) {
            System.arraycopy(DEFAULT_WEIGHTS[i], 0, weights[i], 0, 4);
            blocksByLine.add(Collections.emptyList());
        }
        loadSettings();
        syncNotificationWorkerConfig();
        loadSavedWeights();
        loadSavedHolidayAndBroadcast();
        loadSavedAuth();
        loadCachedBlocksFromDisk();
        updateTimeOfDayAndSeason();
    }

    public String getYandexToken() {
        String t = prefs.getString(NewDayWorker.KEY_YANDEX_TOKEN, YandexDiskClient.DEFAULT_YANDEX_TOKEN);
        return (t == null || t.trim().isEmpty()) ? YandexDiskClient.DEFAULT_YANDEX_TOKEN : t.trim();
    }

    public boolean isYandexEnabled() {
        return prefs.getBoolean(NewDayWorker.KEY_YANDEX_ENABLED, true);
    }

    public String getServerBaseUrl() {
        return ServerDiscovery.normalizeBaseUrl(prefs.getString(ServerDiscovery.KEY_SERVER_URL, ""));
    }

    public String getClientId() {
        return DeviceIdentity.getOrCreateStableClientId(context, prefs);
    }

    public List<Integer> getConfiguredLineIndexes() {
        List<Integer> list = new ArrayList<>();
        for (int i = 0; i < LINE_COUNT; i++) {
            if (settings.lineNames[i] != null && !settings.lineNames[i].trim().isEmpty()) {
                list.add(i);
            }
        }
        if (list.isEmpty()) list.add(0);
        return list;
    }

    public String getLineName(int idx) {
        if (idx < 0 || idx >= LINE_COUNT) return DEFAULT_LINE_NAMES[0];
        String n = settings.lineNames[idx];
        return (n != null && !n.trim().isEmpty()) ? n.trim() : DEFAULT_LINE_NAMES[idx];
    }

    // ==================== НАСТРОЙКИ И КЭШ ====================

    public void loadSettings() {
        String raw = prefs.getString(KEY_TV_SETTINGS_JSON, "");
        if (raw == null || raw.isEmpty()) return;
        try {
            JSONObject o = new JSONObject(raw);
            JSONArray names = o.optJSONArray("lineNames");
            if (names != null) {
                for (int i = 0; i < LINE_COUNT && i < names.length(); i++) {
                    settings.lineNames[i] = names.optString(i, DEFAULT_LINE_NAMES[i]);
                }
            }
            JSONArray dirs = o.optJSONArray("lineDirs");
            if (dirs != null) {
                for (int i = 0; i < LINE_COUNT && i < dirs.length(); i++) {
                    settings.lineDirs[i] = dirs.optString(i, "");
                }
            }
            settings.autoSwitchEnabled = o.optBoolean("autoSwitchEnabled", true);
            settings.switchIntervalSec = clamp(o.optInt("switchIntervalSec", 30), 5, 3600);
            settings.refreshIntervalMin = clamp(o.optInt("refreshIntervalMin", 10), 1, 1440);
            settings.blockLimit = clamp(o.optInt("blockLimit", 20), 1, 200);
            settings.showChart = o.optBoolean("showChart", false);
            settings.autoScrollTiles = o.optBoolean("autoScrollTiles", true);
            settings.autoThemeByTime = o.optBoolean("autoThemeByTime", true);
            settings.scalePercent = clamp(o.optInt("scalePercent", 100), 50, 200);
            settings.fontDateTitle = clamp(o.optInt("fontDateTitle", 20), 8, 40);
            settings.fontWeekday = clamp(o.optInt("fontWeekday", 17), 8, 40);
            settings.fontLineName = clamp(o.optInt("fontLineName", 13), 8, 40);
            settings.fontCountValue = clamp(o.optInt("fontCountValue", 18), 8, 40);
        } catch (Exception ignored) {
        }
    }

    public void saveSettings() {
        try {
            JSONObject o = new JSONObject();
            JSONArray names = new JSONArray();
            JSONArray dirs = new JSONArray();
            for (int i = 0; i < LINE_COUNT; i++) {
                names.put(settings.lineNames[i] != null ? settings.lineNames[i] : "");
                dirs.put(settings.lineDirs[i] != null ? settings.lineDirs[i] : "");
            }
            o.put("lineNames", names);
            o.put("lineDirs", dirs);
            o.put("autoSwitchEnabled", settings.autoSwitchEnabled);
            o.put("switchIntervalSec", settings.switchIntervalSec);
            o.put("refreshIntervalMin", settings.refreshIntervalMin);
            o.put("blockLimit", settings.blockLimit);
            o.put("showChart", settings.showChart);
            o.put("autoScrollTiles", settings.autoScrollTiles);
            o.put("autoThemeByTime", settings.autoThemeByTime);
            o.put("scalePercent", settings.scalePercent);
            o.put("fontDateTitle", settings.fontDateTitle);
            o.put("fontWeekday", settings.fontWeekday);
            o.put("fontLineName", settings.fontLineName);
            o.put("fontCountValue", settings.fontCountValue);
            prefs.edit().putString(KEY_TV_SETTINGS_JSON, o.toString()).apply();
        } catch (Exception ignored) {
        }
        syncNotificationWorkerConfig();
    }

    /**
     * Синхронизирует конфигурацию линий в формат SharedPreferences для фонового NewDayWorker.
     */
    public void syncNotificationWorkerConfig() {
        try {
            JSONArray newArr = new JSONArray();
            String[] newNames = new String[LINE_COUNT];
            String[] newPaths = new String[LINE_COUNT];
            for (int i = 0; i < LINE_COUNT; i++) {
                String name = getLineName(i);
                String path = settings.lineDirs[i] != null ? settings.lineDirs[i].trim() : "";
                newNames[i] = name;
                newPaths[i] = path;
                JSONObject item = new JSONObject();
                item.put("idx", i);
                item.put("name", name);
                item.put("path", path);
                item.put("pattern", "");
                newArr.put(item);
            }
            String newJson = newArr.toString();
            String oldJson = prefs.getString(NewDayWorker.KEY_LINES_CONFIG, "");
            if (newJson.equals(oldJson)) {
                return;
            }
            SharedPreferences.Editor ed = prefs.edit();
            if (oldJson != null && !oldJson.trim().isEmpty()) {
                try {
                    JSONArray oldArr = new JSONArray(oldJson);
                    Map<Integer, JSONObject> oldByIdx = new HashMap<>();
                    for (int i = 0; i < oldArr.length(); i++) {
                        JSONObject o = oldArr.optJSONObject(i);
                        if (o != null) {
                            oldByIdx.put(o.optInt("idx", i), o);
                        }
                    }
                    for (int i = 0; i < LINE_COUNT; i++) {
                        JSONObject oldObj = oldByIdx.get(i);
                        String oldName = oldObj != null ? oldObj.optString("name", "").trim() : "";
                        String oldPath = oldObj != null ? oldObj.optString("path", "").trim() : "";
                        if (!newNames[i].equals(oldName) || !newPaths[i].equals(oldPath)) {
                            ed.remove("known_days_" + i);
                            ed.putBoolean("baseline_ready_" + i, false);
                        }
                    }
                } catch (Exception ignored) {
                }
            }
            ed.putString(NewDayWorker.KEY_LINES_CONFIG, newJson);
            ed.apply();
        } catch (Exception ignored) {
        }
    }

    /**
     * Помечает уже загруженные в нативном режиме папки смен как известные для NewDayWorker,
     * чтобы при первом фоновом проходе не приходили ложные уведомления по старым сменам.
     */
    public void syncKnownFoldersForWorker() {
        try {
            for (int i = 0; i < LINE_COUNT; i++) {
                List<ShiftBlock> snap;
                try {
                    snap = new ArrayList<>(blocksByLine.get(i));
                } catch (Exception e) {
                    continue;
                }
                if (snap.isEmpty()) continue;

                String knownKey = "known_days_" + i;
                String baselineKey = "baseline_ready_" + i;
                Set<String> known = NewDayWorker.loadStringSet(prefs, knownKey);
                boolean changed = false;
                for (ShiftBlock b : snap) {
                    if (b == null || b.folderName == null) continue;
                    String norm = b.folderName.trim().toLowerCase(Locale.ROOT);
                    if (!norm.isEmpty() && known.add(norm)) {
                        changed = true;
                    }
                }
                boolean baselineReady = prefs.getBoolean(baselineKey, false);
                if (changed || !baselineReady) {
                    NewDayWorker.saveStringSet(prefs, knownKey, known);
                    prefs.edit().putBoolean(baselineKey, true).apply();
                }
            }
        } catch (Exception ignored) {
        }
    }

    private void loadSavedWeights() {
        weightsUpdatedTs = normTsMs(prefs.getLong(KEY_TV_WEIGHTS_TS, 0L));
        String raw = prefs.getString(KEY_TV_WEIGHTS_JSON, "");
        if (raw == null || raw.isEmpty()) return;
        try {
            applyWeightsArray(new JSONArray(raw), weightsUpdatedTs, false);
        } catch (Exception ignored) {
        }
    }

    public boolean applyWeightsArray(JSONArray arr, long remoteTsRaw, boolean persist) {
        if (arr == null || arr.length() == 0) return false;
        long remTs = normTsMs(remoteTsRaw);
        if (weightsUpdatedTs > 0 && remTs < weightsUpdatedTs) {
            return false;
        }
        boolean changed = false;
        double[][] next = new double[LINE_COUNT][4];
        for (int i = 0; i < LINE_COUNT; i++) {
            JSONObject item = arr.optJSONObject(i);
            double[] def = DEFAULT_WEIGHTS[i];
            next[i][0] = clampDouble(item != null ? item.optDouble("izd", def[0]) : def[0], def[0]);
            next[i][1] = clampDouble(item != null ? item.optDouble("stv", def[1]) : def[1], def[1]);
            next[i][2] = clampDouble(item != null ? item.optDouble("imp", def[2]) : def[2], def[2]);
            next[i][3] = clampDouble(item != null ? item.optDouble("zap", def[3]) : def[3], def[3]);
            for (int k = 0; k < 4; k++) {
                if (Math.abs(weights[i][k] - next[i][k]) > 1e-6) changed = true;
            }
        }
        if (remTs > weightsUpdatedTs) {
            weightsUpdatedTs = remTs;
            if (persist) prefs.edit().putLong(KEY_TV_WEIGHTS_TS, weightsUpdatedTs).apply();
        }
        for (int i = 0; i < LINE_COUNT; i++) {
            System.arraycopy(next[i], 0, weights[i], 0, 4);
        }
        if (persist) {
            try {
                JSONArray out = new JSONArray();
                for (int i = 0; i < LINE_COUNT; i++) {
                    JSONObject r = new JSONObject();
                    r.put("izd", weights[i][0]);
                    r.put("stv", weights[i][1]);
                    r.put("imp", weights[i][2]);
                    r.put("zap", weights[i][3]);
                    out.put(r);
                }
                prefs.edit().putString(KEY_TV_WEIGHTS_JSON, out.toString()).apply();
            } catch (Exception ignored) {
            }
        }
        return changed;
    }

    private void loadSavedHolidayAndBroadcast() {
        holidayRaw = prefs.getString(KEY_TV_HOLIDAY_RAW, "none");
        holidayEffective = resolveHolidayAuto(holidayRaw);
        holidayUpdatedTs = normTsMs(prefs.getLong(KEY_TV_HOLIDAY_TS, 0L));
        String bcRaw = prefs.getString(KEY_TV_BROADCAST_JSON, "");
        if (bcRaw != null && !bcRaw.isEmpty()) {
            try {
                broadcast = parseBroadcastObject(new JSONObject(bcRaw));
            } catch (Exception ignored) {
            }
        }
        String cyc = prefs.getString(KEY_TV_BROADCAST_CYCLE, "");
        if (cyc != null && !cyc.isEmpty()) {
            try {
                JSONObject c = new JSONObject(cyc);
                bcCycleSig = c.optString("sig", "");
                bcCyclePhase = c.optString("phase", "showing");
                bcCyclePhaseStartMs = c.optLong("phaseStartMs", 0L);
                bcCycleRunSeq = c.optInt("runSeq", 0);
            } catch (Exception ignored) {
            }
        }
    }

    private File getBlocksCacheFile() {
        return new File(context.getCacheDir(), "tv_native_blocks_cache.json");
    }

    public void clearBlocksDiskCache() {
        packCache.evictAll();
        csvCache.evictAll();
        reinforcementCache.evictAll();
        for (int i = 0; i < LINE_COUNT; i++) {
            blocksByLine.set(i, Collections.emptyList());
            lastScanMs[i] = 0L;
        }
        try {
            File f = getBlocksCacheFile();
            if (f.exists()) {
                //noinspection ResultOfMethodCallIgnored
                f.delete();
            }
        } catch (Exception ignored) {
        }
    }

    private void saveCachedBlocksToDisk() {
        try {
            JSONObject root = new JSONObject();
            root.put("updated_label", lastUpdatedLabel != null ? lastUpdatedLabel : "");
            JSONArray linesArr = new JSONArray();
            for (int i = 0; i < LINE_COUNT; i++) {
                JSONObject lo = new JSONObject();
                lo.put("scan_ms", lastScanMs[i]);
                JSONArray bArr = new JSONArray();
                for (ShiftBlock b : blocksByLine.get(i)) {
                    bArr.put(serializeBlock(b));
                }
                lo.put("blocks", bArr);
                linesArr.put(lo);
            }
            root.put("lines", linesArr);
            File target = getBlocksCacheFile();
            File tmp = new File(context.getCacheDir(), "tv_native_blocks_cache.tmp");
            try (FileOutputStream fos = new FileOutputStream(tmp)) {
                fos.write(root.toString().getBytes(StandardCharsets.UTF_8));
            }
            if (target.exists()) {
                //noinspection ResultOfMethodCallIgnored
                target.delete();
            }
            //noinspection ResultOfMethodCallIgnored
            tmp.renameTo(target);
        } catch (Exception ignored) {
        }
    }

    private void loadCachedBlocksFromDisk() {
        File f = getBlocksCacheFile();
        if (!f.isFile() || f.length() <= 2) return;
        try (FileInputStream fis = new FileInputStream(f)) {
            byte[] buf = new byte[(int) Math.min(f.length(), 8 * 1024 * 1024)];
            int read = fis.read(buf);
            if (read <= 0) return;
            JSONObject root = new JSONObject(new String(buf, 0, read, StandardCharsets.UTF_8));
            lastUpdatedLabel = root.optString("updated_label", "");
            JSONArray linesArr = root.optJSONArray("lines");
            if (linesArr == null) return;
            for (int i = 0; i < LINE_COUNT && i < linesArr.length(); i++) {
                JSONObject lo = linesArr.optJSONObject(i);
                if (lo == null) continue;
                lastScanMs[i] = lo.optLong("scan_ms", 0L);
                JSONArray bArr = lo.optJSONArray("blocks");
                List<ShiftBlock> list = new ArrayList<>();
                if (bArr != null) {
                    for (int j = 0; j < bArr.length(); j++) {
                        JSONObject bo = bArr.optJSONObject(j);
                        if (bo != null) list.add(parseBlockFromJson(bo, getLineName(i), i, ""));
                    }
                }
                blocksByLine.set(i, Collections.unmodifiableList(list));
            }
        } catch (Exception ignored) {
        }
    }

    // ==================== РАСЧЁТ УСЛОВНЫХ ОКОН ====================

    public WindowCalcResult calculateConditionalWindows(ShiftBlock block) {
        int lineIdx = Math.max(0, Math.min(LINE_COUNT - 1, block.lineIndex));
        double[] c = weights[lineIdx];
        double izd = block.frames;
        double stv = block.sashes;
        double imp = block.imposts;
        double zap = block.zap;

        double finalZap = zap;
        if (zap == 0 && izd > 0) {
            finalZap = imp > 0 ? (izd + imp) : izd;
        }
        double baseIzd = izd;
        if (baseIzd == 0) {
            if (stv > 0) baseIzd = stv / 0.81;
            else if (finalZap > 0) baseIzd = finalZap / 1.90;
            else if (imp > 0) baseIzd = imp / 0.93;
        }
        double finalIzd = izd > 0 ? izd : baseIzd;
        double finalStv = stv > 0 ? stv : (baseIzd * 0.81);
        double finalImp = imp > 0 ? imp : (baseIzd * 0.93);
        double finalZapFinal = finalZap > 0 ? finalZap : (baseIzd * 1.90);

        double win = c[0] * finalIzd + c[1] * finalStv + c[2] * finalImp + c[3] * finalZapFinal;
        return new WindowCalcResult((int) Math.round(win), (int) Math.round(finalZapFinal));
    }

    // ==================== АВТОРИЗАЦИЯ СОТРУДНИКА ====================

    private void loadSavedAuth() {
        String raw = DeviceIdentity.loadAuthStateJson(prefs);
        if (raw == null || raw.isEmpty()) return;
        try {
            JSONObject o = new JSONObject(raw);
            auth.status = o.optString("status", "unregistered");
            auth.employeeName = o.optString("employee_name", "");
            auth.department = o.optString("department", "");
            auth.firstName = o.optString("first_name", "");
            auth.lastName = o.optString("last_name", "");
            auth.reason = o.optString("reason", "");
            auth.verifiedAt = o.optLong("verified_at", 0L);
        } catch (Exception ignored) {
        }
    }

    private void saveAuth() {
        try {
            JSONObject o = new JSONObject();
            o.put("status", auth.status);
            o.put("employee_name", auth.employeeName);
            o.put("department", auth.department);
            o.put("first_name", auth.firstName);
            o.put("last_name", auth.lastName);
            o.put("reason", auth.reason);
            o.put("verified_at", auth.verifiedAt);
            DeviceIdentity.saveAuthStateJson(prefs, o.toString());
        } catch (Exception ignored) {
        }
    }

    public boolean verifyAccessBlocking() {
        String cid = getClientId();
        String baseUrl = getServerBaseUrl();
        JSONObject result = null;
        String source = "";

        // 1. Локальный сервер
        if (!baseUrl.isEmpty() && ServerDiscovery.isWifiOrLanConnected(context)) {
            try {
                String resp = YandexDiskClient.httpGetString(
                        baseUrl + "api/auth/status?client_id=" + URLEncoder.encode(cid, "UTF-8"),
                        null, 2200, 3500
                );
                JSONObject o = new JSONObject(resp);
                if (o.has("status")) {
                    result = o;
                    source = "local";
                }
            } catch (Exception ignored) {
            }
        }

        // 2. Яндекс Диск app:/access.json
        if (result == null && isYandexEnabled()) {
            try {
                String raw = YandexDiskClient.downloadStringOrThrow("app:/access.json", getYandexToken());
                JSONObject acc = new JSONObject(raw);
                JSONObject devices = acc.optJSONObject("devices");
                JSONObject dev = (devices != null) ? devices.optJSONObject(cid) : null;
                result = new JSONObject();
                if (dev != null) {
                    result.put("status", dev.optString("status", "pending"));
                    result.put("employee_name", dev.optString("employee_name", ""));
                    result.put("department", dev.optString("department", ""));
                    result.put("reason", dev.optString("reason", ""));
                } else {
                    result.put("status", "unregistered");
                }
                source = "yandex";
            } catch (Exception ignored) {
            }
        }

        if (result == null) {
            return "approved".equals(auth.status);
        }

        String st = result.optString("status", "unregistered");
        if ("unregistered".equals(st) && "pending".equals(auth.status) && "yandex".equals(source)) {
            if (System.currentTimeMillis() - auth.verifiedAt < 90_000L) {
                return false;
            }
        }
        auth.status = st;
        String en = result.optString("employee_name", "");
        if (!en.isEmpty()) auth.employeeName = en;
        String dp = result.optString("department", "");
        if (!dp.isEmpty()) auth.department = dp;
        auth.reason = result.optString("reason", "");
        auth.verifiedAt = System.currentTimeMillis();
        saveAuth();
        return "approved".equals(auth.status);
    }

    public String submitRegistrationBlocking(String lastName, String firstName, String department) {
        String cid = getClientId();
        auth.lastName = lastName != null ? lastName.trim() : "";
        auth.firstName = firstName != null ? firstName.trim() : "";
        auth.department = department != null ? department.trim() : "";
        saveAuth();

        JSONObject payload = new JSONObject();
        try {
            payload.put("client_id", cid);
            payload.put("first_name", auth.firstName);
            payload.put("last_name", auth.lastName);
            payload.put("department", auth.department);
            payload.put("device_type", isTvDevice ? "tv" : "phone");
            payload.put("platform", (isTvDevice ? "Android TV " : "Android ") + Build.VERSION.RELEASE);
            payload.put("app_version", isTvDevice ? "native-tv" : "native-mobile");
            payload.put("requested_at", new SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", Locale.US).format(new Date()));
        } catch (Exception ignored) {
        }

        String baseUrl = getServerBaseUrl();
        if (!baseUrl.isEmpty() && ServerDiscovery.isWifiOrLanConnected(context)) {
            HttpURLConnection conn = null;
            try {
                URL u = new URL(baseUrl + "api/auth/register");
                conn = (HttpURLConnection) u.openConnection();
                conn.setRequestMethod("POST");
                conn.setDoOutput(true);
                conn.setConnectTimeout(3500);
                conn.setReadTimeout(6000);
                conn.setRequestProperty("Content-Type", "application/json; charset=utf-8");
                byte[] body = payload.toString().getBytes(StandardCharsets.UTF_8);
                try (OutputStream os = conn.getOutputStream()) {
                    os.write(body);
                }
                if (conn.getResponseCode() == 200) {
                    byte[] respBytes = readAllBytes(conn.getInputStream());
                    JSONObject d = new JSONObject(new String(respBytes, StandardCharsets.UTF_8));
                    auth.status = d.optString("status", "pending");
                    auth.employeeName = d.optString("employee_name", auth.lastName + " " + auth.firstName);
                    auth.reason = d.optString("reason", "");
                    auth.verifiedAt = System.currentTimeMillis();
                    saveAuth();
                    return auth.status;
                }
            } catch (Exception ignored) {
            } finally {
                if (conn != null) conn.disconnect();
            }
        }

        if (isYandexEnabled()) {
            try {
                YandexDiskClient.uploadStringOrThrow("app:/auth_requests/" + cid + ".json", payload.toString(2), getYandexToken());
                auth.status = "pending";
                auth.verifiedAt = System.currentTimeMillis();
                auth.reason = "Заявка отправлена в облако. Ожидайте подтверждения администратора.";
                saveAuth();
                return "pending";
            } catch (Exception e) {
                return "error:" + e.getMessage();
            }
        }
        return "error:Нет связи с сервером";
    }

    // ==================== СИНХРОНИЗАЦИЯ UI CONFIG И ДАННЫХ ====================

    public boolean fetchUiConfigBlocking() {
        JSONObject payload = null;
        String baseUrl = getServerBaseUrl();
        if (!baseUrl.isEmpty() && ServerDiscovery.isWifiOrLanConnected(context)) {
            try {
                String raw = YandexDiskClient.httpGetString(baseUrl + "api/ui-config", null, 2200, 3500);
                payload = new JSONObject(raw);
            } catch (Exception ignored) {
            }
        }
        if (payload == null && isYandexEnabled()) {
            try {
                String raw = YandexDiskClient.downloadStringOrThrow("app:/ui_config.json", getYandexToken());
                payload = new JSONObject(raw);
            } catch (Exception ignored) {
            }
        }
        if (payload != null) {
            return applyUiConfigPayload(payload);
        }
        return false;
    }

    public boolean applyUiConfigPayload(JSONObject d) {
        if (d == null) return false;
        JSONObject ui = d.optJSONObject("ui_config");
        if (ui == null) ui = d;
        boolean changed = false;

        long holTs = normTsMs(ui.has("holiday_updated_ts") ? ui.optLong("holiday_updated_ts", 0L) : d.optLong("holiday_updated_ts", 0L));
        boolean allowHol = (holidayUpdatedTs == 0L) || (holTs >= holidayUpdatedTs);
        if (allowHol) {
            if (holTs > holidayUpdatedTs) {
                holidayUpdatedTs = holTs;
                prefs.edit().putLong(KEY_TV_HOLIDAY_TS, holidayUpdatedTs).apply();
            }
            String nextHol = null;
            if (ui.has("holiday_theme")) nextHol = ui.optString("holiday_theme", "none");
            else if (ui.has("effective_holiday_theme")) nextHol = ui.optString("effective_holiday_theme", "none");
            else if (ui.has("new_year_theme")) nextHol = ui.optBoolean("new_year_theme", false) ? "new_year" : "none";
            if (nextHol != null) {
                String norm = nextHol.trim().toLowerCase(Locale.ROOT);
                if (!norm.equals(holidayRaw)) {
                    holidayRaw = norm;
                    holidayEffective = resolveHolidayAuto(norm);
                    prefs.edit().putString(KEY_TV_HOLIDAY_RAW, holidayRaw).apply();
                    changed = true;
                }
            }
        }

        JSONArray cw = ui.optJSONArray("calculator_weights");
        if (cw == null) cw = d.optJSONArray("calculator_weights");
        if (cw != null) {
            long wTs = ui.has("weights_updated_ts") ? ui.optLong("weights_updated_ts", 0L) : d.optLong("weights_updated_ts", 0L);
            if (applyWeightsArray(cw, wTs, true)) {
                changed = true;
            }
        }

        JSONObject bc = ui.optJSONObject("broadcast_banner");
        if (bc == null) bc = d.optJSONObject("broadcast_banner");
        if (bc != null) {
            BroadcastState nextBc = parseBroadcastObject(bc);
            if (broadcast.updatedTs == 0L || nextBc.updatedTs == 0L || nextBc.updatedTs >= broadcast.updatedTs) {
                if (nextBc.updatedTs != broadcast.updatedTs || !nextBc.message.equals(broadcast.message)
                        || nextBc.enabled != broadcast.enabled || nextBc.media.size() != broadcast.media.size()) {
                    changed = true;
                }
                broadcast = nextBc;
                prefs.edit().putString(KEY_TV_BROADCAST_JSON, bc.toString()).apply();
            }
        }

        JSONObject wObj = d.optJSONObject("weather");
        if (wObj != null) {
            applyServerWeather(wObj);
        }
        return changed;
    }

    /**
     * Обновляет данные по всем линиям (сначала локальный сервер если доступен, затем облако cache.json).
     */
    public boolean refreshAllDataBlocking() {
        fetchUiConfigBlocking();
        boolean ok = false;

        // 1. Загружаем app:/cache.json — он содержит готовые предсканированные блоки, pack_id для чертежей и пути папок
        //    (на локальном сервере при наличии настроенных директорий дополнительно обновляем свежим /api/scan-directory)
        String baseUrl = getServerBaseUrl();
        boolean localReachable = !baseUrl.isEmpty() && ServerDiscovery.isWifiOrLanConnected(context)
                && ServerDiscovery.isMonitoringServer(baseUrl, 1800);

        if (localReachable) {
            boolean localAny = refreshFromLocalServerBlocking(baseUrl);
            if (localAny) {
                ok = true;
                lastDataSource = "local";
                lastUpdatedLabel = new SimpleDateFormat("HH:mm", Locale.getDefault()).format(new Date());
            }
        }

        if (!ok && isYandexEnabled()) {
            boolean ydOk = refreshFromYandexCacheBlocking();
            if (ydOk) {
                ok = true;
                lastDataSource = "yandex";
            }
        }

        if (ok) {
            saveCachedBlocksToDisk();
            syncNotificationWorkerConfig();
            syncKnownFoldersForWorker();
        }
        return ok;
    }

    public boolean forceLoadFromYandexBlocking(boolean overwriteDirs) {
        if (overwriteDirs) {
            for (int i = 0; i < LINE_COUNT; i++) {
                settings.lineDirs[i] = "";
            }
        }
        boolean ydOk = refreshFromYandexCacheBlocking();
        if (ydOk) {
            lastDataSource = "yandex";
            saveSettings();
            saveCachedBlocksToDisk();
            syncKnownFoldersForWorker();
        }
        return ydOk;
    }

    private boolean refreshFromLocalServerBlocking(String baseUrl) {
        // Если локальные пути линий ещё не известны — пробуем подтянуть их из cache.json один раз
        boolean needDirs = true;
        for (int i = 0; i < LINE_COUNT; i++) {
            if (settings.lineDirs[i] != null && !settings.lineDirs[i].trim().isEmpty()) {
                needDirs = false;
                break;
            }
        }
        if (needDirs && isYandexEnabled()) {
            refreshFromYandexCacheBlocking();
        }

        boolean any = false;
        long now = System.currentTimeMillis();
        for (int i = 0; i < LINE_COUNT; i++) {
            String dir = settings.lineDirs[i];
            if (dir == null || dir.trim().isEmpty()) continue;
            HttpURLConnection conn = null;
            try {
                URL u = new URL(baseUrl + "api/scan-directory");
                conn = (HttpURLConnection) u.openConnection();
                conn.setRequestMethod("POST");
                conn.setDoOutput(true);
                conn.setConnectTimeout(4500);
                conn.setReadTimeout(25000);
                conn.setRequestProperty("Content-Type", "application/json; charset=utf-8");
                JSONObject req = new JSONObject();
                req.put("directory", dir);
                try (OutputStream os = conn.getOutputStream()) {
                    os.write(req.toString().getBytes(StandardCharsets.UTF_8));
                }
                if (conn.getResponseCode() == 200) {
                    byte[] raw = readAllBytes(conn.getInputStream());
                    JSONObject res = new JSONObject(new String(raw, StandardCharsets.UTF_8));
                    JSONArray arr = res.optJSONArray("blocks");
                    if (arr != null && arr.length() > 0) {
                        List<ShiftBlock> parsed = new ArrayList<>();
                        String lName = getLineName(i);
                        for (int k = 0; k < arr.length(); k++) {
                            JSONObject bo = arr.optJSONObject(k);
                            if (bo != null) parsed.add(parseBlockFromJson(bo, lName, i, dir));
                        }
                        blocksByLine.set(i, Collections.unmodifiableList(trimAndSortBlocks(parsed, settings.blockLimit)));
                        lastScanMs[i] = now;
                        any = true;
                    }
                }
            } catch (Exception ignored) {
            } finally {
                if (conn != null) conn.disconnect();
            }
        }
        return any;
    }

    private boolean refreshFromYandexCacheBlocking() {
        try {
            String raw = YandexDiskClient.downloadStringOrThrow("app:/cache.json", getYandexToken());
            JSONObject cacheObj = new JSONObject(raw);
            applyUiConfigPayload(cacheObj);

            JSONArray remoteLines = cacheObj.optJSONArray("lines");
            if (remoteLines == null || remoteLines.length() == 0) return false;

            boolean matchedAny = false;
            long now = System.currentTimeMillis();
            boolean dirsUpdated = false;

            for (int idx = 0; idx < LINE_COUNT; idx++) {
                String lName = getLineName(idx);
                String lNameLow = lName.toLowerCase(Locale.ROOT);
                String targetSuffix = DEFAULT_LINE_SUFFIXES[idx].toLowerCase(Locale.ROOT);
                List<ShiftBlock> collected = new ArrayList<>();

                for (int r = 0; r < remoteLines.length(); r++) {
                    JSONObject rl = remoteLines.optJSONObject(r);
                    if (rl == null) continue;
                    String rDir = rl.optString("directory", "");
                    String rDirLow = rDir.replace('\\', '/').toLowerCase(Locale.ROOT);
                    String rNameLow = rl.optString("name", "").trim().toLowerCase(Locale.ROOT);

                    boolean matches = (!lNameLow.isEmpty() && rNameLow.equals(lNameLow))
                            || (!targetSuffix.isEmpty() && rDirLow.contains(targetSuffix))
                            || (idx == 2 && (rDirLow.contains("ламинац") || rNameLow.contains("ламинац")))
                            || (idx == 1 && (rDirLow.contains("нестандарт") || rNameLow.contains("не стандарт") || rNameLow.contains("нестандарт")))
                            || (idx == 0 && (rDirLow.contains("стандарт") && !rDirLow.contains("нестандарт")));

                    if (!matches) continue;
                    if (!rDir.isEmpty() && (settings.lineDirs[idx] == null || settings.lineDirs[idx].isEmpty())) {
                        settings.lineDirs[idx] = rDir;
                        dirsUpdated = true;
                    }
                    JSONArray blks = rl.optJSONArray("blocks");
                    if (blks != null) {
                        for (int b = 0; b < blks.length(); b++) {
                            JSONObject bo = blks.optJSONObject(b);
                            if (bo != null) collected.add(parseBlockFromJson(bo, lName, idx, rDir));
                        }
                    }
                }
                if (!collected.isEmpty()) {
                    blocksByLine.set(idx, Collections.unmodifiableList(trimAndSortBlocks(collected, settings.blockLimit)));
                    lastScanMs[idx] = now;
                    matchedAny = true;
                }
            }
            if (dirsUpdated) saveSettings();
            String updAt = cacheObj.optString("updated_at", "");
            if (!updAt.isEmpty()) lastUpdatedLabel = updAt;
            else lastUpdatedLabel = new SimpleDateFormat("HH:mm", Locale.getDefault()).format(new Date());
            return matchedAny;
        } catch (Exception ignored) {
            return false;
        }
    }

    // ==================== ПОГОДА САРАТОВА И АСТРОНОМИЯ ====================

    /**
     * Вычисляет реальную астрономическую фазу Луны (0..1) по синодическому месяцу (29.53058867 сут.)
     * от опорного новолуния 2000-01-06 18:14 UTC без сторонних платных API:
     * 0.0 = новолуние, 0.25 = первая четверть (растущий месяц), 0.5 = полнолуние, 0.75 = убывающий месяц.
     */
    public static double computeMoonPhase01() {
        return computeMoonPhase01(System.currentTimeMillis());
    }

    public static double computeMoonPhase01(long epochMs) {
        final double synodicMonthDays = 29.53058867;
        final long refNewMoonMs = 947182440000L; // 2000-01-06T18:14:00Z
        long ts = epochMs > 0L ? epochMs : System.currentTimeMillis();
        double daysSince = (ts - refNewMoonMs) / 86_400_000.0;
        double cycle = ((daysSince % synodicMonthDays) + synodicMonthDays) % synodicMonthDays;
        return cycle / synodicMonthDays;
    }

    public static String getMoonPhaseNameRu(double phase01) {
        double p = ((phase01 % 1.0) + 1.0) % 1.0;
        if (p < 0.04 || p >= 0.96) return "Новолуние";
        if (p < 0.21) return "Растущий месяц";
        if (p < 0.29) return "Первая четверть";
        if (p < 0.46) return "Растущая луна";
        if (p < 0.54) return "Полнолуние";
        if (p < 0.71) return "Убывающая луна";
        if (p < 0.79) return "Последняя четверть";
        return "Убывающий месяц";
    }

    private static int parseIsoTimeMinutes(String iso) {
        if (iso == null) return -1;
        int t = iso.indexOf('T');
        if (t < 0 || iso.length() < t + 6) return -1;
        try {
            int hh = Integer.parseInt(iso.substring(t + 1, t + 3));
            int mm = Integer.parseInt(iso.substring(t + 4, t + 6));
            if (hh >= 0 && hh <= 23 && mm >= 0 && mm <= 59) return hh * 60 + mm;
        } catch (Exception ignored) {
        }
        return -1;
    }

    public void updateTimeOfDayAndSeason() {
        Calendar cal = Calendar.getInstance(java.util.TimeZone.getTimeZone("Europe/Saratov"));
        int m = cal.get(Calendar.MONTH) + 1;
        if (m == 12 || m <= 2) weather.season = "winter";
        else if (m <= 5) weather.season = "spring";
        else if (m <= 8) weather.season = "summer";
        else weather.season = "autumn";

        int nowMin = cal.get(Calendar.HOUR_OF_DAY) * 60 + cal.get(Calendar.MINUTE);
        int sr = weather.sunriseMin;
        int ss = weather.sunsetMin;
        if (sr < 0 || ss <= sr) {
            // Офлайн-оценка восхода/заката для Саратова (51.53°N, UTC+4) по месяцам
            int[][] saratovSun = {
                    {532, 1025}, // Янв: ~08:52 - 17:05
                    {485, 1075}, // Фев: ~08:05 - 17:55
                    {425, 1130}, // Мар: ~07:05 - 18:50
                    {355, 1185}, // Апр: ~05:55 - 19:45
                    {300, 1235}, // Май: ~05:00 - 20:35
                    {280, 1265}, // Июн: ~04:40 - 21:05
                    {300, 1250}, // Июл: ~05:00 - 20:50
                    {345, 1200}, // Авг: ~05:45 - 20:00
                    {400, 1135}, // Сен: ~06:40 - 18:55
                    {455, 1070}, // Окт: ~07:35 - 17:50
                    {502, 1016}, // Ноя: ~08:22 - 16:56
                    {530, 1008}  // Дек: ~08:50 - 16:48
            };
            int idx = Math.max(0, Math.min(11, m - 1));
            sr = saratovSun[idx][0];
            ss = saratovSun[idx][1];
        }
        // Границы по реальным гражданским сумеркам Саратова (~35 мин до восхода / после заката)
        int morningStart = sr - 35;
        int dayStart = sr + 75;
        int eveningStart = ss - 60;
        int nightStart = ss + 35;
        if (nowMin >= morningStart && nowMin < dayStart) weather.timeOfDay = "morning";
        else if (nowMin >= dayStart && nowMin < eveningStart) weather.timeOfDay = "day";
        else if (nowMin >= eveningStart && nowMin < nightStart) weather.timeOfDay = "evening";
        else weather.timeOfDay = "night";
        weather.moonPhase01 = computeMoonPhase01();
        weather.moonPhaseRu = getMoonPhaseNameRu(weather.moonPhase01);
    }

    private void applyServerWeather(JSONObject w) {
        updateTimeOfDayAndSeason();
        if (w.has("weather_code")) {
            mapWmoCode(w.optInt("weather_code", 0));
        }
        if (w.has("condition_ru") && !w.optString("condition_ru", "").isEmpty()) {
            weather.conditionRu = w.optString("condition_ru");
        }
        if (w.has("temp_c") && !w.isNull("temp_c")) {
            weather.tempC = (int) Math.round(w.optDouble("temp_c", 0.0));
        }
        if (w.has("wind_ms") && !w.isNull("wind_ms")) {
            weather.windMs = (int) Math.round(w.optDouble("wind_ms", 0.0));
        }
    }

    public boolean fetchSaratovWeatherBlocking() {
        updateTimeOfDayAndSeason();
        try {
            String raw = YandexDiskClient.httpGetString(
                    "https://api.open-meteo.com/v1/forecast?latitude=51.5336&longitude=46.0343"
                            + "&current=temperature_2m,weather_code,wind_speed_10m"
                            + "&daily=weather_code,temperature_2m_max,temperature_2m_min,wind_speed_10m_max,sunrise,sunset"
                            + "&past_days=31&forecast_days=16&timezone=Europe%2FSaratov",
                    null, 5000, 7500
            );
            JSONObject obj = new JSONObject(raw);
            JSONObject cur = obj.optJSONObject("current");
            if (cur != null) {
                mapWmoCode(cur.optInt("weather_code", 0));
                if (!cur.isNull("temperature_2m")) weather.tempC = (int) Math.round(cur.optDouble("temperature_2m", 0.0));
                if (!cur.isNull("wind_speed_10m")) weather.windMs = (int) Math.round(cur.optDouble("wind_speed_10m", 0.0) / 3.6);
            }
            JSONObject daily = obj.optJSONObject("daily");
            if (daily != null) {
                String todayIso = formatIsoDate(System.currentTimeMillis());
                JSONArray timeArr = daily.optJSONArray("time");
                JSONArray codeArr = daily.optJSONArray("weather_code");
                JSONArray maxArr = daily.optJSONArray("temperature_2m_max");
                JSONArray minArr = daily.optJSONArray("temperature_2m_min");
                JSONArray windArr = daily.optJSONArray("wind_speed_10m_max");
                JSONArray srArr = daily.optJSONArray("sunrise");
                JSONArray ssArr = daily.optJSONArray("sunset");
                if (timeArr != null) {
                    int n = timeArr.length();
                    for (int i = 0; i < n; i++) {
                        String dStr = timeArr.optString(i, "").trim();
                        if (dStr.isEmpty()) continue;
                        DailyWeather dw = new DailyWeather();
                        dw.isoDate = dStr;
                        int wc = (codeArr != null && i < codeArr.length() && !codeArr.isNull(i)) ? codeArr.optInt(i, 0) : 0;
                        String[] mapped = mapWmoCodePair(wc);
                        dw.condition = mapped[0];
                        dw.conditionRu = mapped[1];
                        if (maxArr != null && i < maxArr.length() && !maxArr.isNull(i)) {
                            dw.tempMaxC = (int) Math.round(maxArr.optDouble(i, 0.0));
                        }
                        if (minArr != null && i < minArr.length() && !minArr.isNull(i)) {
                            dw.tempMinC = (int) Math.round(minArr.optDouble(i, 0.0));
                        }
                        if (windArr != null && i < windArr.length() && !windArr.isNull(i)) {
                            dw.windMs = (int) Math.round(windArr.optDouble(i, 0.0) / 3.6);
                        }
                        dailyWeatherByDate.put(dStr, dw);

                        if (todayIso.equals(dStr)) {
                            if (srArr != null && i < srArr.length()) {
                                int sr = parseIsoTimeMinutes(srArr.optString(i, ""));
                                if (sr >= 0) weather.sunriseMin = sr;
                            }
                            if (ssArr != null && i < ssArr.length()) {
                                int ss = parseIsoTimeMinutes(ssArr.optString(i, ""));
                                if (ss >= 0) weather.sunsetMin = ss;
                            }
                        }
                    }
                }
            }
            updateTimeOfDayAndSeason();
            return true;
        } catch (Exception ignored) {
            return false;
        }
    }

    public static String formatIsoDate(long epochMs) {
        SimpleDateFormat sdf = new SimpleDateFormat("yyyy-MM-dd", Locale.US);
        sdf.setTimeZone(TimeZone.getTimeZone("Europe/Saratov"));
        return sdf.format(new Date(epochMs));
    }

    public boolean isTodayDateMs(long dateMs) {
        if (dateMs <= 0L) return true;
        return formatIsoDate(System.currentTimeMillis()).equals(formatIsoDate(dateMs));
    }

    public DailyWeather getWeatherForDateMs(long dateMs) {
        if (dateMs <= 0L) return null;
        return dailyWeatherByDate.get(formatIsoDate(dateMs));
    }

    public static boolean isNightShiftBlock(ShiftBlock b) {
        if (b == null) return false;
        String dn = b.dayNight != null ? b.dayNight.trim().toLowerCase(Locale.ROOT) : "";
        String fn = b.folderName != null ? b.folderName.trim().toLowerCase(Locale.ROOT) : "";
        return dn.contains("ноч") || dn.equals("н") || fn.contains("ноч");
    }

    public static String[] mapWmoCodePair(int c) {
        if (c == 0) return new String[]{"clear", "Ясно"};
        if (c == 1) return new String[]{"clear", "Малооблачно"};
        if (c == 2) return new String[]{"partly", "Переменная облачность"};
        if (c == 3) return new String[]{"cloudy", "Пасмурно"};
        if (c == 45 || c == 48) return new String[]{"fog", "Туман"};
        if ((c >= 51 && c <= 67) || (c >= 80 && c <= 82)) return new String[]{"rain", "Дождь"};
        if ((c >= 71 && c <= 77) || c == 85 || c == 86) return new String[]{"snow", "Снег"};
        if (c == 96 || c == 99) return new String[]{"hail", "Гроза с градом"};
        if (c >= 95 && c <= 99) return new String[]{"storm", "Гроза"};
        return new String[]{"cloudy", "Облачно"};
    }

    private void mapWmoCode(int c) {
        String[] mapped = mapWmoCodePair(c);
        weather.condition = mapped[0];
        weather.conditionRu = mapped[1];
    }

    public String sendUserPresenceBlocking(String appVersion) {
        if (!isYandexEnabled() || getYandexToken().isEmpty()) return "Яндекс Диск отключён";
        try {
            String cid = getClientId();
            JSONObject payload = new JSONObject();
            payload.put("client_id", cid);
            payload.put("device_type", isTvDevice ? "tv" : "phone");
            payload.put("platform", (isTvDevice ? "Android TV " : "Android ") + Build.VERSION.RELEASE);
            payload.put("app_version", appVersion != null ? appVersion : "");
            payload.put("employee_name", auth.employeeName);
            payload.put("last_seen", formatUtcIsoNow());
            YandexDiskClient.uploadStringOrThrow("app:/users/" + cid + ".json", payload.toString(2), getYandexToken());
            return "";
        } catch (Exception e) {
            return e.getMessage() != null ? e.getMessage() : "Ошибка отправки";
        }
    }

    // ==================== ПРАЗДНИКИ И ОПОВЕЩЕНИЯ ====================

    public static String resolveHolidayAuto(String rawId) {
        String id = rawId != null ? rawId.trim().toLowerCase(Locale.ROOT) : "none";
        if (!"auto".equals(id)) return id;
        Calendar c = Calendar.getInstance();
        int m = c.get(Calendar.MONTH) + 1;
        int d = c.get(Calendar.DAY_OF_MONTH);
        if ((m == 12 && d >= 20) || (m == 1 && d <= 14)) return "new_year";
        if (m == 2 && d >= 21 && d <= 24) return "defender_day";
        if (m == 3 && d >= 6 && d <= 9) return "womens_day";
        if (m == 4 && d >= 11 && d <= 13) return "cosmonautics_day";
        if ((m == 4 && d == 30) || (m == 5 && d <= 2)) return "labor_day";
        if (m == 5 && d >= 7 && d <= 10) return "victory_day";
        if (m == 6 && d >= 11 && d <= 13) return "russia_day";
        if (m == 7 && d >= 7 && d <= 9) return "family_day";
        if (m == 8) {
            Calendar first = Calendar.getInstance();
            first.set(Calendar.DAY_OF_MONTH, 1);
            int dow = first.get(Calendar.DAY_OF_WEEK); // Sun=1
            int firstSun = 1 + ((8 - dow) % 7);
            int secondSun = firstSun + 7;
            if (d >= secondSun - 2 && d <= secondSun) return "builder_day";
        }
        if ((m == 8 && d == 31) || (m == 9 && d <= 2)) return "knowledge_day";
        if (m == 11 && d >= 3 && d <= 5) return "unity_day";
        return "none";
    }

    public static String getHolidayLabel(String effId) {
        if (effId == null) return "";
        switch (effId) {
            case "new_year": return "🎄 С Новым годом и Рождеством!";
            case "defender_day": return "⭐ С Днём защитника Отечества — 23 Февраля!";
            case "womens_day": return "🌷 С Международным женским днём — 8 Марта!";
            case "cosmonautics_day": return "🚀 С Днём космонавтики — 12 Апреля!";
            case "labor_day": return "🌿 С Праздником Весны и Труда — 1 Мая!";
            case "victory_day": return "🎖 С Днём Победы — 9 Мая!";
            case "russia_day": return "🇷🇺 С Днём России — 12 Июня!";
            case "family_day": return "🌼 С Днём семьи, любви и верности!";
            case "builder_day": return "🏗 С Днём строителя!";
            case "knowledge_day": return "🍂 С Днём знаний — 1 Сентября!";
            case "unity_day": return "🤝 С Днём народного единства — 4 Ноября!";
            case "moving": return "🏗 Переезд предприятия — грузим цех!";
            default: return "";
        }
    }

    private BroadcastState parseBroadcastObject(JSONObject b) {
        BroadcastState st = new BroadcastState();
        if (b == null) return st;
        st.message = b.optString("message", "").trim();
        String style = b.optString("style", "info").toLowerCase(Locale.ROOT);
        st.style = ("warning".equals(style) || "urgent".equals(style)) ? style : "info";
        st.slideDurationSec = clamp(b.optInt("slide_duration", b.optInt("media_duration", 8)), 2, 120);
        st.updatedTs = b.optLong("updated_ts", 0L);

        boolean legacyEnabled = b.optBoolean("enabled", false);
        JSONObject targetCfg = b.optJSONObject(isTvDevice ? "tv" : "phone");
        if (targetCfg != null) {
            st.enabled = targetCfg.optBoolean("enabled", legacyEnabled);
            st.fullscreen = targetCfg.optBoolean("fullscreen", isTvDevice);
            st.fontSize = clamp(targetCfg.optInt("font_size", isTvDevice ? 28 : 16), 14, 72);
            st.mode = targetCfg.optString("mode", "always");
            st.intervalMin = clamp(targetCfg.optInt("interval_min", 60), 1, 1440);
            st.durationMin = clamp(targetCfg.optInt("duration_min", 10), 1, 720);
            st.dailyTimes = targetCfg.optString("daily_times", "11:00");
        } else {
            st.enabled = legacyEnabled;
            st.fullscreen = isTvDevice;
        }

        JSONArray mediaArr = b.optJSONArray("media");
        if (mediaArr != null) {
            for (int i = 0; i < mediaArr.length(); i++) {
                JSONObject m = mediaArr.optJSONObject(i);
                if (m == null) continue;
                BroadcastMediaItem it = new BroadcastMediaItem();
                it.name = m.optString("name", "");
                it.path = m.optString("path", "");
                it.url = m.optString("url", "");
                if (it.name.isEmpty() && !it.path.isEmpty()) {
                    int sl = it.path.lastIndexOf('/');
                    it.name = sl >= 0 ? it.path.substring(sl + 1) : it.path;
                }
                if (!it.name.isEmpty()) st.allMediaNames.add(it.name);
                it.enabled = m.optBoolean("enabled", true);
                if (!it.enabled) continue;
                String tp = m.optString("type", "").toLowerCase(Locale.ROOT);
                String low = it.name.toLowerCase(Locale.ROOT);
                if (tp.isEmpty()) {
                    if (low.endsWith(".pdf")) tp = "pdf";
                    else if (low.endsWith(".mp4") || low.endsWith(".webm") || low.endsWith(".mov") || low.endsWith(".mkv")) tp = "video";
                    else tp = "image";
                }
                it.type = tp;
                it.durationSec = clamp(m.optInt("duration", st.slideDurationSec), 2, 300);
                st.media.add(it);
            }
        }
        return st;
    }

    public BroadcastEval evaluateBroadcastWindowNow() {
        BroadcastEval ev = new BroadcastEval();
        BroadcastState bc = this.broadcast;
        if (bc == null || !bc.enabled) return ev;
        if (bc.message.isEmpty() && bc.media.isEmpty()) return ev;

        String mode = bc.mode != null ? bc.mode : "always";
        if ("always".equals(mode)) {
            ev.active = true;
            ev.windowId = "always";
            return ev;
        }

        long now = System.currentTimeMillis();
        if ("interval".equals(mode)) {
            long durMs = Math.max(10_000L, bc.durationMin * 60_000L);
            long pauseMs = Math.max(10_000L, bc.intervalMin * 60_000L);
            String sig = "int|" + bc.updatedTs + "|" + durMs + "|" + pauseMs;
            if (!sig.equals(bcCycleSig) || bcCyclePhaseStartMs <= 0L) {
                bcCycleSig = sig;
                bcCyclePhase = "showing";
                bcCyclePhaseStartMs = now;
                bcCycleRunSeq = 1;
                saveBcCycle();
            }
            int safety = 0;
            while (safety++ < 25) {
                long elapsed = now - bcCyclePhaseStartMs;
                if ("showing".equals(bcCyclePhase)) {
                    if (elapsed >= durMs) {
                        bcCyclePhase = "paused";
                        bcCyclePhaseStartMs += durMs;
                        saveBcCycle();
                        continue;
                    }
                    break;
                } else {
                    if (elapsed >= pauseMs) {
                        bcCyclePhase = "showing";
                        bcCyclePhaseStartMs += pauseMs;
                        bcCycleRunSeq++;
                        saveBcCycle();
                        continue;
                    }
                    break;
                }
            }
            if ("showing".equals(bcCyclePhase)) {
                ev.active = true;
                ev.windowId = "run#" + bcCycleRunSeq + "@" + bcCyclePhaseStartMs;
            }
            return ev;
        }

        if ("daily".equals(mode)) {
            Calendar cal = Calendar.getInstance();
            String ymd = String.format(Locale.US, "%04d-%02d-%02d",
                    cal.get(Calendar.YEAR), cal.get(Calendar.MONTH) + 1, cal.get(Calendar.DAY_OF_MONTH));
            int secOfDay = cal.get(Calendar.HOUR_OF_DAY) * 3600 + cal.get(Calendar.MINUTE) * 60 + cal.get(Calendar.SECOND);
            int durSec = Math.max(60, bc.durationMin * 60);
            String[] parts = (bc.dailyTimes != null ? bc.dailyTimes : "11:00").split("[,;\\s]+");
            for (String p : parts) {
                String t = p.trim();
                if (!t.matches("^\\d{1,2}:\\d{2}$")) continue;
                String[] hm = t.split(":");
                int hh = Integer.parseInt(hm[0]);
                int mm = Integer.parseInt(hm[1]);
                int startSec = hh * 3600 + mm * 60;
                int endSec = startSec + durSec;
                if (secOfDay >= startSec && secOfDay < endSec) {
                    ev.active = true;
                    ev.windowId = ymd + "|daily|" + t;
                    return ev;
                }
                if (endSec > 86400 && secOfDay < (endSec - 86400)) {
                    Calendar prev = (Calendar) cal.clone();
                    prev.add(Calendar.DAY_OF_MONTH, -1);
                    String prevYmd = String.format(Locale.US, "%04d-%02d-%02d",
                            prev.get(Calendar.YEAR), prev.get(Calendar.MONTH) + 1, prev.get(Calendar.DAY_OF_MONTH));
                    ev.active = true;
                    ev.windowId = prevYmd + "|daily|" + t;
                    return ev;
                }
            }
            return ev;
        }

        ev.active = true;
        ev.windowId = "always";
        return ev;
    }

    private void saveBcCycle() {
        try {
            JSONObject c = new JSONObject();
            c.put("sig", bcCycleSig);
            c.put("phase", bcCyclePhase);
            c.put("phaseStartMs", bcCyclePhaseStartMs);
            c.put("runSeq", bcCycleRunSeq);
            prefs.edit().putString(KEY_TV_BROADCAST_CYCLE, c.toString()).apply();
        } catch (Exception ignored) {
        }
    }

    // ==================== ЗАГРУЗКА CSV ДЛЯ ВЕБ-ВИЗУАЛИЗАТОРА ЧЕРТЕЖЕЙ ====================

    public String fetchCsvContentBlocking(ShiftBlock block, ShiftFileItem file) throws IOException {
        if (file == null) throw new IOException("Файл не выбран");
        String cacheKey = (block != null && block.packId != null ? block.packId : "") + "|" + (!file.fileKey.isEmpty() ? file.fileKey : (!file.filePath.isEmpty() ? file.filePath : file.filename));
        String cached = !cacheKey.isEmpty() ? csvCache.get(cacheKey) : null;
        if (cached != null) return cached;

        // 1. Локальный сервер /api/read-file
        String baseUrl = getServerBaseUrl();
        if (!"yandex".equals(lastDataSource) && !baseUrl.isEmpty() && !file.filePath.isEmpty()
                && ServerDiscovery.isWifiOrLanConnected(context)) {
            try {
                String raw = YandexDiskClient.httpGetString(
                        baseUrl + "api/read-file?path=" + URLEncoder.encode(file.filePath, "UTF-8"),
                        null, 3500, 8000
                );
                JSONObject o = new JSONObject(raw);
                String content = o.optString("content", "");
                if (!content.isEmpty()) {
                    if (!cacheKey.isEmpty()) csvCache.put(cacheKey, content);
                    return content;
                }
            } catch (Exception ignored) {
            }
        }

        // 2. Сжатый пакет смены с Яндекс Диска (app:/packs/<pack_id>.json.gz)
        if (block != null && block.packId != null && !block.packId.isEmpty() && isYandexEnabled()) {
            try {
                JSONObject pack = packCache.get(block.packId);
                if (pack == null) {
                    String rawPack = YandexDiskClient.downloadStringOrThrow("app:/packs/" + block.packId + ".json.gz", getYandexToken());
                    pack = new JSONObject(rawPack);
                    packCache.put(block.packId, pack);
                }
                JSONObject filesObj = pack.optJSONObject("files");
                if (filesObj != null) {
                    String text = !file.fileKey.isEmpty() ? filesObj.optString(file.fileKey, "") : "";
                    if (text.isEmpty() && !file.filename.isEmpty()) text = filesObj.optString(file.filename, "");
                    if (text.isEmpty()) {
                        String wantBase = baseName(file.fileKey.isEmpty() ? file.filename : file.fileKey).toLowerCase(Locale.ROOT);
                        JSONArray keys = filesObj.names();
                        if (keys != null) {
                            for (int i = 0; i < keys.length(); i++) {
                                String k = keys.optString(i, "");
                                if (baseName(k).toLowerCase(Locale.ROOT).equals(wantBase)) {
                                    text = filesObj.optString(k, "");
                                    break;
                                }
                            }
                        }
                    }
                    if (!text.isEmpty()) {
                        if (!cacheKey.isEmpty()) csvCache.put(cacheKey, text);
                        return text;
                    }
                }
            } catch (Exception e) {
                throw new IOException("Не удалось загрузить чертёж из облака: " + e.getMessage(), e);
            }
        }

        throw new IOException("Не удалось загрузить содержимое раскроя");
    }

    public String buildVisualizerPayloadJson(ShiftBlock block, List<ShiftFileItem> fileItems, String query, String title, boolean dark) throws Exception {
        return buildVisualizerPayloadJson(block, fileItems, query, title, dark, "");
    }

    public String buildVisualizerPayloadJson(ShiftBlock block, List<ShiftFileItem> fileItems, String query, String title, boolean dark, String initialExtraFilter) throws Exception {
        JSONArray filesArr = new JSONArray();
        for (ShiftFileItem fi : fileItems) {
            String csv = fetchCsvContentBlocking(block, fi);
            if (csv != null && !csv.isEmpty()) {
                JSONObject fo = new JSONObject();
                fo.put("name", fi.filename.isEmpty() ? "file.csv" : fi.filename);
                fo.put("content", csv);
                if (fi.filePath != null && !fi.filePath.isEmpty()) {
                    fo.put("path", fi.filePath);
                }
                if (block != null && block.isLaminated) {
                    fo.put("isLaminated", true);
                }
                filesArr.put(fo);
            }
        }
        if (filesArr.length() == 0) {
            throw new IOException("Не удалось загрузить файлы раскроя");
        }
        JSONObject payload = new JSONObject();
        payload.put("type", "LOAD_CSV_DATA");
        payload.put("files", filesArr);
        payload.put("initialQuery", query != null ? query : "");
        payload.put("initialExtraFilter", initialExtraFilter != null ? initialExtraFilter : "");
        payload.put("title", title != null ? title : (block != null ? block.folderName : "Смена"));
        payload.put("embedded", true);
        payload.put("theme", dark ? "dark" : "light");
        payload.put("holidayTheme", holidayRaw);
        payload.put("effectiveHolidayTheme", holidayEffective);
        payload.put("newYearTheme", "new_year".equals(holidayEffective));
        payload.put("lineName", block != null ? block.lineName : "");
        payload.put("shiftDate", block != null ? block.folderName : "");
        payload.put("folderPath", block != null ? block.sourcePath : "");
        payload.put("isLaminated", block != null && block.isLaminated);
        payload.put("yandexToken", getYandexToken());
        payload.put("serverUrl", ServerDiscovery.displayUrl(getServerBaseUrl()));
        return payload.toString();
    }

    // ==================== АРМИРОВАНИЕ НА СМЕНУ (ХЛЫСТ 6 М) ====================

    public static final double REINFORCEMENT_BAR_LENGTH_MM = 6000.0;

    public static final class ReinforcementItem {
        public final String key;
        public final String article;
        public final double totalMm;
        public final double totalMeters;
        public final int pieces;
        public final int bars;

        public ReinforcementItem(String key, String article, double totalMm, int pieces, int bars) {
            this.key = key;
            this.article = article;
            this.totalMm = totalMm;
            this.totalMeters = totalMm / 1000.0;
            this.pieces = pieces;
            this.bars = bars;
        }
    }

    public static final class ReinforcementResult {
        public final List<ReinforcementItem> items;
        public final int totalFiles;
        public final int failedCount;

        public ReinforcementResult(List<ReinforcementItem> items, int totalFiles, int failedCount) {
            this.items = items;
            this.totalFiles = totalFiles;
            this.failedCount = failedCount;
        }
    }

    public interface ReinforcementProgressListener {
        void onProgress(int done, int total);
    }

    private final LruCache<String, ReinforcementResult> reinforcementCache = new LruCache<>(32);

    public static String normalizeReinforcementKey(String article) {
        if (article == null) return "";
        return article.trim().toUpperCase(Locale.ROOT).replaceAll("\\s+", " ").replace('Х', 'X');
    }

    private String getReinforcementCacheKey(ShiftBlock block) {
        if (block == null) return "";
        int sz = block.files != null ? block.files.size() : 0;
        if (block.packId != null && !block.packId.isEmpty()) {
            return "pack|" + block.packId + "|" + sz;
        }
        return "dir|" + (block.sourcePath != null ? block.sourcePath : "")
                + "|" + (block.folderName != null ? block.folderName : "")
                + "|" + (block.dayNight != null ? block.dayNight : "")
                + "|" + sz;
    }

    public synchronized ReinforcementResult getCachedReinforcement(ShiftBlock block) {
        String key = getReinforcementCacheKey(block);
        return key.isEmpty() ? null : reinforcementCache.get(key);
    }

    private static final class ReinfAcc {
        final String key;
        final String article;
        double totalMm = 0.0;
        int pieces = 0;

        ReinfAcc(String key, String article) {
            this.key = key;
            this.article = article;
        }
    }

    private static void parseReinforcementFromCsvText(String csvText, Map<String, ReinfAcc> accMap) {
        if (csvText == null || csvText.isEmpty() || accMap == null) return;
        String[] lines = csvText.split("\\r?\\n");
        for (String rawLine : lines) {
            if (rawLine == null) continue;
            String trimmed = rawLine.trim();
            if (trimmed.length() < 8 || !trimmed.regionMatches(true, 0, "BARCODE", 0, 7)) continue;

            String delim = trimmed.indexOf(';') >= 0 ? ";" : ",";
            String[] cols = trimmed.split(delim, -1);
            if (cols.length <= 12) continue;

            String col1 = cols[1] != null ? cols[1].trim() : "";
            String col7 = cols[7] != null ? cols[7].trim() : "";
            if (col7.isEmpty() && (col1.isEmpty() || "0".equals(col1))) continue;

            String lenStr = cols[11] != null ? cols[11].trim() : "";
            String artRaw = cols[12] != null ? cols[12].trim() : "";
            if (artRaw.isEmpty() || "0".equals(artRaw) || "-".equals(artRaw) || lenStr.isEmpty()) continue;

            double lenMm;
            try {
                lenMm = Double.parseDouble(lenStr.replace(',', '.'));
            } catch (Exception ignored) {
                continue;
            }
            if (!Double.isFinite(lenMm) || lenMm <= 0.0) continue;

            String key = normalizeReinforcementKey(artRaw);
            if (key.isEmpty()) continue;

            ReinfAcc acc = accMap.get(key);
            if (acc == null) {
                acc = new ReinfAcc(key, artRaw);
                accMap.put(key, acc);
            }
            acc.totalMm += lenMm;
            acc.pieces += 1;
        }
    }

    public ReinforcementResult computeReinforcementBlocking(ShiftBlock block, ReinforcementProgressListener listener) {
        if (block == null || block.files == null || block.files.isEmpty()) {
            return new ReinforcementResult(Collections.emptyList(), 0, 0);
        }
        ReinforcementResult cached = getCachedReinforcement(block);
        if (cached != null) return cached;

        int total = block.files.size();
        Map<String, ReinfAcc> accMap = new HashMap<>();
        int done = 0;
        int failedCount = 0;

        for (ShiftFileItem fi : block.files) {
            try {
                String txt = fetchCsvContentBlocking(block, fi);
                if (txt != null && !txt.isEmpty()) {
                    parseReinforcementFromCsvText(txt, accMap);
                } else {
                    failedCount++;
                }
            } catch (Exception ignored) {
                failedCount++;
            }
            done++;
            if (listener != null) {
                listener.onProgress(done, total);
            }
        }

        List<ReinforcementItem> items = new ArrayList<>();
        for (ReinfAcc acc : accMap.values()) {
            double roundedMm = Math.round(acc.totalMm * 10.0) / 10.0;
            int bars = (int) Math.ceil(roundedMm / REINFORCEMENT_BAR_LENGTH_MM);
            items.add(new ReinforcementItem(acc.key, acc.article, roundedMm, acc.pieces, bars));
        }
        items.sort((a, b) -> {
            int c = Integer.compare(b.bars, a.bars);
            if (c != 0) return c;
            c = Double.compare(b.totalMm, a.totalMm);
            if (c != 0) return c;
            return a.article.compareToIgnoreCase(b.article);
        });

        ReinforcementResult res = new ReinforcementResult(items, total, failedCount);
        if (failedCount < total) {
            String key = getReinforcementCacheKey(block);
            if (!key.isEmpty()) {
                synchronized (this) {
                    reinforcementCache.put(key, res);
                }
            }
        }
        return res;
    }

    // ==================== ПАРСИНГ И СОРТИРОВКА БЛОКОВ ====================

    private ShiftBlock parseBlockFromJson(JSONObject bo, String lineName, int lineIdx, String fallbackDir) {
        ShiftBlock b = new ShiftBlock();
        b.folderName = bo.optString("folder_name", bo.optString("folderName", ""));
        b.lineName = bo.optString("lineName", lineName != null ? lineName : getLineName(lineIdx));
        b.lineIndex = lineIdx;
        b.sourcePath = bo.optString("sourcePath", fallbackDir != null ? fallbackDir : "");
        b.packId = bo.optString("pack_id", bo.optString("packId", ""));
        b.weekday = bo.optString("weekday", "");
        b.fullWeekday = getFullWeekday(b.weekday);
        b.dayNight = bo.optString("day_night", bo.optString("dayNight", ""));
        b.processed = bo.optBoolean("processed", true);
        b.error = bo.optString("error", "");
        b.isLaminated = (lineIdx == 2) || b.lineName.toLowerCase(Locale.ROOT).contains("ламинац");

        JSONObject tc = bo.optJSONObject("total_counts");
        if (tc != null) {
            b.imposts = tc.has("Ипостов") ? tc.optInt("Ипостов", 0) : tc.optInt("Импостов", 0);
            b.sashes = tc.optInt("Створки", 0);
            b.frames = tc.optInt("Рамы", 0);
            b.zap = tc.optInt("Заполнения", 0);
        } else {
            b.imposts = bo.optInt("imposts", 0);
            b.sashes = bo.optInt("sashes", 0);
            b.frames = bo.optInt("frames", 0);
            b.zap = bo.optInt("zap", 0);
        }

        b.dateMs = extractDateMs(b.folderName, b.sourcePath);

        JSONArray pf = bo.optJSONArray("processed_files");
        if (pf == null) pf = bo.optJSONArray("files");
        if (pf != null) {
            for (int i = 0; i < pf.length(); i++) {
                JSONObject fo = pf.optJSONObject(i);
                if (fo == null) continue;
                ShiftFileItem fi = new ShiftFileItem();
                fi.filename = fo.optString("filename", fo.optString("name", ""));
                fi.fileKey = fo.optString("file_key", fo.optString("fileKey", ""));
                fi.filePath = fo.optString("file_path", fo.optString("filePath", ""));
                JSONObject fc = fo.optJSONObject("counts");
                if (fc != null) {
                    fi.imposts = fc.has("Ипостов") ? fc.optInt("Ипостов", 0) : fc.optInt("Импостов", 0);
                    fi.sashes = fc.optInt("Створки", 0);
                    fi.frames = fc.optInt("Рамы", 0);
                } else {
                    fi.imposts = fo.optInt("imposts", 0);
                    fi.sashes = fo.optInt("sashes", 0);
                    fi.frames = fo.optInt("frames", 0);
                }
                JSONArray ord = fo.optJSONArray("orders");
                if (ord != null) {
                    for (int k = 0; k < ord.length(); k++) {
                        String ov = ord.optString(k, "").trim();
                        if (!ov.isEmpty()) fi.orders.add(ov);
                    }
                }
                b.files.add(fi);
            }
        }
        return b;
    }

    private JSONObject serializeBlock(ShiftBlock b) throws Exception {
        JSONObject o = new JSONObject();
        o.put("folder_name", b.folderName);
        o.put("lineName", b.lineName);
        o.put("sourcePath", b.sourcePath);
        o.put("pack_id", b.packId);
        o.put("weekday", b.weekday);
        o.put("day_night", b.dayNight);
        o.put("processed", b.processed);
        o.put("error", b.error);
        o.put("imposts", b.imposts);
        o.put("sashes", b.sashes);
        o.put("frames", b.frames);
        o.put("zap", b.zap);
        JSONArray fa = new JSONArray();
        for (ShiftFileItem fi : b.files) {
            JSONObject fo = new JSONObject();
            fo.put("filename", fi.filename);
            fo.put("file_key", fi.fileKey);
            fo.put("file_path", fi.filePath);
            fo.put("imposts", fi.imposts);
            fo.put("sashes", fi.sashes);
            fo.put("frames", fi.frames);
            JSONArray oa = new JSONArray();
            for (String ord : fi.orders) oa.put(ord);
            fo.put("orders", oa);
            fa.put(fo);
        }
        o.put("files", fa);
        return o;
    }

    private List<ShiftBlock> trimAndSortBlocks(List<ShiftBlock> raw, int limit) {
        Map<String, ShiftBlock> dedup = new LinkedHashMap<>();
        for (ShiftBlock b : raw) {
            String key = (b.dateMs > 0 ? String.valueOf(b.dateMs) : b.folderName.toLowerCase(Locale.ROOT))
                    + "|" + b.dayNight.toLowerCase(Locale.ROOT);
            ShiftBlock prev = dedup.get(key);
            if (prev == null || scoreBlock(b) >= scoreBlock(prev)) {
                dedup.put(key, b);
            }
        }
        List<ShiftBlock> dated = new ArrayList<>();
        List<ShiftBlock> undated = new ArrayList<>();
        for (ShiftBlock b : dedup.values()) {
            if (b.dateMs > 0) dated.add(b);
            else undated.add(b);
        }
        // Берём самые свежие limit штук, а затем сортируем по возрастанию даты (как в клиенте)
        Collections.sort(dated, (a, b) -> Long.compare(b.dateMs, a.dateMs));
        if (dated.size() > limit) dated = new ArrayList<>(dated.subList(0, limit));
        Collections.sort(dated, (a, b) -> {
            int cmp = Long.compare(a.dateMs, b.dateMs);
            if (cmp != 0) return cmp;
            return a.dayNight.compareToIgnoreCase(b.dayNight);
        });
        dated.addAll(undated);
        return dated;
    }

    private int scoreBlock(ShiftBlock b) {
        int s = b.processed ? 1_000_000 : 0;
        s += b.files.size() * 1000;
        if (!b.packId.isEmpty()) s += 500;
        s += b.imposts + b.sashes + b.frames + b.zap;
        return s;
    }

    public static String getMonthTitleRu(long dateMs) {
        if (dateMs <= 0) return "";
        Calendar c = Calendar.getInstance();
        c.setTimeInMillis(dateMs);
        int m = c.get(Calendar.MONTH);
        int y = c.get(Calendar.YEAR);
        String mn = (m >= 0 && m < 12) ? MONTHS_RU[m] : "";
        if (!mn.isEmpty()) mn = Character.toUpperCase(mn.charAt(0)) + mn.substring(1);
        return mn + " " + y;
    }

    public static long extractDateMs(String folderName, String sourcePath) {
        if (folderName == null || folderName.isEmpty()) return 0L;
        int hintYear = 0;
        if (sourcePath != null) {
            Matcher ym = PAT_YEAR_PATH.matcher(sourcePath);
            if (ym.find()) {
                try { hintYear = Integer.parseInt(ym.group(1)); } catch (Exception ignored) {}
            }
        }
        Matcher m = PAT_ISO_DATE.matcher(folderName);
        if (m.find()) return makeDateMs(Integer.parseInt(m.group(1)), Integer.parseInt(m.group(2)), Integer.parseInt(m.group(3)));
        m = PAT_DMY4.matcher(folderName);
        if (m.find()) return makeDateMs(Integer.parseInt(m.group(3)), Integer.parseInt(m.group(2)), Integer.parseInt(m.group(1)));
        m = PAT_DMY2.matcher(folderName);
        if (m.find()) return makeDateMs(2000 + Integer.parseInt(m.group(3)), Integer.parseInt(m.group(2)), Integer.parseInt(m.group(1)));
        m = PAT_DM.matcher(folderName);
        if (m.find()) {
            Calendar now = Calendar.getInstance(TZ_SARATOV);
            int y = hintYear > 0 ? hintYear : now.get(Calendar.YEAR);
            long ts = makeDateMs(y, Integer.parseInt(m.group(2)), Integer.parseInt(m.group(1)));
            if (hintYear == 0 && ts > now.getTimeInMillis() + 45L * 86400_000L) {
                ts = makeDateMs(y - 1, Integer.parseInt(m.group(2)), Integer.parseInt(m.group(1)));
            }
            return ts;
        }
        return 0L;
    }

    private static long makeDateMs(int y, int mo, int d) {
        if (mo < 1 || mo > 12 || d < 1 || d > 31) return 0L;
        Calendar c = Calendar.getInstance(TZ_SARATOV);
        c.setLenient(false);
        try {
            c.set(y, mo - 1, d, 0, 0, 0);
            c.set(Calendar.MILLISECOND, 0);
            return c.getTimeInMillis();
        } catch (Exception e) {
            return 0L;
        }
    }

    public static String getFullWeekday(String shortWd) {
        if (shortWd == null) return "";
        String u = shortWd.trim().toUpperCase(Locale.ROOT).replace(".", "");
        switch (u) {
            case "ПН": return "Понедельник";
            case "ВТ": return "Вторник";
            case "СР": return "Среда";
            case "ЧТ": return "Четверг";
            case "ПТ": return "Пятница";
            case "СБ": return "Суббота";
            case "ВС": return "Воскресенье";
            default: return shortWd.trim();
        }
    }

    public static long normTsMs(long raw) {
        if (raw <= 0L) return 0L;
        return raw < 10_000_000_000L ? raw * 1000L : raw;
    }

    private static int clamp(int v, int min, int max) {
        return Math.max(min, Math.min(max, v));
    }

    private static double clampDouble(double v, double def) {
        if (Double.isNaN(v) || Double.isInfinite(v) || v < 0 || v > 1000) return def;
        return Math.round(v * 10000.0) / 10000.0;
    }

    private static String formatUtcIsoNow() {
        SimpleDateFormat sdf = new SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.US);
        sdf.setTimeZone(TimeZone.getTimeZone("UTC"));
        return sdf.format(new Date());
    }

    private static String baseName(String p) {
        if (p == null) return "";
        int s = Math.max(p.lastIndexOf('/'), p.lastIndexOf('\\'));
        return s >= 0 ? p.substring(s + 1) : p;
    }

    private static byte[] readAllBytes(java.io.InputStream is) throws IOException {
        java.io.ByteArrayOutputStream baos = new java.io.ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n;
        while ((n = is.read(buf)) != -1) baos.write(buf, 0, n);
        is.close();
        return baos.toByteArray();
    }

    public String sendFeedbackBlocking(String type, String author, String message, String appVersion) {
        if (!isYandexEnabled() || getYandexToken().isEmpty()) {
            return "Отправка временно недоступна";
        }
        try {
            String cid = getClientId();
            String cidShort = cid.replaceAll("[^a-zA-Z0-9]", "");
            if (cidShort.length() > 8) cidShort = cidShort.substring(cidShort.length() - 8);
            if (cidShort.isEmpty()) cidShort = "user";
            String stamp = new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(new Date());
            String rnd = Integer.toHexString((int) (System.nanoTime() & 0xFFFF));
            String fbId = "fb_" + stamp + "_" + cidShort + "_" + rnd;

            JSONObject ctx = new JSONObject();
            ctx.put("device_type", isTvDevice ? "tv" : "phone");
            ctx.put("platform", (isTvDevice ? "Android TV " : "Android ") + Build.VERSION.RELEASE);
            ctx.put("app_version", appVersion != null ? appVersion : "");
            ctx.put("data_source", lastDataSource);

            JSONObject payload = new JSONObject();
            payload.put("id", fbId);
            payload.put("created_at", formatUtcIsoNow());
            payload.put("type", (type != null && !type.isEmpty()) ? type : "idea");
            payload.put("author", (author != null && !author.trim().isEmpty()) ? author.trim() : "Аноним");
            payload.put("message", message != null ? message.trim() : "");
            payload.put("client_id", cid);
            payload.put("context", ctx);

            YandexDiskClient.uploadStringOrThrow("app:/feedback/" + fbId + ".json", payload.toString(2), getYandexToken());
            return "";
        } catch (Exception e) {
            return e.getMessage() != null ? e.getMessage() : "Ошибка отправки";
        }
    }
}
