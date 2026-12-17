package com.lumaruler.app;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Shader;
import android.view.View;

/** Directional scrims that keep the HUD legible over a bright viewfinder. */
public final class BackdropView extends View {
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);

    public BackdropView(Context context) {
        super(context);
        setWillNotDraw(false);
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        int width = getWidth();
        int height = getHeight();
        if (width == 0 || height == 0) {
            return;
        }

        // Bottom: legibility for the control card and ruler footer.
        paint.setShader(new LinearGradient(
                0, height * 0.38f, 0, height,
                new int[]{0x00000000, 0x88000000, 0xD9000000},
                new float[]{0f, 0.55f, 1f}, Shader.TileMode.CLAMP));
        canvas.drawRect(0, height * 0.38f, width, height, paint);

        // Left: legibility without flattening the whole image.
        paint.setShader(new LinearGradient(
                0, 0, width * 0.66f, 0,
                new int[]{0xA6000000, 0x22000000, 0x00000000},
                new float[]{0f, 0.50f, 1f}, Shader.TileMode.CLAMP));
        canvas.drawRect(0, 0, width * 0.66f, height, paint);

        // Top: a light cap for the brand / calibration controls.
        paint.setShader(new LinearGradient(
                0, 0, 0, Ui.dpF(getContext(), 120),
                new int[]{0x8A000000, 0x00000000},
                null, Shader.TileMode.CLAMP));
        canvas.drawRect(0, 0, width, Ui.dpF(getContext(), 120), paint);
        paint.setShader(null);
    }
}
