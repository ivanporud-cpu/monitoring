package com.production.monitoring;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Shader;
import android.view.View;

/**
 * Фоновый аппаратный погодный слой (60 FPS на Skia GPU), расположенный позади сетки плиток на Android TV.
 * Создаёт эффект живой погоды за окном: снег, дождь, гроза, туман, облака и ночные звёзды
 * без ущерба для читаемости текста на плитках.
 */
public class TvWeatherBackdropView extends View {

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint strokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF oval = new RectF();
    private final Path moonPath = new Path();
    private final float density;

    private Shader cachedBgShader;
    private int cachedW = -1;
    private int cachedH = -1;
    private boolean cachedDark = false;
    private String cachedCond = "";
    private String cachedTod = "";

    private boolean darkTheme = false;
    private String weatherCond = "clear";
    private String timeOfDay = "day";
    private String holidayId = "none";
    private int windMs = 0;
    private double moonPhase01 = 0.5;
    private float animSec = 0f;

    // Детерминированные параметры 36 частиц для плавного параллакса (3 слоя глубины)
    private static final int PARTICLE_COUNT = 36;
    private final float[] pxSeed = new float[PARTICLE_COUNT];
    private final float[] pySeed = new float[PARTICLE_COUNT];
    private final float[] depth = new float[PARTICLE_COUNT];
    private final float[] phase = new float[PARTICLE_COUNT];

    public TvWeatherBackdropView(Context context) {
        super(context);
        this.density = context.getResources().getDisplayMetrics().density;
        strokePaint.setStyle(Paint.Style.STROKE);
        strokePaint.setStrokeCap(Paint.Cap.ROUND);
        for (int i = 0; i < PARTICLE_COUNT; i++) {
            pxSeed[i] = ((i * 37 + 13) % 100) / 100f;
            pySeed[i] = ((i * 53 + 29) % 100) / 100f;
            depth[i] = 0.45f + (i % 3) * 0.30f; // 0.45, 0.75, 1.05
            phase[i] = (i * 0.73f) % 6.283f;
        }
    }

    public void setThemeAndWeather(boolean dark, String cond, String tod, String holiday, int wind) {
        setThemeAndWeather(dark, cond, tod, holiday, wind, this.moonPhase01);
    }

    public void setThemeAndWeather(boolean dark, String cond, String tod, String holiday, int wind, double moonPhase) {
        this.darkTheme = dark;
        this.weatherCond = cond != null ? cond : "clear";
        this.timeOfDay = tod != null ? tod : "day";
        this.holidayId = holiday != null ? holiday : "none";
        this.windMs = Math.max(0, wind);
        this.moonPhase01 = ((moonPhase % 1.0) + 1.0) % 1.0;
        cachedW = -1;
        invalidate();
    }

    public void setAnimTimeSec(float sec) {
        this.animSec = sec;
        invalidate();
    }

    private void ensureBgShader(int w, int h) {
        if (w == cachedW && h == cachedH && darkTheme == cachedDark
                && weatherCond.equals(cachedCond) && timeOfDay.equals(cachedTod)) return;
        cachedW = w;
        cachedH = h;
        cachedDark = darkTheme;
        cachedCond = weatherCond;
        cachedTod = timeOfDay;

        if ("night".equals(timeOfDay)) {
            int cTop = Color.parseColor("#071022");
            int cBot = "new_year".equals(holidayId) ? Color.parseColor("#132347") : Color.parseColor("#121936");
            cachedBgShader = new LinearGradient(0, 0, w, h, cTop, cBot, Shader.TileMode.CLAMP);
        } else if ("evening".equals(timeOfDay)) {
            int cTop = darkTheme ? Color.parseColor("#181D38") : Color.parseColor("#3B4D78");
            int cMid = darkTheme ? Color.parseColor("#3B2D4A") : Color.parseColor("#8B6478");
            int cBot = darkTheme ? Color.parseColor("#241B2F") : Color.parseColor("#D8A488");
            cachedBgShader = new LinearGradient(0, 0, 0, h, new int[]{cTop, cMid, cBot}, new float[]{0f, 0.55f, 1f}, Shader.TileMode.CLAMP);
        } else if ("morning".equals(timeOfDay)) {
            int cTop = darkTheme ? Color.parseColor("#13233D") : Color.parseColor("#DCEBFB");
            int cBot = darkTheme ? Color.parseColor("#242942") : Color.parseColor("#FBEAD6");
            cachedBgShader = new LinearGradient(0, 0, 0, h, cTop, cBot, Shader.TileMode.CLAMP);
        } else if (darkTheme) {
            int cTop = "storm".equals(weatherCond) ? Color.parseColor("#0B1120") : Color.parseColor("#0D1526");
            int cBot = "new_year".equals(holidayId) ? Color.parseColor("#16213E") : Color.parseColor("#18133A");
            cachedBgShader = new LinearGradient(0, 0, w, h, cTop, cBot, Shader.TileMode.CLAMP);
        } else {
            int cTop = ("rain".equals(weatherCond) || "storm".equals(weatherCond) || "fog".equals(weatherCond))
                    ? Color.parseColor("#E3EAF2") : Color.parseColor("#EAF2FA");
            int cBot = Color.parseColor("#F4F2EE");
            cachedBgShader = new LinearGradient(0, 0, 0, h, cTop, cBot, Shader.TileMode.CLAMP);
        }
    }

    @Override
    protected void onDraw(Canvas canvas) {
        int w = getWidth();
        int h = getHeight();
        if (w <= 0 || h <= 0) return;
        ensureBgShader(w, h);

        // 1. Базовый градиент фона экрана
        paint.setStyle(Paint.Style.FILL);
        paint.setShader(cachedBgShader);
        canvas.drawRect(0, 0, w, h, paint);
        paint.setShader(null);

        boolean isSnow = "snow".equals(weatherCond) || "new_year".equals(holidayId);
        boolean isRain = "rain".equals(weatherCond) || "storm".equals(weatherCond);
        boolean isFog = "fog".equals(weatherCond);
        boolean isCloudy = "cloudy".equals(weatherCond) || "partly".equals(weatherCond);
        boolean isDaySun = !"night".equals(timeOfDay) && ("clear".equals(weatherCond) || "partly".equals(weatherCond));
        boolean isNightMoon = "night".equals(timeOfDay) && ("clear".equals(weatherCond) || "partly".equals(weatherCond));

        // 2. Погодные слои за плитками
        if (isDaySun) {
            drawSunGlowBackdrop(canvas, w, h, "clear".equals(weatherCond));
        } else if (isNightMoon) {
            drawStarsBackdrop(canvas, w, h);
            float moonR = Math.max(22f * density, Math.min(w, h) * 0.048f);
            drawMoonPhase(canvas, paint, moonPath, oval, w * 0.86f, h * 0.14f, moonR, moonPhase01, true);
        }
        if (isSnow) {
            drawSnowBackdrop(canvas, w, h);
        } else if (isRain) {
            drawRainBackdrop(canvas, w, h, "storm".equals(weatherCond));
        } else if (isFog) {
            drawFogBackdrop(canvas, w, h);
        } else if (isCloudy) {
            drawCloudsBackdrop(canvas, w, h);
        } else if (!isNightMoon && ("night".equals(timeOfDay) || darkTheme)) {
            drawStarsBackdrop(canvas, w, h);
        }
    }

    private void drawSunGlowBackdrop(Canvas canvas, int w, int h, boolean strongClear) {
        float pulse = 0.88f + 0.12f * (float) Math.sin(animSec * 0.65f);
        float sx = w * 0.86f;
        float sy = h * 0.12f;
        float baseR = Math.min(w, h) * (strongClear ? 0.34f : 0.25f) * pulse;
        int warmA1 = darkTheme ? (strongClear ? 24 : 15) : (strongClear ? 44 : 28);
        int warmA2 = darkTheme ? 10 : 18;
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(Color.argb(warmA2, 255, 224, 130));
        canvas.drawCircle(sx, sy, baseR * 1.35f, paint);
        paint.setColor(Color.argb(warmA1, 255, 236, 168));
        canvas.drawCircle(sx, sy, baseR * 0.72f, paint);

        // Небольшие мягкие солнечные боке-блики по диагонали (не перекрывают контент)
        for (int i = 0; i < 4; i++) {
            float t = 0.22f + i * 0.18f + (float) Math.sin(animSec * 0.45f + i) * 0.025f;
            float bx = sx - w * 0.55f * t;
            float by = sy + h * 0.52f * t;
            float br = (12f + (i % 3) * 10f) * density;
            paint.setColor(Color.argb(darkTheme ? 16 : 30, 255, 241, 184));
            canvas.drawCircle(bx, by, br, paint);
        }
    }

    private void drawSnowBackdrop(Canvas canvas, int w, int h) {
        float windDrift = (windMs >= 5 ? 28f : 12f) * density;
        for (int i = 0; i < PARTICLE_COUNT; i++) {
            float d = depth[i];
            float speedY = (26f + d * 34f) * density;
            float y = ((pySeed[i] * h) + animSec * speedY) % (h + 24f * density) - 12f * density;
            float sway = (float) Math.sin(animSec * (0.9f + d * 0.6f) + phase[i]) * (18f * density * d);
            float x = ((pxSeed[i] * w) + animSec * windDrift * d + sway) % (w + 24f * density);
            if (x < 0) x += w;

            float r = (2.2f + d * 2.6f) * density;
            int alpha = darkTheme ? Math.round(90 + d * 85) : Math.round(75 + d * 75);
            paint.setColor(darkTheme ? Color.argb(alpha, 232, 245, 255) : Color.argb(alpha, 148, 192, 228));
            canvas.drawCircle(x, y, r, paint);
        }
    }

    private void drawRainBackdrop(Canvas canvas, int w, int h, boolean storm) {
        float slant = (windMs >= 5 ? 16f : 7f) * density;
        for (int i = 0; i < PARTICLE_COUNT; i++) {
            float d = depth[i];
            float speedY = (260f + d * 210f) * density;
            float len = (14f + d * 12f) * density;
            float y = ((pySeed[i] * h) + animSec * speedY) % (h + len * 2f) - len;
            float x = ((pxSeed[i] * w) - animSec * slant * 2.2f * d) % (w + 40f * density);
            if (x < 0) x += w;

            int alpha = darkTheme ? Math.round(55 + d * 60) : Math.round(45 + d * 55);
            strokePaint.setColor(darkTheme ? Color.argb(alpha, 147, 197, 253) : Color.argb(alpha, 71, 130, 188));
            strokePaint.setStrokeWidth((1.0f + d * 0.7f) * density);
            canvas.drawLine(x, y, x - slant * 0.55f, y + len, strokePaint);
        }
        // Редкая мягкая вспышка молнии при грозе
        if (storm) {
            float flashCycle = animSec % 7.5f;
            if (flashCycle > 6.95f && flashCycle < 7.12f) {
                paint.setColor(Color.argb(darkTheme ? 38 : 26, 224, 242, 254));
                canvas.drawRect(0, 0, w, h, paint);
            }
        }
    }

    private void drawFogBackdrop(Canvas canvas, int w, int h) {
        for (int i = 0; i < 6; i++) {
            float dir = (i % 2 == 0) ? 1f : -1f;
            float dx = (float) Math.sin(animSec * (0.18f + i * 0.04f) + i) * w * 0.14f * dir;
            float cy = h * (0.14f + i * 0.16f);
            float rh = h * 0.14f;
            int alpha = darkTheme ? 24 : 46;
            paint.setColor(darkTheme ? Color.argb(alpha, 186, 210, 236) : Color.argb(alpha, 255, 255, 255));
            oval.set(-w * 0.18f + dx, cy - rh, w * 1.18f + dx, cy + rh);
            canvas.drawOval(oval, paint);
        }
    }

    private void drawCloudsBackdrop(Canvas canvas, int w, int h) {
        int alpha = darkTheme ? 18 : 34;
        paint.setColor(darkTheme ? Color.argb(alpha, 148, 179, 218) : Color.argb(alpha, 255, 255, 255));
        for (int i = 0; i < 5; i++) {
            float cw = w * (0.32f + (i % 3) * 0.10f);
            float ch = h * 0.12f;
            float speed = (10f + i * 3.5f) * density;
            float x = ((pxSeed[i * 4] * w) + animSec * speed) % (w + cw) - cw * 0.5f;
            float y = h * (0.12f + i * 0.18f);
            oval.set(x - cw * 0.5f, y - ch * 0.5f, x + cw * 0.5f, y + ch * 0.5f);
            canvas.drawOval(oval, paint);
        }
    }

    private void drawStarsBackdrop(Canvas canvas, int w, int h) {
        for (int i = 0; i < 24; i++) {
            float x = pxSeed[i] * w;
            float y = pySeed[i] * h;
            float tw = 0.35f + 0.65f * (float) Math.abs(Math.sin(animSec * (0.8f + depth[i]) + phase[i]));
            paint.setColor(Color.argb(Math.round(95 * tw), 224, 242, 254));
            canvas.drawCircle(x, y, (1.1f + depth[i] * 0.9f) * density, paint);
        }
    }

    /**
     * Векторная GPU-отрисовка реальной фазы Луны (месяц, четверть, прибывающая/убывающая, полнолуние)
     * без offscreen saveLayer: phase01 = 0.0 (новолуние) .. 0.25 (растущий) .. 0.5 (полнолуние) .. 0.75 (убывающий).
     */
    public static void drawMoonPhase(Canvas canvas, Paint p, Path path, RectF tmpOval,
                                     float cx, float cy, float r, double phase01, boolean drawCraters) {
        if (r < 2f) return;
        double phase = ((phase01 % 1.0) + 1.0) % 1.0;
        double illum = 0.5 * (1.0 - Math.cos(phase * 2.0 * Math.PI)); // 0..1

        p.setShader(null);
        p.setStyle(Paint.Style.FILL);

        // 1. Мягкое лунное гало (пропорционально реальной освещённости Луны)
        if (illum > 0.04) {
            int haloOuterA = (int) Math.round(12 + illum * 22);
            int haloInnerA = (int) Math.round(20 + illum * 34);
            p.setColor(Color.argb(haloOuterA, 255, 244, 198));
            canvas.drawCircle(cx, cy, r * 2.15f, p);
            p.setColor(Color.argb(haloInnerA, 255, 247, 212));
            canvas.drawCircle(cx, cy, r * 1.42f, p);
        }

        // 2. Пепельный свет неосвещённой части диска (чтобы диск Луны угадывался даже при тонком месяце)
        p.setColor(Color.argb(68, 28, 45, 78));
        canvas.drawCircle(cx, cy, r, p);

        if (phase < 0.035 || phase > 0.965) {
            return;
        }

        // 3. Освещённый серп / диск по точной геометрии терминатора
        path.reset();
        float rx = (float) (Math.abs(Math.cos(phase * 2.0 * Math.PI)) * r);
        tmpOval.set(cx - r, cy - r, cx + r, cy + r);

        if (phase <= 0.5) {
            // Растущая Луна — освещена правая сторона
            path.arcTo(tmpOval, -90f, 180f, true);
            if (rx < 0.35f) {
                path.lineTo(cx, cy - r);
            } else {
                tmpOval.set(cx - rx, cy - r, cx + rx, cy + r);
                // phase < 0.25 -> серп (терминатор выгнут вправо), phase > 0.25 -> больше половины (влево)
                path.arcTo(tmpOval, 90f, phase < 0.25 ? -180f : 180f, false);
            }
        } else {
            // Убывающая Луна — освещена левая сторона
            path.arcTo(tmpOval, 90f, 180f, true);
            if (rx < 0.35f) {
                path.lineTo(cx, cy + r);
            } else {
                tmpOval.set(cx - rx, cy - r, cx + rx, cy + r);
                // phase < 0.75 -> больше половины (вправо), phase > 0.75 -> серп (влево)
                path.arcTo(tmpOval, -90f, phase < 0.75 ? 180f : -180f, false);
            }
        }
        path.close();

        p.setColor(Color.parseColor("#FFF6CC"));
        canvas.drawPath(path, p);

        // 4. Лёгкие кратеры внутри освещённой части (для крупной Луны на фоне)
        if (drawCraters && illum > 0.15) {
            canvas.save();
            canvas.clipPath(path);
            p.setColor(Color.argb(38, 180, 168, 128));
            canvas.drawCircle(cx - r * 0.24f, cy - r * 0.18f, r * 0.22f, p);
            canvas.drawCircle(cx + r * 0.28f, cy + r * 0.14f, r * 0.17f, p);
            canvas.drawCircle(cx + r * 0.06f, cy - r * 0.38f, r * 0.12f, p);
            canvas.restore();
        }
    }
}
