package com.lumaruler.app;

import android.content.Context;
import android.graphics.Matrix;
import android.graphics.RectF;
import android.view.Gravity;
import android.view.TextureView;
import android.view.View;
import android.widget.FrameLayout;

/**
 * Hosts the camera's TextureView and shows the complete sensor frame upright
 * without changing its aspect ratio.
 *
 * <p>The TextureView always fills this container, so its layout size never
 * changes when the display rotates. The platform already displays the camera
 * stream rotated clockwise by the sensor orientation (the stream's buffer
 * transform), so only the display rotation is left for the app to compensate.
 * That correction and the aspect-fit scaling are applied with
 * {@link TextureView#setTransform(Matrix)}, which composes on top of the
 * platform's rotation. The frame is therefore letter-boxed instead of being
 * stretched, and the TextureView's own buffer-size bookkeeping stays
 * independent of the camera's native stream size.</p>
 */
public final class CameraPreviewView extends FrameLayout {
    public interface OnDisplayRectChangedListener {
        void onDisplayRectChanged(RectF rect);
    }

    private final TextureView textureView;
    private final Matrix textureMatrix = new Matrix();
    private final RectF displayRect = new RectF();
    private final RectF lastNotifiedRect = new RectF();

    private int frameWidth = 16;
    private int frameHeight = 9;
    private int sensorRotationDegrees;
    private int displayRotationDegrees;
    private OnDisplayRectChangedListener displayRectListener;

    public CameraPreviewView(Context context) {
        super(context);
        setClipChildren(true);
        setClipToPadding(false);

        textureView = new TextureView(context);
        textureView.setOpaque(false);
        addView(textureView, new LayoutParams(
                LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT,
                Gravity.CENTER));
    }

    public TextureView getTextureView() {
        return textureView;
    }

    public void setOnDisplayRectChangedListener(OnDisplayRectChangedListener listener) {
        this.displayRectListener = listener;
    }

    /**
     * @param width                  native camera buffer width (long side for a landscape sensor)
     * @param height                 native camera buffer height
     * @param sensorRotationDegrees  clockwise rotation TextureView already applies to the buffer
     *                               (CameraCharacteristics.SENSOR_ORIENTATION)
     * @param displayRotationDegrees clockwise rotation of the drawn graphics
     *                               (Display.getRotation mapped to 0/90/180/270)
     */
    public void setFrame(int width, int height,
                         int sensorRotationDegrees, int displayRotationDegrees) {
        if (width <= 0 || height <= 0) {
            return;
        }
        int sensor = normalize(sensorRotationDegrees);
        int display = normalize(displayRotationDegrees);
        if (this.frameWidth == width && this.frameHeight == height
                && this.sensorRotationDegrees == sensor
                && this.displayRotationDegrees == display) {
            return;
        }
        this.frameWidth = width;
        this.frameHeight = height;
        this.sensorRotationDegrees = sensor;
        this.displayRotationDegrees = display;
        requestLayout();
        invalidate();
    }

    /** Clockwise rotation applied to the raw buffer to make it upright on screen. */
    public int getRotationDegrees() {
        return (sensorRotationDegrees - displayRotationDegrees + 360) % 360;
    }

    public RectF getDisplayRect() {
        return new RectF(displayRect);
    }

    private static int normalize(int degrees) {
        int normalized = ((degrees % 360) + 360) % 360;
        return (normalized / 90) * 90;
    }

    private static boolean isSwapped(int degrees) {
        return degrees == 90 || degrees == 270;
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        int availableWidth = Math.max(1, MeasureSpec.getSize(widthMeasureSpec));
        int availableHeight = Math.max(1, MeasureSpec.getSize(heightMeasureSpec));

        boolean swapped = isSwapped(getRotationDegrees());
        float orientedAspect = swapped
                ? frameHeight / (float) frameWidth
                : frameWidth / (float) frameHeight;

        float viewAspect = availableWidth / (float) availableHeight;
        float displayWidth;
        float displayHeight;
        if (viewAspect > orientedAspect) {
            displayHeight = availableHeight;
            displayWidth = displayHeight * orientedAspect;
        } else {
            displayWidth = availableWidth;
            displayHeight = displayWidth / orientedAspect;
        }

        float left = (availableWidth - displayWidth) / 2f;
        float top = (availableHeight - displayHeight) / 2f;
        displayRect.set(left, top, left + displayWidth, top + displayHeight);

        View child = textureView;
        child.measure(MeasureSpec.makeMeasureSpec(availableWidth, MeasureSpec.EXACTLY),
                MeasureSpec.makeMeasureSpec(availableHeight, MeasureSpec.EXACTLY));

        setMeasuredDimension(availableWidth, availableHeight);
    }

    @Override
    protected void onLayout(boolean changed, int left, int top, int right, int bottom) {
        int viewWidth = right - left;
        int viewHeight = bottom - top;
        textureView.layout(0, 0, viewWidth, viewHeight);
        applyTextureTransform(viewWidth, viewHeight);

        if (!displayRect.equals(lastNotifiedRect)) {
            lastNotifiedRect.set(displayRect);
            if (displayRectListener != null) {
                displayRectListener.onDisplayRectChanged(new RectF(displayRect));
            }
        }
    }

    /**
     * TextureView draws the camera buffer rotated clockwise by the sensor
     * orientation and stretched across its full bounds. This matrix maps that
     * stretched quad back into the platform-rotated frame's pixel grid,
     * rotates it counter-clockwise by the display rotation, scales it
     * uniformly to fit the container and centres it again. The result lands
     * exactly on {@link #displayRect}.
     */
    private void applyTextureTransform(int viewWidth, int viewHeight) {
        if (viewWidth <= 0 || viewHeight <= 0 || frameWidth <= 0 || frameHeight <= 0) {
            return;
        }
        // Dimensions of the frame as TextureView shows it by default: the raw
        // buffer turned clockwise by the sensor orientation.
        boolean platformSwapped = isSwapped(sensorRotationDegrees);
        float platformWidth = platformSwapped ? frameHeight : frameWidth;
        float platformHeight = platformSwapped ? frameWidth : frameHeight;

        // Remaining correction: rotate counter-clockwise by the display
        // rotation. At display ROTATION_90 the buffer shows the scene rotated
        // 90 degrees clockwise, so 270 degrees clockwise brings it upright.
        int extra = (360 - displayRotationDegrees) % 360;
        boolean extraSwapped = isSwapped(extra);
        float uprightWidth = extraSwapped ? platformHeight : platformWidth;
        float uprightHeight = extraSwapped ? platformWidth : platformHeight;
        float scale = Math.min(viewWidth / uprightWidth, viewHeight / uprightHeight);

        textureMatrix.reset();
        // Undo the default stretch of the platform-rotated frame over the bounds.
        textureMatrix.postScale(platformWidth / viewWidth, platformHeight / viewHeight);
        // Rotate, fit to the container, move the frame centre to the view centre.
        textureMatrix.postTranslate(-platformWidth / 2f, -platformHeight / 2f);
        textureMatrix.postRotate(extra);
        textureMatrix.postScale(scale, scale);
        textureMatrix.postTranslate(viewWidth / 2f, viewHeight / 2f);
        textureView.setTransform(textureMatrix);
    }
}
