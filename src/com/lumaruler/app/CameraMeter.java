package com.lumaruler.app;

import android.Manifest;
import android.content.Context;
import android.content.pm.PackageManager;
import android.graphics.ImageFormat;
import android.graphics.Rect;
import android.graphics.SurfaceTexture;
import android.hardware.camera2.CameraAccessException;
import android.hardware.camera2.CameraCaptureSession;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CameraDevice;
import android.hardware.camera2.CameraManager;
import android.hardware.camera2.CaptureRequest;
import android.hardware.camera2.CaptureResult;
import android.hardware.camera2.TotalCaptureResult;
import android.hardware.camera2.params.StreamConfigurationMap;
import android.media.Image;
import android.media.ImageReader;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Looper;
import android.util.Log;
import android.util.Size;
import android.util.SizeF;
import android.view.Surface;
import android.view.TextureView;

import java.util.Arrays;
import java.util.List;

/**
 * Camera2 preview plus on-demand average metering.
 *
 * <p>Preview frames are discarded until the user presses the meter button. For a
 * reading we lock auto exposure, skip two frames so the lock has taken effect, then
 * average the next Y plane and match it with the exposure metadata of that frame.</p>
 *
 * <p>The app never captures a still image and never writes to storage.</p>
 */
public final class CameraMeter {
    private static final String TAG = "CameraMeter";
    private static final long METER_TIMEOUT_MS = 1800L;

    public interface Listener {
        /**
         * Native dimensions and sensor orientation of the camera preview. Used
         * to size and rotate the display area without changing the aspect ratio.
         */
        void onPreviewSize(int width, int height, int sensorOrientation);

        /**
         * Physical focal length, computed 35 mm equivalent, and the largest
         * supported digital zoom. Equivalent is 0 when the sensor size is not
         * reported by the device.
         */
        void onLensInfo(float physicalFocalMm, float equivalentFocalMm,
                        float maxDigitalZoom);

        void onCameraReady();

        void onCameraError(String message);

        void onMeterResult(MeterSample sample);

        void onMeterFailed(String message);
    }

    public static final class ExposureInfo {
        public final long exposureNs;
        public final int iso;
        public final float aperture;
        public final int aeState;
        public final boolean aeLock;
        public final long sensorTimestamp;

        ExposureInfo(long exposureNs, int iso, float aperture, int aeState,
                     boolean aeLock, long sensorTimestamp) {
            this.exposureNs = exposureNs;
            this.iso = iso;
            this.aperture = aperture;
            this.aeState = aeState;
            this.aeLock = aeLock;
            this.sensorTimestamp = sensorTimestamp;
        }

        boolean isValid() {
            return exposureNs > 0 && iso > 0 && aperture > 0;
        }
    }

    public static final class MeterSample {
        public final MeterMath.LumaStats luma;
        public final ExposureInfo exposure;

        MeterSample(MeterMath.LumaStats luma, ExposureInfo exposure) {
            this.luma = luma;
            this.exposure = exposure;
        }
    }

    private final Context context;
    private final TextureView textureView;
    private final Listener listener;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final HandlerThread cameraThread;
    private final Handler cameraHandler;

    private CameraManager cameraManager;
    private CameraDevice cameraDevice;
    private CameraCaptureSession captureSession;
    private ImageReader imageReader;
    private Surface previewSurface;
    private SurfaceTexture previewTexture;
    private volatile Size previewSize;
    private Size analysisSize;
    private String cameraId;
    private float lensAperture = 1.8f;
    private int afMode = CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE;
    private int sensorOrientation = 90;
    private float physicalFocalLengthMm;
    private float equivalentFocalLengthMm;
    private float maxDigitalZoom = 1f;
    private Rect activeArray;
    private volatile float requestedCropZoom = 1f;

    private volatile boolean active;
    private boolean opening;
    private volatile boolean meteringPending;
    private boolean aeLocked;
    private int skipFrames;
    private volatile ExposureInfo lastExposure;

    private final Runnable meterTimeout = new Runnable() {
        @Override
        public void run() {
            if (meteringPending) {
                failMeteringInternal("测光超时：相机没有返回有效画面");
            }
        }
    };

    private final TextureView.SurfaceTextureListener surfaceTextureListener =
            new TextureView.SurfaceTextureListener() {
                @Override
                public void onSurfaceTextureAvailable(SurfaceTexture surface, int width, int height) {
                    if (active) {
                        cameraHandler.post(new Runnable() {
                            @Override
                            public void run() {
                                if (active) {
                                    openCameraInternal();
                                }
                            }
                        });
                    }
                }

                @Override
                public void onSurfaceTextureSizeChanged(SurfaceTexture surface, int width, int height) {
                    // TextureView resets the SurfaceTexture's default buffer
                    // size to its own bounds whenever it is resized. Restore
                    // the native preview size so the camera session is never
                    // negotiated with the view's layout dimensions.
                    Size size = previewSize;
                    if (surface != null && size != null) {
                        surface.setDefaultBufferSize(size.getWidth(), size.getHeight());
                    }
                }

                @Override
                public boolean onSurfaceTextureDestroyed(SurfaceTexture surface) {
                    cameraHandler.post(new Runnable() {
                        @Override
                        public void run() {
                            closeCameraInternal();
                        }
                    });
                    return true;
                }

                @Override
                public void onSurfaceTextureUpdated(SurfaceTexture surface) {
                    // Deliberately empty: preview frames are not analysed.
                }
            };

    private final CameraDevice.StateCallback deviceCallback = new CameraDevice.StateCallback() {
        @Override
        public void onOpened(CameraDevice camera) {
            opening = false;
            if (!active) {
                camera.close();
                return;
            }
            cameraDevice = camera;
            createSessionInternal();
        }

        @Override
        public void onDisconnected(CameraDevice camera) {
            opening = false;
            camera.close();
            if (cameraDevice == camera) {
                cameraDevice = null;
            }
            postError("相机连接已断开，请重试");
        }

        @Override
        public void onError(CameraDevice camera, int error) {
            opening = false;
            camera.close();
            if (cameraDevice == camera) {
                cameraDevice = null;
            }
            postError("相机启动失败（错误码 " + error + "）");
        }
    };

    private final CameraCaptureSession.CaptureCallback captureCallback =
            new CameraCaptureSession.CaptureCallback() {
                @Override
                public void onCaptureCompleted(CameraCaptureSession session,
                                               CaptureRequest request,
                                               TotalCaptureResult result) {
                    lastExposure = readExposureInfo(result);
                }

                @Override
                public void onCaptureFailed(CameraCaptureSession session,
                                            CaptureRequest request,
                                            android.hardware.camera2.CaptureFailure failure) {
                    if (meteringPending) {
                        failMeteringInternal("相机曝光请求失败，请重试");
                    }
                }
            };

    public CameraMeter(Context context, TextureView textureView, Listener listener) {
        this.context = context.getApplicationContext();
        this.textureView = textureView;
        this.listener = listener;
        this.cameraThread = new HandlerThread("LumaRulerCamera");
        this.cameraThread.start();
        this.cameraHandler = new Handler(cameraThread.getLooper());
        this.textureView.setSurfaceTextureListener(surfaceTextureListener);
    }

    public void start() {
        active = true;
        cameraHandler.post(new Runnable() {
            @Override
            public void run() {
                if (active && textureView.isAvailable()) {
                    openCameraInternal();
                }
            }
        });
    }

    public void stop() {
        active = false;
        cameraHandler.post(new Runnable() {
            @Override
            public void run() {
                closeCameraInternal();
            }
        });
    }

    public void shutdown() {
        active = false;
        cameraHandler.post(new Runnable() {
            @Override
            public void run() {
                closeCameraInternal();
                cameraThread.quitSafely();
            }
        });
    }

    /**
     * Lock AE and take exactly one average reading. The capture session keeps running,
     * but no further readings are made until this is called again.
     */
    public void measure() {
        cameraHandler.post(new Runnable() {
            @Override
            public void run() {
                if (meteringPending) {
                    return;
                }
                if (captureSession == null || cameraDevice == null) {
                    postMeterFailed("相机尚未就绪");
                    return;
                }
                meteringPending = true;
                skipFrames = 2;
                aeLocked = true;
                updateRepeatingInternal();
                cameraHandler.removeCallbacks(meterTimeout);
                cameraHandler.postDelayed(meterTimeout, METER_TIMEOUT_MS);
            }
        });
    }

    /**
     * Set a centre digital crop, expressed relative to the normal preview field
     * of view. 1.0 keeps the whole frame. The crop is applied in Camera2 so the
     * preview and the metering frame always see the same composition.
     */
    public void setCropZoom(float zoom) {
        final float requested = Math.max(1f, Math.min(40f, zoom));
        cameraHandler.post(new Runnable() {
            @Override
            public void run() {
                requestedCropZoom = requested;
                if (captureSession != null) {
                    updateRepeatingInternal();
                }
            }
        });
    }

    /** Restore continuous auto exposure for the next reading. */
    public void releaseAutoExposure() {
        cameraHandler.post(new Runnable() {
            @Override
            public void run() {
                cameraHandler.removeCallbacks(meterTimeout);
                meteringPending = false;
                aeLocked = false;
                updateRepeatingInternal();
            }
        });
    }

    private boolean hasCameraPermission() {
        return context.checkSelfPermission(Manifest.permission.CAMERA)
                == PackageManager.PERMISSION_GRANTED;
    }

    private void openCameraInternal() {
        if (!active || opening || cameraDevice != null) {
            return;
        }
        if (!hasCameraPermission()) {
            postError("没有相机权限");
            return;
        }
        if (captureSession != null) {
            return;
        }
        if (previewSurface != null || imageReader != null) {
            closeCameraInternal();
        }

        cameraManager = (CameraManager) context.getSystemService(Context.CAMERA_SERVICE);
        if (cameraManager == null) {
            postError("无法访问相机服务");
            return;
        }

        CameraCharacteristics chosen = null;
        String fallbackId = null;
        CameraCharacteristics fallback = null;
        try {
            for (String id : cameraManager.getCameraIdList()) {
                CameraCharacteristics characteristics;
                try {
                    characteristics = cameraManager.getCameraCharacteristics(id);
                } catch (CameraAccessException e) {
                    continue;
                }
                StreamConfigurationMap map =
                        characteristics.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP);
                if (map == null || map.getOutputSizes(ImageFormat.YUV_420_888) == null
                        || map.getOutputSizes(SurfaceTexture.class) == null) {
                    continue;
                }
                Integer facing = characteristics.get(CameraCharacteristics.LENS_FACING);
                if (facing != null && facing == CameraCharacteristics.LENS_FACING_BACK) {
                    chosen = characteristics;
                    cameraId = id;
                    break;
                }
                if (fallback == null) {
                    fallback = characteristics;
                    fallbackId = id;
                }
            }
            if (chosen == null && fallback != null) {
                chosen = fallback;
                cameraId = fallbackId;
            }
        } catch (CameraAccessException e) {
            postError("读取相机列表失败：" + e.getMessage());
            return;
        }

        if (chosen == null || cameraId == null) {
            postError("没有找到可用的后置摄像头");
            return;
        }

        try {
            StreamConfigurationMap map =
                    chosen.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP);
            if (map == null) {
                postError("相机不支持必要的输出格式");
                return;
            }
            previewSize = choosePreviewSize(map.getOutputSizes(SurfaceTexture.class));
            analysisSize = chooseAnalysisSize(map.getOutputSizes(ImageFormat.YUV_420_888));
            if (previewSize == null || analysisSize == null) {
                postError("相机不支持预览或测光输出");
                return;
            }

            Integer orientation = chosen.get(CameraCharacteristics.SENSOR_ORIENTATION);
            if (orientation != null) {
                sensorOrientation = orientation;
            }

            physicalFocalLengthMm = 0f;
            equivalentFocalLengthMm = 0f;
            float[] focalLengths = chosen.get(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS);
            if (focalLengths != null && focalLengths.length > 0 && focalLengths[0] > 0) {
                physicalFocalLengthMm = focalLengths[0];
            }
            SizeF sensorSize = chosen.get(CameraCharacteristics.SENSOR_INFO_PHYSICAL_SIZE);
            if (sensorSize != null && sensorSize.getWidth() > 0 && sensorSize.getHeight() > 0
                    && physicalFocalLengthMm > 0) {
                double diagonalMm = Math.hypot(sensorSize.getWidth(), sensorSize.getHeight());
                if (diagonalMm > 0.1) {
                    equivalentFocalLengthMm = (float)
                            (physicalFocalLengthMm * 43.266615 / diagonalMm);
                }
            }

            Float maxZoom = chosen.get(CameraCharacteristics.SCALER_AVAILABLE_MAX_DIGITAL_ZOOM);
            maxDigitalZoom = maxZoom != null && maxZoom > 1f ? maxZoom : 1f;
            activeArray = chosen.get(CameraCharacteristics.SENSOR_INFO_ACTIVE_ARRAY_SIZE);

            float[] apertures = chosen.get(CameraCharacteristics.LENS_INFO_AVAILABLE_APERTURES);
            if (apertures != null && apertures.length > 0 && apertures[0] > 0) {
                lensAperture = apertures[0];
            }

            int[] afModes = chosen.get(CameraCharacteristics.CONTROL_AF_AVAILABLE_MODES);
            afMode = CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE;
            if (afModes != null && afModes.length > 0) {
                boolean continuous = false;
                boolean auto = false;
                for (int mode : afModes) {
                    if (mode == CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE) {
                        continuous = true;
                    }
                    if (mode == CaptureRequest.CONTROL_AF_MODE_AUTO) {
                        auto = true;
                    }
                }
                if (!continuous) {
                    afMode = auto ? CaptureRequest.CONTROL_AF_MODE_AUTO
                            : CaptureRequest.CONTROL_AF_MODE_OFF;
                }
            } else {
                afMode = CaptureRequest.CONTROL_AF_MODE_OFF;
            }

            SurfaceTexture texture = textureView.getSurfaceTexture();
            if (texture == null) {
                postError("取景画面尚未就绪");
                return;
            }
            previewTexture = texture;
            texture.setDefaultBufferSize(previewSize.getWidth(), previewSize.getHeight());
            previewSurface = new Surface(texture);
            imageReader = ImageReader.newInstance(
                    analysisSize.getWidth(), analysisSize.getHeight(),
                    ImageFormat.YUV_420_888, 3);
            imageReader.setOnImageAvailableListener(new ImageReader.OnImageAvailableListener() {
                @Override
                public void onImageAvailable(ImageReader reader) {
                    handleImageAvailable(reader);
                }
            }, cameraHandler);

            opening = true;
            cameraManager.openCamera(cameraId, deviceCallback, cameraHandler);
        } catch (CameraAccessException e) {
            opening = false;
            postError("相机打开失败：" + e.getMessage());
        } catch (SecurityException e) {
            opening = false;
            postError("相机权限被拒绝");
        } catch (IllegalArgumentException e) {
            opening = false;
            postError("相机参数不受支持：" + e.getMessage());
        } catch (Exception e) {
            opening = false;
            postError("相机初始化失败：" + e.getMessage());
        }
    }

    private void createSessionInternal() {
        if (cameraDevice == null || previewSurface == null || imageReader == null) {
            postError("相机输出未准备好");
            return;
        }
        try {
            if (previewTexture != null && previewSize != null) {
                // Re-assert the native stream size right before the session is
                // negotiated; a layout pass in between may have let TextureView
                // overwrite the SurfaceTexture buffer size with its bounds.
                previewTexture.setDefaultBufferSize(
                        previewSize.getWidth(), previewSize.getHeight());
            }
            final List<Surface> surfaces = Arrays.asList(previewSurface, imageReader.getSurface());
            cameraDevice.createCaptureSession(surfaces, new CameraCaptureSession.StateCallback() {
                @Override
                public void onConfigured(CameraCaptureSession session) {
                    if (!active || cameraDevice == null) {
                        session.close();
                        return;
                    }
                    captureSession = session;
                    updateRepeatingInternal();
                    postPreviewSize();
                    postLensInfo();
                    postCameraReady();
                }

                @Override
                public void onConfigureFailed(CameraCaptureSession session) {
                    session.close();
                    postError("相机预览会话创建失败");
                }
            }, cameraHandler);
        } catch (CameraAccessException | IllegalStateException | IllegalArgumentException e) {
            postError("相机预览启动失败：" + e.getMessage());
        }
    }

    private void updateRepeatingInternal() {
        if (captureSession == null || cameraDevice == null) {
            return;
        }
        try {
            CaptureRequest.Builder builder =
                    cameraDevice.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW);
            builder.addTarget(previewSurface);
            builder.addTarget(imageReader.getSurface());
            builder.set(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_ON);
            builder.set(CaptureRequest.CONTROL_AE_LOCK, aeLocked);
            builder.set(CaptureRequest.CONTROL_AF_MODE, afMode);
            builder.set(CaptureRequest.CONTROL_AWB_MODE, CaptureRequest.CONTROL_AWB_MODE_AUTO);
            builder.set(CaptureRequest.CONTROL_AWB_LOCK, false);
            Rect crop = computeCropRegion(requestedCropZoom);
            if (crop != null) {
                builder.set(CaptureRequest.SCALER_CROP_REGION, crop);
            }
            captureSession.setRepeatingRequest(builder.build(), captureCallback, cameraHandler);
        } catch (CameraAccessException | IllegalStateException | IllegalArgumentException e) {
            Log.w(TAG, "Unable to update repeating request", e);
            if (meteringPending) {
                failMeteringInternal("相机无法锁定曝光，请重试");
            }
        }
    }

    /**
     * Camera2's crop region is relative to the full active array. The preview
     * stream is 16:9, so start from the same centred 16:9 slice the camera would
     * normally use, then shrink it around its centre for the digital crop.
     */
    private Rect computeCropRegion(float zoom) {
        if (activeArray == null || activeArray.width() <= 0 || activeArray.height() <= 0) {
            return null;
        }
        int baseWidth = activeArray.width();
        int baseHeight = Math.round(baseWidth * 9f / 16f);
        if (baseHeight > activeArray.height()) {
            baseHeight = activeArray.height();
            baseWidth = Math.round(baseHeight * 16f / 9f);
        }
        baseWidth = Math.max(2, Math.min(activeArray.width(), baseWidth));
        baseHeight = Math.max(2, Math.min(activeArray.height(), baseHeight));

        float cappedZoom = Math.max(1f, Math.min(zoom, Math.max(1f, maxDigitalZoom)));
        int cropWidth = Math.max(2, Math.round(baseWidth / cappedZoom));
        int cropHeight = Math.max(2, Math.round(baseHeight / cappedZoom));
        cropWidth = Math.min(activeArray.width(), cropWidth);
        cropHeight = Math.min(activeArray.height(), cropHeight);

        int left = activeArray.left + (activeArray.width() - cropWidth) / 2;
        int top = activeArray.top + (activeArray.height() - cropHeight) / 2;
        return new Rect(left, top, left + cropWidth, top + cropHeight);
    }

    private void handleImageAvailable(ImageReader reader) {
        Image image = null;
        try {
            image = reader.acquireLatestImage();
            if (image == null) {
                return;
            }
            if (!meteringPending || !active) {
                return;
            }
            if (skipFrames > 0) {
                skipFrames--;
                return;
            }

            Image.Plane plane = image.getPlanes()[0];
            // The UI displays the complete native frame, so metering is also the
            // full native frame (only normalized to the preview's aspect ratio
            // when the analysis stream uses a slightly different output size).
            double previewAspect = previewSize != null
                    ? previewSize.getWidth() / (double) previewSize.getHeight()
                    : 0.0;
            MeterMath.LumaStats luma = MeterMath.analyzeLuma(
                    plane.getBuffer(), image.getWidth(), image.getHeight(),
                    plane.getRowStride(), plane.getPixelStride(), previewAspect);
            ExposureInfo exposure = lastExposure;

            if (luma.sampleCount <= 0 || luma.meanLinear <= 0.000001) {
                failMeteringInternal("画面全黑，无法测光");
                return;
            }
            if (exposure == null || !exposure.isValid()) {
                failMeteringInternal("相机没有返回曝光参数，当前机型可能限制了 Camera2 元数据");
                return;
            }

            meteringPending = false;
            cameraHandler.removeCallbacks(meterTimeout);
            final MeterSample sample = new MeterSample(luma, exposure);
            mainHandler.post(new Runnable() {
                @Override
                public void run() {
                    if (active) {
                        listener.onMeterResult(sample);
                    }
                }
            });
        } catch (RuntimeException e) {
            Log.w(TAG, "Metering frame failed", e);
            failMeteringInternal("分析画面失败：" + e.getMessage());
        } finally {
            if (image != null) {
                image.close();
            }
        }
    }

    private ExposureInfo readExposureInfo(CaptureResult result) {
        Long exposureNs = result.get(CaptureResult.SENSOR_EXPOSURE_TIME);
        Integer iso = result.get(CaptureResult.SENSOR_SENSITIVITY);
        Float aperture = result.get(CaptureResult.LENS_APERTURE);
        Integer aeState = result.get(CaptureResult.CONTROL_AE_STATE);
        Boolean aeLock = result.get(CaptureResult.CONTROL_AE_LOCK);
        Long timestamp = result.get(CaptureResult.SENSOR_TIMESTAMP);

        if (aperture == null || !(aperture > 0) || Float.isNaN(aperture)) {
            aperture = lensAperture;
        }
        return new ExposureInfo(
                exposureNs == null ? 0 : exposureNs,
                iso == null ? 0 : iso,
                aperture,
                aeState == null ? -1 : aeState,
                aeLock != null && aeLock,
                timestamp == null ? 0 : timestamp);
    }

    private void failMeteringInternal(String message) {
        cameraHandler.removeCallbacks(meterTimeout);
        boolean wasPending = meteringPending;
        meteringPending = false;
        aeLocked = false;
        updateRepeatingInternal();
        if (wasPending) {
            postMeterFailed(message);
        }
    }

    private void postMeterFailed(final String message) {
        mainHandler.post(new Runnable() {
            @Override
            public void run() {
                if (active) {
                    listener.onMeterFailed(message);
                }
            }
        });
    }

    private void postPreviewSize() {
        final int width = previewSize.getWidth();
        final int height = previewSize.getHeight();
        final int orientation = sensorOrientation;
        mainHandler.post(new Runnable() {
            @Override
            public void run() {
                if (active) {
                    listener.onPreviewSize(width, height, orientation);
                }
            }
        });
    }

    private void postLensInfo() {
        final float physical = physicalFocalLengthMm;
        final float equivalent = equivalentFocalLengthMm;
        final float maxZoom = maxDigitalZoom;
        mainHandler.post(new Runnable() {
            @Override
            public void run() {
                if (active) {
                    listener.onLensInfo(physical, equivalent, maxZoom);
                }
            }
        });
    }

    private void postCameraReady() {
        mainHandler.post(new Runnable() {
            @Override
            public void run() {
                if (active) {
                    listener.onCameraReady();
                }
            }
        });
    }

    private void postError(final String message) {
        mainHandler.post(new Runnable() {
            @Override
            public void run() {
                if (active) {
                    listener.onCameraError(message);
                }
            }
        });
    }

    private void closeCameraInternal() {
        cameraHandler.removeCallbacks(meterTimeout);
        meteringPending = false;
        opening = false;
        aeLocked = false;

        if (captureSession != null) {
            try {
                captureSession.stopRepeating();
            } catch (CameraAccessException | IllegalStateException ignored) {
                // Session is going away anyway.
            }
            captureSession.close();
            captureSession = null;
        }
        if (cameraDevice != null) {
            cameraDevice.close();
            cameraDevice = null;
        }
        if (imageReader != null) {
            imageReader.setOnImageAvailableListener(null, cameraHandler);
            imageReader.close();
            imageReader = null;
        }
        if (previewSurface != null) {
            previewSurface.release();
            previewSurface = null;
        }
        previewTexture = null;
        lastExposure = null;
        previewSize = null;
        analysisSize = null;
        cameraId = null;
        activeArray = null;
    }

    /**
     * Chooses a 16:9 preview no larger than 1080p. The returned size always has
     * the long side as its width, matching the sensor's native landscape buffer,
     * even if the device lists a stream size in portrait order.
     */
    private static Size choosePreviewSize(Size[] sizes) {
        if (sizes == null || sizes.length == 0) {
            return null;
        }
        Size best = null;
        double bestScore = -Double.MAX_VALUE;
        for (Size size : sizes) {
            int longSide = Math.max(size.getWidth(), size.getHeight());
            int shortSide = Math.min(size.getWidth(), size.getHeight());
            if (longSide > 1920 || shortSide > 1080) {
                continue;
            }
            double aspect = longSide / (double) shortSide;
            double aspectScore = -Math.abs(aspect - 16.0 / 9.0) * 4.0;
            double areaScore = longSide * shortSide / 1_000_000.0;
            double score = aspectScore + areaScore;
            if (score > bestScore) {
                bestScore = score;
                best = new Size(longSide, shortSide);
            }
        }
        if (best == null) {
            for (Size size : sizes) {
                int longSide = Math.max(size.getWidth(), size.getHeight());
                int shortSide = Math.min(size.getWidth(), size.getHeight());
                if (longSide <= 1920) {
                    best = new Size(longSide, shortSide);
                    break;
                }
            }
        }
        return best != null ? best : normalizeSize(sizes[0]);
    }

    private static Size chooseAnalysisSize(Size[] sizes) {
        if (sizes == null || sizes.length == 0) {
            return null;
        }
        Size best = null;
        long bestScore = Long.MAX_VALUE;
        for (Size size : sizes) {
            int width = Math.max(size.getWidth(), size.getHeight());
            int height = Math.min(size.getWidth(), size.getHeight());
            long area = (long) width * height;
            if (area < 150_000 || area > 1_400_000) {
                continue;
            }
            // Prefer something close to 16:9 at a low resolution.
            double aspect = width / (double) height;
            long aspectCost = (long) (Math.abs(aspect - 16.0 / 9.0) * 1_000_000);
            long score = aspectCost + Math.abs(area - 640 * 360);
            if (score < bestScore) {
                bestScore = score;
                best = new Size(width, height);
            }
        }
        if (best == null) {
            for (Size size : sizes) {
                int width = Math.max(size.getWidth(), size.getHeight());
                int height = Math.min(size.getWidth(), size.getHeight());
                if (width <= 1280 && height <= 720) {
                    return new Size(width, height);
                }
            }
        }
        return best != null ? best : normalizeSize(sizes[0]);
    }

    private static Size normalizeSize(Size size) {
        if (size == null) {
            return null;
        }
        int longSide = Math.max(size.getWidth(), size.getHeight());
        int shortSide = Math.min(size.getWidth(), size.getHeight());
        return new Size(longSide, shortSide);
    }
}
