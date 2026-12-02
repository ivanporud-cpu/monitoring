package com.production.monitoring;

import android.content.Context;
import android.view.View;
import android.widget.FrameLayout;

/**
 * Контейнер с поворотом содержимого на 0° / 90° / 180° / 270° для портретного режима Android TV.
 */
public class RotatableHostLayout extends FrameLayout {

    private int rotationDeg = 0;

    public RotatableHostLayout(Context context) {
        super(context);
        setClipChildren(false);
        setClipToPadding(false);
    }

    public static int normalizeRotation(int deg) {
        int d = ((deg % 360) + 360) % 360;
        if (d == 90 || d == 180 || d == 270) {
            return d;
        }
        return 0;
    }

    public static String mapDpadActionForRotation(String action, int rotationDegrees, boolean physicalMode) {
        if (action == null || rotationDegrees == 0 || !physicalMode) {
            return action;
        }
        if (rotationDegrees == 90) {
            switch (action) {
                case "up": return "left";
                case "right": return "up";
                case "down": return "right";
                case "left": return "down";
                default: return action;
            }
        } else if (rotationDegrees == 270) {
            switch (action) {
                case "up": return "right";
                case "right": return "down";
                case "down": return "left";
                case "left": return "up";
                default: return action;
            }
        } else if (rotationDegrees == 180) {
            switch (action) {
                case "up": return "down";
                case "down": return "up";
                case "left": return "right";
                case "right": return "left";
                default: return action;
            }
        }
        return action;
    }

    public void setRotationDegrees(int deg) {
        int norm = normalizeRotation(deg);
        if (this.rotationDeg == norm) {
            return;
        }
        this.rotationDeg = norm;
        requestLayout();
        invalidate();
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        int pw = MeasureSpec.getSize(widthMeasureSpec);
        int ph = MeasureSpec.getSize(heightMeasureSpec);
        setMeasuredDimension(pw, ph);
        boolean swapped = (rotationDeg == 90 || rotationDeg == 270);
        int cw = swapped ? ph : pw;
        int ch = swapped ? pw : ph;
        int cWSpec = MeasureSpec.makeMeasureSpec(cw, MeasureSpec.EXACTLY);
        int cHSpec = MeasureSpec.makeMeasureSpec(ch, MeasureSpec.EXACTLY);
        for (int i = 0; i < getChildCount(); i++) {
            View child = getChildAt(i);
            if (child.getVisibility() != GONE) {
                child.measure(cWSpec, cHSpec);
            }
        }
    }

    @Override
    protected void onLayout(boolean changed, int left, int top, int right, int bottom) {
        int pw = right - left;
        int ph = bottom - top;
        boolean swapped = (rotationDeg == 90 || rotationDeg == 270);
        int cw = swapped ? ph : pw;
        int ch = swapped ? pw : ph;
        int cLeft = (pw - cw) / 2;
        int cTop = (ph - ch) / 2;
        for (int i = 0; i < getChildCount(); i++) {
            View child = getChildAt(i);
            if (child.getVisibility() != GONE) {
                child.layout(cLeft, cTop, cLeft + cw, cTop + ch);
                child.setPivotX(cw / 2f);
                child.setPivotY(ch / 2f);
                child.setRotation((float) rotationDeg);
            }
        }
    }
}
