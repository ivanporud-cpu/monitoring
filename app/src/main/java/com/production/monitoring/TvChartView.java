package com.production.monitoring;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.DashPathEffect;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Typeface;
import android.view.View;

import java.util.ArrayList;
import java.util.List;

/**
 * Нативный GPU-график загрузки линии по сменам для Android TV (без Chart.js и WebView).
 */
public class TvChartView extends View {

    public static final class ChartPoint {
        public final String label;
        public final int imposts;
        public final int sashes;
        public final int frames;
        public final int windows;

        public ChartPoint(String label, int imposts, int sashes, int frames, int windows) {
            this.label = label;
            this.imposts = imposts;
            this.sashes = sashes;
            this.frames = frames;
            this.windows = windows;
        }
    }

    private final List<ChartPoint> points = new ArrayList<>();
    private final Paint gridPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint linePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint dotPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path linePath = new Path();
    private final DashPathEffect dashEffect;
    private final float density;
    private boolean darkTheme = false;

    public TvChartView(Context context) {
        super(context);
        this.density = context.getResources().getDisplayMetrics().density;
        this.dashEffect = new DashPathEffect(new float[]{8f * density, 4f * density}, 0f);
        linePaint.setStyle(Paint.Style.STROKE);
        linePaint.setStrokeCap(Paint.Cap.ROUND);
        linePaint.setStrokeJoin(Paint.Join.ROUND);
        dotPaint.setStyle(Paint.Style.FILL);
        textPaint.setTypeface(Typeface.DEFAULT_BOLD);
    }

    public void setData(List<ChartPoint> newPoints, boolean dark) {
        this.points.clear();
        if (newPoints != null) this.points.addAll(newPoints);
        this.darkTheme = dark;
        invalidate();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        int w = getWidth();
        int h = getHeight();
        if (w < 40 || h < 40) return;

        int bg = darkTheme ? Color.parseColor("#1A212E") : Color.WHITE;
        canvas.drawColor(bg);

        if (points.isEmpty()) {
            textPaint.setColor(darkTheme ? Color.parseColor("#94A3B8") : Color.parseColor("#66615C"));
            textPaint.setTextSize(15f * density);
            textPaint.setTextAlign(Paint.Align.CENTER);
            canvas.drawText("Нет данных для графика", w * 0.5f, h * 0.5f, textPaint);
            return;
        }

        float padL = 54f * density;
        float padR = 46f * density;
        float padT = 36f * density;
        float padB = 34f * density;
        float plotW = Math.max(10f, w - padL - padR);
        float plotH = Math.max(10f, h - padT - padB);

        int maxVal = 10;
        int maxWin = 10;
        for (ChartPoint p : points) {
            maxVal = Math.max(maxVal, Math.max(p.imposts, Math.max(p.sashes, p.frames)));
            maxWin = Math.max(maxWin, p.windows);
        }
        maxVal = (int) Math.ceil(maxVal * 1.12);
        maxWin = (int) Math.ceil(maxWin * 1.15);

        // Легенда сверху
        drawLegend(canvas, padL, 18f * density);

        // Сетка и подписи Y
        gridPaint.setColor(darkTheme ? Color.argb(28, 255, 255, 255) : Color.argb(24, 0, 0, 0));
        gridPaint.setStrokeWidth(Math.max(1f, density));
        textPaint.setColor(darkTheme ? Color.parseColor("#A8B3C4") : Color.parseColor("#66615C"));
        textPaint.setTextSize(10.5f * density);

        int gridSteps = 4;
        for (int i = 0; i <= gridSteps; i++) {
            float y = padT + plotH - (plotH * i / gridSteps);
            canvas.drawLine(padL, y, w - padR, y, gridPaint);
            textPaint.setTextAlign(Paint.Align.RIGHT);
            canvas.drawText(String.valueOf(Math.round((float) maxVal * i / gridSteps)), padL - 6f * density, y + 4f * density, textPaint);
            textPaint.setTextAlign(Paint.Align.LEFT);
            canvas.drawText(String.valueOf(Math.round((float) maxWin * i / gridSteps)), w - padR + 6f * density, y + 4f * density, textPaint);
        }

        int n = points.size();
        float stepX = n > 1 ? (plotW / (n - 1)) : 0f;

        // Линии графиков
        drawSeries(canvas, padL, padT, plotH, stepX, maxVal, 0, Color.parseColor("#3498DB"), false);
        drawSeries(canvas, padL, padT, plotH, stepX, maxVal, 1, Color.parseColor("#27AE60"), false);
        drawSeries(canvas, padL, padT, plotH, stepX, maxVal, 2, Color.parseColor("#E74C3C"), false);
        drawSeries(canvas, padL, padT, plotH, stepX, maxWin, 3, Color.parseColor("#9B59B6"), true);

        // Подписи дат по оси X
        textPaint.setColor(darkTheme ? Color.parseColor("#A8B3C4") : Color.parseColor("#66615C"));
        textPaint.setTextSize(10f * density);
        textPaint.setTextAlign(Paint.Align.CENTER);
        int labelStride = Math.max(1, (int) Math.ceil(n / 10.0));
        for (int i = 0; i < n; i++) {
            if (i % labelStride != 0 && i != n - 1) continue;
            float x = n > 1 ? (padL + i * stepX) : (padL + plotW * 0.5f);
            String lbl = points.get(i).label;
            if (lbl.length() > 5) lbl = lbl.substring(0, 5);
            canvas.drawText(lbl, x, h - 10f * density, textPaint);
        }
    }

    private void drawLegend(Canvas canvas, float startX, float y) {
        String[] names = {"Импосты", "Створки", "Рамы", "Усл. окна"};
        int[] colors = {
                Color.parseColor("#3498DB"),
                Color.parseColor("#27AE60"),
                Color.parseColor("#E74C3C"),
                Color.parseColor("#9B59B6")
        };
        textPaint.setTextSize(11f * density);
        textPaint.setTextAlign(Paint.Align.LEFT);
        float x = startX;
        for (int i = 0; i < names.length; i++) {
            dotPaint.setColor(colors[i]);
            canvas.drawCircle(x + 4f * density, y - 3.5f * density, 4f * density, dotPaint);
            textPaint.setColor(darkTheme ? Color.parseColor("#E6ECF5") : Color.parseColor("#2B2927"));
            canvas.drawText(names[i], x + 12f * density, y, textPaint);
            x += 12f * density + textPaint.measureText(names[i]) + 18f * density;
        }
    }

    private void drawSeries(Canvas canvas, float padL, float padT, float plotH, float stepX, int maxVal, int kind, int color, boolean dashed) {
        int n = points.size();
        linePaint.setColor(color);
        linePaint.setStrokeWidth((dashed ? 2.6f : 2.0f) * density);
        linePaint.setPathEffect(dashed ? dashEffect : null);
        dotPaint.setColor(color);

        linePath.reset();
        for (int i = 0; i < n; i++) {
            ChartPoint p = points.get(i);
            int v = (kind == 0) ? p.imposts : (kind == 1) ? p.sashes : (kind == 2) ? p.frames : p.windows;
            float x = n > 1 ? (padL + i * stepX) : (padL + stepX * 0.5f);
            float y = padT + plotH - (plotH * Math.min(maxVal, Math.max(0, v)) / (float) maxVal);
            if (i == 0) linePath.moveTo(x, y);
            else linePath.lineTo(x, y);
        }
        if (n > 1) canvas.drawPath(linePath, linePaint);
        linePaint.setPathEffect(null);

        float r = (dashed ? 3.5f : 3.0f) * density;
        for (int i = 0; i < n; i++) {
            ChartPoint p = points.get(i);
            int v = (kind == 0) ? p.imposts : (kind == 1) ? p.sashes : (kind == 2) ? p.frames : p.windows;
            float x = n > 1 ? (padL + i * stepX) : (padL + stepX * 0.5f);
            float y = padT + plotH - (plotH * Math.min(maxVal, Math.max(0, v)) / (float) maxVal);
            canvas.drawCircle(x, y, r, dotPaint);
        }
    }
}
