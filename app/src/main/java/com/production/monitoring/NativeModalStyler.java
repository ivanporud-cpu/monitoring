package com.production.monitoring;

import android.app.Activity;
import android.app.Dialog;
import android.content.Context;
import android.graphics.Color;
import android.graphics.Rect;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.StateListDrawable;
import android.os.Build;
import android.util.DisplayMetrics;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewParent;
import android.view.Window;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;

/**
 * Единая фирменная дизайн-система модальных окон для нативного экрана МСК-Технологии
 * (смартфоны, планшеты и Android TV с поддержкой светлой/тёмной темы и D-pad фокуса).
 */
public final class NativeModalStyler {

    private NativeModalStyler() {
    }

    public static int dp(Context ctx, int v) {
        return Math.round(v * ctx.getResources().getDisplayMetrics().density);
    }

    public static int textPrimary(boolean dark) {
        return dark ? Color.parseColor("#F1F5F9") : Color.parseColor("#1E293B");
    }

    public static int textMuted(boolean dark) {
        return dark ? Color.parseColor("#94A3B8") : Color.parseColor("#64748B");
    }

    public static int cardBg(boolean dark) {
        return dark ? Color.parseColor("#162033") : Color.parseColor("#FFFFFF");
    }

    public static int cardStroke(boolean dark) {
        return dark ? Color.parseColor("#2A3A54") : Color.parseColor("#E2DDD5");
    }

    public static int modalBg(boolean dark) {
        return dark ? Color.parseColor("#0F172A") : Color.parseColor("#F4F1EC");
    }

    public static Dialog createBrandedModal(
            final Activity activity,
            final boolean dark,
            final boolean isTv,
            final String title,
            final String subtitle,
            final View bodyContent,
            final String primaryBtnText,
            final View.OnClickListener onPrimary,
            final String secondaryBtnText,
            final View.OnClickListener onSecondary,
            final String neutralBtnText,
            final View.OnClickListener onNeutral
    ) {
        final Dialog dialog = new Dialog(activity);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        dialog.setCancelable(true);
        dialog.setCanceledOnTouchOutside(true);

        DisplayMetrics dm = activity.getResources().getDisplayMetrics();
        int maxW = Math.min(dp(activity, isTv ? 780 : 540), dm.widthPixels - dp(activity, isTv ? 80 : 24));
        int maxH = Math.round(dm.heightPixels * (isTv ? 0.88f : 0.86f));

        LinearLayout shell = new LinearLayout(activity);
        shell.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable shellBg = new GradientDrawable();
        shellBg.setCornerRadius(dp(activity, 18));
        shellBg.setColor(modalBg(dark));
        shellBg.setStroke(dp(activity, 1), dark ? Color.parseColor("#334155") : Color.parseColor("#D6CFC5"));
        shell.setBackground(shellBg);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
            shell.setElevation(dp(activity, 16));
            shell.setClipToOutline(true);
        }

        // Фирменная шапка модального окна с тёплым градиентом МСК
        LinearLayout header = new LinearLayout(activity);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setPadding(dp(activity, 18), dp(activity, 14), dp(activity, 12), dp(activity, 14));
        GradientDrawable headBg = new GradientDrawable(
                GradientDrawable.Orientation.LEFT_RIGHT,
                dark
                        ? new int[]{Color.parseColor("#1E293B"), Color.parseColor("#293548")}
                        : new int[]{Color.parseColor("#E07A22"), Color.parseColor("#F59E0B")}
        );
        headBg.setCornerRadii(new float[]{
                dp(activity, 18), dp(activity, 18), dp(activity, 18), dp(activity, 18), 0, 0, 0, 0
        });
        header.setBackground(headBg);

        LinearLayout titleCol = new LinearLayout(activity);
        titleCol.setOrientation(LinearLayout.VERTICAL);

        TextView titleTv = new TextView(activity);
        titleTv.setText(title != null ? title : "");
        titleTv.setTextColor(Color.WHITE);
        titleTv.setTypeface(Typeface.DEFAULT_BOLD);
        titleTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, isTv ? 19f : 17f);
        titleCol.addView(titleTv);

        if (subtitle != null && !subtitle.trim().isEmpty()) {
            TextView subTv = new TextView(activity);
            subTv.setText(subtitle.trim());
            subTv.setTextColor(Color.argb(225, 255, 248, 238));
            subTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
            subTv.setPadding(0, dp(activity, 2), 0, 0);
            titleCol.addView(subTv);
        }
        header.addView(titleCol, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView closeBtn = new TextView(activity);
        closeBtn.setText("✕");
        closeBtn.setTextColor(Color.WHITE);
        closeBtn.setTypeface(Typeface.DEFAULT_BOLD);
        closeBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f);
        closeBtn.setGravity(Gravity.CENTER);
        closeBtn.setClickable(true);
        closeBtn.setFocusable(true);
        GradientDrawable closeNorm = new GradientDrawable();
        closeNorm.setShape(GradientDrawable.OVAL);
        closeNorm.setColor(Color.argb(48, 0, 0, 0));
        GradientDrawable closeFoc = new GradientDrawable();
        closeFoc.setShape(GradientDrawable.OVAL);
        closeFoc.setColor(Color.argb(95, 0, 0, 0));
        closeFoc.setStroke(dp(activity, 2), Color.parseColor("#FEC035"));
        StateListDrawable closeSld = new StateListDrawable();
        closeSld.addState(new int[]{android.R.attr.state_focused}, closeFoc);
        closeSld.addState(new int[]{android.R.attr.state_pressed}, closeFoc);
        closeSld.addState(new int[]{}, closeNorm);
        closeBtn.setBackground(closeSld);
        closeBtn.setOnClickListener(v -> dialog.dismiss());
        header.addView(closeBtn, new LinearLayout.LayoutParams(dp(activity, 36), dp(activity, 36)));
        shell.addView(header, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        // Прокручиваемое тело модального окна
        final ScrollView bodyScroll = new ScrollView(activity);
        bodyScroll.setFillViewport(false);
        bodyScroll.setOverScrollMode(View.OVER_SCROLL_IF_CONTENT_SCROLLS);
        bodyScroll.setDescendantFocusability(ViewGroup.FOCUS_AFTER_DESCENDANTS);
        bodyScroll.addView(bodyContent, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        LinearLayout.LayoutParams bodyLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
        shell.addView(bodyScroll, bodyLp);

        // Нижняя панель кнопок (если заданы)
        Button primaryBtnRef = null;
        Button secondaryBtnRef = null;
        boolean hasFooter = (primaryBtnText != null || secondaryBtnText != null || neutralBtnText != null);
        if (hasFooter) {
            View sep = new View(activity);
            sep.setBackgroundColor(cardStroke(dark));
            shell.addView(sep, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, dp(activity, 1))));

            LinearLayout footer = new LinearLayout(activity);
            footer.setOrientation(LinearLayout.HORIZONTAL);
            footer.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
            footer.setPadding(dp(activity, 14), dp(activity, 10), dp(activity, 14), dp(activity, 12));
            footer.setBackgroundColor(dark ? Color.parseColor("#111B2E") : Color.parseColor("#EDE9E2"));

            if (neutralBtnText != null) {
                Button nb = createActionBtn(activity, dark, neutralBtnText, "neutral");
                nb.setOnClickListener(v -> {
                    if (onNeutral != null) onNeutral.onClick(v);
                    else dialog.dismiss();
                });
                LinearLayout.LayoutParams nlp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                nlp.rightMargin = dp(activity, 8);
                footer.addView(nb, nlp);
            }

            if (secondaryBtnText != null) {
                Button sb = createActionBtn(activity, dark, secondaryBtnText, "neutral");
                secondaryBtnRef = sb;
                sb.setOnClickListener(v -> {
                    if (onSecondary != null) onSecondary.onClick(v);
                    else dialog.dismiss();
                });
                LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                slp.rightMargin = dp(activity, 8);
                footer.addView(sb, slp);
            }

            if (primaryBtnText != null) {
                Button pb = createActionBtn(activity, dark, primaryBtnText, "primary");
                primaryBtnRef = pb;
                pb.setOnClickListener(v -> {
                    if (onPrimary != null) onPrimary.onClick(v);
                    else dialog.dismiss();
                });
                footer.addView(pb, new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            }

            shell.addView(footer, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        }

        if (isTv) {
            final Button fallbackBtn = primaryBtnRef != null ? primaryBtnRef : secondaryBtnRef;
            dialog.setOnKeyListener((dlg, keyCode, event) -> {
                if (event != null && event.getAction() == KeyEvent.ACTION_DOWN
                        && (keyCode == KeyEvent.KEYCODE_DPAD_DOWN
                        || keyCode == KeyEvent.KEYCODE_DPAD_UP
                        || keyCode == KeyEvent.KEYCODE_DPAD_LEFT
                        || keyCode == KeyEvent.KEYCODE_DPAD_RIGHT)) {
                    View cur = dialog.getCurrentFocus();
                    if (cur == null) {
                        View target = findFirstTvFocusable(bodyContent, fallbackBtn, closeBtn);
                        forceTvFocus(target);
                        return true;
                    }
                }
                return false;
            });
            dialog.setOnShowListener(d -> shell.post(() -> {
                View target = findFirstTvFocusable(bodyContent, fallbackBtn, closeBtn);
                forceTvFocus(target);
            }));
        }

        FrameLayout outer = new FrameLayout(activity);
        outer.addView(shell, new FrameLayout.LayoutParams(maxW, ViewGroup.LayoutParams.WRAP_CONTENT));
        dialog.setContentView(outer);

        Window win = dialog.getWindow();
        if (win != null) {
            win.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            win.setDimAmount(0.68f);
            WindowManager.LayoutParams wlp = win.getAttributes();
            wlp.width = maxW;
            wlp.height = ViewGroup.LayoutParams.WRAP_CONTENT;
            wlp.gravity = Gravity.CENTER;
            win.setAttributes(wlp);
            win.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        }

        // Ограничиваем высоту прокручиваемой области при большом контенте
        shell.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> {
            if (b - t > maxH) {
                ViewGroup.LayoutParams slp = shell.getLayoutParams();
                if (slp != null && slp.height != maxH) {
                    slp.height = maxH;
                    shell.setLayoutParams(slp);
                }
            }
        });
        return dialog;
    }

    public static TextView createSectionTitle(Context ctx, boolean dark, String text) {
        TextView tv = new TextView(ctx);
        tv.setText(text);
        tv.setTextColor(dark ? Color.parseColor("#F59E0B") : Color.parseColor("#C25E0A"));
        tv.setTypeface(Typeface.DEFAULT_BOLD);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        tv.setAllCaps(true);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(ctx, 10);
        lp.bottomMargin = dp(ctx, 6);
        tv.setLayoutParams(lp);
        return tv;
    }

    public static LinearLayout createCard(Context ctx, boolean dark) {
        LinearLayout card = new LinearLayout(ctx);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(ctx, 14), dp(ctx, 12), dp(ctx, 14), dp(ctx, 12));
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(dp(ctx, 13));
        bg.setColor(cardBg(dark));
        bg.setStroke(dp(ctx, 1), cardStroke(dark));
        card.setBackground(bg);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(ctx, 10);
        card.setLayoutParams(lp);
        return card;
    }

    /**
     * Кликабельная карточка (файл в списке, результат поиска и т.д.) с ярким золотым
     * курсором-рамкой на фокусе пульта Android TV и плавной прокруткой в видимую область.
     */
    public static LinearLayout createInteractiveCard(final Context ctx, final boolean dark, final boolean isTv) {
        final LinearLayout card = createCard(ctx, dark);
        card.setClickable(true);
        card.setFocusable(true);
        if (Build.VERSION.SDK_INT >= 26) {
            card.setDefaultFocusHighlightEnabled(false);
        }

        final GradientDrawable norm = new GradientDrawable();
        norm.setCornerRadius(dp(ctx, 13));
        norm.setColor(cardBg(dark));
        norm.setStroke(dp(ctx, 1), cardStroke(dark));

        final GradientDrawable foc = new GradientDrawable();
        foc.setCornerRadius(dp(ctx, 13));
        foc.setColor(dark ? Color.parseColor("#213250") : Color.parseColor("#FFF5E6"));
        foc.setStroke(dp(ctx, 3), Color.parseColor("#FEC035"));

        StateListDrawable sld = new StateListDrawable();
        sld.addState(new int[]{android.R.attr.state_focused}, foc);
        sld.addState(new int[]{android.R.attr.state_pressed}, foc);
        sld.addState(new int[]{android.R.attr.state_selected}, foc);
        sld.addState(new int[]{}, norm);
        card.setBackground(sld);

        card.setOnFocusChangeListener((v, hasFocus) -> {
            v.setSelected(hasFocus);
            v.setBackground(hasFocus ? foc : sld);
            if (isTv) {
                v.setScaleX(hasFocus ? 1.015f : 1f);
                v.setScaleY(hasFocus ? 1.015f : 1f);
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
                    v.setElevation(hasFocus ? dp(ctx, 6) : 0f);
                }
            }
            if (hasFocus) {
                ensureVisibleInParentScroll(v);
            }
        });
        return card;
    }

    public static void forceTvFocus(final View v) {
        if (v == null) return;
        v.setFocusable(true);
        if (!v.requestFocus()) {
            v.setFocusableInTouchMode(true);
            v.requestFocusFromTouch();
        }
        ensureVisibleInParentScroll(v);
    }

    private static View findFirstTvFocusable(View root, View fallbackBtn, View closeBtn) {
        if (root instanceof ViewGroup) {
            ViewGroup vg = (ViewGroup) root;
            for (int i = 0; i < vg.getChildCount(); i++) {
                View ch = vg.getChildAt(i);
                if (ch.getVisibility() != View.VISIBLE) continue;
                if (ch.isFocusable() && ch.isClickable() && !(ch instanceof EditText)) {
                    return ch;
                }
                View nested = findFirstTvFocusable(ch, null, null);
                if (nested != null) return nested;
            }
        }
        if (fallbackBtn != null && fallbackBtn.getVisibility() == View.VISIBLE) return fallbackBtn;
        if (closeBtn != null) return closeBtn;
        return null;
    }

    private static void ensureVisibleInParentScroll(View child) {
        if (child == null) return;
        ViewParent p = child.getParent();
        while (p instanceof View) {
            if (p instanceof ScrollView) {
                ScrollView sv = (ScrollView) p;
                Rect r = new Rect(0, 0, child.getWidth(), Math.max(1, child.getHeight()));
                sv.requestChildRectangleOnScreen(child, r, false);
                return;
            }
            p = p.getParent();
        }
    }

    public static Switch addSwitchRow(LinearLayout parent, Context ctx, boolean dark, String title, String hint, boolean checked) {
        LinearLayout row = new LinearLayout(ctx);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, dp(ctx, 5), 0, dp(ctx, 5));

        LinearLayout textCol = new LinearLayout(ctx);
        textCol.setOrientation(LinearLayout.VERTICAL);

        TextView t = new TextView(ctx);
        t.setText(title);
        t.setTextColor(textPrimary(dark));
        t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f);
        textCol.addView(t);

        if (hint != null && !hint.isEmpty()) {
            TextView h = new TextView(ctx);
            h.setText(hint);
            h.setTextColor(textMuted(dark));
            h.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
            h.setPadding(0, dp(ctx, 2), 0, 0);
            textCol.addView(h);
        }
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        tlp.rightMargin = dp(ctx, 10);
        row.addView(textCol, tlp);

        Switch sw = new Switch(ctx);
        sw.setChecked(checked);
        sw.setFocusable(true);
        if (Build.VERSION.SDK_INT >= 26) {
            sw.setDefaultFocusHighlightEnabled(false);
        }
        final GradientDrawable rowFocusBg = new GradientDrawable();
        rowFocusBg.setCornerRadius(dp(ctx, 10));
        rowFocusBg.setColor(dark ? Color.parseColor("#213250") : Color.parseColor("#FFF5E6"));
        rowFocusBg.setStroke(dp(ctx, 2), Color.parseColor("#FEC035"));
        row.setPadding(dp(ctx, 6), dp(ctx, 6), dp(ctx, 6), dp(ctx, 6));
        sw.setOnFocusChangeListener((v, hasFocus) -> {
            row.setBackground(hasFocus ? rowFocusBg : null);
            if (hasFocus) ensureVisibleInParentScroll(row);
        });
        row.addView(sw, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        row.setOnClickListener(v -> sw.toggle());
        parent.addView(row, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        return sw;
    }

    public static TextView createFieldLabel(Context ctx, boolean dark, String text) {
        TextView tv = new TextView(ctx);
        tv.setText(text);
        tv.setTextColor(textPrimary(dark));
        tv.setTypeface(Typeface.DEFAULT_BOLD);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
        tv.setPadding(0, dp(ctx, 6), 0, dp(ctx, 4));
        return tv;
    }

    public static TextView createHint(Context ctx, boolean dark, String text) {
        TextView tv = new TextView(ctx);
        tv.setText(text);
        tv.setTextColor(textMuted(dark));
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.8f);
        tv.setPadding(0, dp(ctx, 3), 0, dp(ctx, 4));
        return tv;
    }

    public static EditText createInput(Context ctx, boolean dark, String hint, String value, int inputType) {
        EditText ed = new EditText(ctx);
        ed.setHint(hint);
        ed.setHintTextColor(textMuted(dark));
        ed.setTextColor(textPrimary(dark));
        ed.setText(value != null ? value : "");
        ed.setInputType(inputType);
        ed.setSingleLine(true);
        ed.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f);
        ed.setPadding(dp(ctx, 12), dp(ctx, 9), dp(ctx, 12), dp(ctx, 9));

        GradientDrawable norm = new GradientDrawable();
        norm.setCornerRadius(dp(ctx, 10));
        norm.setColor(dark ? Color.parseColor("#0B1220") : Color.parseColor("#FAF8F5"));
        norm.setStroke(dp(ctx, 1), dark ? Color.parseColor("#334155") : Color.parseColor("#D5CEC4"));

        GradientDrawable foc = new GradientDrawable();
        foc.setCornerRadius(dp(ctx, 10));
        foc.setColor(dark ? Color.parseColor("#0B1220") : Color.WHITE);
        foc.setStroke(dp(ctx, 2), Color.parseColor("#E07A22"));

        StateListDrawable sld = new StateListDrawable();
        sld.addState(new int[]{android.R.attr.state_focused}, foc);
        sld.addState(new int[]{}, norm);
        ed.setBackground(sld);
        return ed;
    }

    public static Button createActionBtn(Context ctx, boolean dark, String text, String style) {
        Button btn = new Button(ctx);
        btn.setText(text);
        btn.setAllCaps(false);
        btn.setTypeface(Typeface.DEFAULT_BOLD);
        btn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
        btn.setPadding(dp(ctx, 14), dp(ctx, 9), dp(ctx, 14), dp(ctx, 9));
        btn.setMinHeight(dp(ctx, 38));
        btn.setMinimumHeight(dp(ctx, 38));
        btn.setFocusable(true);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
            btn.setStateListAnimator(null);
        }

        int bgCol;
        int txtCol = Color.WHITE;
        int strokeCol = Color.TRANSPARENT;
        if ("primary".equals(style)) {
            bgCol = Color.parseColor("#E07A22");
        } else if ("success".equals(style)) {
            bgCol = Color.parseColor("#10B981");
        } else if ("warning".equals(style)) {
            bgCol = Color.parseColor("#D97706");
        } else if ("blue".equals(style)) {
            bgCol = Color.parseColor("#2563EB");
        } else if ("danger".equals(style)) {
            bgCol = Color.parseColor("#DC2626");
        } else {
            bgCol = dark ? Color.parseColor("#1E293B") : Color.parseColor("#FFFFFF");
            txtCol = textPrimary(dark);
            strokeCol = dark ? Color.parseColor("#3B4D68") : Color.parseColor("#D4CCC2");
        }
        btn.setTextColor(txtCol);

        GradientDrawable norm = new GradientDrawable();
        norm.setCornerRadius(dp(ctx, 10));
        norm.setColor(bgCol);
        if (strokeCol != Color.TRANSPARENT) norm.setStroke(dp(ctx, 1), strokeCol);

        GradientDrawable foc = new GradientDrawable();
        foc.setCornerRadius(dp(ctx, 10));
        foc.setColor(bgCol);
        foc.setStroke(dp(ctx, 3), Color.parseColor("#FEC035"));

        StateListDrawable sld = new StateListDrawable();
        sld.addState(new int[]{android.R.attr.state_focused}, foc);
        sld.addState(new int[]{android.R.attr.state_pressed}, foc);
        sld.addState(new int[]{}, norm);
        btn.setBackground(sld);
        return btn;
    }

    public static TextView createChip(Context ctx, String text, int bgColor, int textColor) {
        TextView tv = new TextView(ctx);
        tv.setText(text);
        tv.setTextColor(textColor);
        tv.setTypeface(Typeface.DEFAULT_BOLD);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
        tv.setPadding(dp(ctx, 10), dp(ctx, 5), dp(ctx, 10), dp(ctx, 5));
        GradientDrawable gd = new GradientDrawable();
        gd.setCornerRadius(dp(ctx, 16));
        gd.setColor(bgColor);
        tv.setBackground(gd);
        return tv;
    }

    public static View createDivider(Context ctx, boolean dark) {
        View v = new View(ctx);
        v.setBackgroundColor(cardStroke(dark));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, dp(ctx, 1)));
        lp.topMargin = dp(ctx, 6);
        lp.bottomMargin = dp(ctx, 6);
        v.setLayoutParams(lp);
        return v;
    }
}
