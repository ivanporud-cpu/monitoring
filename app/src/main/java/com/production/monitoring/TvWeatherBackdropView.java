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
            int cTop = darkTheme ? Color.parseColor("#101D34") : Color.parseColor("#768FB2");
            int cMid = darkTheme ? Color.parseColor("#1E2942") : Color.parseColor("#A3A8BC");
            int cBot = darkTheme ? Color.parseColor("#2E2B3E") : Color.parseColor("#D4C2B2");
            cachedBgShader = new LinearGradient(0, 0, 0, h, new int[]{cTop, cMid, cBot}, new float[]{0f, 0.52f, 1f}, Shader.TileMode.CLAMP);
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

        boolean isSnow = "snow".equals(weatherCond);
        boolean isRain = "rain".equals(weatherCond) || "storm".equals(weatherCond) || "hail".equals(weatherCond);
        boolean isFog = "fog".equals(weatherCond);
        boolean isCloudy = "cloudy".equals(weatherCond) || "partly".equals(weatherCond);
        boolean isNightMoon = "night".equals(timeOfDay) && ("clear".equals(weatherCond) || "partly".equals(weatherCond));

        // 2. Погодные слои за плитками (без круглых солнечных/боке-пятен)
        if (isNightMoon) {
            drawStarsBackdrop(canvas, w, h);
            float moonR = Math.max(22f * density, Math.min(w, h) * 0.048f);
            drawMoonPhase(canvas, paint, moonPath, oval, w * 0.86f, h * 0.14f, moonR, moonPhase01, true);
        }
        if (isSnow) {
            drawSnowBackdrop(canvas, w, h);
        } else if (isRain) {
            drawCloudsBackdrop(canvas, w, h, true);
            drawRainBackdrop(canvas, w, h, "storm".equals(weatherCond) || "hail".equals(weatherCond));
        } else if (isFog) {
            drawFogBackdrop(canvas, w, h);
        } else if (isCloudy) {
            drawCloudsBackdrop(canvas, w, h, false);
        } else if (!isNightMoon && ("night".equals(timeOfDay) || darkTheme)) {
            drawStarsBackdrop(canvas, w, h);
        }

        if (windMs >= 6) {
            oval.set(0f, 0f, w, h);
            boolean darkBg = darkTheme || "night".equals(timeOfDay) || "evening".equals(timeOfDay);
            drawExpressiveWind(canvas, strokePaint, paint, moonPath, oval, animSec, density, windMs, darkBg, 1.3f, true);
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

    private void drawCloudsBackdrop(Canvas canvas, int w, int h, boolean overcast) {
        boolean darkSky = darkTheme || "night".equals(timeOfDay);
        boolean storm = overcast && ("storm".equals(weatherCond) || "hail".equals(weatherCond));
        int count = overcast ? 7 : ("cloudy".equals(weatherCond) ? 6 : 4);
        for (int i = 0; i < count; i++) {
            float layerDepth = (i % 2 == 0) ? 0.72f : 1.0f;
            float cw = w * (0.28f + (i % 3) * 0.09f) * layerDepth;
            float ch = cw * 0.38f;
            float speed = (8f + i * 2.8f + Math.min(18, windMs) * 1.4f) * density * layerDepth;
            float span = w + cw * 1.35f;
            float x = ((pxSeed[i * 4] * span) + animSec * speed) % span - cw * 0.65f;
            float y = h * (0.09f + (i * 0.135f) % 0.72f);
            float alphaScale = overcast ? (0.68f * layerDepth) : (0.82f * layerDepth);
            drawRealisticCloud(canvas, paint, oval, x, y, cw, ch, darkSky, timeOfDay, storm || overcast, alphaScale, i);
        }
    }

    /**
     * Рисует объёмное многослойное кучевое облако (тень снизу, пушистые клубы, светлая верхушка)
     * без выделения объектов в onDraw. Используется и на фоне, и внутри плиток смен.
     */
    public static void drawRealisticCloud(
            Canvas canvas, Paint p, RectF tmpOval,
            float cx, float cy, float cw, float ch,
            boolean darkSky, String tod, boolean overcast,
            float alphaScale, int variant
    ) {
        drawRealisticCloud(canvas, p, tmpOval, cx, cy, cw, ch, darkSky, tod, overcast, alphaScale, variant, null, false);
    }

    private static int darkenRgb(int rgb, float factor) {
        int r = Math.max(0, Math.min(255, Math.round(Color.red(rgb) * factor)));
        int g = Math.max(0, Math.min(255, Math.round(Color.green(rgb) * factor)));
        int b = Math.max(0, Math.min(255, Math.round(Color.blue(rgb) * factor)));
        return Color.rgb(r, g, b);
    }

    public static void drawRealisticCloud(
            Canvas canvas, Paint p, RectF tmpOval,
            float cx, float cy, float cw, float ch,
            boolean darkSky, String tod, boolean overcast,
            float alphaScale, int variant,
            android.graphics.MaskFilter blurFilter, boolean hazyDark
    ) {
        if (cw < 12f || ch < 6f) return;
        p.setShader(null);
        p.setStyle(Paint.Style.FILL);

        int shadowCol;
        int bodyCol;
        int highlightCol;

        if ("night".equals(tod) || darkSky) {
            shadowCol = overcast ? Color.rgb(24, 34, 52) : Color.rgb(34, 49, 74);
            bodyCol = overcast ? Color.rgb(52, 68, 94) : Color.rgb(74, 98, 134);
            highlightCol = overcast ? Color.rgb(86, 108, 140) : Color.rgb(138, 170, 212);
        } else if ("evening".equals(tod)) {
            shadowCol = overcast ? Color.rgb(66, 62, 86) : Color.rgb(92, 74, 102);
            bodyCol = overcast ? Color.rgb(132, 114, 136) : Color.rgb(206, 152, 148);
            highlightCol = overcast ? Color.rgb(186, 162, 172) : Color.rgb(255, 214, 184);
        } else if ("morning".equals(tod)) {
            shadowCol = overcast ? Color.rgb(142, 160, 182) : Color.rgb(176, 194, 214);
            bodyCol = overcast ? Color.rgb(202, 214, 228) : Color.rgb(246, 240, 238);
            highlightCol = overcast ? Color.rgb(236, 242, 248) : Color.rgb(255, 248, 238);
        } else {
            shadowCol = overcast ? Color.rgb(112, 130, 152) : Color.rgb(164, 188, 212);
            bodyCol = overcast ? Color.rgb(174, 190, 208) : Color.rgb(238, 246, 254);
            highlightCol = overcast ? Color.rgb(218, 228, 238) : Color.rgb(255, 255, 255);
        }

        boolean isDarkCloudBg = "night".equals(tod) || darkSky;
        if (hazyDark) {
            if (isDarkCloudBg) {
                // На тёмном фоне делаем облака плотнее и чуть светлее по контуру, чтобы не сливались с небом
                shadowCol = overcast ? Color.rgb(44, 60, 86) : Color.rgb(54, 76, 108);
                bodyCol = overcast ? Color.rgb(86, 110, 146) : Color.rgb(108, 138, 178);
                highlightCol = overcast ? Color.rgb(142, 170, 206) : Color.rgb(184, 212, 244);
            } else {
                shadowCol = darkenRgb(shadowCol, 0.80f);
                bodyCol = darkenRgb(bodyCol, 0.83f);
                highlightCol = darkenRgb(highlightCol, 0.84f);
            }
        }

        // Индивидуальная асимметрия клубов для каждого облака
        float flip = (variant % 2 == 0) ? 1f : -1f;
        float r0 = ch * 0.34f; // крайний левый клуб
        float r1 = ch * 0.44f; // левое плечо
        float r2 = ch * 0.56f; // главная вершина
        float r3 = ch * 0.46f; // правое плечо
        float r4 = ch * 0.32f; // крайний правый клуб

        float x0 = cx - cw * 0.34f * flip;
        float x1 = cx - cw * 0.17f * flip;
        float x2 = cx + cw * 0.02f * flip;
        float x3 = cx + cw * 0.20f * flip;
        float x4 = cx + cw * 0.35f * flip;

        float baseY = cy + ch * 0.24f;
        float y0 = baseY - r0 * 0.55f;
        float y1 = baseY - r1 * 0.78f;
        float y2 = baseY - r2 * 0.92f;
        float y3 = baseY - r3 * 0.74f;
        float y4 = baseY - r4 * 0.52f;

        if (hazyDark) {
            // Облегчённый быстрый рендер для табличек (2 слоя без BlurMaskFilter — без нагрузки на GPU/CPU)
            // 1. Мягкий размытый ореол (1 широкий полупрозрачный овал)
            int aHaze = Math.min(255, Math.max(22, Math.round((isDarkCloudBg ? 74 : 88) * alphaScale)));
            p.setColor(Color.argb(aHaze, Color.red(shadowCol), Color.green(shadowCol), Color.blue(shadowCol)));
            tmpOval.set(cx - cw * 0.50f, cy - ch * 0.36f, cx + cw * 0.50f, baseY + ch * 0.24f);
            canvas.drawOval(tmpOval, p);

            // 2. Плотный основной объём облака (3 мягких клуба + база)
            int aBody = Math.min(255, Math.max(36, Math.round((isDarkCloudBg ? 155 : 190) * alphaScale)));
            p.setColor(Color.argb(aBody, Color.red(bodyCol), Color.green(bodyCol), Color.blue(bodyCol)));
            tmpOval.set(cx - cw * 0.42f, baseY - ch * 0.22f, cx + cw * 0.42f, baseY + ch * 0.14f);
            canvas.drawRoundRect(tmpOval, ch * 0.18f, ch * 0.18f, p);
            canvas.drawCircle(x1, y1, r1, p);
            canvas.drawCircle(x2, y2, r2, p);
            canvas.drawCircle(x3, y3, r3, p);
            return;
        }

        if (blurFilter != null) {
            p.setMaskFilter(blurFilter);
        }

        try {
            // 1. Мягкая нижняя тень и плоское основание кучевого облака
            int aShadow = Math.min(255, Math.max(18, Math.round((darkSky ? 115 : 138) * alphaScale)));
            p.setColor(Color.argb(aShadow, Color.red(shadowCol), Color.green(shadowCol), Color.blue(shadowCol)));
            tmpOval.set(cx - cw * 0.44f, baseY - ch * 0.20f, cx + cw * 0.44f, baseY + ch * 0.22f);
            canvas.drawRoundRect(tmpOval, ch * 0.20f, ch * 0.20f, p);
            canvas.drawCircle(x1, y1 + ch * 0.10f, r1 * 0.95f, p);
            canvas.drawCircle(x2, y2 + ch * 0.12f, r2 * 0.96f, p);
            canvas.drawCircle(x3, y3 + ch * 0.10f, r3 * 0.94f, p);

            // 2. Основной объём облака (5 пушистых клубов + выравнивающее основание)
            int aBody = Math.min(255, Math.max(24, Math.round((darkSky ? 135 : 185) * alphaScale)));
            p.setColor(Color.argb(aBody, Color.red(bodyCol), Color.green(bodyCol), Color.blue(bodyCol)));
            tmpOval.set(cx - cw * 0.42f, baseY - ch * 0.24f, cx + cw * 0.42f, baseY + ch * 0.14f);
            canvas.drawRoundRect(tmpOval, ch * 0.18f, ch * 0.18f, p);
            canvas.drawCircle(x0, y0, r0, p);
            canvas.drawCircle(x1, y1, r1, p);
            canvas.drawCircle(x2, y2, r2, p);
            canvas.drawCircle(x3, y3, r3, p);
            canvas.drawCircle(x4, y4, r4, p);

            // 3. Освещённые солнцем / луной верхние гребни (создают живой 3D-объём и мягкий контур)
            int aHi = Math.min(255, Math.max(20, Math.round((isDarkCloudBg ? 95 : 195) * alphaScale)));
            p.setColor(Color.argb(aHi, Color.red(highlightCol), Color.green(highlightCol), Color.blue(highlightCol)));
            canvas.drawCircle(x1 - cw * 0.015f * flip, y1 - ch * 0.08f, r1 * 0.72f, p);
            canvas.drawCircle(x2 - cw * 0.02f * flip, y2 - ch * 0.10f, r2 * 0.76f, p);
            canvas.drawCircle(x3 - cw * 0.01f * flip, y3 - ch * 0.07f, r3 * 0.68f, p);
            canvas.drawCircle(x0, y0 - ch * 0.04f, r0 * 0.62f, p);
        } finally {
            if (blurFilter != null) {
                p.setMaskFilter(null);
            }
        }
    }

    /**
     * Выразительная анимация порывов ветра: изогнутые S-ленты с закрученным завитком на хвосте,
     * мягким ореолом и мелкими несущимися потоками воздуха.
     */
    public static void drawExpressiveWind(
            Canvas canvas, Paint strokeP, Paint fillP, Path path, RectF r,
            float animSec, float density, int windMs, boolean darkSky,
            float seedShift, boolean isBackdrop
    ) {
        float rw = r.width();
        float rh = r.height();
        if (rw < 24f || rh < 20f) return;

        float strength = Math.min(1.6f, Math.max(0.65f, windMs / 9f));
        int count = isBackdrop ? 5 : (windMs >= 11 ? 7 : (windMs >= 7 ? 6 : 5));

        int glowRgb = darkSky ? Color.rgb(186, 226, 255) : Color.rgb(255, 255, 255);
        int coreRgb = darkSky ? Color.rgb(228, 244, 255) : Color.rgb(230, 246, 255);
        if (!darkSky && !isBackdrop) {
            // На светлом дневном стекле добавляем лёгкий холодно-голубой контур, чтобы ветер был чётко виден
            glowRgb = Color.rgb(112, 168, 214);
            coreRgb = Color.rgb(255, 255, 255);
        }

        strokeP.setStyle(Paint.Style.STROKE);
        strokeP.setStrokeCap(Paint.Cap.ROUND);
        strokeP.setStrokeJoin(Paint.Join.ROUND);

        for (int i = 0; i < count; i++) {
            float laneFrac = (i + 0.55f) / (float) count;
            float len = rw * (isBackdrop ? (0.20f + (i % 3) * 0.06f) : (0.34f + (i % 3) * 0.10f));
            float speed = (isBackdrop ? 135f : 115f) * (0.78f + (i % 3) * 0.24f) * strength * density;
            float span = rw + len * 1.55f;
            float xStart = r.left + ((((i * 37f + seedShift * 19f) % 100f) / 100f * span + animSec * speed) % span) - len * 1.15f;
            float baseY = r.top + rh * (0.14f + laneFrac * 0.74f)
                    + (float) Math.sin(animSec * (1.8f + i * 0.25f) + i * 1.7f + seedShift) * (isBackdrop ? 8f : 4.5f) * density;

            // Плавное появление/исчезновение у краёв
            float cxNorm = (xStart + len * 0.5f - r.left) / Math.max(1f, rw);
            float edgeFade = Math.max(0f, Math.min(1f, Math.min(cxNorm * 2.6f, (1f - cxNorm) * 2.6f)));
            if (edgeFade <= 0.04f) continue;

            float amp = (isBackdrop ? 9f : 5.2f) * density * (0.85f + (i % 2) * 0.35f);
            float curlR = (isBackdrop ? 10.5f : 6.2f) * density;
            float xMid1 = xStart + len * 0.35f;
            float xMid2 = xStart + len * 0.70f;
            float xEnd = xStart + len;
            float yEnd = baseY - amp * 0.45f;

            path.reset();
            path.moveTo(xStart, baseY + amp * 0.25f);
            path.cubicTo(
                    xMid1, baseY - amp,
                    xMid2, baseY + amp * 0.9f,
                    xEnd, yEnd
            );
            // Выразительный завиток порыва на конце ленты (у чётных вверх, у нечётных вниз)
            float dir = (i % 2 == 0) ? -1f : 1f;
            path.cubicTo(
                    xEnd + curlR * 1.15f, yEnd + dir * curlR * 0.15f,
                    xEnd + curlR * 0.95f, yEnd + dir * curlR * 1.55f,
                    xEnd - curlR * 0.15f, yEnd + dir * curlR * 1.28f
            );

            float baseAlpha = isBackdrop ? 0.55f : 0.95f;
            float sw = (isBackdrop ? 2.4f : 2.1f) * density * (0.85f + (i % 2) * 0.22f);

            // 1. Внешний мягкий ореол порыва
            int aGlow = Math.min(230, Math.round((darkSky ? 72 : 108) * edgeFade * baseAlpha));
            strokeP.setColor(Color.argb(aGlow, Color.red(glowRgb), Color.green(glowRgb), Color.blue(glowRgb)));
            strokeP.setStrokeWidth(sw * 2.35f);
            canvas.drawPath(path, strokeP);

            // 2. Яркий внутренний поток ветра
            int aCore = Math.min(245, Math.round((darkSky ? 148 : 196) * edgeFade * baseAlpha));
            strokeP.setColor(Color.argb(aCore, Color.red(coreRgb), Color.green(coreRgb), Color.blue(coreRgb)));
            strokeP.setStrokeWidth(sw);
            canvas.drawPath(path, strokeP);

            // 3. Короткий сопутствующий штрих-пылинка, летящий чуть ниже потока
            float subX = xStart + len * 0.22f;
            float subY = baseY + amp * 1.35f;
            int aDash = Math.min(200, Math.round((darkSky ? 95 : 130) * edgeFade * baseAlpha));
            strokeP.setColor(Color.argb(aDash, Color.red(coreRgb), Color.green(coreRgb), Color.blue(coreRgb)));
            strokeP.setStrokeWidth(sw * 0.65f);
            canvas.drawLine(subX, subY, subX + len * 0.26f, subY - 1.5f * density, strokeP);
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
