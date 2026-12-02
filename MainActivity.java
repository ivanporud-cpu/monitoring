package com.production.monitoring;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.app.AlertDialog;
import android.app.UiModeManager;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ImageDecoder;
import android.graphics.pdf.PdfRenderer;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.ParcelFileDescriptor;
import android.text.InputType;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.view.inputmethod.InputMethodManager;
import android.webkit.JavascriptInterface;
import android.webkit.JsResult;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.core.app.ActivityCompat;
import androidx.core.content.ContextCompat;
import androidx.core.content.FileProvider;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsControllerCompat;
import androidx.work.Constraints;
import androidx.work.ExistingPeriodicWorkPolicy;
import androidx.work.NetworkType;
import androidx.work.PeriodicWorkRequest;
import androidx.work.WorkManager;

import com.google.zxing.integration.android.IntentIntegrator;
import com.google.zxing.integration.android.IntentResult;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

public class MainActivity extends Activity {

    private static final String PREFS_NAME = "monitoring_prefs";
    private static final String KEY_SERVER_URL = "server_url";
    private static final String KEY_APP_THEME = "app_theme";
    private static final String KEY_TV_ROTATION = "tv_rotation_deg";
    private static final String KEY_TV_DPAD_PHYSICAL = "tv_dpad_physical";
    private static final String GITHUB_LATEST_RELEASE_API =
            "https://api.github.com/repos/ivanporud-cpu/monitoring/releases/latest";
    private static final String PERIODIC_WORK_NAME = "new_day_periodic_check";
    private static final int REQ_POST_NOTIFICATIONS = 2001;
    private static final int REQ_CAMERA_PERMISSION = 2002;
    private String pendingScanTarget = "global";

    private RotatableHostLayout rotatableHost;
    private FrameLayout rootContainer;
    private int tvRotationDegrees = 0;
    private boolean tvDpadPhysicalMode = false;
    private WebView webView;
    private WebView visualizerWebView;
    private boolean visualizerPageReady = false;
    private volatile String pendingVisualizerPayload = "";

    private SharedPreferences prefs;
    private String cachedHtml;
    private String cachedVisualizerHtml;
    public static final String KEY_NOTIF_HISTORY = "notification_history_json";

    private String activeBaseUrl = "";
    private long lastBackPressMs = 0L;
    private int pendingOpenLineIdx = -1;
    private boolean isAndroidTvDevice = false;
    private volatile String pendingUpdateApkUrl = "";
    private volatile String pendingUpdateTag = "";
    private volatile String pendingUpdateNotes = "";

    private final AtomicBoolean isAutoDiscovering = new AtomicBoolean(false);
    private volatile long lastAutoDiscoveryMs = 0L;
    private final ConcurrentHashMap<String, String> asyncResults = new ConcurrentHashMap<>();
    private final ExecutorService bannerMediaPool = Executors.newFixedThreadPool(2);
    private final ConcurrentHashMap<String, Object> bannerFileLocks = new ConcurrentHashMap<>();
    private static final String BANNER_CACHE_URL_PREFIX = "/__banner_cache__/";
    private long lastTvRepeatKeyMs = 0L;

    @SuppressLint("SetJavaScriptEnabled")
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        isAndroidTvDevice = detectAndroidTv();
        prefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE);
        boolean startDark = "dark".equals(prefs.getString(KEY_APP_THEME, "light"));
        int startBgColor = Color.parseColor(startDark ? "#0f1626" : "#F2F2F2");

        Window window = getWindow();
        window.addFlags(WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS);

        // Инициализируем токен Яндекс Диска по умолчанию, если он ещё не сохранён
        if (!prefs.contains(NewDayWorker.KEY_YANDEX_TOKEN)) {
            prefs.edit()
                    .putString(NewDayWorker.KEY_YANDEX_TOKEN, NewDayWorker.DEFAULT_YANDEX_TOKEN)
                    .putBoolean(NewDayWorker.KEY_YANDEX_ENABLED, true)
                    .apply();
        }

        handleNotificationIntent(getIntent());
        NewDayWorker.ensureNotificationChannel(this);
        NewDayWorker.clearPendingNotifications(this);
        requestNotificationPermissionIfNeeded();
        scheduleBackgroundNewDayCheck();

        tvRotationDegrees = isAndroidTvDevice ? normalizeTvRotation(prefs.getInt(KEY_TV_ROTATION, 0)) : 0;
        tvDpadPhysicalMode = isAndroidTvDevice && prefs.getBoolean(KEY_TV_DPAD_PHYSICAL, false);

        rotatableHost = new RotatableHostLayout(this);
        rotatableHost.setBackgroundColor(startBgColor);

        rootContainer = new FrameLayout(this);
        rootContainer.setBackgroundColor(startBgColor);
        rootContainer.setClipChildren(false);
        rootContainer.setClipToPadding(false);
        rotatableHost.addView(rootContainer, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
        ));
        rotatableHost.setRotationDegrees(tvRotationDegrees);
        setContentView(rotatableHost);

        webView = new WebView(this);
        webView.setBackgroundColor(startBgColor);
        applySystemBarsTheme(startDark);
        configureWebViewSettings(webView);
        if (isAndroidTvDevice) {
            webView.setFocusable(true);
            webView.setFocusableInTouchMode(true);
        }
        rootContainer.addView(webView, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
        ));

        webView.addJavascriptInterface(new AndroidBridge(), "AndroidApp");
        if (isAndroidTvDevice) {
            webView.requestFocus();
        }

        webView.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView view, String url) {
                return false;
            }

            @Override
            public WebResourceResponse shouldInterceptRequest(WebView view, WebResourceRequest request) {
                if (request != null && request.getUrl() != null) {
                    WebResourceResponse cached = interceptBannerCacheRequest(
                            request.getUrl().getPath(),
                            request.getMethod(),
                            request.getRequestHeaders()
                    );
                    if (cached != null) return cached;
                }
                return super.shouldInterceptRequest(view, request);
            }

            @Override
            @SuppressWarnings("deprecation")
            public WebResourceResponse shouldInterceptRequest(WebView view, String url) {
                if (url != null) {
                    try {
                        WebResourceResponse cached = interceptBannerCacheRequest(Uri.parse(url).getPath(), "GET", null);
                        if (cached != null) return cached;
                    } catch (Exception ignored) {
                    }
                }
                return super.shouldInterceptRequest(view, url);
            }
        });

        webView.setWebChromeClient(new WebChromeClient() {
            @Override
            public boolean onJsAlert(WebView view, String url, String message, final JsResult result) {
                new AlertDialog.Builder(MainActivity.this)
                        .setTitle("МСК-Технологии")
                        .setMessage(message)
                        .setPositiveButton("ОК", (d, w) -> result.confirm())
                        .setOnCancelListener(d -> result.cancel())
                        .show();
                return true;
            }

            @Override
            public boolean onJsConfirm(WebView view, String url, String message, final JsResult result) {
                new AlertDialog.Builder(MainActivity.this)
                        .setTitle("МСК-Технологии")
                        .setMessage(message)
                        .setPositiveButton("Да", (d, w) -> result.confirm())
                        .setNegativeButton("Отмена", (d, w) -> result.cancel())
                        .setOnCancelListener(d -> result.cancel())
                        .show();
                return true;
            }
        });

        cachedHtml = readAssetHtml("index.html");

        String savedUrl = normalizeUrl(prefs.getString(KEY_SERVER_URL, ""));
        if (savedUrl.isEmpty()) {
            loadWithBaseUrl("http://localhost/");
        } else {
            loadWithBaseUrl(savedUrl);
        }

        // Тихая фоновая проверка и автопоиск сервера без всплывающих окон
        silentDiscoverServer(false);
        checkForAppUpdate(false);
    }

    @SuppressLint("SetJavaScriptEnabled")
    private void configureWebViewSettings(WebView wv) {
        WebSettings s = wv.getSettings();
        s.setJavaScriptEnabled(true);
        s.setMediaPlaybackRequiresUserGesture(false);
        s.setDomStorageEnabled(true);
        s.setDatabaseEnabled(true);
        s.setAllowFileAccess(true);
        s.setAllowContentAccess(true);
        s.setUseWideViewPort(true);
        s.setLoadWithOverviewMode(true);
        s.setSupportZoom(true);
        s.setBuiltInZoomControls(true);
        s.setDisplayZoomControls(false);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
            s.setMixedContentMode(WebSettings.MIXED_CONTENT_ALWAYS_ALLOW);
        }
    }

    // ==================== ВСТРОЕННЫЙ ВИЗУАЛИЗАТОР ЧЕРТЕЖЕЙ ====================

    private boolean resolveVisualizerDarkTheme(String payloadJson) {
        String theme = prefs != null ? prefs.getString(KEY_APP_THEME, "light") : "light";
        if (payloadJson != null && !payloadJson.isEmpty()) {
            try {
                JSONObject obj = new JSONObject(payloadJson);
                String t = obj.optString("theme", "");
                if ("light".equals(t) || "dark".equals(t)) {
                    theme = t;
                }
            } catch (Exception ignored) {
            }
        }
        return "dark".equals(theme);
    }

    private void showVisualizerOverlay(final String payloadJson) {
        pendingVisualizerPayload = payloadJson != null ? payloadJson : "";
        final boolean visDark = resolveVisualizerDarkTheme(pendingVisualizerPayload);
        final int visBgColor = Color.parseColor(visDark ? "#0d1117" : "#F2F2F2");

        runOnUiThread(() -> {
            if (isFinishing() || isDestroyed()) return;

            if (visualizerWebView == null) {
                if (cachedVisualizerHtml == null) {
                    cachedVisualizerHtml = readAssetHtml("frame_visualizer-v7.html");
                }
                visualizerWebView = new WebView(MainActivity.this);
                visualizerWebView.setBackgroundColor(visBgColor);
                configureWebViewSettings(visualizerWebView);
                if (isAndroidTvDevice) {
                    visualizerWebView.setFocusable(true);
                    visualizerWebView.setFocusableInTouchMode(true);
                }
                visualizerWebView.addJavascriptInterface(new VisualizerBridge(), "AndroidVisualizer");

                visualizerWebView.setWebViewClient(new WebViewClient() {
                    @Override
                    public void onPageFinished(WebView view, String url) {
                        super.onPageFinished(view, url);
                        visualizerPageReady = true;
                        view.evaluateJavascript(
                                "if (window.loadExternalCsvData && window.AndroidVisualizer) {" +
                                        "var p = window.AndroidVisualizer.getPayload();" +
                                        "if (p) window.loadExternalCsvData(p);" +
                                        "}",
                                null
                        );
                        if (isAndroidTvDevice) {
                            view.requestFocus();
                        }
                    }
                });
                visualizerWebView.setWebChromeClient(new WebChromeClient());

                rootContainer.addView(visualizerWebView, new FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT
                ));

                String base = (activeBaseUrl != null && !activeBaseUrl.isEmpty()) ? activeBaseUrl : "http://localhost/";
                visualizerPageReady = false;
                visualizerWebView.loadDataWithBaseURL(base, cachedVisualizerHtml, "text/html", "UTF-8", base);
                if (isAndroidTvDevice) {
                    visualizerWebView.requestFocus();
                }
            } else {
                visualizerWebView.setBackgroundColor(visBgColor);
                visualizerWebView.setVisibility(View.VISIBLE);
                visualizerWebView.bringToFront();
                if (isAndroidTvDevice) {
                    visualizerWebView.requestFocus();
                }
                if (visualizerPageReady) {
                    visualizerWebView.evaluateJavascript(
                            "if (window.loadExternalCsvData && window.AndroidVisualizer) {" +
                                    "var p = window.AndroidVisualizer.getPayload();" +
                                    "if (p) window.loadExternalCsvData(p);" +
                                    "}",
                            null
                    );
                }
            }
        });
    }

    private void hideVisualizerOverlay() {
        runOnUiThread(() -> {
            if (visualizerWebView != null) {
                visualizerWebView.setVisibility(View.GONE);
            }
            if (isAndroidTvDevice && webView != null) {
                webView.requestFocus();
            }
        });
    }

    private class VisualizerBridge {
        @JavascriptInterface
        public String getPayload() {
            return pendingVisualizerPayload;
        }

        @JavascriptInterface
        public void close() {
            hideVisualizerOverlay();
        }

        @JavascriptInterface
        public boolean reportIssue(final String issueJson) {
            if (issueJson == null || issueJson.trim().isEmpty()) return false;
            final String token = prefs.getString(NewDayWorker.KEY_YANDEX_TOKEN, NewDayWorker.DEFAULT_YANDEX_TOKEN);
            if (token == null || token.trim().isEmpty()) return false;
            String issueId = "iss_" + System.currentTimeMillis();
            try {
                JSONObject obj = new JSONObject(issueJson);
                String parsedId = obj.optString("id", "").trim();
                if (!parsedId.isEmpty()) issueId = parsedId.replaceAll("[^a-zA-Z0-9_-]", "");
            } catch (Exception ignored) {
            }
            final String finalId = issueId;
            final String effectiveToken = token.trim();
            new Thread(() -> {
                try {
                    NewDayWorker.uploadYandexStringOrThrow("app:/issues/" + finalId + ".json", issueJson, effectiveToken);
                } catch (Exception firstErr) {
                    try {
                        NewDayWorker.uploadYandexStringOrThrow("app:/issues__" + finalId + ".json", issueJson, effectiveToken);
                    } catch (Exception ignored) {
                    }
                }
            }).start();
            return true;
        }
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        handleNotificationIntent(intent);
        NewDayWorker.clearPendingNotifications(this);
        hideVisualizerOverlay();
        if (webView != null && pendingOpenLineIdx >= 0) {
            final int idx = pendingOpenLineIdx;
            pendingOpenLineIdx = -1;
            webView.evaluateJavascript(
                    "if (typeof isFolderConfigured === 'function' && isFolderConfigured(" + idx + ")) {" +
                            "activeIndex = " + idx + "; currentDirectory = folderPaths[" + idx + "]; updateActiveDisplay();" +
                            "if (blocksByFolder[" + idx + "]) { currentBlocks = blocksByFolder[" + idx + "]; displayBlocks(currentBlocks); prepareChartDataFromBlocks(currentBlocks); }" +
                            "if (typeof refreshAllFolders === 'function') refreshAllFolders();" +
                            "}",
                    null
            );
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        NewDayWorker.clearPendingNotifications(this);
        if (webView != null) {
            webView.postDelayed(() -> {
                if (!isFinishing() && !isDestroyed() && webView != null) {
                    webView.evaluateJavascript(
                            "if (typeof fetchServerUiConfig === 'function') fetchServerUiConfig();",
                            null
                    );
                }
            }, 400);
        }
    }

    private void handleNotificationIntent(Intent intent) {
        if (intent != null && intent.hasExtra(NewDayWorker.EXTRA_OPEN_LINE_IDX)) {
            pendingOpenLineIdx = intent.getIntExtra(NewDayWorker.EXTRA_OPEN_LINE_IDX, -1);
            intent.removeExtra(NewDayWorker.EXTRA_OPEN_LINE_IDX);
        }
    }

    private void requestNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT >= 33) {
            if (ContextCompat.checkSelfPermission(this, "android.permission.POST_NOTIFICATIONS")
                    != PackageManager.PERMISSION_GRANTED) {
                ActivityCompat.requestPermissions(
                        this,
                        new String[]{"android.permission.POST_NOTIFICATIONS"},
                        REQ_POST_NOTIFICATIONS
                );
            }
        }
    }

    // ==================== СКАНЕР ШТРИХ-КОДОВ ====================

    private void launchBarcodeScanner(final String target) {
        pendingScanTarget = (target != null && !target.isEmpty()) ? target : "global";
        runOnUiThread(() -> {
            if (isFinishing() || isDestroyed()) return;
            if (ContextCompat.checkSelfPermission(MainActivity.this, android.Manifest.permission.CAMERA)
                    != PackageManager.PERMISSION_GRANTED) {
                ActivityCompat.requestPermissions(
                        MainActivity.this,
                        new String[]{android.Manifest.permission.CAMERA},
                        REQ_CAMERA_PERMISSION
                );
                return;
            }
            openZxingScanner();
        });
    }

    private void openZxingScanner() {
        IntentIntegrator integrator = new IntentIntegrator(this);
        integrator.setDesiredBarcodeFormats(IntentIntegrator.ALL_CODE_TYPES);
        integrator.setPrompt("Наведите на правый штрих-код (напр. C1/18467/8)\nКнопки громкости — фонарик");
        integrator.setBeepEnabled(true);
        integrator.setOrientationLocked(false);
        integrator.initiateScan();
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == REQ_CAMERA_PERMISSION) {
            if (grantResults != null && grantResults.length > 0
                    && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
                openZxingScanner();
            } else {
                Toast.makeText(this, "Нужен доступ к камере для сканирования штрих-кода", Toast.LENGTH_LONG).show();
            }
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        IntentResult result = IntentIntegrator.parseActivityResult(requestCode, resultCode, data);
        if (result != null) {
            String contents = result.getContents();
            if (contents != null && !contents.trim().isEmpty() && webView != null) {
                final String safeTarget = JSONObject.quote(pendingScanTarget != null ? pendingScanTarget : "global");
                final String safeCode = JSONObject.quote(contents.trim());
                runOnUiThread(() -> webView.evaluateJavascript(
                        "if (window.__onBarcodeScanned) window.__onBarcodeScanned(" + safeTarget + ", " + safeCode + ");",
                        null
                ));
            }
            return;
        }
        super.onActivityResult(requestCode, resultCode, data);
    }

    private void scheduleBackgroundNewDayCheck() {
        Constraints constraints = new Constraints.Builder()
                .setRequiredNetworkType(NetworkType.CONNECTED)
                .build();

        PeriodicWorkRequest periodicRequest = new PeriodicWorkRequest.Builder(
                NewDayWorker.class,
                15,
                TimeUnit.MINUTES
        )
                .setConstraints(constraints)
                .build();

        WorkManager.getInstance(this).enqueueUniquePeriodicWork(
                PERIODIC_WORK_NAME,
                ExistingPeriodicWorkPolicy.KEEP,
                periodicRequest
        );
    }

    // ==================== ТИХИЙ АВТОПОИСК СЕРВЕРА ====================

    private void silentDiscoverServer(final boolean forceFullScan) {
        if (!NewDayWorker.isWifiOrLanConnected(this)) {
            return;
        }
        long now = System.currentTimeMillis();
        if (!forceFullScan && (now - lastAutoDiscoveryMs < 15000L)) {
            return;
        }
        if (!isAutoDiscovering.compareAndSet(false, true)) {
            return;
        }
        lastAutoDiscoveryMs = now;

        new Thread(() -> {
            try {
                List<String> found = NewDayWorker.findWorkingServers(MainActivity.this, prefs, forceFullScan);
                if (found == null || found.isEmpty()) {
                    return;
                }

                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed()) return;

                    if (found.size() == 1) {
                        String targetUrl = normalizeUrl(found.get(0));
                        if (!targetUrl.equals(activeBaseUrl)) {
                            prefs.edit().putString(KEY_SERVER_URL, targetUrl).apply();
                            loadWithBaseUrl(targetUrl);
                            Toast.makeText(MainActivity.this,
                                    "Сервер найден: " + displayUrl(targetUrl), Toast.LENGTH_SHORT).show();
                        }
                    } else if (found.size() > 1) {
                        showServerSelectionDialog(found, false);
                    }
                });
            } finally {
                isAutoDiscovering.set(false);
            }
        }).start();
    }

    // ==================== АВТООБНОВЛЕНИЕ ЧЕРЕЗ GITHUB RELEASES ====================

    private void applySystemBarsTheme(final boolean isDark) {
        try {
            Window window = getWindow();
            int barColor = Color.parseColor(isDark ? "#0f1626" : "#F2F2F2");
            window.setStatusBarColor(barColor);
            window.setNavigationBarColor(barColor);

            WindowInsetsControllerCompat controller =
                    WindowCompat.getInsetsController(window, window.getDecorView());
            if (controller != null) {
                controller.setAppearanceLightStatusBars(!isDark);
                controller.setAppearanceLightNavigationBars(!isDark);
            }
            if (rotatableHost != null) {
                rotatableHost.setBackgroundColor(barColor);
            }
            if (rootContainer != null) {
                rootContainer.setBackgroundColor(barColor);
            }
            if (webView != null) {
                webView.setBackgroundColor(barColor);
            }
            if (visualizerWebView != null) {
                visualizerWebView.setBackgroundColor(Color.parseColor(isDark ? "#0d1117" : "#F2F2F2"));
            }
        } catch (Exception ignored) {
        }
    }

    private int getCurrentVersionCode() {
        try {
            PackageInfo pi = getPackageManager().getPackageInfo(getPackageName(), 0);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                return (int) pi.getLongVersionCode();
            }
            return pi.versionCode;
        } catch (Exception e) {
            return 1;
        }
    }

    private String getCurrentVersionName() {
        try {
            PackageInfo pi = getPackageManager().getPackageInfo(getPackageName(), 0);
            if (pi.versionName != null && !pi.versionName.trim().isEmpty()) {
                return pi.versionName.trim();
            }
        } catch (Exception ignored) {
        }
        return "1." + getCurrentVersionCode();
    }

    private void checkForAppUpdate(final boolean manual) {
        if (manual) {
            runOnUiThread(() -> Toast.makeText(MainActivity.this, "Проверка обновлений...", Toast.LENGTH_SHORT).show());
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
                        runOnUiThread(() -> Toast.makeText(MainActivity.this,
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
                        runOnUiThread(() -> {
                            if (isFinishing() || isDestroyed()) return;
                            new AlertDialog.Builder(MainActivity.this)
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
                        runOnUiThread(() -> Toast.makeText(MainActivity.this,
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

                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed()) return;
                    // Показываем плашку обновления со списком изменений в основном интерфейсе
                    if (webView != null) {
                        String jsCall = "if (window.__showAppUpdateBanner) window.__showAppUpdateBanner("
                                + JSONObject.quote(finalTag) + ", "
                                + JSONObject.quote(finalChangelog) + ", "
                                + JSONObject.quote(finalApkUrl) + ");";
                        webView.evaluateJavascript(jsCall, null);
                    }
                    // Диалог со списком изменений (при ручной проверке и при автообнаружении)
                    String dialogMsg = "Текущая версия: v" + getCurrentVersionName()
                            + "\nНовая версия: " + finalTag
                            + "\n\nЧто нового:\n" + finalChangelog
                            + "\n\nСкачать и установить сейчас?";
                    new AlertDialog.Builder(MainActivity.this)
                            .setTitle("Доступно обновление " + finalTag)
                            .setMessage(dialogMsg)
                            .setPositiveButton("Обновить", (d, w) -> downloadAndInstallApk(finalApkUrl))
                            .setNegativeButton("Позже", null)
                            .show();
                });
            } catch (Exception e) {
                if (manual) {
                    runOnUiThread(() -> Toast.makeText(MainActivity.this,
                            "Нет связи с GitHub для проверки обновлений", Toast.LENGTH_LONG).show());
                }
            } finally {
                if (conn != null) conn.disconnect();
            }
        }).start();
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

    private void downloadAndInstallApk(final String apkUrl) {
        final AlertDialog progressDialog = new AlertDialog.Builder(this)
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

                File apkFile = new File(getCacheDir(), "update.apk");
                try (InputStream in = conn.getInputStream();
                     FileOutputStream out = new FileOutputStream(apkFile)) {
                    byte[] buf = new byte[8192];
                    int len;
                    while ((len = in.read(buf)) != -1) {
                        out.write(buf, 0, len);
                    }
                }

                runOnUiThread(() -> {
                    try { progressDialog.dismiss(); } catch (Exception ignored) {}
                    Uri apkUri = FileProvider.getUriForFile(
                            MainActivity.this,
                            getPackageName() + ".fileprovider",
                            apkFile
                    );
                    Intent intent = new Intent(Intent.ACTION_VIEW);
                    intent.setDataAndType(apkUri, "application/vnd.android.package-archive");
                    intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
                    startActivity(intent);
                });
            } catch (Exception e) {
                runOnUiThread(() -> {
                    try { progressDialog.dismiss(); } catch (Exception ignored) {}
                    Toast.makeText(MainActivity.this, "Ошибка загрузки: " + e.getMessage(), Toast.LENGTH_LONG).show();
                });
            } finally {
                if (conn != null) conn.disconnect();
            }
        }).start();
    }

    // ==================== ПОДКЛЮЧЕНИЕ И РУЧНОЙ ВЫБОР ====================

    private String readAssetHtml(String assetName) {
        StringBuilder sb = new StringBuilder();
        try (InputStream is = getAssets().open(assetName);
             BufferedReader br = new BufferedReader(new InputStreamReader(is, StandardCharsets.UTF_8))) {
            String line;
            while ((line = br.readLine()) != null) {
                sb.append(line).append('\n');
            }
        } catch (Exception e) {
            return "<html><body style='background:#111;color:#fff;font-family:sans-serif;padding:24px;'>Ошибка загрузки " + assetName + ": " + e.getMessage() + "</body></html>";
        }
        return sb.toString();
    }

    private String normalizeUrl(String raw) {
        return NewDayWorker.normalizeBaseUrl(raw);
    }

    private String displayUrl(String raw) {
        String u = normalizeUrl(raw);
        if (u.endsWith("/")) {
            return u.substring(0, u.length() - 1);
        }
        return u;
    }

    private void loadWithBaseUrl(String baseUrl) {
        activeBaseUrl = baseUrl;
        webView.loadDataWithBaseURL(baseUrl, cachedHtml, "text/html", "UTF-8", baseUrl);
    }

    private void applyAndConnect(String rawUrl) {
        String normalized = normalizeUrl(rawUrl);
        prefs.edit().putString(KEY_SERVER_URL, normalized).apply();
        loadWithBaseUrl(normalized);
        Toast.makeText(this, "Подключено: " + displayUrl(normalized), Toast.LENGTH_SHORT).show();
    }

    private void manualScanNetworkForServer(final boolean isFirstRun) {
        if (!NewDayWorker.isWifiOrLanConnected(this)) {
            Toast.makeText(this, "Wi-Fi отключён — подключение к локальному серверу невозможно", Toast.LENGTH_LONG).show();
            showServerUrlDialog(isFirstRun);
            return;
        }
        final String localPrefix = NewDayWorker.getLocalSubnetPrefix();
        final String firstPrefix = (localPrefix != null) ? localPrefix : NewDayWorker.FALLBACK_SUBNET;

        final AlertDialog progressDialog = new AlertDialog.Builder(this)
                .setTitle("Поиск сервера")
                .setMessage("Поиск сервера мониторинга в " + firstPrefix + "1–254...")
                .setCancelable(false)
                .create();
        progressDialog.show();

        new Thread(() -> {
            List<String> foundUrls = NewDayWorker.scanAndVerifySubnet(firstPrefix);

            if (foundUrls.isEmpty() && !NewDayWorker.FALLBACK_SUBNET.equals(firstPrefix)) {
                runOnUiThread(() -> {
                    if (!isFinishing() && !isDestroyed()) {
                        progressDialog.setMessage("Поиск сервера в " + NewDayWorker.FALLBACK_SUBNET + "1–254...");
                    }
                });
                foundUrls = NewDayWorker.scanAndVerifySubnet(NewDayWorker.FALLBACK_SUBNET);
            }

            final List<String> result = foundUrls;
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                try { progressDialog.dismiss(); } catch (Exception ignored) {}

                if (result.size() == 1) {
                    applyAndConnect(result.get(0));
                } else if (result.size() > 1) {
                    showServerSelectionDialog(result, isFirstRun);
                } else {
                    Toast.makeText(MainActivity.this,
                            "Сервер мониторинга на порту " + NewDayWorker.SCAN_PORT + " не найден", Toast.LENGTH_LONG).show();
                    showServerUrlDialog(isFirstRun);
                }
            });
        }).start();
    }

    private void showServerSelectionDialog(final List<String> urls, final boolean isFirstRun) {
        final String[] items = new String[urls.size()];
        for (int i = 0; i < urls.size(); i++) {
            items[i] = displayUrl(urls.get(i));
        }
        new AlertDialog.Builder(this)
                .setTitle("Выберите сервер (порт " + NewDayWorker.SCAN_PORT + ")")
                .setItems(items, (dialog, which) -> applyAndConnect(urls.get(which)))
                .setNeutralButton("Ввести вручную", (dialog, which) -> showServerUrlDialog(isFirstRun))
                .setNegativeButton("Отмена", null)
                .show();
    }

    private void showServerUrlDialog(boolean isFirstRun) {
        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        int pad = (int) (20 * getResources().getDisplayMetrics().density);
        layout.setPadding(pad, pad / 2, pad, 0);

        TextView hint = new TextView(this);
        hint.setText("Укажите адрес сервера мониторинга (например, http://192.168.57.107:5000):");
        layout.addView(hint);

        final EditText input = new EditText(this);
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        input.setHint("http://192.168.57.107:5000");
        String current = prefs.getString(KEY_SERVER_URL, "");
        if (current != null && !current.isEmpty()) {
            input.setText(displayUrl(current));
            input.setSelection(input.getText().length());
        }
        layout.addView(input);

        AlertDialog.Builder builder = new AlertDialog.Builder(this)
                .setTitle("Подключение к серверу")
                .setView(layout)
                .setPositiveButton("Подключиться", (dialog, which) -> {
                    String entered = input.getText().toString().trim();
                    if (entered.isEmpty()) {
                        Toast.makeText(this, "Адрес сервера не указан", Toast.LENGTH_SHORT).show();
                        return;
                    }
                    applyAndConnect(entered);
                })
                .setNeutralButton("Найти в сети", (dialog, which) -> manualScanNetworkForServer(isFirstRun));

        builder.setNegativeButton(isFirstRun ? "Позже" : "Отмена", null);
        builder.show();
    }

    private void dispatchAsyncCallback(final String callbackId, final boolean success, final String payloadOrError) {
        asyncResults.put(callbackId, payloadOrError != null ? payloadOrError : "");
        runOnUiThread(() -> {
            if (isFinishing() || isDestroyed() || webView == null) return;
            String safeId = JSONObject.quote(callbackId);
            webView.evaluateJavascript(
                    "if (window.__onAndroidAsyncResult) window.__onAndroidAsyncResult(" + safeId + ", " + success + ");",
                    null
            );
        });
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        try {
            bannerMediaPool.shutdownNow();
        } catch (Exception ignored) {
        }
    }

    // ==================== НАТИВНЫЙ КЭШ МЕДИА ОПОВЕЩЕНИЙ (ФОТО / ВИДЕО / PDF) ====================

    private File getBannerCacheDir() {
        File dir = new File(getCacheDir(), "banner_media_cache");
        if (!dir.exists()) {
            //noinspection ResultOfMethodCallIgnored
            dir.mkdirs();
        }
        return dir;
    }

    private static String sanitizeBannerCacheName(String rawName) {
        String n = (rawName != null) ? rawName.trim() : "";
        int slash = Math.max(n.lastIndexOf('/'), n.lastIndexOf('\\'));
        if (slash >= 0) n = n.substring(slash + 1);
        int q = n.indexOf('?');
        if (q >= 0) n = n.substring(0, q);
        n = n.replaceAll("[^\\p{L}\\p{N}._-]+", "_").replaceAll("^[._]+", "");
        if (n.isEmpty()) n = "media_" + System.currentTimeMillis();
        if (n.length() > 110) {
            int dot = n.lastIndexOf('.');
            String ext = (dot > 0 && dot >= n.length() - 8) ? n.substring(dot) : "";
            n = n.substring(0, 100) + ext;
        }
        return n;
    }

    private static String guessBannerMimeType(String fileName) {
        String low = (fileName != null) ? fileName.toLowerCase(Locale.ROOT) : "";
        if (low.endsWith(".jpg") || low.endsWith(".jpeg") || low.endsWith(".jfif")) return "image/jpeg";
        if (low.endsWith(".png")) return "image/png";
        if (low.endsWith(".gif")) return "image/gif";
        if (low.endsWith(".webp")) return "image/webp";
        if (low.endsWith(".bmp")) return "image/bmp";
        if (low.endsWith(".svg")) return "image/svg+xml";
        if (low.endsWith(".heic")) return "image/heic";
        if (low.endsWith(".heif")) return "image/heif";
        if (low.endsWith(".avif")) return "image/avif";
        if (low.endsWith(".tif") || low.endsWith(".tiff")) return "image/tiff";
        if (low.endsWith(".ico")) return "image/x-icon";
        if (low.endsWith(".mp4") || low.endsWith(".m4v")) return "video/mp4";
        if (low.endsWith(".webm")) return "video/webm";
        if (low.endsWith(".mov")) return "video/quicktime";
        if (low.endsWith(".mkv")) return "video/x-matroska";
        if (low.endsWith(".avi")) return "video/x-msvideo";
        if (low.endsWith(".3gp")) return "video/3gpp";
        if (low.endsWith(".3g2")) return "video/3gpp2";
        if (low.endsWith(".ogv") || low.endsWith(".ogg")) return "video/ogg";
        if (low.endsWith(".ts") || low.endsWith(".mts")) return "video/mp2t";
        if (low.endsWith(".wmv")) return "video/x-ms-wmv";
        if (low.endsWith(".flv")) return "video/x-flv";
        if (low.endsWith(".mpg") || low.endsWith(".mpeg")) return "video/mpeg";
        if (low.endsWith(".pdf")) return "application/pdf";
        return "application/octet-stream";
    }

    private static String makeBannerCacheUrl(String fileName) {
        try {
            return BANNER_CACHE_URL_PREFIX + URLEncoder.encode(fileName, "UTF-8").replace("+", "%20");
        } catch (Exception e) {
            return BANNER_CACHE_URL_PREFIX + fileName;
        }
    }

    private static final class BoundedInputStream extends InputStream {
        private final InputStream delegate;
        private long remaining;

        BoundedInputStream(InputStream delegate, long maxBytes) {
            this.delegate = delegate;
            this.remaining = Math.max(0L, maxBytes);
        }

        @Override
        public int read() throws IOException {
            if (remaining <= 0) return -1;
            int b = delegate.read();
            if (b != -1) remaining--;
            return b;
        }

        @Override
        public int read(byte[] b, int off, int len) throws IOException {
            if (remaining <= 0) return -1;
            int toRead = (int) Math.min(len, remaining);
            int n = delegate.read(b, off, toRead);
            if (n > 0) remaining -= n;
            return n;
        }

        @Override
        public void close() throws IOException {
            delegate.close();
        }
    }

    private WebResourceResponse interceptBannerCacheRequest(String path, String method, Map<String, String> reqHeaders) {
        if (path == null || !path.startsWith(BANNER_CACHE_URL_PREFIX)) {
            return null;
        }
        try {
            String rawTail = path.substring(BANNER_CACHE_URL_PREFIX.length());
            int qPos = rawTail.indexOf('?');
            if (qPos >= 0) rawTail = rawTail.substring(0, qPos);
            String decoded = URLDecoder.decode(rawTail, "UTF-8");
            String safeName = new File(decoded).getName();
            if (safeName.isEmpty() || safeName.contains("..")) return null;

            File target = new File(getBannerCacheDir(), safeName);
            if (!target.isFile() || target.length() <= 0) return null;

            String mime = guessBannerMimeType(safeName);
            boolean isVideo = mime.startsWith("video/");
            boolean isHead = "HEAD".equalsIgnoreCase(method);
            long fileLen = target.length();

            String rangeHeader = null;
            if (reqHeaders != null) {
                for (Map.Entry<String, String> e : reqHeaders.entrySet()) {
                    if (e.getKey() != null && "range".equalsIgnoreCase(e.getKey())) {
                        rangeHeader = e.getValue();
                        break;
                    }
                }
            }

            Map<String, String> respHeaders = new HashMap<>();
            respHeaders.put("Accept-Ranges", "bytes");
            respHeaders.put("Access-Control-Allow-Origin", "*");
            if (isVideo) {
                // Для видео запрещаем частичный HTTP-кэш Chromium, чтобы на Android TV не зависал повторный запуск
                respHeaders.put("Cache-Control", "no-store, no-cache, must-revalidate");
                respHeaders.put("Pragma", "no-cache");
            } else {
                respHeaders.put("Cache-Control", "public, max-age=86400");
            }

            if (isHead) {
                respHeaders.put("Content-Length", String.valueOf(fileLen));
                return new WebResourceResponse(
                        mime, null, 200, "OK", respHeaders,
                        new ByteArrayInputStream(new byte[0])
                );
            }

            if (rangeHeader != null && rangeHeader.toLowerCase(Locale.ROOT).startsWith("bytes=")) {
                String spec = rangeHeader.substring(6).trim();
                int comma = spec.indexOf(',');
                if (comma >= 0) spec = spec.substring(0, comma).trim();
                int dash = spec.indexOf('-');
                if (dash >= 0) {
                    String sStart = spec.substring(0, dash).trim();
                    String sEnd = spec.substring(dash + 1).trim();
                    long start = 0;
                    long end = fileLen - 1;
                    if (sStart.isEmpty() && !sEnd.isEmpty()) {
                        long suffix = Long.parseLong(sEnd);
                        start = Math.max(0L, fileLen - suffix);
                    } else {
                        if (!sStart.isEmpty()) start = Long.parseLong(sStart);
                        if (!sEnd.isEmpty()) end = Math.min(fileLen - 1, Long.parseLong(sEnd));
                    }
                    if (start < 0) start = 0;
                    if (start >= fileLen) {
                        respHeaders.put("Content-Range", "bytes */" + fileLen);
                        respHeaders.put("Content-Length", "0");
                        return new WebResourceResponse(
                                mime, null, 416, "Range Not Satisfiable", respHeaders,
                                new ByteArrayInputStream(new byte[0])
                        );
                    }
                    if (end < start) end = fileLen - 1;
                    long contentLen = end - start + 1;

                    FileInputStream fis = new FileInputStream(target);
                    try {
                        fis.getChannel().position(start);
                    } catch (IOException seekErr) {
                        try { fis.close(); } catch (Exception ignored) {}
                        throw seekErr;
                    }
                    respHeaders.put("Content-Range", "bytes " + start + "-" + end + "/" + fileLen);
                    respHeaders.put("Content-Length", String.valueOf(contentLen));
                    return new WebResourceResponse(
                            mime, null, 206, "Partial Content", respHeaders,
                            new BoundedInputStream(fis, contentLen)
                    );
                }
            }

            respHeaders.put("Content-Length", String.valueOf(fileLen));
            return new WebResourceResponse(
                    mime, null, 200, "OK", respHeaders,
                    new FileInputStream(target)
            );
        } catch (Exception ignored) {
            return null;
        }
    }

    private File transcodeExoticImageIfNeeded(File rawFile) {
        String low = rawFile.getName().toLowerCase(Locale.ROOT);
        boolean needsConvert = low.endsWith(".heic") || low.endsWith(".heif")
                || low.endsWith(".tif") || low.endsWith(".tiff")
                || low.endsWith(".bmp") || low.endsWith(".avif")
                || low.endsWith(".ico");
        if (!needsConvert) return rawFile;

        File converted = new File(getBannerCacheDir(), "img_" + rawFile.getName() + ".jpg");
        if (converted.isFile() && converted.length() > 0 && converted.lastModified() >= rawFile.lastModified()) {
            return converted;
        }
        Bitmap bmp = null;
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                ImageDecoder.Source src = ImageDecoder.createSource(rawFile);
                bmp = ImageDecoder.decodeBitmap(src, (decoder, info, s) -> {
                    int w = info.getSize().getWidth();
                    int h = info.getSize().getHeight();
                    int maxDim = Math.max(w, h);
                    if (maxDim > 2048) {
                        float scale = 2048f / maxDim;
                        decoder.setTargetSize(Math.max(1, Math.round(w * scale)), Math.max(1, Math.round(h * scale)));
                    }
                    decoder.setAllocator(ImageDecoder.ALLOCATOR_SOFTWARE);
                });
            } else {
                BitmapFactory.Options opts = new BitmapFactory.Options();
                opts.inJustDecodeBounds = true;
                BitmapFactory.decodeFile(rawFile.getAbsolutePath(), opts);
                int maxDim = Math.max(opts.outWidth, opts.outHeight);
                int sample = 1;
                while (maxDim / sample > 2048) sample *= 2;
                opts.inJustDecodeBounds = false;
                opts.inSampleSize = sample;
                bmp = BitmapFactory.decodeFile(rawFile.getAbsolutePath(), opts);
            }
            if (bmp == null) return rawFile;

            File tmp = new File(getBannerCacheDir(), converted.getName() + ".tmp");
            try (FileOutputStream fos = new FileOutputStream(tmp)) {
                bmp.compress(Bitmap.CompressFormat.JPEG, 88, fos);
            }
            if (converted.exists()) {
                //noinspection ResultOfMethodCallIgnored
                converted.delete();
            }
            if (tmp.renameTo(converted)) {
                return converted;
            }
        } catch (Exception ignored) {
        } finally {
            if (bmp != null) {
                try { bmp.recycle(); } catch (Exception ignored) {}
            }
        }
        return rawFile;
    }

    private JSONArray renderPdfToCachedJpegs(File pdfFile) throws Exception {
        File cacheDir = getBannerCacheDir();
        String prefix = "pdf_" + Integer.toHexString(pdfFile.getName().hashCode()) + "_" + pdfFile.length() + "_";
        File manifest = new File(cacheDir, prefix + "manifest.json");

        if (manifest.isFile() && manifest.length() > 2) {
            try (FileInputStream fis = new FileInputStream(manifest)) {
                byte[] b = new byte[(int) manifest.length()];
                int r = fis.read(b);
                if (r > 0) {
                    JSONArray cachedArr = new JSONArray(new String(b, 0, r, StandardCharsets.UTF_8));
                    boolean allOk = cachedArr.length() > 0;
                    for (int i = 0; i < cachedArr.length(); i++) {
                        String u = cachedArr.optString(i, "");
                        String fn = URLDecoder.decode(u.replace(BANNER_CACHE_URL_PREFIX, ""), "UTF-8");
                        if (!new File(cacheDir, fn).isFile()) {
                            allOk = false;
                            break;
                        }
                    }
                    if (allOk) return cachedArr;
                }
            } catch (Exception ignored) {
            }
        }

        JSONArray pages = new JSONArray();
        try (ParcelFileDescriptor pfd = ParcelFileDescriptor.open(pdfFile, ParcelFileDescriptor.MODE_READ_ONLY);
             PdfRenderer renderer = new PdfRenderer(pfd)) {
            int totalPages = Math.min(renderer.getPageCount(), 40);
            int targetMaxWidth = isAndroidTvDevice ? 1920 : 1440;
            for (int i = 0; i < totalPages; i++) {
                PdfRenderer.Page page = renderer.openPage(i);
                Bitmap bmp = null;
                try {
                    int pw = Math.max(1, page.getWidth());
                    int ph = Math.max(1, page.getHeight());
                    float scale = Math.min(2.5f, (float) targetMaxWidth / (float) pw);
                    if (scale < 1.0f) scale = 1.0f;
                    int bw = Math.max(1, Math.round(pw * scale));
                    int bh = Math.max(1, Math.round(ph * scale));
                    if (bh > 2400) {
                        float s2 = 2400f / bh;
                        bw = Math.max(1, Math.round(bw * s2));
                        bh = 2400;
                    }
                    bmp = Bitmap.createBitmap(bw, bh, Bitmap.Config.ARGB_8888);
                    Canvas canvas = new Canvas(bmp);
                    canvas.drawColor(Color.WHITE);
                    page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY);

                    String pageFileName = prefix + "p" + i + ".jpg";
                    File outPage = new File(cacheDir, pageFileName);
                    File tmpPage = new File(cacheDir, pageFileName + ".tmp");
                    try (FileOutputStream fos = new FileOutputStream(tmpPage)) {
                        bmp.compress(Bitmap.CompressFormat.JPEG, 86, fos);
                    }
                    if (outPage.exists()) {
                        //noinspection ResultOfMethodCallIgnored
                        outPage.delete();
                    }
                    if (tmpPage.renameTo(outPage)) {
                        pages.put(makeBannerCacheUrl(pageFileName));
                    }
                } finally {
                    if (bmp != null) {
                        try { bmp.recycle(); } catch (Exception ignored) {}
                    }
                    page.close();
                }
            }
        }
        if (pages.length() == 0) {
            throw new IOException("PDF не содержит страниц для отображения");
        }
        try (FileOutputStream fos = new FileOutputStream(manifest)) {
            fos.write(pages.toString().getBytes(StandardCharsets.UTF_8));
        } catch (Exception ignored) {
        }
        return pages;
    }

    private String prepareBannerMediaInternal(
            String name, String remotePath, String localUrl, String mediaType, String token
    ) throws Exception {
        String safeName = sanitizeBannerCacheName(
                (name != null && !name.trim().isEmpty())
                        ? name
                        : ((remotePath != null && !remotePath.trim().isEmpty()) ? remotePath : localUrl)
        );
        Object lock = bannerFileLocks.computeIfAbsent(safeName, k -> new Object());
        synchronized (lock) {
            File cacheDir = getBannerCacheDir();
            File rawFile = new File(cacheDir, safeName);

            if (!rawFile.isFile() || rawFile.length() <= 0) {
                Exception lastErr = null;
                boolean downloaded = false;

                // 1. Сначала пробуем быстрый локальный сервер (если адрес известен)
                if (localUrl != null && !localUrl.trim().isEmpty()) {
                    String resolved = localUrl.trim();
                    if (resolved.startsWith("/")) {
                        String base = activeBaseUrl;
                        if (base != null && !base.isEmpty() && !base.startsWith("http://localhost")) {
                            resolved = base.replaceAll("/+$", "") + resolved;
                        } else {
                            resolved = "";
                        }
                    }
                    if (resolved.startsWith("http://") || resolved.startsWith("https://")) {
                        try {
                            NewDayWorker.downloadHttpFileToLocal(resolved, rawFile, 4500, 45000);
                            downloaded = rawFile.isFile() && rawFile.length() > 0;
                        } catch (Exception e) {
                            lastErr = e;
                        }
                    }
                }

                // 2. Если с локального сервера не скачалось — качаем напрямую с Яндекс.Диска
                if (!downloaded && remotePath != null && !remotePath.trim().isEmpty()) {
                    try {
                        NewDayWorker.downloadYandexFileToLocal(remotePath.trim(), token, rawFile);
                        downloaded = rawFile.isFile() && rawFile.length() > 0;
                    } catch (Exception e) {
                        lastErr = e;
                    }
                }

                if (!downloaded) {
                    throw new IOException(
                            "Не удалось загрузить файл: " + (lastErr != null ? lastErr.getMessage() : safeName)
                    );
                }
            }

            String low = safeName.toLowerCase(Locale.ROOT);
            String normType = (mediaType != null) ? mediaType.trim().toLowerCase(Locale.ROOT) : "";
            if (normType.isEmpty()) {
                if (low.endsWith(".pdf")) normType = "pdf";
                else if (guessBannerMimeType(safeName).startsWith("video/")) normType = "video";
                else normType = "image";
            }

            JSONObject result = new JSONObject();
            if ("pdf".equals(normType) || low.endsWith(".pdf")) {
                JSONArray pages = renderPdfToCachedJpegs(rawFile);
                result.put("type", "pdf_pages");
                result.put("pages", pages);
                result.put("pageCount", pages.length());
                result.put("url", pages.optString(0, ""));
            } else if ("video".equals(normType)) {
                result.put("type", "video");
                result.put("url", makeBannerCacheUrl(rawFile.getName()));
            } else {
                File readyImg = transcodeExoticImageIfNeeded(rawFile);
                result.put("type", "image");
                result.put("url", makeBannerCacheUrl(readyImg.getName()));
            }
            result.put("name", safeName);
            return result.toString();
        }
    }

    private void cleanupBannerCacheInternal(String activeNamesJson) {
        try {
            Set<String> keepSafe = new HashSet<>();
            if (activeNamesJson != null && !activeNamesJson.trim().isEmpty()) {
                JSONArray arr = new JSONArray(activeNamesJson);
                for (int i = 0; i < arr.length(); i++) {
                    String s = sanitizeBannerCacheName(arr.optString(i, ""));
                    if (!s.isEmpty()) {
                        keepSafe.add(s);
                        keepSafe.add("img_" + s + ".jpg");
                    }
                }
            }
            File cacheDir = getBannerCacheDir();
            File[] files = cacheDir.listFiles();
            if (files == null) return;
            long now = System.currentTimeMillis();
            for (File f : files) {
                if (f == null || !f.isFile()) continue;
                String fn = f.getName();
                if (keepSafe.contains(fn)) continue;
                if (fn.startsWith("pdf_")) {
                    // Оставляем свежие отрендеренные PDF-страницы, если их исходник есть в keepSafe
                    boolean matchedPdf = false;
                    for (String k : keepSafe) {
                        if (k.toLowerCase(Locale.ROOT).endsWith(".pdf")) {
                            String pref = "pdf_" + Integer.toHexString(k.hashCode()) + "_";
                            if (fn.startsWith(pref)) {
                                matchedPdf = true;
                                break;
                            }
                        }
                    }
                    if (matchedPdf) continue;
                }
                if (now - f.lastModified() > 5 * 60 * 1000L) {
                    //noinspection ResultOfMethodCallIgnored
                    f.delete();
                }
            }
        } catch (Exception ignored) {
        }
    }

    private class AndroidBridge {
        @JavascriptInterface
        public boolean isAndroidTv() {
            return isAndroidTvDevice;
        }

        @JavascriptInterface
        public int getTvRotation() {
            return tvRotationDegrees;
        }

        @JavascriptInterface
        public void setTvRotation(final int degrees) {
            applyTvRotation(degrees, true);
        }

        @JavascriptInterface
        public boolean isTvDpadPhysical() {
            return tvDpadPhysicalMode;
        }

        @JavascriptInterface
        public void setTvDpadPhysical(final boolean physical) {
            tvDpadPhysicalMode = physical;
            if (prefs != null) {
                prefs.edit().putBoolean(KEY_TV_DPAD_PHYSICAL, physical).apply();
            }
        }

        @JavascriptInterface
        public void showSoftKeyboard() {
            showSoftKeyboardForView(webView);
        }

        @JavascriptInterface
        public void hideSoftKeyboard() {
            hideSoftKeyboardForView(webView);
        }

        @JavascriptInterface
        public String getServerUrl() {
            return displayUrl(prefs.getString(KEY_SERVER_URL, ""));
        }

        @JavascriptInterface
        public void setServerUrl(final String url) {
            runOnUiThread(() -> {
                String normalized = normalizeUrl(url);
                if (normalized.isEmpty()) {
                    Toast.makeText(MainActivity.this, "Введите корректный адрес сервера", Toast.LENGTH_SHORT).show();
                    return;
                }
                applyAndConnect(normalized);
            });
        }

        @JavascriptInterface
        public void openServerDialog() {
            runOnUiThread(() -> showServerUrlDialog(false));
        }

        @JavascriptInterface
        public boolean isWifiConnected() {
            return NewDayWorker.isWifiOrLanConnected(MainActivity.this);
        }

        @JavascriptInterface
        public void syncTheme(final String theme) {
            final boolean isDark = "dark".equals(theme);
            prefs.edit().putString(KEY_APP_THEME, isDark ? "dark" : "light").apply();
            runOnUiThread(() -> {
                if (!isFinishing() && !isDestroyed()) {
                    applySystemBarsTheme(isDark);
                }
            });
        }

        @JavascriptInterface
        public String getAppVersion() {
            return "v" + getCurrentVersionName() + " (сборка #" + getCurrentVersionCode() + ")";
        }

        @JavascriptInterface
        public void checkAppUpdateManual() {
            checkForAppUpdate(true);
        }

        @JavascriptInterface
        public void startPendingAppUpdate() {
            final String url = pendingUpdateApkUrl;
            if (url != null && !url.isEmpty()) {
                runOnUiThread(() -> {
                    if (!isFinishing() && !isDestroyed()) {
                        downloadAndInstallApk(url);
                    }
                });
            } else {
                checkForAppUpdate(true);
            }
        }

        @JavascriptInterface
        public String getNotificationHistory() {
            return prefs.getString(KEY_NOTIF_HISTORY, "[]");
        }

        @JavascriptInterface
        public void clearNotificationHistory() {
            prefs.edit().putString(KEY_NOTIF_HISTORY, "[]").apply();
        }

        @JavascriptInterface
        public void showUrgentBroadcastNotification(final String message, final String dedupeKey, final long tsMs) {
            if (isAndroidTvDevice) return;
            bannerMediaPool.execute(() -> NewDayWorker.showUrgentBroadcastNotificationIfNeeded(
                    MainActivity.this,
                    prefs,
                    message,
                    dedupeKey,
                    tsMs
            ));
        }

        @JavascriptInterface
        public void onServerUnreachable() {
            if (NewDayWorker.isWifiOrLanConnected(MainActivity.this)) {
                silentDiscoverServer(true);
            }
        }

        @JavascriptInterface
        public int getPendingOpenLine() {
            int val = pendingOpenLineIdx;
            pendingOpenLineIdx = -1;
            return val;
        }

        @JavascriptInterface
        public void openVisualizer(final String payloadJson) {
            showVisualizerOverlay(payloadJson);
        }

        @JavascriptInterface
        public void startBarcodeScan(final String target) {
            launchBarcodeScanner(target);
        }

        @JavascriptInterface
        public String getYandexToken() {
            String t = prefs.getString(NewDayWorker.KEY_YANDEX_TOKEN, NewDayWorker.DEFAULT_YANDEX_TOKEN);
            return (t == null || t.trim().isEmpty()) ? NewDayWorker.DEFAULT_YANDEX_TOKEN : t.trim();
        }

        @JavascriptInterface
        public boolean isYandexEnabled() {
            return prefs.getBoolean(NewDayWorker.KEY_YANDEX_ENABLED, true);
        }

        @JavascriptInterface
        public void syncYandexConfig(final String token, final boolean enabled) {
            String cleanToken = (token != null) ? token.trim() : "";
            prefs.edit()
                    .putString(NewDayWorker.KEY_YANDEX_TOKEN, cleanToken.isEmpty() ? NewDayWorker.DEFAULT_YANDEX_TOKEN : cleanToken)
                    .putBoolean(NewDayWorker.KEY_YANDEX_ENABLED, enabled)
                    .apply();
        }

        @JavascriptInterface
        public void yandexDownloadAsync(final String remotePath, final String token, final String callbackId) {
            final String effectiveToken = (token != null && !token.trim().isEmpty())
                    ? token.trim()
                    : getYandexToken();
            new Thread(() -> {
                try {
                    String data = NewDayWorker.downloadYandexStringOrThrow(remotePath, effectiveToken);
                    dispatchAsyncCallback(callbackId, true, data);
                } catch (Exception e) {
                    dispatchAsyncCallback(callbackId, false, e.getMessage() != null ? e.getMessage() : "Ошибка загрузки");
                }
            }).start();
        }

        @JavascriptInterface
        public void yandexGetHrefAsync(final String remotePath, final String token, final String callbackId) {
            final String effectiveToken = (token != null && !token.trim().isEmpty())
                    ? token.trim()
                    : getYandexToken();
            new Thread(() -> {
                try {
                    String href = NewDayWorker.getYandexDownloadHrefOrThrow(remotePath, effectiveToken);
                    dispatchAsyncCallback(callbackId, true, href);
                } catch (Exception e) {
                    dispatchAsyncCallback(callbackId, false, e.getMessage() != null ? e.getMessage() : "Ошибка получения ссылки");
                }
            }).start();
        }

        @JavascriptInterface
        public void prepareBannerMediaAsync(
                final String name,
                final String remotePath,
                final String localUrl,
                final String mediaType,
                final String token,
                final String callbackId
        ) {
            final String effectiveToken = (token != null && !token.trim().isEmpty())
                    ? token.trim()
                    : getYandexToken();
            bannerMediaPool.execute(() -> {
                try {
                    String jsonResult = prepareBannerMediaInternal(name, remotePath, localUrl, mediaType, effectiveToken);
                    dispatchAsyncCallback(callbackId, true, jsonResult);
                } catch (Exception e) {
                    dispatchAsyncCallback(callbackId, false, e.getMessage() != null ? e.getMessage() : "Ошибка подготовки медиа");
                }
            });
        }

        @JavascriptInterface
        public void cleanupBannerMediaCache(final String activeNamesJson) {
            bannerMediaPool.execute(() -> cleanupBannerCacheInternal(activeNamesJson));
        }

        @JavascriptInterface
        public void yandexUploadAsync(final String remotePath, final String content, final String token, final String callbackId) {
            final String effectiveToken = (token != null && !token.trim().isEmpty())
                    ? token.trim()
                    : getYandexToken();
            new Thread(() -> {
                try {
                    NewDayWorker.uploadYandexStringOrThrow(remotePath, content, effectiveToken);
                    dispatchAsyncCallback(callbackId, true, "OK");
                } catch (Exception e) {
                    dispatchAsyncCallback(callbackId, false, e.getMessage() != null ? e.getMessage() : "Ошибка выгрузки");
                }
            }).start();
        }

        @JavascriptInterface
        public String consumeAsyncResult(final String callbackId) {
            String res = asyncResults.remove(callbackId);
            return res != null ? res : "";
        }

        @JavascriptInterface
        public void syncLinesConfig(final String linesJson, final boolean notifyEnabled, final boolean resetAll) {
            try {
                SharedPreferences.Editor ed = prefs.edit();
                ed.putString(NewDayWorker.KEY_LINES_CONFIG, linesJson != null ? linesJson : "[]");
                ed.putBoolean(NewDayWorker.KEY_NOTIFY_ENABLED, notifyEnabled);

                if (resetAll) {
                    for (int i = 0; i < 3; i++) {
                        ed.remove("known_days_" + i);
                        ed.putBoolean("baseline_ready_" + i, false);
                    }
                    ed.remove(NewDayWorker.KEY_PENDING_DAYS);
                } else if (linesJson != null) {
                    JSONArray arr = new JSONArray(linesJson);
                    for (int i = 0; i < arr.length(); i++) {
                        JSONObject o = arr.optJSONObject(i);
                        if (o == null) continue;
                        int idx = o.optInt("idx", i);
                        String name = o.optString("name", "").trim();
                        String path = o.optString("path", "").trim();
                        String pattern = o.optString("pattern", "").trim();
                        if (name.isEmpty() || (path.isEmpty() && pattern.isEmpty())) {
                            ed.remove("known_days_" + idx);
                            ed.putBoolean("baseline_ready_" + idx, false);
                        }
                    }
                }
                ed.apply();
            } catch (Exception ignored) {
            }
        }

        @JavascriptInterface
        public void syncKnownFolders(final int lineIdx, final String foldersJson) {
            if (lineIdx < 0 || lineIdx >= 3 || foldersJson == null) return;
            try {
                JSONArray arr = new JSONArray(foldersJson);
                Set<String> known = NewDayWorker.loadStringSet(prefs, "known_days_" + lineIdx);
                for (int i = 0; i < arr.length(); i++) {
                    String name = arr.optString(i, "").trim().toLowerCase(Locale.ROOT);
                    if (!name.isEmpty()) {
                        known.add(name);
                    }
                }
                NewDayWorker.saveStringSet(prefs, "known_days_" + lineIdx, known);
                prefs.edit().putBoolean("baseline_ready_" + lineIdx, true).apply();
            } catch (Exception ignored) {
            }
        }

        @JavascriptInterface
        public void syncClientId(final String clientId) {
            if (clientId == null) return;
            String clean = clientId.trim();
            if (clean.isEmpty()) return;
            prefs.edit().putString(NewDayWorker.KEY_CLIENT_ID, clean).apply();
        }

        @JavascriptInterface
        public String getClientId() {
            return prefs.getString(NewDayWorker.KEY_CLIENT_ID, "");
        }
    }

    private void showSoftKeyboardForView(final WebView target) {
        runOnUiThread(() -> {
            if (isFinishing() || isDestroyed() || target == null) return;
            target.setFocusable(true);
            target.setFocusableInTouchMode(true);
            target.requestFocus();
            target.postDelayed(() -> {
                if (isFinishing() || isDestroyed() || target == null) return;
                target.requestFocus();
                InputMethodManager imm = (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
                if (imm != null) {
                    if (!imm.showSoftInput(target, InputMethodManager.SHOW_IMPLICIT)) {
                        imm.showSoftInput(target, InputMethodManager.SHOW_FORCED);
                    }
                }
            }, 60);
        });
    }

    private void hideSoftKeyboardForView(final WebView target) {
        runOnUiThread(() -> {
            if (target == null) return;
            InputMethodManager imm = (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
            if (imm != null && target.getWindowToken() != null) {
                imm.hideSoftInputFromWindow(target.getWindowToken(), 0);
            }
        });
    }

    private boolean detectAndroidTv() {
        try {
            UiModeManager uiModeManager = (UiModeManager) getSystemService(UI_MODE_SERVICE);
            if (uiModeManager != null
                    && uiModeManager.getCurrentModeType() == Configuration.UI_MODE_TYPE_TELEVISION) {
                return true;
            }
        } catch (Exception ignored) {
        }
        try {
            PackageManager pm = getPackageManager();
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

    @Override
    public boolean dispatchKeyEvent(KeyEvent event) {
        if (isAndroidTvDevice) {
            final boolean isVisVisible = (visualizerWebView != null && visualizerWebView.getVisibility() == View.VISIBLE);
            final WebView targetWv = isVisVisible ? visualizerWebView : webView;
            if (targetWv != null) {
                int code = event.getKeyCode();
                String tvAction = null;
                switch (code) {
                    case KeyEvent.KEYCODE_DPAD_UP:
                        tvAction = "up";
                        break;
                    case KeyEvent.KEYCODE_DPAD_DOWN:
                        tvAction = "down";
                        break;
                    case KeyEvent.KEYCODE_DPAD_LEFT:
                        tvAction = "left";
                        break;
                    case KeyEvent.KEYCODE_DPAD_RIGHT:
                        tvAction = "right";
                        break;
                    case KeyEvent.KEYCODE_DPAD_CENTER:
                    case KeyEvent.KEYCODE_ENTER:
                    case KeyEvent.KEYCODE_NUMPAD_ENTER:
                        tvAction = "ok";
                        break;
                    case KeyEvent.KEYCODE_MENU:
                        tvAction = "menu";
                        break;
                    case KeyEvent.KEYCODE_CHANNEL_UP:
                    case KeyEvent.KEYCODE_PAGE_UP:
                    case KeyEvent.KEYCODE_MEDIA_PREVIOUS:
                        tvAction = "prev_line";
                        break;
                    case KeyEvent.KEYCODE_CHANNEL_DOWN:
                    case KeyEvent.KEYCODE_PAGE_DOWN:
                    case KeyEvent.KEYCODE_MEDIA_NEXT:
                        tvAction = "next_line";
                        break;
                    default:
                        break;
                }
                if (tvAction != null) {
                    if (event.getAction() == KeyEvent.ACTION_DOWN) {
                        long nowMs = System.currentTimeMillis();
                        if (event.getRepeatCount() > 0 && (nowMs - lastTvRepeatKeyMs) < 95L) {
                            return true;
                        }
                        lastTvRepeatKeyMs = nowMs;
                        final String actionToSend = mapDpadActionForRotation(tvAction);
                        targetWv.evaluateJavascript(
                                "window.__onTvRemoteKey && window.__onTvRemoteKey('" + actionToSend + "')",
                                null
                        );
                    }
                    return true;
                }
            }
        }
        return super.dispatchKeyEvent(event);
    }

    @Override
    public void onBackPressed() {
        if (visualizerWebView != null && visualizerWebView.getVisibility() == View.VISIBLE) {
            visualizerWebView.evaluateJavascript(
                    "(window.closeTopModalIfOpen && window.closeTopModalIfOpen()) ? '1' : '0'",
                    val -> {
                        if ("\"1\"".equals(val) || "1".equals(val)) {
                            return;
                        }
                        hideVisualizerOverlay();
                    }
            );
            return;
        }
        if (webView != null) {
            webView.evaluateJavascript(
                    "(window.closeTopModalIfOpen && window.closeTopModalIfOpen()) ? '1' : '0'",
                    val -> {
                        if ("\"1\"".equals(val) || "1".equals(val)) {
                            return;
                        }
                        handleBackExitPress();
                    }
            );
            return;
        }
        handleBackExitPress();
    }

    private void handleBackExitPress() {
        long now = System.currentTimeMillis();
        if (now - lastBackPressMs < 2000L) {
            super.onBackPressed();
        } else {
            lastBackPressMs = now;
            Toast.makeText(this, "Нажмите «Назад» ещё раз для выхода", Toast.LENGTH_SHORT).show();
        }
    }

    // ==================== ПОВОРОТ ЭКРАНА ДЛЯ РЕЖИМА ANDROID TV ====================

    private int normalizeTvRotation(int deg) {
        int d = ((deg % 360) + 360) % 360;
        if (d == 90 || d == 180 || d == 270) {
            return d;
        }
        return 0;
    }

    private void applyTvRotation(int degrees, boolean saveToPrefs) {
        final int norm = normalizeTvRotation(degrees);
        tvRotationDegrees = norm;
        if (saveToPrefs && prefs != null) {
            prefs.edit().putInt(KEY_TV_ROTATION, norm).apply();
        }
        runOnUiThread(() -> {
            if (isFinishing() || isDestroyed()) return;
            if (rotatableHost != null) {
                rotatableHost.setRotationDegrees(norm);
            }
            if (isAndroidTvDevice) {
                final boolean isVisVisible = (visualizerWebView != null && visualizerWebView.getVisibility() == View.VISIBLE);
                final WebView activeWv = isVisVisible ? visualizerWebView : webView;
                if (activeWv != null) {
                    activeWv.requestFocus();
                }
            }
            final String js = "if (window.__onTvRotationChanged) window.__onTvRotationChanged(" + norm + ");";
            if (webView != null) {
                webView.evaluateJavascript(js, null);
            }
            if (visualizerWebView != null) {
                visualizerWebView.evaluateJavascript(js, null);
            }
        });
    }

    private String mapDpadActionForRotation(String action) {
        if (action == null || tvRotationDegrees == 0 || !tvDpadPhysicalMode) {
            // При вертикально повешенном ТВ пульт держат вертикально, а DOM внутри повёрнутого WebView
            // уже ориентирован сверху вниз — поэтому up/down/left/right совпадают с реальными сторонами экрана.
            return action;
        }
        if (tvRotationDegrees == 90) {
            switch (action) {
                case "up": return "left";
                case "right": return "up";
                case "down": return "right";
                case "left": return "down";
                default: return action;
            }
        } else if (tvRotationDegrees == 270) {
            switch (action) {
                case "up": return "right";
                case "right": return "down";
                case "down": return "left";
                case "left": return "up";
                default: return action;
            }
        } else if (tvRotationDegrees == 180) {
            switch (action) {
                case "up": return "down";
                case "down": return "up";
                case "left": return "right";
                case "right": return "left";
                default: return action;
            }
        }
        return action;
    }

    @Override
    public void onConfigurationChanged(Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        if (rotatableHost != null) {
            rotatableHost.requestLayout();
        }
    }

    private class RotatableHostLayout extends FrameLayout {
        private int rotationDeg = 0;

        public RotatableHostLayout(Context context) {
            super(context);
            setClipChildren(false);
            setClipToPadding(false);
        }

        public void setRotationDegrees(int deg) {
            int norm = normalizeTvRotation(deg);
            if (this.rotationDeg == norm) {
                return;
            }
            this.rotationDeg = norm;
            requestLayout();
            invalidate();
        }

        @Override
        protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
            int pw = MeasureSpec.getSize(widthMeasureSpec);
            int ph = MeasureSpec.getSize(heightMeasureSpec);
            setMeasuredDimension(pw, ph);
            boolean swapped = (rotationDeg == 90 || rotationDeg == 270);
            int cw = swapped ? ph : pw;
            int ch = swapped ? pw : ph;
            int cWSpec = MeasureSpec.makeMeasureSpec(cw, MeasureSpec.EXACTLY);
            int cHSpec = MeasureSpec.makeMeasureSpec(ch, MeasureSpec.EXACTLY);
            for (int i = 0; i < getChildCount(); i++) {
                View child = getChildAt(i);
                if (child.getVisibility() != GONE) {
                    child.measure(cWSpec, cHSpec);
                }
            }
        }

        @Override
        protected void onLayout(boolean changed, int left, int top, int right, int bottom) {
            int pw = right - left;
            int ph = bottom - top;
            boolean swapped = (rotationDeg == 90 || rotationDeg == 270);
            int cw = swapped ? ph : pw;
            int ch = swapped ? pw : ph;
            int cLeft = (pw - cw) / 2;
            int cTop = (ph - ch) / 2;
            for (int i = 0; i < getChildCount(); i++) {
                View child = getChildAt(i);
                if (child.getVisibility() != GONE) {
                    child.layout(cLeft, cTop, cLeft + cw, cTop + ch);
                    child.setPivotX(cw / 2f);
                    child.setPivotY(ch / 2f);
                    child.setRotation((float) rotationDeg);
                }
            }
        }
    }
}
