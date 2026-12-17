package com.lumaruler.app;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.util.AttributeSet;
import android.view.HapticFeedbackConstants;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;

/**
 * A vertical photographic stop ruler. The selected stop stays in the middle;
 * dragging the scale moves the list underneath it. It intentionally has no
 * fling/inertia so selecting the exact third-stop is easy with one thumb.
 */
public final class RulerView extends View {
    public interface OnValueSelectedListener {
        void onValueSelected(int index, double value);
    }

    private final double[] values;
    private final String[] labels;
    private final boolean[] majors;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF pill = new RectF();

    private float rowHeight;
    private float baseRowHeight;
    private int spanStops;
    private float textX;
    private float tickX;
    private float tickMajor;
    private float tickMinor;
    private float pillInset;
    private float selectedTextX;
    private float majorFontSp;
    private float minorFontSp;
    private float selectedFontSp;

    private int selectedIndex;
    private boolean userChosen = true;
    private boolean compact;
    private OnValueSelectedListener listener;
    private String columnName = "";
    private float labelScale = 1f;

    private float lastTouchY;
    private float dragAccumulator;

    public RulerView(Context context, double[] values, String[] labels,
                     boolean[] majors, int selectedIndex, String columnName) {
        super(context);
        this.values = values;
        this.labels = labels;
        this.majors = majors;
        this.selectedIndex = MeterMath.clampIndex(selectedIndex, values.length);
        this.columnName = columnName;
        applyMetrics();

        setFocusable(true);
        setClickable(true);
        setBackground(null);
        updateContentDescription();
    }

    /**
     * A compact ruler trades the roomy stop list for a narrow column so the
     * exposure ruler can share a slim sidebar. Only metrics change; the
     * selection and drag behaviour stay identical.
     */
    public void setCompact(boolean compact) {
        if (this.compact == compact) {
            return;
        }
        this.compact = compact;
        applyMetrics();
        requestLayout();
        invalidate();
    }

    private void applyMetrics() {
        Context context = getContext();
        baseRowHeight = Ui.dpF(context, compact ? 23f : 27f);
        tickX = Ui.dpF(context, compact ? 3.5f : 9f);
        textX = Ui.dpF(context, compact ? 8f : 23f);
        tickMajor = Ui.dpF(context, compact ? 4f : 7f);
        tickMinor = Ui.dpF(context, compact ? 2.4f : 4f);
        pillInset = Ui.dpF(context, compact ? 1.5f : 2.5f);
        selectedTextX = Ui.dpF(context, compact ? 5f : 13f);
        majorFontSp = compact ? 9.8f : 12.2f;
        minorFontSp = compact ? 8.8f : 10.8f;
        selectedFontSp = compact ? 10.6f : 13.2f;
        setMinimumHeight(Ui.dp(context, compact ? 120 : 180));
        updateRowHeight();
    }

    /**
     * How many whole EV stops should fit between the top and the bottom edge.
     * The selected stop stays centred, so the requested span spreads over
     * {@code stops * 3 + 1} third-stop rows: a wide ruler (2) shows 1/8s…8s around
     * the selection, a narrow one (6) squeezes the whole scale into the same
     * column. A row-height floor keeps the labels legible, so a short column can
     * end up showing slightly fewer stops than requested.
     */
    public void setSpanStops(int stops) {
        int clamped = stops <= 0 ? 0 : Math.max(1, Math.min(8, stops));
        if (clamped == spanStops) {
            return;
        }
        spanStops = clamped;
        updateRowHeight();
        invalidate();
    }

    public int getSpanStops() {
        return spanStops;
    }

    private void updateRowHeight() {
        float floor = Ui.dpF(getContext(), compact ? 12f : 16f);
        int height = getHeight();
        rowHeight = spanStops > 0 && height > 0
                ? Math.max(floor, height / (float) (spanStops * 3 + 1))
                : baseRowHeight;
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        updateRowHeight();
    }

    public void setOnValueSelectedListener(OnValueSelectedListener listener) {
        this.listener = listener;
    }

    public int getSelectedIndex() {
        return selectedIndex;
    }

    public double getSelectedValue() {
        return values[selectedIndex];
    }

    public boolean isUserChosen() {
        return userChosen;
    }

    public void setSelectedIndex(int index, boolean userStyle, boolean notify) {
        int next = MeterMath.clampIndex(index, values.length);
        if (next == selectedIndex && userStyle == userChosen) {
            updateContentDescription();
            return;
        }
        selectedIndex = next;
        userChosen = userStyle;
        invalidate();
        updateContentDescription();
        if (notify && listener != null) {
            listener.onValueSelected(selectedIndex, values[selectedIndex]);
        }
    }

    public void setUserChosen(boolean userChosen) {
        if (this.userChosen != userChosen) {
            this.userChosen = userChosen;
            invalidate();
        }
    }

    /** Scales the labels drawn by the ruler while keeping tick spacing stable. */
    public void setLabelScale(float scale) {
        float clamped = Math.max(0.75f, Math.min(1.35f, scale));
        if (Math.abs(this.labelScale - clamped) < 0.001f) {
            return;
        }
        this.labelScale = clamped;
        invalidate();
    }

    @Override
    public void setEnabled(boolean enabled) {
        super.setEnabled(enabled);
        invalidate();
    }

    private void selectFromTouch(int index) {
        int next = MeterMath.clampIndex(index, values.length);
        if (next == selectedIndex) {
            // Tapping the centre of the *auto* ruler promotes that value to the
            // user-selected parameter, switching the priority mode.
            if (!userChosen) {
                userChosen = true;
                invalidate();
                if (listener != null) {
                    listener.onValueSelected(selectedIndex, values[selectedIndex]);
                }
            }
            return;
        }
        selectedIndex = next;
        userChosen = true;
        invalidate();
        updateContentDescription();
        performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
        if (listener != null) {
            listener.onValueSelected(selectedIndex, values[selectedIndex]);
        }
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        int width = getWidth();
        int height = getHeight();
        if (width <= 0 || height <= 0) {
            return;
        }

        float centerY = height / 2f;
        float enabledAlpha = isEnabled() ? 1f : 0.36f;
        // A dense span shrinks the labels with the rows so stops never overlap.
        float fontFit = rowHeight >= baseRowHeight ? 1f
                : Math.max(0.62f, rowHeight / baseRowHeight);

        // A restrained centre line helps the two independent columns read as one pair.
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(Ui.dpF(getContext(), 0.7f));
        paint.setColor(Ui.multiplyAlpha(0xFFFFC24B, 0.22f * enabledAlpha));
        canvas.drawLine(0, centerY, width, centerY, paint);

        int visible = (int) Math.ceil(height / (2f * rowHeight)) + 2;
        int start = Math.max(0, selectedIndex - visible);
        int end = Math.min(values.length - 1, selectedIndex + visible);

        for (int i = start; i <= end; i++) {
            float y = centerY + (i - selectedIndex) * rowHeight;
            if (y < -rowHeight || y > height + rowHeight) {
                continue;
            }
            boolean selected = i == selectedIndex;
            if (selected) {
                drawSelected(canvas, width, y, centerY, enabledAlpha, fontFit);
                continue;
            }

            boolean major = majors[i];
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(Ui.dpF(getContext(), major ? 1.15f : 0.8f));
            paint.setColor(Ui.multiplyAlpha(
                    major ? 0xFFFFF5DF : 0xFFFFFFFF,
                    (major ? 0.62f : 0.22f) * enabledAlpha));
            canvas.drawLine(tickX, y, tickX + (major ? tickMajor : tickMinor), y, paint);

            textPaint.setTypeface(major ? Ui.SANS : Ui.SANS);
            textPaint.setTextSize(sp((major ? majorFontSp : minorFontSp)
                    * labelScale * fontFit));
            textPaint.setColor(Ui.multiplyAlpha(
                    major ? 0xFFFFF5DF : 0xFFFFFFFF,
                    (major ? 0.86f : 0.42f) * enabledAlpha));
            drawVerticallyCentered(canvas, labels[i], textX, y, textPaint);
        }

        // Edge ticks at the centre make the active pair easier to find.
        float dotInset = compact ? 2.4f : 3.2f;
        float dotRadius = compact ? 1.1f : 1.5f;
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(Ui.multiplyAlpha(Ui.ACCENT, 0.55f * enabledAlpha));
        canvas.drawCircle(Ui.dpF(getContext(), dotInset), centerY,
                Ui.dpF(getContext(), dotRadius), paint);
        canvas.drawCircle(width - Ui.dpF(getContext(), dotInset + 1f), centerY,
                Ui.dpF(getContext(), dotRadius), paint);
    }

    private void drawSelected(Canvas canvas, int width, float y, float centerY,
                              float enabledAlpha, float fontFit) {
        float halfHeight = rowHeight / 2f - Ui.dpF(getContext(), compact ? 1f : 1.2f);
        pill.set(pillInset, y - halfHeight, width - pillInset, y + halfHeight);

        boolean active = isEnabled();
        boolean solid = userChosen && active;
        float pillRadius = Math.min(Ui.dpF(getContext(), 6f), halfHeight);
        if (!active) {
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(0x1FFFFFFF);
            canvas.drawRoundRect(pill, pillRadius, pillRadius, paint);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(Ui.dpF(getContext(), 0.8f));
            paint.setColor(0x33FFFFFF);
            canvas.drawRoundRect(pill, pillRadius, pillRadius, paint);
            textPaint.setColor(0x88FFFFFF);
        } else if (solid) {
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(Ui.ACCENT);
            canvas.drawRoundRect(pill, pillRadius, pillRadius, paint);
            textPaint.setColor(0xFF141414);
        } else {
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(0x26FFC24B);
            canvas.drawRoundRect(pill, pillRadius, pillRadius, paint);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(Ui.dpF(getContext(), 1.0f));
            paint.setColor(0xCCFFC24B);
            canvas.drawRoundRect(pill, pillRadius, pillRadius, paint);
            textPaint.setColor(0xFFFFD889);
        }

        textPaint.setTypeface(solid || !active ? Ui.MEDIUM : Ui.MEDIUM);
        textPaint.setTextSize(sp(selectedFontSp * labelScale * fontFit));
        textPaint.setFakeBoldText(false);
        drawVerticallyCentered(canvas, labels[selectedIndex], selectedTextX, y, textPaint);
        textPaint.setTypeface(Ui.MEDIUM);

        // A 1-pixel station line under the selected pill anchors the two columns.
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(active ? Ui.multiplyAlpha(Ui.ACCENT, 0.28f) : 0x11FFFFFF);
        canvas.drawCircle(width / 2f, centerY,
                Ui.dpF(getContext(), compact ? 0.8f : 1.0f), paint);
    }

    private void drawVerticallyCentered(Canvas canvas, String text, float x, float centerY,
                                        Paint textPaint) {
        Paint.FontMetrics metrics = textPaint.getFontMetrics();
        float baseline = centerY - (metrics.ascent + metrics.descent) / 2f;
        canvas.drawText(text, x, baseline, textPaint);
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        if (!isEnabled()) {
            return false;
        }
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                if (getParent() != null) {
                    getParent().requestDisallowInterceptTouchEvent(true);
                }
                lastTouchY = event.getY();
                dragAccumulator = 0;
                setPressed(true);
                int hitIndex = selectedIndex
                        + Math.round((event.getY() - getHeight() / 2f) / rowHeight);
                selectFromTouch(hitIndex);
                return true;
            case MotionEvent.ACTION_MOVE:
                float dy = lastTouchY - event.getY();
                dragAccumulator += dy;
                int steps = (int) (dragAccumulator / rowHeight);
                if (steps != 0) {
                    dragAccumulator -= steps * rowHeight;
                    selectFromTouch(selectedIndex + steps);
                }
                lastTouchY = event.getY();
                return true;
            case MotionEvent.ACTION_UP:
                setPressed(false);
                performClick();
                return true;
            case MotionEvent.ACTION_CANCEL:
                setPressed(false);
                return true;
            default:
                return super.onTouchEvent(event);
        }
    }

    @Override
    public boolean performClick() {
        super.performClick();
        return true;
    }

    @Override
    public boolean onKeyDown(int keyCode, KeyEvent event) {
        if (keyCode == KeyEvent.KEYCODE_DPAD_UP) {
            selectFromTouch(selectedIndex - 1);
            return true;
        }
        if (keyCode == KeyEvent.KEYCODE_DPAD_DOWN) {
            selectFromTouch(selectedIndex + 1);
            return true;
        }
        return super.onKeyDown(keyCode, event);
    }

    private void updateContentDescription() {
        setContentDescription(columnName + " " + labels[selectedIndex]);
    }

    private float sp(float value) {
        return Ui.sp(getContext(), value);
    }
}
