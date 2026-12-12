package com.production.monitoring;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Shader;
import android.view.View;
import android.view.animation.LinearInterpolator;

/**
 * Нативный живой логотип «МСК-Технологии» для Android TV (60 FPS на GPU Skia/OpenGL).
 * Повторяет анимацию веб-версии телефона:
 * - Переменное вращение 24 солнечных лучей (вперёд -> пауза -> назад -> пауза, ускорение при загрузке/нажатии)
 * - Периодически распахивающиеся в 3D-перспективе створки окна (0° -> 138°), открывающие живую погоду Саратова
 * - Реальная погода (солнце/луна, звёзды, облака, дождь, молния, снег, туман, ветер) и сезоны года
 * - Анимации праздничных тем (Новый год, Переезд с краном, Космонавтика с ракетой, 8 Марта, 9 Мая и др.)
 * - Упругий отклик и искры при нажатии
 */
public class TvBrandLogoView extends View {

    private static final int COL_RAY_TOP = 0xFFFFD15C;          // #FFD15C
    private static final int COL_RAY_BOTTOM = 0xFFEA8225;       // #EA8225
    private static final int COL_ORANGE_SHADOW_0 = 0xFFB45309;  // #B45309
    private static final int COL_ORANGE_SHADOW_1 = 0xFF7C2D12;  // #7C2D12
    private static final int COL_ORANGE_0 = 0xFFFFD25A;         // #FFD25A
    private static final int COL_ORANGE_1 = 0xFFFB963B;         // #FB963B
    private static final int COL_ORANGE_2 = 0xFFD96B16;         // #D96B16

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint strokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF rect = new RectF();
    private final Path clipCircle = new Path();
    private final Path leafPath = new Path();
    private final Path tmpPath = new Path();

    private float shaderCacheU = -1f;
    private Shader rayShader, orangeShadowShader, orangeShader;
    private Shader skyShader;
    private int skyC0, skyC1;
    private Shader leafShader;
    private int leafC0, leafC1;
    private Shader sashGlassShader;
    private int sashGlassAlpha = Integer.MIN_VALUE;

    private boolean isDark = false;
    private boolean isLoading = false;
    private boolean isFocusedVisual = false;
    private String weatherCond = "clear";   // clear, partly, cloudy, fog, rain, snow, storm
    private String timeOfDay = "day";       // morning, day, evening, night
    private String season = "summer";       // winter, spring, summer, autumn
    private String holidayId = "none";
    private boolean isWindy = false;
    private double moonPhase01 = 0.5;

    // Фазы живой анимации (как в livingBrand из 04-weather-logo.js)
    private float animSec = 0f;
    private float rayAngle = 0f;
    private float raySpeed = 18f;
    private float targetRaySpeed = 18f;
    private int idlePhase = 0;
    private long nextRayChangeMs = 0L;

    // Распашные створки окна (0 = закрыты, 1 = открыты на 138°)
    private float sashOpenProg = 0f;
    private float sashTargetOpen = 0f;
    private long nextSashToggleMs = 0L;
    private long sashCloseAtMs = 0L;

    // Упругий отклик при нажатии
    private long tapBounceStartMs = 0L;
    private long tapBounceDurMs = 0L;

    private long lastTickMs = 0L;
    private ValueAnimator animator;

    public TvBrandLogoView(Context context) {
        super(context);
        strokePaint.setStyle(Paint.Style.STROKE);
        strokePaint.setStrokeCap(Paint.Cap.ROUND);
        setClickable(true);
        setFocusable(true);
        long now = System.currentTimeMillis();
        nextRayChangeMs = now + 3500L;
        nextSashToggleMs = now + 2600L;
    }

    public void setDarkTheme(boolean dark) {
        if (this.isDark != dark) {
            this.isDark = dark;
            invalidate();
        }
    }

    public void setLoading(boolean loading) {
        if (this.isLoading != loading) {
            this.isLoading = loading;
            invalidate();
        }
    }

    public void setFocusedVisual(boolean focused) {
        if (this.isFocusedVisual != focused) {
            this.isFocusedVisual = focused;
            invalidate();
        }
    }

    public void setWeatherState(String condition, String tod, String seasonName, String holiday) {
        setWeatherState(condition, tod, seasonName, holiday, 0);
    }

    public void setWeatherState(String condition, String tod, String seasonName, String holiday, int windMs) {
        setWeatherState(condition, tod, seasonName, holiday, windMs, this.moonPhase01);
    }

    public void setWeatherState(String condition, String tod, String seasonName, String holiday, int windMs, double moonPhase) {
        this.weatherCond = condition != null ? condition : "clear";
        this.timeOfDay = tod != null ? tod : "day";
        this.season = seasonName != null ? seasonName : "summer";
        this.holidayId = holiday != null ? holiday : "none";
        this.isWindy = windMs >= 5;
        this.moonPhase01 = ((moonPhase % 1.0) + 1.0) % 1.0;
        invalidate();
    }

    public void triggerTapAnimation() {
        long now = System.currentTimeMillis();
        tapBounceStartMs = now;
        tapBounceDurMs = 560L;
        raySpeed = 240f;
        openSashesTemporarily(4200L);
    }

    private void openSashesTemporarily(long holdMs) {
        long now = System.currentTimeMillis();
        sashTargetOpen = 1f;
        sashCloseAtMs = now + holdMs;
        nextSashToggleMs = now + holdMs + 6800L;
    }

    public void setAnimationActive(boolean active) {
        if (active) {
            startAnim();
        } else {
            stopAnim();
        }
    }

    private void startAnim() {
        if (animator != null && animator.isRunning()) return;
        lastTickMs = System.currentTimeMillis();
        animator = ValueAnimator.ofFloat(0f, 1f);
        animator.setDuration(1000L);
        animator.setRepeatCount(ValueAnimator.INFINITE);
        animator.setInterpolator(new LinearInterpolator());
        animator.addUpdateListener(a -> {
            long now = System.currentTimeMillis();
            float dt = Math.min(0.05f, Math.max(0.001f, (now - lastTickMs) / 1000f));
            lastTickMs = now;
            animSec += dt;

            // 1. Переменное вращение лучей (вперёд -> пауза -> назад -> пауза)
            float windBoost = isWindy ? 1.55f : 1.0f;
            if (isLoading) {
                targetRaySpeed = 260f;
            } else if (now >= nextRayChangeMs) {
                idlePhase = (idlePhase + 1) % 4;
                if (idlePhase == 0) {
                    targetRaySpeed = 22f * windBoost;
                    nextRayChangeMs = now + 4200L;
                } else if (idlePhase == 1) {
                    targetRaySpeed = 0f;
                    nextRayChangeMs = now + 2400L;
                } else if (idlePhase == 2) {
                    targetRaySpeed = -22f * windBoost;
                    nextRayChangeMs = now + 4200L;
                } else {
                    targetRaySpeed = 0f;
                    nextRayChangeMs = now + 2400L;
                }
            }
            raySpeed += (targetRaySpeed - raySpeed) * Math.min(1f, dt * 4.2f);
            rayAngle = (rayAngle + raySpeed * dt) % 360f;

            // 2. Периодическое распахивание створок окна, показывающее погоду за окном
            if (sashCloseAtMs > 0L && now >= sashCloseAtMs) {
                sashTargetOpen = 0f;
                sashCloseAtMs = 0L;
            } else if (sashCloseAtMs == 0L && now >= nextSashToggleMs) {
                openSashesTemporarily(4200L);
            }
            sashOpenProg += (sashTargetOpen - sashOpenProg) * Math.min(1f, dt * 4.5f);
            if (sashTargetOpen == 0f && sashOpenProg < 0.003f) sashOpenProg = 0f;
            if (sashTargetOpen == 1f && sashOpenProg > 0.997f) sashOpenProg = 1f;

            invalidate();
        });
        animator.start();
    }

    private void stopAnim() {
        if (animator != null) {
            animator.cancel();
            animator = null;
        }
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        startAnim();
    }

    @Override
    protected void onDetachedFromWindow() {
        stopAnim();
        super.onDetachedFromWindow();
    }

    private void ensureShaders(float u) {
        if (u != shaderCacheU) {
            rayShader = new LinearGradient(
                    48f * u, 4f * u, 52f * u, 17f * u,
                    new int[]{COL_RAY_TOP, COL_RAY_BOTTOM},
                    null, Shader.TileMode.CLAMP
            );
            orangeShadowShader = new LinearGradient(
                    22f * u, 22f * u, 78f * u, 78f * u,
                    new int[]{COL_ORANGE_SHADOW_0, COL_ORANGE_SHADOW_1},
                    null, Shader.TileMode.CLAMP
            );
            orangeShader = new LinearGradient(
                    22f * u, 22f * u, 78f * u, 78f * u,
                    new int[]{COL_ORANGE_0, COL_ORANGE_1, COL_ORANGE_2},
                    new float[]{0f, 0.48f, 1f},
                    Shader.TileMode.CLAMP
            );
            skyShader = null;
            leafShader = null;
            sashGlassShader = null;
            shaderCacheU = u;
        }
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        float w = getWidth();
        float h = getHeight();
        float size = Math.min(w, h);
        if (size < 16f) return;

        float cx = w * 0.5f;
        float cy = h * 0.5f;

        // Упругий отклик при нажатии
        float bounceScaleX = 1f;
        float bounceScaleY = 1f;
        if (tapBounceDurMs > 0L) {
            float tp = (System.currentTimeMillis() - tapBounceStartMs) / (float) tapBounceDurMs;
            if (tp >= 1f) {
                tapBounceDurMs = 0L;
            } else {
                float amp = (float) (Math.sin(tp * Math.PI * 2.2) * (1f - tp) * 0.085);
                bounceScaleX = 1f + amp;
                bounceScaleY = 1f - amp * 0.75f;
            }
        }

        canvas.save();
        if (bounceScaleX != 1f || bounceScaleY != 1f) {
            canvas.scale(bounceScaleX, bounceScaleY, cx, cy);
        }

        float pad = size * 0.025f;
        float outerR = size * 0.5f - pad;

        // Внешнее кольцо/подложка убраны — только открытые 3D-лучи и круглое окно.
        // При фокусе пульта на ТВ или загрузке рисуем мягкое золотое свечение позади лучей.
        if (isFocusedVisual || isLoading) {
            paint.setShader(null);
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(isFocusedVisual ? Color.argb(48, 254, 192, 53) : Color.argb(34, 246, 152, 65));
            canvas.drawCircle(cx, cy, outerR * 0.94f, paint);
        }

        // Коэффициент координат 100x100 SVG -> px
        float u = (outerR * 2.0f) / 100f;
        ensureShaders(u);
        canvas.save();
        canvas.translate(cx - 50f * u, cy - 50f * u);

        // Праздничные элементы заднего плана (салют, триколор, венок, кран/коробка и т.д.)
        drawHolidayBackProps(canvas, u);

        // Лёгкое покачивание самого логотипа для космической/праздничных тем
        if ("cosmonautics_day".equals(holidayId)) {
            canvas.translate(0f, (float) Math.sin(animSec * 1.6f) * 2.2f * u);
            canvas.rotate((float) Math.sin(animSec * 1.05f) * 2.6f, 50f * u, 50f * u);
        } else if ("labor_day".equals(holidayId)) {
            canvas.translate(0f, (float) Math.sin(animSec * 1.85f) * 2.0f * u);
        }

        // 2. 24 объёмных 3D-луча солнца (слой падающей тени + золотой градиент)
        canvas.save();
        canvas.rotate(rayAngle, 50f * u, 50f * u);
        paint.setShader(null);
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(Color.argb(isDark ? 120 : 52, 82, 38, 6));
        for (int i = 0; i < 24; i++) {
            canvas.save();
            canvas.rotate(i * 15f, 50f * u, 50f * u);
            rect.set(48.8f * u, 5.4f * u, 52.0f * u, 17.3f * u);
            canvas.drawRoundRect(rect, 1.0f * u, 1.0f * u, paint);
            canvas.restore();
        }
        paint.setShader(rayShader);
        for (int i = 0; i < 24; i++) {
            canvas.save();
            canvas.rotate(i * 15f, 50f * u, 50f * u);
            rect.set(48.4f * u, 4.5f * u, 51.6f * u, 16.5f * u);
            canvas.drawRoundRect(rect, 1.0f * u, 1.0f * u, paint);
            canvas.restore();
        }
        paint.setShader(null);
        canvas.restore();

        // 3. Небо и живая погода внутри глубоко утопленного 3D-окна (r = 24.4u)
        float winR = 24.4f * u;
        canvas.save();
        clipCircle.reset();
        clipCircle.addCircle(50f * u, 50f * u, winR, Path.Direction.CW);
        canvas.clipPath(clipCircle);

        int[] skyColors = resolveSkyColors();
        if (skyShader == null || skyColors[0] != skyC0 || skyColors[1] != skyC1) {
            skyC0 = skyColors[0];
            skyC1 = skyColors[1];
            skyShader = new LinearGradient(
                    50f * u, 25f * u, 50f * u, 75f * u,
                    skyC0, skyC1, Shader.TileMode.CLAMP
            );
        }
        paint.setShader(skyShader);
        canvas.drawRect(25f * u, 25f * u, 75f * u, 75f * u, paint);
        paint.setShader(null);

        drawWeatherInsideWindow(canvas, u);

        // Внутренняя тень откоса окна сверху-слева для 3D глубины полости окна
        strokePaint.setShader(null);
        strokePaint.setColor(Color.argb(65, 10, 22, 46));
        strokePaint.setStrokeWidth(3.2f * u);
        canvas.drawCircle(51.4f * u, 51.6f * u, winR, strokePaint);
        canvas.restore();

        // 4. Распашные 3D-створки окна (с 3D-перспективой 0° -> 136°)
        drawSwingingWindowSashes(canvas, u, winR);

        // 5. Объёмная 3D-рама окна (тень основания + скошенный 3D профиль + глянцевая фаска)
        Shader orangeShadowGrad = orangeShadowShader;
        Shader orangeGrad = orangeShader;
        // Вертикальный и горизонтальный 3D импосты (перекрестие полностью исчезает при открытии створок)
        float crossFade = Math.max(0f, 1f - sashOpenProg * 2.4f);
        int impostAlpha = Math.round(255f * crossFade);
        if (impostAlpha > 2) {
            paint.setShader(orangeShadowGrad);
            paint.setAlpha(impostAlpha);
            canvas.drawRect(47.8f * u, 26.2f * u, 53.6f * u, 75.0f * u, paint);
            canvas.drawRect(26.0f * u, 47.8f * u, 75.0f * u, 53.6f * u, paint);

            paint.setShader(orangeGrad);
            paint.setAlpha(impostAlpha);
            canvas.drawRect(47.1f * u, 25.5f * u, 52.7f * u, 74.5f * u, paint);
            canvas.drawRect(25.5f * u, 47.1f * u, 74.5f * u, 52.7f * u, paint);
            paint.setAlpha(255);
        }

        strokePaint.setShader(orangeShadowGrad);
        strokePaint.setStrokeWidth(7.0f * u);
        canvas.drawCircle(50.8f * u, 51.4f * u, 24.8f * u, strokePaint);
        strokePaint.setShader(orangeGrad);
        strokePaint.setStrokeWidth(6.4f * u);
        canvas.drawCircle(50f * u, 50f * u, 24.8f * u, strokePaint);
        strokePaint.setShader(null);
        paint.setShader(null);

        // Светлый 3D-блик на верхней дуге рамы
        strokePaint.setColor(Color.argb(230, 255, 248, 212));
        strokePaint.setStrokeWidth(2.2f * u);
        rect.set(27.8f * u, 27.8f * u, 72.2f * u, 72.2f * u);
        canvas.drawArc(rect, 196f, 72f, false, strokePaint);

        // 6. Объёмный 3D сезонный листок (тень + глянцевый градиент + каёмка)
        float leafAmp = isWindy ? 8.5f : 3.8f;
        float leafFreq = isWindy ? 3.4f : 1.55f;
        float leafSwing = (float) Math.sin(animSec * leafFreq) * leafAmp;
        canvas.save();
        canvas.rotate(leafSwing, 58f * u, 43f * u);

        leafPath.reset();
        leafPath.moveTo(54.5f * u, 34f * u);
        leafPath.cubicTo(54.5f * u, 25.8f * u, 60.2f * u, 22f * u, 68.5f * u, 22f * u);
        leafPath.lineTo(77.2f * u, 22f * u);
        leafPath.quadTo(79f * u, 22f * u, 79f * u, 23.8f * u);
        leafPath.lineTo(79f * u, 34.5f * u);
        leafPath.cubicTo(79f * u, 42.8f * u, 73.5f * u, 46.8f * u, 64.5f * u, 46.8f * u);
        leafPath.lineTo(54.5f * u, 46.8f * u);
        leafPath.close();

        // Тень 3D-листка
        canvas.save();
        canvas.translate(1.4f * u, 2.2f * u);
        paint.setShader(null);
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(Color.argb(85, 12, 34, 18));
        canvas.drawPath(leafPath, paint);
        canvas.restore();

        int[] leafColors = resolveLeafColors();
        if (leafShader == null || leafColors[0] != leafC0 || leafColors[1] != leafC1) {
            leafC0 = leafColors[0];
            leafC1 = leafColors[1];
            leafShader = new LinearGradient(
                    54f * u, 22f * u, 79f * u, 47f * u,
                    leafC0, leafC1, Shader.TileMode.CLAMP
            );
        }
        paint.setShader(leafShader);
        canvas.drawPath(leafPath, paint);
        paint.setShader(null);

        strokePaint.setColor(Color.WHITE);
        strokePaint.setStrokeWidth(2.4f * u);
        strokePaint.setStrokeJoin(Paint.Join.ROUND);
        canvas.drawPath(leafPath, strokePaint);

        // Белая стрелочка-блик внутри листка
        strokePaint.setStrokeWidth(2.1f * u);
        canvas.drawLine(69.5f * u, 26.2f * u, 74.8f * u, 26.2f * u, strokePaint);
        canvas.drawLine(74.8f * u, 26.2f * u, 74.8f * u, 31.5f * u, strokePaint);
        canvas.restore();

        // Праздничные элементы переднего плана (ракета по орбите, шапка Деда Мороза, бабочка и др.)
        drawHolidayFrontProps(canvas, u);

        canvas.restore();
        canvas.restore();
    }

    /**
     * Рисует две ПОЛУКРУГЛЫЕ распашные створки, точно повторяющие форму круглого окна (0° -> 136°).
     */
    private void drawSwingingWindowSashes(Canvas canvas, float u, float winR) {
        float deg = sashOpenProg * 136f;
        double rad = Math.toRadians(deg);
        float cos = (float) Math.cos(rad);
        float sin = (float) Math.sin(rad);
        float sashR = 22.8f * u;

        // Левая полукруглая створка (петля на левом краю круга: x = 50u - sashR)
        drawSingleSemicircularSash(canvas, u, sashR, winR, cos, sin, true);
        // Правая полукруглая створка (петля на правом краю круга: x = 50u + sashR)
        drawSingleSemicircularSash(canvas, u, sashR, winR, cos, sin, false);
    }

    private void drawSingleSemicircularSash(
            Canvas canvas,
            float u,
            float sashR,
            float winR,
            float cos,
            float sin,
            boolean isLeft
    ) {
        float cxWin = 50f * u;
        float cyWin = 50f * u;
        float hingeX = isLeft ? (cxWin - sashR) : (cxWin + sashR);

        // Строим точную полукруглую форму створки (D-форма) по контуру круглого окна
        tmpPath.reset();
        rect.set(cxWin - sashR, cyWin - sashR, cxWin + sashR, cyWin + sashR);
        if (isLeft) {
            tmpPath.moveTo(cxWin, cyWin - sashR);
            tmpPath.lineTo(cxWin, cyWin + sashR);
            tmpPath.arcTo(rect, 90f, 180f, false);
        } else {
            tmpPath.moveTo(cxWin, cyWin + sashR);
            tmpPath.lineTo(cxWin, cyWin - sashR);
            tmpPath.arcTo(rect, -90f, 180f, false);
        }
        tmpPath.close();

        // При очень малом scaleX (в момент прохождения 90° перпендикулярно экрану) рисуем узкий торец профиля
        float effScaleX = (Math.abs(cos) < 0.06f) ? (cos >= 0f ? 0.06f : -0.06f) : cos;
        float skewY = (isLeft ? -1f : 1f) * sin * 0.14f;

        canvas.save();
        if (sashOpenProg < 0.04f) {
            clipCircle.reset();
            clipCircle.addCircle(cxWin, cyWin, winR, Path.Direction.CW);
            canvas.clipPath(clipCircle);
        }

        // Поворот полукруглой створки вокруг петли с 3D-перспективой
        canvas.translate(hingeX, cyWin);
        canvas.skew(0f, skewY);
        canvas.scale(effScaleX, 1f);
        canvas.translate(-hingeX, -cyWin);

        // Полупрозрачный глянцевый стеклопакет створки
        int glassAlpha = Math.round(126f - sashOpenProg * 34f);
        if (sashGlassShader == null || glassAlpha != sashGlassAlpha) {
            sashGlassAlpha = glassAlpha;
            sashGlassShader = new LinearGradient(
                    cxWin - sashR, cyWin - sashR, cxWin + sashR, cyWin + sashR,
                    new int[]{Color.argb(glassAlpha + 26, 255, 255, 255), Color.argb(glassAlpha, 194, 232, 255)},
                    null, Shader.TileMode.CLAMP
            );
        }
        paint.setShader(sashGlassShader);
        paint.setStyle(Paint.Style.FILL);
        canvas.drawPath(tmpPath, paint);
        paint.setShader(null);

        // Диагональный блик на стекле полукруглой створки (отсечён её же контуром)
        canvas.save();
        canvas.clipPath(tmpPath);
        strokePaint.setShader(null);
        strokePaint.setColor(Color.argb(Math.round(150f - sashOpenProg * 35f), 255, 255, 255));
        strokePaint.setStrokeWidth(2.6f * u);
        if (isLeft) {
            canvas.drawLine(cxWin - sashR * 0.72f, cyWin - sashR * 0.45f, cxWin - sashR * 0.18f, cyWin + sashR * 0.55f, strokePaint);
        } else {
            canvas.drawLine(cxWin + sashR * 0.18f, cyWin - sashR * 0.52f, cxWin + sashR * 0.72f, cyWin + sashR * 0.48f, strokePaint);
        }
        canvas.restore();

        // Оранжевый ПВХ-профиль полукруглой створки + внутренняя светлая фаска
        strokePaint.setColor(Color.argb(Math.round(235f - sashOpenProg * 20f), 230, 138, 46));
        strokePaint.setStrokeWidth(2.5f * u);
        strokePaint.setStrokeJoin(Paint.Join.ROUND);
        canvas.drawPath(tmpPath, strokePaint);

        // Оконная ручка у вертикального стыка створки
        float handleX = isLeft ? (cxWin - 3.4f * u) : (cxWin + 3.4f * u);
        paint.setColor(Color.argb(225, 255, 255, 255));
        rect.set(handleX - 0.9f * u, cyWin - 3.6f * u, handleX + 0.9f * u, cyWin + 3.6f * u);
        canvas.drawRoundRect(rect, 0.9f * u, 0.9f * u, paint);

        canvas.restore();
    }

    private int[] resolveSkyColors() {
        if ("new_year".equals(holidayId)) {
            return new int[]{Color.parseColor("#0D1F44"), Color.parseColor("#2B5C9E")};
        }
        if ("storm".equals(weatherCond)) {
            return new int[]{Color.parseColor("#232C3F"), Color.parseColor("#4B5972")};
        }
        if ("night".equals(timeOfDay)) {
            return new int[]{Color.parseColor("#0B1633"), Color.parseColor("#1F3868")};
        }
        if ("morning".equals(timeOfDay)) {
            return new int[]{Color.parseColor("#7AB8F5"), Color.parseColor("#FFD2A6")};
        }
        if ("evening".equals(timeOfDay)) {
            return new int[]{Color.parseColor("#3B558E"), Color.parseColor("#F5986E")};
        }
        if ("cloudy".equals(weatherCond) || "rain".equals(weatherCond) || "fog".equals(weatherCond)) {
            return new int[]{Color.parseColor("#7E95B0"), Color.parseColor("#BCCAD9")};
        }
        return new int[]{Color.parseColor("#48A9F8"), Color.parseColor("#BBE6FF")};
    }

    private int[] resolveLeafColors() {
        if ("new_year".equals(holidayId) || "winter".equals(season)) {
            return new int[]{Color.parseColor("#6EE7B7"), Color.parseColor("#0F766E")};
        }
        if ("autumn".equals(season)) {
            return new int[]{Color.parseColor("#FBBF24"), Color.parseColor("#D97706")};
        }
        if ("spring".equals(season)) {
            return new int[]{Color.parseColor("#BEF264"), Color.parseColor("#65A30D")};
        }
        return new int[]{Color.parseColor("#B0DF65"), Color.parseColor("#6FA551")};
    }

    private void drawWeatherInsideWindow(Canvas canvas, float u) {
        paint.setStyle(Paint.Style.FILL);
        if ("night".equals(timeOfDay)) {
            if ("clear".equals(weatherCond) || "partly".equals(weatherCond)) {
                TvWeatherBackdropView.drawMoonPhase(canvas, paint, tmpPath, rect, 39f * u, 37f * u, 4.8f * u, moonPhase01, false);
            }
            paint.setColor(Color.parseColor("#FFF4C2"));
            float twinkle = 0.50f + 0.50f * (float) Math.sin(animSec * 2.8f);
            paint.setAlpha((int) (235 * twinkle));
            canvas.drawCircle(61f * u, 35f * u, 1.35f * u, paint);
            canvas.drawCircle(34f * u, 60f * u, 1.15f * u, paint);
            canvas.drawCircle(63f * u, 58f * u, 1.45f * u, paint);
            paint.setAlpha(255);
        } else if ("clear".equals(weatherCond) || "partly".equals(weatherCond)) {
            float pulse = 1f + (float) Math.sin(animSec * 2.2f) * 0.08f;
            paint.setColor(Color.argb(85, 255, 232, 128));
            canvas.drawCircle(38f * u, 38f * u, 7.6f * u * pulse, paint);
            paint.setColor(Color.parseColor("#FFE066"));
            canvas.drawCircle(38f * u, 38f * u, 5.2f * u, paint);
        }

        if ("partly".equals(weatherCond) || "cloudy".equals(weatherCond)
                || "rain".equals(weatherCond) || "snow".equals(weatherCond) || "storm".equals(weatherCond)) {
            float drift = (float) Math.sin(animSec * 0.75f) * 2.8f * u;
            paint.setColor("storm".equals(weatherCond)
                    ? Color.parseColor("#64748B")
                    : Color.argb(235, 245, 250, 255));
            canvas.drawCircle(44f * u + drift, 42f * u, 5.5f * u, paint);
            canvas.drawCircle(52f * u + drift, 40f * u, 6.4f * u, paint);
            canvas.drawCircle(59f * u + drift, 43f * u, 4.8f * u, paint);
        }

        if ("fog".equals(weatherCond)) {
            float fd = (float) Math.sin(animSec * 0.6f) * 4f * u;
            paint.setColor(Color.argb(120, 236, 244, 252));
            rect.set(24f * u + fd, 46f * u, 74f * u + fd, 53f * u);
            canvas.drawRoundRect(rect, 3f * u, 3f * u, paint);
            rect.set(28f * u - fd, 58f * u, 76f * u - fd, 65f * u);
            canvas.drawRoundRect(rect, 3f * u, 3f * u, paint);
        }

        if ("rain".equals(weatherCond) || "storm".equals(weatherCond)) {
            strokePaint.setColor(Color.argb(220, 186, 230, 253));
            strokePaint.setStrokeWidth(1.35f * u);
            float fall = (animSec * 22f) % 16f;
            float slant = isWindy ? 3.2f : 1.6f;
            for (int i = 0; i < 5; i++) {
                float x = (34f + i * 7.5f) * u;
                float y = (48f + ((fall + i * 3.4f) % 18f)) * u;
                canvas.drawLine(x, y, x - slant * u, y + 4.8f * u, strokePaint);
            }
            if ("storm".equals(weatherCond) && ((int) (animSec * 2.5f) % 9 == 0)) {
                strokePaint.setColor(Color.parseColor("#FEF08A"));
                strokePaint.setStrokeWidth(1.8f * u);
                canvas.drawLine(52f * u, 44f * u, 47f * u, 54f * u, strokePaint);
                canvas.drawLine(47f * u, 54f * u, 53f * u, 54f * u, strokePaint);
                canvas.drawLine(53f * u, 54f * u, 48f * u, 65f * u, strokePaint);
            }
        } else if ("snow".equals(weatherCond)) {
            paint.setColor(Color.argb(235, 255, 255, 255));
            float fall = (animSec * 10f) % 28f;
            for (int i = 0; i < 7; i++) {
                float x = (31f + i * 6.2f + (float) Math.sin(animSec * 1.7f + i) * 2.2f) * u;
                float y = (32f + ((fall + i * 4.3f) % 32f)) * u;
                canvas.drawCircle(x, y, 1.4f * u, paint);
            }
        }

        // Зимний сугроб / новогодняя ёлочка внизу окна
        if ("winter".equals(season) || "new_year".equals(holidayId)) {
            paint.setColor(Color.argb(225, 240, 249, 255));
            rect.set(24f * u, 66f * u, 76f * u, 78f * u);
            canvas.drawOval(rect, paint);
            if ("new_year".equals(holidayId)) {
                paint.setColor(Color.parseColor("#16A34A"));
                tmpPath.reset();
                tmpPath.moveTo(50f * u, 50f * u);
                tmpPath.lineTo(41f * u, 68f * u);
                tmpPath.lineTo(59f * u, 68f * u);
                tmpPath.close();
                canvas.drawPath(tmpPath, paint);
                paint.setColor(Color.parseColor("#FACC15"));
                canvas.drawCircle(50f * u, 50f * u, 2.0f * u, paint);
            }
        }
    }

    private void drawHolidayBackProps(Canvas canvas, float u) {
        if ("victory_day".equals(holidayId)) {
            float fw = 0.55f + 0.45f * (float) Math.abs(Math.sin(animSec * 2.4f));
            strokePaint.setColor(Color.argb((int) (220 * fw), 250, 204, 21));
            strokePaint.setStrokeWidth(1.6f * u);
            drawSparkBurst(canvas, 18f * u, 20f * u, 7f * u * fw);
            strokePaint.setColor(Color.argb((int) (220 * (1.2f - fw * 0.5f)), 249, 115, 22));
            drawSparkBurst(canvas, 82f * u, 18f * u, 7f * u * (1.15f - fw * 0.45f));
        } else if ("russia_day".equals(holidayId)) {
            float wv = (float) Math.sin(animSec * 2.6f) * 2.0f * u;
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(Color.argb(190, 248, 250, 252));
            canvas.drawRect(8f * u, 36f * u + wv, 92f * u, 44f * u + wv, paint);
            paint.setColor(Color.argb(190, 37, 99, 235));
            canvas.drawRect(8f * u, 44f * u + wv, 92f * u, 52f * u + wv, paint);
            paint.setColor(Color.argb(190, 220, 38, 38));
            canvas.drawRect(8f * u, 52f * u + wv, 92f * u, 60f * u + wv, paint);
        }
    }

    private void drawHolidayFrontProps(Canvas canvas, float u) {
        if ("cosmonautics_day".equals(holidayId)) {
            // 3D стеклянный шлем космонавта + ракета на наклонной орбите
            strokePaint.setShader(null);
            strokePaint.setColor(Color.argb(180, 226, 232, 240));
            strokePaint.setStrokeWidth(2.8f * u);
            canvas.drawCircle(50f * u, 50f * u, 46f * u, strokePaint);
            strokePaint.setColor(Color.argb(185, 255, 255, 255));
            strokePaint.setStrokeWidth(2.4f * u);
            rect.set(16f * u, 16f * u, 84f * u, 84f * u);
            canvas.drawArc(rect, 200f, 52f, false, strokePaint);

            float a = animSec * 1.4f;
            float rx = 42f * u, ry = 14f * u;
            float ox = rx * (float) Math.cos(a);
            float oy = ry * (float) Math.sin(a);
            float tilt = -0.32f;
            float x = 50f * u + ox * (float) Math.cos(tilt) - oy * (float) Math.sin(tilt);
            float y = 50f * u + ox * (float) Math.sin(tilt) + oy * (float) Math.cos(tilt);
            float scaleDepth = 0.78f + ((float) Math.sin(a) + 1f) * 0.22f;
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(Color.parseColor("#F97316"));
            canvas.drawCircle(x, y, 4.0f * u * scaleDepth, paint);
            paint.setColor(Color.parseColor("#F8FAFC"));
            canvas.drawCircle(x + 1.2f * u, y - 0.8f * u, 2.8f * u * scaleDepth, paint);
        } else if ("new_year".equals(holidayId)) {
            // Шапка Деда Мороза + мерцающие 3D-огоньки по ободу
            paint.setStyle(Paint.Style.FILL);
            tmpPath.reset();
            tmpPath.moveTo(27f * u, 29f * u);
            tmpPath.cubicTo(33f * u, 11f * u, 54f * u, 8f * u, 68f * u, 19f * u);
            tmpPath.lineTo(76f * u, 29f * u);
            tmpPath.close();
            paint.setColor(Color.parseColor("#DC2626"));
            canvas.drawPath(tmpPath, paint);
            rect.set(24f * u, 25f * u, 76f * u, 32f * u);
            paint.setColor(Color.WHITE);
            canvas.drawRoundRect(rect, 3.5f * u, 3.5f * u, paint);
            canvas.drawCircle(78f * u, 24f * u, 4.2f * u, paint);

            int[] cols = {Color.parseColor("#EF4444"), Color.parseColor("#FACC15"), Color.parseColor("#22C55E"), Color.parseColor("#38BDF8")};
            for (int i = 0; i < 8; i++) {
                double ang = (Math.PI * 2.0 * i) / 8.0;
                float gx = 50f * u + (float) Math.cos(ang) * 44f * u;
                float gy = 50f * u + (float) Math.sin(ang) * 44f * u;
                float glow = 0.45f + 0.55f * (float) Math.abs(Math.sin(animSec * 3.0f + i * 0.9f));
                paint.setColor(cols[i % cols.length]);
                paint.setAlpha((int) (255 * glow));
                canvas.drawCircle(gx, gy, 2.4f * u, paint);
            }
            paint.setAlpha(255);
        } else if ("builder_day".equals(holidayId)) {
            // Объёмная жёлтая каска сверху медальона
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(Color.parseColor("#FACC15"));
            rect.set(24f * u, 10f * u, 76f * u, 42f * u);
            canvas.drawArc(rect, 180f, 180f, true, paint);
            rect.set(18f * u, 25f * u, 82f * u, 31f * u);
            paint.setColor(Color.parseColor("#EAB308"));
            canvas.drawRoundRect(rect, 3f * u, 3f * u, paint);
        } else if ("defender_day".equals(holidayId)) {
            // Пятиконечная объёмная звезда вверху
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(Color.parseColor("#DC2626"));
            canvas.drawCircle(50f * u, 20f * u, 5.5f * u, paint);
            paint.setColor(Color.parseColor("#FACC15"));
            canvas.drawCircle(50f * u, 20f * u, 2.6f * u, paint);
        } else if ("womens_day".equals(holidayId)) {
            // Весенние цветы на макушке 3D-логотипа
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(Color.parseColor("#F43F5E"));
            canvas.drawCircle(50f * u, 16f * u, 5.2f * u, paint);
            paint.setColor(Color.parseColor("#F472B6"));
            canvas.drawCircle(38f * u, 19f * u, 4.3f * u, paint);
            canvas.drawCircle(62f * u, 19f * u, 4.3f * u, paint);
            paint.setColor(Color.parseColor("#FACC15"));
            canvas.drawCircle(50f * u, 16f * u, 2.0f * u, paint);
            canvas.drawCircle(38f * u, 19f * u, 1.7f * u, paint);
            canvas.drawCircle(62f * u, 19f * u, 1.7f * u, paint);
        } else if ("moving".equals(holidayId)) {
            // Стрела и трос башенного крана сверху
            float tx = (50f + (float) Math.sin(animSec * 1.1f) * 24f) * u;
            strokePaint.setColor(Color.parseColor("#CA8A04"));
            strokePaint.setStrokeWidth(3.2f * u);
            canvas.drawLine(10f * u, 8f * u, 90f * u, 8f * u, strokePaint);
            strokePaint.setColor(Color.parseColor("#475569"));
            strokePaint.setStrokeWidth(1.4f * u);
            canvas.drawLine(tx, 9f * u, tx, 22f * u, strokePaint);
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(Color.parseColor("#EAB308"));
            canvas.drawCircle(tx, 23f * u, 2.5f * u, paint);
        }
    }

    private void drawSparkBurst(Canvas canvas, float cx, float cy, float r) {
        for (int i = 0; i < 8; i++) {
            double a = (Math.PI * 2.0 * i) / 8.0;
            canvas.drawLine(
                    cx + (float) Math.cos(a) * r * 0.35f,
                    cy + (float) Math.sin(a) * r * 0.35f,
                    cx + (float) Math.cos(a) * r,
                    cy + (float) Math.sin(a) * r,
                    strokePaint
            );
        }
    }
}
