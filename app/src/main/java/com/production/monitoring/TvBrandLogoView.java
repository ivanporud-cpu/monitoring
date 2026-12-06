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

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint strokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF rect = new RectF();
    private final Path clipCircle = new Path();
    private final Path leafPath = new Path();
    private final Path tmpPath = new Path();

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

        float pad = size * 0.045f;
        float outerR = size * 0.5f - pad;

        // 1. Внешний круглый корпус логотипа
        paint.setShader(null);
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(isDark ? Color.parseColor("#1A2232") : Color.WHITE);
        canvas.drawCircle(cx, cy, outerR, paint);

        strokePaint.setShader(null);
        strokePaint.setStrokeWidth(Math.max(2f, size * (isFocusedVisual ? 0.032f : 0.016f)));
        if (isFocusedVisual) {
            strokePaint.setColor(Color.parseColor("#FEC035"));
        } else if (isLoading) {
            strokePaint.setColor(Color.parseColor("#F69841"));
        } else if ("new_year".equals(holidayId)) {
            strokePaint.setColor(Color.parseColor("#38BDF8"));
        } else {
            strokePaint.setColor(isDark ? Color.parseColor("#2E3C52") : Color.parseColor("#E6E1DA"));
        }
        canvas.drawCircle(cx, cy, outerR - strokePaint.getStrokeWidth() * 0.5f, strokePaint);

        // Коэффициент координат 100x100 SVG -> px
        float u = (outerR * 1.92f) / 100f;
        canvas.save();
        canvas.translate(cx - 50f * u, cy - 50f * u);

        // Праздничные элементы заднего плана (салют, триколор, венок и т.д.)
        drawHolidayBackProps(canvas, u);

        // Лёгкое покачивание самого логотипа для космической/праздничных тем
        if ("cosmonautics_day".equals(holidayId)) {
            canvas.translate(0f, (float) Math.sin(animSec * 1.6f) * 2.2f * u);
            canvas.rotate((float) Math.sin(animSec * 1.05f) * 2.6f, 50f * u, 50f * u);
        } else if ("labor_day".equals(holidayId)) {
            canvas.translate(0f, (float) Math.sin(animSec * 1.85f) * 2.0f * u);
        }

        // 2. 24 вращающихся луча солнца
        canvas.save();
        canvas.rotate(rayAngle, 50f * u, 50f * u);
        paint.setColor(Color.parseColor("#F69841"));
        for (int i = 0; i < 24; i++) {
            canvas.save();
            canvas.rotate(i * 15f, 50f * u, 50f * u);
            rect.set(48.4f * u, 4.5f * u, 51.6f * u, 16.5f * u);
            canvas.drawRoundRect(rect, 1.0f * u, 1.0f * u, paint);
            canvas.restore();
        }
        canvas.restore();

        // 3. Небо и живая погода внутри круглого окна (r = 24.4u)
        float winR = 24.4f * u;
        canvas.save();
        clipCircle.reset();
        clipCircle.addCircle(50f * u, 50f * u, winR, Path.Direction.CW);
        canvas.clipPath(clipCircle);

        int[] skyColors = resolveSkyColors();
        paint.setShader(new LinearGradient(
                50f * u, 25f * u, 50f * u, 75f * u,
                skyColors[0], skyColors[1], Shader.TileMode.CLAMP
        ));
        canvas.drawRect(25f * u, 25f * u, 75f * u, 75f * u, paint);
        paint.setShader(null);

        drawWeatherInsideWindow(canvas, u);
        canvas.restore();

        // 4. Распашные створки окна (с 3D-перспективой 0° -> 138°, как в веб-версии!)
        drawSwingingWindowSashes(canvas, u, winR);

        // 5. Оранжевая круглая рама окна
        Shader orangeGrad = new LinearGradient(
                22f * u, 22f * u, 78f * u, 78f * u,
                new int[]{Color.parseColor("#FEC035"), Color.parseColor("#FB963B"), Color.parseColor("#EA8225")},
                new float[]{0f, 0.48f, 1f},
                Shader.TileMode.CLAMP
        );
        // Вертикальный и горизонтальный импосты (становятся чуть прозрачнее, когда створки распахнуты)
        paint.setShader(orangeGrad);
        int impostAlpha = Math.round(255f - sashOpenProg * 120f);
        paint.setAlpha(impostAlpha);
        canvas.drawRect(47.2f * u, 25.5f * u, 52.8f * u, 74.5f * u, paint);
        canvas.drawRect(25.5f * u, 47.2f * u, 74.5f * u, 52.8f * u, paint);
        paint.setAlpha(255);

        strokePaint.setShader(orangeGrad);
        strokePaint.setStrokeWidth(6.4f * u);
        canvas.drawCircle(50f * u, 50f * u, 24.8f * u, strokePaint);
        strokePaint.setShader(null);
        paint.setShader(null);

        // Светлый блик на верхней дуге рамы
        strokePaint.setColor(Color.argb(215, 255, 244, 194));
        strokePaint.setStrokeWidth(2.0f * u);
        rect.set(28.2f * u, 28.2f * u, 71.8f * u, 71.8f * u);
        canvas.drawArc(rect, 200f, 65f, false, strokePaint);

        // 6. Фирменный сезонный листок (живее качается на ветру)
        float leafAmp = isWindy ? 8.5f : 3.8f;
        float leafFreq = isWindy ? 3.4f : 1.55f;
        float leafSwing = (float) Math.sin(animSec * leafFreq) * leafAmp;
        canvas.save();
        canvas.rotate(leafSwing, 58f * u, 43f * u);

        int[] leafColors = resolveLeafColors();
        paint.setShader(new LinearGradient(
                54f * u, 22f * u, 79f * u, 47f * u,
                leafColors[0], leafColors[1], Shader.TileMode.CLAMP
        ));
        leafPath.reset();
        leafPath.moveTo(54.5f * u, 34f * u);
        leafPath.cubicTo(54.5f * u, 25.8f * u, 60.2f * u, 22f * u, 68.5f * u, 22f * u);
        leafPath.lineTo(77.2f * u, 22f * u);
        leafPath.quadTo(79f * u, 22f * u, 79f * u, 23.8f * u);
        leafPath.lineTo(79f * u, 34.5f * u);
        leafPath.cubicTo(79f * u, 42.8f * u, 73.5f * u, 46.8f * u, 64.5f * u, 46.8f * u);
        leafPath.lineTo(54.5f * u, 46.8f * u);
        leafPath.close();
        canvas.drawPath(leafPath, paint);
        paint.setShader(null);

        strokePaint.setColor(Color.WHITE);
        strokePaint.setStrokeWidth(2.3f * u);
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
     * Рисует две распашные створки окна (левую и правую), открывающиеся на 138° с 3D-перспективой.
     */
    private void drawSwingingWindowSashes(Canvas canvas, float u, float winR) {
        float deg = sashOpenProg * 136f;
        double rad = Math.toRadians(deg);
        float cos = (float) Math.cos(rad);
        float sin = (float) Math.sin(rad);

        // Левая створка (петля на x=27.5, y=50)
        drawSingleSash(canvas, u, 27.5f, 50f, winR, cos, sin, true);
        // Правая створка (петля на x=72.5, y=50)
        drawSingleSash(canvas, u, 72.5f, 50f, winR, cos, sin, false);
    }

    private void drawSingleSash(Canvas canvas, float u, float hx, float hy, float winR, float cos, float sin, boolean isLeft) {
        float sashW = 22.0f * u;
        float sashH = 38.0f * u;
        float topY = (hy - 19f) * u;
        float botY = (hy + 19f) * u;
        float x0 = hx * u;
        float dir = isLeft ? 1f : -1f;
        float x1 = x0 + dir * sashW * cos;
        float perspDy = sin * sashH * 0.16f;

        tmpPath.reset();
        tmpPath.moveTo(x0, topY);
        tmpPath.lineTo(x1, topY - perspDy);
        tmpPath.lineTo(x1, botY + perspDy);
        tmpPath.lineTo(x0, botY);
        tmpPath.close();

        // Полупрозрачное стекло створки (чуть ярче в закрытом положении, почти прозрачное когда распахнуто)
        int glassAlpha = Math.round(118f - sashOpenProg * 42f);
        paint.setShader(null);
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(Color.argb(glassAlpha, 210, 238, 255));
        canvas.save();
        if (sashOpenProg < 0.08f) {
            clipCircle.reset();
            clipCircle.addCircle(50f * u, 50f * u, winR, Path.Direction.CW);
            canvas.clipPath(clipCircle);
        }
        canvas.drawPath(tmpPath, paint);

        // Диагональный блик на стекле створки
        strokePaint.setColor(Color.argb(Math.round(145f - sashOpenProg * 40f), 255, 255, 255));
        strokePaint.setStrokeWidth(2.2f * u);
        float mx0 = x0 + (x1 - x0) * 0.25f;
        float mx1 = x0 + (x1 - x0) * 0.72f;
        canvas.drawLine(mx0, topY + 6f * u, mx1, botY - 8f * u, strokePaint);

        // Тонкий ПВХ-профиль створки
        strokePaint.setColor(Color.argb(Math.round(205f - sashOpenProg * 30f), 255, 255, 255));
        strokePaint.setStrokeWidth(1.9f * u);
        canvas.drawPath(tmpPath, strokePaint);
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
        } else if ("snow".equals(weatherCond) || "new_year".equals(holidayId)) {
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
            // Ракета на наклонной орбите вокруг логотипа
            float a = animSec * 1.4f;
            float rx = 40f * u, ry = 14f * u;
            float ox = rx * (float) Math.cos(a);
            float oy = ry * (float) Math.sin(a);
            float tilt = -0.32f;
            float x = 50f * u + ox * (float) Math.cos(tilt) - oy * (float) Math.sin(tilt);
            float y = 50f * u + ox * (float) Math.sin(tilt) + oy * (float) Math.cos(tilt);
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(Color.parseColor("#F97316"));
            canvas.drawCircle(x, y, 3.6f * u, paint);
            paint.setColor(Color.parseColor("#F8FAFC"));
            canvas.drawCircle(x + 1.2f * u, y - 0.8f * u, 2.6f * u, paint);
        } else if ("new_year".equals(holidayId)) {
            // Мерцающие огоньки по контуру
            int[] cols = {Color.parseColor("#EF4444"), Color.parseColor("#FACC15"), Color.parseColor("#22C55E"), Color.parseColor("#38BDF8")};
            paint.setStyle(Paint.Style.FILL);
            for (int i = 0; i < 8; i++) {
                double ang = (Math.PI * 2.0 * i) / 8.0;
                float gx = 50f * u + (float) Math.cos(ang) * 44f * u;
                float gy = 50f * u + (float) Math.sin(ang) * 44f * u;
                float glow = 0.45f + 0.55f * (float) Math.abs(Math.sin(animSec * 3.0f + i * 0.9f));
                paint.setColor(cols[i % cols.length]);
                paint.setAlpha((int) (255 * glow));
                canvas.drawCircle(gx, gy, 2.3f * u, paint);
            }
            paint.setAlpha(255);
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
