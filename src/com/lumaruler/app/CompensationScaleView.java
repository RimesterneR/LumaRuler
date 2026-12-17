package com.lumaruler.app;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.view.View;

/**
 * -3 … +3 EV compensation scale with 1/3-stop ticks.
 *
 * <p>In its default horizontal orientation -3 is on the left and +3 on the
 * right; in vertical orientation +3 is at the top and -3 at the bottom.
 * Integer positions get a long tick and a label. Third-stop positions only
 * get a short tick. The marker can represent either a user-set exposure
 * compensation (A/S modes) or the computed exposure error of a manual pair
 * (M mode).</p>
 */
public final class CompensationScaleView extends View {
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final float leftPad;
    private final float rightPad;

    private float value;
    private boolean showMarker = true;
    private float labelScale = 1f;
    private boolean vertical;
    private boolean compact;
    private float stemHalfLengthPx;

    public CompensationScaleView(Context context) {
        super(context);
        leftPad = Ui.dpF(context, 5);
        rightPad = Ui.dpF(context, 5);
        textPaint.setTypeface(Ui.MEDIUM);
        textPaint.setTextAlign(Paint.Align.CENTER);
    }

    public void setVertical(boolean vertical) {
        if (this.vertical == vertical) {
            return;
        }
        this.vertical = vertical;
        invalidate();
    }

    /** Tighter tick/label metrics so the rail can live in a narrow sidebar. */
    public void setCompact(boolean compact) {
        if (this.compact == compact) {
            return;
        }
        this.compact = compact;
        invalidate();
    }

    public void setValue(float value) {
        this.value = Math.max(-3f, Math.min(3f, value));
        invalidate();
    }

    public void setShowMarker(boolean showMarker) {
        this.showMarker = showMarker;
        invalidate();
    }

    public void setLabelScale(float scale) {
        labelScale = Math.max(0.85f, Math.min(1.15f, scale));
        invalidate();
    }

    /** Override the marker stem length, e.g. to stop it at the panel edge. */
    public void setStemHalfLengthPx(float length) {
        float next = Math.max(0f, length);
        if (Math.abs(stemHalfLengthPx - next) < 0.01f) {
            return;
        }
        stemHalfLengthPx = next;
        invalidate();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        int width = getWidth();
        int height = getHeight();
        if (width <= 0 || height <= 0) {
            return;
        }
        if (vertical) {
            drawVertical(canvas, width, height);
            return;
        }

        float usable = Math.max(1f, width - leftPad - rightPad);
        float lineY = Ui.dpF(getContext(), 16);
        float labelBaseline = height - Ui.dpF(getContext(), 2);

        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(Ui.dpF(getContext(), 0.8f));
        paint.setColor(0x30FFFFFF);
        canvas.drawLine(leftPad, lineY, width - rightPad, lineY, paint);

        for (int i = 0; i <= 18; i++) {
            float x = leftPad + usable * i / 18f;
            boolean major = i % 3 == 0;
            float tick = Ui.dpF(getContext(), major ? 7f : 3.6f);
            paint.setStrokeWidth(Ui.dpF(getContext(), major ? 1.2f : 0.8f));
            paint.setColor(major ? 0xB3FFFFFF : 0x4DFFFFFF);
            canvas.drawLine(x, lineY - tick, x, lineY, paint);

            if (major) {
                int stop = i / 3 - 3;
                String label = stop > 0 ? "+" + stop : String.valueOf(stop);
                textPaint.setTextSize(Ui.sp(getContext(), 7.6f * labelScale));
                textPaint.setColor(stop == 0 ? Ui.ACCENT : 0x99FFFFFF);
                // Keep labels clear of the end buttons.
                canvas.drawText(label, Math.max(8f, Math.min(width - 8f, x)),
                        labelBaseline, textPaint);
            }
        }

        if (showMarker) {
            float nx = leftPad + usable * (value + 3f) / 6f;
            float markerY = lineY;
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(value < -0.05f ? 0xFFFF9A6A
                    : (value > 0.05f ? Ui.ACCENT : Ui.TEXT));
            canvas.drawCircle(nx, markerY, Ui.dpF(getContext(), 2.8f), paint);

            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(Ui.dpF(getContext(), 1.3f));
            paint.setColor(value < -0.05f ? 0xCCFF7A45 : Ui.ACCENT);
            canvas.drawLine(nx, markerY - Ui.dpF(getContext(), 10),
                    nx, markerY + Ui.dpF(getContext(), 3), paint);
        }
    }

    private void drawVertical(Canvas canvas, int width, int height) {
        Context context = getContext();
        float topPad = Ui.dpF(context, compact ? 6 : 8);
        float bottomPad = Ui.dpF(context, compact ? 6 : 8);
        float usable = Math.max(1f, height - topPad - bottomPad);
        float lineX = width - Ui.dpF(context, compact ? 8 : 11);
        float labelCx = Math.max(Ui.dpF(context, compact ? 8 : 12),
                lineX - Ui.dpF(context, compact ? 13 : 24));
        float majorTick = Ui.dpF(context, compact ? 4.6f : 7f);
        float minorTick = Ui.dpF(context, compact ? 2.4f : 3.6f);
        float labelSp = compact ? 6.8f : 7.6f;
        float markerRadius = Ui.dpF(context, compact ? 2.2f : 2.8f);
        float stem = stemHalfLengthPx > 0f
                ? stemHalfLengthPx
                : Ui.dpF(context, compact ? 6f : 10f);

        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(Ui.dpF(context, 0.8f));
        paint.setColor(0x30FFFFFF);
        canvas.drawLine(lineX, topPad, lineX, topPad + usable, paint);

        for (int i = 0; i <= 18; i++) {
            float y = topPad + usable * i / 18f;
            boolean major = i % 3 == 0;
            paint.setStrokeWidth(Ui.dpF(context, major ? 1.2f : 0.8f));
            paint.setColor(major ? 0xB3FFFFFF : 0x4DFFFFFF);
            canvas.drawLine(lineX - (major ? majorTick : minorTick), y, lineX, y, paint);

            if (major) {
                // +3 sits at the top, -3 at the bottom.
                int stop = 3 - i / 3;
                String label = stop > 0 ? "+" + stop : String.valueOf(stop);
                textPaint.setTextSize(Ui.sp(context, labelSp * labelScale));
                textPaint.setColor(stop == 0 ? Ui.ACCENT : 0x99FFFFFF);
                Paint.FontMetrics fm = textPaint.getFontMetrics();
                float baseline = y - (fm.ascent + fm.descent) / 2f;
                canvas.drawText(label, labelCx, baseline, textPaint);
            }
        }

        if (showMarker) {
            float markerY = topPad + usable * (3f - value) / 6f;
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(value < -0.05f ? 0xFFFF9A6A
                    : (value > 0.05f ? Ui.ACCENT : Ui.TEXT));
            canvas.drawCircle(lineX, markerY, markerRadius, paint);

            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(Ui.dpF(context, compact ? 1.1f : 1.3f));
            paint.setColor(value < -0.05f ? 0xCCFF7A45 : Ui.ACCENT);
            canvas.drawLine(lineX, markerY, lineX + stem, markerY, paint);
        }
    }
}
