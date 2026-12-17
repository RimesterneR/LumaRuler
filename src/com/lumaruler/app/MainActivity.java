package com.lumaruler.app;

import android.Manifest;
import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ActivityInfo;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.hardware.camera2.CaptureResult;
import android.hardware.display.DisplayManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.util.TypedValue;
import android.view.Display;
import android.view.DisplayCutout;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.Space;
import android.widget.TextView;
import android.widget.Toast;

import java.util.IdentityHashMap;
import java.util.Locale;
import java.util.Map;

/**
 * Single-screen reflected-light meter.
 *
 * <p>The user interface deliberately stays out of the image: the preview is
 * full-bleed, the two stop rulers live in the right sidebar, and a reading is
 * confirmed by tapping the viewfinder. No photo is ever taken or stored.</p>
 */
public final class MainActivity extends Activity implements CameraMeter.Listener {
    private static final int REQUEST_CAMERA = 71;
    private static final String PREFS = "luma_meter_prefs";
    private static final String KEY_ISO = "iso";
    private static final String KEY_CALIBRATION = "calibration_ev";
    private static final String KEY_PANEL_TRANSPARENCY = "panel_transparency_percent";
    private static final String KEY_EV_FONT_SCALE = "ev_font_scale_percent";
    private static final String KEY_RULER_FONT_SCALE = "ruler_font_scale_percent";
    private static final String KEY_RULER_SPAN = "ruler_span_stops";
    private static final String KEY_UI_PORTRAIT = "ui_portrait";
    private static final String KEY_FOCAL_MODE = "focal_mode";
    private static final String KEY_FOCAL_TARGET_MM = "focal_target_mm";
    private static final String KEY_TAP_TO_LOCK = "tap_to_lock";
    private static final String KEY_TAP_ACTION = "tap_screen_action";
    private static final String KEY_LEFT_SLOT = "left_slot_content";
    private static final String KEY_RIGHT_SLOT = "right_slot_content";
    private static final String KEY_LEFT_WIDTH = "left_sidebar_width_dp";
    private static final String KEY_RIGHT_WIDTH = "right_sidebar_width_dp";
    private static final int DEFAULT_PANEL_TRANSPARENCY = 8;
    private static final int DEFAULT_FONT_SCALE = 100;
    private static final int MIN_FONT_SCALE = 80;
    private static final int MAX_FONT_SCALE = 130;
    private static final int MAX_COMPENSATION_THIRDS = 9;
    private static final double CALIBRATION_STEP = 0.3;
    private static final double MAX_CALIBRATION = 2.0;

    /** What a tap on the viewfinder does. */
    private static final int TAP_NONE = 0;
    private static final int TAP_LOCK = 1;
    private static final int TAP_REMETER = 2;
    private static final String[] TAP_LABELS = {"不响应", "锁定测光值", "重新测光"};

    /** What a sidebar shows. The compensation rail is always pinned to the left. */
    private static final int SLOT_NONE = 0;
    private static final int SLOT_METERING = 1;
    private static final int SLOT_RULER = 2;
    private static final String[] SLOT_LABELS = {
            "隐藏", "测光窗口", "曝光标尺"
    };

    /** Compact frame of the two sidebars (dp); the windows are user-resizable. */
    private static final int RAIL_WIDTH_DP = 30;
    private static final int WINDOW_WIDTH_DP = 112;
    private static final int SIDE_PANEL_WIDTH_DP = 118;
    private static final int MIN_LEFT_WIDTH_DP = 88;
    private static final int MAX_LEFT_WIDTH_DP = 190;
    private static final int MIN_RIGHT_WIDTH_DP = 100;
    private static final int MAX_RIGHT_WIDTH_DP = 220;
    private static final int RULER_WINDOW_HEIGHT_DP = 236;
    /** Portrait only: landscape docks the panels past the brand row instead. */
    private static final int TOP_INSET_DP = 48;
    /** The rail's own scale height when the sidebar wraps its content. */
    private static final int PORTRAIT_RAIL_SCALE_HEIGHT_DP = 188;

    /** The pair values are the visual subject of the metering window (sp). */
    private static final float VALUE_TEXT_SP = 23f;
    private static final float VALUE_LETTER_SPACING = -0.025f;
    /** The 1/3-stop keys sit under the pair they adjust, sized for a thumb. */
    private static final int NUDGE_KEY_HEIGHT_DP = 36;
    private static final int NUDGE_HINT_WIDTH_DP = 16;
    private static final float NUDGE_GLYPH_SP = 15f;

    /** Whole EV stops that should fit in one ruler column. */
    private static final int MIN_RULER_SPAN_STOPS = 2;
    private static final int MAX_RULER_SPAN_STOPS = 6;
    private static final int DEFAULT_RULER_SPAN_STOPS = 4;

    private static final int FOCAL_OFF = 0;
    private static final int FOCAL_LINE = 1;
    private static final int FOCAL_CROP = 2;
    private static final float DEFAULT_FOCAL_TARGET_MM = 50f;
    private static final float MIN_FOCAL_TARGET_MM = 8f;
    private static final float MAX_FOCAL_TARGET_MM = 300f;

    private enum MeterState {
        READY,
        METERING,
        METERED,
        LOCKED
    }

    private enum MeterMode {
        APERTURE,
        SHUTTER,
        MANUAL
    }

    private final Handler handler = new Handler(Looper.getMainLooper());

    private FrameLayout root;
    private FrameLayout hudLayer;
    private FrameLayout blockerLayer;
    private FrameLayout modalLayer;
    private CameraPreviewView previewView;
    private MeterOverlayView overlayView;
    private CameraMeter cameraMeter;
    private LinearLayout leftPanel;
    private LinearLayout rightPanel;
    private LinearLayout meteringWindow;
    private LinearLayout rulerWindow;
    private View rail;
    private View railRule;
    private LinearLayout topBar;
    private TextView evShowButton;
    private TextView rulerShowButton;

    private TextView evValue;
    private TextView stateChip;
    private TextView isoButton;
    private TextView modeText;
    private TextView modeHint;
    private TextView comboAperture;
    private TextView comboShutter;
    private LinearLayout pairColumn;
    private final Paint textMeasure = new Paint(Paint.ANTI_ALIAS_FLAG);
    private TextView exactText;
    private TextView actionButton;
    private TextView nudgeUpButton;
    private TextView nudgeDownButton;
    private TextView calibrateButton;
    private TextView manualModeButton;
    private TextView apertureTitle;
    private TextView shutterTitle;
    private RulerView apertureRuler;
    private RulerView shutterRuler;
    private TextView rulerFooter;
    private CompensationScaleView compensationScale;
    private TextView compensationTitle;
    private TextView compensationValue;
    private TextView compensationPlusButton;
    private TextView compensationMinusButton;
    private TextView lensInfoValue;
    private TextView focalOffButton;
    private TextView focalLineButton;
    private TextView focalCropButton;
    private TextView focalHint;
    private EditText focalInput;
    private TextView landscapeButton;
    private TextView portraitButton;
    private TextView[] leftSlotButtons;
    private TextView[] rightSlotButtons;
    private TextView[] tapActionButtons;

    private boolean portraitUi;
    private int previewWidth;
    private int previewHeight;
    private int sensorOrientation = 90;
    private DisplayManager displayManager;
    private DisplayManager.DisplayListener displayListener;
    private float lensPhysicalMm;
    private float lensEquivalentMm;
    private float maxDigitalZoom = 1f;
    private int focalMode = FOCAL_OFF;
    private float focalTargetMm = DEFAULT_FOCAL_TARGET_MM;

    private MeterState state = MeterState.READY;
    private MeterMode mode = MeterMode.APERTURE;
    private int exposureCompThirds = 0;
    private int iso = 100;
    private double selectedAperture = MeterMath.APERTURES[MeterMath.DEFAULT_APERTURE_INDEX];
    private double selectedShutter = MeterMath.SHUTTERS[MeterMath.DEFAULT_SHUTTER_INDEX];
    private double ev100 = Double.NaN;
    private double calibrationEv;
    private MeterMath.ExposurePair pair;
    private CameraMeter.MeterSample lastSample;

    private boolean updatingRulers;
    private boolean pendingAutoLock;
    private boolean cameraReady;
    private boolean cameraStarted;
    private boolean resumed;
    private boolean shutdown;
    private String blockerType;
    private int panelTransparencyPercent = DEFAULT_PANEL_TRANSPARENCY;
    private int evFontScalePercent = DEFAULT_FONT_SCALE;
    private int rulerFontScalePercent = DEFAULT_FONT_SCALE;
    private int rulerSpanStops = DEFAULT_RULER_SPAN_STOPS;
    private int leftSlot = SLOT_METERING;
    private int rightSlot = SLOT_RULER;
    private int leftWidthDp = WINDOW_WIDTH_DP;
    private int rightWidthDp = SIDE_PANEL_WIDTH_DP;
    private int tapAction = TAP_LOCK;
    private final IdentityHashMap<TextView, Float> evBaseTextSizes =
            new IdentityHashMap<>();
    private final IdentityHashMap<TextView, Float> rulerBaseTextSizes =
            new IdentityHashMap<>();

    private final Runnable measureStartRunnable = new Runnable() {
        @Override
        public void run() {
            if (state == MeterState.METERING && cameraReady && !shutdown) {
                cameraMeter.measure();
            }
        }
    };

    private final Runnable measureUiTimeout = new Runnable() {
        @Override
        public void run() {
            if (state == MeterState.METERING) {
                state = MeterState.READY;
                pair = null;
                ev100 = Double.NaN;
                pendingAutoLock = false;
                hintOverride = "测光超时，请重新对准场景再试";
                refreshUi();
                cameraMeter.releaseAutoExposure();
            }
        }
    };

    private final Runnable cameraStartTimeout = new Runnable() {
        @Override
        public void run() {
            if (resumed && !cameraReady && "loading".equals(blockerType)) {
                cameraStarted = false;
                showErrorPanel("相机启动超时，可能被其他应用占用或系统相机服务响应缓慢");
            }
        }
    };

    private String hintOverride;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        loadPrefs();
        configureWindow();
        buildInterface();

        cameraMeter = new CameraMeter(this, previewView.getTextureView(), this);

        overlayView.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                onViewfinderTapped();
            }
        });

        if (!hasCameraPermission()) {
            showPermissionPanel();
        }
        refreshUi();
    }

    @Override
    protected void onResume() {
        super.onResume();
        resumed = true;
        registerDisplayListener();
        if (hasCameraPermission()) {
            if ("permission".equals(blockerType)) {
                hideBlocker();
            }
            if (!cameraStarted) {
                startCamera();
            }
        } else if (blockerType == null) {
            showPermissionPanel();
        }
    }

    @Override
    protected void onPause() {
        resumed = false;
        unregisterDisplayListener();
        handler.removeCallbacks(measureStartRunnable);
        handler.removeCallbacks(measureUiTimeout);
        handler.removeCallbacks(cameraStartTimeout);
        cameraStarted = false;
        cameraReady = false;
        if (cameraMeter != null) {
            cameraMeter.stop();
        }
        if (state != MeterState.READY) {
            state = MeterState.READY;
            pendingAutoLock = false;
            pair = null;
            ev100 = Double.NaN;
            lastSample = null;
            hintOverride = null;
        }
        hideBlocker();
        refreshUi();
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        shutdown = true;
        handler.removeCallbacksAndMessages(null);
        if (cameraMeter != null) {
            cameraMeter.shutdown();
        }
        super.onDestroy();
    }

    @Override
    public void onBackPressed() {
        if (modalLayer != null && modalLayer.getVisibility() == View.VISIBLE) {
            dismissModal();
            return;
        }
        super.onBackPressed();
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) {
            hideSystemUi();
        }
    }

    // ── Camera callbacks ───────────────────────────────────────────────────

    @Override
    public void onPreviewSize(int width, int height, int sensorOrientation) {
        previewWidth = width;
        previewHeight = height;
        this.sensorOrientation = sensorOrientation;
        updatePreviewGeometry();
    }

    @Override
    public void onLensInfo(float physicalFocalMm, float equivalentFocalMm,
                           float maxDigitalZoom) {
        lensPhysicalMm = physicalFocalMm;
        lensEquivalentMm = equivalentFocalMm;
        this.maxDigitalZoom = Math.max(1f, maxDigitalZoom);
        updateLensInfoLabel();
        applyFocalSettings();
    }

    @Override
    public void onCameraReady() {
        if (shutdown) {
            return;
        }
        cameraReady = true;
        cameraStarted = true;
        handler.removeCallbacks(cameraStartTimeout);
        if ("loading".equals(blockerType)) {
            hideBlocker();
        }
        refreshUi();
    }

    @Override
    public void onCameraError(String message) {
        cameraReady = false;
        cameraStarted = false;
        handler.removeCallbacks(cameraStartTimeout);
        state = MeterState.READY;
        pendingAutoLock = false;
        pair = null;
        ev100 = Double.NaN;
        lastSample = null;
        if (shutdown || !resumed) {
            return;
        }
        showErrorPanel(message);
        refreshUi();
    }

    @Override
    public void onMeterResult(CameraMeter.MeterSample sample) {
        handler.removeCallbacks(measureUiTimeout);
        if (shutdown || !resumed) {
            return;
        }
        if (sample == null || sample.exposure == null || !sample.exposure.isValid()) {
            onMeterFailed("相机返回的测光数据不完整");
            return;
        }
        lastSample = sample;
        try {
            ev100 = computeEvFromSample(sample);
            state = MeterState.METERED;
            hintOverride = null;
            pair = null;
            computePair();
            refreshUi();
            if (pair != null && !pair.withinLimits) {
                // The sidebar keeps only the short "超出标尺范围" note, so spell
                // out which limit was crossed here.
                toast(criticalWarning());
            }
            if (pendingAutoLock) {
                pendingAutoLock = false;
                lockExposureTriad();
            }
        } catch (RuntimeException e) {
            onMeterFailed("测光计算失败：" + e.getMessage());
        }
    }

    @Override
    public void onMeterFailed(String message) {
        handler.removeCallbacks(measureUiTimeout);
        if (shutdown) {
            return;
        }
        state = MeterState.READY;
        pendingAutoLock = false;
        pair = null;
        ev100 = Double.NaN;
        lastSample = null;
        hintOverride = message;
        refreshUi();
    }

    private void registerDisplayListener() {
        if (displayListener != null) {
            return;
        }
        displayManager = (DisplayManager) getSystemService(Context.DISPLAY_SERVICE);
        if (displayManager == null) {
            return;
        }
        displayListener = new DisplayManager.DisplayListener() {
            @Override
            public void onDisplayAdded(int displayId) {
            }

            @Override
            public void onDisplayRemoved(int displayId) {
            }

            @Override
            public void onDisplayChanged(int displayId) {
                // Flipping the phone between the two landscape (or the two
                // portrait) orientations changes the display rotation without
                // recreating the activity; the viewfinder must follow the new
                // window orientation.
                if (displayId == Display.DEFAULT_DISPLAY) {
                    updatePreviewGeometry();
                }
            }
        };
        displayManager.registerDisplayListener(displayListener, handler);
    }

    private void unregisterDisplayListener() {
        if (displayManager != null && displayListener != null) {
            displayManager.unregisterDisplayListener(displayListener);
        }
        displayListener = null;
    }

    private void updatePreviewGeometry() {
        if (previewView == null || previewWidth <= 0 || previewHeight <= 0) {
            return;
        }
        // TextureView already shows the camera buffer rotated clockwise by
        // the sensor orientation (the platform applies the stream's buffer
        // transform); only the display rotation is left to compensate. The
        // display rotation, not the gravity sensor, defines which way is up
        // for the viewfinder, so a landscape HUD always shows a landscape
        // preview and a portrait HUD a portrait one.
        previewView.setFrame(previewWidth, previewHeight,
                sensorOrientation, displayRotationDegrees());
    }

    private int displayRotationDegrees() {
        int rotation = getWindowManager().getDefaultDisplay().getRotation();
        if (rotation == android.view.Surface.ROTATION_90) {
            return 90;
        }
        if (rotation == android.view.Surface.ROTATION_180) {
            return 180;
        }
        if (rotation == android.view.Surface.ROTATION_270) {
            return 270;
        }
        return 0;
    }

    private void updateLensInfoLabel() {
        if (lensInfoValue == null) {
            return;
        }
        if (lensPhysicalMm <= 0f) {
            lensInfoValue.setText("等待相机返回镜头参数…");
            lensInfoValue.setTextColor(Ui.TEXT_FAINT);
            return;
        }
        String physical = String.format(Locale.US, "物理 %.2f mm", lensPhysicalMm);
        if (lensEquivalentMm > 0.1f) {
            lensInfoValue.setText(String.format(Locale.US,
                    "%s  ·  等效 %.0f mm", physical, lensEquivalentMm));
            lensInfoValue.setTextColor(Ui.TEXT);
        } else {
            lensInfoValue.setText(physical + "  ·  该机型未提供传感器尺寸");
            lensInfoValue.setTextColor(Ui.AMBER_WARN);
        }
    }

    private void applyFocalSettings() {
        if (overlayView == null) {
            return;
        }
        boolean hasLens = lensEquivalentMm > 0.1f;
        float target = clampFocalTarget(focalTargetMm);
        focalTargetMm = target;

        if (!hasLens || focalMode == FOCAL_OFF) {
            if (overlayView != null) {
                overlayView.setFocalGuide(false, 1f, "");
            }
            if (cameraMeter != null) {
                cameraMeter.setCropZoom(1f);
            }
            refreshFocalUi();
            return;
        }

        if (focalMode == FOCAL_LINE) {
            if (cameraMeter != null) {
                cameraMeter.setCropZoom(1f);
            }
            float fraction = lensEquivalentMm / Math.max(target, lensEquivalentMm);
            overlayView.setFocalGuide(true, fraction,
                    String.format(Locale.US, "%.0f mm", target));
        } else if (focalMode == FOCAL_CROP) {
            overlayView.setFocalGuide(false, 1f, "");
            float zoom = target / lensEquivalentMm;
            zoom = Math.max(1f, Math.min(zoom, Math.max(1f, maxDigitalZoom)));
            if (cameraMeter != null) {
                cameraMeter.setCropZoom(zoom);
            }
        } else {
            overlayView.setFocalGuide(false, 1f, "");
            if (cameraMeter != null) {
                cameraMeter.setCropZoom(1f);
            }
        }
        refreshFocalUi();
    }

    private float clampFocalTarget(float value) {
        if (!Float.isFinite(value)) {
            return DEFAULT_FOCAL_TARGET_MM;
        }
        return Math.max(MIN_FOCAL_TARGET_MM, Math.min(MAX_FOCAL_TARGET_MM, value));
    }

    private void refreshFocalUi() {
        if (focalOffButton == null) {
            return;
        }
        styleChoiceButton(focalOffButton, focalMode == FOCAL_OFF);
        styleChoiceButton(focalLineButton, focalMode == FOCAL_LINE);
        styleChoiceButton(focalCropButton, focalMode == FOCAL_CROP);
        if (landscapeButton != null) {
            styleChoiceButton(landscapeButton, !portraitUi);
            styleChoiceButton(portraitButton, portraitUi);
        }
        if (focalHint != null) {
            focalHint.setText(focalHintText());
            focalHint.setTextColor(focalHintColor());
        }
        updateLensInfoLabel();
    }

    private String focalHintText() {
        if (lensEquivalentMm <= 0.1f) {
            return "等待镜头焦距信息；读取到后框线/裁切才会生效。";
        }
        if (focalTargetMm <= lensEquivalentMm + 0.2f) {
            return String.format(Locale.US,
                    "当前镜头等效 %.0f mm；目标需大于该值才能取更窄的视角。",
                    lensEquivalentMm);
        }
        if (focalMode == FOCAL_LINE) {
            return String.format(Locale.US,
                    "画面中央框出约 %.0f mm 等效视角；不裁切画面。", focalTargetMm);
        }
        if (focalMode == FOCAL_CROP) {
            float maxTarget = lensEquivalentMm * Math.max(1f, maxDigitalZoom);
            if (focalTargetMm > maxTarget + 0.5f) {
                return String.format(Locale.US,
                        "目标超出镜头数码变焦上限，将限制在约 %.0f mm。", maxTarget);
            }
            return String.format(Locale.US,
                    "实时裁切到约 %.0f mm 等效视角；测光同步使用裁切画面。", focalTargetMm);
        }
        return "关闭时显示镜头完整视角；选择框线或裁切后生效。";
    }

    private int focalHintColor() {
        if (lensEquivalentMm <= 0.1f) {
            return Ui.TEXT_FAINT;
        }
        if (focalTargetMm <= lensEquivalentMm + 0.2f) {
            return Ui.AMBER_WARN;
        }
        return Ui.TEXT_DIM;
    }

    private void setFocalMode(int mode) {
        if (mode != FOCAL_OFF && mode != FOCAL_LINE && mode != FOCAL_CROP) {
            return;
        }
        focalMode = mode;
        getPreferences().edit().putInt(KEY_FOCAL_MODE, focalMode).apply();
        applyFocalSettings();
    }

    private void applyFocalTargetFromInput() {
        if (focalInput == null) {
            return;
        }
        String raw = focalInput.getText().toString().trim().replace(',', '.');
        if (raw.isEmpty()) {
            focalInput.setText(String.format(Locale.US, "%.0f", focalTargetMm));
            return;
        }
        try {
            float value = Float.parseFloat(raw);
            focalTargetMm = clampFocalTarget(value);
        } catch (NumberFormatException e) {
            toast("请输入有效的焦距数字");
            focalInput.setText(String.format(Locale.US, "%.0f", focalTargetMm));
            return;
        }
        focalInput.setText(String.format(Locale.US, "%.0f", focalTargetMm));
        focalInput.clearFocus();
        getPreferences().edit().putFloat(KEY_FOCAL_TARGET_MM, focalTargetMm).apply();
        applyFocalSettings();
    }

    private void updateFocalInputText() {
        if (focalInput != null) {
            focalInput.setText(String.format(Locale.US, "%.0f", focalTargetMm));
            focalInput.setSelection(focalInput.getText().length());
        }
    }

    private void styleChoiceButton(TextView view, boolean selected) {
        if (view == null) {
            return;
        }
        view.setTextColor(selected ? 0xFF141414 : Ui.TEXT_DIM);
        view.setBackground(Ui.ripple(this,
                selected ? Ui.ACCENT : 0x14FFFFFF, 7,
                selected ? Ui.ACCENT : 0x28FFFFFF, 0.8f));
    }

    private void switchUiOrientation(boolean portrait) {
        if (portraitUi == portrait) {
            return;
        }
        portraitUi = portrait;
        getPreferences().edit().putBoolean(KEY_UI_PORTRAIT, portrait).apply();
        dismissModal();
        setRequestedOrientation(portrait
                ? ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
                : ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE);
        handler.postDelayed(new Runnable() {
            @Override
            public void run() {
                recreate();
            }
        }, 80);
    }

    private double computeEvFromSample(CameraMeter.MeterSample sample) {
        return MeterMath.computeEv100(
                sample.exposure.aperture,
                sample.exposure.exposureNs,
                sample.exposure.iso,
                sample.luma.meanLinear,
                calibrationEv);
    }

    /** EV100 represented by the user's manual aperture/shutter at the current ISO. */
    private double userManualEv100() {
        double pairEv = MeterMath.log2(
                selectedAperture * selectedAperture / selectedShutter);
        return pairEv - MeterMath.log2(iso / 100.0);
    }

    /** Positive means the manual pair is brighter than the measured scene. */
    private double manualExposureDifference() {
        if (Double.isNaN(ev100)) {
            return Double.NaN;
        }
        return userManualEv100() - ev100;
    }

    /** Third-stop amount for the slim rail readout, e.g. "0.0" or "+1.3". */
    private String formatCompensationValue(double ev) {
        if (!Double.isFinite(ev)) {
            return "--";
        }
        if (Math.abs(ev) < 0.05) {
            return "0.0";
        }
        return String.format(Locale.US, "%+.1f", ev);
    }

    private String formatCompensationValue(int thirds) {
        return formatCompensationValue(thirds / 3.0);
    }

    private void refreshCompensationRow(boolean editable) {
        if (compensationScale == null) {
            return;
        }
        boolean compButtonsEnabled = editable && mode != MeterMode.MANUAL;
        styleCompensationButton(compensationPlusButton, compButtonsEnabled);
        styleCompensationButton(compensationMinusButton, compButtonsEnabled);

        if (mode == MeterMode.MANUAL) {
            compensationTitle.setText("曝光偏差");
            double difference = manualExposureDifference();
            if (Double.isNaN(difference)) {
                compensationValue.setText("--");
                compensationValue.setTextColor(Ui.TEXT_FAINT);
                compensationScale.setShowMarker(false);
                compensationScale.setValue(0f);
                compensationScale.setContentDescription("曝光偏差，等待测光");
            } else {
                String label = formatCompensationValue(difference);
                compensationValue.setText(label);
                compensationValue.setTextColor(Math.abs(difference) < 0.05
                        ? Ui.TEXT_DIM : (difference < 0 ? 0xFFFF9A6A : Ui.ACCENT));
                compensationScale.setShowMarker(true);
                compensationScale.setValue((float) Math.max(-3, Math.min(3, difference)));
                compensationScale.setContentDescription("手动曝光偏差 " + label + " EV");
            }
        } else {
            compensationTitle.setText("曝光补偿");
            String label = formatCompensationValue(exposureCompThirds);
            compensationValue.setText(label);
            compensationValue.setTextColor(exposureCompThirds == 0
                    ? Ui.TEXT_DIM : Ui.ACCENT);
            compensationScale.setShowMarker(true);
            compensationScale.setValue(exposureCompThirds / 3f);
            compensationScale.setContentDescription("曝光补偿 " + label);
        }
    }

    // ── Meter state machine ────────────────────────────────────────────────

    private void startMetering(boolean autoLockAfterReading) {
        if (!cameraReady || state == MeterState.METERING) {
            toast(cameraReady ? "正在测光，请稍候" : "相机尚未就绪");
            return;
        }
        pendingAutoLock = autoLockAfterReading;
        state = MeterState.METERING;
        hintOverride = null;
        pair = null;
        ev100 = Double.NaN;
        lastSample = null;
        refreshUi();

        // Let auto exposure breathe for a few frames before asking CameraMeter
        // to lock it. This makes repeat readings reflect the current scene.
        cameraMeter.releaseAutoExposure();
        handler.removeCallbacks(measureStartRunnable);
        handler.postDelayed(measureStartRunnable, 480);
        handler.removeCallbacks(measureUiTimeout);
        handler.postDelayed(measureUiTimeout, 3600);
    }

    private void onViewfinderTapped() {
        if (!cameraReady || tapAction == TAP_NONE) {
            return;
        }
        if (tapAction == TAP_REMETER) {
            // The viewfinder is the shutter-release of this meter: every tap runs
            // a fresh single-shot reading, and nothing is ever locked.
            remeterFromTap();
            return;
        }
        if (state == MeterState.LOCKED) {
            toast("曝光已锁定，点「重新测光」开始新的测光");
            return;
        }
        if (state == MeterState.METERING) {
            return;
        }
        if (state == MeterState.METERED) {
            lockExposureTriad();
            return;
        }
        // One tap from ready: meter and directly lock all three values.
        startMetering(true);
    }

    private void lockExposureTriad() {
        if (state != MeterState.METERED || Double.isNaN(ev100)) {
            return;
        }
        if (mode != MeterMode.MANUAL && pair == null) {
            return;
        }
        state = MeterState.LOCKED;
        pendingAutoLock = false;
        hintOverride = null;
        overlayView.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
        refreshUi();
    }

    private double compensatedEv100() {
        return ev100 + exposureCompThirds / 3.0;
    }

    private void computePair() {
        if (Double.isNaN(ev100) || mode == MeterMode.MANUAL) {
            pair = null;
            updateRulerPositions();
            return;
        }
        double targetEv = compensatedEv100();
        if (mode == MeterMode.APERTURE) {
            pair = MeterMath.solveAperturePriority(targetEv, iso, selectedAperture);
            selectedShutter = pair.shutter;
        } else {
            pair = MeterMath.solveShutterPriority(targetEv, iso, selectedShutter);
            selectedAperture = pair.aperture;
        }
        updateRulerPositions();
    }

    private void recomputeAfterParameterChange() {
        if (!Double.isNaN(ev100) && mode != MeterMode.MANUAL) {
            computePair();
        } else {
            pair = null;
            updateRulerPositions();
        }
    }

    private void updateRulerPositions() {
        boolean apertureUserValue = mode != MeterMode.SHUTTER;
        boolean shutterUserValue = mode != MeterMode.APERTURE;
        updatingRulers = true;
        apertureRuler.setSelectedIndex(
                MeterMath.apertureIndex(selectedAperture), apertureUserValue, false);
        shutterRuler.setSelectedIndex(
                MeterMath.shutterIndex(selectedShutter), shutterUserValue, false);
        updatingRulers = false;
    }

    private void onApertureRulerChanged(int index, double value) {
        if (updatingRulers || state == MeterState.LOCKED || state == MeterState.METERING) {
            return;
        }
        selectedAperture = value;
        if (mode != MeterMode.MANUAL) {
            mode = MeterMode.APERTURE;
        }
        hintOverride = null;
        recomputeAfterParameterChange();
        refreshUi();
    }

    private void onShutterRulerChanged(int index, double value) {
        if (updatingRulers || state == MeterState.LOCKED || state == MeterState.METERING) {
            return;
        }
        selectedShutter = value;
        if (mode != MeterMode.MANUAL) {
            mode = MeterMode.SHUTTER;
        }
        hintOverride = null;
        recomputeAfterParameterChange();
        refreshUi();
    }

    private void setIso(int newIso) {
        if (state == MeterState.LOCKED || state == MeterState.METERING) {
            return;
        }
        iso = newIso;
        getPreferences().edit().putInt(KEY_ISO, iso).apply();
        recomputeAfterParameterChange();
        refreshUi();
    }

    private void selectMode(MeterMode next) {
        if (!cameraReady
                || state == MeterState.LOCKED
                || state == MeterState.METERING
                || mode == next) {
            return;
        }
        mode = next;
        pair = null;
        recomputeAfterParameterChange();
        refreshUi();
    }

    private void adjustExposureCompensation(int deltaThirds) {
        if (!cameraReady
                || mode == MeterMode.MANUAL
                || state == MeterState.LOCKED
                || state == MeterState.METERING) {
            return;
        }
        int next = Math.max(-MAX_COMPENSATION_THIRDS,
                Math.min(MAX_COMPENSATION_THIRDS,
                        exposureCompThirds + deltaThirds));
        if (next == exposureCompThirds) {
            return;
        }
        exposureCompThirds = next;
        recomputeAfterParameterChange();
        refreshUi();
        overlayView.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
    }

    private void retryCamera() {
        hideBlocker();
        handler.removeCallbacks(cameraStartTimeout);
        cameraReady = false;
        cameraStarted = false;
        showLoadingPanel("正在重新启动相机");
        if (cameraMeter != null) {
            cameraMeter.stop();
        }
        handler.postDelayed(new Runnable() {
            @Override
            public void run() {
                if (!resumed || shutdown) {
                    return;
                }
                cameraStarted = true;
                cameraMeter.start();
                handler.removeCallbacks(cameraStartTimeout);
                handler.postDelayed(cameraStartTimeout, 6500);
            }
        }, 350);
        refreshUi();
    }

    // ── UI: structural build ───────────────────────────────────────────────

    private void buildInterface() {
        root = new FrameLayout(this);
        root.setBackgroundColor(Ui.BG);
        setContentView(root);

        previewView = new CameraPreviewView(this);
        FrameLayout.LayoutParams previewParams = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
                Gravity.CENTER);
        root.addView(previewView, previewParams);

        BackdropView backdrop = new BackdropView(this);
        root.addView(backdrop, fullParams());

        overlayView = new MeterOverlayView(this);
        overlayView.setContentDescription("取景画面，轻点可锁定曝光");
        previewView.setOnDisplayRectChangedListener(
                new CameraPreviewView.OnDisplayRectChangedListener() {
                    @Override
                    public void onDisplayRectChanged(RectF rect) {
                        overlayView.setCameraBounds(rect);
                    }
                });
        root.addView(overlayView, fullParams());

        hudLayer = new FrameLayout(this);
        root.addView(hudLayer, fullParams());
        buildLeftPanel();
        buildRightPanel();
        buildPanelRestoreButtons();
        // Added last so the brand row keeps drawing over the docked sidebar's
        // header strip.
        buildTopBar();
        applyPanelPlacement();
        // Snapshot per window: both can be docked to either sidebar, and the
        // narrow compensation rail keeps its fixed type size.
        captureTextSizes(meteringWindow, evBaseTextSizes);
        captureTextSizes(rulerWindow, rulerBaseTextSizes);
        applyAllDisplaySettings();

        blockerLayer = new FrameLayout(this);
        blockerLayer.setVisibility(View.GONE);
        blockerLayer.setClickable(true);
        blockerLayer.setFocusable(true);
        root.addView(blockerLayer, fullParams());

        modalLayer = new FrameLayout(this);
        modalLayer.setVisibility(View.GONE);
        modalLayer.setClickable(true);
        modalLayer.setFocusable(true);
        modalLayer.setBackgroundColor(0xB8000000);
        modalLayer.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                dismissModal();
            }
        });
        root.addView(modalLayer, fullParams());

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            root.setOnApplyWindowInsetsListener(new View.OnApplyWindowInsetsListener() {
                @Override
                public WindowInsets onApplyWindowInsets(View v, WindowInsets insets) {
                    DisplayCutout cutout = insets.getDisplayCutout();
                    if (cutout != null) {
                        hudLayer.setPadding(
                                cutout.getSafeInsetLeft(),
                                cutout.getSafeInsetTop(),
                                cutout.getSafeInsetRight(),
                                cutout.getSafeInsetBottom());
                    }
                    return insets;
                }
            });
        }
    }

    private void buildTopBar() {
        topBar = new LinearLayout(this);
        topBar.setOrientation(LinearLayout.HORIZONTAL);
        topBar.setGravity(Gravity.CENTER_VERTICAL);
        topBar.setClickable(true);
        topBar.setOnClickListener(noOp);
        FrameLayout.LayoutParams params = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(38), Gravity.TOP);
        params.setMargins(dp(portraitUi ? 12 : 16), dp(portraitUi ? 10 : 12),
                dp(portraitUi ? 12 : 16), 0);
        hudLayer.addView(topBar, params);

        LinearLayout brand = new LinearLayout(this);
        brand.setOrientation(LinearLayout.HORIZONTAL);
        brand.setGravity(Gravity.CENTER_VERTICAL);

        View dot = new View(this);
        GradientDrawable dotShape = new GradientDrawable();
        dotShape.setShape(GradientDrawable.OVAL);
        dotShape.setColor(Ui.ACCENT);
        dot.setBackground(dotShape);
        LinearLayout.LayoutParams dotParams = new LinearLayout.LayoutParams(dp(6), dp(6));
        dotParams.setMargins(0, dp(2), dp(9), 0);
        brand.addView(dot, dotParams);

        LinearLayout names = new LinearLayout(this);
        names.setOrientation(LinearLayout.VERTICAL);
        TextView name = Ui.label(this, "光尺", 15f, Ui.TEXT);
        name.setTypeface(Ui.MEDIUM);
        name.setLetterSpacing(0.14f);
        name.setIncludeFontPadding(false);
        TextView subtitle = Ui.label(this, "LUMA RULER", 6.9f, Ui.TEXT_DIM);
        subtitle.setLetterSpacing(0.15f);
        subtitle.setIncludeFontPadding(false);
        subtitle.setSingleLine(true);
        subtitle.setEllipsize(android.text.TextUtils.TruncateAt.END);
        names.addView(name);
        names.addView(subtitle, topMargin(2));
        brand.addView(names);
        topBar.addView(brand, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView averageChip = Ui.chip(this, "全画面平均", Ui.TEXT_DIM, 0x1AFFFFFF);
        topBar.addView(averageChip);

        TextView settingsButton = Ui.label(this, "设置", 9.5f, Ui.TEXT);
        settingsButton.setTypeface(Ui.MEDIUM);
        settingsButton.setGravity(Gravity.CENTER);
        settingsButton.setContentDescription("打开显示与字号设置");
        settingsButton.setMinWidth(dp(48));
        settingsButton.setMinHeight(dp(30));
        Ui.padding(settingsButton, 10, 5, 10, 5);
        settingsButton.setBackground(Ui.ripple(this, 0x1AFFFFFF, 18,
                0x2EFFFFFF, 0.7f));
        settingsButton.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                openSettingsSheet();
            }
        });
        LinearLayout.LayoutParams settingsParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(30));
        settingsParams.setMargins(dp(8), 0, 0, 0);
        topBar.addView(settingsButton, settingsParams);

        calibrateButton = Ui.label(this, "校准", 9.5f, Ui.TEXT);
        calibrateButton.setTypeface(Ui.MEDIUM);
        calibrateButton.setGravity(Gravity.CENTER);
        calibrateButton.setMinWidth(dp(48));
        calibrateButton.setMinHeight(dp(30));
        Ui.padding(calibrateButton, 10, 5, 10, 5);
        calibrateButton.setBackground(Ui.ripple(this, 0x1AFFFFFF, 18,
                0x2EFFFFFF, 0.7f));
        calibrateButton.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                openCalibrationSheet();
            }
        });
        LinearLayout.LayoutParams calParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(30));
        calParams.setMargins(dp(8), 0, 0, 0);
        topBar.addView(calibrateButton, calParams);
    }

    /**
     * Left sidebar: the compensation rail docked at the screen edge, the
     * hairline that separates it from the window, and the window frame that
     * {@link #applyPanelPlacement()} fills with either the metering or the
     * ruler panel. Both halves hug the left edge with no gap, margin or shadow.
     */
    private void buildLeftPanel() {
        leftPanel = new LinearLayout(this);
        leftPanel.setOrientation(LinearLayout.HORIZONTAL);
        leftPanel.setBackground(Ui.sidebarBackground(this, 0xFF141619, 0x2AFFFFFF, 0.8f));
        leftPanel.setClickable(true);
        leftPanel.setOnClickListener(noOp);
        FrameLayout.LayoutParams params = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                portraitUi ? ViewGroup.LayoutParams.WRAP_CONTENT
                        : ViewGroup.LayoutParams.MATCH_PARENT,
                portraitUi ? Gravity.START | Gravity.BOTTOM : Gravity.START);
        hudLayer.addView(leftPanel, params);

        rail = buildCompensationRail();
        leftPanel.addView(rail, railParams());

        railRule = hairline();
        leftPanel.addView(railRule, hairlineParams());

        meteringWindow = new LinearLayout(this);
        meteringWindow.setOrientation(LinearLayout.VERTICAL);
        meteringWindow.setClickable(true);
        meteringWindow.setOnClickListener(noOp);
        meteringWindow.setContentDescription("测光窗口");
        Ui.padding(meteringWindow, 6, 2, 6, 4);
        buildMeteringWindow(meteringWindow);

        rulerWindow = new LinearLayout(this);
        rulerWindow.setOrientation(LinearLayout.VERTICAL);
        rulerWindow.setClickable(true);
        rulerWindow.setOnClickListener(noOp);
        rulerWindow.setContentDescription("曝光标尺");
        Ui.padding(rulerWindow, 6, 2, 3, 4);
        buildRulerPanel(rulerWindow);
    }

    private View hairline() {
        View line = new View(this);
        line.setBackgroundColor(0x1AFFFFFF);
        return line;
    }

    private LinearLayout.LayoutParams hairlineParams() {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                Math.max(1, dp(0.8f)), ViewGroup.LayoutParams.MATCH_PARENT);
        params.setMargins(0, dp(panelTopInsetDp() + 2), 0, dp(2));
        return params;
    }

    private LinearLayout.LayoutParams railParams() {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                dp(RAIL_WIDTH_DP), ViewGroup.LayoutParams.MATCH_PARENT);
        params.setMargins(0, dp(panelTopInsetDp()), 0, 0);
        return params;
    }

    /**
     * Landscape insets the brand row horizontally past both docked panels, so the
     * sidebar content can start at the very top edge on any aspect ratio. Portrait
     * still runs the brand row across the screen and keeps the old clearance.
     */
    private int panelTopInsetDp() {
        return portraitUi ? TOP_INSET_DP : 0;
    }

    /** A window fills its sidebar column in landscape and wraps in portrait. */
    private LinearLayout.LayoutParams windowParams(boolean leftSide, int content) {
        int height;
        if (content == SLOT_RULER) {
            height = portraitUi ? dp(RULER_WINDOW_HEIGHT_DP)
                    : ViewGroup.LayoutParams.MATCH_PARENT;
        } else {
            height = portraitUi ? ViewGroup.LayoutParams.WRAP_CONTENT
                    : ViewGroup.LayoutParams.MATCH_PARENT;
        }
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                dp(sidebarWidth(leftSide)), height);
        params.setMargins(0, dp(panelTopInsetDp()), 0, 0);
        return params;
    }

    /**
     * Move each panel between the two sidebar slots. The compensation rail never
     * moves, so an empty left slot leaves the sidebar open as a
     * compensation-only strip.
     */
    private void applyPanelPlacement() {
        if (leftPanel == null) {
            return;
        }
        detach(meteringWindow);
        detach(rulerWindow);
        if (leftSlot == SLOT_METERING) {
            leftPanel.addView(meteringWindow, windowParams(true, SLOT_METERING));
        } else if (leftSlot == SLOT_RULER) {
            leftPanel.addView(rulerWindow, windowParams(true, SLOT_RULER));
        }
        if (rightSlot == SLOT_METERING) {
            rightPanel.addView(meteringWindow, windowParams(false, SLOT_METERING));
        } else if (rightSlot == SLOT_RULER) {
            rightPanel.addView(rulerWindow, windowParams(false, SLOT_RULER));
        }

        railRule.setVisibility(leftSlot == SLOT_NONE ? View.GONE : View.VISIBLE);
        rightPanel.setVisibility(rightSlot == SLOT_NONE ? View.GONE : View.VISIBLE);
        evShowButton.setVisibility(leftSlot == SLOT_METERING || rightSlot == SLOT_METERING
                ? View.GONE : View.VISIBLE);
        rulerShowButton.setVisibility(leftSlot == SLOT_RULER || rightSlot == SLOT_RULER
                ? View.GONE : View.VISIBLE);
        refreshTopBarInset();
        hudLayer.requestLayout();
    }

    private void detach(View view) {
        if (view != null && view.getParent() instanceof ViewGroup) {
            ((ViewGroup) view.getParent()).removeView(view);
        }
    }

    private void hideMeteringWindow() {
        if (leftSlot == SLOT_METERING) {
            setSlotContent(true, SLOT_NONE);
        } else if (rightSlot == SLOT_METERING) {
            setSlotContent(false, SLOT_NONE);
        }
    }

    private void hideRulerWindow() {
        if (leftSlot == SLOT_RULER) {
            setSlotContent(true, SLOT_NONE);
        } else if (rightSlot == SLOT_RULER) {
            setSlotContent(false, SLOT_NONE);
        }
    }

    /** Keep the brand row clear of whatever the sidebars are holding. */
    private void refreshTopBarInset() {
        if (topBar == null) {
            return;
        }
        FrameLayout.LayoutParams params =
                (FrameLayout.LayoutParams) topBar.getLayoutParams();
        int leftInset = portraitUi ? dp(12) : dp(RAIL_WIDTH_DP + 4);
        if (!portraitUi && leftSlot != SLOT_NONE) {
            leftInset = dp(RAIL_WIDTH_DP + 4 + leftWidthDp);
        }
        int rightInset = dp(portraitUi ? 12 : 16);
        if (rightSlot != SLOT_NONE) {
            rightInset = dp(rightWidthDp + (portraitUi ? 12 : 16));
        }
        params.setMargins(leftInset, params.topMargin, rightInset, params.bottomMargin);
        topBar.setLayoutParams(params);
    }

    /**
     * Assign a window to a sidebar. If the opposite side already shows it, that
     * side takes over the other window instead, so a re-assignment never makes
     * a panel disappear.
     */
    private void setSlotContent(boolean leftSide, int content) {
        int other = content == SLOT_METERING ? SLOT_RULER : SLOT_METERING;
        if (leftSide) {
            leftSlot = content;
            if (content != SLOT_NONE && rightSlot == content) {
                rightSlot = other;
            }
        } else {
            rightSlot = content;
            if (content != SLOT_NONE && leftSlot == content) {
                leftSlot = other;
            }
        }
        persistSlotPrefs();
        applyPanelPlacement();
        refreshSlotChoiceUi();
    }

    /** Restore a hidden panel to the first sidebar that has no content. */
    private void showWindow(int content) {
        if (leftSlot == content) {
            return;
        }
        if (rightSlot == content) {
            setSlotContent(true, content);
            return;
        }
        if (leftSlot == SLOT_NONE) {
            setSlotContent(true, content);
        } else {
            setSlotContent(false, content);
        }
    }

    private void persistSlotPrefs() {
        getPreferences().edit()
                .putInt(KEY_LEFT_SLOT, leftSlot)
                .putInt(KEY_RIGHT_SLOT, rightSlot)
                .apply();
    }

    private void refreshSlotChoiceUi() {
        if (leftSlotButtons != null) {
            styleSlotChoices(leftSlotButtons, leftSlot);
        }
        if (rightSlotButtons != null) {
            styleSlotChoices(rightSlotButtons, rightSlot);
        }
    }

    /** Receives the index of the button the user picked in a choice row. */
    private interface ChoiceListener {
        void onChosen(int index);
    }

    /**
     * A labelled row of mutually exclusive buttons, used for the two sidebar
     * slots and for the viewfinder tap action. The buttons are returned so the
     * caller can restyle them whenever the stored value changes.
     */
    private TextView[] addChoiceRow(LinearLayout parent, String labelText,
                                    String[] labels, int labelWidthDp,
                                    final ChoiceListener listener) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        TextView label = Ui.label(this, labelText, 8.6f, Ui.TEXT);
        label.setTypeface(Ui.MEDIUM);
        row.addView(label, new LinearLayout.LayoutParams(
                dp(labelWidthDp), ViewGroup.LayoutParams.WRAP_CONTENT));

        TextView[] buttons = new TextView[labels.length];
        for (int i = 0; i < labels.length; i++) {
            final int index = i;
            TextView button = Ui.label(this, labels[i], 8.0f, Ui.TEXT_DIM);
            button.setTypeface(Ui.MEDIUM);
            button.setGravity(Gravity.CENTER);
            button.setSingleLine(true);
            button.setIncludeFontPadding(false);
            button.setContentDescription(labelText + "：" + labels[i]);
            Ui.padding(button, 4, 2, 4, 2);
            button.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    listener.onChosen(index);
                }
            });
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                    0, dp(28), 1f);
            params.setMargins(i == 0 ? dp(4) : dp(5), 0, 0, 0);
            row.addView(button, params);
            buttons[i] = button;
        }
        parent.addView(row, blockTopMargin(3));
        return buttons;
    }

    private void setTapAction(int action) {
        if (action < TAP_NONE || action > TAP_REMETER) {
            action = TAP_LOCK;
        }
        if (action == tapAction) {
            return;
        }
        tapAction = action;
        getPreferences().edit()
                .putInt(KEY_TAP_ACTION, action)
                .putBoolean(KEY_TAP_TO_LOCK, action == TAP_LOCK)
                .apply();
        if (action != TAP_LOCK && state == MeterState.LOCKED) {
            // The lock was reached through the viewfinder; without it as an exit
            // the frozen HUD could never be released again.
            startMetering(false);
        }
        refreshUi();
        refreshTapChoiceUi();
    }

    /** Reading the viewfinder again, i.e. exactly what the action button does. */
    private void remeterFromTap() {
        if (state == MeterState.METERING) {
            return;
        }
        startMetering(false);
    }

    private int readTapAction(SharedPreferences prefs) {
        int stored = prefs.getInt(KEY_TAP_ACTION, -1);
        if (stored >= TAP_NONE && stored <= TAP_REMETER) {
            return stored;
        }
        // Versions before 1.6.0 only stored an on/off flag for tap-to-lock.
        return prefs.getBoolean(KEY_TAP_TO_LOCK, true) ? TAP_LOCK : TAP_NONE;
    }

    private void refreshTapChoiceUi() {
        if (tapActionButtons != null) {
            styleSlotChoices(tapActionButtons, tapAction);
        }
    }

    private void styleSlotChoices(TextView[] buttons, int content) {
        for (int i = 0; i < buttons.length; i++) {
            boolean selected = i == content;
            buttons[i].setTextColor(selected ? 0xFF141414 : Ui.TEXT_DIM);
            buttons[i].setBackground(Ui.ripple(this,
                    selected ? Ui.ACCENT : 0x14FFFFFF, 17,
                    selected ? Ui.ACCENT : 0x2CFFFFFF, 0.8f));
        }
    }

    /** Vertical exposure-compensation rail: +3 at the top, -3 at the bottom. */
    private LinearLayout buildCompensationRail() {
        LinearLayout rail = new LinearLayout(this);
        rail.setOrientation(LinearLayout.VERTICAL);
        rail.setGravity(Gravity.CENTER_HORIZONTAL);
        rail.setPadding(0, dp(3), 0, dp(6));

        compensationTitle = Ui.label(this, "补偿", 6.2f, Ui.TEXT_FAINT);
        compensationTitle.setLetterSpacing(0.06f);
        compensationTitle.setTypeface(Ui.MEDIUM);
        compensationTitle.setGravity(Gravity.CENTER);
        compensationTitle.setIncludeFontPadding(false);
        rail.addView(compensationTitle, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        compensationValue = Ui.label(this, "0.0", 8.0f, Ui.TEXT_DIM);
        compensationValue.setTypeface(Ui.MEDIUM);
        compensationValue.setFontFeatureSettings("'tnum'");
        compensationValue.setGravity(Gravity.CENTER);
        compensationValue.setIncludeFontPadding(false);
        rail.addView(compensationValue, topMargin(1));

        compensationPlusButton = makeCompensationButton(
                "▲", "曝光补偿增加三分之一档");
        compensationPlusButton.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                adjustExposureCompensation(1);
            }
        });
        LinearLayout.LayoutParams plusParams = new LinearLayout.LayoutParams(dp(24), dp(20));
        plusParams.setMargins(0, dp(3), 0, 0);
        rail.addView(compensationPlusButton, plusParams);

        compensationScale = new CompensationScaleView(this);
        compensationScale.setVertical(true);
        compensationScale.setCompact(true);
        compensationScale.setStemHalfLengthPx(0f);
        compensationScale.setContentDescription("曝光补偿 0 EV");
        // Landscape docks a full-height rail, so the scale simply takes whatever
        // the labels and keys leave over and always reaches both screen edges.
        // A weight in the wrap-height portrait sidebar would collapse it instead.
        LinearLayout.LayoutParams scaleParams = portraitUi
                ? new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                        dp(PORTRAIT_RAIL_SCALE_HEIGHT_DP))
                : new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                        0, 1f);
        scaleParams.setMargins(0, dp(4), 0, dp(4));
        rail.addView(compensationScale, scaleParams);

        compensationMinusButton = makeCompensationButton(
                "▼", "曝光补偿减少三分之一档");
        compensationMinusButton.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                adjustExposureCompensation(-1);
            }
        });
        rail.addView(compensationMinusButton, new LinearLayout.LayoutParams(dp(24), dp(20)));

        return rail;
    }

    /**
     * The metering window: a header line, then mode ("档位"), aperture, shutter,
     * EV and ISO stacked top to bottom, the pairing readout and the meter
     * action. The window itself moves between sidebar slots; its controls and
     * their behaviour are unchanged.
     */
    private void buildMeteringWindow(LinearLayout info) {
        LinearLayout metaRow = new LinearLayout(this);
        metaRow.setOrientation(LinearLayout.HORIZONTAL);
        metaRow.setGravity(Gravity.CENTER_VERTICAL);
        TextView evLabel = Ui.label(this, "EV100", 7.2f, Ui.TEXT_FAINT);
        evLabel.setLetterSpacing(0.1f);
        evLabel.setTypeface(Ui.MEDIUM);
        evLabel.setSingleLine(true);
        evLabel.setEllipsize(android.text.TextUtils.TruncateAt.END);
        metaRow.addView(evLabel, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        stateChip = Ui.label(this, "待测光", 6.8f, Ui.TEXT_DIM);
        stateChip.setTypeface(Ui.MEDIUM);
        stateChip.setGravity(Gravity.CENTER);
        stateChip.setLetterSpacing(0.06f);
        Ui.padding(stateChip, 6, 2, 6, 2);
        metaRow.addView(stateChip);

        TextView hideEvButton = panelHeaderButton("隐藏", "隐藏测光窗口");
        hideEvButton.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                hideMeteringWindow();
            }
        });
        LinearLayout.LayoutParams hideEvParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(20));
        hideEvParams.setMargins(dp(5), 0, 0, 0);
        metaRow.addView(hideEvButton, hideEvParams);
        info.addView(metaRow);

        info.addView(dividerLine(), dividerParams(4, 3));

        LinearLayout modeRow = new LinearLayout(this);
        modeRow.setOrientation(LinearLayout.HORIZONTAL);
        modeRow.setGravity(Gravity.CENTER_VERTICAL);
        modeRow.addView(rowCaption("档位"));
        LinearLayout modeColumn = new LinearLayout(this);
        modeColumn.setOrientation(LinearLayout.VERTICAL);
        modeText = Ui.label(this, "A 光圈优先", 9.4f, Ui.ACCENT);
        modeText.setTypeface(Ui.MEDIUM);
        modeText.setLetterSpacing(0.04f);
        modeText.setSingleLine(true);
        modeText.setEllipsize(android.text.TextUtils.TruncateAt.END);
        modeColumn.addView(modeText);
        modeHint = Ui.label(this, "快门自动匹配", 7.4f, Ui.TEXT_DIM);
        modeHint.setSingleLine(true);
        modeHint.setEllipsize(android.text.TextUtils.TruncateAt.END);
        modeColumn.addView(modeHint, topMargin(1));
        modeRow.addView(modeColumn, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        info.addView(modeRow);

        info.addView(dividerLine(), dividerParams(4, 3));

        // The pair values own the full column width; the 1/3-stop keys are doubled
        // in size and sit under the two rows they nudge.
        pairColumn = new LinearLayout(this);
        pairColumn.setOrientation(LinearLayout.VERTICAL);
        pairColumn.addView(rowCaption("光圈"));

        comboAperture = Ui.label(this, MeterMath.formatAperture(selectedAperture),
                VALUE_TEXT_SP, Ui.TEXT);
        comboAperture.setTypeface(Ui.BOLD);
        comboAperture.setIncludeFontPadding(false);
        comboAperture.setLetterSpacing(VALUE_LETTER_SPACING);
        comboAperture.setSingleLine(true);
        pairColumn.addView(comboAperture, topMargin(1));

        pairColumn.addView(rowCaption("快门", 3));

        comboShutter = Ui.label(this, MeterMath.formatShutter(selectedShutter),
                VALUE_TEXT_SP, Ui.ACCENT);
        comboShutter.setTypeface(Ui.BOLD);
        comboShutter.setIncludeFontPadding(false);
        comboShutter.setLetterSpacing(VALUE_LETTER_SPACING);
        comboShutter.setSingleLine(true);
        pairColumn.addView(comboShutter, topMargin(1));
        info.addView(pairColumn, blockTopMargin(2));

        LinearLayout nudgeRow = new LinearLayout(this);
        nudgeRow.setOrientation(LinearLayout.HORIZONTAL);
        nudgeRow.setBaselineAligned(false);
        nudgeRow.setGravity(Gravity.CENTER_VERTICAL);

        nudgeUpButton = makeNudgeButton("▲", "曝光更亮：开大光圈或放慢快门三分之一档");
        nudgeUpButton.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                nudgeActiveParameter(true);
            }
        });
        nudgeRow.addView(nudgeUpButton, new LinearLayout.LayoutParams(
                0, dp(NUDGE_KEY_HEIGHT_DP), 1f));

        TextView nudgeHint = Ui.label(this, "1/3", 6.8f, Ui.TEXT_FAINT);
        nudgeHint.setTypeface(Ui.MEDIUM);
        nudgeHint.setGravity(Gravity.CENTER);
        nudgeHint.setIncludeFontPadding(false);
        nudgeHint.setSingleLine(true);
        LinearLayout.LayoutParams nudgeHintParams = new LinearLayout.LayoutParams(
                dp(NUDGE_HINT_WIDTH_DP), ViewGroup.LayoutParams.WRAP_CONTENT);
        nudgeHintParams.setMargins(dp(4), 0, dp(4), 0);
        nudgeRow.addView(nudgeHint, nudgeHintParams);

        nudgeDownButton = makeNudgeButton("▼", "曝光更暗：缩小光圈或加快快门三分之一档");
        nudgeDownButton.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                nudgeActiveParameter(false);
            }
        });
        nudgeRow.addView(nudgeDownButton, new LinearLayout.LayoutParams(
                0, dp(NUDGE_KEY_HEIGHT_DP), 1f));
        info.addView(nudgeRow, blockTopMargin(4));

        // Small screens plus a large font scale can outgrow the column, so the
        // values are measured against it and step down instead of clipping.
        pairColumn.addOnLayoutChangeListener(new View.OnLayoutChangeListener() {
            @Override
            public void onLayoutChange(View view, int left, int top, int right, int bottom,
                                       int oldLeft, int oldTop, int oldRight, int oldBottom) {
                fitPairValues();
            }
        });

        // Clicking either value selects that priority mode, so the nudge keys
        // step the tapped parameter by 1/3 stop.
        comboAperture.setClickable(true);
        comboAperture.setFocusable(true);
        comboAperture.setContentDescription("点击切换到光圈优先模式");
        comboAperture.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                selectMode(MeterMode.APERTURE);
            }
        });
        comboShutter.setClickable(true);
        comboShutter.setFocusable(true);
        comboShutter.setContentDescription("点击切换到快门优先模式");
        comboShutter.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                selectMode(MeterMode.SHUTTER);
            }
        });

        LinearLayout evRow = new LinearLayout(this);
        evRow.setOrientation(LinearLayout.HORIZONTAL);
        evRow.setGravity(Gravity.CENTER_VERTICAL);
        evRow.setBaselineAligned(false);
        evRow.addView(rowCaption("EV"));
        evValue = Ui.label(this, "--", 15f, Ui.TEXT);
        evValue.setTypeface(Ui.LIGHT);
        evValue.setIncludeFontPadding(false);
        evValue.setLetterSpacing(-0.035f);
        evValue.setFontFeatureSettings("'tnum'");
        evRow.addView(evValue);

        LinearLayout evUnit = new LinearLayout(this);
        evUnit.setOrientation(LinearLayout.VERTICAL);
        TextView evUnitMain = Ui.label(this, "EV", 8.2f, Ui.TEXT_DIM);
        evUnitMain.setTypeface(Ui.MEDIUM);
        TextView evUnitSub = Ui.label(this, "ISO 100 基准", 6.4f, Ui.TEXT_FAINT);
        evUnit.addView(evUnitMain);
        evUnit.addView(evUnitSub, topMargin(1));
        LinearLayout.LayoutParams evUnitParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        evUnitParams.setMargins(dp(6), 0, 0, 0);
        evRow.addView(evUnit, evUnitParams);
        info.addView(evRow, blockTopMargin(3));

        info.addView(dividerLine(), dividerParams(4, 3));

        LinearLayout isoRow = new LinearLayout(this);
        isoRow.setOrientation(LinearLayout.HORIZONTAL);
        isoRow.setGravity(Gravity.CENTER_VERTICAL);
        isoRow.addView(rowCaption("ISO"));
        isoButton = Ui.label(this, "ISO 100  ▾", 9.8f, Ui.TEXT);
        isoButton.setTypeface(Ui.MEDIUM);
        isoButton.setGravity(Gravity.CENTER);
        isoButton.setMinWidth(dp(78));
        isoButton.setMinHeight(dp(26));
        isoButton.setSingleLine(true);
        Ui.padding(isoButton, 9, 2, 9, 2);
        isoButton.setBackground(Ui.ripple(this, 0x1FFFFFFF, 17,
                0x44FFFFFF, 0.8f));
        isoButton.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (state != MeterState.LOCKED && state != MeterState.METERING) {
                    openIsoSheet();
                }
            }
        });
        isoRow.addView(isoButton, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(26)));
        info.addView(isoRow, topMargin(1));

        exactText = Ui.label(this, "测光后自动配对光圈快门", 7.2f, Ui.TEXT_FAINT);
        exactText.setSingleLine(true);
        exactText.setEllipsize(android.text.TextUtils.TruncateAt.END);
        exactText.setLetterSpacing(0.01f);
        info.addView(exactText, topMargin(3));

        if (!portraitUi) {
            info.addView(new Space(this), new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        }

        actionButton = makeActionButton("测  光", 30);
        actionButton.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (state != MeterState.METERING) {
                    startMetering(false);
                }
            }
        });
        info.addView(actionButton, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(30)));
    }

    private TextView rowCaption(String text) {
        return rowCaption(text, 0);
    }

    /**
     * The thin label above each readout. It never wraps: on a narrow sidebar with
     * a large font scale a fixed 18dp box would stack 光圈 into two lines.
     */
    private TextView rowCaption(String text, int topDp) {
        TextView caption = Ui.label(this, text, 6.8f, Ui.TEXT_FAINT);
        caption.setTypeface(Ui.MEDIUM);
        caption.setLetterSpacing(0.06f);
        caption.setIncludeFontPadding(false);
        caption.setSingleLine(true);
        caption.setMinWidth(dp(18));
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        params.setMargins(0, dp(topDp), 0, 0);
        caption.setLayoutParams(params);
        return caption;
    }

    private TextView makeCompensationButton(String glyph, String contentDescription) {
        TextView view = Ui.label(this, glyph, 8.5f, Ui.TEXT_DIM);
        view.setGravity(Gravity.CENTER);
        view.setContentDescription(contentDescription);
        view.setBackground(Ui.ripple(this, 0x10FFFFFF, 7,
                0x28FFFFFF, 0.7f));
        return view;
    }

    private void styleCompensationButton(TextView view, boolean enabled) {
        if (view == null) {
            return;
        }
        view.setEnabled(enabled);
        view.setTextColor(enabled ? Ui.TEXT : Ui.TEXT_FAINT);
        view.setBackground(Ui.ripple(this,
                enabled ? 0x16FFFFFF : 0x0BFFFFFF, 7,
                enabled ? 0x33FFFFFF : 0x18FFFFFF, 0.7f));
    }

    private TextView makeNudgeButton(String glyph, String contentDescription) {
        TextView view = Ui.label(this, glyph, NUDGE_GLYPH_SP, Ui.TEXT);
        view.setTypeface(Ui.MEDIUM);
        view.setGravity(Gravity.CENTER);
        view.setIncludeFontPadding(false);
        view.setContentDescription(contentDescription);
        view.setBackground(Ui.ripple(this, 0x18FFFFFF, 8,
                0x33FFFFFF, 0.7f));
        return view;
    }

    private void styleNudgeButton(TextView view, boolean enabled) {
        if (view == null) {
            return;
        }
        view.setEnabled(enabled);
        view.setTextColor(enabled ? Ui.TEXT : Ui.TEXT_FAINT);
        view.setBackground(Ui.ripple(this,
                enabled ? 0x18FFFFFF : 0x0CFFFFFF, 8,
                enabled ? 0x33FFFFFF : 0x1AFFFFFF, 0.7f));
    }

    /**
     * Moves the active A/S parameter one third-stop in the requested exposure
     * direction. Brighter means a wider aperture in A mode and a slower shutter
     * in S mode. Manual mode has no automatic primary parameter, so the quick
     * keys are intentionally disabled there.
     */
    private void nudgeActiveParameter(boolean brighter) {
        if (!cameraReady
                || mode == MeterMode.MANUAL
                || state == MeterState.LOCKED
                || state == MeterState.METERING) {
            return;
        }
        if (mode == MeterMode.APERTURE) {
            int current = MeterMath.apertureIndex(selectedAperture);
            int next = MeterMath.clampIndex(
                    current + (brighter ? -1 : 1), MeterMath.APERTURES.length);
            if (next == current) {
                return;
            }
            onApertureRulerChanged(next, MeterMath.APERTURES[next]);
        } else {
            int current = MeterMath.shutterIndex(selectedShutter);
            int next = MeterMath.clampIndex(
                    current + (brighter ? 1 : -1), MeterMath.SHUTTERS.length);
            if (next == current) {
                return;
            }
            onShutterRulerChanged(next, MeterMath.SHUTTERS[next]);
        }
        overlayView.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
    }

    /**
     * Right sidebar: an empty horizontal dock flush with the right screen edge,
     * styled like the left one, that holds whichever window the user parks
     * there. Its width follows that content, so the top bar can dodge it.
     */
    private void buildRightPanel() {
        rightPanel = new LinearLayout(this);
        rightPanel.setOrientation(LinearLayout.HORIZONTAL);
        rightPanel.setBackground(Ui.sidebarBackgroundEnd(this, 0xFF141619, 0x2AFFFFFF, 0.8f));
        rightPanel.setClickable(true);
        rightPanel.setOnClickListener(noOp);
        FrameLayout.LayoutParams params = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                portraitUi ? ViewGroup.LayoutParams.WRAP_CONTENT
                        : ViewGroup.LayoutParams.MATCH_PARENT,
                portraitUi ? Gravity.TOP | Gravity.END : Gravity.END);
        hudLayer.addView(rightPanel, params);
    }

    /**
     * The ruler window: two linked 1/3-stop columns plus the header that also
     * carries the M-mode and hide actions.
     */
    private void buildRulerPanel(LinearLayout side) {
        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        TextView title = Ui.label(this, "标尺", 8.6f, Ui.TEXT);
        title.setTypeface(Ui.MEDIUM);
        title.setLetterSpacing(0.08f);
        title.setIncludeFontPadding(false);
        header.addView(title);
        header.addView(new Space(this), new LinearLayout.LayoutParams(0, 1, 1f));

        manualModeButton = Ui.label(this, "M", 7.6f, Ui.TEXT_DIM);
        manualModeButton.setTypeface(Ui.MEDIUM);
        manualModeButton.setGravity(Gravity.CENTER);
        manualModeButton.setIncludeFontPadding(false);
        manualModeButton.setContentDescription("切换到 M 手动曝光模式");
        manualModeButton.setBackground(Ui.ripple(this, 0x10FFFFFF, 6,
                0x28FFFFFF, 0.7f));
        manualModeButton.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                selectMode(MeterMode.MANUAL);
            }
        });
        LinearLayout.LayoutParams manualModeParams = new LinearLayout.LayoutParams(
                dp(20), dp(19));
        header.addView(manualModeButton, manualModeParams);

        TextView hideRulerButton = panelHeaderButton("隐藏", "隐藏曝光标尺");
        hideRulerButton.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                hideRulerWindow();
            }
        });
        LinearLayout.LayoutParams hideRulerParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(19));
        hideRulerParams.setMargins(dp(5), 0, 0, 0);
        header.addView(hideRulerButton, hideRulerParams);
        side.addView(header, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(20)));

        side.addView(dividerLine(), dividerParams(4, 4));

        LinearLayout scales = new LinearLayout(this);
        scales.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams scalesParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
        side.addView(scales, scalesParams);

        LinearLayout apertureColumn = new LinearLayout(this);
        apertureColumn.setOrientation(LinearLayout.VERTICAL);
        apertureTitle = Ui.label(this, "光圈·手选", 7.2f, Ui.ACCENT);
        apertureTitle.setTypeface(Ui.MEDIUM);
        apertureTitle.setLetterSpacing(0.02f);
        apertureTitle.setSingleLine(true);
        apertureTitle.setEllipsize(android.text.TextUtils.TruncateAt.END);
        apertureTitle.setIncludeFontPadding(false);
        apertureColumn.addView(apertureTitle);
        apertureRuler = new RulerView(this, MeterMath.APERTURES,
                apertureLabels(), apertureMajorFlags(),
                MeterMath.DEFAULT_APERTURE_INDEX, "光圈");
        apertureRuler.setCompact(true);
        apertureRuler.setSpanStops(rulerSpanStops);
        apertureRuler.setOnValueSelectedListener(new RulerView.OnValueSelectedListener() {
            @Override
            public void onValueSelected(int index, double value) {
                onApertureRulerChanged(index, value);
            }
        });
        LinearLayout.LayoutParams apRulerParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
        apRulerParams.setMargins(0, dp(2), 0, 0);
        apertureColumn.addView(apertureRuler, apRulerParams);
        scales.addView(apertureColumn, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.MATCH_PARENT, 1f));

        View columnDivider = new View(this);
        columnDivider.setBackgroundColor(0x1AFFFFFF);
        LinearLayout.LayoutParams columnDividerParams = new LinearLayout.LayoutParams(
                Math.max(1, dp(0.8f)), ViewGroup.LayoutParams.MATCH_PARENT);
        columnDividerParams.setMargins(dp(3), dp(16), dp(3), 0);
        scales.addView(columnDivider, columnDividerParams);

        LinearLayout shutterColumn = new LinearLayout(this);
        shutterColumn.setOrientation(LinearLayout.VERTICAL);
        shutterTitle = Ui.label(this, "快门·自动", 7.2f, Ui.TEXT_DIM);
        shutterTitle.setTypeface(Ui.MEDIUM);
        shutterTitle.setLetterSpacing(0.02f);
        shutterTitle.setSingleLine(true);
        shutterTitle.setEllipsize(android.text.TextUtils.TruncateAt.END);
        shutterTitle.setIncludeFontPadding(false);
        shutterColumn.addView(shutterTitle);
        shutterRuler = new RulerView(this, MeterMath.SHUTTERS,
                shutterLabels(), shutterMajorFlags(),
                MeterMath.DEFAULT_SHUTTER_INDEX, "快门");
        shutterRuler.setCompact(true);
        shutterRuler.setSpanStops(rulerSpanStops);
        shutterRuler.setOnValueSelectedListener(new RulerView.OnValueSelectedListener() {
            @Override
            public void onValueSelected(int index, double value) {
                onShutterRulerChanged(index, value);
            }
        });
        LinearLayout.LayoutParams shRulerParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
        shRulerParams.setMargins(0, dp(2), 0, 0);
        shutterColumn.addView(shutterRuler, shRulerParams);
        scales.addView(shutterColumn, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.MATCH_PARENT, 1f));

        rulerFooter = Ui.label(this, "拖动选档", 6.6f, Ui.TEXT_FAINT);
        rulerFooter.setGravity(Gravity.CENTER);
        rulerFooter.setSingleLine(true);
        rulerFooter.setEllipsize(android.text.TextUtils.TruncateAt.END);
        rulerFooter.setIncludeFontPadding(false);
        side.addView(rulerFooter, topMargin(3));
        applyRulerSpan();
    }

    private TextView panelHeaderButton(String label, String contentDescription) {
        TextView view = Ui.label(this, label, 7.6f, Ui.TEXT_FAINT);
        view.setGravity(Gravity.CENTER);
        view.setContentDescription(contentDescription);
        Ui.padding(view, 6, 2, 6, 2);
        view.setBackground(Ui.ripple(this, 0x10FFFFFF, 14,
                0x22FFFFFF, 0.7f));
        return view;
    }

    private void buildPanelRestoreButtons() {
        evShowButton = makeRestoreButton("显示测光", "重新显示测光窗口");
        evShowButton.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                showWindow(SLOT_METERING);
            }
        });
        evShowButton.setVisibility(View.GONE);
        FrameLayout.LayoutParams evParams = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(34),
                Gravity.BOTTOM | Gravity.START);
        evParams.setMargins(dp(10), 0, 0, dp(10));
        hudLayer.addView(evShowButton, evParams);

        rulerShowButton = makeRestoreButton("显示标尺", "重新显示曝光标尺");
        rulerShowButton.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                showWindow(SLOT_RULER);
            }
        });
        rulerShowButton.setVisibility(View.GONE);
        FrameLayout.LayoutParams rulerParams = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(34),
                portraitUi ? Gravity.TOP | Gravity.END : Gravity.END | Gravity.CENTER_VERTICAL);
        rulerParams.setMargins(0, dp(portraitUi ? 56 : 0), dp(10), 0);
        hudLayer.addView(rulerShowButton, rulerParams);
    }

    private TextView makeRestoreButton(String label, String contentDescription) {
        TextView view = Ui.label(this, label, 8.6f, Ui.ACCENT);
        view.setTypeface(Ui.MEDIUM);
        view.setGravity(Gravity.CENTER);
        view.setContentDescription(contentDescription);
        Ui.padding(view, 11, 6, 11, 6);
        view.setBackground(Ui.ripple(this, 0xEC16181B, 16,
                0x66FFC24B, 0.8f));
        view.setElevation(dp(6));
        return view;
    }

    // ── UI: dynamic state ──────────────────────────────────────────────────

    private void refreshUi() {
        if (evValue == null) {
            return;
        }
        updateRulerPositions();
        boolean hasReading = !Double.isNaN(ev100)
                && (state == MeterState.METERED || state == MeterState.LOCKED);
        boolean editable = cameraReady
                && (state == MeterState.READY || state == MeterState.METERED);
        boolean nudgeEnabled = editable && mode != MeterMode.MANUAL;

        evValue.setText(hasReading ? MeterMath.formatEv(ev100)
                : (state == MeterState.METERING ? "··" : "--"));
        evValue.setTextColor(hasReading ? Ui.TEXT : Ui.TEXT_FAINT);

        int chipColor;
        int chipFill;
        String chipLabel;
        switch (state) {
            case METERING:
                chipLabel = "测光中";
                chipColor = Ui.ACCENT;
                chipFill = 0x22FFC24B;
                break;
            case METERED:
                chipLabel = "已测光";
                chipColor = Ui.ACCENT;
                chipFill = 0x22FFC24B;
                break;
            case LOCKED:
                chipLabel = "已锁定";
                chipColor = Ui.RED;
                chipFill = 0x22FF4F57;
                break;
            case READY:
            default:
                chipLabel = "待测光";
                chipColor = Ui.TEXT_DIM;
                chipFill = 0x14FFFFFF;
                break;
        }
        if (!cameraReady && state != MeterState.METERING) {
            chipLabel = "未就绪";
            chipColor = Ui.TEXT_FAINT;
            chipFill = 0x10FFFFFF;
        }
        stateChip.setText(chipLabel);
        stateChip.setTextColor(chipColor);
        stateChip.setBackground(Ui.rounded(this, chipFill, 20));

        isoButton.setText(String.format(Locale.US, "ISO %d  ▾", iso));
        boolean isoEnabled = editable;
        isoButton.setEnabled(isoEnabled);
        isoButton.setTextColor(isoEnabled ? Ui.TEXT : Ui.TEXT_FAINT);
        isoButton.setBackground(Ui.ripple(this,
                isoEnabled ? 0x1FFFFFFF : 0x0DFFFFFF, 19,
                isoEnabled ? 0x44FFFFFF : 0x1AFFFFFF, 0.8f));

        if (mode == MeterMode.APERTURE) {
            modeText.setText("A 光圈优先");
            modeHint.setText("快门自动匹配");
        } else if (mode == MeterMode.SHUTTER) {
            modeText.setText("S 快门优先");
            modeHint.setText("光圈自动匹配");
        } else {
            modeText.setText("M 手动曝光");
            modeHint.setText("两者独立设置");
        }
        modeText.setTextColor(editable || state == MeterState.LOCKED ? Ui.ACCENT : Ui.TEXT_DIM);

        double shownAperture = selectedAperture;
        double shownShutter = selectedShutter;
        if (mode != MeterMode.MANUAL && hasReading && pair != null) {
            shownAperture = pair.aperture;
            shownShutter = pair.shutter;
        }
        comboAperture.setText(MeterMath.formatAperture(shownAperture));
        comboShutter.setText(MeterMath.formatShutter(shownShutter));
        if (mode == MeterMode.MANUAL) {
            comboAperture.setTextColor(editable || state == MeterState.LOCKED
                    ? Ui.TEXT : Ui.TEXT_DIM);
            comboShutter.setTextColor(editable || state == MeterState.LOCKED
                    ? Ui.TEXT : Ui.TEXT_DIM);
        } else if (hasReading) {
            comboAperture.setTextColor(mode == MeterMode.APERTURE ? Ui.TEXT : Ui.ACCENT);
            comboShutter.setTextColor(mode == MeterMode.APERTURE ? Ui.ACCENT : Ui.TEXT);
        } else {
            comboAperture.setTextColor(editable ? Ui.TEXT : Ui.TEXT_DIM);
            comboShutter.setTextColor(editable ? Ui.ACCENT : Ui.TEXT_DIM);
        }
        fitPairValues();

        // One compact readout line: the exact value behind the snapped pair, the
        // manual deviation, or the reason there is nothing to show yet.
        String message = null;
        int messageColor = Ui.TEXT_FAINT;
        if (mode == MeterMode.MANUAL) {
            if (hasReading) {
                double difference = manualExposureDifference();
                if (Double.isNaN(difference)) {
                    message = "测光后显示曝光偏差";
                } else {
                    message = "手动组合 · 偏差 " + formatCompensationValue(difference);
                    messageColor = Math.abs(difference) < 0.05
                            ? Ui.GREEN : (Math.abs(difference) > 1.0
                            ? Ui.AMBER_WARN : Ui.TEXT_FAINT);
                }
            } else if (state == MeterState.METERING) {
                message = "正在测光 · 完成后显示曝光偏差";
                messageColor = Ui.ACCENT;
            } else {
                message = "手动组合 · 测光后显示偏差";
            }
        } else if (hasReading && pair != null) {
            // The automatically matched partner of the pair, at its un-snapped
            // value: what the sidebar line is supposed to summarise.
            String exact = mode == MeterMode.APERTURE
                    ? MeterMath.formatShutter(pair.exactShutter)
                    : MeterMath.formatAperture(pair.exactAperture);
            if (!pair.withinLimits) {
                message = exact + " · 超出标尺范围";
                messageColor = Ui.AMBER_WARN;
            } else {
                double deviation = pair.deviationEv;
                message = Math.abs(deviation) < 0.045
                        ? exact + " · 整档匹配"
                        : exact + " · 吸附1/3 " + formatCompensationValue(deviation);
                messageColor = Ui.TEXT_FAINT;
            }
        } else if (state == MeterState.LOCKED) {
            message = "曝光三要素已锁定";
            messageColor = Ui.RED;
        } else if (state == MeterState.METERING) {
            message = "正在测光 · 采样全画面亮度";
            messageColor = Ui.ACCENT;
        } else if (hintOverride != null) {
            message = hintOverride;
            messageColor = Ui.AMBER_WARN;
        } else if (!cameraReady) {
            message = "相机正在准备，请稍候";
        } else if (tapAction == TAP_REMETER) {
            message = "轻点取景画面即可测光";
        } else if (tapAction == TAP_LOCK) {
            message = "点测光，或轻点屏幕直接锁定";
        } else {
            message = "点「测光」开始测光";
        }
        exactText.setText(message);
        exactText.setTextColor(messageColor);

        // When a tap on the viewfinder already re-meters, the button would only
        // duplicate it, so the panel drops it entirely.
        actionButton.setVisibility(tapAction == TAP_REMETER ? View.GONE : View.VISIBLE);
        if (state == MeterState.METERING) {
            actionButton.setText("测光中…");
            styleActionButton(false, 0x1CFFFFFF, 0x2AFFFFFF, Ui.TEXT_DIM);
        } else if (state == MeterState.READY) {
            actionButton.setText("测  光");
            styleActionButton(cameraReady, Ui.ACCENT, Ui.ACCENT, 0xFF121212);
        } else {
            actionButton.setText("重新测光");
            styleActionButton(cameraReady, 0x24FFFFFF, 0x66FFFFFF, Ui.TEXT);
        }

        apertureRuler.setEnabled(editable);
        shutterRuler.setEnabled(editable);
        styleNudgeButton(nudgeUpButton, nudgeEnabled);
        styleNudgeButton(nudgeDownButton, nudgeEnabled);
        refreshCompensationRow(editable);

        boolean apertureHand = mode != MeterMode.SHUTTER;
        boolean shutterHand = mode != MeterMode.APERTURE;
        apertureTitle.setText(apertureHand ? "光圈·手选" : "光圈·自动");
        apertureTitle.setTextColor(editable
                ? (apertureHand ? Ui.ACCENT : Ui.TEXT_DIM) : Ui.TEXT_FAINT);
        shutterTitle.setText(shutterHand ? "快门·手选" : "快门·自动");
        shutterTitle.setTextColor(editable
                ? (shutterHand ? Ui.ACCENT : Ui.TEXT_DIM) : Ui.TEXT_FAINT);

        boolean manualEnabled = editable;
        manualModeButton.setEnabled(manualEnabled);
        manualModeButton.setTextColor(
                mode == MeterMode.MANUAL
                        ? (manualEnabled ? 0xFF141414 : Ui.TEXT_FAINT)
                        : (manualEnabled ? Ui.ACCENT : Ui.TEXT_FAINT));
        manualModeButton.setBackground(Ui.ripple(this,
                mode == MeterMode.MANUAL && manualEnabled ? Ui.ACCENT : 0x10FFFFFF,
                6,
                mode == MeterMode.MANUAL && manualEnabled ? Ui.ACCENT : 0x28FFFFFF,
                0.7f));
        manualModeButton.setContentDescription(mode == MeterMode.MANUAL
                ? "当前为 M 手动曝光模式"
                : "切换到 M 手动曝光模式");

        calibrateButton.setEnabled(editable);
        calibrateButton.setTextColor(editable ? Ui.TEXT : Ui.TEXT_FAINT);
        calibrateButton.setBackground(Ui.ripple(this,
                editable ? 0x1AFFFFFF : 0x0DFFFFFF, 18,
                editable ? 0x2EFFFFFF : 0x16FFFFFF, 0.7f));

        overlayView.setExposureState(
                state == MeterState.LOCKED,
                state == MeterState.METERED,
                state == MeterState.METERING);
        overlayView.setContentDescription(state == MeterState.LOCKED
                ? "取景画面，曝光已锁定"
                : (tapAction == TAP_LOCK ? "取景画面，轻点可锁定曝光"
                        : (tapAction == TAP_REMETER ? "取景画面，轻点可重新测光" : "取景画面")));
    }

    /**
     * Keep both pair values inside the pair column. The requested size wins; only
     * when the sidebar is too slim for the whole string does the text step down,
     * so a small phone at 130% font scale shrinks instead of losing digits.
     */
    private void fitPairValues() {
        fitValueToWidth(comboAperture);
        fitValueToWidth(comboShutter);
    }

    private void fitValueToWidth(TextView view) {
        if (view == null || pairColumn == null || pairColumn.getWidth() <= 0) {
            return;
        }
        float wanted = Ui.sp(this, VALUE_TEXT_SP) * evFontScalePercent / 100f;
        textMeasure.setTypeface(view.getTypeface());
        textMeasure.setTextSize(wanted);
        textMeasure.setLetterSpacing(VALUE_LETTER_SPACING);
        float measured = textMeasure.measureText(view.getText().toString());
        float limit = Math.max(1f, pairColumn.getWidth() - Ui.dpF(this, 1f));
        float size = measured > limit ? wanted * limit / measured : wanted;
        if (Math.abs(size - view.getTextSize()) > 0.5f) {
            view.setTextSize(TypedValue.COMPLEX_UNIT_PX, size);
        }
    }

    private void styleActionButton(boolean enabled, int fill, int stroke, int textColor) {
        actionButton.setEnabled(enabled);
        actionButton.setTextColor(enabled ? textColor : Ui.TEXT_FAINT);
        actionButton.setBackground(Ui.ripple(this, fill, 12, stroke, 0.8f));
    }

    private String criticalWarning() {
        if (pair == null) {
            return null;
        }
        if (!pair.withinLimits) {
            if (pair.exactShutter < MeterMath.MIN_SHUTTER) {
                return "太亮：所需快门快于 1/8000，请降低 ISO 或使用 ND 镜";
            }
            if (pair.exactShutter > MeterMath.MAX_SHUTTER) {
                return "太暗：所需快门慢于 30s，请提高 ISO、开大光圈或上三脚架";
            }
            if (pair.exactAperture < MeterMath.MIN_APERTURE) {
                return "太亮：即使 f/1.0 也过曝，请加快快门、降低 ISO 或使用 ND 镜";
            }
            if (pair.exactAperture > MeterMath.MAX_APERTURE) {
                return "太暗：即使 f/32 也不够，请放慢快门或提高 ISO";
            }
            return "当前曝光组合超出标尺范围";
        }
        return null;
    }

    private String qualityLabel(CameraMeter.MeterSample sample) {
        if (sample == null) {
            return "未测光";
        }
        if (sample.exposure.aeState == CaptureResult.CONTROL_AE_STATE_SEARCHING) {
            return "AE 搜索中";
        }
        if (sample.luma.clippedFraction > 0.32) {
            return "高光溢出";
        }
        if (sample.luma.meanLinear < 0.018) {
            return "画面偏暗";
        }
        if (!sample.exposure.aeLock
                && sample.exposure.aeState != CaptureResult.CONTROL_AE_STATE_LOCKED) {
            return "AE 未确认";
        }
        return "测光可靠";
    }

    // ── ISO sheet ──────────────────────────────────────────────────────────

    private void openIsoSheet() {
        if (state == MeterState.LOCKED || state == MeterState.METERING) {
            return;
        }
        LinearLayout card = buildSheetCard(500);

        LinearLayout header = sheetHeader("感光度", "ISO / SENSITIVITY",
                new Runnable() {
                    @Override
                    public void run() {
                        dismissModal();
                    }
                });
        card.addView(header, blockTopMargin(0));

        TextView description = Ui.label(this,
                "上下拖动标尺选择；粗刻度为整档，细刻度为 1/3 档。",
                8.6f, Ui.TEXT_DIM);
        description.setMaxLines(1);
        card.addView(description, blockTopMargin(3));

        card.addView(dividerLine(), dividerParams(5, 6));

        double[] isoValues = new double[MeterMath.ISOS.length];
        String[] isoLabels = new String[MeterMath.ISOS.length];
        boolean[] isoMajors = new boolean[MeterMath.ISOS.length];
        for (int i = 0; i < MeterMath.ISOS.length; i++) {
            isoValues[i] = MeterMath.ISOS[i];
            isoLabels[i] = String.valueOf(MeterMath.ISOS[i]);
            isoMajors[i] = MeterMath.isIsoMajor(i);
        }

        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams bodyParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(212));
        bodyParams.setMargins(0, dp(2), 0, 0);
        card.addView(body, bodyParams);

        LinearLayout readoutColumn = new LinearLayout(this);
        readoutColumn.setOrientation(LinearLayout.VERTICAL);
        readoutColumn.setPadding(0, dp(12), dp(14), 0);
        body.addView(readoutColumn, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.MATCH_PARENT, 1f));

        TextView currentLabel = Ui.label(this, "当前感光度", 8.5f, Ui.TEXT_FAINT);
        currentLabel.setLetterSpacing(0.10f);
        readoutColumn.addView(currentLabel);

        final int initialIsoIndex = MeterMath.isoIndex(iso);
        final TextView currentIso = Ui.label(this,
                String.valueOf(MeterMath.ISOS[initialIsoIndex]), 34f, Ui.TEXT);
        currentIso.setTypeface(Ui.LIGHT);
        currentIso.setIncludeFontPadding(false);
        currentIso.setFontFeatureSettings("'tnum'");
        readoutColumn.addView(currentIso, topMargin(2));

        final TextView isoStep = Ui.label(this,
                MeterMath.isIsoMajor(initialIsoIndex) ? "整档感光度" : "1/3 档",
                8.6f, MeterMath.isIsoMajor(initialIsoIndex) ? Ui.ACCENT : Ui.TEXT_DIM);
        readoutColumn.addView(isoStep, topMargin(2));

        TextView wholeStops = Ui.label(this,
                "整档\n12 · 25 · 50\n100 · 200 · 400\n800 · 1600 · 3200",
                7.8f, Ui.TEXT_FAINT);
        wholeStops.setLineSpacing(dp(2), 1.0f);
        readoutColumn.addView(wholeStops, blockTopMargin(14));

        TextView note = Ui.label(this,
                "只影响计算，不控制手机相机传感器的 ISO。",
                7.6f, Ui.TEXT_FAINT);
        note.setMaxLines(2);
        readoutColumn.addView(note, blockTopMargin(8));

        RulerView isoRuler = new RulerView(this, isoValues, isoLabels, isoMajors,
                initialIsoIndex, "感光度 ISO");
        isoRuler.setLabelScale(1.14f);
        isoRuler.setOnValueSelectedListener(new RulerView.OnValueSelectedListener() {
            @Override
            public void onValueSelected(int index, double value) {
                int selectedIso = MeterMath.ISOS[index];
                setIso(selectedIso);
                currentIso.setText(String.valueOf(selectedIso));
                boolean major = MeterMath.isIsoMajor(index);
                isoStep.setText(major ? "整档感光度" : "1/3 档");
                isoStep.setTextColor(major ? Ui.ACCENT : Ui.TEXT_DIM);
            }
        });
        LinearLayout.LayoutParams rulerParams = new LinearLayout.LayoutParams(
                dp(176), ViewGroup.LayoutParams.MATCH_PARENT);
        body.addView(isoRuler, rulerParams);

        showModal(card, 500);
    }

    // ── Calibration sheet ──────────────────────────────────────────────────

    private void openCalibrationSheet() {
        if (state == MeterState.LOCKED) {
            toast("曝光已锁定，请先重新测光");
            return;
        }
        if (state == MeterState.METERING) {
            return;
        }

        final LinearLayout card = buildSheetCard(480);
        final TextView[] offsetView = new TextView[1];

        LinearLayout header = sheetHeader("测光校准", "CALIBRATION",
                new Runnable() {
                    @Override
                    public void run() {
                        dismissModal();
                    }
                });
        card.addView(header, blockTopMargin(0));

        TextView description = Ui.label(this,
                "EV 由手机相机的实际光圈、快门与 ISO 反算，再用全画面平均亮度修正。与独立测光表有固定偏差时在这里补偿。",
                9.1f, Ui.TEXT_DIM);
        description.setMaxLines(2);
        description.setLineSpacing(dp(1), 1.0f);
        card.addView(description, blockTopMargin(6));

        card.addView(dividerLine(), dividerParams(10, 11));

        LinearLayout offsetRow = new LinearLayout(this);
        offsetRow.setOrientation(LinearLayout.HORIZONTAL);
        offsetRow.setGravity(Gravity.CENTER_VERTICAL);
        TextView offsetLabel = Ui.label(this, "系统偏差补偿", 9.5f, Ui.TEXT_DIM);
        offsetRow.addView(offsetLabel, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        final TextView minus = smallRoundButton("−");
        final TextView plus = smallRoundButton("+");
        offsetView[0] = Ui.label(this,
                String.format(Locale.US, "%+.1f EV", calibrationEv), 13.5f, Ui.TEXT);
        offsetView[0].setTypeface(Ui.MEDIUM);
        offsetView[0].setGravity(Gravity.CENTER);
        offsetView[0].setMinWidth(dp(80));
        minus.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                applyCalibrationDelta(-CALIBRATION_STEP, offsetView[0]);
            }
        });
        plus.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                applyCalibrationDelta(CALIBRATION_STEP, offsetView[0]);
            }
        });
        offsetRow.addView(minus, new LinearLayout.LayoutParams(dp(34), dp(32)));
        LinearLayout.LayoutParams offsetParams = new LinearLayout.LayoutParams(
                dp(82), dp(32));
        offsetParams.setMargins(dp(5), 0, dp(5), 0);
        offsetRow.addView(offsetView[0], offsetParams);
        offsetRow.addView(plus, new LinearLayout.LayoutParams(dp(34), dp(32)));

        TextView reset = Ui.label(this, "归零", 8.4f, Ui.TEXT_DIM);
        reset.setGravity(Gravity.CENTER);
        Ui.padding(reset, 9, 4, 9, 4);
        reset.setBackground(Ui.ripple(this, 0x14FFFFFF, 14, 0x22FFFFFF, 0.7f));
        reset.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                calibrationEv = 0f;
                setCalibration(calibrationEv);
                offsetView[0].setText(String.format(Locale.US, "%+.1f EV", calibrationEv));
            }
        });
        LinearLayout.LayoutParams resetParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(32));
        resetParams.setMargins(dp(8), 0, 0, 0);
        offsetRow.addView(reset, resetParams);

        LinearLayout.LayoutParams offsetRowParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        offsetRowParams.setMargins(0, dp(2), 0, 0);
        card.addView(offsetRow, offsetRowParams);

        card.addView(buildSampleInfoBox(), blockTopMargin(9));

        TextView explanation = Ui.label(this,
                "范围 −2.0 … +2.0 EV。正值读数更亮；建议与参考测光表比对后固定使用。",
                8.2f, Ui.TEXT_FAINT);
        explanation.setMaxLines(2);
        explanation.setLineSpacing(dp(1), 1.0f);
        card.addView(explanation, blockTopMargin(7));

        LinearLayout footer = new LinearLayout(this);
        footer.setOrientation(LinearLayout.HORIZONTAL);
        footer.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
        TextView done = Ui.label(this, "完  成", 10.5f, 0xFF121212);
        done.setTypeface(Ui.MEDIUM);
        done.setGravity(Gravity.CENTER);
        Ui.padding(done, 20, 8, 20, 8);
        done.setBackground(Ui.ripple(this, Ui.ACCENT, 11, Ui.ACCENT, 0.6f));
        done.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                dismissModal();
            }
        });
        footer.addView(done, new LinearLayout.LayoutParams(dp(104), dp(38)));
        card.addView(footer, blockTopMargin(9));

        showModal(card, 480);
    }

    // ── Panel appearance (background alpha only) ───────────────────────────

    private int panelBackgroundAlpha() {
        int percent = Math.max(0, Math.min(100, panelTransparencyPercent));
        return Math.round(255f * (100 - percent) / 100f);
    }

    private void applyPanelTransparency() {
        int alpha = panelBackgroundAlpha();
        if (leftPanel != null && leftPanel.getBackground() instanceof GradientDrawable) {
            ((GradientDrawable) leftPanel.getBackground()).setAlpha(alpha);
            leftPanel.invalidate();
        }
        if (rightPanel != null && rightPanel.getBackground() instanceof GradientDrawable) {
            ((GradientDrawable) rightPanel.getBackground()).setAlpha(alpha);
            rightPanel.invalidate();
        }
    }

    private void captureTextSizes(View view, Map<TextView, Float> out) {
        if (view instanceof TextView) {
            out.put((TextView) view, ((TextView) view).getTextSize());
        }
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) {
                captureTextSizes(group.getChildAt(i), out);
            }
        }
    }

    private void applyFontScale(Map<TextView, Float> baseSizes, int percent) {
        float factor = percent / 100f;
        for (Map.Entry<TextView, Float> entry : baseSizes.entrySet()) {
            entry.getKey().setTextSize(
                    TypedValue.COMPLEX_UNIT_PX,
                    entry.getValue() * factor);
        }
    }

    private void applyEvFontScale() {
        applyFontScale(evBaseTextSizes, evFontScalePercent);
        fitPairValues();
        if (compensationScale != null) {
            compensationScale.setLabelScale(evFontScalePercent / 100f);
        }
    }

    private void applyRulerFontScale() {
        applyFontScale(rulerBaseTextSizes, rulerFontScalePercent);
        if (apertureRuler != null) {
            apertureRuler.setLabelScale(rulerFontScalePercent / 100f);
        }
        if (shutterRuler != null) {
            shutterRuler.setLabelScale(rulerFontScalePercent / 100f);
        }
    }

    private void applyAllDisplaySettings() {
        applyPanelTransparency();
        applyEvFontScale();
        applyRulerFontScale();
    }

    private void setEvFontScalePercent(int percent) {
        evFontScalePercent = clampFontScale(percent);
        getPreferences().edit()
                .putInt(KEY_EV_FONT_SCALE, evFontScalePercent)
                .apply();
        applyEvFontScale();
    }

    private void setRulerFontScalePercent(int percent) {
        rulerFontScalePercent = clampFontScale(percent);
        getPreferences().edit()
                .putInt(KEY_RULER_FONT_SCALE, rulerFontScalePercent)
                .apply();
        applyRulerFontScale();
    }

    /**
     * Whole EV stops the ruler columns should show at once. Fewer stops make each
     * row taller (宽标尺), more stops squeeze the same height (窄标尺).
     */
    private void setRulerSpanStops(int stops) {
        int clamped = Math.max(MIN_RULER_SPAN_STOPS,
                Math.min(MAX_RULER_SPAN_STOPS, stops));
        if (clamped == rulerSpanStops) {
            return;
        }
        rulerSpanStops = clamped;
        getPreferences().edit()
                .putInt(KEY_RULER_SPAN, rulerSpanStops)
                .apply();
        applyRulerSpan();
    }

    private void applyRulerSpan() {
        if (apertureRuler != null) {
            apertureRuler.setSpanStops(rulerSpanStops);
        }
        if (shutterRuler != null) {
            shutterRuler.setSpanStops(rulerSpanStops);
        }
        if (rulerFooter != null) {
            rulerFooter.setText("拖动选档 · 可见 " + rulerSpanStops + " 档");
        }
    }

    private void setPanelTransparencyPercent(int percent) {
        int clamped = Math.max(0, Math.min(100, percent));
        panelTransparencyPercent = clamped;
        getPreferences().edit()
                .putInt(KEY_PANEL_TRANSPARENCY, clamped)
                .apply();
        applyPanelTransparency();
    }

    // ── Unified settings sheet ─────────────────────────────────────────────

    private void openSettingsSheet() {
        final LinearLayout card = buildSheetCard(520);
        card.setPadding(dp(20), dp(12), dp(20), dp(12));
        card.addView(sheetHeader("设置", "DISPLAY · FRAMING · METER",
                new Runnable() {
                    @Override
                    public void run() {
                        dismissModal();
                    }
                }), blockTopMargin(0));

        TextView description = Ui.label(this,
                "显示、界面方向与镜头构图辅助；修改会实时保存。",
                8.8f, Ui.TEXT_DIM);
        description.setMaxLines(1);
        card.addView(description, blockTopMargin(3));

        card.addView(dividerLine(), dividerParams(6, 6));

        final SliderRowView transparency = new SliderRowView(
                card, "面板背景透明度", "0–100% · 越右越透明",
                panelTransparencyPercent, 0, 100, "%",
                new SliderChangeListener() {
                    @Override
                    public void onChanged(int percent) {
                        setPanelTransparencyPercent(percent);
                    }
                });

        final SliderRowView evFont = new SliderRowView(
                card, "EV 窗口字号", "80–130%",
                evFontScalePercent, MIN_FONT_SCALE, MAX_FONT_SCALE, "%",
                new SliderChangeListener() {
                    @Override
                    public void onChanged(int percent) {
                        setEvFontScalePercent(percent);
                    }
                });

        final SliderRowView rulerFont = new SliderRowView(
                card, "标尺字号", "80–130%",
                rulerFontScalePercent, MIN_FONT_SCALE, MAX_FONT_SCALE, "%",
                new SliderChangeListener() {
                    @Override
                    public void onChanged(int percent) {
                        setRulerFontScalePercent(percent);
                    }
                });

        final SliderRowView rulerSpan = new SliderRowView(
                card, "标尺疏密",
                MIN_RULER_SPAN_STOPS + "–" + MAX_RULER_SPAN_STOPS + "档 · 越大每格越窄",
                rulerSpanStops, MIN_RULER_SPAN_STOPS, MAX_RULER_SPAN_STOPS, "档",
                new SliderChangeListener() {
                    @Override
                    public void onChanged(int value) {
                        setRulerSpanStops(value);
                    }
                });

        TextView note = Ui.label(this,
                "字号缩放只改变对应窗口的文字大小，不改变测光、EV 或标尺刻度；疏密只改变每格高度，显示的 1/3 档数量随之增减。",
                7.8f, Ui.TEXT_FAINT);
        note.setMaxLines(2);
        card.addView(note, blockTopMargin(3));

        card.addView(dividerLine(), dividerParams(8, 5));
        card.addView(sectionLabel("界面方向"), blockTopMargin(2));

        LinearLayout orientationRow = new LinearLayout(this);
        orientationRow.setOrientation(LinearLayout.HORIZONTAL);
        landscapeButton = makeChoiceButton("横  屏");
        portraitButton = makeChoiceButton("竖  屏");
        landscapeButton.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                switchUiOrientation(false);
            }
        });
        portraitButton.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                switchUiOrientation(true);
            }
        });
        LinearLayout.LayoutParams halfLeft = new LinearLayout.LayoutParams(
                0, dp(32), 1f);
        halfLeft.setMargins(0, 0, dp(4), 0);
        orientationRow.addView(landscapeButton, halfLeft);
        LinearLayout.LayoutParams halfRight = new LinearLayout.LayoutParams(
                0, dp(32), 1f);
        halfRight.setMargins(dp(4), 0, 0, 0);
        orientationRow.addView(portraitButton, halfRight);
        card.addView(orientationRow, blockTopMargin(4));

        TextView orientationNote = Ui.label(this,
                "只切换 HUD 排版，不改变相机画幅比例或镜头视角；切换后预览会重启。",
                7.4f, Ui.TEXT_FAINT);
        orientationNote.setMaxLines(2);
        card.addView(orientationNote, blockTopMargin(3));

        card.addView(dividerLine(), dividerParams(8, 5));
        card.addView(sectionLabel("侧栏布局"), blockTopMargin(2));

        TextView slotNote = Ui.label(this,
                "最左侧的曝光补偿标尺固定不动，左右侧栏显示哪个窗口可以自行安排。",
                7.4f, Ui.TEXT_FAINT);
        slotNote.setMaxLines(2);
        card.addView(slotNote, blockTopMargin(2));
        leftSlotButtons = addChoiceRow(card, "左侧栏", SLOT_LABELS, 52,
                new ChoiceListener() {
                    @Override
                    public void onChosen(int index) {
                        setSlotContent(true, index);
                    }
                });
        rightSlotButtons = addChoiceRow(card, "右侧栏", SLOT_LABELS, 52,
                new ChoiceListener() {
                    @Override
                    public void onChosen(int index) {
                        setSlotContent(false, index);
                    }
                });
        refreshSlotChoiceUi();

        final SliderRowView leftWidth = new SliderRowView(
                card, "左侧栏宽度",
                MIN_LEFT_WIDTH_DP + "–" + MAX_LEFT_WIDTH_DP + "dp · 不含 30dp 补偿标尺",
                leftWidthDp, MIN_LEFT_WIDTH_DP, MAX_LEFT_WIDTH_DP, "dp",
                new SliderChangeListener() {
                    @Override
                    public void onChanged(int value) {
                        setSidebarWidth(true, value);
                    }
                });

        final SliderRowView rightWidth = new SliderRowView(
                card, "右侧栏宽度",
                MIN_RIGHT_WIDTH_DP + "–" + MAX_RIGHT_WIDTH_DP + "dp · 两列标尺共用",
                rightWidthDp, MIN_RIGHT_WIDTH_DP, MAX_RIGHT_WIDTH_DP, "dp",
                new SliderChangeListener() {
                    @Override
                    public void onChanged(int value) {
                        setSidebarWidth(false, value);
                    }
                });

        card.addView(dividerLine(), dividerParams(8, 5));
        card.addView(sectionLabel("测光行为"), blockTopMargin(2));

        tapActionButtons = addChoiceRow(card, "轻点画面", TAP_LABELS, 52,
                new ChoiceListener() {
                    @Override
                    public void onChosen(int index) {
                        setTapAction(index);
                    }
                });
        refreshTapChoiceUi();

        TextView tapNote = Ui.label(this,
                "锁定：测光后轻点冻结三要素；重新测光：轻点即重读，此时不显示测光按钮且无法锁定。",
                7.4f, Ui.TEXT_FAINT);
        tapNote.setMaxLines(3);
        card.addView(tapNote, blockTopMargin(2));

        card.addView(dividerLine(), dividerParams(8, 5));
        card.addView(sectionLabel("镜头与构图辅助"), blockTopMargin(2));

        LinearLayout lensRow = new LinearLayout(this);
        lensRow.setOrientation(LinearLayout.HORIZONTAL);
        lensRow.setGravity(Gravity.CENTER_VERTICAL);
        TextView lensLabel = Ui.label(this, "镜头焦距", 9.2f, Ui.TEXT);
        lensLabel.setTypeface(Ui.MEDIUM);
        lensRow.addView(lensLabel);
        lensInfoValue = Ui.label(this, "等待相机返回镜头参数…", 8.5f, Ui.TEXT_FAINT);
        lensInfoValue.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
        lensInfoValue.setMaxLines(2);
        lensRow.addView(lensInfoValue, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        card.addView(lensRow, blockTopMargin(2));
        updateLensInfoLabel();

        TextView modeLabel = Ui.label(this, "取景模式", 7.6f, Ui.TEXT_FAINT);
        modeLabel.setLetterSpacing(0.12f);
        card.addView(modeLabel, blockTopMargin(5));

        LinearLayout modeRow = new LinearLayout(this);
        modeRow.setOrientation(LinearLayout.HORIZONTAL);
        focalOffButton = makeChoiceButton("关闭");
        focalLineButton = makeChoiceButton("框线");
        focalCropButton = makeChoiceButton("裁切");
        focalOffButton.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                setFocalMode(FOCAL_OFF);
            }
        });
        focalLineButton.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                setFocalMode(FOCAL_LINE);
            }
        });
        focalCropButton.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                setFocalMode(FOCAL_CROP);
            }
        });
        LinearLayout.LayoutParams thirdA = new LinearLayout.LayoutParams(0, dp(32), 1f);
        thirdA.setMargins(0, 0, dp(3), 0);
        LinearLayout.LayoutParams thirdB = new LinearLayout.LayoutParams(0, dp(32), 1f);
        thirdB.setMargins(dp(3), 0, dp(3), 0);
        LinearLayout.LayoutParams thirdC = new LinearLayout.LayoutParams(0, dp(32), 1f);
        thirdC.setMargins(dp(3), 0, 0, 0);
        modeRow.addView(focalOffButton, thirdA);
        modeRow.addView(focalLineButton, thirdB);
        modeRow.addView(focalCropButton, thirdC);
        card.addView(modeRow, blockTopMargin(5));

        LinearLayout targetRow = new LinearLayout(this);
        targetRow.setOrientation(LinearLayout.HORIZONTAL);
        targetRow.setGravity(Gravity.CENTER_VERTICAL);
        TextView targetLabel = Ui.label(this, "目标焦段", 9.2f, Ui.TEXT);
        targetLabel.setTypeface(Ui.MEDIUM);
        targetRow.addView(targetLabel);
        targetRow.addView(new Space(this), new LinearLayout.LayoutParams(
                0, 1, 1f));

        focalInput = new EditText(this);
        focalInput.setSingleLine(true);
        focalInput.setInputType(android.text.InputType.TYPE_CLASS_NUMBER
                | android.text.InputType.TYPE_NUMBER_FLAG_DECIMAL);
        focalInput.setImeOptions(EditorInfo.IME_ACTION_DONE);
        focalInput.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
        focalInput.setTextColor(Ui.ACCENT);
        focalInput.setTypeface(Ui.MEDIUM);
        focalInput.setGravity(Gravity.CENTER);
        focalInput.setIncludeFontPadding(false);
        focalInput.setPadding(dp(6), 0, dp(6), 0);
        focalInput.setBackground(Ui.rounded(this, 0x16FFFFFF, 7,
                0x33FFFFFF, 0.8f));
        focalInput.setSelectAllOnFocus(false);
        focalInput.setOnEditorActionListener(new TextView.OnEditorActionListener() {
            @Override
            public boolean onEditorAction(TextView v, int actionId, android.view.KeyEvent event) {
                if (actionId == EditorInfo.IME_ACTION_DONE) {
                    applyFocalTargetFromInput();
                    return true;
                }
                return false;
            }
        });
        LinearLayout.LayoutParams inputParams = new LinearLayout.LayoutParams(
                dp(66), dp(30));
        inputParams.setMargins(0, 0, dp(5), 0);
        targetRow.addView(focalInput, inputParams);
        TextView mm = Ui.label(this, "mm", 8.0f, Ui.TEXT_DIM);
        targetRow.addView(mm);
        TextView apply = makeSmallChoice("应用", true);
        apply.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                applyFocalTargetFromInput();
            }
        });
        LinearLayout.LayoutParams applyParams = new LinearLayout.LayoutParams(
                dp(48), dp(30));
        applyParams.setMargins(dp(7), 0, 0, 0);
        targetRow.addView(apply, applyParams);
        card.addView(targetRow, blockTopMargin(7));
        updateFocalInputText();

        focalHint = Ui.label(this, "", 7.7f, Ui.TEXT_DIM);
        focalHint.setMaxLines(2);
        focalHint.setLineSpacing(dp(1), 1.0f);
        card.addView(focalHint, blockTopMargin(3));

        TextView cropNote = Ui.label(this,
                "框线只画参考线；裁切会让相机中心变焦，EV 平均测光也随之只计算裁切区域。",
                7.3f, Ui.TEXT_FAINT);
        cropNote.setMaxLines(2);
        card.addView(cropNote, blockTopMargin(2));

        LinearLayout footer = new LinearLayout(this);
        footer.setOrientation(LinearLayout.HORIZONTAL);
        footer.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);

        TextView reset = Ui.label(this, "恢复默认", 9.2f, Ui.TEXT_DIM);
        reset.setGravity(Gravity.CENTER);
        Ui.padding(reset, 12, 7, 12, 7);
        reset.setBackground(Ui.ripple(this, 0x12FFFFFF, 12,
                0x22FFFFFF, 0.7f));
        reset.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                transparency.setValue(DEFAULT_PANEL_TRANSPARENCY);
                evFont.setValue(DEFAULT_FONT_SCALE);
                rulerFont.setValue(DEFAULT_FONT_SCALE);
                rulerSpan.setValue(DEFAULT_RULER_SPAN_STOPS);
                leftWidth.setValue(WINDOW_WIDTH_DP);
                rightWidth.setValue(SIDE_PANEL_WIDTH_DP);
                leftSlot = SLOT_METERING;
                rightSlot = SLOT_RULER;
                persistSlotPrefs();
                applyPanelPlacement();
                refreshSlotChoiceUi();
                setTapAction(TAP_LOCK);
                focalMode = FOCAL_OFF;
                focalTargetMm = DEFAULT_FOCAL_TARGET_MM;
                getPreferences().edit()
                        .putInt(KEY_FOCAL_MODE, focalMode)
                        .putFloat(KEY_FOCAL_TARGET_MM, focalTargetMm)
                        .apply();
                updateFocalInputText();
                applyFocalSettings();
            }
        });
        footer.addView(reset, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(36)));

        TextView done = Ui.label(this, "完  成", 10.2f, 0xFF121212);
        done.setTypeface(Ui.MEDIUM);
        done.setGravity(Gravity.CENTER);
        Ui.padding(done, 18, 8, 18, 8);
        done.setBackground(Ui.ripple(this, Ui.ACCENT, 11, Ui.ACCENT, 0.6f));
        done.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                dismissModal();
            }
        });
        LinearLayout.LayoutParams doneParams = new LinearLayout.LayoutParams(
                dp(96), dp(38));
        doneParams.setMargins(dp(8), 0, 0, 0);
        footer.addView(done, doneParams);
        card.addView(footer, blockTopMargin(8));

        refreshFocalUi();
        showModalScrollable(card, 520);
    }

    private TextView sectionLabel(String text) {
        TextView view = Ui.label(this, text, 7.8f, Ui.TEXT_FAINT);
        view.setLetterSpacing(0.14f);
        view.setTypeface(Ui.MEDIUM);
        return view;
    }

    private TextView makeChoiceButton(String text) {
        TextView view = Ui.label(this, text, 9.0f, Ui.TEXT_DIM);
        view.setTypeface(Ui.MEDIUM);
        view.setGravity(Gravity.CENTER);
        view.setBackground(Ui.ripple(this, 0x14FFFFFF, 7,
                0x28FFFFFF, 0.8f));
        return view;
    }

    private TextView makeSmallChoice(String text, boolean accent) {
        TextView view = Ui.label(this, text, 8.6f, accent ? 0xFF141414 : Ui.TEXT_DIM);
        view.setTypeface(Ui.MEDIUM);
        view.setGravity(Gravity.CENTER);
        view.setBackground(Ui.ripple(this,
                accent ? Ui.ACCENT : 0x14FFFFFF, 7,
                accent ? Ui.ACCENT : 0x28FFFFFF, 0.8f));
        return view;
    }

    /** Called whenever a slider settles on a new value inside its range. */
    private interface SliderChangeListener {
        void onChanged(int value);
    }

    /** Title, range hint and live value on one line, with a seek bar underneath. */
    private final class SliderRowView {
        private final SeekBar seekBar;
        private final TextView valueView;
        private final int min;
        private final int max;
        private final String unit;
        private final SliderChangeListener listener;

        SliderRowView(LinearLayout parent, String title, String range,
                      int initialValue, int min, int max, String unit,
                      SliderChangeListener listener) {
            this.min = min;
            this.max = max;
            this.unit = unit;
            this.listener = listener;

            LinearLayout group = new LinearLayout(MainActivity.this);
            group.setOrientation(LinearLayout.VERTICAL);

            LinearLayout titleRow = new LinearLayout(MainActivity.this);
            titleRow.setOrientation(LinearLayout.HORIZONTAL);
            titleRow.setGravity(Gravity.CENTER_VERTICAL);
            TextView label = Ui.label(MainActivity.this, title, 9.4f, Ui.TEXT);
            label.setTypeface(Ui.MEDIUM);
            titleRow.addView(label);
            TextView rangeView = Ui.label(MainActivity.this, range, 7.3f, Ui.TEXT_FAINT);
            LinearLayout.LayoutParams rangeParams = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT);
            rangeParams.setMargins(dp(7), dp(1), 0, 0);
            titleRow.addView(rangeView, rangeParams);
            titleRow.addView(new Space(MainActivity.this),
                    new LinearLayout.LayoutParams(0, 1, 1f));

            valueView = Ui.label(MainActivity.this,
                    initialValue + unit, 12f, Ui.ACCENT);
            valueView.setTypeface(Ui.MEDIUM);
            valueView.setFontFeatureSettings("'tnum'");
            titleRow.addView(valueView);
            group.addView(titleRow);

            seekBar = new SeekBar(MainActivity.this);
            seekBar.setMax(max - min);
            seekBar.setProgress(Math.max(0, Math.min(max - min, initialValue - min)));
            seekBar.setContentDescription(title);
            seekBar.setProgressTintList(ColorStateList.valueOf(Ui.ACCENT));
            seekBar.setThumbTintList(ColorStateList.valueOf(Ui.ACCENT));
            seekBar.setProgressBackgroundTintList(
                    ColorStateList.valueOf(0x33FFFFFF));
            seekBar.setPadding(dp(3), 0, dp(3), 0);
            seekBar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
                @Override
                public void onProgressChanged(SeekBar bar, int progress, boolean fromUser) {
                    int value = SliderRowView.this.min + progress;
                    valueView.setText(value + SliderRowView.this.unit);
                    SliderRowView.this.listener.onChanged(value);
                }

                @Override
                public void onStartTrackingTouch(SeekBar bar) {
                }

                @Override
                public void onStopTrackingTouch(SeekBar bar) {
                }
            });
            LinearLayout.LayoutParams seekParams = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, dp(30));
            seekParams.setMargins(0, 1, 0, 0);
            group.addView(seekBar, seekParams);
            parent.addView(group, blockTopMargin(4));
        }

        void setValue(int value) {
            int clamped = Math.max(min, Math.min(max, value));
            int progress = clamped - min;
            if (seekBar.getProgress() == progress) {
                valueView.setText(clamped + unit);
                listener.onChanged(clamped);
            } else {
                seekBar.setProgress(progress);
            }
        }
    }

    private void applyCalibrationDelta(double delta, TextView offsetView) {
        double value = calibrationEv + delta;
        if (value > MAX_CALIBRATION) {
            value = MAX_CALIBRATION;
        }
        if (value < -MAX_CALIBRATION) {
            value = -MAX_CALIBRATION;
        }
        value = Math.round(value * 10.0) / 10.0;
        calibrationEv = value;
        setCalibration(calibrationEv);
        offsetView.setText(String.format(Locale.US, "%+.1f EV", calibrationEv));
    }

    private void setCalibration(double value) {
        calibrationEv = value;
        getPreferences().edit().putFloat(KEY_CALIBRATION, (float) value).apply();
        if (state == MeterState.METERED && lastSample != null) {
            try {
                ev100 = computeEvFromSample(lastSample);
                computePair();
                refreshUi();
            } catch (RuntimeException ignored) {
                // Keep the last good reading if calibration math fails.
            }
        }
    }

    private View buildSampleInfoBox() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setBackground(Ui.rounded(this, 0x14FFFFFF, 10, 0x1AFFFFFF, 0.7f));
        box.setPadding(dp(10), dp(8), dp(10), dp(8));

        if (lastSample == null) {
            TextView empty = Ui.label(this, "尚未测光 · 完成一次测光后可查看相机参数",
                    8.8f, Ui.TEXT_FAINT);
            box.addView(empty);
            return box;
        }

        CameraMeter.ExposureInfo camera = lastSample.exposure;
        String cameraLine = String.format(Locale.US,
                "手机镜头  %s  ·  ISO %d  ·  %s",
                MeterMath.formatAperture(camera.aperture),
                camera.iso,
                MeterMath.formatShutter(camera.exposureNs / 1_000_000_000.0));
        TextView title = Ui.label(this, "最近一次测光", 8.0f, Ui.TEXT_FAINT);
        title.setLetterSpacing(0.10f);
        TextView one = Ui.label(this, cameraLine, 9.2f, Ui.TEXT);
        one.setTypeface(Ui.MONO);
        TextView two = Ui.label(this, String.format(Locale.US,
                        "平均亮度 %.1f%%  ·  高光削顶 %.1f%%  ·  %s",
                        lastSample.luma.meanLinear * 100,
                        lastSample.luma.clippedFraction * 100,
                        qualityLabel(lastSample)),
                8.8f, Ui.TEXT_DIM);
        TextView three = Ui.label(this, "场景 EV100  " + MeterMath.formatEv(ev100)
                        + "  ·  当前 ISO " + iso,
                8.8f, Ui.TEXT_DIM);
        box.addView(title);
        box.addView(one, topMargin(4));
        box.addView(two, topMargin(2));
        box.addView(three, topMargin(2));
        return box;
    }

    // ── Modal plumbing ─────────────────────────────────────────────────────

    private LinearLayout buildSheetCard(int maxWidthDp) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(Ui.rounded(this, 0xF21A1C20, 20, 0x2AFFFFFF, 0.8f));
        card.setPadding(dp(20), dp(15), dp(20), dp(15));
        card.setClickable(true);
        card.setFocusable(true);
        card.setOnClickListener(noOp);
        card.setElevation(dp(14));
        return card;
    }

    private LinearLayout sheetHeader(String title, String overline, final Runnable close) {
        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);

        LinearLayout text = new LinearLayout(this);
        text.setOrientation(LinearLayout.VERTICAL);
        TextView over = Ui.label(this, overline, 7.5f, Ui.TEXT_FAINT);
        over.setLetterSpacing(0.15f);
        TextView name = Ui.label(this, title, 18f, Ui.TEXT);
        name.setTypeface(Ui.MEDIUM);
        text.addView(over);
        text.addView(name, topMargin(2));
        header.addView(text, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView closeView = Ui.label(this, "关闭", 9.0f, Ui.TEXT_DIM);
        closeView.setGravity(Gravity.CENTER);
        Ui.padding(closeView, 11, 6, 11, 6);
        closeView.setBackground(Ui.ripple(this, 0x14FFFFFF, 15, 0x1AFFFFFF, 0.7f));
        closeView.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                close.run();
            }
        });
        header.addView(closeView);
        return header;
    }

    private void showModal(LinearLayout card, int maxWidthDp) {
        modalLayer.removeAllViews();
        int screenWidth = getResources().getDisplayMetrics().widthPixels;
        int width = Math.min(dp(maxWidthDp), screenWidth - dp(44));
        FrameLayout.LayoutParams params = new FrameLayout.LayoutParams(
                width, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER);
        modalLayer.addView(card, params);
        modalLayer.setAlpha(0f);
        modalLayer.setVisibility(View.VISIBLE);
        modalLayer.animate().alpha(1f).setDuration(150).start();
    }

    private void showModalScrollable(LinearLayout card, int maxWidthDp) {
        modalLayer.removeAllViews();
        int screenWidth = getResources().getDisplayMetrics().widthPixels;
        int screenHeight = getResources().getDisplayMetrics().heightPixels;
        int width = Math.min(dp(maxWidthDp), screenWidth - dp(32));
        int height = Math.min(screenHeight - dp(24), dp(portraitUi ? 560 : 342));

        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setClipToPadding(false);
        scroll.setVerticalScrollBarEnabled(false);
        scroll.setOverScrollMode(View.OVER_SCROLL_NEVER);
        scroll.addView(card, new ScrollView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));

        FrameLayout.LayoutParams params = new FrameLayout.LayoutParams(
                width, height, Gravity.CENTER);
        modalLayer.addView(scroll, params);
        modalLayer.setAlpha(0f);
        modalLayer.setVisibility(View.VISIBLE);
        modalLayer.animate().alpha(1f).setDuration(150).start();
    }

    private void dismissModal() {
        if (modalLayer == null || modalLayer.getVisibility() != View.VISIBLE) {
            return;
        }
        modalLayer.animate().cancel();
        modalLayer.setVisibility(View.GONE);
        modalLayer.removeAllViews();
        modalLayer.setAlpha(1f);
    }

    // ── Blocking message / permission panels ───────────────────────────────

    private void showLoadingPanel(String message) {
        blockerType = "loading";
        blockerLayer.removeAllViews();
        blockerLayer.setVisibility(View.VISIBLE);
        blockerLayer.setBackgroundColor(0x33000000);

        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.HORIZONTAL);
        card.setGravity(Gravity.CENTER_VERTICAL);
        card.setBackground(Ui.rounded(this, 0xEE16181B, 16, 0x24FFFFFF, 0.8f));
        card.setPadding(dp(18), dp(14), dp(20), dp(14));

        ProgressBar bar = new ProgressBar(this);
        bar.setIndeterminate(true);
        bar.setIndeterminateTintList(ColorStateList.valueOf(Ui.ACCENT));
        LinearLayout.LayoutParams barParams = new LinearLayout.LayoutParams(dp(24), dp(24));
        barParams.setMargins(0, 0, dp(12), 0);
        card.addView(bar, barParams);
        TextView text = Ui.label(this, message, 10.5f, Ui.TEXT);
        card.addView(text);

        FrameLayout.LayoutParams params = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER);
        blockerLayer.addView(card, params);
    }

    private void showPermissionPanel() {
        blockerType = "permission";
        blockerLayer.removeAllViews();
        blockerLayer.setVisibility(View.VISIBLE);
        blockerLayer.setBackgroundColor(0xE6000000);

        LinearLayout card = buildMessageCard(
                "CAMERA ACCESS",
                "需要相机权限",
                "测光表需要读取后置摄像头的实时画面，才能计算当前环境的 EV。\n\n"
                        + "本应用不会拍照、不会保存照片，也不会访问网络。",
                "允许使用相机",
                new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        requestCameraPermission();
                    }
                },
                "打开系统设置",
                new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        openAppSettings();
                    }
                });
        showBlockerCard(card, 450);
    }

    private void showErrorPanel(String message) {
        blockerType = "error";
        blockerLayer.removeAllViews();
        blockerLayer.setVisibility(View.VISIBLE);
        blockerLayer.setBackgroundColor(0xE6000000);

        LinearLayout card = buildMessageCard(
                "CAMERA OFFLINE",
                "相机未能启动",
                message + "\n\n请确认没有其他相机应用占用镜头，然后重试。",
                "重  试",
                new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        retryCamera();
                    }
                },
                "打开系统设置",
                new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        openAppSettings();
                    }
                });
        showBlockerCard(card, 450);
    }

    private LinearLayout buildMessageCard(String overline, String title, String body,
                                          String primaryLabel,
                                          View.OnClickListener primaryAction,
                                          String secondaryLabel,
                                          View.OnClickListener secondaryAction) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(Ui.rounded(this, 0xF21A1C20, 22, 0x2AFFFFFF, 0.8f));
        card.setPadding(dp(24), dp(22), dp(24), dp(22));
        card.setClickable(true);

        TextView over = Ui.label(this, overline, 7.6f, Ui.ACCENT);
        over.setLetterSpacing(0.18f);
        card.addView(over, blockTopMargin(0));
        TextView titleView = Ui.label(this, title, 21f, Ui.TEXT);
        titleView.setTypeface(Ui.MEDIUM);
        card.addView(titleView, topMargin(4));

        TextView bodyView = Ui.label(this, body, 10.0f, Ui.TEXT_DIM);
        bodyView.setMaxLines(7);
        bodyView.setLineSpacing(dp(2), 1.03f);
        card.addView(bodyView, blockTopMargin(10));

        LinearLayout buttons = new LinearLayout(this);
        buttons.setOrientation(LinearLayout.HORIZONTAL);
        buttons.setGravity(Gravity.CENTER_VERTICAL);

        TextView primary = Ui.label(this, primaryLabel, 10.5f, 0xFF121212);
        primary.setTypeface(Ui.MEDIUM);
        primary.setGravity(Gravity.CENTER);
        Ui.padding(primary, 16, 9, 16, 9);
        primary.setBackground(Ui.ripple(this, Ui.ACCENT, 12, Ui.ACCENT, 0.6f));
        primary.setOnClickListener(primaryAction);
        buttons.addView(primary, new LinearLayout.LayoutParams(0, dp(42), 1f));

        TextView secondary = Ui.label(this, secondaryLabel, 9.4f, Ui.TEXT_DIM);
        secondary.setGravity(Gravity.CENTER);
        Ui.padding(secondary, 12, 8, 12, 8);
        secondary.setBackground(Ui.ripple(this, 0x12FFFFFF, 12, 0x22FFFFFF, 0.7f));
        secondary.setOnClickListener(secondaryAction);
        LinearLayout.LayoutParams secondaryParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(42));
        secondaryParams.setMargins(dp(9), 0, 0, 0);
        buttons.addView(secondary, secondaryParams);

        card.addView(buttons, blockTopMargin(16));
        TextView privacy = Ui.label(this,
                "无拍照 · 无存储 · 无网络", 7.8f, Ui.TEXT_FAINT);
        privacy.setGravity(Gravity.CENTER);
        privacy.setLetterSpacing(0.08f);
        card.addView(privacy, blockTopMargin(10));
        return card;
    }

    private void showBlockerCard(LinearLayout card, int widthDp) {
        int screenWidth = getResources().getDisplayMetrics().widthPixels;
        int width = Math.min(dp(widthDp), screenWidth - dp(44));
        FrameLayout.LayoutParams params = new FrameLayout.LayoutParams(
                width, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER);
        blockerLayer.addView(card, params);
    }

    private void hideBlocker() {
        if (blockerLayer != null) {
            blockerLayer.removeAllViews();
            blockerLayer.setVisibility(View.GONE);
        }
        blockerType = null;
    }

    // ── Camera permission / lifecycle ──────────────────────────────────────

    private boolean hasCameraPermission() {
        return checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED;
    }

    private void requestCameraPermission() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            requestPermissions(new String[]{Manifest.permission.CAMERA}, REQUEST_CAMERA);
        }
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions,
                                           int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode != REQUEST_CAMERA) {
            return;
        }
        boolean granted = grantResults.length > 0
                && grantResults[0] == PackageManager.PERMISSION_GRANTED;
        if (granted) {
            hideBlocker();
            startCamera();
        } else {
            showPermissionPanel();
            toast("没有相机权限，无法读取取景画面");
        }
    }

    private void startCamera() {
        if (cameraMeter == null || cameraStarted || !resumed) {
            return;
        }
        if (!hasCameraPermission()) {
            showPermissionPanel();
            return;
        }
        cameraStarted = true;
        cameraReady = false;
        showLoadingPanel("正在启动相机");
        cameraMeter.start();
        handler.removeCallbacks(cameraStartTimeout);
        handler.postDelayed(cameraStartTimeout, 6500);
        refreshUi();
    }

    private void openAppSettings() {
        try {
            Intent intent = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.parse("package:" + getPackageName()));
            startActivity(intent);
        } catch (ActivityNotFoundException e) {
            toast("无法打开系统设置");
        }
    }

    // ── Window / prefs / helpers ───────────────────────────────────────────

    private void loadPrefs() {
        SharedPreferences prefs = getPreferences();
        iso = MeterMath.ISOS[MeterMath.isoIndex(prefs.getInt(KEY_ISO, 100))];
        calibrationEv = prefs.getFloat(KEY_CALIBRATION, 0f);
        if (calibrationEv > MAX_CALIBRATION) {
            calibrationEv = MAX_CALIBRATION;
        }
        if (calibrationEv < -MAX_CALIBRATION) {
            calibrationEv = -MAX_CALIBRATION;
        }
        panelTransparencyPercent = prefs.getInt(
                KEY_PANEL_TRANSPARENCY, DEFAULT_PANEL_TRANSPARENCY);
        panelTransparencyPercent = Math.max(0, Math.min(100, panelTransparencyPercent));
        evFontScalePercent = clampFontScale(prefs.getInt(
                KEY_EV_FONT_SCALE, DEFAULT_FONT_SCALE));
        rulerFontScalePercent = clampFontScale(prefs.getInt(
                KEY_RULER_FONT_SCALE, DEFAULT_FONT_SCALE));
        rulerSpanStops = Math.max(MIN_RULER_SPAN_STOPS, Math.min(
                MAX_RULER_SPAN_STOPS,
                prefs.getInt(KEY_RULER_SPAN, DEFAULT_RULER_SPAN_STOPS)));
        portraitUi = prefs.getBoolean(KEY_UI_PORTRAIT, false);
        tapAction = readTapAction(prefs);
        leftSlot = clampSlot(prefs.getInt(KEY_LEFT_SLOT, SLOT_METERING));
        rightSlot = clampSlot(prefs.getInt(KEY_RIGHT_SLOT, SLOT_RULER));
        if (leftSlot != SLOT_NONE && leftSlot == rightSlot) {
            rightSlot = leftSlot == SLOT_METERING ? SLOT_RULER : SLOT_METERING;
        }
        leftWidthDp = clampSidebarWidth(true,
                prefs.getInt(KEY_LEFT_WIDTH, WINDOW_WIDTH_DP));
        rightWidthDp = clampSidebarWidth(false,
                prefs.getInt(KEY_RIGHT_WIDTH, SIDE_PANEL_WIDTH_DP));
        focalMode = prefs.getInt(KEY_FOCAL_MODE, FOCAL_OFF);
        if (focalMode != FOCAL_OFF && focalMode != FOCAL_LINE && focalMode != FOCAL_CROP) {
            focalMode = FOCAL_OFF;
        }
        focalTargetMm = clampFocalTarget(prefs.getFloat(
                KEY_FOCAL_TARGET_MM, DEFAULT_FOCAL_TARGET_MM));
    }

    private int clampFontScale(int percent) {
        return Math.max(MIN_FONT_SCALE, Math.min(MAX_FONT_SCALE, percent));
    }

    private static int clampSlot(int value) {
        return value < SLOT_NONE || value > SLOT_RULER ? SLOT_NONE : value;
    }

    private static int clampSidebarWidth(boolean leftSide, int valueDp) {
        int min = leftSide ? MIN_LEFT_WIDTH_DP : MIN_RIGHT_WIDTH_DP;
        int max = leftSide ? MAX_LEFT_WIDTH_DP : MAX_RIGHT_WIDTH_DP;
        return Math.max(min, Math.min(max, valueDp));
    }

    /** The docked window's width on one side, excluding the fixed rail. */
    private int sidebarWidth(boolean leftSide) {
        return leftSide ? leftWidthDp : rightWidthDp;
    }

    private void setSidebarWidth(boolean leftSide, int valueDp) {
        int clamped = clampSidebarWidth(leftSide, valueDp);
        if (leftSide) {
            leftWidthDp = clamped;
        } else {
            rightWidthDp = clamped;
        }
        getPreferences().edit()
                .putInt(leftSide ? KEY_LEFT_WIDTH : KEY_RIGHT_WIDTH, clamped)
                .apply();
        applySidebarWidths();
    }

    /**
     * Resize the docked windows in place. Re-assigning layout parameters keeps
     * the view hierarchy intact, so dragging a slider never re-creates the
     * rulers or loses focus and scroll position.
     */
    private void applySidebarWidths() {
        resizeWindow(leftSlot, leftWidthDp);
        resizeWindow(rightSlot, rightWidthDp);
        refreshTopBarInset();
    }

    private void resizeWindow(int slot, int widthDp) {
        if (slot == SLOT_NONE) {
            return;
        }
        LinearLayout window = slot == SLOT_METERING ? meteringWindow : rulerWindow;
        if (window == null
                || !(window.getLayoutParams() instanceof LinearLayout.LayoutParams)) {
            return;
        }
        LinearLayout.LayoutParams params =
                (LinearLayout.LayoutParams) window.getLayoutParams();
        if (params.width != dp(widthDp)) {
            params.width = dp(widthDp);
            window.setLayoutParams(params);
        }
    }

    private SharedPreferences getPreferences() {
        return getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    private void configureWindow() {
        setRequestedOrientation(portraitUi
                ? ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
                : ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE);
        Window window = getWindow();
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        window.addFlags(WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS);
        window.setStatusBarColor(Color.TRANSPARENT);
        window.setNavigationBarColor(Color.TRANSPARENT);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            WindowManager.LayoutParams attributes = window.getAttributes();
            attributes.layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
            window.setAttributes(attributes);
        }
        hideSystemUi();
    }

    private void hideSystemUi() {
        Window window = getWindow();
        if (window == null) {
            return;
        }
        window.getDecorView().setSystemUiVisibility(
                View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                        | View.SYSTEM_UI_FLAG_FULLSCREEN
                        | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                        | View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                        | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                        | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION);
    }

    private TextView makeActionButton(String text, int heightDp) {
        TextView view = Ui.label(this, text, 11.8f, 0xFF121212);
        view.setTypeface(Ui.MEDIUM);
        view.setGravity(Gravity.CENTER);
        view.setLetterSpacing(0.13f);
        view.setBackground(Ui.ripple(this, Ui.ACCENT, 12, Ui.ACCENT, 0.6f));
        return view;
    }

    private TextView smallRoundButton(String text) {
        TextView view = Ui.label(this, text, 17f, Ui.TEXT);
        view.setTypeface(Ui.MEDIUM);
        view.setGravity(Gravity.CENTER);
        view.setIncludeFontPadding(false);
        view.setBackground(Ui.ripple(this, 0x1AFFFFFF, 9, 0x2BFFFFFF, 0.8f));
        return view;
    }

    private View dividerLine() {
        View view = new View(this);
        view.setBackgroundColor(0x1AFFFFFF);
        return view;
    }

    private LinearLayout.LayoutParams dividerParams(int topDp, int bottomDp) {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, dp(0.7f)));
        params.setMargins(0, dp(topDp), 0, dp(bottomDp));
        return params;
    }

    private LinearLayout.LayoutParams topMargin(int topDp) {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        params.setMargins(0, dp(topDp), 0, 0);
        return params;
    }

    private LinearLayout.LayoutParams blockTopMargin(int topDp) {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        params.setMargins(0, dp(topDp), 0, 0);
        return params;
    }

    private FrameLayout.LayoutParams fullParams() {
        return new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
    }

    private int dp(float value) {
        return Ui.dp(this, value);
    }

    private void toast(String message) {
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show();
    }

    private static String[] apertureLabels() {
        String[] labels = new String[MeterMath.APERTURES.length];
        for (int i = 0; i < labels.length; i++) {
            labels[i] = MeterMath.formatAperture(MeterMath.APERTURES[i]);
        }
        return labels;
    }

    private static String[] shutterLabels() {
        String[] labels = new String[MeterMath.SHUTTERS.length];
        for (int i = 0; i < labels.length; i++) {
            labels[i] = MeterMath.formatShutter(MeterMath.SHUTTERS[i]);
        }
        return labels;
    }

    private static boolean[] apertureMajorFlags() {
        boolean[] flags = new boolean[MeterMath.APERTURES.length];
        for (int i = 0; i < flags.length; i++) {
            flags[i] = MeterMath.isApertureMajor(i);
        }
        return flags;
    }

    private static boolean[] shutterMajorFlags() {
        boolean[] flags = new boolean[MeterMath.SHUTTERS.length];
        for (int i = 0; i < flags.length; i++) {
            flags[i] = MeterMath.isShutterMajor(i);
        }
        return flags;
    }

    private final View.OnClickListener noOp = new View.OnClickListener() {
        @Override
        public void onClick(View v) {
            // Buttons inside the cards handle their own taps. This click listener
            // only prevents card background taps from reaching the viewfinder.
        }
    };
}
