package com.production.monitoring;

import android.animation.ObjectAnimator;
import android.animation.ValueAnimator;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.Rect;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.media.MediaPlayer;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.InputType;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.animation.DecelerateInterpolator;
import android.view.animation.LinearInterpolator;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import android.widget.VideoView;

import com.google.zxing.BarcodeFormat;
import com.google.zxing.common.BitMatrix;
import com.google.zxing.oned.Code128Writer;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Date;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Полноценный нативный экран Android TV (60 FPS на GPU Skia/OpenGL) без WebView на главном экране.
 * Включает:
 * - Анимированную шапку с логотипом-погодой, праздничной лентой и вкладками линий
 * - Сетку плиток в виде ПВХ-рам окон с живыми движущимися бликами стекла и плавным скроллом
 * - Нативное GPU-перелистывание линий, нативный график загрузки, автообновление и автоскролл
 * - Нативные оповещения (текст, фото, PDF-страницы, аппаратное видео VideoView)
 * - Нативные окна: файлы смены (с переходом в веб-визуализатор чертежей), глобальный поиск,
 *   генератор штрих-кодов Code 128, авторизация сотрудника и настройки ТВ.
 */
public class TvNativeScreenController {

    public interface HostCallbacks {
        void onOpenWebVisualizer(String payloadJson);
        void onThemeChanged(boolean dark);
        void onTvRotationRequested(int degrees);
        int getTvRotationDegrees();
        boolean isTvDpadPhysical();
        void setTvDpadPhysical(boolean physical);
        void onCheckUpdateManual();
        void onInstallPendingUpdate();
        String getFormattedAppVersion();
        void onOpenServerDialog();
        void onSwitchToWebViewMode();
        void onStartBarcodeScan(String target);
    }

    private static final long TV_FOCUS_IDLE_MS = 3200L;
    private static final String DEV_PIN = "1502";

    private final Activity activity;
    private final SharedPreferences prefs;
    private final BannerMediaCacheManager mediaCache;
    private final HostCallbacks host;
    private final TvDataEngine engine;
    private final boolean isTvDevice;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final ExecutorService ioPool = Executors.newFixedThreadPool(3);
    private final float density;

    private boolean isDarkTheme;
    private int activeLineIndex = 0;
    private boolean isRefreshing = false;
    private boolean isPaused = false;
    private boolean focusIdleHidden = false;
    private boolean isLineAnimating = false;

    // Корневые контейнеры
    private FrameLayout rootView;
    private TvWeatherBackdropView weatherBackdropView;
    private ScrollView mainScrollView;
    private LinearLayout mainColumn;
    private LinearLayout headerActionLeft;
    private LinearLayout headerActionRight;
    private TvBrandLogoView brandLogoView;
    private TextView holidayRibbonView;
    private LinearLayout updateBannerBox;
    private TextView updateBannerTitle;
    private TextView updateBannerNotes;
    private TextView updateInstallBtn;
    private LinearLayout inlineBroadcastBox;
    private TextView inlineBroadcastText;
    private FrameLayout inlineBroadcastMediaHost;
    private TextView statusBarView;
    private LinearLayout lineTabsRow;
    private FrameLayout lineStageContainer;
    private LinearLayout lineStageContent;
    private FrameLayout chartCardBox;
    private TvChartView chartView;
    private LinearLayout tilesGridContainer;

    // Полноэкранный оверлей оповещений ТВ
    private FrameLayout tvBroadcastOverlay;
    private FrameLayout tvBroadcastStage;
    private LinearLayout tvBroadcastCaptionBar;
    private TextView tvBroadcastCaptionText;

    // Оверлей авторизации сотрудника
    private FrameLayout authOverlay;
    private TextView authStatusText;
    private EditText authLastNameEdit;
    private EditText authFirstNameEdit;
    private EditText authDeptEdit;
    private LinearLayout authFormBox;
    private TextView authSubmitBtn;
    private TextView authCheckBtn;
    private TextView authEditBtn;

    // Подсказка пульта и всплывающий тост
    private TextView toastPill;
    private TextView remoteHintPill;

    // Кнопки шапки (для D-pad навигации и обновления темы)
    private TextView btnSettings;
    private TextView btnSearch;
    private TextView btnBarcode;
    private TextView btnTheme;
    private TextView btnRefresh;
    private TextView btnNotifications;
    private TextView btnScanCam;
    private TextView btnFeedback;
    private TvDataEngine.ShiftBlock pendingScanDateBlock;
    private final List<TextView> lineTabButtons = new ArrayList<>();
    private final List<TvWindowTileView> visibleTileViews = new ArrayList<>();

    // Фокус пульта
    private View focusedView = null;
    private final Rect tmpVisRect = new Rect();
    private final Runnable hideFocusIdleRunnable = () -> {
        focusIdleHidden = true;
        refreshFocusVisuals();
        if (remoteHintPill != null) {
            remoteHintPill.animate().alpha(0f).setDuration(260L).start();
        }
    };
    private final Runnable hideToastRunnable = () -> {
        if (toastPill != null) {
            toastPill.animate().alpha(0f).setDuration(240L).start();
        }
    };

    // Общий 60 FPS аниматор бликов стекла и погоды для фона и всех видимых плиток
    private ValueAnimator glassReflectAnimator;
    private float sharedWeatherAnimSec = 0f;
    private long lastGlassTickMs = 0L;

    // Таймеры автопереключения, автообновления, UI-конфига и расписания оповещений
    private int switchCountdownSec = 30;
    private int refreshCountdownSec = 600;
    private final Runnable oneSecTicker = new Runnable() {
        @Override
        public void run() {
            if (!isPaused && !activity.isFinishing()) {
                tickTimers();
            }
            mainHandler.postDelayed(this, 1000L);
        }
    };
    private int uiConfigPollCounter = 0;
    private int weatherUiRefreshSec = 0;

    // Состояние воспроизведения оповещений
    private static final class PreparedSlide {
        String type; // image, video
        File file;
        int durationSec;
    }

    private String bcDismissedWindowId = "";
    private String bcLastWindowId = "";
    private String bcActiveRunKey = "";
    private int bcSlideGen = 0;
    private final List<PreparedSlide> bcSlides = new ArrayList<>();
    private int bcSlideIndex = 0;
    private VideoView activeVideoView = null;
    private MediaPlayer activeMediaPlayer = null;
    private boolean videoMuted = false;
    private final Runnable nextSlideRunnable = () -> stepBroadcastSlide(1);

    private int lastGridColumns = 0;
    private int devVersionTapCount = 0;
    private long lastDevTapMs = 0L;

    public TvNativeScreenController(
            Activity activity,
            SharedPreferences prefs,
            BannerMediaCacheManager mediaCache,
            HostCallbacks host
    ) {
        this.activity = activity;
        this.prefs = prefs;
        this.mediaCache = mediaCache;
        this.host = host;
        this.density = activity.getResources().getDisplayMetrics().density;
        this.engine = new TvDataEngine(activity, prefs);
        this.isTvDevice = this.engine.isTvDevice;
        this.focusIdleHidden = !this.isTvDevice;
        this.isDarkTheme = "dark".equals(prefs.getString("app_theme", "light"));
        this.switchCountdownSec = engine.settings.switchIntervalSec;
        this.refreshCountdownSec = engine.settings.refreshIntervalMin * 60;
    }

    public View buildRootView() {
        rootView = new FrameLayout(activity);

        // 0. Фоновый аппаратный погодный слой (снег, дождь, туман, облака, звёзды за плитками)
        weatherBackdropView = new TvWeatherBackdropView(activity);
        rootView.addView(weatherBackdropView, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        // 1. Основная прокручиваемая область (главный экран)
        mainScrollView = new ScrollView(activity);
        mainScrollView.setBackgroundColor(Color.TRANSPARENT);
        mainScrollView.setFillViewport(true);
        mainScrollView.setSmoothScrollingEnabled(true);
        mainScrollView.setVerticalScrollBarEnabled(true);
        mainScrollView.setOverScrollMode(View.OVER_SCROLL_IF_CONTENT_SCROLLS);

        mainColumn = new LinearLayout(activity);
        mainColumn.setOrientation(LinearLayout.VERTICAL);
        int padH = dp(isTvDevice ? 20 : 12);
        mainColumn.setPadding(padH, dp(isTvDevice ? 12 : 8), padH, dp(28));
        mainScrollView.addView(mainColumn, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        buildHeaderSection();
        buildUpdateBannerSection();
        buildInlineBroadcastSection();
        buildStatusAndTabsSection();
        buildLineStageSection();

        rootView.addView(mainScrollView, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        // 2. Полноэкранный оверлей оповещений ТВ
        buildFullscreenBroadcastOverlay();
        rootView.addView(tvBroadcastOverlay, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        // 3. Оверлей авторизации сотрудника
        buildAuthOverlay();
        rootView.addView(authOverlay, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        // 4. Всплывающий тост (по центру снизу) и подсказка пульта (справа снизу)
        toastPill = new TextView(activity);
        toastPill.setTextColor(Color.WHITE);
        toastPill.setTypeface(Typeface.DEFAULT_BOLD);
        toastPill.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f);
        toastPill.setPadding(dp(20), dp(10), dp(20), dp(10));
        toastPill.setAlpha(0f);
        GradientDrawable toastBg = new GradientDrawable();
        toastBg.setCornerRadius(dp(24));
        toastBg.setColor(Color.argb(235, 18, 26, 42));
        toastBg.setStroke(dp(1), Color.argb(120, 254, 192, 53));
        toastPill.setBackground(toastBg);
        FrameLayout.LayoutParams toastLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        toastLp.bottomMargin = dp(28);
        rootView.addView(toastPill, toastLp);

        remoteHintPill = new TextView(activity);
        remoteHintPill.setText("▲▼◀▶ Навигация  •  OK Выбор  •  CH± Линия  •  Назад");
        remoteHintPill.setTextColor(Color.parseColor("#EEF3FB"));
        remoteHintPill.setTypeface(Typeface.DEFAULT_BOLD);
        remoteHintPill.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        remoteHintPill.setPadding(dp(14), dp(7), dp(14), dp(7));
        remoteHintPill.setAlpha(0f);
        GradientDrawable hintBg = new GradientDrawable();
        hintBg.setCornerRadius(dp(20));
        hintBg.setColor(Color.argb(225, 18, 24, 38));
        hintBg.setStroke(dp(1), Color.argb(130, 254, 192, 53));
        remoteHintPill.setBackground(hintBg);
        FrameLayout.LayoutParams hintLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM | Gravity.END);
        hintLp.rightMargin = dp(16);
        hintLp.bottomMargin = dp(12);
        rootView.addView(remoteHintPill, hintLp);

        rootView.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> {
            int newCols = computeGridColumns(r - l);
            if (newCols != lastGridColumns && r - l > 0) {
                lastGridColumns = newCols;
                renderActiveLineContent(false);
            }
        });

        applyThemeVisuals();
        renderLineTabs();
        renderActiveLineContent(false);
        startGlassReflectAnimator();
        return rootView;
    }

    public void start() {
        isPaused = false;
        mainHandler.removeCallbacks(oneSecTicker);
        mainHandler.postDelayed(oneSecTicker, 1000L);
        startGlassReflectAnimator();
        brandLogoView.setAnimationActive(true);
        if (isTvDevice) {
            showRemoteHintTemporarily();
        }

        // Показываем кэш мгновенно, затем проверяем доступ и обновляем данные в фоне
        boolean wasApproved = "approved".equals(engine.auth.status);
        if (!wasApproved) {
            updateAuthOverlayState();
        }
        ioPool.execute(() -> {
            engine.fetchSaratovWeatherBlocking();
            boolean accessOk = engine.verifyAccessBlocking();
            engine.fetchUiConfigBlocking();
            mainHandler.post(() -> {
                updateWeatherAndHolidayUi();
                updateAuthOverlayState();
                evaluateAndRenderBroadcast();
            });
            if (accessOk) {
                triggerDataRefresh(false);
            }
        });
    }

    public void onResume() {
        isPaused = false;
        startGlassReflectAnimator();
        if (brandLogoView != null) brandLogoView.setAnimationActive(true);
        ioPool.execute(() -> {
            boolean changed = engine.fetchUiConfigBlocking();
            boolean accessOk = engine.verifyAccessBlocking();
            mainHandler.post(() -> {
                updateAuthOverlayState();
                updateWeatherAndHolidayUi();
                evaluateAndRenderBroadcast();
                if (changed) {
                    renderActiveLineContent(false);
                }
                if (accessOk && engine.blocksByLine.get(activeLineIndex).isEmpty()) {
                    triggerDataRefresh(false);
                }
            });
        });
    }

    public void onPause() {
        isPaused = true;
        stopGlassReflectAnimator();
        if (brandLogoView != null) brandLogoView.setAnimationActive(false);
    }

    public void onDestroy() {
        isPaused = true;
        mainHandler.removeCallbacksAndMessages(null);
        stopGlassReflectAnimator();
        stopBroadcastPlayback();
        try { ioPool.shutdownNow(); } catch (Exception ignored) {}
    }

    public void onServerUrlChanged() {
        triggerDataRefresh(true);
    }

    public void onRotationChanged() {
        mainHandler.postDelayed(() -> {
            lastGridColumns = computeGridColumns(rootView != null ? rootView.getWidth() : 0);
            renderActiveLineContent(false);
            ensureValidFocus(false);
        }, 180L);
    }

    public void showUpdateBanner(String versionTag, String changelog) {
        mainHandler.post(() -> {
            if (updateBannerBox == null) return;
            updateBannerTitle.setText("🆕 Доступно обновление " + (versionTag != null ? versionTag : ""));
            updateBannerNotes.setText(changelog != null ? changelog : "Улучшена стабильность и исправлены ошибки");
            updateBannerBox.setVisibility(View.VISIBLE);
        });
    }

    public void onOpenLineFromNotification(final int lineIdx) {
        mainHandler.post(() -> {
            if (lineIdx >= 0 && engine.getConfiguredLineIndexes().contains(lineIdx) && lineIdx != activeLineIndex) {
                switchLineAnimated(lineIdx, lineIdx > activeLineIndex ? 1 : -1, false);
            }
        });
    }

    public void onBarcodeScanned(final String target, final String code) {
        final String clean = code != null ? code.trim() : "";
        if (clean.isEmpty()) return;
        mainHandler.post(() -> {
            if ("date".equals(target) && pendingScanDateBlock != null) {
                TvDataEngine.ShiftBlock b = pendingScanDateBlock;
                pendingScanDateBlock = null;
                openShiftFilesDialog(b, clean);
            } else {
                openGlobalSearchDialog(clean);
            }
        });
    }

    // ==================== ПОСТРОЕНИЕ РАЗДЕЛОВ ЭКРАНА ====================

    private void buildHeaderSection() {
        FrameLayout headerWrap = new FrameLayout(activity);
        headerWrap.setPadding(0, dp(4), 0, dp(6));

        headerActionLeft = new LinearLayout(activity);
        headerActionLeft.setOrientation(LinearLayout.HORIZONTAL);
        headerActionLeft.setGravity(Gravity.CENTER_VERTICAL);

        if (isTvDevice) {
            btnSettings = createHeaderActionButton("☰ Настройки", () -> openSettingsDialog());
            btnSearch = createHeaderActionButton("🔍 Поиск", () -> openGlobalSearchDialog(""));
            btnBarcode = createHeaderActionButton("🏷 Код", () -> openBarcodeGeneratorDialog());
            headerActionLeft.addView(btnSettings);
            headerActionLeft.addView(btnSearch);
            headerActionLeft.addView(btnBarcode);
        } else {
            btnSettings = createHeaderActionButton("⚙", () -> openSettingsDialog());
            btnNotifications = createHeaderActionButton("🔔", () -> openNotificationsDialog());
            headerActionLeft.addView(btnSettings);
            headerActionLeft.addView(btnNotifications);
        }
        headerWrap.addView(headerActionLeft, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.START | Gravity.CENTER_VERTICAL));

        brandLogoView = new TvBrandLogoView(activity);
        int logoSize = dp(isTvDevice ? 116 : 92);
        brandLogoView.setOnClickListener(v -> {
            brandLogoView.triggerTapAnimation();
            String wStr = engine.weather.tempC != null
                    ? ("Саратов: " + (engine.weather.tempC > 0 ? "+" : "") + engine.weather.tempC + "°C, " + engine.weather.conditionRu)
                    : ("Саратов: " + engine.weather.conditionRu);
            if ("night".equals(engine.weather.timeOfDay) && !engine.weather.moonPhaseRu.isEmpty()) {
                wStr += " • 🌙 " + engine.weather.moonPhaseRu;
            }
            showToast(wStr + " • Обновление данных...");
            triggerDataRefresh(true);
        });
        headerWrap.addView(brandLogoView, new FrameLayout.LayoutParams(logoSize, logoSize, Gravity.CENTER));

        headerActionRight = new LinearLayout(activity);
        headerActionRight.setOrientation(LinearLayout.HORIZONTAL);
        headerActionRight.setGravity(Gravity.CENTER_VERTICAL);
        btnTheme = createHeaderActionButton(
                isTvDevice ? (isDarkTheme ? "☀ Светлая" : "🌙 Тёмная") : (isDarkTheme ? "☀" : "🌙"),
                () -> {
                    isDarkTheme = !isDarkTheme;
                    host.onThemeChanged(isDarkTheme);
                    applyThemeVisuals();
                    renderLineTabs();
                    renderActiveLineContent(false);
                });
        btnRefresh = createHeaderActionButton(isTvDevice ? "🔄 Обновить" : "🔄", () -> triggerDataRefresh(true));
        headerActionRight.addView(btnTheme);
        headerActionRight.addView(btnRefresh);
        headerWrap.addView(headerActionRight, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.END | Gravity.CENTER_VERTICAL));

        mainColumn.addView(headerWrap, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        if (!isTvDevice) {
            HorizontalScrollView quickScroll = new HorizontalScrollView(activity);
            quickScroll.setHorizontalScrollBarEnabled(false);
            LinearLayout quickRow = new LinearLayout(activity);
            quickRow.setOrientation(LinearLayout.HORIZONTAL);
            quickRow.setGravity(Gravity.CENTER_VERTICAL);

            btnScanCam = createHeaderActionButton("📷 Сканер", () -> {
                pendingScanDateBlock = null;
                host.onStartBarcodeScan("global");
            });
            btnSearch = createHeaderActionButton("🔍 Поиск", () -> openGlobalSearchDialog(""));
            btnBarcode = createHeaderActionButton("🏷 Штрих-код", () -> openBarcodeGeneratorDialog());
            btnFeedback = createHeaderActionButton("💬 Отзыв", () -> openFeedbackDialog());

            quickRow.addView(btnScanCam);
            quickRow.addView(btnSearch);
            quickRow.addView(btnBarcode);
            quickRow.addView(btnFeedback);
            quickScroll.addView(quickRow, new ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            LinearLayout.LayoutParams qLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            qLp.gravity = Gravity.CENTER_HORIZONTAL;
            qLp.bottomMargin = dp(6);
            mainColumn.addView(quickScroll, qLp);
        }

        holidayRibbonView = new TextView(activity);
        holidayRibbonView.setGravity(Gravity.CENTER);
        holidayRibbonView.setTypeface(Typeface.DEFAULT_BOLD);
        holidayRibbonView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f);
        holidayRibbonView.setPadding(dp(16), dp(7), dp(16), dp(7));
        holidayRibbonView.setVisibility(View.GONE);
        LinearLayout.LayoutParams holLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        holLp.gravity = Gravity.CENTER_HORIZONTAL;
        holLp.bottomMargin = dp(8);
        mainColumn.addView(holidayRibbonView, holLp);
    }

    private TextView createHeaderActionButton(String label, Runnable onClick) {
        TextView tv = new TextView(activity);
        tv.setText(label);
        tv.setTypeface(Typeface.DEFAULT_BOLD);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
        tv.setPadding(dp(14), dp(9), dp(14), dp(9));
        tv.setClickable(true);
        tv.setFocusable(true);
        tv.setOnClickListener(v -> onClick.run());
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.leftMargin = dp(4);
        lp.rightMargin = dp(4);
        tv.setLayoutParams(lp);
        return tv;
    }

    private void buildUpdateBannerSection() {
        updateBannerBox = new LinearLayout(activity);
        updateBannerBox.setOrientation(LinearLayout.VERTICAL);
        updateBannerBox.setPadding(dp(16), dp(12), dp(16), dp(12));
        updateBannerBox.setVisibility(View.GONE);
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(dp(12));
        bg.setColor(Color.argb(46, 16, 185, 129));
        bg.setStroke(dp(1), Color.argb(170, 16, 185, 129));
        updateBannerBox.setBackground(bg);

        LinearLayout top = new LinearLayout(activity);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);

        updateBannerTitle = new TextView(activity);
        updateBannerTitle.setTypeface(Typeface.DEFAULT_BOLD);
        updateBannerTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f);
        top.addView(updateBannerTitle, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        updateInstallBtn = createPillButton("Установить", Color.parseColor("#10B981"), () -> host.onInstallPendingUpdate());
        top.addView(updateInstallBtn);
        updateBannerBox.addView(top);

        updateBannerNotes = new TextView(activity);
        updateBannerNotes.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
        updateBannerNotes.setPadding(0, dp(6), 0, 0);
        updateBannerBox.addView(updateBannerNotes);

        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(10);
        mainColumn.addView(updateBannerBox, lp);
    }

    private void buildInlineBroadcastSection() {
        inlineBroadcastBox = new LinearLayout(activity);
        inlineBroadcastBox.setOrientation(LinearLayout.VERTICAL);
        inlineBroadcastBox.setPadding(dp(16), dp(12), dp(16), dp(12));
        inlineBroadcastBox.setVisibility(View.GONE);

        inlineBroadcastText = new TextView(activity);
        inlineBroadcastText.setTypeface(Typeface.DEFAULT_BOLD);
        inlineBroadcastText.setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f);
        inlineBroadcastBox.addView(inlineBroadcastText);

        inlineBroadcastMediaHost = new FrameLayout(activity);
        inlineBroadcastMediaHost.setVisibility(View.GONE);
        LinearLayout.LayoutParams mLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(isTvDevice ? 360 : 210));
        mLp.topMargin = dp(10);
        inlineBroadcastBox.addView(inlineBroadcastMediaHost, mLp);

        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(10);
        mainColumn.addView(inlineBroadcastBox, lp);
    }

    private void buildStatusAndTabsSection() {
        lineTabsRow = new LinearLayout(activity);
        lineTabsRow.setOrientation(LinearLayout.HORIZONTAL);
        lineTabsRow.setGravity(Gravity.CENTER_VERTICAL);

        statusBarView = new TextView(activity);
        statusBarView.setTextSize(TypedValue.COMPLEX_UNIT_SP, isTvDevice ? 13f : 12.2f);
        statusBarView.setTypeface(Typeface.DEFAULT_BOLD);

        if (isTvDevice) {
            LinearLayout bar = new LinearLayout(activity);
            bar.setOrientation(LinearLayout.HORIZONTAL);
            bar.setGravity(Gravity.CENTER_VERTICAL);
            bar.addView(lineTabsRow, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            statusBarView.setGravity(Gravity.END);
            bar.addView(statusBarView, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.bottomMargin = dp(12);
            mainColumn.addView(bar, lp);
        } else {
            HorizontalScrollView tabScroll = new HorizontalScrollView(activity);
            tabScroll.setHorizontalScrollBarEnabled(false);
            tabScroll.addView(lineTabsRow, new ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            LinearLayout.LayoutParams tLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            tLp.bottomMargin = dp(6);
            mainColumn.addView(tabScroll, tLp);

            statusBarView.setGravity(Gravity.START);
            LinearLayout.LayoutParams sLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            sLp.bottomMargin = dp(10);
            mainColumn.addView(statusBarView, sLp);
        }
    }

    private void buildLineStageSection() {
        lineStageContainer = new FrameLayout(activity);
        lineStageContainer.setClipChildren(false);
        lineStageContainer.setClipToPadding(false);

        lineStageContent = new LinearLayout(activity);
        lineStageContent.setOrientation(LinearLayout.VERTICAL);

        chartCardBox = new FrameLayout(activity);
        chartCardBox.setPadding(dp(12), dp(12), dp(12), dp(12));
        chartCardBox.setVisibility(View.GONE);
        chartView = new TvChartView(activity);
        chartCardBox.addView(chartView, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(250)));
        LinearLayout.LayoutParams chLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        chLp.bottomMargin = dp(14);
        lineStageContent.addView(chartCardBox, chLp);

        tilesGridContainer = new LinearLayout(activity);
        tilesGridContainer.setOrientation(LinearLayout.VERTICAL);
        tilesGridContainer.setClipChildren(false);
        tilesGridContainer.setClipToPadding(false);
        lineStageContent.addView(tilesGridContainer, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        lineStageContainer.addView(lineStageContent, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        mainColumn.addView(lineStageContainer, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
    }

    private void buildFullscreenBroadcastOverlay() {
        tvBroadcastOverlay = new FrameLayout(activity);
        tvBroadcastOverlay.setBackgroundColor(Color.parseColor("#020617"));
        tvBroadcastOverlay.setVisibility(View.GONE);
        tvBroadcastOverlay.setClickable(true);

        LinearLayout col = new LinearLayout(activity);
        col.setOrientation(LinearLayout.VERTICAL);

        tvBroadcastStage = new FrameLayout(activity);
        tvBroadcastStage.setBackgroundColor(Color.BLACK);
        col.addView(tvBroadcastStage, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        tvBroadcastCaptionBar = new LinearLayout(activity);
        tvBroadcastCaptionBar.setOrientation(LinearLayout.HORIZONTAL);
        tvBroadcastCaptionBar.setPadding(dp(24), dp(14), dp(24), dp(14));
        tvBroadcastCaptionBar.setBackgroundColor(Color.argb(238, 2, 6, 23));
        tvBroadcastCaptionBar.setVisibility(View.GONE);

        tvBroadcastCaptionText = new TextView(activity);
        tvBroadcastCaptionText.setTypeface(Typeface.DEFAULT_BOLD);
        tvBroadcastCaptionText.setTextColor(Color.parseColor("#F8FAFC"));
        tvBroadcastCaptionText.setTextSize(TypedValue.COMPLEX_UNIT_SP, 24f);
        tvBroadcastCaptionBar.addView(tvBroadcastCaptionText, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        col.addView(tvBroadcastCaptionBar, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        tvBroadcastOverlay.addView(col, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
    }

    private void buildAuthOverlay() {
        authOverlay = new FrameLayout(activity);
        authOverlay.setBackgroundColor(Color.argb(242, 11, 18, 32));
        authOverlay.setVisibility(View.GONE);
        authOverlay.setClickable(true);

        LinearLayout card = new LinearLayout(activity);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(28), dp(24), dp(28), dp(24));
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(dp(18));
        bg.setColor(Color.parseColor("#1A2233"));
        bg.setStroke(dp(1), Color.parseColor("#334155"));
        card.setBackground(bg);

        TextView title = new TextView(activity);
        title.setText("Авторизация телевизора МСК-Технологии");
        title.setTextColor(Color.WHITE);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f);
        card.addView(title);

        authStatusText = new TextView(activity);
        authStatusText.setTextColor(Color.parseColor("#CBD5E1"));
        authStatusText.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f);
        authStatusText.setPadding(0, dp(10), 0, dp(14));
        card.addView(authStatusText);

        authFormBox = new LinearLayout(activity);
        authFormBox.setOrientation(LinearLayout.VERTICAL);

        authLastNameEdit = createStyledEditText("Фамилия (напр. Цех / Иванов)", engine.auth.lastName);
        authFirstNameEdit = createStyledEditText("Имя (напр. ТВ-1 / Иван)", engine.auth.firstName);
        authDeptEdit = createStyledEditText("Участок / Линия (необязательно)", engine.auth.department);
        authFormBox.addView(authLastNameEdit);
        authFormBox.addView(authFirstNameEdit);
        authFormBox.addView(authDeptEdit);

        authSubmitBtn = createPillButton("Подтвердить и войти", Color.parseColor("#E07A22"), this::onAuthSubmitClicked);
        LinearLayout.LayoutParams subLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        subLp.topMargin = dp(12);
        authFormBox.addView(authSubmitBtn, subLp);
        card.addView(authFormBox);

        LinearLayout actRow = new LinearLayout(activity);
        actRow.setOrientation(LinearLayout.HORIZONTAL);
        actRow.setPadding(0, dp(12), 0, 0);
        authCheckBtn = createPillButton("🔄 Проверить статус", Color.parseColor("#2563EB"), () -> {
            showToast("Проверка доступа...");
            ioPool.execute(() -> {
                boolean ok = engine.verifyAccessBlocking();
                mainHandler.post(() -> {
                    updateAuthOverlayState();
                    if (ok) {
                        showToast("Доступ подтверждён!");
                        triggerDataRefresh(false);
                    }
                });
            });
        });
        authEditBtn = createPillButton("✏ Изменить имя", Color.parseColor("#475569"), () -> {
            engine.auth.status = "unregistered";
            updateAuthOverlayState();
        });
        actRow.addView(authCheckBtn);
        LinearLayout.LayoutParams edLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        edLp.leftMargin = dp(10);
        actRow.addView(authEditBtn, edLp);
        card.addView(actRow);

        TextView idFoot = new TextView(activity);
        idFoot.setText((isTvDevice ? "📺 Android TV" : "📱 Мобильное устройство") + "  •  ID: " + engine.getClientId());
        idFoot.setTextColor(Color.parseColor("#94A3B8"));
        idFoot.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        idFoot.setPadding(0, dp(14), 0, 0);
        card.addView(idFoot);

        int screenW = activity.getResources().getDisplayMetrics().widthPixels;
        int cardW = Math.min(dp(540), Math.max(dp(280), screenW - dp(28)));
        ScrollView authScroll = new ScrollView(activity);
        authScroll.addView(card, new ViewGroup.LayoutParams(cardW, ViewGroup.LayoutParams.WRAP_CONTENT));
        FrameLayout.LayoutParams cardLp = new FrameLayout.LayoutParams(cardW, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER);
        authOverlay.addView(authScroll, cardLp);
    }

    private void onAuthSubmitClicked() {
        String ln = authLastNameEdit.getText().toString().trim();
        String fn = authFirstNameEdit.getText().toString().trim();
        String dep = authDeptEdit.getText().toString().trim();
        if (ln.length() < 2 || fn.length() < 2) {
            showToast("Укажите Фамилию и Имя (не менее 2 символов)");
            return;
        }
        authStatusText.setText("Отправка заявки на сервер...");
        ioPool.execute(() -> {
            String res = engine.submitRegistrationBlocking(ln, fn, dep);
            mainHandler.post(() -> {
                if (res.startsWith("error:")) {
                    authStatusText.setText("Ошибка: " + res.substring(6));
                } else {
                    updateAuthOverlayState();
                    if ("approved".equals(res)) {
                        showToast("Доступ разрешён!");
                        triggerDataRefresh(false);
                    }
                }
            });
        });
    }

    private void updateAuthOverlayState() {
        if (authOverlay == null) return;
        String st = engine.auth.status;
        if ("approved".equals(st)) {
            authOverlay.setVisibility(View.GONE);
            ensureValidFocus(false);
            return;
        }
        authOverlay.setVisibility(View.VISIBLE);
        boolean showForm = "unregistered".equals(st);
        authFormBox.setVisibility(showForm ? View.VISIBLE : View.GONE);
        authCheckBtn.setVisibility(showForm ? View.GONE : View.VISIBLE);
        authEditBtn.setVisibility(showForm ? View.GONE : View.VISIBLE);
        if ("pending".equals(st)) {
            authStatusText.setText("⏳ Заявка отправлена и ожидает подтверждения администратора.\n" + engine.auth.reason);
        } else if ("blocked".equals(st) || "rejected".equals(st)) {
            authStatusText.setText("⛔ Доступ ограничен администратором.\n" + engine.auth.reason);
        } else {
            authStatusText.setText(isTvDevice
                    ? "Введите данные для подключения телевизора к серверу МСК-Технологии:"
                    : "Введите данные для подключения устройства к серверу МСК-Технологии:");
        }
        if (showForm) {
            setFocusTarget(authLastNameEdit, false);
        } else {
            setFocusTarget(authCheckBtn, false);
        }
    }

    // ==================== ТЕМА, ВКЛАДКИ, РЕНДЕРИНГ ПЛИТОК И ГРАФИКА ====================

    private void applyThemeVisuals() {
        int bgColor = isDarkTheme ? Color.parseColor("#0F1626") : Color.parseColor("#F2F2F2");
        if (rootView != null) rootView.setBackgroundColor(bgColor);
        if (mainScrollView != null) mainScrollView.setBackgroundColor(Color.TRANSPARENT);
        if (brandLogoView != null) brandLogoView.setDarkTheme(isDarkTheme);
        if (btnTheme != null) {
            btnTheme.setText(isTvDevice ? (isDarkTheme ? "☀ Светлая" : "🌙 Тёмная") : (isDarkTheme ? "☀" : "🌙"));
        }
        if (statusBarView != null) {
            statusBarView.setTextColor(isDarkTheme ? Color.parseColor("#A8B3C4") : Color.parseColor("#57534E"));
        }
        if (updateBannerTitle != null) {
            updateBannerTitle.setTextColor(isDarkTheme ? Color.parseColor("#ECFDF5") : Color.parseColor("#065F46"));
            updateBannerNotes.setTextColor(isDarkTheme ? Color.parseColor("#CBD5E1") : Color.parseColor("#1F2937"));
        }
        if (chartCardBox != null) {
            GradientDrawable cbg = new GradientDrawable();
            cbg.setCornerRadius(dp(12));
            cbg.setColor(isDarkTheme ? Color.parseColor("#1A212E") : Color.WHITE);
            cbg.setStroke(dp(1), isDarkTheme ? Color.parseColor("#2B3543") : Color.parseColor("#E2DDD6"));
            chartCardBox.setBackground(cbg);
        }
        styleHeaderButtons();
        updateWeatherAndHolidayUi();
        refreshFocusVisuals();
    }

    private void styleHeaderButtons() {
        TextView[] btns = {btnSettings, btnSearch, btnBarcode, btnTheme, btnRefresh, btnNotifications, btnScanCam, btnFeedback};
        for (TextView b : btns) {
            if (b == null) continue;
            boolean isFoc = (!focusIdleHidden && b == focusedView);
            GradientDrawable gd = new GradientDrawable();
            gd.setCornerRadius(dp(10));
            gd.setColor(isDarkTheme ? Color.parseColor("#1E293B") : Color.WHITE);
            gd.setStroke(dp(isFoc ? 3 : 1), isFoc ? Color.parseColor("#FEC035")
                    : (isDarkTheme ? Color.parseColor("#334155") : Color.parseColor("#DCD7D0")));
            b.setBackground(gd);
            b.setTextColor(isDarkTheme ? Color.parseColor("#E6ECF5") : Color.parseColor("#2B2927"));
        }
    }

    private boolean isBackdropDark() {
        return isDarkTheme
                || "night".equals(engine.weather.timeOfDay)
                || "evening".equals(engine.weather.timeOfDay);
    }

    private void updateWeatherAndHolidayUi() {
        engine.updateTimeOfDayAndSeason();
        if (statusBarView != null) {
            boolean darkBg = isBackdropDark();
            statusBarView.setTextColor(darkBg ? Color.parseColor("#DCE6F5") : Color.parseColor("#57534E"));
            statusBarView.setShadowLayer(darkBg ? dp(2) : 0f, 0f, dp(1), Color.argb(180, 0, 0, 0));
        }
        if (brandLogoView != null) {
            brandLogoView.setWeatherState(
                    engine.weather.condition,
                    engine.weather.timeOfDay,
                    engine.weather.season,
                    engine.holidayEffective,
                    engine.weather.windMs,
                    engine.weather.moonPhase01
            );
        }
        if (weatherBackdropView != null) {
            weatherBackdropView.setThemeAndWeather(
                    isDarkTheme,
                    engine.weather.condition,
                    engine.weather.timeOfDay,
                    engine.holidayEffective,
                    engine.weather.windMs,
                    engine.weather.moonPhase01
            );
        }
        for (TvWindowTileView tile : visibleTileViews) {
            tile.setWeatherContext(
                    engine.weather.condition,
                    engine.weather.timeOfDay,
                    engine.holidayEffective,
                    engine.weather.windMs,
                    engine.weather.moonPhase01
            );
        }
        if (holidayRibbonView != null) {
            String hLabel = TvDataEngine.getHolidayLabel(engine.holidayEffective);
            if (!hLabel.isEmpty()) {
                holidayRibbonView.setText(hLabel);
                GradientDrawable bg = new GradientDrawable();
                bg.setCornerRadius(dp(20));
                bg.setColor(isDarkTheme ? Color.argb(180, 30, 58, 138) : Color.argb(235, 255, 247, 237));
                bg.setStroke(dp(1), Color.parseColor("#F59E0B"));
                holidayRibbonView.setBackground(bg);
                holidayRibbonView.setTextColor(isDarkTheme ? Color.parseColor("#FEF3C7") : Color.parseColor("#9A3412"));
                holidayRibbonView.setVisibility(View.VISIBLE);
            } else {
                holidayRibbonView.setVisibility(View.GONE);
            }
        }
    }

    private void renderLineTabs() {
        if (lineTabsRow == null) return;
        lineTabsRow.removeAllViews();
        lineTabButtons.clear();

        List<Integer> cfg = engine.getConfiguredLineIndexes();
        if (!cfg.contains(activeLineIndex)) activeLineIndex = cfg.get(0);

        for (final int idx : cfg) {
            TextView tab = new TextView(activity);
            tab.setText(engine.getLineName(idx));
            tab.setTag(idx);
            tab.setTypeface(Typeface.DEFAULT_BOLD);
            tab.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f);
            tab.setPadding(dp(18), dp(9), dp(18), dp(9));
            tab.setClickable(true);
            tab.setFocusable(true);
            tab.setOnClickListener(v -> {
                if (idx != activeLineIndex) {
                    int dir = idx > activeLineIndex ? 1 : -1;
                    switchLineAnimated(idx, dir, false);
                }
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.rightMargin = dp(8);
            lineTabsRow.addView(tab, lp);
            lineTabButtons.add(tab);
        }
        styleLineTabs();
    }

    private void styleLineTabs() {
        for (TextView tab : lineTabButtons) {
            int idx = (tab.getTag() instanceof Integer) ? (Integer) tab.getTag() : 0;
            boolean active = (idx == activeLineIndex);
            boolean isFoc = (!focusIdleHidden && tab == focusedView);
            GradientDrawable gd = new GradientDrawable();
            gd.setCornerRadius(dp(20));
            if (active) {
                gd.setColor(isDarkTheme ? Color.parseColor("#2563EB") : Color.parseColor("#E07A22"));
                tab.setTextColor(Color.WHITE);
            } else {
                gd.setColor(isDarkTheme ? Color.parseColor("#1A2233") : Color.WHITE);
                tab.setTextColor(isDarkTheme ? Color.parseColor("#CBD5E1") : Color.parseColor("#2B2927"));
            }
            gd.setStroke(dp(isFoc ? 3 : 1), isFoc ? Color.parseColor("#FEC035")
                    : (active ? Color.TRANSPARENT : (isDarkTheme ? Color.parseColor("#334155") : Color.parseColor("#DAD5CE"))));
            tab.setBackground(gd);
        }
    }

    private int computeGridColumns(int containerWidthPx) {
        int w = containerWidthPx > 0 ? containerWidthPx : activity.getResources().getDisplayMetrics().widthPixels;
        int avail = Math.max(dp(280), w - dp(40));
        int minCardW = Math.round(dp(310) * Math.max(0.72f, Math.min(1.35f, engine.settings.scalePercent / 100f)));
        return Math.max(1, Math.min(4, avail / Math.max(dp(220), minCardW)));
    }

    private void renderActiveLineContent(boolean doAutoScroll) {
        if (tilesGridContainer == null) return;
        tilesGridContainer.removeAllViews();
        visibleTileViews.clear();

        List<TvDataEngine.ShiftBlock> blocks = engine.blocksByLine.get(activeLineIndex);
        updateStatusLineText();

        // График (если включён в настройках)
        if (engine.settings.showChart && blocks != null && !blocks.isEmpty()) {
            List<TvChartView.ChartPoint> pts = new ArrayList<>();
            SimpleDateFormat df = new SimpleDateFormat("dd.MM", Locale.getDefault());
            for (TvDataEngine.ShiftBlock b : blocks) {
                if (!b.processed || (b.error != null && !b.error.isEmpty())) continue;
                TvDataEngine.WindowCalcResult calc = engine.calculateConditionalWindows(b);
                String lbl = b.dateMs > 0 ? df.format(new Date(b.dateMs)) : b.folderName;
                pts.add(new TvChartView.ChartPoint(lbl, b.imposts, b.sashes, b.frames, calc.windows));
            }
            chartView.setData(pts, isDarkTheme);
            chartCardBox.setVisibility(View.VISIBLE);
        } else {
            chartCardBox.setVisibility(View.GONE);
        }

        if (blocks == null || blocks.isEmpty()) {
            TextView empty = new TextView(activity);
            empty.setText(isRefreshing ? "Загрузка данных с сервера..." : "Нет данных по линии «" + engine.getLineName(activeLineIndex) + "».\nНажмите «Обновить».");
            empty.setGravity(Gravity.CENTER);
            empty.setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f);
            empty.setTextColor(isDarkTheme ? Color.parseColor("#CBD5E1") : Color.parseColor("#57534E"));
            empty.setPadding(dp(24), dp(48), dp(24), dp(48));
            tilesGridContainer.addView(empty, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            ensureValidFocus(false);
            return;
        }

        // Проверяем, больше ли одного месяца
        Set<String> monthKeys = new HashSet<>();
        for (TvDataEngine.ShiftBlock b : blocks) {
            if (b.dateMs > 0) monthKeys.add(TvDataEngine.getMonthTitleRu(b.dateMs));
        }
        boolean showMonthDividers = monthKeys.size() > 1;
        int cols = computeGridColumns(rootView != null ? rootView.getWidth() : 0);
        lastGridColumns = cols;
        // Подбираем компактность плиток так, чтобы на экране ТВ целиком помещались ровно 2 ряда
        int viewportH = (mainScrollView != null && mainScrollView.getHeight() > 0)
                ? mainScrollView.getHeight()
                : activity.getResources().getDisplayMetrics().heightPixels;
        boolean compactTwoRows = isTvDevice && (viewportH <= dp(620) || engine.settings.scalePercent >= 100);
        int gap = dp(compactTwoRows ? 12 : 14);
        int effScalePct = engine.settings.scalePercent;
        if (isTvDevice && viewportH > 0 && viewportH < dp(580) && effScalePct > 86) {
            effScalePct = 86;
        }

        String lastMonth = "";
        LinearLayout currentRow = null;
        int colIdx = 0;
        int tileSeq = 0;

        for (final TvDataEngine.ShiftBlock b : blocks) {
            if (showMonthDividers && b.dateMs > 0) {
                String mTitle = TvDataEngine.getMonthTitleRu(b.dateMs);
                if (!mTitle.equals(lastMonth)) {
                    finishRowWithSpacers(currentRow, colIdx, cols, gap);
                    currentRow = null;
                    colIdx = 0;
                    lastMonth = mTitle;

                    TextView divider = new TextView(activity);
                    divider.setText(mTitle);
                    divider.setTypeface(Typeface.DEFAULT_BOLD);
                    divider.setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f);
                    divider.setTextColor(isBackdropDark() ? Color.WHITE : Color.parseColor("#2B2927"));
                    divider.setShadowLayer(isBackdropDark() ? dp(2) : 0f, 0f, dp(1), Color.argb(180, 0, 0, 0));
                    divider.setPadding(dp(4), dp(10), dp(4), dp(6));
                    tilesGridContainer.addView(divider, new LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

                    View line = new View(activity);
                    line.setBackgroundColor(isDarkTheme ? Color.argb(120, 255, 255, 255) : Color.argb(140, 224, 122, 34));
                    LinearLayout.LayoutParams lLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(2));
                    lLp.bottomMargin = dp(12);
                    tilesGridContainer.addView(line, lLp);
                }
            }

            if (currentRow == null) {
                currentRow = new LinearLayout(activity);
                currentRow.setOrientation(LinearLayout.HORIZONTAL);
                currentRow.setClipChildren(false);
                currentRow.setClipToPadding(false);
                LinearLayout.LayoutParams rLp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                rLp.bottomMargin = gap;
                tilesGridContainer.addView(currentRow, rLp);
                colIdx = 0;
            }

            TvWindowTileView tile = new TvWindowTileView(activity);
            tile.setCompactMode(compactTwoRows);
            tile.applyTypography(
                    engine.settings.fontDateTitle,
                    engine.settings.fontWeekday,
                    engine.settings.fontLineName,
                    engine.settings.fontCountValue,
                    effScalePct
            );
            TvDataEngine.WindowCalcResult calc = engine.calculateConditionalWindows(b);
            tile.bind(b, calc, isDarkTheme);
            tile.setWeatherContext(
                    engine.weather.condition,
                    engine.weather.timeOfDay,
                    engine.holidayEffective,
                    engine.weather.windMs,
                    engine.weather.moonPhase01
            );
            tile.setPhaseOffset((tileSeq * 0.17f) % 1.0f);
            tile.setOnClickListener(v -> openShiftFilesDialog(b));
            tileSeq++;

            LinearLayout.LayoutParams tLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            if (colIdx > 0) tLp.leftMargin = gap;
            currentRow.addView(tile, tLp);
            visibleTileViews.add(tile);

            colIdx++;
            if (colIdx >= cols) {
                currentRow = null;
                colIdx = 0;
            }
        }
        finishRowWithSpacers(currentRow, colIdx, cols, gap);

        if (doAutoScroll && engine.settings.autoScrollTiles && !isBroadcastVisibleNow()) {
            mainHandler.postDelayed(this::scrollToPriorityTileSmooth, 120L);
        }
        ensureValidFocus(false);
    }

    private void finishRowWithSpacers(LinearLayout row, int curCols, int maxCols, int gap) {
        if (row == null || curCols <= 0 || curCols >= maxCols) return;
        for (int i = curCols; i < maxCols; i++) {
            View sp = new View(activity);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, 1, 1f);
            lp.leftMargin = gap;
            row.addView(sp, lp);
        }
    }

    private void updateStatusLineText() {
        if (statusBarView == null) return;
        StringBuilder sb = new StringBuilder();
        if (isRefreshing) {
            sb.append("Обновление... ");
        } else if (engine.lastUpdatedLabel != null && !engine.lastUpdatedLabel.isEmpty()) {
            sb.append("Обновлено: ").append(engine.lastUpdatedLabel);
        }
        if (engine.settings.autoSwitchEnabled && engine.getConfiguredLineIndexes().size() > 1) {
            if (sb.length() > 0) sb.append("  •  ");
            sb.append("Смена линии: ").append(switchCountdownSec).append("с");
        }
        statusBarView.setText(sb.toString());
    }

    // ==================== ПЛАВНОЕ 60 FPS ПЕРЕЛИСТЫВАНИЕ ЛИНИЙ И БЛИКИ СТЕКЛА ====================

    private void startGlassReflectAnimator() {
        if (glassReflectAnimator != null && glassReflectAnimator.isRunning()) return;
        lastGlassTickMs = System.currentTimeMillis();
        glassReflectAnimator = ValueAnimator.ofFloat(0f, 1f);
        glassReflectAnimator.setDuration(42500L);
        glassReflectAnimator.setRepeatCount(ValueAnimator.INFINITE);
        glassReflectAnimator.setInterpolator(new LinearInterpolator());
        glassReflectAnimator.addUpdateListener(anim -> {
            if (isPaused || tvBroadcastOverlay.getVisibility() == View.VISIBLE || authOverlay.getVisibility() == View.VISIBLE) {
                lastGlassTickMs = System.currentTimeMillis();
                return;
            }
            long now = System.currentTimeMillis();
            float dt = Math.min(0.05f, Math.max(0.001f, (now - lastGlassTickMs) / 1000f));
            lastGlassTickMs = now;
            sharedWeatherAnimSec += dt;

            if (weatherBackdropView != null) {
                weatherBackdropView.setAnimTimeSec(sharedWeatherAnimSec);
            }
            float phase = (Float) anim.getAnimatedValue();
            for (int i = 0; i < visibleTileViews.size(); i++) {
                TvWindowTileView tile = visibleTileViews.get(i);
                // Обновляем блик и погоду за стеклом только у реально видимых в окне плиток
                if (tile.getLocalVisibleRect(tmpVisRect)) {
                    tile.setAnimationFrame(phase, sharedWeatherAnimSec);
                }
            }
        });
        glassReflectAnimator.start();
    }

    private void stopGlassReflectAnimator() {
        if (glassReflectAnimator != null) {
            glassReflectAnimator.cancel();
            glassReflectAnimator = null;
        }
    }

    private void switchLineByOffset(int step, boolean showLineToast) {
        List<Integer> cfg = engine.getConfiguredLineIndexes();
        if (cfg.size() <= 1) return;
        int curPos = cfg.indexOf(activeLineIndex);
        if (curPos < 0) curPos = 0;
        int nextPos = (curPos + step + cfg.size()) % cfg.size();
        switchLineAnimated(cfg.get(nextPos), step >= 0 ? 1 : -1, showLineToast);
    }

    private void switchLineAnimated(final int targetLineIdx, final int dir, final boolean showLineToast) {
        if (isLineAnimating || targetLineIdx == activeLineIndex) return;
        isLineAnimating = true;
        final float shiftPx = Math.max(dp(240), (lineStageContainer != null ? lineStageContainer.getWidth() : dp(600)) * 0.35f);

        lineStageContent.animate().cancel();
        lineStageContent.animate()
                .translationX(-dir * shiftPx)
                .alpha(0.15f)
                .setDuration(140L)
                .setInterpolator(new DecelerateInterpolator())
                .withEndAction(() -> {
                    activeLineIndex = targetLineIdx;
                    switchCountdownSec = engine.settings.switchIntervalSec;
                    styleLineTabs();
                    renderActiveLineContent(true);

                    lineStageContent.setTranslationX(dir * shiftPx);
                    lineStageContent.setAlpha(0.15f);
                    lineStageContent.animate()
                            .translationX(0f)
                            .alpha(1f)
                            .setDuration(220L)
                            .setInterpolator(new DecelerateInterpolator())
                            .withEndAction(() -> isLineAnimating = false)
                            .start();

                    if (showLineToast) {
                        List<Integer> cfg = engine.getConfiguredLineIndexes();
                        int pos = cfg.indexOf(activeLineIndex) + 1;
                        showToast("◀ " + engine.getLineName(activeLineIndex) + " (" + pos + "/" + cfg.size() + ") ▶");
                    }
                })
                .start();
    }

    private void scrollToPriorityTileSmooth() {
        if (visibleTileViews.isEmpty() || mainScrollView == null) return;
        Calendar cal = Calendar.getInstance();
        cal.set(Calendar.HOUR_OF_DAY, 0);
        cal.set(Calendar.MINUTE, 0);
        cal.set(Calendar.SECOND, 0);
        cal.set(Calendar.MILLISECOND, 0);
        long todayMs = cal.getTimeInMillis();
        long tomorrowMs = todayMs + 86_400_000L;

        TvWindowTileView target = null;
        long bestFuture = Long.MAX_VALUE;
        long bestPast = Long.MIN_VALUE;
        TvWindowTileView pastCand = null;

        for (TvWindowTileView tile : visibleTileViews) {
            TvDataEngine.ShiftBlock b = tile.getBoundBlock();
            if (b == null || b.dateMs <= 0) continue;
            if (b.dateMs == tomorrowMs) {
                target = tile;
                break;
            }
            if (b.dateMs > tomorrowMs && b.dateMs < bestFuture) {
                bestFuture = b.dateMs;
                target = tile;
            }
            if (b.dateMs <= todayMs && b.dateMs >= bestPast) {
                bestPast = b.dateMs;
                pastCand = tile;
            }
        }
        if (target == null) target = pastCand != null ? pastCand : visibleTileViews.get(visibleTileViews.size() - 1);
        smoothScrollBottomAlignView(target);
    }

    /**
     * Выравнивает актуальную плитку строго по нижней грани экрана ТВ,
     * чтобы целиком помещались два ряда плиток (актуальный ряд снизу + предыдущий ряд над ним).
     */
    private void smoothScrollBottomAlignView(View view) {
        if (view == null || mainScrollView == null) return;
        int top = 0;
        View cur = view;
        while (cur != null && cur != mainScrollView) {
            top += cur.getTop();
            cur = (cur.getParent() instanceof View) ? (View) cur.getParent() : null;
        }
        int bottom = top + view.getHeight();
        int vh = mainScrollView.getHeight();
        if (vh <= 0) return;
        int bottomMargin = dp(16);
        int targetY = Math.max(0, bottom - vh + bottomMargin);
        ObjectAnimator anim = ObjectAnimator.ofInt(mainScrollView, "scrollY", mainScrollView.getScrollY(), targetY);
        anim.setDuration(320L);
        anim.setInterpolator(new DecelerateInterpolator());
        anim.start();
    }

    private void smoothScrollToView(View view) {
        if (view == null || mainScrollView == null) return;
        int top = 0;
        View cur = view;
        while (cur != null && cur != mainScrollView) {
            top += cur.getTop();
            cur = (cur.getParent() instanceof View) ? (View) cur.getParent() : null;
        }
        int vh = mainScrollView.getHeight();
        int targetY = Math.max(0, top - Math.max(dp(40), (vh - view.getHeight()) / 2));
        ObjectAnimator anim = ObjectAnimator.ofInt(mainScrollView, "scrollY", mainScrollView.getScrollY(), targetY);
        anim.setDuration(300L);
        anim.setInterpolator(new DecelerateInterpolator());
        anim.start();
    }

    // ==================== ТАЙМЕРЫ И ОБНОВЛЕНИЕ ДАННЫХ ====================

    private void tickTimers() {
        // 1. Автопереключение линий
        if (engine.settings.autoSwitchEnabled && engine.getConfiguredLineIndexes().size() > 1
                && !isBroadcastFullscreenVisible() && authOverlay.getVisibility() != View.VISIBLE) {
            switchCountdownSec--;
            if (switchCountdownSec <= 0) {
                switchCountdownSec = engine.settings.switchIntervalSec;
                switchLineByOffset(1, false);
            }
            updateStatusLineText();
        }

        // 2. Автообновление данных (минуты -> секунды)
        refreshCountdownSec--;
        if (refreshCountdownSec <= 0) {
            refreshCountdownSec = Math.max(60, engine.settings.refreshIntervalMin * 60);
            if ("approved".equals(engine.auth.status)) {
                triggerDataRefresh(false);
            }
        }

        // 3. Проверка расписания оповещений (каждые 3 сек) и лёгкого ui_config (каждые 12 сек)
        uiConfigPollCounter++;
        weatherUiRefreshSec++;
        if (weatherUiRefreshSec % 60 == 0) {
            // Автопереключение утро/день/вечер/ночь и фазы луны в реальном времени без перезапуска ТВ
            updateWeatherAndHolidayUi();
        }
        if (weatherUiRefreshSec >= 1200) {
            weatherUiRefreshSec = 0;
            ioPool.execute(() -> {
                engine.fetchSaratovWeatherBlocking();
                mainHandler.post(this::updateWeatherAndHolidayUi);
            });
        }
        if (uiConfigPollCounter % 3 == 0) {
            evaluateAndRenderBroadcast();
        }
        if (uiConfigPollCounter >= 12) {
            uiConfigPollCounter = 0;
            ioPool.execute(() -> {
                boolean changed = engine.fetchUiConfigBlocking();
                if (changed) {
                    mainHandler.post(() -> {
                        updateWeatherAndHolidayUi();
                        evaluateAndRenderBroadcast();
                        renderActiveLineContent(false);
                    });
                }
            });
        }
    }

    public void triggerDataRefresh(boolean userInitiated) {
        if (isRefreshing) return;
        isRefreshing = true;
        mainHandler.post(() -> {
            if (brandLogoView != null) brandLogoView.setLoading(true);
            updateStatusLineText();
        });
        ioPool.execute(() -> {
            boolean ok = engine.refreshAllDataBlocking();
            mainHandler.post(() -> {
                isRefreshing = false;
                refreshCountdownSec = Math.max(60, engine.settings.refreshIntervalMin * 60);
                if (brandLogoView != null) brandLogoView.setLoading(false);
                updateWeatherAndHolidayUi();
                renderLineTabs();
                renderActiveLineContent(true);
                evaluateAndRenderBroadcast();
                if (userInitiated) {
                    showToast(ok ? "Данные обновлены" : "Нет связи с сервером — показан кэш");
                }
            });
        });
    }

    // ==================== НАТИВНЫЕ ОПОВЕЩЕНИЯ ТВ (ФОТО / ВИДЕО / PDF / ТЕКСТ) ====================

    private boolean isBroadcastVisibleNow() {
        return (tvBroadcastOverlay != null && tvBroadcastOverlay.getVisibility() == View.VISIBLE)
                || (inlineBroadcastBox != null && inlineBroadcastBox.getVisibility() == View.VISIBLE);
    }

    private boolean isBroadcastFullscreenVisible() {
        return tvBroadcastOverlay != null && tvBroadcastOverlay.getVisibility() == View.VISIBLE;
    }

    private void evaluateAndRenderBroadcast() {
        TvDataEngine.BroadcastEval ev = engine.evaluateBroadcastWindowNow();
        TvDataEngine.BroadcastState bc = engine.broadcast;
        if (!ev.windowId.isEmpty() && !ev.windowId.equals(bcLastWindowId)) {
            bcDismissedWindowId = "";
        }
        bcLastWindowId = ev.windowId;

        boolean shouldShow = ev.active && (bcDismissedWindowId.isEmpty() || !bcDismissedWindowId.equals(ev.windowId));
        if (!shouldShow) {
            if (isBroadcastVisibleNow()) {
                stopBroadcastPlayback();
                tvBroadcastOverlay.setVisibility(View.GONE);
                inlineBroadcastBox.setVisibility(View.GONE);
                bcActiveRunKey = "";
                if (brandLogoView != null) brandLogoView.setAnimationActive(true);
                ensureValidFocus(false);
            }
            return;
        }

        StringBuilder sig = new StringBuilder();
        sig.append(bc.fullscreen ? "fs|" : "in|").append(bc.style).append('|').append(bc.fontSize).append('|')
                .append(bc.message).append('|').append(ev.windowId).append('|');
        for (TvDataEngine.BroadcastMediaItem m : bc.media) {
            sig.append(m.type).append(':').append(m.name).append(':').append(m.durationSec).append(';');
        }
        String runKey = sig.toString();
        if (runKey.equals(bcActiveRunKey) && isBroadcastVisibleNow()) {
            return;
        }
        bcActiveRunKey = runKey;

        int accent = "urgent".equals(bc.style) ? Color.parseColor("#EF4444")
                : ("warning".equals(bc.style) ? Color.parseColor("#F59E0B") : Color.parseColor("#3B82F6"));

        if (bc.fullscreen) {
            inlineBroadcastBox.setVisibility(View.GONE);
            tvBroadcastOverlay.setVisibility(View.VISIBLE);
            if (brandLogoView != null) brandLogoView.setAnimationActive(false);

            if (bc.media.isEmpty()) {
                stopBroadcastPlayback();
                tvBroadcastCaptionBar.setVisibility(View.GONE);
                tvBroadcastStage.removeAllViews();

                TextView card = new TextView(activity);
                card.setText(bc.message);
                card.setTextColor(accent);
                card.setTypeface(Typeface.DEFAULT_BOLD);
                card.setTextSize(TypedValue.COMPLEX_UNIT_SP, bc.fontSize);
                card.setGravity(Gravity.CENTER);
                card.setPadding(dp(36), dp(28), dp(36), dp(28));
                GradientDrawable gd = new GradientDrawable();
                gd.setCornerRadius(dp(18));
                gd.setColor(Color.parseColor("#0F172A"));
                gd.setStroke(dp(3), accent);
                card.setBackground(gd);
                FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER);
                lp.leftMargin = dp(48);
                lp.rightMargin = dp(48);
                tvBroadcastStage.addView(card, lp);
            } else {
                if (!bc.message.isEmpty()) {
                    tvBroadcastCaptionText.setText(bc.message);
                    tvBroadcastCaptionText.setTextColor(accent);
                    tvBroadcastCaptionText.setTextSize(TypedValue.COMPLEX_UNIT_SP, bc.fontSize);
                    tvBroadcastCaptionBar.setVisibility(View.VISIBLE);
                } else {
                    tvBroadcastCaptionBar.setVisibility(View.GONE);
                }
                startPreparedBroadcastSlides(bc.media, tvBroadcastStage);
            }
        } else {
            tvBroadcastOverlay.setVisibility(View.GONE);
            inlineBroadcastBox.setVisibility(View.VISIBLE);
            GradientDrawable gd = new GradientDrawable();
            gd.setCornerRadius(dp(12));
            gd.setColor(isDarkTheme ? Color.parseColor("#1E293B") : Color.WHITE);
            gd.setStroke(dp(2), accent);
            inlineBroadcastBox.setBackground(gd);
            inlineBroadcastText.setText(bc.message);
            inlineBroadcastText.setTextColor(accent);
            inlineBroadcastText.setTextSize(TypedValue.COMPLEX_UNIT_SP, Math.min(28, bc.fontSize));
            inlineBroadcastText.setVisibility(bc.message.isEmpty() ? View.GONE : View.VISIBLE);
            if (!bc.media.isEmpty()) {
                inlineBroadcastMediaHost.setVisibility(View.VISIBLE);
                startPreparedBroadcastSlides(bc.media, inlineBroadcastMediaHost);
            } else {
                stopBroadcastPlayback();
                inlineBroadcastMediaHost.setVisibility(View.GONE);
            }
            smoothScrollToView(inlineBroadcastBox);
        }
    }

    private void startPreparedBroadcastSlides(final List<TvDataEngine.BroadcastMediaItem> items, final FrameLayout hostStage) {
        stopBroadcastPlayback();
        final int myGen = ++bcSlideGen;
        hostStage.removeAllViews();

        TextView loading = new TextView(activity);
        loading.setText("Загрузка медиа оповещения...");
        loading.setTextColor(Color.parseColor("#94A3B8"));
        loading.setGravity(Gravity.CENTER);
        hostStage.addView(loading, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER));

        ioPool.execute(() -> {
            List<PreparedSlide> ready = new ArrayList<>();
            String token = engine.getYandexToken();
            String baseUrl = engine.getServerBaseUrl();
            for (TvDataEngine.BroadcastMediaItem it : items) {
                try {
                    String jsonStr = mediaCache.prepareMedia(it.name, it.path, it.url, it.type, token, baseUrl);
                    JSONObject obj = new JSONObject(jsonStr);
                    String resType = obj.optString("type", "image");
                    if ("pdf_pages".equals(resType)) {
                        JSONArray pages = obj.optJSONArray("pages");
                        if (pages != null) {
                            for (int p = 0; p < pages.length(); p++) {
                                File pf = mediaCache.resolveCacheFileFromUrl(pages.optString(p, ""));
                                if (pf != null) {
                                    PreparedSlide ps = new PreparedSlide();
                                    ps.type = "image";
                                    ps.file = pf;
                                    ps.durationSec = it.durationSec;
                                    ready.add(ps);
                                }
                            }
                        }
                    } else {
                        File mf = mediaCache.resolveCacheFileFromUrl(obj.optString("url", ""));
                        if (mf != null) {
                            PreparedSlide ps = new PreparedSlide();
                            ps.type = "video".equals(resType) ? "video" : "image";
                            ps.file = mf;
                            ps.durationSec = it.durationSec;
                            ready.add(ps);
                        }
                    }
                } catch (Exception ignored) {
                }
            }
            mainHandler.post(() -> {
                if (myGen != bcSlideGen) return;
                bcSlides.clear();
                bcSlides.addAll(ready);
                bcSlideIndex = 0;
                if (bcSlides.isEmpty()) {
                    hostStage.removeAllViews();
                    return;
                }
                showBroadcastSlide(hostStage, myGen);
            });
        });
    }

    private void showBroadcastSlide(final FrameLayout stage, final int myGen) {
        if (myGen != bcSlideGen || bcSlides.isEmpty()) return;
        mainHandler.removeCallbacks(nextSlideRunnable);
        releaseActiveVideo();

        final PreparedSlide slide = bcSlides.get(((bcSlideIndex % bcSlides.size()) + bcSlides.size()) % bcSlides.size());
        if ("video".equals(slide.type)) {
            stage.removeAllViews();
            VideoView vv = new VideoView(activity);
            activeVideoView = vv;
            FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT, Gravity.CENTER);
            stage.addView(vv, lp);
            vv.setVideoURI(Uri.fromFile(slide.file));
            vv.setOnPreparedListener(mp -> {
                if (myGen != bcSlideGen) return;
                activeMediaPlayer = mp;
                mp.setLooping(bcSlides.size() == 1);
                float vol = videoMuted ? 0f : 1f;
                try { mp.setVolume(vol, vol); } catch (Exception ignored) {}
                vv.start();
            });
            vv.setOnCompletionListener(mp -> {
                if (myGen == bcSlideGen && bcSlides.size() > 1) {
                    stepBroadcastSlide(1);
                }
            });
            vv.setOnErrorListener((mp, what, extra) -> {
                if (myGen == bcSlideGen && bcSlides.size() > 1) {
                    mainHandler.postDelayed(nextSlideRunnable, 1200L);
                }
                return true;
            });
        } else {
            ioPool.execute(() -> {
                Bitmap bmp = decodeSampledBitmap(slide.file, 1920, 1080);
                mainHandler.post(() -> {
                    if (myGen != bcSlideGen) {
                        if (bmp != null) bmp.recycle();
                        return;
                    }
                    stage.removeAllViews();
                    if (bmp != null) {
                        ImageView iv = new ImageView(activity);
                        iv.setScaleType(ImageView.ScaleType.FIT_CENTER);
                        iv.setImageBitmap(bmp);
                        iv.setAlpha(0f);
                        stage.addView(iv, new FrameLayout.LayoutParams(
                                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
                        iv.animate().alpha(1f).setDuration(320L).start();
                    }
                    if (bcSlides.size() > 1) {
                        mainHandler.postDelayed(nextSlideRunnable, Math.max(2, slide.durationSec) * 1000L);
                    }
                });
            });
        }
    }

    private void stepBroadcastSlide(int delta) {
        if (bcSlides.isEmpty()) return;
        bcSlideIndex = (bcSlideIndex + delta + bcSlides.size()) % bcSlides.size();
        FrameLayout stage = isBroadcastFullscreenVisible() ? tvBroadcastStage : inlineBroadcastMediaHost;
        showBroadcastSlide(stage, bcSlideGen);
    }

    private void toggleBroadcastVideoMute() {
        videoMuted = !videoMuted;
        if (activeMediaPlayer != null) {
            float v = videoMuted ? 0f : 1f;
            try { activeMediaPlayer.setVolume(v, v); } catch (Exception ignored) {}
            showToast(videoMuted ? "🔇 Звук выключен" : "🔊 Звук включён");
        }
    }

    private void dismissFullscreenBroadcast() {
        bcDismissedWindowId = !bcLastWindowId.isEmpty() ? bcLastWindowId : "always";
        stopBroadcastPlayback();
        tvBroadcastOverlay.setVisibility(View.GONE);
        bcActiveRunKey = "";
        if (brandLogoView != null) brandLogoView.setAnimationActive(true);
        ensureValidFocus(false);
    }

    private void releaseActiveVideo() {
        if (activeVideoView != null) {
            try { activeVideoView.stopPlayback(); } catch (Exception ignored) {}
            activeVideoView = null;
        }
        activeMediaPlayer = null;
    }

    private void stopBroadcastPlayback() {
        bcSlideGen++;
        mainHandler.removeCallbacks(nextSlideRunnable);
        releaseActiveVideo();
        bcSlides.clear();
    }

    // ==================== ДИАЛОГИ: СМЕНА (ЧЕРТЕЖИ), ПОИСК, ШТРИХ-КОД, НАСТРОЙКИ ====================

    private void openShiftFilesDialog(final TvDataEngine.ShiftBlock block) {
        openShiftFilesDialog(block, "");
    }

    private void openShiftFilesDialog(final TvDataEngine.ShiftBlock block, final String initialQuery) {
        if (block == null) return;
        LinearLayout root = new LinearLayout(activity);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(20), dp(14), dp(20), dp(14));

        TvDataEngine.WindowCalcResult calc = engine.calculateConditionalWindows(block);
        TextView meta = new TextView(activity);
        meta.setText(block.lineName + "  •  " + block.fullWeekday
                + "\nИмпостов: " + block.imposts + "  |  Створки: " + block.sashes
                + "  |  Рамы: " + block.frames + "  |  Усл. окна: " + calc.windows);
        meta.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f);
        meta.setPadding(0, 0, 0, dp(10));
        root.addView(meta);

        LinearLayout searchRow = new LinearLayout(activity);
        searchRow.setOrientation(LinearLayout.HORIZONTAL);
        searchRow.setGravity(Gravity.CENTER_VERTICAL);

        final EditText searchEdit = new EditText(activity);
        searchEdit.setHint("Поиск по номеру заказа или профилю...");
        searchEdit.setSingleLine(true);
        if (initialQuery != null && !initialQuery.isEmpty()) {
            searchEdit.setText(initialQuery);
            searchEdit.setSelection(searchEdit.getText().length());
        }
        searchRow.addView(searchEdit, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        final AlertDialog[] dlgRef = new AlertDialog[1];
        if (!isTvDevice) {
            Button camBtn = new Button(activity);
            camBtn.setAllCaps(false);
            camBtn.setText("📷 Скан");
            camBtn.setOnClickListener(v -> {
                pendingScanDateBlock = block;
                if (dlgRef[0] != null) dlgRef[0].dismiss();
                host.onStartBarcodeScan("date");
            });
            LinearLayout.LayoutParams cLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            cLp.leftMargin = dp(8);
            searchRow.addView(camBtn, cLp);
        }
        root.addView(searchRow);

        ScrollView sc = new ScrollView(activity);
        final LinearLayout listBox = new LinearLayout(activity);
        listBox.setOrientation(LinearLayout.VERTICAL);
        listBox.setPadding(0, dp(8), 0, 0);
        sc.addView(listBox);
        LinearLayout.LayoutParams scLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(340));
        scLp.topMargin = dp(6);
        root.addView(sc, scLp);

        final AlertDialog dialog = new AlertDialog.Builder(activity)
                .setTitle("Смена: " + block.folderName)
                .setView(root)
                .setPositiveButton("Открыть все чертежи", null)
                .setNegativeButton("Закрыть", null)
                .create();
        dlgRef[0] = dialog;

        Runnable rebuildList = () -> {
            listBox.removeAllViews();
            String q = searchEdit.getText().toString().trim().toLowerCase(Locale.ROOT);
            int shown = 0;
            for (final TvDataEngine.ShiftFileItem fi : block.files) {
                boolean match = q.isEmpty() || fi.filename.toLowerCase(Locale.ROOT).contains(q);
                if (!match) {
                    for (String ord : fi.orders) {
                        if (ord.toLowerCase(Locale.ROOT).contains(q)) { match = true; break; }
                    }
                }
                if (!match) continue;
                shown++;
                Button rowBtn = new Button(activity);
                rowBtn.setAllCaps(false);
                rowBtn.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
                String txt = fi.filename + "\nИ: " + fi.imposts + "   С: " + (fi.sashes / 4)
                        + "   Р: " + (fi.frames / 4)
                        + (fi.orders.isEmpty() ? "" : ("   •   Заказов: " + fi.orders.size()));
                rowBtn.setText(txt);
                rowBtn.setOnClickListener(v -> {
                    dialog.dismiss();
                    List<TvDataEngine.ShiftFileItem> one = new ArrayList<>();
                    one.add(fi);
                    launchWebVisualizerForFiles(block, one, searchEdit.getText().toString().trim(), fi.filename);
                });
                listBox.addView(rowBtn, new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            }
            if (shown == 0) {
                TextView empty = new TextView(activity);
                empty.setText("Файлов не найдено");
                empty.setPadding(dp(8), dp(16), dp(8), dp(16));
                listBox.addView(empty);
            }
        };

        searchEdit.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void afterTextChanged(Editable s) { rebuildList.run(); }
        });

        dialog.setOnShowListener(d -> {
            rebuildList.run();
            Button pos = dialog.getButton(AlertDialog.BUTTON_POSITIVE);
            if (pos != null) {
                pos.setOnClickListener(v -> {
                    if (block.files.isEmpty()) {
                        showToast("В этой смене нет файлов чертежей");
                        return;
                    }
                    dialog.dismiss();
                    launchWebVisualizerForFiles(block, block.files, searchEdit.getText().toString().trim(), "Смена " + block.folderName);
                });
            }
        });
        dialog.show();
    }

    private void launchWebVisualizerForFiles(
            final TvDataEngine.ShiftBlock block,
            final List<TvDataEngine.ShiftFileItem> files,
            final String query,
            final String title
    ) {
        final AlertDialog prog = new AlertDialog.Builder(activity)
                .setTitle("Загрузка чертежей")
                .setMessage("Чтение файлов раскроя (" + files.size() + ")...")
                .setCancelable(false)
                .create();
        prog.show();
        ioPool.execute(() -> {
            try {
                String payload = engine.buildVisualizerPayloadJson(block, files, query, title, isDarkTheme);
                mainHandler.post(() -> {
                    try { prog.dismiss(); } catch (Exception ignored) {}
                    host.onOpenWebVisualizer(payload);
                });
            } catch (Exception e) {
                mainHandler.post(() -> {
                    try { prog.dismiss(); } catch (Exception ignored) {}
                    Toast.makeText(activity, "Ошибка открытия чертежа: " + e.getMessage(), Toast.LENGTH_LONG).show();
                });
            }
        });
    }

    private void openGlobalSearchDialog(final String initialQuery) {
        LinearLayout root = new LinearLayout(activity);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(20), dp(14), dp(20), dp(14));

        final EditText qEdit = new EditText(activity);
        qEdit.setHint("Введите номер заказа (по всем линиям)...");
        qEdit.setSingleLine(true);
        if (initialQuery != null && !initialQuery.isEmpty()) {
            qEdit.setText(initialQuery);
            qEdit.setSelection(qEdit.getText().length());
        }
        root.addView(qEdit);

        ScrollView sc = new ScrollView(activity);
        final LinearLayout resBox = new LinearLayout(activity);
        resBox.setOrientation(LinearLayout.VERTICAL);
        sc.addView(resBox);
        LinearLayout.LayoutParams scLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(340));
        scLp.topMargin = dp(8);
        root.addView(sc, scLp);

        final AlertDialog dialog = new AlertDialog.Builder(activity)
                .setTitle("Глобальный поиск заказа")
                .setView(root)
                .setNegativeButton("Закрыть", null)
                .create();

        Runnable doSearch = () -> {
            resBox.removeAllViews();
            String q = qEdit.getText().toString().trim().toLowerCase(Locale.ROOT);
            if (q.length() < 2) {
                TextView h = new TextView(activity);
                h.setText("Введите минимум 2 символа номера заказа или профиля");
                h.setPadding(dp(4), dp(12), dp(4), dp(12));
                resBox.addView(h);
                return;
            }
            int found = 0;
            for (int li = 0; li < TvDataEngine.LINE_COUNT; li++) {
                for (final TvDataEngine.ShiftBlock b : engine.blocksByLine.get(li)) {
                    for (final TvDataEngine.ShiftFileItem fi : b.files) {
                        boolean hit = fi.filename.toLowerCase(Locale.ROOT).contains(q);
                        String hitOrd = "";
                        for (String o : fi.orders) {
                            if (o.toLowerCase(Locale.ROOT).contains(q)) {
                                hit = true;
                                hitOrd = o;
                                break;
                            }
                        }
                        if (!hit) continue;
                        found++;
                        Button btn = new Button(activity);
                        btn.setAllCaps(false);
                        btn.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
                        btn.setText(b.lineName + " • " + b.folderName + "\n" + fi.filename
                                + (hitOrd.isEmpty() ? "" : ("  [Заказ: " + hitOrd + "]")));
                        btn.setOnClickListener(v -> {
                            dialog.dismiss();
                            List<TvDataEngine.ShiftFileItem> one = new ArrayList<>();
                            one.add(fi);
                            launchWebVisualizerForFiles(b, one, qEdit.getText().toString().trim(), fi.filename);
                        });
                        resBox.addView(btn, new LinearLayout.LayoutParams(
                                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
                        if (found >= 40) break;
                    }
                    if (found >= 40) break;
                }
                if (found >= 40) break;
            }
            if (found == 0) {
                TextView empty = new TextView(activity);
                empty.setText("Совпадений не найдено");
                empty.setPadding(dp(4), dp(12), dp(4), dp(12));
                resBox.addView(empty);
            }
        };

        qEdit.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void afterTextChanged(Editable s) { doSearch.run(); }
        });
        dialog.setOnShowListener(d -> doSearch.run());
        dialog.show();
    }

    private void openBarcodeGeneratorDialog() {
        LinearLayout root = new LinearLayout(activity);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(20), dp(14), dp(20), dp(14));

        final EditText codeEdit = new EditText(activity);
        codeEdit.setHint("Например: C1/18467/1");
        codeEdit.setText("C1/");
        codeEdit.setSelection(codeEdit.getText().length());
        codeEdit.setSingleLine(true);
        root.addView(codeEdit);

        final ImageView imgView = new ImageView(activity);
        imgView.setBackgroundColor(Color.WHITE);
        imgView.setPadding(dp(14), dp(14), dp(14), dp(14));
        imgView.setScaleType(ImageView.ScaleType.FIT_CENTER);
        LinearLayout.LayoutParams imgLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(160));
        imgLp.topMargin = dp(12);
        root.addView(imgView, imgLp);

        final TextView codeText = new TextView(activity);
        codeText.setGravity(Gravity.CENTER);
        codeText.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        codeText.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f);
        codeText.setPadding(0, dp(8), 0, 0);
        root.addView(codeText);

        Runnable renderBarcode = () -> {
            String val = codeEdit.getText().toString().trim();
            codeText.setText(val);
            if (val.isEmpty()) {
                imgView.setImageBitmap(null);
                return;
            }
            try {
                BitMatrix m = new Code128Writer().encode(val, BarcodeFormat.CODE_128, 760, 180);
                int w = m.getWidth();
                int h = m.getHeight();
                int[] pixels = new int[w * h];
                for (int y = 0; y < h; y++) {
                    int off = y * w;
                    for (int x = 0; x < w; x++) {
                        pixels[off + x] = m.get(x, y) ? Color.BLACK : Color.WHITE;
                    }
                }
                Bitmap bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
                bmp.setPixels(pixels, 0, w, 0, 0, w, h);
                imgView.setImageBitmap(bmp);
            } catch (Exception ignored) {
                imgView.setImageBitmap(null);
            }
        };

        codeEdit.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void afterTextChanged(Editable s) { renderBarcode.run(); }
        });

        AlertDialog dialog = new AlertDialog.Builder(activity)
                .setTitle("Генератор штрих-кода (Code 128)")
                .setView(root)
                .setNegativeButton("Закрыть", null)
                .create();
        dialog.setOnShowListener(d -> renderBarcode.run());
        dialog.show();
    }

    private void openNotificationsDialog() {
        ScrollView sc = new ScrollView(activity);
        LinearLayout box = new LinearLayout(activity);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(18), dp(12), dp(18), dp(12));
        sc.addView(box);

        String raw = prefs.getString(MainActivity.KEY_NOTIF_HISTORY, "[]");
        JSONArray arr;
        try {
            arr = new JSONArray(raw != null ? raw : "[]");
        } catch (Exception e) {
            arr = new JSONArray();
        }
        if (arr.length() == 0) {
            TextView empty = new TextView(activity);
            empty.setText("История уведомлений пока пуста.");
            empty.setPadding(dp(4), dp(12), dp(4), dp(12));
            box.addView(empty);
        } else {
            SimpleDateFormat tf = new SimpleDateFormat("dd.MM HH:mm", Locale.getDefault());
            for (int i = 0; i < arr.length() && i < 40; i++) {
                JSONObject it = arr.optJSONObject(i);
                if (it == null) continue;
                long ts = it.optLong("ts", 0L);
                String tStr = ts > 0 ? tf.format(new Date(ts)) : "";
                TextView row = new TextView(activity);
                row.setText((tStr.isEmpty() ? "" : (tStr + "  •  "))
                        + it.optString("title", "Уведомление")
                        + "\n" + it.optString("body", ""));
                row.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
                row.setPadding(dp(4), dp(8), dp(4), dp(8));
                box.addView(row);
            }
        }

        new AlertDialog.Builder(activity)
                .setTitle("Уведомления")
                .setView(sc)
                .setNeutralButton("Очистить", (d, w) -> {
                    prefs.edit().putString(MainActivity.KEY_NOTIF_HISTORY, "[]").apply();
                    showToast("История уведомлений очищена");
                })
                .setPositiveButton("Закрыть", null)
                .show();
    }

    private void openFeedbackDialog() {
        LinearLayout root = new LinearLayout(activity);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(18), dp(12), dp(18), dp(12));

        final String[] types = {"idea", "bug", "question"};
        final String[] typeLabels = {"💡 Идея / Пожелание", "🐛 Ошибка / Сбой", "💬 Вопрос"};
        final int[] selIdx = {0};

        final Button typeBtn = new Button(activity);
        typeBtn.setAllCaps(false);
        typeBtn.setText("Тип: " + typeLabels[0] + " (нажмите для смены)");
        typeBtn.setOnClickListener(v -> {
            selIdx[0] = (selIdx[0] + 1) % types.length;
            typeBtn.setText("Тип: " + typeLabels[selIdx[0]] + " (нажмите для смены)");
        });
        root.addView(typeBtn);

        final EditText authorEd = new EditText(activity);
        authorEd.setHint("Ваше имя (необязательно)");
        authorEd.setText(prefs.getString("feedback_author_name", ""));
        authorEd.setSingleLine(true);
        root.addView(authorEd);

        final EditText msgEd = new EditText(activity);
        msgEd.setHint("Опишите предложение или проблему...");
        msgEd.setMinLines(3);
        root.addView(msgEd);

        new AlertDialog.Builder(activity)
                .setTitle("Обратная связь")
                .setView(root)
                .setPositiveButton("Отправить", (d, w) -> {
                    String txt = msgEd.getText().toString().trim();
                    if (txt.isEmpty()) {
                        showToast("Введите текст сообщения");
                        return;
                    }
                    String authName = authorEd.getText().toString().trim();
                    prefs.edit().putString("feedback_author_name", authName).apply();
                    showToast("Отправка отзыва...");
                    ioPool.execute(() -> {
                        String err = engine.sendFeedbackBlocking(
                                types[selIdx[0]], authName, txt, host.getFormattedAppVersion());
                        mainHandler.post(() -> showToast(err.isEmpty() ? "✅ Спасибо! Отзыв отправлен." : ("⚠ " + err)));
                    });
                })
                .setNegativeButton("Отмена", null)
                .show();
    }

    private void openSettingsDialog() {
        ScrollView sc = new ScrollView(activity);
        LinearLayout box = new LinearLayout(activity);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(20), dp(14), dp(20), dp(14));
        sc.addView(box);

        // 1. Тема, график, автоскролл, автопереключение
        final CheckBox cbDark = new CheckBox(activity);
        cbDark.setText("Тёмная тема оформления");
        cbDark.setChecked(isDarkTheme);
        box.addView(cbDark);

        final CheckBox cbChart = new CheckBox(activity);
        cbChart.setText("Показать график загрузки линии");
        cbChart.setChecked(engine.settings.showChart);
        box.addView(cbChart);

        final CheckBox cbAutoScroll = new CheckBox(activity);
        cbAutoScroll.setText("Автопрокрутка к актуальной дате смены");
        cbAutoScroll.setChecked(engine.settings.autoScrollTiles);
        box.addView(cbAutoScroll);

        final CheckBox cbAutoSwitch = new CheckBox(activity);
        cbAutoSwitch.setText("Автопереключение линий");
        cbAutoSwitch.setChecked(engine.settings.autoSwitchEnabled);
        box.addView(cbAutoSwitch);

        box.addView(makeLabel("Интервал переключения линий (сек):"));
        final EditText edSwitchSec = makeNumberInput(engine.settings.switchIntervalSec);
        box.addView(edSwitchSec);

        box.addView(makeLabel("Количество показываемых смен (1–200):"));
        final EditText edLimit = makeNumberInput(engine.settings.blockLimit);
        box.addView(edLimit);

        box.addView(makeLabel("Масштаб интерфейса (60–180%):"));
        final EditText edScale = makeNumberInput(engine.settings.scalePercent);
        box.addView(edScale);

        // 2. Названия линий
        final EditText[] edLineNames = new EditText[TvDataEngine.LINE_COUNT];
        for (int i = 0; i < TvDataEngine.LINE_COUNT; i++) {
            box.addView(makeLabel("Название линии " + (i + 1) + ":"));
            edLineNames[i] = new EditText(activity);
            edLineNames[i].setSingleLine(true);
            edLineNames[i].setText(engine.settings.lineNames[i]);
            box.addView(edLineNames[i]);
        }

        // 3. Поворот экрана ТВ (только для Android TV)
        final CheckBox cbPhysDpad;
        if (isTvDevice) {
            box.addView(makeLabel("Поворот экрана Android TV:"));
            LinearLayout rotRow = new LinearLayout(activity);
            rotRow.setOrientation(LinearLayout.HORIZONTAL);
            int curRot = host.getTvRotationDegrees();
            int[] rots = {0, 90, 180, 270};
            for (final int deg : rots) {
                Button rb = new Button(activity);
                rb.setText(deg + "°" + (deg == curRot ? " ✓" : ""));
                rb.setOnClickListener(v -> host.onTvRotationRequested(deg));
                rotRow.addView(rb, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            }
            box.addView(rotRow);

            cbPhysDpad = new CheckBox(activity);
            cbPhysDpad.setText("Поворачивать стрелки пульта вместе с экраном");
            cbPhysDpad.setChecked(host.isTvDpadPhysical());
            box.addView(cbPhysDpad);
        } else {
            cbPhysDpad = null;
        }

        // 4. Подключение, обновления с GitHub и обратная связь
        Button srvBtn = new Button(activity);
        srvBtn.setAllCaps(false);
        srvBtn.setText("📡 Адрес локального сервера (" + ServerDiscovery.displayUrl(engine.getServerBaseUrl()) + ")");
        srvBtn.setOnClickListener(v -> host.onOpenServerDialog());
        box.addView(srvBtn);

        Button updBtn = new Button(activity);
        updBtn.setAllCaps(false);
        updBtn.setText("⬇ Проверить обновления приложения");
        updBtn.setOnClickListener(v -> host.onCheckUpdateManual());
        box.addView(updBtn);

        if (!isTvDevice) {
            Button fbBtn = new Button(activity);
            fbBtn.setAllCaps(false);
            fbBtn.setText("💬 Написать отзыв / Сообщить об ошибке");
            fbBtn.setOnClickListener(v -> openFeedbackDialog());
            box.addView(fbBtn);
        }

        // 5. Скрытые инженерные настройки (открываются 6 нажатиями по версии + ПИН 1502)
        final LinearLayout devBox = new LinearLayout(activity);
        devBox.setOrientation(LinearLayout.VERTICAL);
        devBox.setVisibility(View.GONE);
        devBox.setPadding(dp(10), dp(10), dp(10), dp(10));
        GradientDrawable devBg = new GradientDrawable();
        devBg.setCornerRadius(dp(10));
        devBg.setStroke(dp(1), Color.parseColor("#F59E0B"));
        devBox.setBackground(devBg);

        devBox.addView(makeLabel("🔐 Скрытые настройки — интервал обновления с сервера (мин, по умолч. 10):"));
        final EditText edRefreshMin = makeNumberInput(engine.settings.refreshIntervalMin);
        devBox.addView(edRefreshMin);

        TextView wInfo = new TextView(activity);
        StringBuilder wsb = new StringBuilder("Веса калькулятора (синхронизируются с сервера):\n");
        for (int i = 0; i < TvDataEngine.LINE_COUNT; i++) {
            wsb.append(engine.getLineName(i)).append(": ")
                    .append(String.format(Locale.US, "Р=%.2f  С=%.2f  И=%.2f  З=%.2f",
                            engine.weights[i][0], engine.weights[i][1], engine.weights[i][2], engine.weights[i][3]))
                    .append('\n');
        }
        wInfo.setText(wsb.toString().trim());
        wInfo.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        wInfo.setPadding(0, dp(6), 0, dp(8));
        devBox.addView(wInfo);

        Button clearCacheBtn = new Button(activity);
        clearCacheBtn.setAllCaps(false);
        clearCacheBtn.setText("🗑 Сбросить кэш смен и перечитать");
        clearCacheBtn.setOnClickListener(v -> {
            engine.clearBlocksDiskCache();
            triggerDataRefresh(true);
            showToast("Кэш очищен, идёт загрузка...");
        });
        devBox.addView(clearCacheBtn);

        Button webFallbackBtn = new Button(activity);
        webFallbackBtn.setAllCaps(false);
        webFallbackBtn.setText("🌐 Переключиться на старый WebView-режим");
        webFallbackBtn.setOnClickListener(v -> host.onSwitchToWebViewMode());
        devBox.addView(webFallbackBtn);

        box.addView(devBox);

        TextView verView = new TextView(activity);
        verView.setText("Версия приложения: " + host.getFormattedAppVersion()
                + (isTvDevice ? "  (нативный ТВ-экран)" : "  (нативный мобильный экран)"));
        verView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
        verView.setPadding(dp(4), dp(14), dp(4), dp(6));
        verView.setClickable(true);
        verView.setFocusable(true);
        verView.setOnClickListener(v -> {
            if (devBox.getVisibility() == View.VISIBLE) return;
            long now = System.currentTimeMillis();
            if (now - lastDevTapMs > 2500L) devVersionTapCount = 0;
            lastDevTapMs = now;
            devVersionTapCount++;
            if (devVersionTapCount >= 6) {
                devVersionTapCount = 0;
                promptDevPin(() -> devBox.setVisibility(View.VISIBLE));
            } else if (devVersionTapCount >= 3) {
                showToast("Скрытые настройки: ещё " + (6 - devVersionTapCount));
            }
        });
        box.addView(verView);

        new AlertDialog.Builder(activity)
                .setTitle(isTvDevice ? "Настройки Android TV" : "Настройки")
                .setView(sc)
                .setPositiveButton("Сохранить", (d, w) -> {
                    boolean newDark = cbDark.isChecked();
                    engine.settings.showChart = cbChart.isChecked();
                    engine.settings.autoScrollTiles = cbAutoScroll.isChecked();
                    engine.settings.autoSwitchEnabled = cbAutoSwitch.isChecked();
                    engine.settings.switchIntervalSec = parseIntOr(edSwitchSec.getText().toString(), 30, 5, 3600);
                    engine.settings.blockLimit = parseIntOr(edLimit.getText().toString(), 20, 1, 200);
                    engine.settings.scalePercent = parseIntOr(edScale.getText().toString(), 100, 60, 180);
                    if (devBox.getVisibility() == View.VISIBLE) {
                        engine.settings.refreshIntervalMin = parseIntOr(edRefreshMin.getText().toString(), 10, 1, 1440);
                    }
                    for (int i = 0; i < TvDataEngine.LINE_COUNT; i++) {
                        engine.settings.lineNames[i] = edLineNames[i].getText().toString().trim();
                    }
                    engine.saveSettings();
                    if (cbPhysDpad != null) {
                        host.setTvDpadPhysical(cbPhysDpad.isChecked());
                    }

                    switchCountdownSec = engine.settings.switchIntervalSec;
                    refreshCountdownSec = engine.settings.refreshIntervalMin * 60;

                    if (newDark != isDarkTheme) {
                        isDarkTheme = newDark;
                        host.onThemeChanged(isDarkTheme);
                    }
                    applyThemeVisuals();
                    renderLineTabs();
                    renderActiveLineContent(true);
                    showToast("Настройки сохранены");
                })
                .setNegativeButton("Отмена", null)
                .show();
    }

    private void promptDevPin(final Runnable onUnlocked) {
        final EditText pin = new EditText(activity);
        pin.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_VARIATION_PASSWORD);
        pin.setHint("Введите ПИН");
        new AlertDialog.Builder(activity)
                .setTitle("Скрытые настройки")
                .setView(pin)
                .setPositiveButton("Открыть", (d, w) -> {
                    if (DEV_PIN.equals(pin.getText().toString().trim())) {
                        onUnlocked.run();
                        showToast("🔐 Скрытые настройки открыты");
                    } else {
                        showToast("Неверный пароль");
                    }
                })
                .setNegativeButton("Отмена", null)
                .show();
    }

    // ==================== НАВИГАЦИЯ ПУЛЬТОМ ANDROID TV (D-PAD) ====================

    public boolean isAuthOverlayVisible() {
        return authOverlay != null && authOverlay.getVisibility() == View.VISIBLE;
    }

    public boolean handleRemoteAction(String action) {
        if (action == null) return false;

        // 1. Полноэкранное оповещение ТВ
        if (isBroadcastFullscreenVisible()) {
            if ("right".equals(action) || "next_line".equals(action)) { stepBroadcastSlide(1); return true; }
            if ("left".equals(action) || "prev_line".equals(action)) { stepBroadcastSlide(-1); return true; }
            if ("ok".equals(action)) { toggleBroadcastVideoMute(); return true; }
            if ("menu".equals(action)) { dismissFullscreenBroadcast(); return true; }
            return true;
        }

        // 2. Оверлей авторизации — отдаём стандартному фокусу Android (чтобы EditText и кнопки работали естественно)
        if (authOverlay != null && authOverlay.getVisibility() == View.VISIBLE) {
            return false;
        }

        showRemoteHintTemporarily();

        if ("menu".equals(action)) {
            openSettingsDialog();
            return true;
        }
        if ("prev_line".equals(action)) {
            switchLineByOffset(-1, true);
            return true;
        }
        if ("next_line".equals(action)) {
            switchLineByOffset(1, true);
            return true;
        }

        List<View> focusables = collectMainFocusables();
        if (focusables.isEmpty()) return true;
        if (focusedView == null || !focusables.contains(focusedView)) {
            setFocusTarget(pickDefaultFocus(focusables), true);
            return true;
        }

        if ("ok".equals(action)) {
            focusedView.performClick();
            return true;
        }

        if ("up".equals(action) || "down".equals(action) || "left".equals(action) || "right".equals(action)) {
            View next = findNextSpatial(focusedView, focusables, action);
            if (next != null) {
                setFocusTarget(next, true);
            } else if ((focusedView instanceof TvWindowTileView) && ("left".equals(action) || "right".equals(action))) {
                // За краем строки плиток — плавно перелистываем линию!
                switchLineByOffset("right".equals(action) ? 1 : -1, true);
            } else if (focusedView == brandLogoView && "right".equals(action)) {
                switchLineByOffset(1, true);
            } else if ("down".equals(action)) {
                mainScrollView.smoothScrollBy(0, Math.max(dp(180), mainScrollView.getHeight() / 2));
            } else if ("up".equals(action)) {
                mainScrollView.smoothScrollBy(0, -Math.max(dp(180), mainScrollView.getHeight() / 2));
            }
            return true;
        }
        return false;
    }

    public boolean handleBackPress() {
        if (isBroadcastFullscreenVisible()) {
            dismissFullscreenBroadcast();
            return true;
        }
        return false;
    }

    private List<View> collectMainFocusables() {
        List<View> list = new ArrayList<>();
        if (btnSettings != null) list.add(btnSettings);
        if (btnSearch != null) list.add(btnSearch);
        if (btnBarcode != null) list.add(btnBarcode);
        if (brandLogoView != null) list.add(brandLogoView);
        if (btnTheme != null) list.add(btnTheme);
        if (btnRefresh != null) list.add(btnRefresh);
        if (updateBannerBox != null && updateBannerBox.getVisibility() == View.VISIBLE && updateInstallBtn != null) {
            list.add(updateInstallBtn);
        }
        list.addAll(lineTabButtons);
        list.addAll(visibleTileViews);
        return list;
    }

    private View pickDefaultFocus(List<View> items) {
        if (!visibleTileViews.isEmpty()) {
            return visibleTileViews.get(visibleTileViews.size() - 1);
        }
        return items.isEmpty() ? null : items.get(0);
    }

    private void ensureValidFocus(boolean scroll) {
        List<View> items = collectMainFocusables();
        if (items.isEmpty()) {
            focusedView = null;
            return;
        }
        if (focusedView == null || !items.contains(focusedView)) {
            setFocusTarget(pickDefaultFocus(items), scroll);
        } else {
            refreshFocusVisuals();
        }
    }

    private void setFocusTarget(View target, boolean scroll) {
        focusedView = target;
        if (isTvDevice) {
            focusIdleHidden = false;
        }
        refreshFocusVisuals();
        if (scroll && target != null) {
            smoothScrollToView(target);
        }
    }

    private void refreshFocusVisuals() {
        styleHeaderButtons();
        styleLineTabs();
        if (brandLogoView != null) {
            brandLogoView.setFocusedVisual(!focusIdleHidden && focusedView == brandLogoView);
        }
        for (TvWindowTileView tile : visibleTileViews) {
            tile.setTvFocused(!focusIdleHidden && focusedView == tile, true);
        }
    }

    private View findNextSpatial(View current, List<View> items, String dir) {
        int[] curLoc = new int[2];
        current.getLocationOnScreen(curLoc);
        float cL = curLoc[0], cT = curLoc[1], cR = cL + current.getWidth(), cB = cT + current.getHeight();
        float cx = (cL + cR) * 0.5f, cy = (cT + cB) * 0.5f;

        View best = null;
        float bestScore = Float.MAX_VALUE;
        int[] loc = new int[2];

        for (View cand : items) {
            if (cand == current || cand.getVisibility() != View.VISIBLE) continue;
            cand.getLocationOnScreen(loc);
            float l = loc[0], t = loc[1], r = l + cand.getWidth(), b = t + cand.getHeight();
            if (cand.getWidth() <= 2 || cand.getHeight() <= 2) continue;
            float tx = (l + r) * 0.5f, ty = (t + b) * 0.5f;
            float dx = tx - cx, dy = ty - cy;

            float primary, secondary;
            boolean overlap;
            if ("up".equals(dir)) {
                if (dy >= -4f) continue;
                primary = -dy;
                secondary = Math.abs(dx);
                overlap = (r > cL + 4f && l < cR - 4f);
            } else if ("down".equals(dir)) {
                if (dy <= 4f) continue;
                primary = dy;
                secondary = Math.abs(dx);
                overlap = (r > cL + 4f && l < cR - 4f);
            } else if ("left".equals(dir)) {
                if (dx >= -4f) continue;
                primary = -dx;
                secondary = Math.abs(dy);
                overlap = (b > cT + 4f && t < cB - 4f);
            } else {
                if (dx <= 4f) continue;
                primary = dx;
                secondary = Math.abs(dy);
                overlap = (b > cT + 4f && t < cB - 4f);
            }

            if (("left".equals(dir) || "right".equals(dir)) && !overlap && secondary > Math.max(current.getHeight(), cand.getHeight()) * 0.9f) {
                continue;
            }
            float score = primary + secondary * (overlap ? 0.35f : 2.6f);
            if (score < bestScore) {
                bestScore = score;
                best = cand;
            }
        }
        return best;
    }

    private void showRemoteHintTemporarily() {
        if (!isTvDevice) return;
        focusIdleHidden = false;
        refreshFocusVisuals();
        if (remoteHintPill != null) {
            remoteHintPill.animate().alpha(1f).setDuration(180L).start();
        }
        mainHandler.removeCallbacks(hideFocusIdleRunnable);
        mainHandler.postDelayed(hideFocusIdleRunnable, TV_FOCUS_IDLE_MS);
    }

    private void showToast(String msg) {
        if (toastPill == null || msg == null) return;
        mainHandler.post(() -> {
            toastPill.setText(msg);
            toastPill.animate().alpha(1f).setDuration(180L).start();
            mainHandler.removeCallbacks(hideToastRunnable);
            mainHandler.postDelayed(hideToastRunnable, 2400L);
        });
    }

    // ==================== ВСПОМОГАТЕЛЬНЫЕ UI-ХЕЛПЕРЫ ====================

    private int dp(int v) {
        return Math.round(v * density);
    }

    private TextView createPillButton(String text, int bgColor, Runnable onClick) {
        TextView btn = new TextView(activity);
        btn.setText(text);
        btn.setTextColor(Color.WHITE);
        btn.setTypeface(Typeface.DEFAULT_BOLD);
        btn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f);
        btn.setGravity(Gravity.CENTER);
        btn.setPadding(dp(18), dp(10), dp(18), dp(10));
        btn.setClickable(true);
        btn.setFocusable(true);
        GradientDrawable gd = new GradientDrawable();
        gd.setCornerRadius(dp(10));
        gd.setColor(bgColor);
        btn.setBackground(gd);
        btn.setOnClickListener(v -> onClick.run());
        return btn;
    }

    private EditText createStyledEditText(String hint, String initial) {
        EditText e = new EditText(activity);
        e.setHint(hint);
        e.setHintTextColor(Color.parseColor("#94A3B8"));
        e.setTextColor(Color.WHITE);
        e.setText(initial != null ? initial : "");
        e.setSingleLine(true);
        e.setPadding(dp(12), dp(10), dp(12), dp(10));
        GradientDrawable gd = new GradientDrawable();
        gd.setCornerRadius(dp(8));
        gd.setColor(Color.parseColor("#0F172A"));
        gd.setStroke(dp(1), Color.parseColor("#475569"));
        e.setBackground(gd);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(8);
        e.setLayoutParams(lp);
        return e;
    }

    private TextView makeLabel(String text) {
        TextView tv = new TextView(activity);
        tv.setText(text);
        tv.setTypeface(Typeface.DEFAULT_BOLD);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
        tv.setPadding(0, dp(8), 0, dp(2));
        return tv;
    }

    private EditText makeNumberInput(int val) {
        EditText e = new EditText(activity);
        e.setInputType(InputType.TYPE_CLASS_NUMBER);
        e.setSingleLine(true);
        e.setText(String.valueOf(val));
        return e;
    }

    private static int parseIntOr(String raw, int def, int min, int max) {
        try {
            int v = Integer.parseInt(raw.trim());
            return Math.max(min, Math.min(max, v));
        } catch (Exception e) {
            return def;
        }
    }

    private static Bitmap decodeSampledBitmap(File file, int reqW, int reqH) {
        if (file == null || !file.isFile()) return null;
        try {
            BitmapFactory.Options opts = new BitmapFactory.Options();
            opts.inJustDecodeBounds = true;
            BitmapFactory.decodeFile(file.getAbsolutePath(), opts);
            int sample = 1;
            while ((opts.outWidth / sample) > reqW || (opts.outHeight / sample) > reqH) {
                sample *= 2;
            }
            opts.inJustDecodeBounds = false;
            opts.inSampleSize = sample;
            return BitmapFactory.decodeFile(file.getAbsolutePath(), opts);
        } catch (Exception e) {
            return null;
        }
    }
}
