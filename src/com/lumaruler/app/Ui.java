package com.lumaruler.app;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

/** Small styling helpers. Keeps the UI free of XML theme surprises. */
final class Ui {
    private Ui() {
    }

    static final int BG = 0xFF08090A;
    static final int PANEL = 0xE615171A;
    static final int PANEL_SOFT = 0xD20F1012;
    static final int CARD = 0xF21A1C20;
    static final int ACCENT = 0xFFFFC24B;
    static final int ACCENT_DIM = 0x33FFC24B;
    static final int ACCENT_SOFT = 0x99FFC24B;
    static final int RED = 0xFFFF4F57;
    static final int RED_DIM = 0x33FF4F57;
    static final int TEXT = 0xFFF4F0E6;
    static final int TEXT_DIM = 0xFFA3A39D;
    static final int TEXT_FAINT = 0xFF666760;
    static final int GREEN = 0xFF9AD08E;
    static final int AMBER_WARN = 0xFFFFB45E;
    static final int LINE = 0x1FFFFFFF;

    static final Typeface SANS = Typeface.create("sans-serif", Typeface.NORMAL);
    static final Typeface MEDIUM = Typeface.create("sans-serif-medium", Typeface.NORMAL);
    static final Typeface BOLD = Typeface.create("sans-serif", Typeface.BOLD);
    static final Typeface LIGHT = Typeface.create("sans-serif-light", Typeface.NORMAL);
    static final Typeface MONO = Typeface.create("monospace", Typeface.NORMAL);

    static int dp(Context context, float value) {
        return Math.round(TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP, value, context.getResources().getDisplayMetrics()));
    }

    static float dpF(Context context, float value) {
        return TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP, value, context.getResources().getDisplayMetrics());
    }

    static float sp(Context context, float value) {
        return TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_SP, value, context.getResources().getDisplayMetrics());
    }

    static void textSize(TextView view, float sp) {
        view.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
    }

    static TextView label(Context context, String text, float sp, int color) {
        TextView view = new TextView(context);
        view.setText(text);
        view.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        view.setTextColor(color);
        view.setTypeface(SANS);
        view.setIncludeFontPadding(false);
        view.setGravity(Gravity.CENTER_VERTICAL);
        return view;
    }

    static TextView value(Context context, String text, float sp, int color) {
        TextView view = label(context, text, sp, color);
        view.setTypeface(MEDIUM);
        view.setFontFeatureSettings("'tnum'");
        return view;
    }

    private static final float CORNER_SCALE = 0.55f;
    private static final float MAX_CORNER_DP = 8f;

    /**
     * Global corner tightening: every card, chip, button and modal built through
     * these helpers uses a smaller corner radius capped at 8dp.
     */
    private static float cornerRadiusDp(float requestedDp) {
        return Math.min(MAX_CORNER_DP, Math.max(0f, requestedDp * CORNER_SCALE));
    }

    static GradientDrawable rounded(Context context, int color, float radiusDp) {
        GradientDrawable drawable = new GradientDrawable();
        drawable.setColor(color);
        drawable.setCornerRadius(dpF(context, cornerRadiusDp(radiusDp)));
        return drawable;
    }

    static GradientDrawable rounded(Context context, int color, float radiusDp,
                                    int strokeColor, float strokeWidthDp) {
        GradientDrawable drawable = rounded(context, color, radiusDp);
        drawable.setStroke(dp(context, strokeWidthDp), strokeColor);
        return drawable;
    }

    static Drawable ripple(Context context, int fillColor, float radiusDp,
                           int strokeColor, float strokeWidthDp) {
        GradientDrawable shape = rounded(context, fillColor, radiusDp,
                strokeColor, strokeWidthDp);
        return new RippleDrawable(
                ColorStateList.valueOf(0x33FFFFFF), shape, null);
    }

    /**
     * Flat panel background for a sidebar docked to the screen edge: square
     * corners, no stroke around the attached sides, and a single hairline on
     * the right edge where the panel meets the content.
     */
    static GradientDrawable sidebarBackground(Context context, int color,
                                              int edgeColor, float edgeWidthDp) {
        return sidebarBackground(context, color, edgeColor, edgeWidthDp, false);
    }

    /**
     * Same as {@link #sidebarBackground(Context, int, int, float)} for a panel
     * docked to the right edge, where the hairline belongs on the left.
     */
    static GradientDrawable sidebarBackgroundEnd(Context context, int color,
                                                 int edgeColor, float edgeWidthDp) {
        return sidebarBackground(context, color, edgeColor, edgeWidthDp, true);
    }

    private static GradientDrawable sidebarBackground(Context context, int color,
                                                      int edgeColor, float edgeWidthDp,
                                                      boolean edgeOnLeft) {
        return new EdgePanelDrawable(color,
                Math.max(1, dp(context, edgeWidthDp)), edgeColor, edgeOnLeft);
    }

    private static final class EdgePanelDrawable extends GradientDrawable {
        private final Paint edgePaint = new Paint();
        private final float edgeWidth;
        private final int edgeColor;
        private final boolean edgeOnLeft;

        EdgePanelDrawable(int color, float edgeWidth, int edgeColor, boolean edgeOnLeft) {
            setShape(RECTANGLE);
            setColor(color);
            this.edgeWidth = edgeWidth;
            this.edgeColor = edgeColor;
            this.edgeOnLeft = edgeOnLeft;
            edgePaint.setStyle(Paint.Style.FILL);
        }

        @Override
        public void draw(Canvas canvas) {
            super.draw(canvas);
            Rect bounds = getBounds();
            edgePaint.setColor(edgeColor);
            edgePaint.setAlpha(Math.round(Color.alpha(edgeColor) * (getAlpha() / 255f)));
            float from = edgeOnLeft ? bounds.left : bounds.right - edgeWidth;
            canvas.drawRect(from, bounds.top, from + edgeWidth, bounds.bottom, edgePaint);
        }
    }

    static void padding(View view, int leftDp, int topDp, int rightDp, int bottomDp) {
        Context context = view.getContext();
        view.setPadding(dp(context, leftDp), dp(context, topDp),
                dp(context, rightDp), dp(context, bottomDp));
    }

    static void margins(View view, int leftDp, int topDp, int rightDp, int bottomDp) {
        if (view.getLayoutParams() instanceof ViewGroup.MarginLayoutParams) {
            ViewGroup.MarginLayoutParams params =
                    (ViewGroup.MarginLayoutParams) view.getLayoutParams();
            Context context = view.getContext();
            params.setMargins(dp(context, leftDp), dp(context, topDp),
                    dp(context, rightDp), dp(context, bottomDp));
            view.setLayoutParams(params);
        }
    }

    static View divider(Context context, int color) {
        View divider = new View(context);
        divider.setBackgroundColor(color);
        divider.setLayoutParams(new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, dp(context, 0.7f))));
        return divider;
    }

    static TextView chip(Context context, String text, int textColor, int fill) {
        TextView view = label(context, text, 9.5f, textColor);
        view.setTypeface(MEDIUM);
        view.setGravity(Gravity.CENTER);
        view.setLetterSpacing(0.06f);
        padding(view, 9, 4, 9, 4);
        view.setBackground(rounded(context, fill, 20));
        view.setSingleLine(true);
        return view;
    }

    static int alphaColor(int color, int alpha) {
        int a = Math.round(255 * (alpha / 255f));
        return (a << 24) | (color & 0x00FFFFFF);
    }

    static int multiplyAlpha(int color, float factor) {
        int alpha = Math.round(Color.alpha(color) * factor);
        return (alpha << 24) | (color & 0x00FFFFFF);
    }
}
