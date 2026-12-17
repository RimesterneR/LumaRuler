package com.lumaruler.app;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Shader;
import android.view.View;
import android.view.animation.LinearInterpolator;

/**
 * The viewfinder overlay: thirds grid, aiming reticle, corner brackets and the
 * red exposure-lock frame. Also draws the one-pass metering sweep.
 */
public final class MeterOverlayView extends View {
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint beamPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF rect = new RectF();
    private final RectF cameraBounds = new RectF();

    private boolean locked;
    private boolean metered;
    private boolean metering;
    private float scanProgress;
    private boolean focalGuideVisible;
    private float focalGuideFraction = 1f;
    private String focalGuideLabel = "";

    private ValueAnimator scanAnimator;

    public MeterOverlayView(Context context) {
        super(context);
        setWillNotDraw(false);
        setClickable(true);
        textPaint.setTypeface(Ui.MEDIUM);
    }

    public void setExposureState(boolean locked, boolean metered, boolean metering) {
        this.locked = locked;
        this.metered = metered;
        this.metering = metering;
        if (metering) {
            startScan();
        } else {
            stopScan();
        }
        invalidate();
    }

    public void setCameraBounds(RectF bounds) {
        if (bounds == null || bounds.width() <= 0 || bounds.height() <= 0) {
            return;
        }
        if (cameraBounds.equals(bounds)) {
            return;
        }
        cameraBounds.set(bounds);
        invalidate();
    }

    public void setFocalGuide(boolean visible, float fraction, String label) {
        boolean nextVisible = visible && fraction > 0.02f && fraction < 0.999f;
        float nextFraction = Math.max(0.02f, Math.min(1f, fraction));
        String nextLabel = label == null ? "" : label;
        if (focalGuideVisible == nextVisible
                && Math.abs(focalGuideFraction - nextFraction) < 0.0001f
                && focalGuideLabel.equals(nextLabel)) {
            return;
        }
        focalGuideVisible = nextVisible;
        focalGuideFraction = nextFraction;
        focalGuideLabel = nextLabel;
        invalidate();
    }

    private void startScan() {
        if (scanAnimator != null) {
            return;
        }
        scanAnimator = ValueAnimator.ofFloat(0f, 1f);
        scanAnimator.setDuration(1250);
        scanAnimator.setRepeatCount(ValueAnimator.INFINITE);
        scanAnimator.setRepeatMode(ValueAnimator.RESTART);
        scanAnimator.setInterpolator(new LinearInterpolator());
        scanAnimator.addUpdateListener(new ValueAnimator.AnimatorUpdateListener() {
            @Override
            public void onAnimationUpdate(ValueAnimator animation) {
                scanProgress = (float) animation.getAnimatedValue();
                invalidate();
            }
        });
        scanAnimator.start();
    }

    private void stopScan() {
        if (scanAnimator != null) {
            scanAnimator.cancel();
            scanAnimator = null;
        }
        scanProgress = 0f;
    }

    @Override
    protected void onDetachedFromWindow() {
        stopScan();
        super.onDetachedFromWindow();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        int viewWidth = getWidth();
        int viewHeight = getHeight();
        if (viewWidth == 0 || viewHeight == 0) {
            return;
        }

        float left = 0f;
        float top = 0f;
        float right = viewWidth;
        float bottom = viewHeight;
        if (!cameraBounds.isEmpty()) {
            left = cameraBounds.left;
            top = cameraBounds.top;
            right = cameraBounds.right;
            bottom = cameraBounds.bottom;
        }
        float width = right - left;
        float height = bottom - top;
        if (width <= 1f || height <= 1f) {
            return;
        }

        float inset = Ui.dpF(getContext(), 17);
        float corner = Ui.dpF(getContext(), 25);
        float radius = Ui.dpF(getContext(), 15);

        // Quiet rule-of-thirds grid. It stays out of the way of the controls.
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(Ui.dpF(getContext(), 0.6f));
        paint.setColor(0x0EFFFFFF);
        for (int i = 1; i <= 2; i++) {
            float x = left + width * i / 3f;
            float y = top + height * i / 3f;
            canvas.drawLine(x, top + inset, x, bottom - inset, paint);
            canvas.drawLine(left + inset, y, right - inset, y, paint);
        }

        int accent = locked ? Ui.RED : (metered ? Ui.ACCENT : 0xFFFFFFFF);
        float alpha = locked ? 1f : (metered ? 0.88f : 0.34f);

        if (metering) {
            drawScan(canvas, left, top, right, bottom, inset);
        }

        drawReticle(canvas, (left + right) / 2f, (top + bottom) / 2f,
                radius, accent, alpha);

        if (locked) {
            // Soft glow plus a crisp red frame around the camera image.
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(Ui.dpF(getContext(), 9));
            paint.setColor(0x22FF4F57);
            rect.set(left + inset * 0.55f, top + inset * 0.55f,
                    right - inset * 0.55f, bottom - inset * 0.55f);
            canvas.drawRect(rect, paint);
            paint.setStrokeWidth(Ui.dpF(getContext(), 2.6f));
            paint.setColor(Ui.RED);
            rect.set(left + Ui.dpF(getContext(), 2), top + Ui.dpF(getContext(), 2),
                    right - Ui.dpF(getContext(), 2), bottom - Ui.dpF(getContext(), 2));
            canvas.drawRect(rect, paint);
            drawLockTag(canvas, (left + right) / 2f);
        } else if (metered) {
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(Ui.dpF(getContext(), 1.1f));
            paint.setColor(0xAAFFC24B);
            rect.set(left + Ui.dpF(getContext(), 1.5f),
                    top + Ui.dpF(getContext(), 1.5f),
                    right - Ui.dpF(getContext(), 1.5f),
                    bottom - Ui.dpF(getContext(), 1.5f));
            canvas.drawRect(rect, paint);
        }

        drawCorners(canvas, left, top, right, bottom, inset, corner, accent, alpha);
        drawFocalGuide(canvas, left, top, right, bottom);
    }

    private void drawCorners(Canvas canvas, float frameLeft, float frameTop,
                             float frameRight, float frameBottom,
                             float inset, float corner, int color, float alpha) {
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(Ui.dpF(getContext(), locked || metered ? 2.0f : 1.4f));
        paint.setStrokeCap(Paint.Cap.SQUARE);
        paint.setColor(Ui.multiplyAlpha(color, alpha));

        float left = frameLeft + inset;
        float top = frameTop + inset;
        float right = frameRight - inset;
        float bottom = frameBottom - inset;

        // Top-left
        canvas.drawLine(left, top, left + corner, top, paint);
        canvas.drawLine(left, top, left, top + corner, paint);
        // Top-right
        canvas.drawLine(right, top, right - corner, top, paint);
        canvas.drawLine(right, top, right, top + corner, paint);
        // Bottom-left
        canvas.drawLine(left, bottom, left + corner, bottom, paint);
        canvas.drawLine(left, bottom, left, bottom - corner, paint);
        // Bottom-right
        canvas.drawLine(right, bottom, right - corner, bottom, paint);
        canvas.drawLine(right, bottom, right, bottom - corner, paint);
    }

    private void drawReticle(Canvas canvas, float cx, float cy, float radius,
                             int color, float alpha) {
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(Ui.dpF(getContext(), 1.0f));
        paint.setColor(Ui.multiplyAlpha(color, alpha * 0.75f));
        canvas.drawCircle(cx, cy, radius, paint);

        float gap = Ui.dpF(getContext(), 4);
        float arm = Ui.dpF(getContext(), 9);
        canvas.drawLine(cx - radius - arm, cy, cx - radius - gap, cy, paint);
        canvas.drawLine(cx + radius + gap, cy, cx + radius + arm, cy, paint);
        canvas.drawLine(cx, cy - radius - arm, cx, cy - radius - gap, paint);
        canvas.drawLine(cx, cy + radius + gap, cx, cy + radius + arm, paint);

        paint.setStyle(Paint.Style.FILL);
        paint.setColor(Ui.multiplyAlpha(color, alpha));
        canvas.drawCircle(cx, cy, Ui.dpF(getContext(), 1.5f), paint);

        if (!locked) {
            textPaint.setTextSize(Ui.sp(getContext(), 7.5f));
            textPaint.setLetterSpacing(0.22f);
            textPaint.setColor(Ui.multiplyAlpha(color, alpha * 0.55f));
            String label = "AVERAGE";
            float textWidth = textPaint.measureText(label);
            canvas.drawText(label, cx - textWidth / 2f,
                    cy + radius + Ui.dpF(getContext(), 15), textPaint);
            textPaint.setLetterSpacing(0);
        }
    }

    private void drawScan(Canvas canvas, float left, float top,
                          float right, float bottom, float inset) {
        float usable = (bottom - top) - inset * 2;
        float y = top + inset + usable * scanProgress;
        float beam = Ui.dpF(getContext(), 38);
        beamPaint.setShader(new LinearGradient(
                0, y - beam, 0, y + beam,
                new int[]{0x00FFC24B, 0x22FFC24B, 0x00FFC24B},
                new float[]{0f, 0.5f, 1f}, Shader.TileMode.CLAMP));
        canvas.drawRect(left + inset, y - beam, right - inset, y + beam, beamPaint);
        beamPaint.setShader(null);

        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(Ui.dpF(getContext(), 1.2f));
        paint.setColor(0xCCFFC24B);
        canvas.drawLine(left + inset, y, right - inset, y, paint);

        paint.setStyle(Paint.Style.FILL);
        paint.setColor(Ui.ACCENT);
        canvas.drawCircle(left + inset, y, Ui.dpF(getContext(), 2.0f), paint);
        canvas.drawCircle(right - inset, y, Ui.dpF(getContext(), 2.0f), paint);
    }

    private void drawFocalGuide(Canvas canvas, float left, float top,
                                float right, float bottom) {
        if (!focalGuideVisible) {
            return;
        }
        float width = right - left;
        float height = bottom - top;
        float frameWidth = width * focalGuideFraction;
        float frameHeight = height * focalGuideFraction;
        float cx = (left + right) / 2f;
        float cy = (top + bottom) / 2f;
        rect.set(cx - frameWidth / 2f, cy - frameHeight / 2f,
                cx + frameWidth / 2f, cy + frameHeight / 2f);

        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(Ui.dpF(getContext(), 1.0f));
        paint.setColor(0xD9FFC24B);
        canvas.drawRect(rect, paint);

        float arm = Math.min(Ui.dpF(getContext(), 12),
                Math.min(frameWidth, frameHeight) * 0.14f);
        paint.setStrokeWidth(Ui.dpF(getContext(), 2.0f));
        canvas.drawLine(rect.left, rect.top, rect.left + arm, rect.top, paint);
        canvas.drawLine(rect.left, rect.top, rect.left, rect.top + arm, paint);
        canvas.drawLine(rect.right, rect.top, rect.right - arm, rect.top, paint);
        canvas.drawLine(rect.right, rect.top, rect.right, rect.top + arm, paint);
        canvas.drawLine(rect.left, rect.bottom, rect.left + arm, rect.bottom, paint);
        canvas.drawLine(rect.left, rect.bottom, rect.left, rect.bottom - arm, paint);
        canvas.drawLine(rect.right, rect.bottom, rect.right - arm, rect.bottom, paint);
        canvas.drawLine(rect.right, rect.bottom, rect.right, rect.bottom - arm, paint);

        if (focalGuideLabel.isEmpty()) {
            return;
        }
        textPaint.setTextSize(Ui.sp(getContext(), 8.0f));
        textPaint.setLetterSpacing(0.08f);
        textPaint.setColor(0xFFFFD27D);
        float textWidth = textPaint.measureText(focalGuideLabel);
        float padX = Ui.dpF(getContext(), 6);
        float padY = Ui.dpF(getContext(), 3);
        Paint.FontMetrics fm = textPaint.getFontMetrics();
        float tagWidth = textWidth + padX * 2;
        float tagHeight = (fm.descent - fm.ascent) + padY * 2;
        float tagLeft = cx - tagWidth / 2f;
        float tagTop = rect.top - tagHeight - Ui.dpF(getContext(), 4);
        if (tagTop < top) {
            tagTop = rect.top + Ui.dpF(getContext(), 4);
        }
        RectF tag = new RectF(tagLeft, tagTop,
                tagLeft + tagWidth, tagTop + tagHeight);
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(0xD9131210);
        canvas.drawRoundRect(tag, Ui.dpF(getContext(), 4), Ui.dpF(getContext(), 4), paint);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(Ui.dpF(getContext(), 0.8f));
        paint.setColor(0x99FFC24B);
        canvas.drawRoundRect(tag, Ui.dpF(getContext(), 4), Ui.dpF(getContext(), 4), paint);
        float baseline = tagTop + padY - fm.ascent;
        canvas.drawText(focalGuideLabel, tagLeft + padX, baseline, textPaint);
        textPaint.setLetterSpacing(0);
    }

    private void drawLockTag(Canvas canvas, float centerX) {
        String label = "EXPOSURE LOCKED";
        textPaint.setTextSize(Ui.sp(getContext(), 8.5f));
        textPaint.setLetterSpacing(0.14f);
        float textWidth = textPaint.measureText(label);
        float paddingX = Ui.dpF(getContext(), 12);
        float paddingY = Ui.dpF(getContext(), 7);
        Paint.FontMetrics fm = textPaint.getFontMetrics();
        float boxWidth = textWidth + paddingX * 2;
        float boxHeight = (fm.descent - fm.ascent) + paddingY * 2;
        float left = centerX - boxWidth / 2f;
        // Sit below the top bar so the lock tag never overlaps the
        // "全画面平均" / "校准" controls.
        float top = Ui.dpF(getContext(), 61);
        rect.set(left, top, left + boxWidth, top + boxHeight);

        float tagRadius = Math.min(Ui.dpF(getContext(), 6f), boxHeight / 2f);
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(0xD9140C0E);
        canvas.drawRoundRect(rect, tagRadius, tagRadius, paint);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(Ui.dpF(getContext(), 1.0f));
        paint.setColor(0xCCFF4F57);
        canvas.drawRoundRect(rect, tagRadius, tagRadius, paint);

        textPaint.setColor(0xFFFF7A80);
        float baseline = top + paddingY - fm.ascent;
        canvas.drawText(label, centerX - textWidth / 2f, baseline, textPaint);
        textPaint.setLetterSpacing(0);
    }
}
