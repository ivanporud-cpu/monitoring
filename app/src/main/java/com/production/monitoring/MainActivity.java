package com.production.monitoring;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.res.Configuration;
import android.graphics.Color;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewParent;
import android.view.Window;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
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
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Главная активность Android-клиента МСК-Технологии (WebView + Android TV + Визуализатор чертежей).
 */
public class MainActivity extends Activity {

    public static final String PREFS_NAME = "monitoring_prefs";
    public static final String KEY_SERVER_URL = ServerDiscovery.KEY_SERVER_URL;
    private static final String KEY_APP_THEME = "app_theme";
    private static final String KEY_TV_ROTATION = "tv_rotation_deg";
    private static final String KEY_TV_DPAD_PHYSICAL = "tv_dpad_physical";
    public static final String KEY_TV_FORCE_WEBVIEW = "tv_force_webview_mode";
    private static final String PERIODIC_WORK_NAME = "new_day_periodic_check";
    private static final int REQ_POST_NOTIFICATIONS = 2001;
    private static final int REQ_CAMERA_PERMISSION = 2002;
    public static final String KEY_NOTIF_HISTORY = "notification_history_json";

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
    private String activeBaseUrl = "";
    private long lastBackPressMs = 0L;
    private int pendingOpenLineIdx = -1;
    private boolean isAndroidTvDevice = false;

    private BannerMediaCacheManager bannerMediaCache;
    private AppUpdater appUpdater;
    private TvNativeScreenController tvNativeController;
    private boolean usingNativeTvUi = false;

    private final AtomicBoolean isAutoDiscovering = new AtomicBoolean(false);
    private volatile long lastAutoDiscoveryMs = 0L;
    private final ConcurrentHashMap<String, String> asyncResults = new ConcurrentHashMap<>();
    private final ExecutorService bannerMediaPool = Executors.newFixedThreadPool(2);
    private long lastTvRepeatKeyMs = 0L;
    private final Handler watchdogHandler = new Handler(Looper.getMainLooper());
    private volatile boolean bootUiHealthy = false;
    private Runnable watchdogTimeoutRunnable;

    private void armStartupWatchdog(final String mode) {
        StartupWatchdog.markBootAttemptStarted(this, mode);
        if (watchdogTimeoutRunnable != null) {
            watchdogHandler.removeCallbacks(watchdogTimeoutRunnable);
        }
        watchdogTimeoutRunnable = () -> {
            if (!bootUiHealthy && !isFinishing() && !isDestroyed()) {
                StartupWatchdog.triggerTimeoutRecovery(
                        MainActivity.this,
                        "Превышен 40-секундный лимит запуска (" + mode + ")"
                );
            }
        };
        watchdogHandler.postDelayed(watchdogTimeoutRunnable, StartupWatchdog.WATCHDOG_TIMEOUT_MS);
    }

    private void markUiBootHealthy() {
        bootUiHealthy = true;
        if (watchdogTimeoutRunnable != null) {
            watchdogHandler.removeCallbacks(watchdogTimeoutRunnable);
        }
        StartupWatchdog.markBootHealthy(this);
    }

    @SuppressLint("SetJavaScriptEnabled")
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        StartupWatchdog.installUncaughtExceptionHandler(getApplicationContext());
        if (StartupWatchdog.shouldEnterRecoveryBeforeUi(this)) {
            startActivity(new Intent(this, RecoveryActivity.class));
            finish();
            return;
        }

        isAndroidTvDevice = NewDayWorker.isAndroidTvContext(this);
        prefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE);
        DeviceIdentity.getOrCreateStableClientId(this, prefs);
        bannerMediaCache = new BannerMediaCacheManager(this, isAndroidTvDevice);
        appUpdater = new AppUpdater(this);

        boolean startDark = "dark".equals(prefs.getString(KEY_APP_THEME, "light"));
        int startBgColor = Color.parseColor(startDark ? "#0f1626" : "#F2F2F2");

        Window window = getWindow();
        window.addFlags(WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS);
        if (isAndroidTvDevice) {
            window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        }

        if (!prefs.contains(NewDayWorker.KEY_YANDEX_TOKEN)) {
            prefs.edit()
                    .putString(NewDayWorker.KEY_YANDEX_TOKEN, YandexDiskClient.DEFAULT_YANDEX_TOKEN)
                    .putBoolean(NewDayWorker.KEY_YANDEX_ENABLED, true)
                    .apply();
        }

        handleNotificationIntent(getIntent());
        NewDayWorker.ensureNotificationChannel(this);
        NewDayWorker.clearPendingNotifications(this);
        requestNotificationPermissionIfNeeded();
        scheduleBackgroundNewDayCheck();

        tvRotationDegrees = isAndroidTvDevice ? RotatableHostLayout.normalizeRotation(prefs.getInt(KEY_TV_ROTATION, 0)) : 0;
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

        applySystemBarsTheme(startDark);
        String savedUrl = ServerDiscovery.normalizeBaseUrl(prefs.getString(KEY_SERVER_URL, ""));
        activeBaseUrl = savedUrl.isEmpty() ? "http://localhost/" : savedUrl;

        usingNativeTvUi = !prefs.getBoolean(KEY_TV_FORCE_WEBVIEW, false);
        armStartupWatchdog(usingNativeTvUi
                ? (isAndroidTvDevice ? "tv_native" : "mobile_native")
                : (isAndroidTvDevice ? "tv_webview" : "phone_webview"));

        if (usingNativeTvUi) {
            // Запускаем нативный GPU-экран для Android TV и мобильных устройств
            // (визуализатор чертежей остаётся на веб-движке и открывается по запросу)
            tvNativeController = new TvNativeScreenController(this, prefs, bannerMediaCache, new TvNativeScreenController.HostCallbacks() {
                @Override
                public void onOpenWebVisualizer(String payloadJson) {
                    showVisualizerOverlay(payloadJson);
                }

                @Override
                public void onThemeChanged(boolean dark) {
                    prefs.edit().putString(KEY_APP_THEME, dark ? "dark" : "light").apply();
                    applySystemBarsTheme(dark);
                }

                @Override
                public void onTvRotationRequested(int degrees) {
                    applyTvRotation(degrees, true);
                }

                @Override
                public int getTvRotationDegrees() {
                    return tvRotationDegrees;
                }

                @Override
                public boolean isTvDpadPhysical() {
                    return tvDpadPhysicalMode;
                }

                @Override
                public void setTvDpadPhysical(boolean physical) {
                    tvDpadPhysicalMode = physical;
                    prefs.edit().putBoolean(KEY_TV_DPAD_PHYSICAL, physical).apply();
                }

                @Override
                public void onCheckUpdateManual() {
                    appUpdater.checkForAppUpdate(null, true);
                }

                @Override
                public void onPollAdminUpdateCommand() {
                    appUpdater.pollAdminUpdateCommand(prefs);
                }

                @Override
                public void onInstallPendingUpdate() {
                    appUpdater.startPendingAppUpdate(null);
                }

                @Override
                public String getFormattedAppVersion() {
                    return appUpdater.getFormattedVersion();
                }

                @Override
                public void onOpenServerDialog() {
                    showServerUrlDialog(false);
                }

                @Override
                public void onScanServerInNetwork() {
                    manualScanNetworkForServer(false, false);
                }

                @Override
                public void onSwitchToWebViewMode() {
                    markUiBootHealthy();
                    prefs.edit().putBoolean(KEY_TV_FORCE_WEBVIEW, true).apply();
                    recreate();
                }

                @Override
                public void onStartBarcodeScan(String target) {
                    launchBarcodeScanner(target);
                }
            });
            rootContainer.addView(tvNativeController.buildRootView(), new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT
            ));
            appUpdater.setUpdateBannerListener((tag, notes) -> {
                if (tvNativeController != null) tvNativeController.showUpdateBanner(tag, notes);
            });
            tvNativeController.start();
            if (pendingOpenLineIdx >= 0) {
                tvNativeController.onOpenLineFromNotification(pendingOpenLineIdx);
                pendingOpenLineIdx = -1;
            }
            rootContainer.post(this::markUiBootHealthy);
            silentDiscoverServer(false);
            appUpdater.pollAdminUpdateCommand(prefs);
            return;
        }

        webView = new WebView(this);
        webView.setBackgroundColor(startBgColor);
        configureWebViewSettings(webView);
        int curAppBuild = appUpdater.getCurrentVersionCode();
        if (prefs.getInt("last_webview_cache_ver", -1) != curAppBuild) {
            try {
                webView.clearCache(true);
            } catch (Exception ignored) {
            }
            prefs.edit().putInt("last_webview_cache_ver", curAppBuild).apply();
        }
        if (isAndroidTvDevice) {
            webView.setFocusable(true);
            webView.setFocusableInTouchMode(true);
            webView.setLayerType(View.LAYER_TYPE_HARDWARE, null);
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
                    String path = request.getUrl().getPath();
                    WebResourceResponse localAsset = LocalAssetInterceptor.intercept(MainActivity.this, path);
                    if (localAsset != null) return localAsset;
                    WebResourceResponse cached = bannerMediaCache.interceptRequest(
                            path,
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
                        String path = Uri.parse(url).getPath();
                        WebResourceResponse localAsset = LocalAssetInterceptor.intercept(MainActivity.this, path);
                        if (localAsset != null) return localAsset;
                        WebResourceResponse cached = bannerMediaCache.interceptRequest(path, "GET", null);
                        if (cached != null) return cached;
                    } catch (Exception ignored) {
                    }
                }
                return super.shouldInterceptRequest(view, url);
            }

            @Override
            public void onPageFinished(WebView view, String url) {
                super.onPageFinished(view, url);
                view.postDelayed(() -> {
                    if (!bootUiHealthy && !isFinishing() && !isDestroyed() && webView != null) {
                        view.evaluateJavascript(
                                "(function(){ return (typeof initializeApp==='function' || (document.body && document.body.children.length>0)) ? 'ok' : ''; })()",
                                val -> {
                                    if (val != null && val.contains("ok")) {
                                        markUiBootHealthy();
                                    }
                                }
                        );
                    }
                }, 600L);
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
        loadWithBaseUrl(activeBaseUrl);

        silentDiscoverServer(false);
        appUpdater.pollAdminUpdateCommand(prefs);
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
        boolean enableZoom = !(isAndroidTvDevice && wv == webView);
        s.setSupportZoom(enableZoom);
        s.setBuiltInZoomControls(enableZoom);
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
            if (tvNativeController != null) {
                tvNativeController.onPause();
            }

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
                    public WebResourceResponse shouldInterceptRequest(WebView view, WebResourceRequest request) {
                        if (request != null && request.getUrl() != null) {
                            WebResourceResponse localAsset = LocalAssetInterceptor.intercept(MainActivity.this, request.getUrl().getPath());
                            if (localAsset != null) return localAsset;
                        }
                        return super.shouldInterceptRequest(view, request);
                    }

                    @Override
                    @SuppressWarnings("deprecation")
                    public WebResourceResponse shouldInterceptRequest(WebView view, String url) {
                        if (url != null) {
                            try {
                                WebResourceResponse localAsset = LocalAssetInterceptor.intercept(MainActivity.this, Uri.parse(url).getPath());
                                if (localAsset != null) return localAsset;
                            } catch (Exception ignored) {
                            }
                        }
                        return super.shouldInterceptRequest(view, url);
                    }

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

    private void destroyVisualizerWebViewIfUnused() {
        if (visualizerWebView != null) {
            try {
                visualizerWebView.stopLoading();
                visualizerWebView.removeJavascriptInterface("AndroidVisualizer");
                visualizerWebView.setWebChromeClient(null);
                visualizerWebView.setWebViewClient(new WebViewClient());
                visualizerWebView.loadUrl("about:blank");
                if (rootContainer != null) {
                    rootContainer.removeView(visualizerWebView);
                }
                visualizerWebView.destroy();
            } catch (Exception ignored) {
            }
            visualizerWebView = null;
            visualizerPageReady = false;
        }
        cachedVisualizerHtml = null;
    }

    private void destroyMainWebView() {
        if (webView == null) return;
        WebView wv = webView;
        webView = null;
        try {
            wv.stopLoading();
            wv.removeJavascriptInterface("AndroidApp");
            wv.setWebChromeClient(null);
            wv.setWebViewClient(new WebViewClient());
            wv.loadUrl("about:blank");
            ViewParent parent = wv.getParent();
            if (parent instanceof ViewGroup) {
                ((ViewGroup) parent).removeView(wv);
            }
            wv.destroy();
        } catch (Exception ignored) {
        }
    }

    private void hideVisualizerOverlay() {
        runOnUiThread(() -> {
            if (visualizerWebView != null) {
                if (isAndroidTvDevice) {
                    // На Android TV освобождаем RAM второго Chromium WebView сразу после закрытия чертежа
                    destroyVisualizerWebViewIfUnused();
                } else {
                    visualizerWebView.setVisibility(View.GONE);
                }
            }
            if (isAndroidTvDevice && webView != null) {
                webView.requestFocus();
            }
            if (tvNativeController != null) {
                tvNativeController.onResume();
            }
        });
    }

    @Override
    public void onTrimMemory(int level) {
        super.onTrimMemory(level);
        if (isAndroidTvDevice && visualizerWebView != null && visualizerWebView.getVisibility() != View.VISIBLE) {
            destroyVisualizerWebViewIfUnused();
        }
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
            final String token = prefs.getString(NewDayWorker.KEY_YANDEX_TOKEN, YandexDiskClient.DEFAULT_YANDEX_TOKEN);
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
                    YandexDiskClient.uploadStringOrThrow("app:/issues/" + finalId + ".json", issueJson, effectiveToken);
                } catch (Exception firstErr) {
                    try {
                        YandexDiskClient.uploadStringOrThrow("app:/issues__" + finalId + ".json", issueJson, effectiveToken);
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
        if (usingNativeTvUi && tvNativeController != null && pendingOpenLineIdx >= 0) {
            tvNativeController.onOpenLineFromNotification(pendingOpenLineIdx);
            pendingOpenLineIdx = -1;
        }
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
        if (appUpdater != null) {
            appUpdater.onActivityResume();
        }
        if (webView != null) {
            webView.onResume();
        }
        if (visualizerWebView != null) {
            visualizerWebView.onResume();
        }
        boolean visVisible = visualizerWebView != null && visualizerWebView.getVisibility() == View.VISIBLE;
        if (tvNativeController != null && !visVisible) {
            tvNativeController.onResume();
        }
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

    @Override
    protected void onPause() {
        super.onPause();
        if (tvNativeController != null) {
            tvNativeController.onPause();
        }
        if (webView != null) {
            webView.onPause();
        }
        if (visualizerWebView != null) {
            visualizerWebView.onPause();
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
            if (contents != null && !contents.trim().isEmpty()) {
                final String trimmedCode = contents.trim();
                final String targetVal = pendingScanTarget != null ? pendingScanTarget : "global";
                if (usingNativeTvUi && tvNativeController != null) {
                    tvNativeController.onBarcodeScanned(targetVal, trimmedCode);
                } else if (webView != null) {
                    final String safeTarget = JSONObject.quote(targetVal);
                    final String safeCode = JSONObject.quote(trimmedCode);
                    runOnUiThread(() -> {
                        if (webView != null) {
                            webView.evaluateJavascript(
                                    "if (window.__onBarcodeScanned) window.__onBarcodeScanned(" + safeTarget + ", " + safeCode + ");",
                                    null
                            );
                        }
                    });
                }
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

    // ==================== ПОДКЛЮЧЕНИЕ К СЕРВЕРУ И СИСТЕМНАЯ ТЕМА ====================

    private void silentDiscoverServer(final boolean forceFullScan) {
        if (!ServerDiscovery.isWifiOrLanConnected(this)) {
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
                List<String> found = ServerDiscovery.findWorkingServers(MainActivity.this, prefs, forceFullScan);
                if (found == null || found.isEmpty()) {
                    return;
                }

                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed()) return;

                    if (found.size() == 1) {
                        String targetUrl = ServerDiscovery.normalizeBaseUrl(found.get(0));
                        if (!targetUrl.equals(activeBaseUrl)) {
                            prefs.edit().putString(KEY_SERVER_URL, targetUrl).apply();
                            loadWithBaseUrl(targetUrl);
                            Toast.makeText(MainActivity.this,
                                    "Сервер найден: " + ServerDiscovery.displayUrl(targetUrl), Toast.LENGTH_SHORT).show();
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
            if (rotatableHost != null) rotatableHost.setBackgroundColor(barColor);
            if (rootContainer != null) rootContainer.setBackgroundColor(barColor);
            if (webView != null) webView.setBackgroundColor(barColor);
            if (visualizerWebView != null) {
                visualizerWebView.setBackgroundColor(Color.parseColor(isDark ? "#0d1117" : "#F2F2F2"));
            }
        } catch (Exception ignored) {
        }
    }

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

    private void loadWithBaseUrl(String baseUrl) {
        activeBaseUrl = baseUrl;
        if (webView != null) {
            webView.loadDataWithBaseURL(baseUrl, cachedHtml, "text/html", "UTF-8", baseUrl);
        } else if (tvNativeController != null) {
            tvNativeController.onServerUrlChanged();
        }
    }

    private void applyAndConnect(String rawUrl) {
        String normalized = ServerDiscovery.normalizeBaseUrl(rawUrl);
        prefs.edit().putString(KEY_SERVER_URL, normalized).apply();
        loadWithBaseUrl(normalized);
        Toast.makeText(this, "Подключено: " + ServerDiscovery.displayUrl(normalized), Toast.LENGTH_SHORT).show();
    }

    private void manualScanNetworkForServer(final boolean isFirstRun) {
        manualScanNetworkForServer(isFirstRun, true);
    }

    private void manualScanNetworkForServer(final boolean isFirstRun, final boolean allowManualFallback) {
        if (!ServerDiscovery.isWifiOrLanConnected(this)) {
            Toast.makeText(this, "Wi-Fi отключён — подключение к локальному серверу невозможно", Toast.LENGTH_LONG).show();
            if (allowManualFallback) {
                showServerUrlDialog(isFirstRun);
            }
            return;
        }
        final String localPrefix = ServerDiscovery.getLocalSubnetPrefix();
        final String firstPrefix = (localPrefix != null) ? localPrefix : ServerDiscovery.FALLBACK_SUBNET;

        final AlertDialog progressDialog = new AlertDialog.Builder(this)
                .setTitle("Поиск сервера")
                .setMessage("Поиск сервера мониторинга в " + firstPrefix + "1–254...")
                .setCancelable(false)
                .create();
        progressDialog.show();

        new Thread(() -> {
            List<String> foundUrls = ServerDiscovery.scanAndVerifySubnet(firstPrefix);

            if (foundUrls.isEmpty() && !ServerDiscovery.FALLBACK_SUBNET.equals(firstPrefix)) {
                runOnUiThread(() -> {
                    if (!isFinishing() && !isDestroyed()) {
                        progressDialog.setMessage("Поиск сервера в " + ServerDiscovery.FALLBACK_SUBNET + "1–254...");
                    }
                });
                foundUrls = ServerDiscovery.scanAndVerifySubnet(ServerDiscovery.FALLBACK_SUBNET);
            }

            final List<String> result = foundUrls;
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                try { progressDialog.dismiss(); } catch (Exception ignored) {}

                if (result.size() == 1) {
                    applyAndConnect(result.get(0));
                } else if (result.size() > 1) {
                    showServerSelectionDialog(result, isFirstRun, allowManualFallback);
                } else {
                    Toast.makeText(MainActivity.this,
                            "Сервер мониторинга на порту " + ServerDiscovery.SCAN_PORT + " не найден", Toast.LENGTH_LONG).show();
                    if (allowManualFallback) {
                        showServerUrlDialog(isFirstRun);
                    }
                }
            });
        }).start();
    }

    private void showServerSelectionDialog(final List<String> urls, final boolean isFirstRun) {
        showServerSelectionDialog(urls, isFirstRun, true);
    }

    private void showServerSelectionDialog(final List<String> urls, final boolean isFirstRun, final boolean allowManualFallback) {
        final String[] items = new String[urls.size()];
        for (int i = 0; i < urls.size(); i++) {
            items[i] = ServerDiscovery.displayUrl(urls.get(i));
        }
        AlertDialog.Builder builder = new AlertDialog.Builder(this)
                .setTitle("Выберите сервер (порт " + ServerDiscovery.SCAN_PORT + ")")
                .setItems(items, (dialog, which) -> applyAndConnect(urls.get(which)))
                .setNegativeButton("Отмена", null);
        if (allowManualFallback) {
            builder.setNeutralButton("Ввести вручную", (dialog, which) -> showServerUrlDialog(isFirstRun));
        }
        builder.show();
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
            input.setText(ServerDiscovery.displayUrl(current));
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
        watchdogHandler.removeCallbacksAndMessages(null);
        if (!bootUiHealthy && isFinishing() && !isChangingConfigurations()) {
            StartupWatchdog.clearPendingOnCleanExit(this);
        }
        if (tvNativeController != null) {
            tvNativeController.onDestroy();
        }
        destroyVisualizerWebViewIfUnused();
        destroyMainWebView();
        asyncResults.clear();
        try {
            bannerMediaPool.shutdownNow();
        } catch (Exception ignored) {
        }
        super.onDestroy();
    }

    // ==================== JS-МОСТ ОСНОВНОГО ПРИЛОЖЕНИЯ ====================

    private class AndroidBridge {
        @JavascriptInterface
        public boolean isAndroidTv() {
            return isAndroidTvDevice;
        }

        @JavascriptInterface
        public void switchToNativeTvMode() {
            prefs.edit().putBoolean(KEY_TV_FORCE_WEBVIEW, false).apply();
            runOnUiThread(() -> {
                markUiBootHealthy();
                if (!isFinishing() && !isDestroyed()) {
                    recreate();
                }
            });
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
        public void openTvTextInput(
                final String title,
                final String currentValue,
                final String inputType,
                final String placeholder,
                final boolean multiline,
                final String callbackId
        ) {
            showNativeTvTextInputDialog(title, currentValue, inputType, placeholder, multiline, callbackId);
        }

        @JavascriptInterface
        public String getServerUrl() {
            return ServerDiscovery.displayUrl(prefs.getString(KEY_SERVER_URL, ""));
        }

        @JavascriptInterface
        public void setServerUrl(final String url) {
            runOnUiThread(() -> {
                String normalized = ServerDiscovery.normalizeBaseUrl(url);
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
            return ServerDiscovery.isWifiOrLanConnected(MainActivity.this);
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
            return appUpdater.getFormattedVersion();
        }

        @JavascriptInterface
        public void markUiHealthy() {
            runOnUiThread(MainActivity.this::markUiBootHealthy);
        }

        @JavascriptInterface
        public void checkAppUpdateManual() {
            appUpdater.checkForAppUpdate(webView, true);
        }

        @JavascriptInterface
        public void startPendingAppUpdate() {
            appUpdater.startPendingAppUpdate(webView);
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
            if (ServerDiscovery.isWifiOrLanConnected(MainActivity.this)) {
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
            String t = prefs.getString(NewDayWorker.KEY_YANDEX_TOKEN, YandexDiskClient.DEFAULT_YANDEX_TOKEN);
            return (t == null || t.trim().isEmpty()) ? YandexDiskClient.DEFAULT_YANDEX_TOKEN : t.trim();
        }

        @JavascriptInterface
        public boolean isYandexEnabled() {
            return prefs.getBoolean(NewDayWorker.KEY_YANDEX_ENABLED, true);
        }

        @JavascriptInterface
        public void syncYandexConfig(final String token, final boolean enabled) {
            String cleanToken = (token != null) ? token.trim() : "";
            prefs.edit()
                    .putString(NewDayWorker.KEY_YANDEX_TOKEN, cleanToken.isEmpty() ? YandexDiskClient.DEFAULT_YANDEX_TOKEN : cleanToken)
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
                    String data = YandexDiskClient.downloadStringOrThrow(remotePath, effectiveToken);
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
                    String href = YandexDiskClient.getDownloadHrefOrThrow(remotePath, effectiveToken);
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
            final String baseUrl = activeBaseUrl;
            bannerMediaPool.execute(() -> {
                try {
                    String jsonResult = bannerMediaCache.prepareMedia(
                            name, remotePath, localUrl, mediaType, effectiveToken, baseUrl
                    );
                    dispatchAsyncCallback(callbackId, true, jsonResult);
                } catch (Exception e) {
                    dispatchAsyncCallback(callbackId, false, e.getMessage() != null ? e.getMessage() : "Ошибка подготовки медиа");
                }
            });
        }

        @JavascriptInterface
        public void cleanupBannerMediaCache(final String activeNamesJson) {
            bannerMediaPool.execute(() -> bannerMediaCache.cleanupCache(activeNamesJson));
        }

        @JavascriptInterface
        public void yandexUploadAsync(final String remotePath, final String content, final String token, final String callbackId) {
            final String effectiveToken = (token != null && !token.trim().isEmpty())
                    ? token.trim()
                    : getYandexToken();
            new Thread(() -> {
                try {
                    YandexDiskClient.uploadStringOrThrow(remotePath, content, effectiveToken);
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
            DeviceIdentity.syncClientIdIfMissing(MainActivity.this, prefs, clientId);
        }

        @JavascriptInterface
        public String getClientId() {
            return DeviceIdentity.getOrCreateStableClientId(MainActivity.this, prefs);
        }

        @JavascriptInterface
        public String getAuthState() {
            return DeviceIdentity.loadAuthStateJson(prefs);
        }

        @JavascriptInterface
        public void saveAuthState(final String authJson) {
            DeviceIdentity.saveAuthStateJson(prefs, authJson);
        }
    }

    // ==================== КЛАВИАТУРА, ПУЛЬТ ANDROID TV И ПОВОРОТ ЭКРАНА ====================

    private void showNativeTvTextInputDialog(
            final String title,
            final String currentValue,
            final String inputType,
            final String placeholder,
            final boolean multiline,
            final String callbackId
    ) {
        runOnUiThread(() -> {
            if (isFinishing() || isDestroyed()) {
                dispatchAsyncCallback(callbackId, false, "cancelled");
                return;
            }
            final AtomicBoolean completed = new AtomicBoolean(false);
            LinearLayout layout = new LinearLayout(MainActivity.this);
            layout.setOrientation(LinearLayout.VERTICAL);
            int pad = (int) (20 * getResources().getDisplayMetrics().density);
            layout.setPadding(pad, pad / 2, pad, pad / 4);

            final EditText edit = new EditText(MainActivity.this);
            String normType = (inputType != null) ? inputType.trim().toLowerCase(Locale.ROOT) : "text";
            if (multiline) {
                edit.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
                edit.setMinLines(3);
                edit.setMaxLines(6);
                edit.setSingleLine(false);
            } else if ("password".equals(normType)) {
                edit.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
                edit.setSingleLine(true);
                edit.setImeOptions(EditorInfo.IME_ACTION_DONE);
            } else if ("number".equals(normType) || "tel".equals(normType)) {
                edit.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL);
                edit.setSingleLine(true);
                edit.setImeOptions(EditorInfo.IME_ACTION_DONE);
            } else if ("url".equals(normType)) {
                edit.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
                edit.setSingleLine(true);
                edit.setImeOptions(EditorInfo.IME_ACTION_DONE);
            } else {
                edit.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
                edit.setSingleLine(true);
                edit.setImeOptions(EditorInfo.IME_ACTION_DONE);
            }
            if (placeholder != null && !placeholder.trim().isEmpty()) {
                edit.setHint(placeholder.trim());
            }
            String initial = (currentValue != null) ? currentValue : "";
            edit.setText(initial);
            edit.setSelection(initial.length());
            edit.setFocusable(true);
            edit.setFocusableInTouchMode(true);
            layout.addView(edit);

            String dialogTitle = (title != null && !title.trim().isEmpty()) ? title.trim() : "Ввод текста";

            final AlertDialog dialog = new AlertDialog.Builder(MainActivity.this)
                    .setTitle(dialogTitle)
                    .setView(layout)
                    .setPositiveButton("Готово", (d, w) -> {
                        if (completed.compareAndSet(false, true)) {
                            dispatchAsyncCallback(callbackId, true, edit.getText().toString());
                        }
                    })
                    .setNeutralButton("Очистить", (d, w) -> {
                        if (completed.compareAndSet(false, true)) {
                            dispatchAsyncCallback(callbackId, true, "");
                        }
                    })
                    .setNegativeButton("Отмена", (d, w) -> {
                        if (completed.compareAndSet(false, true)) {
                            dispatchAsyncCallback(callbackId, false, "cancelled");
                        }
                    })
                    .create();

            if (!multiline) {
                edit.setOnEditorActionListener((v, actionId, ev) -> {
                    if (actionId == EditorInfo.IME_ACTION_DONE
                            || actionId == EditorInfo.IME_ACTION_GO
                            || actionId == EditorInfo.IME_ACTION_SEARCH
                            || (ev != null && ev.getKeyCode() == KeyEvent.KEYCODE_ENTER && ev.getAction() == KeyEvent.ACTION_DOWN)) {
                        if (completed.compareAndSet(false, true)) {
                            dispatchAsyncCallback(callbackId, true, edit.getText().toString());
                        }
                        try { dialog.dismiss(); } catch (Exception ignored) {}
                        return true;
                    }
                    return false;
                });
            }

            dialog.setOnCancelListener(d -> {
                if (completed.compareAndSet(false, true)) {
                    dispatchAsyncCallback(callbackId, false, "cancelled");
                }
            });

            dialog.setOnDismissListener(d -> {
                if (completed.compareAndSet(false, true)) {
                    dispatchAsyncCallback(callbackId, false, "cancelled");
                }
                if (webView != null) {
                    webView.postDelayed(() -> {
                        if (!isFinishing() && !isDestroyed() && webView != null) {
                            webView.requestFocus();
                        }
                    }, 80);
                }
            });

            dialog.setOnShowListener(d -> {
                edit.requestFocus();
                edit.setSelection(edit.getText().length());
                edit.postDelayed(() -> {
                    if (isFinishing() || isDestroyed()) return;
                    InputMethodManager imm = (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
                    if (imm != null) {
                        imm.showSoftInput(edit, InputMethodManager.SHOW_IMPLICIT);
                    }
                }, 100);
            });

            if (dialog.getWindow() != null) {
                dialog.getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE);
            }
            dialog.show();
        });
    }

    private void showSoftKeyboardForView(final WebView target) {
        runOnUiThread(() -> {
            if (isFinishing() || isDestroyed() || target == null) return;
            target.setFocusable(true);
            target.setFocusableInTouchMode(true);
            if (!target.hasFocus()) {
                target.requestFocus();
            }
            target.postDelayed(() -> {
                if (isFinishing() || isDestroyed() || target == null) return;
                InputMethodManager imm = (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
                if (imm != null) {
                    imm.showSoftInput(target, InputMethodManager.SHOW_IMPLICIT);
                }
            }, 120);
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

    @Override
    public boolean dispatchKeyEvent(KeyEvent event) {
        if (isAndroidTvDevice) {
            final boolean isVisVisible = (visualizerWebView != null && visualizerWebView.getVisibility() == View.VISIBLE);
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
                if (isVisVisible && visualizerWebView != null) {
                    if (event.getAction() == KeyEvent.ACTION_DOWN) {
                        long nowMs = System.currentTimeMillis();
                        if (event.getRepeatCount() > 0 && (nowMs - lastTvRepeatKeyMs) < 95L) {
                            return true;
                        }
                        lastTvRepeatKeyMs = nowMs;
                        final String actionToSend = RotatableHostLayout.mapDpadActionForRotation(
                                tvAction, tvRotationDegrees, tvDpadPhysicalMode
                        );
                        visualizerWebView.evaluateJavascript(
                                "window.__onTvRemoteKey && window.__onTvRemoteKey('" + actionToSend + "')",
                                null
                        );
                    }
                    return true;
                }
                if (usingNativeTvUi && tvNativeController != null) {
                    if (tvNativeController.isAuthOverlayVisible()) {
                        return super.dispatchKeyEvent(event);
                    }
                    if (event.getAction() == KeyEvent.ACTION_DOWN) {
                        long nowMs = System.currentTimeMillis();
                        if (event.getRepeatCount() > 0 && (nowMs - lastTvRepeatKeyMs) < 95L) {
                            return true;
                        }
                        lastTvRepeatKeyMs = nowMs;
                        final String actionToSend = RotatableHostLayout.mapDpadActionForRotation(
                                tvAction, tvRotationDegrees, tvDpadPhysicalMode
                        );
                        if (tvNativeController.handleRemoteAction(actionToSend)) {
                            return true;
                        }
                        return super.dispatchKeyEvent(event);
                    }
                    return true;
                }
                if (webView != null) {
                    if (event.getAction() == KeyEvent.ACTION_DOWN) {
                        long nowMs = System.currentTimeMillis();
                        if (event.getRepeatCount() > 0 && (nowMs - lastTvRepeatKeyMs) < 95L) {
                            return true;
                        }
                        lastTvRepeatKeyMs = nowMs;
                        final String actionToSend = RotatableHostLayout.mapDpadActionForRotation(
                                tvAction, tvRotationDegrees, tvDpadPhysicalMode
                        );
                        webView.evaluateJavascript(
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
        if (usingNativeTvUi && tvNativeController != null) {
            if (tvNativeController.handleBackPress()) {
                return;
            }
            handleBackExitPress();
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

    private void applyTvRotation(int degrees, boolean saveToPrefs) {
        final int norm = RotatableHostLayout.normalizeRotation(degrees);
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
            if (tvNativeController != null) {
                tvNativeController.onRotationChanged();
            }
            if (webView != null) {
                webView.evaluateJavascript(js, null);
            }
            if (visualizerWebView != null) {
                visualizerWebView.evaluateJavascript(js, null);
            }
        });
    }

    @Override
    public void onConfigurationChanged(Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        if (rotatableHost != null) {
            rotatableHost.requestLayout();
        }
    }
}
