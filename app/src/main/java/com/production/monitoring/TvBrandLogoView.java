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
 * Нативный анимированный логотип «МСК-Технологии» для Android TV (рендерится на GPU Skia/OpenGL).
 * Отображает 24 вращающихся луча, круглое окно с живым небом/погодой в Саратове и сезонный листок.
 */
public class TvBrandLogoView extends View {

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint strokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF rect = new RectF();
    private final Path clipCircle = new Path();
    private final Path leafPath = new Path();

    private boolean isDark = false;
    private boolean isLoading = false;
    private boolean isFocusedVisual = false;
    private String weatherCond = "clear";   // clear, partly, cloudy, fog, rain, snow, storm
    private String timeOfDay = "day";       // morning, day, evening, night
    private String season = "summer";       // winter, spring, summer, autumn
    private String holidayId = "none";

    private float animSec = 0f;
    private float rayAngle = 0f;
    private long lastTickMs = 0L;
    private ValueAnimator animator;

    public TvBrandLogoView(Context context) {
        super(context);
        strokePaint.setStyle(Paint.Style.STROKE);
        strokePaint.setStrokeCap(Paint.Cap.ROUND);
        setClickable(true);
        setFocusable(true);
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
        this.weatherCond = condition != null ? condition : "clear";
        this.timeOfDay = tod != null ? tod : "day";
        this.season = seasonName != null ? seasonName : "summer";
        this.holidayId = holiday != null ? holiday : "none";
        invalidate();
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
            float speed = isLoading ? 190f : 14f;
            rayAngle = (rayAngle + speed * dt) % 360f;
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
        float pad = size * 0.045f;
        float outerR = size * 0.5f - pad;

        // 1. Внешний круглый корпус логотипа
        paint.setShader(null);
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(isDark ? Color.parseColor("#1a2232") : Color.WHITE);
        canvas.drawCircle(cx, cy, outerR, paint);

        strokePaint.setShader(null);
        strokePaint.setStrokeWidth(Math.max(2f, size * (isFocusedVisual ? 0.03f : 0.016f)));
        if (isFocusedVisual) {
            strokePaint.setColor(Color.parseColor("#FEC035"));
        } else if (isLoading) {
            strokePaint.setColor(Color.parseColor("#F69841"));
        } else {
            strokePaint.setColor(isDark ? Color.parseColor("#2e3c52") : Color.parseColor("#e6e1da"));
        }
        canvas.drawCircle(cx, cy, outerR - strokePaint.getStrokeWidth() * 0.5f, strokePaint);

        // Коэффициент координат 100x100 SVG -> px
        float u = (outerR * 1.92f) / 100f;
        canvas.save();
        canvas.translate(cx - 50f * u, cy - 50f * u);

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

        // 3. Небо и погода внутри круглого окна (r = 24.5u)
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

        // 4. Оранжевая круглая рама окна и крестовина импостов
        Shader orangeGrad = new LinearGradient(
                22f * u, 22f * u, 78f * u, 78f * u,
                new int[]{Color.parseColor("#FEC035"), Color.parseColor("#FB963B"), Color.parseColor("#EA8225")},
                new float[]{0f, 0.48f, 1f},
                Shader.TileMode.CLAMP
        );
        paint.setShader(orangeGrad);
        // Вертикальный и горизонтальный импосты
        canvas.drawRect(47.0f * u, 25.5f * u, 53.0f * u, 74.5f * u, paint);
        canvas.drawRect(25.5f * u, 47.0f * u, 74.5f * u, 53.0f * u, paint);

        strokePaint.setShader(orangeGrad);
        strokePaint.setStrokeWidth(6.4f * u);
        canvas.drawCircle(50f * u, 50f * u, 24.8f * u, strokePaint);
        strokePaint.setShader(null);
        paint.setShader(null);

        // Светлый блик на верхней дуге рамы
        strokePaint.setColor(Color.argb(210, 255, 244, 194));
        strokePaint.setStrokeWidth(2.0f * u);
        rect.set(28.2f * u, 28.2f * u, 71.8f * u, 71.8f * u);
        canvas.drawArc(rect, 200f, 65f, false, strokePaint);

        // 5. Фирменный сезонный листок с лёгким покачиванием
        float leafSwing = (float) Math.sin(animSec * 1.6f) * 3.8f;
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
            // Луна и мерцающие звёзды
            paint.setColor(Color.parseColor("#FFF4C2"));
            canvas.drawCircle(39f * u, 37f * u, 4.4f * u, paint);
            float twinkle = 0.55f + 0.45f * (float) Math.sin(animSec * 2.8f);
            paint.setAlpha((int) (230 * twinkle));
            canvas.drawCircle(61f * u, 35f * u, 1.3f * u, paint);
            canvas.drawCircle(34f * u, 60f * u, 1.1f * u, paint);
            canvas.drawCircle(63f * u, 58f * u, 1.4f * u, paint);
            paint.setAlpha(255);
        } else if ("clear".equals(weatherCond) || "partly".equals(weatherCond)) {
            paint.setColor(Color.parseColor("#FFE066"));
            canvas.drawCircle(38f * u, 38f * u, 5.2f * u, paint);
        }

        if ("partly".equals(weatherCond) || "cloudy".equals(weatherCond)
                || "rain".equals(weatherCond) || "snow".equals(weatherCond) || "storm".equals(weatherCond)) {
            float drift = (float) Math.sin(animSec * 0.7f) * 2.2f * u;
            paint.setColor("storm".equals(weatherCond)
                    ? Color.parseColor("#64748B")
                    : Color.argb(235, 245, 250, 255));
            canvas.drawCircle(44f * u + drift, 42f * u, 5.5f * u, paint);
            canvas.drawCircle(52f * u + drift, 40f * u, 6.4f * u, paint);
            canvas.drawCircle(59f * u + drift, 43f * u, 4.8f * u, paint);
        }

        if ("rain".equals(weatherCond) || "storm".equals(weatherCond)) {
            strokePaint.setColor(Color.argb(215, 186, 230, 253));
            strokePaint.setStrokeWidth(1.3f * u);
            float fall = (animSec * 18f) % 14f;
            for (int i = 0; i < 4; i++) {
                float x = (36f + i * 8f) * u;
                float y = (50f + ((fall + i * 3.5f) % 14f)) * u;
                canvas.drawLine(x, y, x - 1.6f * u, y + 4.5f * u, strokePaint);
            }
        } else if ("snow".equals(weatherCond) || "new_year".equals(holidayId)) {
            paint.setColor(Color.argb(230, 255, 255, 255));
            float fall = (animSec * 9f) % 24f;
            for (int i = 0; i < 6; i++) {
                float x = (33f + i * 6.5f + (float) Math.sin(animSec * 1.5f + i) * 2f) * u;
                float y = (34f + ((fall + i * 4.3f) % 28f)) * u;
                canvas.drawCircle(x, y, 1.35f * u, paint);
            }
        }
    }
}
