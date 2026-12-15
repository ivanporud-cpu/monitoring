package com.production.monitoring;

import android.animation.ObjectAnimator;
import android.animation.ValueAnimator;
import android.app.Activity;
import android.app.AlertDialog;
import android.app.Dialog;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.media.MediaPlayer;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.InputType;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.util.TypedValue;
import android.view.GestureDetector;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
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
import android.widget.Switch;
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
        void onPollAdminUpdateCommand();
        void onInstallPendingUpdate();
        String getFormattedAppVersion();
        void onOpenServerDialog();
        void onScanServerInNetwork();
        void onSwitchToWebViewMode();
        void onStartBarcodeScan(String target);
    }

    private static final long TV_FOCUS_IDLE_MS = 5000L;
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

    // Подсказка пульта, pull-to-refresh и всплывающий тост
    private TextView toastPill;
    private TextView remoteHintPill;
    private TextView pullRefreshPill;
    private TextView videoSoundBadge;
    private float pullStartY = -1f;
    private boolean pullTracking = false;
    private boolean pullThresholdReached = false;
    private float swipeDownX = 0f;
    private float swipeDownY = 0f;
    private long swipeDownMs = 0L;
    private int swipeAxis = 0; // 0=не определён, 1=горизонтальный свайп линий, 2=вертикальный скролл

    // Кнопки шапки (для D-pad навигации и обновления темы)
    private TextView btnSettings;
    private TextView btnSearch;
    private TextView btnBarcode;
    private TextView btnTheme;
    private TextView btnRefresh;
    private TextView btnNotifications;
    private TextView btnScanCam;
    private TvDataEngine.ShiftBlock pendingScanDateBlock;
    private TextView activeSettingsServerInfoTv;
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
    private boolean bcUserExpandedFullscreen = false;
    private int bcPendingSeekMs = 0;
    private int bcSlideGen = 0;
    private final List<PreparedSlide> bcSlides = new ArrayList<>();
    private int bcSlideIndex = 0;
    private VideoView activeVideoView = null;
    private MediaPlayer activeMediaPlayer = null;
    private boolean videoMuted = false;
    private final Runnable nextSlideRunnable = () -> stepBroadcastSlide(1);
    private GestureDetector bcBannerTapDetector;
    private GestureDetector bcVideoTapDetector;
    private View.OnTouchListener bcBannerTouchListener;
    private View.OnTouchListener bcVideoTouchListener;

    private int lastGridColumns = 0;
    private int lastRootWidthPx = 0;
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
        this.videoMuted = !this.isTvDevice;
        this.isDarkTheme = "dark".equals(prefs.getString("app_theme", "light"));
        this.switchCountdownSec = engine.settings.switchIntervalSec;
        this.refreshCountdownSec = engine.settings.refreshIntervalMin * 60;

        this.bcBannerTapDetector = new GestureDetector(activity, new GestureDetector.SimpleOnGestureListener() {
            @Override
            public boolean onDown(MotionEvent e) {
                return true;
            }

            @Override
            public boolean onDoubleTap(MotionEvent e) {
                toggleBroadcastFullscreenByUser();
                return true;
            }
        });
        this.bcVideoTapDetector = new GestureDetector(activity, new GestureDetector.SimpleOnGestureListener() {
            @Override
            public boolean onDown(MotionEvent e) {
                return true;
            }

            @Override
            public boolean onSingleTapConfirmed(MotionEvent e) {
                toggleBroadcastVideoMute();
                return true;
            }

            @Override
            public boolean onDoubleTap(MotionEvent e) {
                toggleBroadcastFullscreenByUser();
                return true;
            }
        });
        this.bcBannerTouchListener = (v, event) -> bcBannerTapDetector.onTouchEvent(event);
        this.bcVideoTouchListener = (v, event) -> bcVideoTapDetector.onTouchEvent(event);
    }

    public View buildRootView() {
        rootView = new FrameLayout(activity) {
            @Override
            public boolean onInterceptTouchEvent(MotionEvent ev) {
                if (!isTvDevice
                        && !isLineAnimating
                        && !isBroadcastFullscreenVisible()
                        && (authOverlay == null || authOverlay.getVisibility() != View.VISIBLE)
                        && engine.getConfiguredLineIndexes().size() > 1) {
                    int act = ev.getActionMasked();
                    if (act == MotionEvent.ACTION_DOWN) {
                        swipeDownX = ev.getRawX();
                        swipeDownY = ev.getRawY();
                        swipeDownMs = System.currentTimeMillis();
                        swipeAxis = 0;
                    } else if (act == MotionEvent.ACTION_MOVE) {
                        float dx = ev.getRawX() - swipeDownX;
                        float dy = ev.getRawY() - swipeDownY;
                        if (swipeAxis == 0) {
                            if (Math.abs(dx) > dp(16) && Math.abs(dx) > Math.abs(dy) * 1.25f) {
                                swipeAxis = 1;
                                pullTracking = false;
                                pullThresholdReached = false;
                                if (pullRefreshPill != null && pullRefreshPill.getAlpha() > 0f) {
                                    pullRefreshPill.setAlpha(0f);
                                    pullRefreshPill.setTranslationY(-dp(56));
                                }
                                if (lineStageContent != null) {
                                    lineStageContent.animate().cancel();
                                    lineStageContent.setLayerType(View.LAYER_TYPE_HARDWARE, null);
                                }
                                return true;
                            } else if (Math.abs(dy) > dp(16)) {
                                swipeAxis = 2;
                            }
                        } else if (swipeAxis == 1) {
                            return true;
                        }
                    } else if (act == MotionEvent.ACTION_UP || act == MotionEvent.ACTION_CANCEL) {
                        swipeAxis = 0;
                    }
                }
                return super.onInterceptTouchEvent(ev);
            }

            @Override
            public boolean onTouchEvent(MotionEvent ev) {
                if (!isTvDevice && swipeAxis == 1) {
                    int act = ev.getActionMasked();
                    float dx = ev.getRawX() - swipeDownX;
                    float stageW = Math.max(dp(300), lineStageContainer != null ? lineStageContainer.getWidth() : dp(360));
                    if (act == MotionEvent.ACTION_MOVE) {
                        if (lineStageContent != null) {
                            float maxDrag = stageW * 0.42f;
                            float clamped = Math.max(-maxDrag, Math.min(maxDrag, dx * 0.60f));
                            lineStageContent.setTranslationX(clamped);
                            lineStageContent.setAlpha(Math.max(0.50f, 1f - (Math.abs(clamped) / stageW) * 0.95f));
                        }
                        return true;
                    } else if (act == MotionEvent.ACTION_UP || act == MotionEvent.ACTION_CANCEL) {
                        long dt = Math.max(1L, System.currentTimeMillis() - swipeDownMs);
                        float vx = Math.abs(dx) / (float) dt;
                        swipeAxis = 0;
                        if (act == MotionEvent.ACTION_UP
                                && (Math.abs(dx) >= dp(46) || (Math.abs(dx) >= dp(24) && vx > 0.28f))) {
                            // Не сбрасываем translationX в 0 — плавно продолжаем движение с текущей позиции пальца
                            switchLineByOffset(dx < 0 ? 1 : -1, true);
                        } else if (lineStageContent != null) {
                            lineStageContent.animate()
                                    .translationX(0f)
                                    .alpha(1f)
                                    .setDuration(160L)
                                    .setInterpolator(new DecelerateInterpolator(1.5f))
                                    .withEndAction(() -> lineStageContent.setLayerType(View.LAYER_TYPE_NONE, null))
                                    .start();
                        }
                        return true;
                    }
                }
                return super.onTouchEvent(ev);
            }
        };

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

        if (!isTvDevice) {
            setupMobilePullToRefresh();
        }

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
            int curW = r - l;
            int newCols = computeGridColumns(curW);
            if (newCols != lastGridColumns && curW > 0) {
                lastGridColumns = newCols;
                renderActiveLineContent(false);
            }
            if (!isTvDevice && curW > 0 && curW != lastRootWidthPx) {
                lastRootWidthPx = curW;
                rootView.post(this::renderLineTabs);
            }
        });

        if (engine.settings.autoThemeByTime) {
            engine.updateTimeOfDayAndSeason();
            boolean shouldDark = "night".equals(engine.weather.timeOfDay);
            if (shouldDark != isDarkTheme) {
                isDarkTheme = shouldDark;
                host.onThemeChanged(isDarkTheme);
            }
        }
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
            postToUi(() -> {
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
        if (brandLogoView != null && !isBroadcastFullscreenVisible()) {
            brandLogoView.setAnimationActive(true);
        }
        resumeBroadcastPlaybackIfNeeded();
        if (isTvDevice) {
            showRemoteHintTemporarily();
        }
        ioPool.execute(() -> {
            boolean changed = engine.fetchUiConfigBlocking();
            boolean accessOk = engine.verifyAccessBlocking();
            postToUi(() -> {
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
        pauseBroadcastPlayback();
    }

    private boolean isActivityInvalid() {
        return activity == null || activity.isFinishing() || activity.isDestroyed();
    }

    private void postToUi(final Runnable task) {
        if (task == null || isActivityInvalid()) return;
        mainHandler.post(() -> {
            if (isActivityInvalid()) return;
            task.run();
        });
    }

    public void onDestroy() {
        isPaused = true;
        mainHandler.removeCallbacksAndMessages(null);
        stopGlassReflectAnimator();
        stopBroadcastPlayback();
        try { ioPool.shutdownNow(); } catch (Exception ignored) {}
    }

    private String formatServerStatusLabel() {
        String url = ServerDiscovery.displayUrl(engine.getServerBaseUrl());
        return "Локальный сервер: " + (url.isEmpty() ? "не настроен" : url);
    }

    public void onServerUrlChanged() {
        postToUi(() -> {
            if (activeSettingsServerInfoTv != null) {
                activeSettingsServerInfoTv.setText(formatServerStatusLabel());
            }
        });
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
        postToUi(() -> {
            if (updateBannerBox == null) return;
            updateBannerTitle.setText("🆕 Доступно обновление " + (versionTag != null ? versionTag : ""));
            updateBannerNotes.setText(changelog != null ? changelog : "Улучшена стабильность и исправлены ошибки");
            updateBannerBox.setVisibility(View.VISIBLE);
        });
    }

    public void onOpenLineFromNotification(final int lineIdx) {
        postToUi(() -> {
            if (lineIdx >= 0 && engine.getConfiguredLineIndexes().contains(lineIdx) && lineIdx != activeLineIndex) {
                switchLineAnimated(lineIdx, lineIdx > activeLineIndex ? 1 : -1, false);
            }
        });
    }

    public void onBarcodeScanned(final String target, final String code) {
        final String clean = code != null ? code.trim() : "";
        if (clean.isEmpty()) return;
        postToUi(() -> {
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
            btnSearch = null;
            btnBarcode = null;
            headerActionLeft.addView(btnSettings);
            headerWrap.addView(headerActionLeft, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.START | Gravity.CENTER_VERTICAL));
        } else {
            btnSettings = createHeaderActionButton("⚙", () -> openSettingsDialog());
            btnNotifications = createHeaderActionButton("🔔", () -> openNotificationsDialog());
            headerActionLeft.addView(btnSettings);
            FrameLayout.LayoutParams leftMobLp = new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.START | Gravity.TOP);
            leftMobLp.topMargin = dp(4);
            headerWrap.addView(headerActionLeft, leftMobLp);

            FrameLayout.LayoutParams notifLp = new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.END | Gravity.TOP);
            notifLp.topMargin = dp(4);
            headerWrap.addView(btnNotifications, notifLp);
        }

        brandLogoView = new TvBrandLogoView(activity);
        if (Build.VERSION.SDK_INT >= 26) {
            brandLogoView.setDefaultFocusHighlightEnabled(false);
        }
        int logoSize = dp(isTvDevice ? 116 : 186);
        brandLogoView.setOnClickListener(v -> {
            brandLogoView.triggerTapAnimation();
            StringBuilder wStr = new StringBuilder("Саратов: ");
            if (engine.weather.tempC != null) {
                wStr.append(engine.weather.tempC > 0 ? "+" : "").append(engine.weather.tempC).append("°C, ");
            }
            wStr.append(engine.weather.conditionRu);
            TvDataEngine.DailyWeather tom = engine.getWeatherForDateMs(System.currentTimeMillis() + 86_400_000L);
            if (tom != null && tom.tempMaxC != null) {
                wStr.append(" | Завтра: ");
                if (tom.tempMinC != null) {
                    wStr.append(tom.tempMinC > 0 ? "+" : "").append(tom.tempMinC).append("°..");
                }
                wStr.append(tom.tempMaxC > 0 ? "+" : "").append(tom.tempMaxC).append("°C, ").append(tom.conditionRu);
            }
            showToast(wStr.toString());
            triggerDataRefresh(true);
        });
        headerWrap.addView(brandLogoView, new FrameLayout.LayoutParams(logoSize, logoSize, Gravity.CENTER));

        // Кнопки переключения темы и обновления убраны с главного экрана:
        // тема переключается автоматически по времени суток (утро/день/вечер — светлая, ночь — тёмная),
        // а обновление выполняется потягиванием вниз (Pull-to-Refresh) или нажатием на логотип.
        headerActionRight = null;
        btnTheme = null;
        btnRefresh = null;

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

            quickRow.addView(btnScanCam);
            quickRow.addView(btnSearch);
            quickRow.addView(btnBarcode);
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
        if (Build.VERSION.SDK_INT >= 26) tv.setDefaultFocusHighlightEnabled(false);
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
        inlineBroadcastBox.setGravity(Gravity.CENTER_HORIZONTAL);
        inlineBroadcastBox.setPadding(dp(16), dp(12), dp(16), dp(12));
        inlineBroadcastBox.setVisibility(View.GONE);
        inlineBroadcastBox.setOnTouchListener(bcBannerTouchListener);

        inlineBroadcastText = new TextView(activity);
        inlineBroadcastText.setTypeface(Typeface.DEFAULT_BOLD);
        inlineBroadcastText.setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f);
        inlineBroadcastText.setGravity(Gravity.CENTER);
        inlineBroadcastText.setTextAlignment(View.TEXT_ALIGNMENT_CENTER);
        inlineBroadcastText.setOnTouchListener(bcBannerTouchListener);
        inlineBroadcastBox.addView(inlineBroadcastText, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        inlineBroadcastMediaHost = new FrameLayout(activity);
        inlineBroadcastMediaHost.setVisibility(View.GONE);
        inlineBroadcastMediaHost.setOnTouchListener(bcBannerTouchListener);
        LinearLayout.LayoutParams mLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(isTvDevice ? 360 : 210));
        mLp.gravity = Gravity.CENTER_HORIZONTAL;
        mLp.topMargin = dp(10);
        inlineBroadcastBox.addView(inlineBroadcastMediaHost, mLp);

        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.gravity = Gravity.CENTER_HORIZONTAL;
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
            lineTabsRow.setGravity(Gravity.CENTER);
            LinearLayout.LayoutParams tLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            tLp.bottomMargin = dp(6);
            mainColumn.addView(lineTabsRow, tLp);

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
        tvBroadcastOverlay.setOnTouchListener(bcBannerTouchListener);

        LinearLayout col = new LinearLayout(activity);
        col.setOrientation(LinearLayout.VERTICAL);

        tvBroadcastStage = new FrameLayout(activity);
        tvBroadcastStage.setBackgroundColor(Color.BLACK);
        tvBroadcastStage.setOnTouchListener(bcBannerTouchListener);
        col.addView(tvBroadcastStage, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        tvBroadcastCaptionBar = new LinearLayout(activity);
        tvBroadcastCaptionBar.setOrientation(LinearLayout.HORIZONTAL);
        tvBroadcastCaptionBar.setPadding(dp(24), dp(14), dp(24), dp(14));
        tvBroadcastCaptionBar.setBackgroundColor(Color.argb(238, 2, 6, 23));
        tvBroadcastCaptionBar.setVisibility(View.GONE);
        tvBroadcastCaptionBar.setOnTouchListener(bcBannerTouchListener);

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
        title.setText(isTvDevice
                ? "Авторизация телевизора МСК-Технологии"
                : "Авторизация сотрудника МСК-Технологии");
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

        authLastNameEdit = createStyledEditText(
                isTvDevice ? "Фамилия (напр. Цех / Иванов)" : "Фамилия (напр. Иванов)",
                engine.auth.lastName);
        authFirstNameEdit = createStyledEditText(
                isTvDevice ? "Имя (напр. ТВ-1 / Иван)" : "Имя (напр. Иван)",
                engine.auth.firstName);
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
                postToUi(() -> {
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
            postToUi(() -> {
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
        TextView[] btns = {btnSettings, btnSearch, btnBarcode, btnNotifications, btnScanCam};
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
        if (engine.settings.autoThemeByTime) {
            boolean shouldBeDark = "night".equals(engine.weather.timeOfDay);
            if (shouldBeDark != isDarkTheme) {
                isDarkTheme = shouldBeDark;
                host.onThemeChanged(isDarkTheme);
                applyThemeVisuals();
                renderLineTabs();
                renderActiveLineContent(false);
                return;
            }
        }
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
            applyTileWeatherForBlock(tile, tile.getBoundBlock());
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
        int n = cfg.size();

        if (isTvDevice) {
            for (final int idx : cfg) {
                TextView tab = new TextView(activity);
                tab.setText(engine.getLineName(idx));
                tab.setTag(idx);
                tab.setTypeface(Typeface.DEFAULT_BOLD);
                tab.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f);
                tab.setPadding(dp(18), dp(9), dp(18), dp(9));
                tab.setClickable(true);
                tab.setFocusable(true);
                if (Build.VERSION.SDK_INT >= 26) tab.setDefaultFocusHighlightEnabled(false);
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
            return;
        }

        // Мобильный режим: компактный 1 ряд с динамической шириной и размером шрифта под длину названия каждой линии
        int screenW = (rootView != null && rootView.getWidth() > 0)
                ? rootView.getWidth()
                : activity.getResources().getDisplayMetrics().widthPixels;
        int availRowW = Math.max(dp(240), screenW - dp(24));
        int gapPx = dp(n >= 3 ? 5 : 8);
        int hPad = dp(n >= 3 ? 6 : 12);
        int vPad = dp(7);

        String[] labels = new String[n];
        float[] textWidths = new float[n];
        float baseSp = (n <= 1 || availRowW >= dp(540)) ? 13.0f : 12.2f;
        Paint mp = new Paint(Paint.ANTI_ALIAS_FLAG);
        mp.setTypeface(Typeface.DEFAULT_BOLD);
        mp.setTextSize(TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_SP, baseSp, activity.getResources().getDisplayMetrics()));
        float sumTextW = 0f;
        for (int i = 0; i < n; i++) {
            labels[i] = engine.getLineName(cfg.get(i));
            textWidths[i] = Math.max(dp(22), mp.measureText(labels[i]));
            sumTextW += textWidths[i];
        }

        float totalGapW = Math.max(0, n - 1) * (float) gapPx;
        float maxTextBudget = Math.max(dp(80), availRowW - totalGapW - n * (hPad * 2f) - dp(4));
        float targetSp = baseSp;
        if (sumTextW > maxTextBudget) {
            targetSp = Math.max(8.5f, baseSp * (maxTextBudget / sumTextW));
            mp.setTextSize(TypedValue.applyDimension(
                    TypedValue.COMPLEX_UNIT_SP, targetSp, activity.getResources().getDisplayMetrics()));
            sumTextW = 0f;
            for (int i = 0; i < n; i++) {
                textWidths[i] = Math.max(dp(18), mp.measureText(labels[i]));
                sumTextW += textWidths[i];
            }
        }

        boolean fillFullRow = (n >= 2) && (availRowW < dp(560) || (sumTextW + n * (hPad * 2f) + totalGapW) > availRowW * 0.85f);
        float totalWeights = 0f;
        float[] weights = new float[n];
        for (int i = 0; i < n; i++) {
            weights[i] = Math.max(dp(38), textWidths[i] + hPad * 2f);
            totalWeights += weights[i];
        }

        for (int i = 0; i < n; i++) {
            final int idx = cfg.get(i);
            TextView tab = new TextView(activity);
            tab.setText(labels[i]);
            tab.setTag(idx);
            tab.setTypeface(Typeface.DEFAULT_BOLD);
            tab.setGravity(Gravity.CENTER);
            tab.setSingleLine(true);
            tab.setMaxLines(1);
            tab.setEllipsize(TextUtils.TruncateAt.END);
            if (Build.VERSION.SDK_INT >= 26) tab.setDefaultFocusHighlightEnabled(false);

            float btnSp = targetSp;
            if (fillFullRow && totalWeights > 0f) {
                float slotTextMax = Math.max(dp(20), (availRowW - totalGapW) * (weights[i] / totalWeights) - hPad * 2f);
                if (textWidths[i] > slotTextMax) {
                    btnSp = Math.max(8.0f, targetSp * (slotTextMax / textWidths[i]));
                }
            }
            tab.setTextSize(TypedValue.COMPLEX_UNIT_SP, btnSp);
            tab.setPadding(hPad, vPad, hPad, vPad);
            tab.setClickable(true);
            tab.setFocusable(true);
            tab.setOnClickListener(v -> {
                if (idx != activeLineIndex) {
                    int dir = idx > activeLineIndex ? 1 : -1;
                    switchLineAnimated(idx, dir, false);
                }
            });

            LinearLayout.LayoutParams lp = fillFullRow
                    ? new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, weights[i])
                    : new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.rightMargin = (i < n - 1) ? gapPx : 0;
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
            gd.setCornerRadius(dp(isTvDevice ? 20 : 15));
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
            if (Build.VERSION.SDK_INT >= 26) tile.setDefaultFocusHighlightEnabled(false);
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
            applyTileWeatherForBlock(tile, b);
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
        if (engine.settings.autoSwitchEnabled && engine.getConfiguredLineIndexes().size() > 1) {
            sb.append("Смена линии: ").append(switchCountdownSec).append("с");
        }
        if (sb.length() == 0) {
            statusBarView.setText("");
            statusBarView.setVisibility(View.GONE);
        } else {
            statusBarView.setText(sb.toString());
            statusBarView.setVisibility(View.VISIBLE);
        }
    }

    // ==================== ПЛАВНОЕ 60 FPS ПЕРЕЛИСТЫВАНИЕ ЛИНИЙ И БЛИКИ СТЕКЛА ====================

    private void startGlassReflectAnimator() {
        if (glassReflectAnimator != null && glassReflectAnimator.isRunning()) return;
        lastGlassTickMs = System.currentTimeMillis();
        glassReflectAnimator = ValueAnimator.ofFloat(0f, 1f);
        glassReflectAnimator.setDuration(130000L);
        glassReflectAnimator.setRepeatCount(ValueAnimator.INFINITE);
        glassReflectAnimator.setInterpolator(new LinearInterpolator());
        glassReflectAnimator.addUpdateListener(anim -> {
            if (isPaused || isLineAnimating || swipeAxis == 1
                    || tvBroadcastOverlay.getVisibility() == View.VISIBLE
                    || authOverlay.getVisibility() == View.VISIBLE) {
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
        final float stageW = Math.max(dp(280), lineStageContainer != null ? lineStageContainer.getWidth() : dp(600));
        final float outShiftPx = stageW * 0.45f;
        final float inShiftPx = stageW * 0.28f;
        final float curTx = lineStageContent.getTranslationX();
        final float remainFrac = Math.max(0.25f, Math.min(1f, Math.abs((-dir * outShiftPx) - curTx) / Math.max(1f, outShiftPx)));
        final long outDur = Math.max(70L, Math.round(135L * remainFrac));

        lineStageContent.animate().cancel();
        lineStageContent.setLayerType(View.LAYER_TYPE_HARDWARE, null);
        lineStageContent.animate()
                .translationX(-dir * outShiftPx)
                .alpha(0f)
                .setDuration(outDur)
                .setInterpolator(new DecelerateInterpolator(1.2f))
                .withEndAction(() -> {
                    activeLineIndex = targetLineIdx;
                    switchCountdownSec = engine.settings.switchIntervalSec;
                    styleLineTabs();
                    // Перестраиваем содержимое без параллельного вертикального скролла во время свайпа
                    renderActiveLineContent(false);

                    lineStageContent.setTranslationX(dir * inShiftPx);
                    lineStageContent.setAlpha(0f);

                    // Ждём завершения layout новых плиток, чтобы первый кадр выезда был без рывка
                    lineStageContent.post(() -> {
                        if (engine.settings.autoScrollTiles && !isBroadcastVisibleNow()) {
                            scrollToPriorityTileInstant();
                        }
                        lineStageContent.animate().cancel();
                        lineStageContent.animate()
                                .translationX(0f)
                                .alpha(1f)
                                .setDuration(210L)
                                .setInterpolator(new DecelerateInterpolator(1.6f))
                                .withEndAction(() -> {
                                    lineStageContent.setLayerType(View.LAYER_TYPE_NONE, null);
                                    isLineAnimating = false;
                                })
                                .start();
                    });

                    if (showLineToast) {
                        List<Integer> cfg = engine.getConfiguredLineIndexes();
                        int pos = cfg.indexOf(activeLineIndex) + 1;
                        showToast("◀ " + engine.getLineName(activeLineIndex) + " (" + pos + "/" + cfg.size() + ") ▶");
                    }
                })
                .start();
    }

    private TvWindowTileView findPriorityTileView() {
        if (visibleTileViews.isEmpty()) return null;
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
        return target != null ? target : (pastCand != null ? pastCand : visibleTileViews.get(visibleTileViews.size() - 1));
    }

    private int computeBottomAlignScrollY(View view) {
        if (view == null || mainScrollView == null) return 0;
        int top = 0;
        View cur = view;
        while (cur != null && cur != mainScrollView) {
            top += cur.getTop();
            cur = (cur.getParent() instanceof View) ? (View) cur.getParent() : null;
        }
        int bottom = top + view.getHeight();
        int vh = mainScrollView.getHeight();
        if (vh <= 0) return 0;
        return Math.max(0, bottom - vh + dp(16));
    }

    private void scrollToPriorityTileInstant() {
        TvWindowTileView target = findPriorityTileView();
        if (target == null || mainScrollView == null) return;
        mainScrollView.scrollTo(0, computeBottomAlignScrollY(target));
    }

    private void scrollToPriorityTileSmooth() {
        TvWindowTileView target = findPriorityTileView();
        if (target == null || mainScrollView == null) return;
        smoothScrollBottomAlignView(target);
    }

    /**
     * Выравнивает актуальную плитку строго по нижней грани экрана ТВ,
     * чтобы целиком помещались два ряда плиток (актуальный ряд снизу + предыдущий ряд над ним).
     */
    private void smoothScrollBottomAlignView(View view) {
        if (view == null || mainScrollView == null) return;
        int targetY = computeBottomAlignScrollY(view);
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
            // Тихая проверка команд обновления / отката из админки (не отвлекает клиента)
            host.onPollAdminUpdateCommand();
        }
        if (weatherUiRefreshSec >= 1200) {
            weatherUiRefreshSec = 0;
            ioPool.execute(() -> {
                engine.fetchSaratovWeatherBlocking();
                postToUi(this::updateWeatherAndHolidayUi);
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
                    postToUi(() -> {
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
        postToUi(() -> {
            if (brandLogoView != null) brandLogoView.setLoading(true);
            updateStatusLineText();
        });
        ioPool.execute(() -> {
            boolean ok = engine.refreshAllDataBlocking();
            postToUi(() -> {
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
        evaluateAndRenderBroadcast(false);
    }

    private void evaluateAndRenderBroadcast(boolean preservePreparedSlides) {
        TvDataEngine.BroadcastEval ev = engine.evaluateBroadcastWindowNow();
        TvDataEngine.BroadcastState bc = engine.broadcast;
        if (!ev.windowId.isEmpty() && !ev.windowId.equals(bcLastWindowId)) {
            bcDismissedWindowId = "";
            bcUserExpandedFullscreen = false;
        }
        bcLastWindowId = ev.windowId;

        boolean shouldShow = ev.active && (bcDismissedWindowId.isEmpty() || !bcDismissedWindowId.equals(ev.windowId));
        if (!shouldShow) {
            bcUserExpandedFullscreen = false;
            bcPendingSeekMs = 0;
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

        boolean effectiveFullscreen = bc.fullscreen || bcUserExpandedFullscreen;
        StringBuilder sig = new StringBuilder();
        sig.append(effectiveFullscreen ? "fs|" : "in|").append(bc.style).append('|').append(bc.fontSize).append('|')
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

        if (effectiveFullscreen) {
            inlineBroadcastMediaHost.removeAllViews();
            inlineBroadcastBox.setVisibility(View.GONE);
            tvBroadcastOverlay.setVisibility(View.VISIBLE);
            if (brandLogoView != null) brandLogoView.setAnimationActive(false);

            if (bc.media.isEmpty()) {
                stopBroadcastPlayback();
                tvBroadcastCaptionBar.setVisibility(View.GONE);
                tvBroadcastStage.removeAllViews();
                tvBroadcastStage.setOnTouchListener(bcBannerTouchListener);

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
                card.setOnTouchListener(bcBannerTouchListener);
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
                if (preservePreparedSlides && !bcSlides.isEmpty()) {
                    int myGen = ++bcSlideGen;
                    showBroadcastSlide(tvBroadcastStage, myGen);
                } else {
                    startPreparedBroadcastSlides(bc.media, tvBroadcastStage);
                }
            }
        } else {
            tvBroadcastStage.removeAllViews();
            tvBroadcastOverlay.setVisibility(View.GONE);
            inlineBroadcastBox.setVisibility(View.VISIBLE);
            if (brandLogoView != null) brandLogoView.setAnimationActive(true);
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
                if (preservePreparedSlides && !bcSlides.isEmpty()) {
                    int myGen = ++bcSlideGen;
                    showBroadcastSlide(inlineBroadcastMediaHost, myGen);
                } else {
                    startPreparedBroadcastSlides(bc.media, inlineBroadcastMediaHost);
                }
            } else {
                stopBroadcastPlayback();
                inlineBroadcastMediaHost.setVisibility(View.GONE);
            }
            if (!preservePreparedSlides) {
                smoothScrollToView(inlineBroadcastBox);
            }
        }
    }

    private void toggleBroadcastFullscreenByUser() {
        if (!isBroadcastVisibleNow()) return;
        if (engine.broadcast.fullscreen) return;
        setUserBroadcastFullscreen(!bcUserExpandedFullscreen);
    }

    private void setUserBroadcastFullscreen(boolean expand) {
        if (bcUserExpandedFullscreen == expand) return;
        int resumePosMs = 0;
        if (activeVideoView != null) {
            try {
                int pos = activeVideoView.getCurrentPosition();
                if (pos > 0) resumePosMs = pos;
            } catch (Exception ignored) {}
        }
        bcPendingSeekMs = resumePosMs;
        bcUserExpandedFullscreen = expand;
        evaluateAndRenderBroadcast(true);
    }

    private void startPreparedBroadcastSlides(final List<TvDataEngine.BroadcastMediaItem> items, final FrameLayout hostStage) {
        stopBroadcastPlayback();
        videoMuted = !isTvDevice;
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
            postToUi(() -> {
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

            vv.setClickable(true);
            vv.setOnTouchListener(bcVideoTouchListener);
            stage.setClickable(true);
            stage.setOnTouchListener(bcVideoTouchListener);

            if (isTvDevice) {
                TextView sndBadge = new TextView(activity);
                sndBadge.setText(videoMuted ? "🔇 Нажмите на видео для звука" : "🔊 Звук включён");
                sndBadge.setTextColor(Color.WHITE);
                sndBadge.setTypeface(Typeface.DEFAULT_BOLD);
                sndBadge.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
                sndBadge.setPadding(dp(12), dp(6), dp(12), dp(6));
                GradientDrawable sbg = new GradientDrawable();
                sbg.setCornerRadius(dp(18));
                sbg.setColor(Color.argb(185, 15, 23, 42));
                sbg.setStroke(dp(1), Color.argb(140, 255, 255, 255));
                sndBadge.setBackground(sbg);
                FrameLayout.LayoutParams blp = new FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM | Gravity.END);
                blp.rightMargin = dp(10);
                blp.bottomMargin = dp(10);
                stage.addView(sndBadge, blp);
                sndBadge.setOnClickListener(v -> toggleBroadcastVideoMute());
                videoSoundBadge = sndBadge;
            } else {
                videoSoundBadge = null;
            }

            vv.setVideoURI(Uri.fromFile(slide.file));
            vv.setOnPreparedListener(mp -> {
                if (myGen != bcSlideGen) return;
                activeMediaPlayer = mp;
                mp.setLooping(bcSlides.size() == 1);
                if (isPaused) {
                    try { mp.setVolume(0f, 0f); } catch (Exception ignored) {}
                    try { vv.pause(); } catch (Exception ignored) {}
                    return;
                }
                float vol = videoMuted ? 0f : 1f;
                try { mp.setVolume(vol, vol); } catch (Exception ignored) {}
                if (bcPendingSeekMs > 0) {
                    int seek = bcPendingSeekMs;
                    bcPendingSeekMs = 0;
                    try { vv.seekTo(seek); } catch (Exception ignored) {}
                }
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
                if (isActivityInvalid()) {
                    if (bmp != null) bmp.recycle();
                    return;
                }
                mainHandler.post(() -> {
                    if (isActivityInvalid() || myGen != bcSlideGen) {
                        if (bmp != null) bmp.recycle();
                        return;
                    }
                    stage.removeAllViews();
                    stage.setOnTouchListener(bcBannerTouchListener);
                    if (bmp != null) {
                        ImageView iv = new ImageView(activity);
                        iv.setScaleType(ImageView.ScaleType.FIT_CENTER);
                        iv.setImageBitmap(bmp);
                        iv.setAlpha(0f);
                        iv.setOnTouchListener(bcBannerTouchListener);
                        stage.addView(iv, new FrameLayout.LayoutParams(
                                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT, Gravity.CENTER));
                        iv.animate().alpha(1f).setDuration(320L).start();
                    }
                    if (bcSlides.size() > 1 && !isPaused) {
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
        }
        if (videoSoundBadge != null) {
            videoSoundBadge.setText(videoMuted ? "🔇 Нажмите на видео для звука" : "🔊 Звук включён");
        }
        showToast(videoMuted ? "🔇 Звук выключен" : "🔊 Звук включён");
    }

    private void applyTileWeatherForBlock(TvWindowTileView tile, TvDataEngine.ShiftBlock b) {
        if (tile == null) return;
        String cond = engine.weather.condition;
        int wind = engine.weather.windMs;
        if (b != null && b.dateMs > 0L && !engine.isTodayDateMs(b.dateMs)) {
            TvDataEngine.DailyWeather dw = engine.getWeatherForDateMs(b.dateMs);
            if (dw != null) {
                cond = dw.condition;
                wind = dw.windMs;
            }
        }
        // Время суток (утро / день / вечер / ночь) в плитках всегда соответствует реальному текущему времени,
        // а погодные явления (дождь, снег, град, туман, ветер, облака) берутся по дате каждой смены
        tile.setWeatherContext(
                cond,
                engine.weather.timeOfDay,
                engine.holidayEffective,
                wind,
                engine.weather.moonPhase01
        );
    }

    private void setupMobilePullToRefresh() {
        pullRefreshPill = new TextView(activity);
        pullRefreshPill.setText("↓ Потяните для обновления");
        pullRefreshPill.setTextColor(Color.WHITE);
        pullRefreshPill.setTypeface(Typeface.DEFAULT_BOLD);
        pullRefreshPill.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
        pullRefreshPill.setPadding(dp(16), dp(8), dp(16), dp(8));
        pullRefreshPill.setAlpha(0f);
        pullRefreshPill.setTranslationY(-dp(56));
        GradientDrawable pbg = new GradientDrawable();
        pbg.setCornerRadius(dp(22));
        pbg.setColor(Color.argb(235, 224, 122, 34));
        pbg.setStroke(dp(1), Color.argb(170, 255, 245, 230));
        pullRefreshPill.setBackground(pbg);
        FrameLayout.LayoutParams plp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.TOP | Gravity.CENTER_HORIZONTAL);
        plp.topMargin = dp(12);
        rootView.addView(pullRefreshPill, plp);

        final float thresholdPx = dp(76);
        final float maxPullPx = dp(112);

        mainScrollView.setOnTouchListener((v, ev) -> {
            if (isRefreshing || swipeAxis == 1) return false;
            int act = ev.getActionMasked();
            if (act == MotionEvent.ACTION_DOWN) {
                if (mainScrollView.getScrollY() <= 0) {
                    pullStartY = ev.getRawY();
                    pullTracking = true;
                    pullThresholdReached = false;
                } else {
                    pullTracking = false;
                }
            } else if (act == MotionEvent.ACTION_MOVE) {
                if (!pullTracking) {
                    if (mainScrollView.getScrollY() <= 0) {
                        pullStartY = ev.getRawY();
                        pullTracking = true;
                        pullThresholdReached = false;
                    }
                    return false;
                }
                float dy = ev.getRawY() - pullStartY;
                if (dy > dp(10) && mainScrollView.getScrollY() <= 0) {
                    float eff = Math.min(maxPullPx, (dy - dp(10)) * 0.55f);
                    float prog = Math.min(1f, eff / thresholdPx);
                    pullRefreshPill.setAlpha(prog);
                    pullRefreshPill.setTranslationY(-dp(42) + eff * 0.72f);
                    boolean nowReady = eff >= thresholdPx;
                    if (nowReady && !pullThresholdReached) {
                        pullThresholdReached = true;
                        pullRefreshPill.setText("↻ Отпустите для обновления");
                        v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
                    } else if (!nowReady && pullThresholdReached) {
                        pullThresholdReached = false;
                        pullRefreshPill.setText("↓ Потяните для обновления");
                    }
                } else if (dy <= 0f) {
                    pullTracking = false;
                    pullThresholdReached = false;
                    pullRefreshPill.setAlpha(0f);
                    pullRefreshPill.setTranslationY(-dp(56));
                }
            } else if (act == MotionEvent.ACTION_UP || act == MotionEvent.ACTION_CANCEL) {
                if (pullTracking && pullThresholdReached && act == MotionEvent.ACTION_UP) {
                    pullRefreshPill.setText("⏳ Обновление данных...");
                    pullRefreshPill.animate().alpha(1f).translationY(dp(6)).setDuration(140L).start();
                    triggerDataRefresh(true);
                    mainHandler.postDelayed(() -> {
                        if (pullRefreshPill != null) {
                            pullRefreshPill.animate().alpha(0f).translationY(-dp(56)).setDuration(260L).start();
                        }
                    }, 1200L);
                } else if (pullRefreshPill != null && pullRefreshPill.getAlpha() > 0f) {
                    pullRefreshPill.animate().alpha(0f).translationY(-dp(56)).setDuration(200L).start();
                }
                pullTracking = false;
                pullThresholdReached = false;
            }
            return false;
        });
    }

    private void dismissFullscreenBroadcast() {
        bcUserExpandedFullscreen = false;
        bcPendingSeekMs = 0;
        bcDismissedWindowId = !bcLastWindowId.isEmpty() ? bcLastWindowId : "always";
        stopBroadcastPlayback();
        tvBroadcastOverlay.setVisibility(View.GONE);
        bcActiveRunKey = "";
        if (brandLogoView != null) brandLogoView.setAnimationActive(true);
        ensureValidFocus(false);
    }

    private void pauseBroadcastPlayback() {
        mainHandler.removeCallbacks(nextSlideRunnable);
        if (activeVideoView != null) {
            try {
                int pos = activeVideoView.getCurrentPosition();
                if (pos > 0) bcPendingSeekMs = pos;
            } catch (Exception ignored) {}
            try {
                if (activeVideoView.isPlaying()) {
                    activeVideoView.pause();
                }
            } catch (Exception ignored) {}
        }
        if (activeMediaPlayer != null) {
            try { activeMediaPlayer.setVolume(0f, 0f); } catch (Exception ignored) {}
            try {
                if (activeMediaPlayer.isPlaying()) {
                    activeMediaPlayer.pause();
                }
            } catch (Exception ignored) {}
        }
    }

    private void resumeBroadcastPlaybackIfNeeded() {
        if (isPaused || !isBroadcastVisibleNow() || bcSlides.isEmpty()) return;
        PreparedSlide cur = bcSlides.get(((bcSlideIndex % bcSlides.size()) + bcSlides.size()) % bcSlides.size());
        if ("video".equals(cur.type)) {
            if (activeMediaPlayer != null) {
                float vol = videoMuted ? 0f : 1f;
                try { activeMediaPlayer.setVolume(vol, vol); } catch (Exception ignored) {}
            }
            if (activeVideoView != null) {
                if (bcPendingSeekMs > 0) {
                    int seek = bcPendingSeekMs;
                    bcPendingSeekMs = 0;
                    try { activeVideoView.seekTo(seek); } catch (Exception ignored) {}
                }
                try {
                    if (!activeVideoView.isPlaying()) {
                        activeVideoView.start();
                    }
                } catch (Exception ignored) {}
            }
        } else if (bcSlides.size() > 1) {
            mainHandler.removeCallbacks(nextSlideRunnable);
            mainHandler.postDelayed(nextSlideRunnable, Math.max(2, cur.durationSec) * 1000L);
        }
    }

    private void releaseActiveVideo() {
        if (activeVideoView != null) {
            try { activeVideoView.stopPlayback(); } catch (Exception ignored) {}
            activeVideoView = null;
        }
        activeMediaPlayer = null;
        videoSoundBadge = null;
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
        final boolean dark = isDarkTheme;
        TvDataEngine.WindowCalcResult calc = engine.calculateConditionalWindows(block);
        TvDataEngine.DailyWeather dw = engine.getWeatherForDateMs(block.dateMs);

        StringBuilder sub = new StringBuilder();
        sub.append(block.lineName);
        if (block.fullWeekday != null && !block.fullWeekday.isEmpty()) {
            sub.append("  •  ").append(block.fullWeekday);
        }
        if (dw != null && dw.conditionRu != null && !dw.conditionRu.isEmpty()) {
            sub.append("  •  ").append(dw.conditionRu);
            if (dw.tempMaxC != null) {
                sub.append(" ").append(dw.tempMaxC > 0 ? ("+" + dw.tempMaxC) : String.valueOf(dw.tempMaxC)).append("°");
            }
        }

        LinearLayout root = new LinearLayout(activity);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(16), dp(14), dp(16), dp(14));

        // 1. Карточка сводки показателей смены с цветными чипами
        LinearLayout metricsCard = NativeModalStyler.createCard(activity, dark);
        HorizontalScrollView chipsScroll = new HorizontalScrollView(activity);
        chipsScroll.setHorizontalScrollBarEnabled(false);
        LinearLayout chipsRow = new LinearLayout(activity);
        chipsRow.setOrientation(LinearLayout.HORIZONTAL);
        chipsRow.setGravity(Gravity.CENTER_VERTICAL);

        int[] chipBgs = dark
                ? new int[]{Color.parseColor("#1E3A5F"), Color.parseColor("#3B2F14"), Color.parseColor("#1F3A32"), Color.parseColor("#2E234A"), Color.parseColor("#4A2612")}
                : new int[]{Color.parseColor("#DBEAFE"), Color.parseColor("#FEF3C7"), Color.parseColor("#D1FAE5"), Color.parseColor("#EDE9FE"), Color.parseColor("#FFEDD5")};
        int[] chipTxts = dark
                ? new int[]{Color.parseColor("#93C5FD"), Color.parseColor("#FCD34D"), Color.parseColor("#6EE7B7"), Color.parseColor("#C4B5FD"), Color.parseColor("#FDBA74")}
                : new int[]{Color.parseColor("#1D4ED8"), Color.parseColor("#B45309"), Color.parseColor("#047857"), Color.parseColor("#6D28D9"), Color.parseColor("#C2410C")};
        String[] chipLabels = {
                "Усл. окна: " + calc.windows,
                "Рамы: " + block.frames,
                "Створки: " + block.sashes,
                "Импосты: " + block.imposts,
                "Файлов: " + block.files.size()
        };
        for (int i = 0; i < chipLabels.length; i++) {
            TextView ch = NativeModalStyler.createChip(activity, chipLabels[i], chipBgs[i], chipTxts[i]);
            LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            if (i < chipLabels.length - 1) clp.rightMargin = dp(6);
            chipsRow.addView(ch, clp);
        }
        chipsScroll.addView(chipsRow);
        metricsCard.addView(chipsScroll);
        root.addView(metricsCard);

        // 2. Поиск по номеру заказа/профилю (или артикулу армирования) + кнопки «Все негабариты» и «Армирование»
        final EditText searchEdit = NativeModalStyler.createInput(
                activity, dark, "Поиск по номеру заказа или профилю...",
                initialQuery != null ? initialQuery : "",
                InputType.TYPE_CLASS_TEXT);
        if (initialQuery != null && !initialQuery.isEmpty()) {
            searchEdit.setSelection(searchEdit.getText().length());
        }
        LinearLayout.LayoutParams sInpLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        sInpLp.bottomMargin = dp(8);
        root.addView(searchEdit, sInpLp);

        LinearLayout actionsRow = new LinearLayout(activity);
        actionsRow.setOrientation(LinearLayout.HORIZONTAL);
        actionsRow.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams aRowLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        aRowLp.bottomMargin = dp(10);

        final Dialog[] dlgRef = new Dialog[1];
        Button oversizeBtn = NativeModalStyler.createActionBtn(activity, dark, "⚠ Все негабариты", "warning");
        oversizeBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        oversizeBtn.setPadding(dp(10), dp(8), dp(10), dp(8));
        oversizeBtn.setOnClickListener(v -> {
            if (block.files.isEmpty()) {
                showToast("В этой смене нет файлов чертежей");
                return;
            }
            if (dlgRef[0] != null) dlgRef[0].dismiss();
            launchWebVisualizerForFiles(
                    block,
                    block.files,
                    searchEdit.getText().toString().trim(),
                    "Негабариты • " + block.folderName,
                    "oversize"
            );
        });
        LinearLayout.LayoutParams actLeftLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        actLeftLp.rightMargin = dp(8);
        actionsRow.addView(oversizeBtn, actLeftLp);

        final Button reinfBtn = NativeModalStyler.createActionBtn(activity, dark, "🔩 Армирование", "blue");
        reinfBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        reinfBtn.setPadding(dp(10), dp(8), dp(10), dp(8));
        reinfBtn.setEnabled(!block.files.isEmpty());
        reinfBtn.setAlpha(block.files.isEmpty() ? 0.45f : 1f);
        actionsRow.addView(reinfBtn, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        root.addView(actionsRow, aRowLp);

        // 3. Фирменный список файлов раскроя / вкладка армирования
        final LinearLayout listBox = new LinearLayout(activity);
        listBox.setOrientation(LinearLayout.VERTICAL);
        root.addView(listBox, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        final Dialog dialog = NativeModalStyler.createBrandedModal(
                activity,
                dark,
                isTvDevice,
                "Смена: " + block.folderName,
                sub.toString(),
                root,
                "📐 Все чертежи",
                v -> {
                    if (block.files.isEmpty()) {
                        showToast("В этой смене нет файлов чертежей");
                        return;
                    }
                    if (dlgRef[0] != null) dlgRef[0].dismiss();
                    launchWebVisualizerForFiles(block, block.files, searchEdit.getText().toString().trim(), "Смена " + block.folderName);
                },
                "Закрыть",
                null,
                null,
                null
        );
        dlgRef[0] = dialog;

        final boolean[] inReinforcementMode = {false};
        final boolean[] calcInProgress = {false};
        final TvDataEngine.ReinforcementResult[] loadedReinf = {engine.getCachedReinforcement(block)};

        Runnable renderReinforcementUi = () -> {
            listBox.removeAllViews();
            TvDataEngine.ReinforcementResult res = loadedReinf[0];
            if (res == null) {
                TextView loadingTv = NativeModalStyler.createHint(activity, dark,
                        "Загрузка и подсчёт армирования по файлам смены...");
                loadingTv.setGravity(Gravity.CENTER);
                loadingTv.setPadding(dp(8), dp(22), dp(8), dp(22));
                listBox.addView(loadingTv);
                return;
            }
            if (res.items.isEmpty()) {
                TextView empty = NativeModalStyler.createHint(activity, dark,
                        "Данные об армировании в файлах этой смены не найдены.");
                empty.setGravity(Gravity.CENTER);
                empty.setPadding(dp(8), dp(22), dp(8), dp(22));
                listBox.addView(empty);
                return;
            }

            String qRaw = searchEdit.getText().toString().trim();
            String qNorm = TvDataEngine.normalizeReinforcementKey(qRaw);
            String qLow = qRaw.toLowerCase(Locale.ROOT);

            List<TvDataEngine.ReinforcementItem> filtered = new ArrayList<>();
            int totalBars = 0;
            double totalMeters = 0.0;
            for (TvDataEngine.ReinforcementItem it : res.items) {
                if (qNorm.isEmpty()
                        || it.key.contains(qNorm)
                        || it.article.toLowerCase(Locale.ROOT).contains(qLow)) {
                    filtered.add(it);
                    totalBars += it.bars;
                    totalMeters += it.totalMeters;
                }
            }

            // Сводка по армированию на смену
            LinearLayout sumCard = NativeModalStyler.createCard(activity, dark);
            HorizontalScrollView sumScroll = new HorizontalScrollView(activity);
            sumScroll.setHorizontalScrollBarEnabled(false);
            LinearLayout sumRow = new LinearLayout(activity);
            sumRow.setOrientation(LinearLayout.HORIZONTAL);
            sumRow.setGravity(Gravity.CENTER_VERTICAL);

            TextView chArt = NativeModalStyler.createChip(activity, "Артикулов: " + filtered.size(),
                    dark ? Color.parseColor("#1E3A5F") : Color.parseColor("#DBEAFE"),
                    dark ? Color.parseColor("#93C5FD") : Color.parseColor("#1D4ED8"));
            TextView chMet = NativeModalStyler.createChip(activity,
                    String.format(Locale.US, "Всего: %.2f м", totalMeters),
                    dark ? Color.parseColor("#3B2F14") : Color.parseColor("#FEF3C7"),
                    dark ? Color.parseColor("#FCD34D") : Color.parseColor("#B45309"));
            TextView chBar = NativeModalStyler.createChip(activity, "Итого: " + totalBars + " хл.",
                    dark ? Color.parseColor("#1F3A32") : Color.parseColor("#D1FAE5"),
                    dark ? Color.parseColor("#6EE7B7") : Color.parseColor("#047857"));

            LinearLayout.LayoutParams scLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            scLp.rightMargin = dp(6);
            sumRow.addView(chArt, scLp);
            sumRow.addView(chMet, scLp);
            sumRow.addView(chBar);
            sumScroll.addView(sumRow);
            sumCard.addView(sumScroll);

            String failNote = res.failedCount > 0 ? (" • не прочитано файлов: " + res.failedCount) : "";
            TextView hintTv = NativeModalStyler.createHint(activity, dark,
                    "Хлыст 6 м, неполный хлыст округлён вверх" + failNote);
            hintTv.setPadding(0, dp(6), 0, 0);
            sumCard.addView(hintTv);
            listBox.addView(sumCard);

            if (filtered.isEmpty()) {
                TextView empty = NativeModalStyler.createHint(activity, dark,
                        "Артикул «" + qRaw + "» не найден.");
                empty.setGravity(Gravity.CENTER);
                empty.setPadding(dp(8), dp(22), dp(8), dp(22));
                listBox.addView(empty);
                return;
            }

            for (TvDataEngine.ReinforcementItem it : filtered) {
                LinearLayout card = NativeModalStyler.createCard(activity, dark);
                LinearLayout row = new LinearLayout(activity);
                row.setOrientation(LinearLayout.HORIZONTAL);
                row.setGravity(Gravity.CENTER_VERTICAL);

                LinearLayout leftCol = new LinearLayout(activity);
                leftCol.setOrientation(LinearLayout.VERTICAL);

                TextView artTv = new TextView(activity);
                artTv.setText(it.article);
                artTv.setTextColor(NativeModalStyler.textPrimary(dark));
                artTv.setTypeface(Typeface.DEFAULT_BOLD);
                artTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f);
                leftCol.addView(artTv);

                TextView metaTv = NativeModalStyler.createHint(activity, dark,
                        String.format(Locale.US, "%.2f м  •  %d загот.", it.totalMeters, it.pieces));
                metaTv.setPadding(0, dp(3), 0, 0);
                leftCol.addView(metaTv);

                row.addView(leftCol, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

                TextView barsBadge = NativeModalStyler.createChip(activity, it.bars + " хл.",
                        dark ? Color.parseColor("#1F3A32") : Color.parseColor("#D1FAE5"),
                        dark ? Color.parseColor("#6EE7B7") : Color.parseColor("#047857"));
                barsBadge.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
                barsBadge.setPadding(dp(11), dp(6), dp(11), dp(6));
                LinearLayout.LayoutParams bbLp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                bbLp.leftMargin = dp(8);
                row.addView(barsBadge, bbLp);

                card.addView(row);
                listBox.addView(card);
            }
        };

        Runnable rebuildList = () -> {
            if (inReinforcementMode[0]) {
                renderReinforcementUi.run();
                return;
            }
            listBox.removeAllViews();
            String q = searchEdit.getText().toString().trim().toLowerCase(Locale.ROOT);
            int shown = 0;
            for (final TvDataEngine.ShiftFileItem fi : block.files) {
                final String displayName = formatDisplayFileName(fi.filename);
                boolean match = q.isEmpty()
                        || fi.filename.toLowerCase(Locale.ROOT).contains(q)
                        || displayName.toLowerCase(Locale.ROOT).contains(q);
                String hitOrder = "";
                if (!match) {
                    for (String ord : fi.orders) {
                        if (ord.toLowerCase(Locale.ROOT).contains(q)) {
                            match = true;
                            hitOrder = ord;
                            break;
                        }
                    }
                }
                if (!match) continue;
                shown++;

                LinearLayout card = NativeModalStyler.createInteractiveCard(activity, dark, isTvDevice);
                card.setOnClickListener(v -> {
                    dialog.dismiss();
                    List<TvDataEngine.ShiftFileItem> one = new ArrayList<>();
                    one.add(fi);
                    launchWebVisualizerForFiles(block, one, searchEdit.getText().toString().trim(), displayName);
                });

                TextView nameTv = new TextView(activity);
                nameTv.setText(displayName);
                nameTv.setTextColor(NativeModalStyler.textPrimary(dark));
                nameTv.setTypeface(Typeface.DEFAULT_BOLD);
                nameTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f);
                card.addView(nameTv);

                LinearLayout statsRow = new LinearLayout(activity);
                statsRow.setOrientation(LinearLayout.HORIZONTAL);
                statsRow.setGravity(Gravity.CENTER_VERTICAL);
                LinearLayout.LayoutParams srLp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                srLp.topMargin = dp(6);

                TextView cIm = NativeModalStyler.createChip(activity, "И: " + fi.imposts,
                        dark ? Color.parseColor("#2E234A") : Color.parseColor("#EDE9FE"),
                        dark ? Color.parseColor("#C4B5FD") : Color.parseColor("#6D28D9"));
                TextView cSa = NativeModalStyler.createChip(activity, "С: " + (fi.sashes / 4),
                        dark ? Color.parseColor("#1F3A32") : Color.parseColor("#D1FAE5"),
                        dark ? Color.parseColor("#6EE7B7") : Color.parseColor("#047857"));
                TextView cFr = NativeModalStyler.createChip(activity, "Р: " + (fi.frames / 4),
                        dark ? Color.parseColor("#3B2F14") : Color.parseColor("#FEF3C7"),
                        dark ? Color.parseColor("#FCD34D") : Color.parseColor("#B45309"));

                LinearLayout.LayoutParams mLp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                mLp.rightMargin = dp(6);
                statsRow.addView(cIm, mLp);
                statsRow.addView(cSa, mLp);
                statsRow.addView(cFr, mLp);

                if (!fi.orders.isEmpty()) {
                    TextView ordChip = NativeModalStyler.createChip(activity,
                            hitOrder.isEmpty() ? ("Заказов: " + fi.orders.size()) : ("Заказ: " + hitOrder),
                            dark ? Color.parseColor("#1E3A5F") : Color.parseColor("#DBEAFE"),
                            dark ? Color.parseColor("#93C5FD") : Color.parseColor("#1D4ED8"));
                    statsRow.addView(ordChip);
                }
                card.addView(statsRow, srLp);

                if (!fi.orders.isEmpty()) {
                    StringBuilder preview = new StringBuilder("Заказы: ");
                    int maxShow = Math.min(fi.orders.size(), 6);
                    for (int oi = 0; oi < maxShow; oi++) {
                        if (oi > 0) preview.append(", ");
                        preview.append(fi.orders.get(oi));
                    }
                    if (fi.orders.size() > maxShow) {
                        preview.append(" … (+").append(fi.orders.size() - maxShow).append(")");
                    }
                    TextView ordHint = NativeModalStyler.createHint(activity, dark, preview.toString());
                    ordHint.setMaxLines(2);
                    ordHint.setEllipsize(TextUtils.TruncateAt.END);
                    card.addView(ordHint);
                }
                listBox.addView(card);
            }
            if (shown == 0) {
                TextView empty = NativeModalStyler.createHint(activity, dark, "Файлов по вашему запросу не найдено.");
                empty.setGravity(Gravity.CENTER);
                empty.setPadding(dp(8), dp(22), dp(8), dp(22));
                listBox.addView(empty);
            }
        };

        reinfBtn.setOnClickListener(v -> {
            if (block.files.isEmpty()) {
                showToast("В этой смене нет файлов раскроя");
                return;
            }
            inReinforcementMode[0] = !inReinforcementMode[0];
            if (inReinforcementMode[0]) {
                reinfBtn.setText("← К файлам");
                searchEdit.setHint("Поиск по артикулу армирования...");
                searchEdit.setText("");
                if (loadedReinf[0] != null) {
                    renderReinforcementUi.run();
                } else {
                    renderReinforcementUi.run();
                    if (!calcInProgress[0]) {
                        calcInProgress[0] = true;
                        ioPool.execute(() -> {
                            TvDataEngine.ReinforcementResult res = engine.computeReinforcementBlocking(block, (done, total) ->
                                    postToUi(() -> {
                                        if (!dialog.isShowing() || !inReinforcementMode[0] || loadedReinf[0] != null) return;
                                        listBox.removeAllViews();
                                        TextView progTv = NativeModalStyler.createHint(activity, dark,
                                                "Подсчёт армирования (" + done + "/" + total + ")...");
                                        progTv.setGravity(Gravity.CENTER);
                                        progTv.setPadding(dp(8), dp(22), dp(8), dp(22));
                                        listBox.addView(progTv);
                                    })
                            );
                            postToUi(() -> {
                                calcInProgress[0] = false;
                                loadedReinf[0] = res;
                                if (dialog.isShowing() && inReinforcementMode[0]) {
                                    renderReinforcementUi.run();
                                }
                            });
                        });
                    }
                }
            } else {
                reinfBtn.setText("🔩 Армирование");
                searchEdit.setHint("Поиск по номеру заказа или профилю...");
                searchEdit.setText("");
                rebuildList.run();
            }
        });

        searchEdit.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void afterTextChanged(Editable s) { rebuildList.run(); }
        });

        if (isTvDevice) {
            dialog.setOnDismissListener(d -> showRemoteHintTemporarily());
        }
        rebuildList.run();
        dialog.show();
    }

    private void launchWebVisualizerForFiles(
            final TvDataEngine.ShiftBlock block,
            final List<TvDataEngine.ShiftFileItem> files,
            final String query,
            final String title
    ) {
        launchWebVisualizerForFiles(block, files, query, title, "");
    }

    private void launchWebVisualizerForFiles(
            final TvDataEngine.ShiftBlock block,
            final List<TvDataEngine.ShiftFileItem> files,
            final String query,
            final String title,
            final String initialExtraFilter
    ) {
        if (isActivityInvalid()) return;
        final AlertDialog prog = new AlertDialog.Builder(activity)
                .setTitle("Загрузка чертежей")
                .setMessage("Чтение файлов раскроя (" + files.size() + ")...")
                .setCancelable(false)
                .create();
        prog.show();
        ioPool.execute(() -> {
            try {
                String payload = engine.buildVisualizerPayloadJson(block, files, query, title, isDarkTheme, initialExtraFilter);
                postToUi(() -> {
                    try { if (prog.isShowing()) prog.dismiss(); } catch (Exception ignored) {}
                    host.onOpenWebVisualizer(payload);
                });
            } catch (Exception e) {
                postToUi(() -> {
                    try { if (prog.isShowing()) prog.dismiss(); } catch (Exception ignored) {}
                    Toast.makeText(activity, "Ошибка открытия чертежа: " + e.getMessage(), Toast.LENGTH_LONG).show();
                });
            }
        });
    }

    private void openGlobalSearchDialog(final String initialQuery) {
        final boolean dark = isDarkTheme;
        LinearLayout root = new LinearLayout(activity);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(16), dp(14), dp(16), dp(14));

        final EditText qEdit = NativeModalStyler.createInput(
                activity, dark, "Введите номер заказа или профиль...",
                initialQuery != null ? initialQuery : "",
                InputType.TYPE_CLASS_TEXT);
        if (initialQuery != null && !initialQuery.isEmpty()) {
            qEdit.setSelection(qEdit.getText().length());
        }
        LinearLayout.LayoutParams qLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        qLp.bottomMargin = dp(10);
        root.addView(qEdit, qLp);

        final LinearLayout resBox = new LinearLayout(activity);
        resBox.setOrientation(LinearLayout.VERTICAL);
        root.addView(resBox, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        final Dialog dialog = NativeModalStyler.createBrandedModal(
                activity, dark, isTvDevice,
                "🔍 Глобальный поиск",
                "Поиск по заказам и профилям на всех линиях",
                root,
                null, null,
                "Закрыть", null,
                null, null
        );

        Runnable doSearch = () -> {
            resBox.removeAllViews();
            String q = qEdit.getText().toString().trim().toLowerCase(Locale.ROOT);
            if (q.length() < 2) {
                TextView h = NativeModalStyler.createHint(activity, dark, "Введите минимум 2 символа номера заказа или профиля.");
                h.setGravity(Gravity.CENTER);
                h.setPadding(dp(6), dp(18), dp(6), dp(18));
                resBox.addView(h);
                return;
            }
            int found = 0;
            for (int li = 0; li < TvDataEngine.LINE_COUNT; li++) {
                for (final TvDataEngine.ShiftBlock b : engine.blocksByLine.get(li)) {
                    for (final TvDataEngine.ShiftFileItem fi : b.files) {
                        final String displayName = formatDisplayFileName(fi.filename);
                        boolean hit = fi.filename.toLowerCase(Locale.ROOT).contains(q)
                                || displayName.toLowerCase(Locale.ROOT).contains(q);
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
                        LinearLayout card = NativeModalStyler.createInteractiveCard(activity, dark, isTvDevice);
                        card.setOnClickListener(v -> {
                            dialog.dismiss();
                            List<TvDataEngine.ShiftFileItem> one = new ArrayList<>();
                            one.add(fi);
                            launchWebVisualizerForFiles(b, one, qEdit.getText().toString().trim(), displayName);
                        });

                        TextView top = new TextView(activity);
                        top.setText(b.lineName + "  •  " + b.folderName);
                        top.setTextColor(dark ? Color.parseColor("#F59E0B") : Color.parseColor("#C25E0A"));
                        top.setTypeface(Typeface.DEFAULT_BOLD);
                        top.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
                        card.addView(top);

                        TextView fn = new TextView(activity);
                        fn.setText(displayName);
                        fn.setTextColor(NativeModalStyler.textPrimary(dark));
                        fn.setTypeface(Typeface.DEFAULT_BOLD);
                        fn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f);
                        fn.setPadding(0, dp(3), 0, 0);
                        card.addView(fn);

                        if (!hitOrd.isEmpty()) {
                            TextView oc = NativeModalStyler.createChip(activity, "Заказ: " + hitOrd,
                                    dark ? Color.parseColor("#1E3A5F") : Color.parseColor("#DBEAFE"),
                                    dark ? Color.parseColor("#93C5FD") : Color.parseColor("#1D4ED8"));
                            LinearLayout.LayoutParams oLp = new LinearLayout.LayoutParams(
                                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                            oLp.topMargin = dp(6);
                            card.addView(oc, oLp);
                        }
                        resBox.addView(card);
                        if (found >= 40) break;
                    }
                    if (found >= 40) break;
                }
                if (found >= 40) break;
            }
            if (found == 0) {
                TextView empty = NativeModalStyler.createHint(activity, dark, "Совпадений не найдено.");
                empty.setGravity(Gravity.CENTER);
                empty.setPadding(dp(6), dp(18), dp(6), dp(18));
                resBox.addView(empty);
            }
        };

        qEdit.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void afterTextChanged(Editable s) { doSearch.run(); }
        });
        doSearch.run();
        dialog.show();
    }

    private void openBarcodeGeneratorDialog() {
        final boolean dark = isDarkTheme;
        LinearLayout root = new LinearLayout(activity);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(16), dp(14), dp(16), dp(14));

        final String[] selType = {"C"};
        final String[] selSub = {""};
        final String[] selItem = {"1"};

        final java.util.List<TextView> typePills = new ArrayList<>();
        final java.util.List<TextView> subPills = new ArrayList<>();
        final java.util.List<TextView> itemPills = new ArrayList<>();

        final Runnable[] renderHolder = new Runnable[1];

        java.util.function.BiConsumer<TextView, Boolean> stylePill = (btn, active) -> {
            GradientDrawable bg = new GradientDrawable();
            bg.setCornerRadius(dp(18));
            if (active) {
                bg.setColor(dark ? Color.parseColor("#3498DB") : Color.parseColor("#F69841"));
                bg.setStroke(Math.max(1, dp(1)), dark ? Color.parseColor("#5DADE2") : Color.parseColor("#E07E24"));
                btn.setTextColor(Color.WHITE);
            } else {
                bg.setColor(dark ? Color.parseColor("#1B2432") : Color.parseColor("#EEF2F6"));
                bg.setStroke(Math.max(1, dp(1)), dark ? Color.parseColor("#314054") : Color.parseColor("#CBD5E1"));
                btn.setTextColor(NativeModalStyler.textPrimary(dark));
            }
            btn.setBackground(bg);
        };

        // 1. Элемент: C — Створка | P — Рама | I — Импост
        root.addView(NativeModalStyler.createFieldLabel(activity, dark, "Элемент"));
        HorizontalScrollView typeScroll = new HorizontalScrollView(activity);
        typeScroll.setHorizontalScrollBarEnabled(false);
        LinearLayout typeRow = new LinearLayout(activity);
        typeRow.setOrientation(LinearLayout.HORIZONTAL);
        String[][] typeDefs = {{"C", "C — Створка"}, {"P", "P — Рама"}, {"I", "I — Импост"}};
        for (int i = 0; i < typeDefs.length; i++) {
            final String code = typeDefs[i][0];
            TextView pill = new TextView(activity);
            pill.setText(typeDefs[i][1]);
            pill.setTag(code);
            pill.setTypeface(Typeface.DEFAULT_BOLD);
            pill.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
            pill.setPadding(dp(12), dp(7), dp(12), dp(7));
            pill.setClickable(true);
            pill.setFocusable(true);
            stylePill.accept(pill, code.equals(selType[0]));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            if (i > 0) lp.leftMargin = dp(8);
            typeRow.addView(pill, lp);
            typePills.add(pill);
        }
        typeScroll.addView(typeRow);
        LinearLayout.LayoutParams typeScrollLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        typeScrollLp.bottomMargin = dp(10);
        root.addView(typeScroll, typeScrollLp);

        // 2. Индекс: Без № | 1 | 2 | 3 | 4 (скрывается для P — Рама)
        final LinearLayout subSection = new LinearLayout(activity);
        subSection.setOrientation(LinearLayout.VERTICAL);
        subSection.addView(NativeModalStyler.createFieldLabel(activity, dark, "Индекс"));
        HorizontalScrollView subScroll = new HorizontalScrollView(activity);
        subScroll.setHorizontalScrollBarEnabled(false);
        LinearLayout subRow = new LinearLayout(activity);
        subRow.setOrientation(LinearLayout.HORIZONTAL);
        String[][] subDefs = {{"", "Без №"}, {"1", "1"}, {"2", "2"}, {"3", "3"}, {"4", "4"}};
        for (int i = 0; i < subDefs.length; i++) {
            final String subCode = subDefs[i][0];
            TextView pill = new TextView(activity);
            pill.setText(subDefs[i][1]);
            pill.setTag(subCode);
            pill.setTypeface(Typeface.DEFAULT_BOLD);
            pill.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
            pill.setPadding(dp(13), dp(7), dp(13), dp(7));
            pill.setClickable(true);
            pill.setFocusable(true);
            stylePill.accept(pill, subCode.equals(selSub[0]));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            if (i > 0) lp.leftMargin = dp(8);
            subRow.addView(pill, lp);
            subPills.add(pill);
        }
        subScroll.addView(subRow);
        LinearLayout.LayoutParams subScrollLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        subScrollLp.bottomMargin = dp(10);
        subSection.addView(subScroll, subScrollLp);
        root.addView(subSection);

        // 3. Заказ
        root.addView(NativeModalStyler.createFieldLabel(activity, dark, "Заказ"));
        final EditText orderEdit = NativeModalStyler.createInput(
                activity, dark, "Номер заказа (напр. 34930)", "", InputType.TYPE_CLASS_NUMBER);
        LinearLayout.LayoutParams orderLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        orderLp.bottomMargin = dp(10);
        root.addView(orderEdit, orderLp);

        // 4. Изделие: 1 | 2 | 3 | 4 + поле ручного ввода
        root.addView(NativeModalStyler.createFieldLabel(activity, dark, "Изделие"));
        LinearLayout itemContainer = new LinearLayout(activity);
        itemContainer.setOrientation(LinearLayout.HORIZONTAL);
        itemContainer.setGravity(Gravity.CENTER_VERTICAL);
        String[] itemDefs = {"1", "2", "3", "4"};
        for (int i = 0; i < itemDefs.length; i++) {
            final String itemCode = itemDefs[i];
            TextView pill = new TextView(activity);
            pill.setText(itemCode);
            pill.setTag(itemCode);
            pill.setTypeface(Typeface.DEFAULT_BOLD);
            pill.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
            pill.setPadding(dp(14), dp(7), dp(14), dp(7));
            pill.setClickable(true);
            pill.setFocusable(true);
            stylePill.accept(pill, itemCode.equals(selItem[0]));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            if (i > 0) lp.leftMargin = dp(8);
            itemContainer.addView(pill, lp);
            itemPills.add(pill);
        }
        final EditText itemEdit = NativeModalStyler.createInput(
                activity, dark, "№", "1", InputType.TYPE_CLASS_NUMBER);
        itemEdit.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams itemEditLp = new LinearLayout.LayoutParams(dp(64), ViewGroup.LayoutParams.WRAP_CONTENT);
        itemEditLp.leftMargin = dp(10);
        itemContainer.addView(itemEdit, itemEditLp);
        root.addView(itemContainer);

        // Превью штрих-кода
        final LinearLayout previewCard = NativeModalStyler.createCard(activity, dark);
        LinearLayout.LayoutParams pLp = (LinearLayout.LayoutParams) previewCard.getLayoutParams();
        pLp.topMargin = dp(12);
        previewCard.setLayoutParams(pLp);

        final ImageView imgView = new ImageView(activity);
        imgView.setBackgroundColor(Color.WHITE);
        imgView.setPadding(dp(14), dp(14), dp(14), dp(14));
        imgView.setScaleType(ImageView.ScaleType.FIT_CENTER);
        previewCard.addView(imgView, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(156)));

        final TextView codeText = new TextView(activity);
        codeText.setGravity(Gravity.CENTER);
        codeText.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        codeText.setTextColor(NativeModalStyler.textPrimary(dark));
        codeText.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f);
        codeText.setPadding(0, dp(10), 0, dp(2));
        previewCard.addView(codeText);
        root.addView(previewCard);

        final TextView emptyHint = NativeModalStyler.createHint(
                activity, dark, "Введите номер заказа, чтобы сформировать штрих-код");
        emptyHint.setGravity(Gravity.CENTER);
        emptyHint.setPadding(dp(8), dp(16), dp(8), dp(8));
        root.addView(emptyHint);

        final boolean[] syncingItem = {false};

        renderHolder[0] = () -> {
            subSection.setVisibility("P".equals(selType[0]) ? View.GONE : View.VISIBLE);
            String orderVal = orderEdit.getText().toString().trim().replaceAll("\\s+", "");
            String itemVal = itemEdit.getText().toString().trim().replaceAll("\\s+", "");
            if (itemVal.isEmpty()) itemVal = "1";

            if (orderVal.isEmpty()) {
                previewCard.setVisibility(View.GONE);
                emptyHint.setVisibility(View.VISIBLE);
                imgView.setImageBitmap(null);
                codeText.setText("");
                return;
            }

            String prefix = "P".equals(selType[0]) ? "P" : (selType[0] + selSub[0]);
            String fullCode = prefix + "/" + orderVal + "/" + itemVal;
            codeText.setText(fullCode);
            previewCard.setVisibility(View.VISIBLE);
            emptyHint.setVisibility(View.GONE);
            try {
                BitMatrix m = new Code128Writer().encode(fullCode, BarcodeFormat.CODE_128, 760, 180);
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

        for (TextView pill : typePills) {
            pill.setOnClickListener(v -> {
                selType[0] = String.valueOf(v.getTag());
                for (TextView p : typePills) stylePill.accept(p, selType[0].equals(p.getTag()));
                renderHolder[0].run();
            });
        }
        for (TextView pill : subPills) {
            pill.setOnClickListener(v -> {
                selSub[0] = String.valueOf(v.getTag());
                for (TextView p : subPills) stylePill.accept(p, selSub[0].equals(p.getTag()));
                renderHolder[0].run();
            });
        }
        for (TextView pill : itemPills) {
            pill.setOnClickListener(v -> {
                String vStr = String.valueOf(v.getTag());
                selItem[0] = vStr;
                for (TextView p : itemPills) stylePill.accept(p, vStr.equals(p.getTag()));
                syncingItem[0] = true;
                itemEdit.setText(vStr);
                itemEdit.setSelection(vStr.length());
                syncingItem[0] = false;
                renderHolder[0].run();
            });
        }

        orderEdit.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void afterTextChanged(Editable s) { renderHolder[0].run(); }
        });
        itemEdit.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void afterTextChanged(Editable s) {
                if (syncingItem[0]) return;
                String cur = s.toString().trim();
                selItem[0] = cur;
                for (TextView p : itemPills) stylePill.accept(p, cur.equals(p.getTag()));
                renderHolder[0].run();
            }
        });

        Dialog dialog = NativeModalStyler.createBrandedModal(
                activity, dark, isTvDevice,
                "🏷 Создать штрих-код",
                "Формат Code 128 для быстрого сканирования",
                root,
                null, null,
                "Закрыть", null,
                null, null
        );
        renderHolder[0].run();
        dialog.show();
    }

    private void openNotificationsDialog() {
        final boolean dark = isDarkTheme;
        LinearLayout box = new LinearLayout(activity);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(16), dp(14), dp(16), dp(14));

        String raw = prefs.getString(MainActivity.KEY_NOTIF_HISTORY, "[]");
        JSONArray arr;
        try {
            arr = new JSONArray(raw != null ? raw : "[]");
        } catch (Exception e) {
            arr = new JSONArray();
        }
        if (arr.length() == 0) {
            TextView empty = NativeModalStyler.createHint(activity, dark, "История уведомлений пока пуста.");
            empty.setGravity(Gravity.CENTER);
            empty.setPadding(dp(6), dp(22), dp(6), dp(22));
            box.addView(empty);
        } else {
            SimpleDateFormat tf = new SimpleDateFormat("dd.MM HH:mm", Locale.getDefault());
            for (int i = 0; i < arr.length() && i < 40; i++) {
                JSONObject it = arr.optJSONObject(i);
                if (it == null) continue;
                long ts = it.optLong("ts", 0L);
                String tStr = ts > 0 ? tf.format(new Date(ts)) : "";
                LinearLayout card = NativeModalStyler.createCard(activity, dark);

                TextView title = new TextView(activity);
                title.setText((tStr.isEmpty() ? "" : (tStr + "  •  ")) + it.optString("title", "Уведомление"));
                title.setTextColor(NativeModalStyler.textPrimary(dark));
                title.setTypeface(Typeface.DEFAULT_BOLD);
                title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
                card.addView(title);

                String bodyTxt = it.optString("body", "");
                if (!bodyTxt.isEmpty()) {
                    TextView bTv = NativeModalStyler.createHint(activity, dark, bodyTxt);
                    bTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
                    card.addView(bTv);
                }
                box.addView(card);
            }
        }

        final Dialog[] dlgRef = new Dialog[1];
        Dialog dialog = NativeModalStyler.createBrandedModal(
                activity, dark, isTvDevice,
                "🔔 Уведомления",
                "Последние события и новые смены",
                box,
                "Закрыть", null,
                null, null,
                "Очистить",
                v -> {
                    prefs.edit().putString(MainActivity.KEY_NOTIF_HISTORY, "[]").apply();
                    showToast("История уведомлений очищена");
                    if (dlgRef[0] != null) dlgRef[0].dismiss();
                }
        );
        dlgRef[0] = dialog;
        dialog.show();
    }

    private void openFeedbackDialog() {
        final boolean dark = isDarkTheme;
        LinearLayout root = new LinearLayout(activity);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(16), dp(14), dp(16), dp(14));

        final String[] types = {"idea", "bug", "question"};
        final String[] typeLabels = {"💡 Идея / Пожелание", "🐛 Ошибка / Сбой", "💬 Вопрос"};
        final int[] selIdx = {0};

        LinearLayout card = NativeModalStyler.createCard(activity, dark);
        card.addView(NativeModalStyler.createFieldLabel(activity, dark, "Категория обращения"));
        final Button typeBtn = NativeModalStyler.createActionBtn(activity, dark, typeLabels[0] + "  ↻", "neutral");
        typeBtn.setOnClickListener(v -> {
            selIdx[0] = (selIdx[0] + 1) % types.length;
            typeBtn.setText(typeLabels[selIdx[0]] + "  ↻");
        });
        card.addView(typeBtn, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        card.addView(NativeModalStyler.createFieldLabel(activity, dark, "Ваше имя (необязательно)"));
        final EditText authorEd = NativeModalStyler.createInput(
                activity, dark, "Например: Алексей (линия 1)",
                prefs.getString("feedback_author_name", ""),
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_WORDS);
        card.addView(authorEd);

        card.addView(NativeModalStyler.createFieldLabel(activity, dark, "Сообщение"));
        final EditText msgEd = NativeModalStyler.createInput(
                activity, dark, "Опишите предложение или проблему...", "",
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE);
        msgEd.setSingleLine(false);
        msgEd.setMinLines(4);
        msgEd.setGravity(Gravity.TOP | Gravity.START);
        card.addView(msgEd);
        root.addView(card);

        final Dialog[] dlgRef = new Dialog[1];
        Dialog dialog = NativeModalStyler.createBrandedModal(
                activity, dark, isTvDevice,
                "💬 Предложения и отзывы",
                "Сообщение отправляется разработчикам МСК-Технологии",
                root,
                "Отправить",
                v -> {
                    String txt = msgEd.getText().toString().trim();
                    if (txt.isEmpty()) {
                        showToast("Введите текст сообщения");
                        return;
                    }
                    String authName = authorEd.getText().toString().trim();
                    prefs.edit().putString("feedback_author_name", authName).apply();
                    if (dlgRef[0] != null) dlgRef[0].dismiss();
                    showToast("Отправка отзыва...");
                    ioPool.execute(() -> {
                        String err = engine.sendFeedbackBlocking(
                                types[selIdx[0]], authName, txt, host.getFormattedAppVersion());
                        postToUi(() -> showToast(err.isEmpty() ? "✅ Спасибо! Отзыв отправлен." : ("⚠ " + err)));
                    });
                },
                "Отмена", null,
                null, null
        );
        dlgRef[0] = dialog;
        dialog.show();
    }

    private void openOnboardingDialog() {
        final boolean dark = isDarkTheme;
        LinearLayout root = new LinearLayout(activity);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(16), dp(14), dp(16), dp(14));

        String[][] items = {
                {"🪟 Плитки-окна смен", "Каждая плитка показывает объём смены (условные окна, рамы, створки, импосты) и живую погоду именно на дату этой смены. Нажмите на плитку, чтобы открыть список файлов и чертежи."},
                {"🔄 Обновление данных", isTvDevice
                        ? "Нажмите на логотип в центре шапки или кнопку обновления, чтобы перечитать смены с локального сервера и Яндекс.Диска."
                        : "Потяните главный экран вниз (Pull-to-Refresh) или нажмите на логотип в шапке, чтобы мгновенно обновить данные смен."},
                {"📷 Поиск и штрих-коды", "На телефоне доступны сканер штрих-кода, глобальный поиск заказа по всем линиям и встроенный генератор штрих-кодов Code 128."},
                {"📺 Оповещения и звук", isTvDevice
                        ? "Во время видео-оповещений на ТВ кнопка ОК включает или выключает звук, а стрелки Влево/Вправо переключают слайды."
                        : "Видео-оповещения на телефоне запускаются без звука — нажмите на видео, чтобы включить или выключить звук."},
                {"⚙ Настройки и масштаб", "В настройках можно выбрать тему, масштаб, размеры шрифтов карточек, график загрузки, уведомления о новых сменах и автопереключение линий."}
        };

        for (String[] it : items) {
            LinearLayout c = NativeModalStyler.createCard(activity, dark);
            TextView t = new TextView(activity);
            t.setText(it[0]);
            t.setTextColor(NativeModalStyler.textPrimary(dark));
            t.setTypeface(Typeface.DEFAULT_BOLD);
            t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f);
            c.addView(t);

            TextView d = NativeModalStyler.createHint(activity, dark, it[1]);
            d.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
            d.setPadding(0, dp(4), 0, 0);
            c.addView(d);
            root.addView(c);
        }

        Dialog dialog = NativeModalStyler.createBrandedModal(
                activity, dark, isTvDevice,
                "🎓 Обучение МСК-Технологии",
                "Краткая памятка по работе с мониторингом",
                root,
                "Понятно", null,
                null, null,
                null, null
        );
        dialog.show();
    }

    private void openSettingsDialog() {
        final boolean dark = isDarkTheme;
        LinearLayout box = new LinearLayout(activity);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(16), dp(10), dp(16), dp(16));

        // ======================== 1. ПОДКЛЮЧЕНИЕ И КЭШ ========================
        box.addView(NativeModalStyler.createSectionTitle(activity, dark, "Подключение и кэш"));
        LinearLayout connCard = NativeModalStyler.createCard(activity, dark);

        final TextView srvInfo = NativeModalStyler.createHint(activity, dark, formatServerStatusLabel());
        srvInfo.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
        connCard.addView(srvInfo);
        activeSettingsServerInfoTv = srvInfo;

        Button scanSrvBtn = NativeModalStyler.createActionBtn(activity, dark, "🔍 Найти сервер в сети", "blue");
        scanSrvBtn.setOnClickListener(v -> host.onScanServerInNetwork());
        LinearLayout.LayoutParams fullBtnLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        fullBtnLp.topMargin = dp(6);
        fullBtnLp.bottomMargin = dp(8);
        connCard.addView(scanSrvBtn, fullBtnLp);

        connCard.addView(NativeModalStyler.createDivider(activity, dark));

        final TextView authInfoTv = new TextView(activity);
        authInfoTv.setTextColor(NativeModalStyler.textPrimary(dark));
        authInfoTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
        Runnable updateAuthText = () -> {
            String st = engine.auth.status != null ? engine.auth.status : "unregistered";
            String stRu = "approved".equals(st) ? "✅ Одобрен"
                    : "pending".equals(st) ? "⏳ На проверке"
                    : "blocked".equals(st) ? "⛔ Заблокирован"
                    : "rejected".equals(st) ? "❌ Отклонён" : "⚪ Не зарегистрирован";
            String emp = (engine.auth.employeeName != null && !engine.auth.employeeName.isEmpty())
                    ? (" • " + engine.auth.employeeName) : "";
            String dep = (engine.auth.department != null && !engine.auth.department.isEmpty())
                    ? (" (" + engine.auth.department + ")") : "";
            authInfoTv.setText("Доступ сотрудника: " + stRu + emp + dep);
        };
        updateAuthText.run();
        connCard.addView(authInfoTv);

        LinearLayout connRow2 = new LinearLayout(activity);
        connRow2.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams cr2Lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        cr2Lp.topMargin = dp(8);

        Button checkAuthBtn = NativeModalStyler.createActionBtn(activity, dark, "🔐 Проверить доступ", "neutral");
        checkAuthBtn.setOnClickListener(v -> {
            showToast("Проверка доступа...");
            ioPool.execute(() -> {
                engine.verifyAccessBlocking();
                postToUi(() -> {
                    updateAuthText.run();
                    updateAuthOverlayState();
                    showToast("Статус доступа обновлён");
                });
            });
        });
        LinearLayout.LayoutParams halfLeftLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        halfLeftLp.rightMargin = dp(6);
        connRow2.addView(checkAuthBtn, halfLeftLp);

        Button clearCacheBtn = NativeModalStyler.createActionBtn(activity, dark, "🗑 Сбросить кэш", "warning");
        clearCacheBtn.setOnClickListener(v -> {
            engine.clearBlocksDiskCache();
            triggerDataRefresh(true);
            showToast("Кэш смен очищен, идёт загрузка...");
        });
        connRow2.addView(clearCacheBtn, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        connCard.addView(connRow2, cr2Lp);
        box.addView(connCard);

        // ======================== 2. ОТОБРАЖЕНИЕ ========================
        box.addView(NativeModalStyler.createSectionTitle(activity, dark, "Отображение"));
        LinearLayout dispCard = NativeModalStyler.createCard(activity, dark);

        final Switch swAutoTheme = NativeModalStyler.addSwitchRow(dispCard, activity, dark,
                "Автотема по времени суток", "Утром, днём и вечером — светлая, ночью — тёмная", engine.settings.autoThemeByTime);
        dispCard.addView(NativeModalStyler.createDivider(activity, dark));
        final Switch swDark = NativeModalStyler.addSwitchRow(dispCard, activity, dark,
                "Тёмная тема оформления", "Ручной выбор (отключает автотему)", isDarkTheme);
        swDark.setOnCheckedChangeListener((buttonView, isChecked) -> {
            if (swAutoTheme.isChecked()) swAutoTheme.setChecked(false);
        });
        dispCard.addView(NativeModalStyler.createDivider(activity, dark));
        final Switch swChart = NativeModalStyler.addSwitchRow(dispCard, activity, dark,
                "График загрузки линии", "Отображать кривую условных окон над плитками", engine.settings.showChart);
        dispCard.addView(NativeModalStyler.createDivider(activity, dark));
        final Switch swAutoScroll = NativeModalStyler.addSwitchRow(dispCard, activity, dark,
                "Автопрокрутка к актуальной смене", "Автоматически подводить экран к сегодняшнему дню", engine.settings.autoScrollTiles);
        dispCard.addView(NativeModalStyler.createDivider(activity, dark));

        dispCard.addView(NativeModalStyler.createFieldLabel(activity, dark, "Масштаб интерфейса (50–200%)"));
        LinearLayout scaleRow = new LinearLayout(activity);
        scaleRow.setOrientation(LinearLayout.HORIZONTAL);
        scaleRow.setGravity(Gravity.CENTER_VERTICAL);

        final EditText edScale = NativeModalStyler.createInput(activity, dark, "100",
                String.valueOf(engine.settings.scalePercent), InputType.TYPE_CLASS_NUMBER);
        edScale.setGravity(Gravity.CENTER);

        Button btnScaleMinus = NativeModalStyler.createActionBtn(activity, dark, " − ", "neutral");
        btnScaleMinus.setOnClickListener(v -> {
            int cur = parseIntOr(edScale.getText().toString(), 100, 50, 200);
            edScale.setText(String.valueOf(Math.max(50, cur - 10)));
        });
        Button btnScalePlus = NativeModalStyler.createActionBtn(activity, dark, " + ", "neutral");
        btnScalePlus.setOnClickListener(v -> {
            int cur = parseIntOr(edScale.getText().toString(), 100, 50, 200);
            edScale.setText(String.valueOf(Math.min(200, cur + 10)));
        });

        scaleRow.addView(btnScaleMinus, new LinearLayout.LayoutParams(dp(56), ViewGroup.LayoutParams.WRAP_CONTENT));
        LinearLayout.LayoutParams scMidLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        scMidLp.leftMargin = dp(8);
        scMidLp.rightMargin = dp(8);
        scaleRow.addView(edScale, scMidLp);
        scaleRow.addView(btnScalePlus, new LinearLayout.LayoutParams(dp(56), ViewGroup.LayoutParams.WRAP_CONTENT));
        dispCard.addView(scaleRow);

        // Все 4 размера шрифтов карточек (8–40)
        dispCard.addView(NativeModalStyler.createDivider(activity, dark));
        dispCard.addView(NativeModalStyler.createFieldLabel(activity, dark, "Размеры шрифтов карточек (8–40)"));

        final EditText edFontDate = NativeModalStyler.createInput(activity, dark, "20",
                String.valueOf(engine.settings.fontDateTitle), InputType.TYPE_CLASS_NUMBER);
        final EditText edFontWeekday = NativeModalStyler.createInput(activity, dark, "17",
                String.valueOf(engine.settings.fontWeekday), InputType.TYPE_CLASS_NUMBER);
        final EditText edFontLine = NativeModalStyler.createInput(activity, dark, "13",
                String.valueOf(engine.settings.fontLineName), InputType.TYPE_CLASS_NUMBER);
        final EditText edFontCount = NativeModalStyler.createInput(activity, dark, "18",
                String.valueOf(engine.settings.fontCountValue), InputType.TYPE_CLASS_NUMBER);

        dispCard.addView(makeTwoColFieldRow(dark, "Дата смены", edFontDate, "День недели", edFontWeekday));
        dispCard.addView(makeTwoColFieldRow(dark, "Линия", edFontLine, "Счётчики / окна", edFontCount));

        // Поворот экрана Android TV (только для ТВ)
        final Switch swPhysDpad;
        if (isTvDevice) {
            dispCard.addView(NativeModalStyler.createDivider(activity, dark));
            dispCard.addView(NativeModalStyler.createFieldLabel(activity, dark, "Поворот экрана Android TV"));
            LinearLayout rotRow = new LinearLayout(activity);
            rotRow.setOrientation(LinearLayout.HORIZONTAL);
            int curRot = host.getTvRotationDegrees();
            int[] rots = {0, 90, 180, 270};
            for (int rIdx = 0; rIdx < rots.length; rIdx++) {
                final int deg = rots[rIdx];
                Button rb = NativeModalStyler.createActionBtn(activity, dark,
                        deg + "°" + (deg == curRot ? " ✓" : ""),
                        deg == curRot ? "primary" : "neutral");
                rb.setOnClickListener(v -> host.onTvRotationRequested(deg));
                LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
                if (rIdx < rots.length - 1) rlp.rightMargin = dp(6);
                rotRow.addView(rb, rlp);
            }
            dispCard.addView(rotRow);
            swPhysDpad = NativeModalStyler.addSwitchRow(dispCard, activity, dark,
                    "Физический D-pad при повороте", "Поворачивать стрелки пульта вместе с экраном",
                    host.isTvDpadPhysical());
        } else {
            swPhysDpad = null;
        }
        box.addView(dispCard);

        // ======================== 3. ЛИНИИ И УВЕДОМЛЕНИЯ ========================
        box.addView(NativeModalStyler.createSectionTitle(activity, dark, "Линии и уведомления"));
        LinearLayout linesCard = NativeModalStyler.createCard(activity, dark);

        final Switch swAutoSwitch = NativeModalStyler.addSwitchRow(linesCard, activity, dark,
                "Автопереключение линий", "Циклический показ всех настроенных линий", engine.settings.autoSwitchEnabled);
        linesCard.addView(NativeModalStyler.createDivider(activity, dark));

        final EditText edSwitchSec = NativeModalStyler.createInput(activity, dark, "30",
                String.valueOf(engine.settings.switchIntervalSec), InputType.TYPE_CLASS_NUMBER);
        final EditText edLimit = NativeModalStyler.createInput(activity, dark, "20",
                String.valueOf(engine.settings.blockLimit), InputType.TYPE_CLASS_NUMBER);
        linesCard.addView(makeTwoColFieldRow(dark, "Интервал линий (5–3600с)", edSwitchSec, "Лимит смен (1–200)", edLimit));

        linesCard.addView(NativeModalStyler.createDivider(activity, dark));
        final Switch swNotifyNewDay = NativeModalStyler.addSwitchRow(linesCard, activity, dark,
                "Уведомления о новых сменах", "Фоновая проверка появления свежих смен",
                prefs.getBoolean(NewDayWorker.KEY_NOTIFY_ENABLED, true));

        final EditText[] edLineNames = new EditText[TvDataEngine.LINE_COUNT];
        final EditText[] edLineDirs = new EditText[TvDataEngine.LINE_COUNT];

        Button autoFindBtn = NativeModalStyler.createActionBtn(activity, dark, "🔍 Автопоиск папок линий", "neutral");
        autoFindBtn.setOnClickListener(v -> {
            showToast("Автопоиск папок линий...");
            ioPool.execute(() -> {
                boolean ok = engine.forceLoadFromYandexBlocking(true);
                postToUi(() -> {
                    for (int i = 0; i < TvDataEngine.LINE_COUNT; i++) {
                        if (edLineDirs[i] != null) edLineDirs[i].setText(engine.settings.lineDirs[i]);
                    }
                    if (ok) {
                        renderLineTabs();
                        renderActiveLineContent(true);
                        showToast("✅ Папки линий найдены и обновлены");
                    } else {
                        showToast("⚠ Не удалось автоматически найти папки");
                    }
                });
            });
        });
        LinearLayout.LayoutParams afLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        afLp.topMargin = dp(8);
        linesCard.addView(autoFindBtn, afLp);
        box.addView(linesCard);

        // ======================== 4. О ПРИЛОЖЕНИИ МСК-ТЕХНОЛОГИИ ========================
        box.addView(NativeModalStyler.createSectionTitle(activity, dark, "О приложении МСК-Технологии"));
        LinearLayout aboutCard = NativeModalStyler.createCard(activity, dark);

        LinearLayout aboutBtns = new LinearLayout(activity);
        aboutBtns.setOrientation(LinearLayout.HORIZONTAL);
        Button fbBtn = NativeModalStyler.createActionBtn(activity, dark, "💬 Предложения", "primary");
        fbBtn.setOnClickListener(v -> openFeedbackDialog());
        LinearLayout.LayoutParams abLeft = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        abLeft.rightMargin = dp(8);
        aboutBtns.addView(fbBtn, abLeft);

        Button eduBtn = NativeModalStyler.createActionBtn(activity, dark, "🎓 Обучение", "blue");
        eduBtn.setOnClickListener(v -> openOnboardingDialog());
        aboutBtns.addView(eduBtn, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        aboutCard.addView(aboutBtns);

        Button updBtn = NativeModalStyler.createActionBtn(activity, dark, "⬇ Проверить обновления (GitHub)", "success");
        updBtn.setOnClickListener(v -> host.onCheckUpdateManual());
        LinearLayout.LayoutParams updLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        updLp.topMargin = dp(8);
        aboutCard.addView(updBtn, updLp);

        aboutCard.addView(NativeModalStyler.createDivider(activity, dark));

        final LinearLayout devSection = new LinearLayout(activity);
        devSection.setOrientation(LinearLayout.VERTICAL);
        devSection.setVisibility(View.GONE);

        TextView verView = new TextView(activity);
        verView.setText("Версия: " + host.getFormattedAppVersion()
                + (isTvDevice ? "  •  Нативный Android TV" : "  •  Нативный мобильный"));
        verView.setTextColor(NativeModalStyler.textMuted(dark));
        verView.setTypeface(Typeface.DEFAULT_BOLD);
        verView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.8f);
        verView.setPadding(dp(4), dp(6), dp(4), dp(4));
        verView.setClickable(true);
        verView.setFocusable(true);
        verView.setOnClickListener(v -> {
            if (devSection.getVisibility() == View.VISIBLE) return;
            long now = System.currentTimeMillis();
            if (now - lastDevTapMs > 2500L) devVersionTapCount = 0;
            lastDevTapMs = now;
            devVersionTapCount++;
            if (devVersionTapCount >= 6) {
                devVersionTapCount = 0;
                promptDevPin(() -> devSection.setVisibility(View.VISIBLE));
            } else if (devVersionTapCount >= 3) {
                showToast("Скрытые настройки: ещё " + (6 - devVersionTapCount));
            }
        });
        aboutCard.addView(verView);
        box.addView(aboutCard);

        // ======================== 5. СКРЫТЫЕ НАСТРОЙКИ (ПИН 1502) ========================
        devSection.addView(NativeModalStyler.createSectionTitle(activity, dark, "🔐 Скрытые инженерные настройки"));
        LinearLayout devCard = NativeModalStyler.createCard(activity, dark);
        GradientDrawable devBg = new GradientDrawable();
        devBg.setCornerRadius(dp(13));
        devBg.setColor(NativeModalStyler.cardBg(dark));
        devBg.setStroke(dp(1), Color.parseColor("#F59E0B"));
        devCard.setBackground(devBg);

        // 5.0 Ручная настройка адреса сервера
        Button srvBtn = NativeModalStyler.createActionBtn(activity, dark, "📡 Настроить адрес сервера", "blue");
        srvBtn.setOnClickListener(v -> host.onOpenServerDialog());
        LinearLayout.LayoutParams devSrvLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        devSrvLp.bottomMargin = dp(8);
        devCard.addView(srvBtn, devSrvLp);
        devCard.addView(NativeModalStyler.createDivider(activity, dark));

        // 5.1 Яндекс.Диск
        final Switch swYandex = NativeModalStyler.addSwitchRow(devCard, activity, dark,
                "Яндекс.Диск синхронизация", "Загрузка app:/cache.json и архивов чертежей",
                engine.isYandexEnabled());
        devCard.addView(NativeModalStyler.createFieldLabel(activity, dark, "OAuth-токен Яндекс.Диска"));
        final EditText edYandexToken = NativeModalStyler.createInput(activity, dark, "OAuth-токен...",
                engine.getYandexToken(),
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        devCard.addView(edYandexToken);

        LinearLayout ydBtns = new LinearLayout(activity);
        ydBtns.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams ydRowLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        ydRowLp.topMargin = dp(6);

        final boolean[] tokenVisible = {false};
        final Button btnToggleToken = NativeModalStyler.createActionBtn(activity, dark, "👁 Показать", "neutral");
        btnToggleToken.setOnClickListener(v -> {
            tokenVisible[0] = !tokenVisible[0];
            edYandexToken.setInputType(tokenVisible[0]
                    ? (InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD)
                    : (InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD));
            edYandexToken.setSelection(edYandexToken.getText().length());
            btnToggleToken.setText(tokenVisible[0] ? "🙈 Скрыть" : "👁 Показать");
        });
        LinearLayout.LayoutParams ydLeft = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        ydLeft.rightMargin = dp(6);
        ydBtns.addView(btnToggleToken, ydLeft);

        Button btnYdNow = NativeModalStyler.createActionBtn(activity, dark, "☁ Загрузить сейчас", "blue");
        btnYdNow.setOnClickListener(v -> {
            prefs.edit()
                    .putBoolean(NewDayWorker.KEY_YANDEX_ENABLED, swYandex.isChecked())
                    .putString(NewDayWorker.KEY_YANDEX_TOKEN, edYandexToken.getText().toString().trim())
                    .apply();
            showToast("Загрузка с Яндекс.Диска...");
            ioPool.execute(() -> {
                boolean ok = engine.forceLoadFromYandexBlocking(false);
                postToUi(() -> {
                    if (ok) {
                        renderLineTabs();
                        renderActiveLineContent(true);
                        showToast("✅ Данные с Яндекс.Диска загружены");
                    } else {
                        showToast("⚠ Ошибка загрузки с Яндекс.Диска");
                    }
                });
            });
        });
        ydBtns.addView(btnYdNow, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        devCard.addView(ydBtns, ydRowLp);

        devCard.addView(NativeModalStyler.createDivider(activity, dark));

        // 5.2 Open-Meteo статус и проверка
        final TextView weatherInfoTv = NativeModalStyler.createHint(activity, dark,
                "Open-Meteo (Саратов): " + engine.weather.conditionRu
                        + (engine.weather.tempC != null ? (", " + engine.weather.tempC + "°C") : "")
                        + "  •  Дней в прогнозе: " + engine.dailyWeatherByDate.size());
        weatherInfoTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        devCard.addView(weatherInfoTv);

        Button btnCheckWeather = NativeModalStyler.createActionBtn(activity, dark, "🌤 Проверить связь Open-Meteo", "neutral");
        btnCheckWeather.setOnClickListener(v -> {
            showToast("Запрос погоды Open-Meteo...");
            ioPool.execute(() -> {
                boolean ok = engine.fetchSaratovWeatherBlocking();
                postToUi(() -> {
                    weatherInfoTv.setText("Open-Meteo (Саратов): " + engine.weather.conditionRu
                            + (engine.weather.tempC != null ? (", " + engine.weather.tempC + "°C") : "")
                            + "  •  Дней в прогнозе: " + engine.dailyWeatherByDate.size());
                    if (ok) {
                        updateWeatherAndHolidayUi();
                        showToast("✅ Open-Meteo доступен (" + engine.dailyWeatherByDate.size() + " дн.)");
                    } else {
                        showToast("⚠ Нет ответа от Open-Meteo");
                    }
                });
            });
        });
        devCard.addView(btnCheckWeather, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        devCard.addView(NativeModalStyler.createDivider(activity, dark));

        // 5.3 Идентификатор устройства + отправка метки
        TextView cidTv = NativeModalStyler.createHint(activity, dark, "ID устройства: " + engine.getClientId());
        cidTv.setTypeface(Typeface.MONOSPACE);
        devCard.addView(cidTv);

        Button btnPresence = NativeModalStyler.createActionBtn(activity, dark, "📡 Отправить метку на сервер", "neutral");
        btnPresence.setOnClickListener(v -> {
            showToast("Отправка метки...");
            ioPool.execute(() -> {
                String err = engine.sendUserPresenceBlocking(host.getFormattedAppVersion());
                postToUi(() -> showToast(err.isEmpty() ? "✅ Метка устройства отправлена" : ("⚠ " + err)));
            });
        });
        devCard.addView(btnPresence, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        devCard.addView(NativeModalStyler.createDivider(activity, dark));

        // 5.4 Интервал обновления с сервера
        devCard.addView(NativeModalStyler.createFieldLabel(activity, dark, "Интервал обновления с сервера (мин, 1–1440)"));
        final EditText edRefreshMin = NativeModalStyler.createInput(activity, dark, "10",
                String.valueOf(engine.settings.refreshIntervalMin), InputType.TYPE_CLASS_NUMBER);
        devCard.addView(edRefreshMin);

        devCard.addView(NativeModalStyler.createDivider(activity, dark));

        // 5.5 Ручная настройка имён и директорий/шаблонов линий 1–3
        devCard.addView(NativeModalStyler.createFieldLabel(activity, dark, "Названия и пути папок линий (1–3)"));
        for (int i = 0; i < TvDataEngine.LINE_COUNT; i++) {
            devCard.addView(NativeModalStyler.createHint(activity, dark, "Линия " + (i + 1) + " — название:"));
            edLineNames[i] = NativeModalStyler.createInput(activity, dark,
                    TvDataEngine.DEFAULT_LINE_NAMES[i], engine.settings.lineNames[i], InputType.TYPE_CLASS_TEXT);
            devCard.addView(edLineNames[i]);

            devCard.addView(NativeModalStyler.createHint(activity, dark, "Линия " + (i + 1) + " — папка/шаблон:"));
            edLineDirs[i] = NativeModalStyler.createInput(activity, dark,
                    "Автопоиск (или путь папки)", engine.settings.lineDirs[i], InputType.TYPE_CLASS_TEXT);
            devCard.addView(edLineDirs[i]);
        }

        devCard.addView(NativeModalStyler.createDivider(activity, dark));

        // 5.6 Веса калькулятора
        StringBuilder wsb = new StringBuilder("Веса калькулятора (синхронизируются с сервера):\n");
        for (int i = 0; i < TvDataEngine.LINE_COUNT; i++) {
            wsb.append(engine.getLineName(i)).append(": ")
                    .append(String.format(Locale.US, "Р=%.2f  С=%.2f  И=%.2f  З=%.2f",
                            engine.weights[i][0], engine.weights[i][1], engine.weights[i][2], engine.weights[i][3]))
                    .append('\n');
        }
        TextView wInfo = NativeModalStyler.createHint(activity, dark, wsb.toString().trim());
        wInfo.setTypeface(Typeface.MONOSPACE);
        devCard.addView(wInfo);

        devCard.addView(NativeModalStyler.createDivider(activity, dark));

        // 5.7 WebView fallback
        Button webFallbackBtn = NativeModalStyler.createActionBtn(activity, dark, "🌐 Переключиться на WebView-режим", "danger");
        webFallbackBtn.setOnClickListener(v -> host.onSwitchToWebViewMode());
        devCard.addView(webFallbackBtn, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        devSection.addView(devCard);
        box.addView(devSection);

        final Dialog[] dlgRef = new Dialog[1];
        Dialog dialog = NativeModalStyler.createBrandedModal(
                activity, dark, isTvDevice,
                isTvDevice ? "⚙ Настройки Android TV" : "⚙ Настройки",
                "МСК-Технологии • Мониторинг производства",
                box,
                "Сохранить",
                v -> {
                    engine.settings.autoThemeByTime = swAutoTheme.isChecked();
                    engine.updateTimeOfDayAndSeason();
                    boolean newDark = engine.settings.autoThemeByTime
                            ? "night".equals(engine.weather.timeOfDay)
                            : swDark.isChecked();
                    engine.settings.showChart = swChart.isChecked();
                    engine.settings.autoScrollTiles = swAutoScroll.isChecked();
                    engine.settings.autoSwitchEnabled = swAutoSwitch.isChecked();
                    engine.settings.switchIntervalSec = parseIntOr(edSwitchSec.getText().toString(), 30, 5, 3600);
                    engine.settings.blockLimit = parseIntOr(edLimit.getText().toString(), 20, 1, 200);
                    engine.settings.scalePercent = parseIntOr(edScale.getText().toString(), 100, 50, 200);
                    engine.settings.fontDateTitle = parseIntOr(edFontDate.getText().toString(), 20, 8, 40);
                    engine.settings.fontWeekday = parseIntOr(edFontWeekday.getText().toString(), 17, 8, 40);
                    engine.settings.fontLineName = parseIntOr(edFontLine.getText().toString(), 13, 8, 40);
                    engine.settings.fontCountValue = parseIntOr(edFontCount.getText().toString(), 18, 8, 40);

                    SharedPreferences.Editor pe = prefs.edit()
                            .putBoolean(NewDayWorker.KEY_NOTIFY_ENABLED, swNotifyNewDay.isChecked());

                    if (devSection.getVisibility() == View.VISIBLE) {
                        engine.settings.refreshIntervalMin = parseIntOr(edRefreshMin.getText().toString(), 10, 1, 1440);
                        for (int i = 0; i < TvDataEngine.LINE_COUNT; i++) {
                            if (edLineNames[i] != null) engine.settings.lineNames[i] = edLineNames[i].getText().toString().trim();
                            if (edLineDirs[i] != null) engine.settings.lineDirs[i] = edLineDirs[i].getText().toString().trim();
                        }
                        pe.putBoolean(NewDayWorker.KEY_YANDEX_ENABLED, swYandex.isChecked());
                        String tok = edYandexToken.getText().toString().trim();
                        if (!tok.isEmpty()) pe.putString(NewDayWorker.KEY_YANDEX_TOKEN, tok);
                    }
                    pe.apply();
                    engine.saveSettings();
                    if (swPhysDpad != null) {
                        host.setTvDpadPhysical(swPhysDpad.isChecked());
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
                    if (dlgRef[0] != null) dlgRef[0].dismiss();
                    showToast("✅ Настройки сохранены");
                },
                "Отмена", null,
                null, null
        );
        dlgRef[0] = dialog;
        dialog.setOnDismissListener(d -> {
            if (activeSettingsServerInfoTv == srvInfo) {
                activeSettingsServerInfoTv = null;
            }
        });
        dialog.show();
    }

    private LinearLayout makeTwoColFieldRow(boolean dark, String label1, EditText ed1, String label2, EditText ed2) {
        LinearLayout row = new LinearLayout(activity);
        row.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rlp.bottomMargin = dp(6);
        row.setLayoutParams(rlp);

        LinearLayout c1 = new LinearLayout(activity);
        c1.setOrientation(LinearLayout.VERTICAL);
        c1.addView(NativeModalStyler.createHint(activity, dark, label1));
        c1.addView(ed1);
        LinearLayout.LayoutParams c1Lp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        c1Lp.rightMargin = dp(8);
        row.addView(c1, c1Lp);

        LinearLayout c2 = new LinearLayout(activity);
        c2.setOrientation(LinearLayout.VERTICAL);
        c2.addView(NativeModalStyler.createHint(activity, dark, label2));
        c2.addView(ed2);
        row.addView(c2, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        return row;
    }

    private void promptDevPin(final Runnable onUnlocked) {
        final boolean dark = isDarkTheme;
        LinearLayout root = new LinearLayout(activity);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(16), dp(14), dp(16), dp(14));

        root.addView(NativeModalStyler.createFieldLabel(activity, dark, "Введите ПИН-код администратора"));
        final EditText pin = NativeModalStyler.createInput(activity, dark, "••••", "",
                InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_VARIATION_PASSWORD);
        pin.setGravity(Gravity.CENTER);
        root.addView(pin);

        final Dialog[] dlgRef = new Dialog[1];
        Dialog dialog = NativeModalStyler.createBrandedModal(
                activity, dark, isTvDevice,
                "🔐 Скрытые настройки",
                "Доступ только для инженеров и администраторов",
                root,
                "Открыть",
                v -> {
                    if (DEV_PIN.equals(pin.getText().toString().trim())) {
                        if (dlgRef[0] != null) dlgRef[0].dismiss();
                        onUnlocked.run();
                        showToast("🔐 Скрытые настройки открыты");
                    } else {
                        showToast("Неверный пароль");
                    }
                },
                "Отмена", null,
                null, null
        );
        dlgRef[0] = dialog;
        dialog.show();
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
            if (bcUserExpandedFullscreen && !engine.broadcast.fullscreen) {
                setUserBroadcastFullscreen(false);
            } else {
                dismissFullscreenBroadcast();
            }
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
            setFocusTarget(pickDefaultFocus(items), scroll, scroll);
        } else {
            refreshFocusVisuals();
        }
    }

    private void setFocusTarget(View target, boolean scroll) {
        setFocusTarget(target, scroll, true);
    }

    private void setFocusTarget(View target, boolean scroll, boolean wakeCursor) {
        focusedView = target;
        if (isTvDevice && wakeCursor) {
            focusIdleHidden = false;
            scheduleFocusIdleHide();
        }
        refreshFocusVisuals();
        if (scroll && target != null) {
            smoothScrollToView(target);
        }
    }

    private void scheduleFocusIdleHide() {
        if (!isTvDevice) return;
        mainHandler.removeCallbacks(hideFocusIdleRunnable);
        mainHandler.postDelayed(hideFocusIdleRunnable, TV_FOCUS_IDLE_MS);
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
        scheduleFocusIdleHide();
    }

    private void showToast(String msg) {
        if (toastPill == null || msg == null) return;
        postToUi(() -> {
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

    private static String formatDisplayFileName(String raw) {
        if (raw == null) return "";
        String cleaned = raw.trim().replaceAll("(?i)\\.csv$", "");
        cleaned = cleaned.replace('_', ' ').replaceAll("\\s{2,}", " ").trim();
        return cleaned.isEmpty() ? raw.trim() : cleaned;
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
