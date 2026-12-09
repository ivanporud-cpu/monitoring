package com.production.monitoring;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * Нативная карточка смены в виде ПВХ-рамы окна (по подобию чертежей визуализатора) для Android TV.
 * Рендерится напрямую на GPU Skia/OpenGL:
 * - Профиль ПВХ с фаской, 45° сварными швами (белый / графитовый / ламинация под дерево)
 * - Штапик, чёрный резиновый уплотнитель EPDM, дистанционная рамка
 * - Стеклопакет с плавно движущимися диагональными бликами стекла (общая фаза 60 FPS)
 * - Горизонтальный импост-перемычка между шапкой смены и показателями
 */
public class TvWindowTileView extends LinearLayout {

    private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint strokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint reflectPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint woodLinePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Matrix reflectMatrix = new Matrix();
    private final RectF outerRect = new RectF();
    private final RectF beadRect = new RectF();
    private final RectF glassRect = new RectF();
    private final Path glassClipPath = new Path();

    private Shader cachedFrameShader;
    private Shader cachedBeadShader;
    private Shader cachedGlassShader;
    private Shader cachedReflectShader;
    private int cachedShaderW = -1;
    private int cachedShaderH = -1;
    private boolean cachedDark = false;
    private boolean cachedLaminated = false;
    private String cachedTod = "";
    private String cachedWeather = "";

    private boolean darkTheme = false;
    private boolean laminated = false;
    private boolean tvFocused = false;
    private float reflectPhase = 0f;
    private float phaseOffset = 0f;
    private float weatherAnimSec = 0f;
    private String weatherCond = "clear";
    private String weatherTimeOfDay = "day";
    private String weatherHoliday = "none";
    private int weatherWindMs = 0;
    private double weatherMoonPhase = 0.5;
    private final Paint weatherPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint weatherStrokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF weatherOval = new RectF();
    private final Path moonPath = new Path();
    private final Path snowCapPath = new Path();

    private final LinearLayout topSection;
    private final View impostBarView;
    private final LinearLayout bodySection;
    private final TextView titleView;
    private final TextView lineBadgeView;
    private final TextView weekdayBadgeView;
    private final TextView[] rowLabelViews = new TextView[5];
    private final TextView[] rowValueViews = new TextView[5];
    private final View[] rowDividers = new View[4];

    private TvDataEngine.ShiftBlock boundBlock;
    private final float density;

    public TvWindowTileView(Context context) {
        super(context);
        this.density = context.getResources().getDisplayMetrics().density;
        setOrientation(VERTICAL);
        setWillNotDraw(false);
        setClickable(true);
        setFocusable(true);
        setClipToPadding(false);

        strokePaint.setStyle(Paint.Style.STROKE);
        woodLinePaint.setStyle(Paint.Style.STROKE);
        woodLinePaint.setStrokeWidth(Math.max(1f, density));
        weatherStrokePaint.setStyle(Paint.Style.STROKE);
        weatherStrokePaint.setStrokeCap(Paint.Cap.ROUND);

        int outerPad = dp(13);
        setPadding(outerPad, outerPad, outerPad, outerPad);

        // Верхняя фрамуга (дата и день недели на первой строке; название линии на второй строке)
        topSection = new LinearLayout(context);
        topSection.setOrientation(VERTICAL);
        topSection.setPadding(dp(12), dp(10), dp(12), dp(9));

        LinearLayout titleRow = new LinearLayout(context);
        titleRow.setOrientation(HORIZONTAL);
        titleRow.setGravity(Gravity.CENTER_VERTICAL);

        titleView = new TextView(context);
        titleView.setTypeface(Typeface.DEFAULT_BOLD);
        titleView.setSingleLine(true);
        titleView.setEllipsize(TextUtils.TruncateAt.END);
        LayoutParams titleLp = new LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f);
        titleRow.addView(titleView, titleLp);

        weekdayBadgeView = new TextView(context);
        weekdayBadgeView.setTypeface(Typeface.DEFAULT_BOLD);
        weekdayBadgeView.setTextColor(Color.WHITE);
        weekdayBadgeView.setPadding(dp(10), dp(3), dp(10), dp(3));
        weekdayBadgeView.setSingleLine(true);
        LayoutParams weekdayLp = new LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT);
        weekdayLp.leftMargin = dp(8);
        titleRow.addView(weekdayBadgeView, weekdayLp);

        topSection.addView(titleRow, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));

        lineBadgeView = new TextView(context);
        lineBadgeView.setTypeface(Typeface.DEFAULT_BOLD);
        lineBadgeView.setTextColor(Color.WHITE);
        lineBadgeView.setPadding(dp(10), dp(3), dp(10), dp(3));
        lineBadgeView.setSingleLine(true);
        lineBadgeView.setEllipsize(TextUtils.TruncateAt.END);
        LayoutParams lineLp = new LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT);
        lineLp.topMargin = dp(7);
        topSection.addView(lineBadgeView, lineLp);

        addView(topSection, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));

        // Горизонтальный ПВХ импост-перемычка
        impostBarView = new View(context);
        addView(impostBarView, new LayoutParams(LayoutParams.MATCH_PARENT, dp(8)));

        // Основная часть стеклопакета (показатели смены)
        bodySection = new LinearLayout(context);
        bodySection.setOrientation(VERTICAL);
        bodySection.setPadding(dp(12), dp(7), dp(12), dp(10));

        String[] labels = new String[]{
                "Импостов:", "Створки:", "Рамы:", "Контуров:", "Условные окна:"
        };
        for (int i = 0; i < 5; i++) {
            LinearLayout row = new LinearLayout(context);
            row.setOrientation(HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(dp(2), dp(5), dp(2), dp(5));

            TextView lbl = new TextView(context);
            lbl.setText(labels[i]);
            rowLabelViews[i] = lbl;
            row.addView(lbl, new LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f));

            TextView val = new TextView(context);
            val.setTypeface(Typeface.DEFAULT_BOLD);
            val.setGravity(Gravity.END);
            rowValueViews[i] = val;
            row.addView(val, new LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT));

            bodySection.addView(row, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));

            if (i < 4) {
                View div = new View(context);
                rowDividers[i] = div;
                bodySection.addView(div, new LayoutParams(LayoutParams.MATCH_PARENT, Math.max(1, dp(1))));
            }
        }
        addView(bodySection, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));
        applyTypography(20, 17, 13, 18, 100);
        applyStyleColors();
    }

    private int dp(int v) {
        return Math.round(v * density);
    }

    private float dp(float v) {
        return v * density;
    }

    private float dp(float v) {
        return v * density;
    }

    public void setPhaseOffset(float offset) {
        this.phaseOffset = offset;
    }

    public void setReflectPhase(float phase01) {
        this.reflectPhase = phase01;
        invalidate();
    }

    public void setWeatherContext(String cond, String tod, String holiday, int windMs) {
        setWeatherContext(cond, tod, holiday, windMs, this.weatherMoonPhase);
    }

    public void setWeatherContext(String cond, String tod, String holiday, int windMs, double moonPhase01) {
        String nextCond = cond != null ? cond : "clear";
        String nextTod = tod != null ? tod : "day";
        String nextHol = holiday != null ? holiday : "none";
        double nextMoon = ((moonPhase01 % 1.0) + 1.0) % 1.0;
        boolean visualChanged = !nextCond.equals(this.weatherCond)
                || !nextTod.equals(this.weatherTimeOfDay)
                || !nextHol.equals(this.weatherHoliday)
                || Math.abs(nextMoon - this.weatherMoonPhase) > 0.01;
        this.weatherCond = nextCond;
        this.weatherTimeOfDay = nextTod;
        this.weatherHoliday = nextHol;
        this.weatherWindMs = Math.max(0, windMs);
        this.weatherMoonPhase = nextMoon;
        if (visualChanged) {
            cachedShaderW = -1;
            applyStyleColors();
            invalidate();
        }
    }

    public void setAnimationFrame(float phase01, float animSec) {
        this.reflectPhase = phase01;
        this.weatherAnimSec = animSec;
        invalidate();
    }

    public void setCompactMode(boolean compact) {
        int outerPad = dp(compact ? 10 : 13);
        setPadding(outerPad, outerPad, outerPad, outerPad);
        topSection.setPadding(dp(10), dp(compact ? 6 : 10), dp(10), dp(compact ? 5 : 9));
        bodySection.setPadding(dp(10), dp(compact ? 4 : 7), dp(10), dp(compact ? 6 : 10));
        int rowPadV = dp(compact ? 3 : 5);
        for (int i = 0; i < bodySection.getChildCount(); i++) {
            View child = bodySection.getChildAt(i);
            if (child instanceof LinearLayout) {
                child.setPadding(dp(2), rowPadV, dp(2), rowPadV);
            }
        }
        LayoutParams impLp = (LayoutParams) impostBarView.getLayoutParams();
        if (impLp != null) {
            impLp.height = dp(compact ? 6 : 8);
            impostBarView.setLayoutParams(impLp);
        }
    }

    public TvDataEngine.ShiftBlock getBoundBlock() {
        return boundBlock;
    }

    public void setTvFocused(boolean focused, boolean animate) {
        if (this.tvFocused == focused) return;
        this.tvFocused = focused;
        float targetScale = focused ? 1.024f : 1.0f;
        if (animate) {
            animate().scaleX(targetScale).scaleY(targetScale).setDuration(140L).start();
        } else {
            setScaleX(targetScale);
            setScaleY(targetScale);
        }
        setElevation(focused ? dp(14) : dp(6));
        invalidate();
    }

    public void applyTypography(int dateSp, int weekdaySp, int lineSp, int valueSp, int scalePct) {
        float sc = Math.max(0.55f, Math.min(1.85f, scalePct / 100f));
        titleView.setTextSize(TypedValue.COMPLEX_UNIT_SP, Math.max(12f, dateSp * sc));
        float wdSp = Math.max(11f, weekdaySp * sc);
        float lnSp = Math.max(10f, (lineSp == 13 ? weekdaySp : lineSp) * sc);
        weekdayBadgeView.setTextSize(TypedValue.COMPLEX_UNIT_SP, wdSp);
        lineBadgeView.setTextSize(TypedValue.COMPLEX_UNIT_SP, lnSp);
        float rowLblSp = Math.max(11f, (valueSp - 2f) * sc);
        float rowValSp = Math.max(12f, valueSp * sc);
        for (int i = 0; i < 5; i++) {
            rowLabelViews[i].setTextSize(TypedValue.COMPLEX_UNIT_SP, rowLblSp);
            rowValueViews[i].setTextSize(TypedValue.COMPLEX_UNIT_SP, rowValSp);
        }
    }

    public void bind(TvDataEngine.ShiftBlock block, TvDataEngine.WindowCalcResult calc, boolean dark) {
        this.boundBlock = block;
        this.darkTheme = dark;
        this.laminated = block.isLaminated;

        titleView.setText(block.folderName != null ? block.folderName : "—");
        if (block.lineName != null && !block.lineName.isEmpty()) {
            lineBadgeView.setText(block.lineName);
            lineBadgeView.setVisibility(VISIBLE);
        } else {
            lineBadgeView.setVisibility(GONE);
        }
        boolean hasWd = block.fullWeekday != null && !block.fullWeekday.isEmpty();
        if (hasWd) {
            weekdayBadgeView.setText(block.fullWeekday);
            weekdayBadgeView.setVisibility(VISIBLE);
        } else {
            weekdayBadgeView.setVisibility(GONE);
        }
        LayoutParams lineLp = (LayoutParams) lineBadgeView.getLayoutParams();
        if (lineLp != null) {
            lineLp.leftMargin = hasWd ? dp(10) : 0;
            lineBadgeView.setLayoutParams(lineLp);
        }

        rowValueViews[0].setText(String.valueOf(block.imposts));
        rowValueViews[1].setText(String.valueOf(block.sashes));
        rowValueViews[2].setText(String.valueOf(block.frames));
        rowValueViews[3].setText(String.valueOf(calc.zap));
        rowValueViews[4].setText(String.valueOf(calc.windows));

        cachedShaderW = -1;
        applyStyleColors();
        invalidate();
    }

    private boolean isGlassSkyDark() {
        return darkTheme
                || "night".equals(weatherTimeOfDay)
                || "evening".equals(weatherTimeOfDay)
                || "storm".equals(weatherCond)
                || "hail".equals(weatherCond);
    }

    private void applyStyleColors() {
        boolean lightText = isGlassSkyDark();
        int titleCol = lightText ? Color.parseColor("#F8FBFF") : Color.parseColor("#0D1B2A");
        int shadowCol = lightText ? Color.argb(210, 4, 10, 22) : Color.argb(220, 255, 255, 255);
        float shR = Math.max(1.8f, density * 2.0f);
        titleView.setTextColor(titleCol);
        titleView.setShadowLayer(shR, 0f, density * 0.7f, shadowCol);

        GradientDrawable lineBg = new GradientDrawable();
        lineBg.setCornerRadius(dp(18));
        lineBg.setColor(darkTheme ? Color.parseColor("#8E44AD") : Color.parseColor("#6FA551"));
        lineBadgeView.setBackground(lineBg);

        GradientDrawable wdBg = new GradientDrawable();
        wdBg.setCornerRadius(dp(18));
        wdBg.setColor(darkTheme ? Color.parseColor("#3498DB") : Color.parseColor("#F69841"));
        weekdayBadgeView.setBackground(wdBg);

        int lblColor = lightText ? Color.parseColor("#E6F0FC") : Color.parseColor("#132338");
        int valColor = lightText ? Color.parseColor("#FFFFFF") : Color.parseColor("#081626");
        int divColor = lightText ? Color.argb(46, 186, 222, 255) : Color.argb(46, 18, 44, 74);
        for (int i = 0; i < 5; i++) {
            rowLabelViews[i].setTextColor(lblColor);
            rowLabelViews[i].setShadowLayer(shR, 0f, density * 0.6f, shadowCol);
            rowValueViews[i].setTextColor(valColor);
            rowValueViews[i].setShadowLayer(shR, 0f, density * 0.6f, shadowCol);
            if (i < 4) rowDividers[i].setBackgroundColor(divColor);
        }

        // Градиент 3D ПВХ импоста с верхней световой фаской
        int[] impColors;
        int impBorder;
        if (laminated) {
            impColors = darkTheme
                    ? new int[]{Color.parseColor("#8D593A"), Color.parseColor("#6B3F24"), Color.parseColor("#472613"), Color.parseColor("#231107")}
                    : new int[]{Color.parseColor("#A46D4A"), Color.parseColor("#7D4D2E"), Color.parseColor("#573018"), Color.parseColor("#31190B")};
            impBorder = Color.parseColor("#1A120D");
        } else if (darkTheme) {
            impColors = new int[]{Color.parseColor("#51627C"), Color.parseColor("#354358"), Color.parseColor("#1E2837"), Color.parseColor("#0D131D")};
            impBorder = Color.parseColor("#080C12");
        } else {
            impColors = new int[]{Color.WHITE, Color.parseColor("#F4F8FC"), Color.parseColor("#D6E0EC"), Color.parseColor("#AEB9C7")};
            impBorder = Color.parseColor("#1A1F26");
        }
        GradientDrawable impBg = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, impColors);
        impBg.setStroke(Math.max(1, dp(1)), impBorder);
        impostBarView.setBackground(impBg);
        impostBarView.setElevation(dp(3));
    }

    private void ensureShaders(int w, int h) {
        if (w <= 0 || h <= 0) return;
        if (w == cachedShaderW && h == cachedShaderH && darkTheme == cachedDark && laminated == cachedLaminated
                && weatherTimeOfDay.equals(cachedTod) && weatherCond.equals(cachedWeather)) {
            return;
        }
        cachedShaderW = w;
        cachedShaderH = h;
        cachedDark = darkTheme;
        cachedLaminated = laminated;
        cachedTod = weatherTimeOfDay;
        cachedWeather = weatherCond;

        if (laminated) {
            cachedFrameShader = new LinearGradient(
                    0, 0, w, h,
                    darkTheme
                            ? new int[]{Color.parseColor("#74472C"), Color.parseColor("#59341D"), Color.parseColor("#2C170B")}
                            : new int[]{Color.parseColor("#8B593A"), Color.parseColor("#6D4025"), Color.parseColor("#391E0F")},
                    new float[]{0f, 0.45f, 1f},
                    Shader.TileMode.CLAMP
            );
            cachedBeadShader = new LinearGradient(
                    0, 0, w, h,
                    darkTheme
                            ? new int[]{Color.parseColor("#653C24"), Color.parseColor("#341D0F")}
                            : new int[]{Color.parseColor("#7D4E31"), Color.parseColor("#462715")},
                    null,
                    Shader.TileMode.CLAMP
            );
        } else if (darkTheme) {
            cachedFrameShader = new LinearGradient(
                    0, 0, w, h,
                    new int[]{Color.parseColor("#3A4659"), Color.parseColor("#263142"), Color.parseColor("#141C28")},
                    new float[]{0f, 0.48f, 1f},
                    Shader.TileMode.CLAMP
            );
            cachedBeadShader = new LinearGradient(
                    0, 0, w, h,
                    new int[]{Color.parseColor("#313D4F"), Color.parseColor("#18202D")},
                    null,
                    Shader.TileMode.CLAMP
            );
        } else {
            cachedFrameShader = new LinearGradient(
                    0, 0, w, h,
                    new int[]{Color.WHITE, Color.parseColor("#EFF4F9"), Color.parseColor("#C6D0DC")},
                    new float[]{0f, 0.48f, 1f},
                    Shader.TileMode.CLAMP
            );
            cachedBeadShader = new LinearGradient(
                    0, 0, w, h,
                    new int[]{Color.parseColor("#F9FBFD"), Color.parseColor("#CED8E3")},
                    null,
                    Shader.TileMode.CLAMP
            );
        }

        // Небо за стеклом по реальному времени суток (утро / день / вечер / ночь) и погоде
        int[] glassCols;
        boolean darkSky = isGlassSkyDark();
        if ("night".equals(weatherTimeOfDay)) {
            glassCols = new int[]{
                    Color.parseColor("#11213C"),
                    Color.parseColor("#172C4E"),
                    Color.parseColor("#1D365C"),
                    Color.parseColor("#0C172B")
            };
        } else if ("storm".equals(weatherCond) || "hail".equals(weatherCond)) {
            glassCols = new int[]{
                    Color.parseColor("#243044"),
                    Color.parseColor("#2E3E56"),
                    Color.parseColor("#374A66"),
                    Color.parseColor("#1C2536")
            };
        } else if ("evening".equals(weatherTimeOfDay)) {
            glassCols = darkTheme
                    ? new int[]{Color.parseColor("#232B4C"), Color.parseColor("#473B63"), Color.parseColor("#754E61"), Color.parseColor("#262238")}
                    : new int[]{Color.parseColor("#354C7C"), Color.parseColor("#5B638E"), Color.parseColor("#A46E74"), Color.parseColor("#4A4462")};
        } else if ("morning".equals(weatherTimeOfDay)) {
            glassCols = darkTheme
                    ? new int[]{Color.parseColor("#182A46"), Color.parseColor("#233758"), Color.parseColor("#3C4260"), Color.parseColor("#142136")}
                    : new int[]{Color.parseColor("#8CA6C6"), Color.parseColor("#A8B9CE"), Color.parseColor("#D4C2B6"), Color.parseColor("#7D97B8")};
        } else if ("rain".equals(weatherCond) || "fog".equals(weatherCond) || "cloudy".equals(weatherCond)) {
            glassCols = darkTheme
                    ? new int[]{Color.parseColor("#1B2A3E"), Color.parseColor("#162336"), Color.parseColor("#21324A"), Color.parseColor("#121D2D")}
                    : new int[]{Color.parseColor("#DAE5F0"), Color.parseColor("#CDDCEB"), Color.parseColor("#DFE9F2"), Color.parseColor("#C2D4E6")};
        } else {
            // Ясный / переменный день
            glassCols = darkTheme
                    ? new int[]{Color.parseColor("#1A2C44"), Color.parseColor("#132136"), Color.parseColor("#1C314C"), Color.parseColor("#0E1929")}
                    : new int[]{Color.parseColor("#E7F4FC"), Color.parseColor("#D4EAF7"), Color.parseColor("#E5F3FB"), Color.parseColor("#C4E0F2")};
        }

        cachedGlassShader = new LinearGradient(
                0, 0, w, h,
                glassCols,
                new float[]{0f, 0.36f, 0.70f, 1f},
                Shader.TileMode.CLAMP
        );

        // Диагональные полосы блика стекла (перемещаются через reflectMatrix без пересоздания шейдера!)
        int c1 = darkSky ? Color.argb(46, 204, 236, 255) : Color.argb(145, 255, 255, 255);
        int c2 = darkSky ? Color.argb(18, 186, 228, 255) : Color.argb(56, 255, 255, 255);
        int c3 = darkSky ? Color.argb(34, 255, 255, 255) : Color.argb(110, 255, 255, 255);
        cachedReflectShader = new LinearGradient(
                0, 0, w * 1.6f, h * 0.65f,
                new int[]{0, 0, c1, c2, 0, 0, c3, 0, 0},
                new float[]{0f, 0.18f, 0.25f, 0.33f, 0.38f, 0.48f, 0.53f, 0.60f, 1f},
                Shader.TileMode.CLAMP
        );
    }

    @Override
    protected void onDraw(Canvas canvas) {
        int w = getWidth();
        int h = getHeight();
        if (w <= 0 || h <= 0) return;
        ensureShaders(w, h);

        float frameT = dp(10);
        float beadT = dp(4);
        float rOuter = dp(5);
        float rBead = dp(2);

        // 0. Объёмная 3D-экструзия рамы (нижняя/правая тень корпуса + нижний откос)
        fillPaint.setShader(null);
        fillPaint.setStyle(Paint.Style.FILL);
        fillPaint.setColor(darkTheme ? Color.argb(125, 2, 6, 14) : Color.argb(54, 15, 34, 58));
        outerRect.set(dp(3), dp(5), w - 0.5f, h);
        canvas.drawRoundRect(outerRect, rOuter, rOuter, fillPaint);

        fillPaint.setColor(laminated
                ? Color.parseColor("#261208")
                : (darkTheme ? Color.parseColor("#0C121D") : Color.parseColor("#8E9AA8")));
        outerRect.set(1.5f, dp(3), w - 1f, h - dp(1));
        canvas.drawRoundRect(outerRect, rOuter, rOuter, fillPaint);

        // 1. Внешний 3D ПВХ профиль рамы
        outerRect.set(1f, 1f, w - dp(2), h - dp(3));
        fillPaint.setShader(cachedFrameShader);
        canvas.drawRoundRect(outerRect, rOuter, rOuter, fillPaint);
        fillPaint.setShader(null);

        // Текстура древесины на ламинированной раме
        if (laminated) {
            woodLinePaint.setColor(darkTheme ? Color.argb(45, 24, 10, 4) : Color.argb(32, 40, 18, 7));
            int step = Math.max(4, dp(5));
            for (int x = step; x < w - dp(2); x += step) {
                canvas.drawLine(x, 2f, x, frameT, woodLinePaint);
                canvas.drawLine(x, h - dp(3) - frameT, x, h - dp(3), woodLinePaint);
            }
        }

        // Верхне-левая 3D фаска блика и нижне-правая грань тени профиля рамы
        strokePaint.setStrokeWidth(Math.max(1.2f, density * 1.3f));
        strokePaint.setColor(laminated
                ? Color.argb(135, 232, 178, 134)
                : (darkTheme ? Color.argb(95, 200, 224, 255) : Color.argb(235, 255, 255, 255)));
        canvas.drawLine(rOuter, 2f, outerRect.right - rOuter, 2f, strokePaint);
        canvas.drawLine(2f, rOuter, 2f, outerRect.bottom - rOuter, strokePaint);

        // Контур внешней рамы
        strokePaint.setStrokeWidth(Math.max(1.5f, density * 1.4f));
        if (laminated) {
            strokePaint.setColor(darkTheme ? Color.parseColor("#8A5B3E") : Color.parseColor("#2C170B"));
        } else {
            strokePaint.setColor(darkTheme ? Color.parseColor("#4F5F77") : Color.parseColor("#73808F"));
        }
        canvas.drawRoundRect(outerRect, rOuter, rOuter, strokePaint);

        // 2. Сварные швы углов рамы под 45°
        strokePaint.setStrokeWidth(Math.max(1f, density * 1.15f));
        if (laminated) {
            strokePaint.setColor(Color.argb(205, 38, 18, 8));
        } else if (darkTheme) {
            strokePaint.setColor(Color.argb(215, 14, 20, 30));
        } else {
            strokePaint.setColor(Color.argb(195, 138, 150, 165));
        }
        canvas.drawLine(2f, 2f, frameT + 1f, frameT + 1f, strokePaint);
        canvas.drawLine(outerRect.right - 1f, 2f, outerRect.right - frameT, frameT + 1f, strokePaint);
        canvas.drawLine(2f, outerRect.bottom - 1f, frameT + 1f, outerRect.bottom - frameT, strokePaint);
        canvas.drawLine(outerRect.right - 1f, outerRect.bottom - 1f, outerRect.right - frameT, outerRect.bottom - frameT, strokePaint);

        // 3. Ступенчатый 3D-штапик
        beadRect.set(outerRect.left + frameT, outerRect.top + frameT, outerRect.right - frameT, outerRect.bottom - frameT);
        fillPaint.setShader(cachedBeadShader);
        canvas.drawRoundRect(beadRect, rBead, rBead, fillPaint);
        fillPaint.setShader(null);

        strokePaint.setStrokeWidth(Math.max(1f, density));
        if (laminated) {
            strokePaint.setColor(darkTheme ? Color.parseColor("#7C5036") : Color.parseColor("#361D0F"));
        } else {
            strokePaint.setColor(darkTheme ? Color.parseColor("#46556B") : Color.parseColor("#909EAC"));
        }
        canvas.drawRoundRect(beadRect, rBead, rBead, strokePaint);

        // 4. Глубоко утопленный стеклопакет с объёмными внутренними откосами тени
        glassRect.set(beadRect.left + beadT, beadRect.top + beadT, beadRect.right - beadT, beadRect.bottom - beadT);
        fillPaint.setShader(cachedGlassShader);
        canvas.drawRect(glassRect, fillPaint);
        fillPaint.setShader(null);

        // Живая погода за стеклом окна + медленный диагональный блик + внутренняя 3D-тень утопленного стекла
        canvas.save();
        glassClipPath.reset();
        glassClipPath.addRect(glassRect, Path.Direction.CW);
        canvas.clipPath(glassClipPath);

        drawWeatherBehindGlass(canvas, glassRect);

        if ("snow".equals(weatherCond)) {
            drawSnowBehindGlass(canvas, glassRect);
        }

        // Верхняя и левая 3D-тень, отбрасываемая профилем рамы и штапиком на стеклопакет
        fillPaint.setColor(Color.argb(isGlassSkyDark() ? 88 : 42, 6, 14, 28));
        canvas.drawRect(glassRect.left, glassRect.top, glassRect.right, glassRect.top + dp(5), fillPaint);
        canvas.drawRect(glassRect.left, glassRect.top, glassRect.left + dp(4), glassRect.bottom, fillPaint);

        // Тень от горизонтального 3D-импоста прямо на нижнее стекло
        float impBottomRel = impostBarView.getBottom();
        if (impBottomRel > glassRect.top + dp(6) && impBottomRel < glassRect.bottom - dp(6)) {
            canvas.drawRect(glassRect.left, impBottomRel, glassRect.right, impBottomRel + dp(4), fillPaint);
        }

        if (cachedReflectShader != null) {
            double wave = Math.sin((reflectPhase + phaseOffset) * Math.PI * 2.0);
            float dx = (float) (wave * w * 0.18);
            reflectMatrix.reset();
            reflectMatrix.setTranslate(dx - w * 0.18f, 0f);
            cachedReflectShader.setLocalMatrix(reflectMatrix);
            reflectPaint.setShader(cachedReflectShader);
            reflectPaint.setAlpha((int) (185 + 35 * (wave * 0.5 + 0.5)));
            canvas.drawRect(glassRect, reflectPaint);
        }
        canvas.restore();

        // Светлая нижняя/правая каёмка штапика и чёрный EPDM уплотнитель по контуру стекла
        strokePaint.setStrokeWidth(Math.max(1.4f, density * 1.3f));
        strokePaint.setColor(darkTheme ? Color.argb(56, 148, 197, 245) : Color.argb(165, 242, 248, 255));
        canvas.drawRect(glassRect.left + dp(2), glassRect.top + dp(2), glassRect.right - dp(2), glassRect.bottom - dp(2), strokePaint);

        strokePaint.setStrokeWidth(Math.max(2f, density * 1.8f));
        strokePaint.setColor(darkTheme ? Color.parseColor("#090D14") : Color.parseColor("#1A1F26"));
        canvas.drawRect(glassRect, strokePaint);
    }

    /**
     * Рисует сугробы за стеклом (в нижней внутренней части стеклопакета и на горизонтальном импосте)
     * и лёгкий морозный иней в правом нижнем углу, когда по погоде на улице идёт снег.
     * Вызывается внутри glassClipPath до бликов стекла и дочерних элементов для эффекта «снег за окном».
     */
    private void drawSnowBehindGlass(Canvas canvas, RectF glassR) {
        float left = glassR.left - dp(1);
        float right = glassR.right + dp(1);
        if (right - left < dp(24)) return;

        // 1. Сугроб в нижней внутренней части плитки (лежит на нижнем штапике за стеклом)
        drawSnowDriftStrip(canvas, left, right, glassR.bottom + dp(0.5f), dp(8.5f), phaseOffset);

        // 2. Сугроб на горизонтальном импосте (лежит на верхней грани импоста за стеклом)
        float impTop = impostBarView.getTop();
        if (impTop > glassR.top + dp(8) && impTop < glassR.bottom - dp(8)) {
            drawSnowDriftStrip(canvas, left, right, impTop + dp(0.5f), dp(6.5f), phaseOffset + 0.37f);
        }

        // 3. Лёгкий иней в правом нижнем углу стекла
        float frostW = Math.min(glassR.width() * 0.34f, dp(68));
        float frostH = Math.min(glassR.height() * 0.28f, dp(48));
        weatherStrokePaint.setStrokeWidth(Math.max(1f, density * 0.9f));
        weatherStrokePaint.setColor(Color.argb(darkTheme ? 54 : 76, 232, 246, 255));
        for (int i = 0; i < 6; i++) {
            float frac = (i + 1) / 7f;
            float sx = glassR.right - frostW * frac;
            float sy = glassR.bottom - dp(2);
            float ex = glassR.right - dp(2);
            float ey = glassR.bottom - frostH * frac;
            canvas.drawLine(sx, sy, ex, ey, weatherStrokePaint);
        }
    }

    /**
     * Рисует волнистую полоску снега, лежащую на горизонтальной опоре (baseY) и растущую вверх за стеклом.
     */
    private void drawSnowDriftStrip(Canvas canvas, float left, float right, float baseY, float peakH, float seedPhase) {
        float span = right - left;
        int steps = 10;
        float stepW = span / steps;

        snowCapPath.reset();
        snowCapPath.moveTo(left, baseY);
        float edgeH = peakH * 0.38f;
        snowCapPath.lineTo(left, baseY - edgeH);
        for (int i = 0; i < steps; i++) {
            float x0 = left + i * stepW;
            float x1 = x0 + stepW;
            float xm = (x0 + x1) * 0.5f;
            float edgeFade = (i == 0 || i == steps - 1) ? 0.72f : 1.0f;
            float wave = (float) (0.62 + 0.38 * Math.sin(i * 1.75 + seedPhase * 6.283));
            float cy = baseY - peakH * (0.65f + 0.55f * wave) * edgeFade;
            float yEnd = (i == steps - 1)
                    ? (baseY - edgeH)
                    : (baseY - peakH * (0.42f + 0.26f * (float) Math.cos(i * 2.1 + seedPhase * 6.283)));
            snowCapPath.quadTo(xm, cy, x1, yEnd);
        }
        snowCapPath.lineTo(right, baseY);
        snowCapPath.close();

        // Мягкий голубовато-ледяной нижний слой глубины (эффект снега за стеклом)
        fillPaint.setShader(null);
        fillPaint.setStyle(Paint.Style.FILL);
        fillPaint.setColor(darkTheme ? Color.argb(90, 150, 205, 250) : Color.argb(65, 110, 155, 200));
        canvas.save();
        canvas.translate(0f, -dp(1.2f));
        canvas.drawPath(snowCapPath, fillPaint);
        canvas.restore();

        // Основной полупрозрачный сугроб за стеклом
        fillPaint.setColor(darkTheme ? Color.argb(214, 224, 240, 255) : Color.argb(228, 244, 250, 255));
        canvas.drawPath(snowCapPath, fillPaint);
    }

    /**
     * Рисует живую погоду (дождь, снег, град, ветер, туман, облака, звёздное небо) за стеклом плитки.
     * Луна и Солнце намеренно не рисуются внутри плиток — они отображаются только на заднем фоне.
     */
    private void drawWeatherBehindGlass(Canvas canvas, RectF r) {
        float gw = r.width();
        float gh = r.height();
        if (gw < 20f || gh < 20f) return;

        boolean isSnow = "snow".equals(weatherCond);
        boolean isHail = "hail".equals(weatherCond);
        boolean isRain = "rain".equals(weatherCond) || "storm".equals(weatherCond) || isHail;
        boolean isFog = "fog".equals(weatherCond);
        boolean isCloudy = "cloudy".equals(weatherCond) || "partly".equals(weatherCond);
        boolean isNightClear = "night".equals(weatherTimeOfDay) && ("clear".equals(weatherCond) || "partly".equals(weatherCond));
        boolean isWindy = weatherWindMs >= 5;
        boolean darkSky = isGlassSkyDark();

        float seedShift = phaseOffset * 13.7f;

        // Ночью при ясной/переменной погоде — только звёздное небо за стеклом (Луна только на общем фоне)
        if (isNightClear) {
            weatherPaint.setStyle(Paint.Style.FILL);
            for (int i = 0; i < 10; i++) {
                float sx = r.left + (((i * 37f + seedShift * 13f) % 88f) + 6f) / 100f * gw;
                float sy = r.top + (((i * 53f + seedShift * 7f) % 84f) + 8f) / 100f * gh;
                float tw = 0.35f + 0.65f * (float) Math.abs(Math.sin(weatherAnimSec * (1.2f + i * 0.3f) + seedShift));
                weatherPaint.setColor(Color.argb(Math.round(145 * tw), 232, 244, 255));
                canvas.drawCircle(sx, sy, (1.2f + (i % 2) * 0.45f) * density, weatherPaint);
            }
        }

        if (isSnow) {
            weatherPaint.setStyle(Paint.Style.FILL);
            float windDx = (weatherWindMs >= 5 ? 24f : 8f) * density;
            for (int i = 0; i < 14; i++) {
                float d = 0.55f + (i % 3) * 0.25f;
                float sy = (22f + d * 24f) * density;
                float y = (((i * 29f + seedShift * 17f) % 100f) / 100f * gh + weatherAnimSec * sy) % (gh + 14f * density) - 7f * density;
                float sway = (float) Math.sin(weatherAnimSec * (1.2f + d * 0.5f) + i * 1.3f + seedShift) * 10f * density;
                float x = (((i * 43f + seedShift * 23f) % 100f) / 100f * gw + weatherAnimSec * windDx * d + sway) % (gw + 14f * density);
                if (x < 0) x += gw;
                weatherPaint.setColor(darkTheme
                        ? Color.argb(Math.round(68 + d * 72), 232, 246, 255)
                        : Color.argb(Math.round(98 + d * 64), 255, 255, 255));
                canvas.drawCircle(r.left + x, r.top + y, (1.5f + d * 1.6f) * density, weatherPaint);
            }
        } else if (isRain) {
            // Дождевые/грозовые облака в верхней части окна
            for (int ci = 0; ci < 2; ci++) {
                float cw = gw * (0.58f + ci * 0.16f);
                float ch = cw * 0.42f;
                float span = gw + cw * 1.2f;
                float cx = r.left + ((((ci * 53f + seedShift * 17f) % 100f) / 100f * span
                        + weatherAnimSec * (6f + ci * 3f + Math.min(14, weatherWindMs) * 0.8f) * density) % span) - cw * 0.55f;
                float cy = r.top + gh * (0.17f + ci * 0.12f);
                TvWeatherBackdropView.drawRealisticCloud(
                        canvas, weatherPaint, weatherOval, cx, cy, cw, ch,
                        darkSky, weatherTimeOfDay, true, 0.92f, ci, null, true);
            }
            float slant = (weatherWindMs >= 5 ? 14f : 6f) * density;
            for (int i = 0; i < 16; i++) {
                float d = 0.6f + (i % 3) * 0.22f;
                float sy = (195f + d * 155f) * density;
                float len = (10f + d * 8f) * density;
                float y = (((i * 31f + seedShift * 19f) % 100f) / 100f * gh + weatherAnimSec * sy) % (gh + len * 2f) - len;
                float x = (((i * 47f + seedShift * 11f) % 100f) / 100f * gw - weatherAnimSec * slant * 2.0f * d) % (gw + 20f * density);
                if (x < 0) x += gw;
                weatherStrokePaint.setColor(darkTheme
                        ? Color.argb(Math.round(52 + d * 52), 147, 197, 253)
                        : Color.argb(Math.round(50 + d * 48), 59, 130, 196));
                weatherStrokePaint.setStrokeWidth((0.95f + d * 0.45f) * density);
                canvas.drawLine(r.left + x, r.top + y, r.left + x - slant * 0.55f, r.top + y + len, weatherStrokePaint);
            }
            if (isHail) {
                // Ледяные белые градины с быстрым падением и отскоками
                weatherPaint.setStyle(Paint.Style.FILL);
                for (int i = 0; i < 10; i++) {
                    float d = 0.7f + (i % 3) * 0.25f;
                    float sy = (250f + d * 140f) * density;
                    float y = (((i * 41f + seedShift * 29f) % 100f) / 100f * gh + weatherAnimSec * sy) % (gh + 12f * density) - 6f * density;
                    float x = (((i * 59f + seedShift * 13f) % 100f) / 100f * gw - weatherAnimSec * slant * 1.4f) % (gw + 16f * density);
                    if (x < 0) x += gw;
                    weatherPaint.setColor(Color.argb(darkTheme ? 185 : 215, 236, 248, 255));
                    canvas.drawCircle(r.left + x, r.top + y, (2.0f + d * 1.1f) * density, weatherPaint);
                }
            }
        } else if (isFog) {
            weatherPaint.setStyle(Paint.Style.FILL);
            for (int i = 0; i < 3; i++) {
                float dx = (float) Math.sin(weatherAnimSec * (0.35f + i * 0.1f) + i + seedShift) * gw * 0.22f;
                float cy = r.top + gh * (0.24f + i * 0.28f);
                float rh = gh * 0.16f;
                weatherPaint.setColor(darkTheme ? Color.argb(28, 196, 220, 245) : Color.argb(72, 255, 255, 255));
                weatherOval.set(r.left - gw * 0.2f + dx, cy - rh, r.right + gw * 0.2f + dx, cy + rh);
                canvas.drawOval(weatherOval, weatherPaint);
            }
        } else if (isCloudy) {
            int cloudCount = 2;
            for (int i = 0; i < cloudCount; i++) {
                float cw = gw * (0.52f + (i % 2) * 0.18f);
                float ch = cw * 0.44f;
                float span = gw + cw * 1.3f;
                float speed = (6.5f + i * 3.2f + Math.min(16, weatherWindMs) * 1.1f) * density;
                float cx = r.left + ((((i * 47f + seedShift * 19f) % 100f) / 100f * span + weatherAnimSec * speed) % span) - cw * 0.6f;
                float cy = r.top + gh * (0.24f + i * 0.30f);
                TvWeatherBackdropView.drawRealisticCloud(
                        canvas, weatherPaint, weatherOval, cx, cy, cw, ch,
                        darkSky, weatherTimeOfDay, "cloudy".equals(weatherCond) && i == 0,
                        "cloudy".equals(weatherCond) ? 0.98f : 0.90f, i, null, true);
            }
        } else if (!isNightClear && "night".equals(weatherTimeOfDay)) {
            weatherPaint.setStyle(Paint.Style.FILL);
            for (int i = 0; i < 7; i++) {
                float sx = r.left + (((i * 37f + seedShift * 13f) % 88f) + 6f) / 100f * gw;
                float sy = r.top + (((i * 53f + seedShift * 7f) % 84f) + 8f) / 100f * gh;
                float tw = 0.30f + 0.60f * (float) Math.abs(Math.sin(weatherAnimSec * (1.1f + i * 0.3f) + seedShift));
                weatherPaint.setColor(Color.argb(Math.round(98 * tw), 232, 244, 255));
                canvas.drawCircle(sx, sy, 1.2f * density, weatherPaint);
            }
        }

        // Выразительные порывы ветра с завитками на стекле (и на ТВ, и на телефоне)
        if (isWindy) {
            TvWeatherBackdropView.drawExpressiveWind(
                    canvas, weatherStrokePaint, weatherPaint, moonPath, r,
                    weatherAnimSec, density, weatherWindMs, darkSky, seedShift, false);
        }
    }

    @Override
    protected void dispatchDraw(Canvas canvas) {
        super.dispatchDraw(canvas);
        // Яркая золотая рамка фокуса пульта ТВ поверх плитки
        if (tvFocused) {
            int w = getWidth();
            int h = getHeight();
            float sw = Math.max(3f, density * 3.2f);
            strokePaint.setShader(null);
            strokePaint.setStrokeWidth(sw);
            strokePaint.setColor(Color.parseColor("#FEC035"));
            outerRect.set(sw * 0.5f, sw * 0.5f, w - sw * 0.5f, h - sw * 0.5f);
            canvas.drawRoundRect(outerRect, dp(5), dp(5), strokePaint);
        }
    }
}
