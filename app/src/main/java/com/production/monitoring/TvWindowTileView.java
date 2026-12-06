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

    private boolean darkTheme = false;
    private boolean laminated = false;
    private boolean tvFocused = false;
    private float reflectPhase = 0f;
    private float phaseOffset = 0f;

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

        int outerPad = dp(13);
        setPadding(outerPad, outerPad, outerPad, outerPad);

        // Верхняя фрамуга (дата, линия, день недели)
        topSection = new LinearLayout(context);
        topSection.setOrientation(VERTICAL);
        topSection.setPadding(dp(12), dp(10), dp(12), dp(9));

        LinearLayout headerRow = new LinearLayout(context);
        headerRow.setOrientation(HORIZONTAL);
        headerRow.setGravity(Gravity.CENTER_VERTICAL);

        titleView = new TextView(context);
        titleView.setTypeface(Typeface.DEFAULT_BOLD);
        titleView.setSingleLine(true);
        titleView.setEllipsize(TextUtils.TruncateAt.END);
        LayoutParams titleLp = new LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f);
        titleLp.rightMargin = dp(8);
        headerRow.addView(titleView, titleLp);

        lineBadgeView = new TextView(context);
        lineBadgeView.setTypeface(Typeface.DEFAULT_BOLD);
        lineBadgeView.setTextColor(Color.WHITE);
        lineBadgeView.setPadding(dp(10), dp(3), dp(10), dp(3));
        lineBadgeView.setSingleLine(true);
        headerRow.addView(lineBadgeView, new LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT));
        topSection.addView(headerRow, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));

        weekdayBadgeView = new TextView(context);
        weekdayBadgeView.setTypeface(Typeface.DEFAULT_BOLD);
        weekdayBadgeView.setTextColor(Color.WHITE);
        weekdayBadgeView.setPadding(dp(10), dp(3), dp(10), dp(3));
        weekdayBadgeView.setSingleLine(true);
        LayoutParams wdLp = new LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT);
        wdLp.topMargin = dp(6);
        topSection.addView(weekdayBadgeView, wdLp);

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

    public void setPhaseOffset(float offset) {
        this.phaseOffset = offset;
    }

    public void setReflectPhase(float phase01) {
        this.reflectPhase = phase01;
        invalidate();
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
        setElevation(focused ? dp(10) : dp(2));
        invalidate();
    }

    public void applyTypography(int dateSp, int weekdaySp, int lineSp, int valueSp, int scalePct) {
        float sc = Math.max(0.55f, Math.min(1.85f, scalePct / 100f));
        titleView.setTextSize(TypedValue.COMPLEX_UNIT_SP, Math.max(12f, dateSp * sc));
        weekdayBadgeView.setTextSize(TypedValue.COMPLEX_UNIT_SP, Math.max(11f, weekdaySp * sc));
        lineBadgeView.setTextSize(TypedValue.COMPLEX_UNIT_SP, Math.max(10f, lineSp * sc));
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
        if (block.fullWeekday != null && !block.fullWeekday.isEmpty()) {
            weekdayBadgeView.setText(block.fullWeekday);
            weekdayBadgeView.setVisibility(VISIBLE);
        } else {
            weekdayBadgeView.setVisibility(GONE);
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

    private void applyStyleColors() {
        titleView.setTextColor(darkTheme ? Color.parseColor("#EEF5FF") : Color.parseColor("#162436"));

        GradientDrawable lineBg = new GradientDrawable();
        lineBg.setCornerRadius(dp(18));
        lineBg.setColor(darkTheme ? Color.parseColor("#8E44AD") : Color.parseColor("#6FA551"));
        lineBadgeView.setBackground(lineBg);

        GradientDrawable wdBg = new GradientDrawable();
        wdBg.setCornerRadius(dp(18));
        wdBg.setColor(darkTheme ? Color.parseColor("#3498DB") : Color.parseColor("#F69841"));
        weekdayBadgeView.setBackground(wdBg);

        int lblColor = darkTheme ? Color.parseColor("#D8E7F8") : Color.parseColor("#1B2C40");
        int valColor = darkTheme ? Color.parseColor("#F4F9FF") : Color.parseColor("#0F2136");
        int divColor = darkTheme ? Color.argb(34, 186, 222, 255) : Color.argb(36, 22, 54, 88);
        for (int i = 0; i < 5; i++) {
            rowLabelViews[i].setTextColor(lblColor);
            rowValueViews[i].setTextColor(valColor);
            if (i < 4) rowDividers[i].setBackgroundColor(divColor);
        }

        // Градиент ПВХ импоста
        int[] impColors;
        int impBorder;
        if (laminated) {
            impColors = darkTheme
                    ? new int[]{Color.parseColor("#74472C"), Color.parseColor("#5A341D"), Color.parseColor("#2C170B")}
                    : new int[]{Color.parseColor("#89583A"), Color.parseColor("#6F4226"), Color.parseColor("#391E0F")};
            impBorder = Color.parseColor("#1A120D");
        } else if (darkTheme) {
            impColors = new int[]{Color.parseColor("#3C4A60"), Color.parseColor("#2B3749"), Color.parseColor("#141C28")};
            impBorder = Color.parseColor("#090D14");
        } else {
            impColors = new int[]{Color.WHITE, Color.parseColor("#E6EEF6"), Color.parseColor("#BCC6D2")};
            impBorder = Color.parseColor("#1A1F26");
        }
        GradientDrawable impBg = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, impColors);
        impBg.setStroke(Math.max(1, dp(1)), impBorder);
        impostBarView.setBackground(impBg);
    }

    private void ensureShaders(int w, int h) {
        if (w <= 0 || h <= 0) return;
        if (w == cachedShaderW && h == cachedShaderH && darkTheme == cachedDark && laminated == cachedLaminated) {
            return;
        }
        cachedShaderW = w;
        cachedShaderH = h;
        cachedDark = darkTheme;
        cachedLaminated = laminated;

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

        cachedGlassShader = new LinearGradient(
                0, 0, w, h,
                darkTheme
                        ? new int[]{Color.parseColor("#1A2C44"), Color.parseColor("#132136"), Color.parseColor("#1C314C"), Color.parseColor("#0E1929")}
                        : new int[]{Color.parseColor("#E7F4FC"), Color.parseColor("#D4EAF7"), Color.parseColor("#E5F3FB"), Color.parseColor("#C4E0F2")},
                new float[]{0f, 0.34f, 0.66f, 1f},
                Shader.TileMode.CLAMP
        );

        // Диагональные полосы блика стекла (перемещаются через reflectMatrix без пересоздания шейдера!)
        int c1 = darkTheme ? Color.argb(46, 204, 236, 255) : Color.argb(145, 255, 255, 255);
        int c2 = darkTheme ? Color.argb(18, 186, 228, 255) : Color.argb(56, 255, 255, 255);
        int c3 = darkTheme ? Color.argb(34, 255, 255, 255) : Color.argb(110, 255, 255, 255);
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

        float frameT = dp(9);
        float beadT = dp(3);
        float rOuter = dp(4);
        float rBead = dp(2);

        // 1. Внешний ПВХ профиль рамы
        outerRect.set(1f, 1f, w - 1f, h - 1f);
        fillPaint.setShader(cachedFrameShader);
        canvas.drawRoundRect(outerRect, rOuter, rOuter, fillPaint);
        fillPaint.setShader(null);

        // Текстура древесины на ламинированной раме
        if (laminated) {
            woodLinePaint.setColor(darkTheme ? Color.argb(45, 24, 10, 4) : Color.argb(32, 40, 18, 7));
            int step = Math.max(4, dp(5));
            for (int x = step; x < w; x += step) {
                canvas.drawLine(x, 2f, x, frameT, woodLinePaint);
                canvas.drawLine(x, h - frameT, x, h - 2f, woodLinePaint);
            }
        }

        // Контур внешней рамы
        strokePaint.setStrokeWidth(Math.max(1.5f, density * 1.4f));
        if (laminated) {
            strokePaint.setColor(darkTheme ? Color.parseColor("#8A5B3E") : Color.parseColor("#2C170B"));
        } else {
            strokePaint.setColor(darkTheme ? Color.parseColor("#4F5F77") : Color.parseColor("#7B8795"));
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
        canvas.drawLine(w - 2f, 2f, w - frameT - 1f, frameT + 1f, strokePaint);
        canvas.drawLine(2f, h - 2f, frameT + 1f, h - frameT - 1f, strokePaint);
        canvas.drawLine(w - 2f, h - 2f, w - frameT - 1f, h - frameT - 1f, strokePaint);

        // 3. Штапик
        beadRect.set(frameT, frameT, w - frameT, h - frameT);
        fillPaint.setShader(cachedBeadShader);
        canvas.drawRoundRect(beadRect, rBead, rBead, fillPaint);
        fillPaint.setShader(null);

        strokePaint.setStrokeWidth(Math.max(1f, density));
        if (laminated) {
            strokePaint.setColor(darkTheme ? Color.parseColor("#7C5036") : Color.parseColor("#361D0F"));
        } else {
            strokePaint.setColor(darkTheme ? Color.parseColor("#46556B") : Color.parseColor("#9AA6B4"));
        }
        canvas.drawRoundRect(beadRect, rBead, rBead, strokePaint);

        // 4. Стеклопакет с резиновым уплотнителем и живым движущимся диагональным бликом
        float gInset = frameT + beadT;
        glassRect.set(gInset, gInset, w - gInset, h - gInset);
        fillPaint.setShader(cachedGlassShader);
        canvas.drawRect(glassRect, fillPaint);
        fillPaint.setShader(null);

        // Живой скользящий диагональный блик стекла (GPU Matrix transform)
        if (cachedReflectShader != null) {
            double wave = Math.sin((reflectPhase + phaseOffset) * Math.PI * 2.0);
            float dx = (float) (wave * w * 0.28);
            reflectMatrix.reset();
            reflectMatrix.setTranslate(dx - w * 0.22f, 0f);
            cachedReflectShader.setLocalMatrix(reflectMatrix);
            reflectPaint.setShader(cachedReflectShader);
            reflectPaint.setAlpha((int) (210 + 45 * (wave * 0.5 + 0.5)));

            canvas.save();
            glassClipPath.reset();
            glassClipPath.addRect(glassRect, Path.Direction.CW);
            canvas.clipPath(glassClipPath);
            canvas.drawRect(glassRect, reflectPaint);
            canvas.restore();
        }

        // Дистанционная рамка + чёрный уплотнитель EPDM по контуру стекла
        strokePaint.setStrokeWidth(Math.max(1.5f, density * 1.4f));
        strokePaint.setColor(darkTheme ? Color.argb(46, 148, 197, 245) : Color.argb(145, 234, 241, 247));
        canvas.drawRect(glassRect.left + dp(2), glassRect.top + dp(2), glassRect.right - dp(2), glassRect.bottom - dp(2), strokePaint);

        strokePaint.setStrokeWidth(Math.max(2f, density * 1.8f));
        strokePaint.setColor(darkTheme ? Color.parseColor("#090D14") : Color.parseColor("#1A1F26"));
        canvas.drawRect(glassRect, strokePaint);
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
