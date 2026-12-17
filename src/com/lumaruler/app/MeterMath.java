package com.lumaruler.app;

import java.nio.ByteBuffer;
import java.util.Locale;

/**
 * Pure exposure math and luma analysis.
 *
 * <p>This class deliberately has no Android dependencies so it can be tested on the JVM.
 * It implements reflected-light exposure math for ISO 100:</p>
 *
 * <pre>EV100 = log2(N^2 / t) - log2(S / 100)</pre>
 *
 * <p>When a frame is read from the phone's camera, the camera's own exposure
 * (aperture, exposure time, sensor ISO) gives the absolute level. The frame's
 * full-frame average is then compared with middle grey to turn that into an
 * <em>average</em> reading instead of a centre-weighted one.</p>
 */
public final class MeterMath {
    private MeterMath() {
    }

    /** Linear-light value used as the metering target (18% grey). */
    public static final double MIDDLE_GRAY_LINEAR = 0.18;

    /**
     * Standard 1/3-stop aperture scale, f/1.0 through f/32.
     */
    public static final double[] APERTURES = new double[]{
            1.0, 1.1, 1.2, 1.4, 1.6, 1.8, 2.0, 2.2, 2.5, 2.8,
            3.2, 3.5, 4.0, 4.5, 5.0, 5.6, 6.3, 7.1, 8.0, 9.0,
            10.0, 11.0, 13.0, 14.0, 16.0, 18.0, 20.0, 22.0, 25.0, 29.0,
            32.0
    };

    /**
     * Standard 1/3-stop shutter scale, 1/8000 s through 30 s.
     */
    public static final double[] SHUTTERS = new double[]{
            1.0 / 8000, 1.0 / 6400, 1.0 / 5000, 1.0 / 4000, 1.0 / 3200,
            1.0 / 2500, 1.0 / 2000, 1.0 / 1600, 1.0 / 1250, 1.0 / 1000,
            1.0 / 800, 1.0 / 640, 1.0 / 500, 1.0 / 400, 1.0 / 320,
            1.0 / 250, 1.0 / 200, 1.0 / 160, 1.0 / 125, 1.0 / 100,
            1.0 / 80, 1.0 / 60, 1.0 / 50, 1.0 / 40, 1.0 / 30,
            1.0 / 25, 1.0 / 20, 1.0 / 15, 1.0 / 13, 1.0 / 10,
            1.0 / 8, 1.0 / 6, 1.0 / 5, 1.0 / 4, 1.0 / 3.2,
            1.0 / 2.5, 1.0 / 2, 1.0 / 1.6, 1.0 / 1.3, 1.0,
            1.3, 1.6, 2.0, 2.5, 3.2,
            4.0, 5.0, 6.0, 8.0, 10.0,
            13.0, 15.0, 20.0, 25.0, 30.0
    };

    /**
     * ISO values offered by the UI, 12–3200 in third-stop steps. Every third
     * entry is a full stop and is drawn as a major tick by the ISO ruler.
     */
    public static final int[] ISOS = new int[]{
            12, 16, 20, 25, 32, 40, 50, 64, 80,
            100, 125, 160, 200, 250, 320, 400, 500, 640,
            800, 1000, 1250, 1600, 2000, 2500, 3200
    };

    public static boolean isIsoMajor(int index) {
        return index >= 0 && index < ISOS.length && index % 3 == 0;
    }

    public static final double MIN_SHUTTER = SHUTTERS[0];
    public static final double MAX_SHUTTER = SHUTTERS[SHUTTERS.length - 1];
    public static final double MIN_APERTURE = APERTURES[0];
    public static final double MAX_APERTURE = APERTURES[APERTURES.length - 1];

    public static final int DEFAULT_APERTURE_INDEX = nearestIndex(APERTURES, 2.8);
    public static final int DEFAULT_SHUTTER_INDEX = nearestIndex(SHUTTERS, 1.0 / 125.0);

    private static final float[] LINEAR_Y = new float[256];
    private static final boolean[] APERTURE_MAJOR = new boolean[APERTURES.length];
    private static final boolean[] SHUTTER_MAJOR = new boolean[SHUTTERS.length];

    static {
        // sRGB EOTF. The Y plane from the camera is gamma encoded.
        for (int i = 0; i < 256; i++) {
            double c = i / 255.0;
            LINEAR_Y[i] = (float) (c <= 0.04045
                    ? c / 12.92
                    : Math.pow((c + 0.055) / 1.055, 2.4));
        }

        double[] apertureStops = new double[]{
                1.0, 1.4, 2.0, 2.8, 4.0, 5.6, 8.0, 11.0, 16.0, 22.0, 32.0
        };
        for (int i = 0; i < APERTURES.length; i++) {
            APERTURE_MAJOR[i] = matchesAny(APERTURES[i], apertureStops);
        }

        double[] shutterStops = new double[]{
                1.0 / 8000, 1.0 / 4000, 1.0 / 2000, 1.0 / 1000, 1.0 / 500,
                1.0 / 250, 1.0 / 125, 1.0 / 60, 1.0 / 30, 1.0 / 15,
                1.0 / 8, 1.0 / 4, 1.0 / 2, 1.0, 2.0, 4.0, 8.0, 15.0, 30.0
        };
        for (int i = 0; i < SHUTTERS.length; i++) {
            SHUTTER_MAJOR[i] = matchesAny(SHUTTERS[i], shutterStops);
        }
    }

    private static boolean matchesAny(double value, double[] set) {
        for (double candidate : set) {
            if (Math.abs(value - candidate) <= candidate * 0.015) {
                return true;
            }
        }
        return false;
    }

    public static boolean isApertureMajor(int index) {
        return index >= 0 && index < APERTURE_MAJOR.length && APERTURE_MAJOR[index];
    }

    public static boolean isShutterMajor(int index) {
        return index >= 0 && index < SHUTTER_MAJOR.length && SHUTTER_MAJOR[index];
    }

    public static double log2(double value) {
        return Math.log(value) / Math.log(2.0);
    }

    /**
     * Converts a known camera exposure plus a metered frame into a scene EV at ISO 100.
     *
     * <p>The first part is the camera's auto-exposure decision. The second part
     * compensates for the difference between the average frame brightness and the
     * camera's middle-grey target. This correction changes the reading from the
     * camera's (usually centre-weighted) AE result to a full-frame average one.</p>
     *
     * @param lensAperture  fixed aperture of the phone lens, e.g. 1.8
     * @param exposureNs    exposure time of the metered frame, nanoseconds
     * @param cameraIso     sensor ISO at which that frame was exposed
     * @param meanLinear    linear average luminance of the frame, 0..1
     * @param calibrationEv user calibration offset in EV
     * @return scene EV at ISO 100
     */
    public static double computeEv100(double lensAperture, long exposureNs, int cameraIso,
                                      double meanLinear, double calibrationEv) {
        if (!(lensAperture > 0) || !Double.isFinite(lensAperture)) {
            throw new IllegalArgumentException("lens aperture must be positive");
        }
        if (exposureNs <= 0) {
            throw new IllegalArgumentException("exposure time must be positive");
        }
        if (cameraIso <= 0) {
            throw new IllegalArgumentException("camera ISO must be positive");
        }
        if (!(meanLinear > 0) || !Double.isFinite(meanLinear)) {
            throw new IllegalArgumentException("mean luma must be positive");
        }

        double seconds = exposureNs / 1_000_000_000.0;
        double cameraExposureEv = log2(lensAperture * lensAperture / seconds);
        double isoCorrection = log2(cameraIso / 100.0);
        double averageCorrection = log2(meanLinear / MIDDLE_GRAY_LINEAR);
        return cameraExposureEv - isoCorrection + averageCorrection + calibrationEv;
    }

    /**
     * Averages a camera Y plane. Values above {@code clipLevel} are still included
     * in the average (average metering does not discard highlights); they are only
     * counted for the warning flag.
     */
    public static LumaStats analyzeLuma(ByteBuffer buffer, int width, int height,
                                        int rowStride, int pixelStride) {
        return analyzeLuma(buffer, width, height, rowStride, pixelStride, 0.0);
    }

    /**
     * Averages a camera Y plane, optionally centre-cropping to the preview aspect.
     *
     * @param cropAspect width/height of the visible preview, or 0 for the whole frame
     */
    public static LumaStats analyzeLuma(ByteBuffer buffer, int width, int height,
                                        int rowStride, int pixelStride, double cropAspect) {
        if (buffer == null || width <= 0 || height <= 0 || rowStride < width || pixelStride < 1) {
            return LumaStats.EMPTY;
        }

        int x0 = 0;
        int y0 = 0;
        int x1 = width;
        int y1 = height;
        if (cropAspect > 0) {
            double frameAspect = width / (double) height;
            if (frameAspect > cropAspect) {
                int cropW = Math.max(2, (int) Math.round(height * cropAspect));
                x0 = Math.max(0, (width - cropW) / 2);
                x1 = Math.min(width, x0 + cropW);
            } else if (frameAspect < cropAspect) {
                int cropH = Math.max(2, (int) Math.round(width / cropAspect));
                y0 = Math.max(0, (height - cropH) / 2);
                y1 = Math.min(height, y0 + cropH);
            }
        }

        int cropW = Math.max(1, x1 - x0);
        int cropH = Math.max(1, y1 - y0);
        // A uniform grid is enough for a reflected-light average and keeps the
        // analysis well below a millisecond on a phone.
        int step = Math.max(1, (int) Math.ceil(Math.max(cropW, cropH) / 150.0));
        int limit = buffer.limit();

        double sum = 0.0;
        int count = 0;
        int clipped = 0;
        int dark = 0;

        for (int y = y0; y < y1; y += step) {
            int row = y * rowStride;
            for (int x = x0; x < x1; x += step) {
                int index = row + x * pixelStride;
                if (index < 0 || index >= limit) {
                    continue;
                }
                int value = buffer.get(index) & 0xFF;
                count++;
                sum += LINEAR_Y[value];
                if (value >= 250) {
                    clipped++;
                }
                if (value <= 3) {
                    dark++;
                }
            }
        }

        if (count == 0) {
            return LumaStats.EMPTY;
        }
        return new LumaStats(sum / count, clipped / (double) count, dark / (double) count, count);
    }

    /** Aperture priority: aperture is chosen, shutter is calculated. */
    public static ExposurePair solveAperturePriority(double ev100, int iso, double aperture) {
        double effectiveEv = ev100 + log2(iso / 100.0);
        double exactShutter = aperture * aperture / Math.pow(2.0, effectiveEv);
        int shutterIndex = nearestIndex(SHUTTERS, exactShutter);
        double shutter = SHUTTERS[shutterIndex];
        boolean inRange = exactShutter >= MIN_SHUTTER && exactShutter <= MAX_SHUTTER;
        double deviation = exactShutter > 0 ? log2(shutter / exactShutter) : 0.0;
        return new ExposurePair(true, aperture, shutter, aperture, exactShutter,
                deviation, inRange);
    }

    /** Shutter priority: shutter is chosen, aperture is calculated. */
    public static ExposurePair solveShutterPriority(double ev100, int iso, double shutter) {
        double effectiveEv = ev100 + log2(iso / 100.0);
        double exactAperture = Math.sqrt(Math.pow(2.0, effectiveEv) * shutter);
        int apertureIndex = nearestIndex(APERTURES, exactAperture);
        double aperture = APERTURES[apertureIndex];
        boolean inRange = exactAperture >= MIN_APERTURE && exactAperture <= MAX_APERTURE;
        double deviation = 2.0 * log2(exactAperture / aperture);
        return new ExposurePair(false, aperture, shutter, exactAperture, shutter,
                deviation, inRange);
    }

    public static int nearestIndex(double[] values, double target) {
        if (target <= 0 || Double.isNaN(target)) {
            return 0;
        }
        int best = 0;
        double bestDistance = Double.POSITIVE_INFINITY;
        double targetLog = Math.log(target);
        for (int i = 0; i < values.length; i++) {
            double distance = Math.abs(Math.log(values[i]) - targetLog);
            if (distance < bestDistance) {
                bestDistance = distance;
                best = i;
            }
        }
        return best;
    }

    public static int apertureIndex(double value) {
        return nearestIndex(APERTURES, value);
    }

    public static int shutterIndex(double value) {
        return nearestIndex(SHUTTERS, value);
    }

    public static int clampIndex(int index, int size) {
        if (index < 0) {
            return 0;
        }
        if (index >= size) {
            return size - 1;
        }
        return index;
    }

    public static int isoIndex(int iso) {
        int best = 0;
        int bestDistance = Integer.MAX_VALUE;
        for (int i = 0; i < ISOS.length; i++) {
            int distance = Math.abs(ISOS[i] - iso);
            if (distance < bestDistance) {
                bestDistance = distance;
                best = i;
            }
        }
        return best;
    }

    public static String formatAperture(double aperture) {
        if (!Double.isFinite(aperture) || aperture <= 0) {
            return "--";
        }
        double rounded = Math.rint(aperture);
        if (Math.abs(aperture - rounded) < 0.06) {
            return String.format(Locale.US, "f/%.0f", rounded);
        }
        return String.format(Locale.US, "f/%.1f", aperture);
    }

    public static String formatShutter(double seconds) {
        if (!Double.isFinite(seconds) || seconds <= 0) {
            return "--";
        }
        if (seconds >= 1.0) {
            double rounded = Math.rint(seconds);
            if (Math.abs(seconds - rounded) < 0.04) {
                return String.format(Locale.US, "%.0fs", rounded);
            }
            return String.format(Locale.US, "%.1fs", seconds);
        }
        double denominator = 1.0 / seconds;
        double rounded = Math.rint(denominator);
        if (Math.abs(denominator - rounded) < 0.08) {
            return String.format(Locale.US, "1/%.0f", rounded);
        }
        if (denominator < 10.0) {
            return String.format(Locale.US, "1/%.1f", denominator);
        }
        return String.format(Locale.US, "1/%.0f", denominator);
    }

    public static String formatEv(double ev) {
        if (!Double.isFinite(ev)) {
            return "--";
        }
        return String.format(Locale.US, "%.1f", ev);
    }

    public static String formatEvSigned(double ev) {
        if (!Double.isFinite(ev)) {
            return "--";
        }
        return String.format(Locale.US, "%+.1f EV", ev);
    }

    public static String formatLumaPercent(double meanLinear) {
        return String.format(Locale.US, "%.1f%%", meanLinear * 100.0);
    }

    public static final class LumaStats {
        public static final LumaStats EMPTY = new LumaStats(0, 0, 0, 0);

        public final double meanLinear;
        public final double clippedFraction;
        public final double darkFraction;
        public final int sampleCount;

        public LumaStats(double meanLinear, double clippedFraction,
                         double darkFraction, int sampleCount) {
            this.meanLinear = meanLinear;
            this.clippedFraction = clippedFraction;
            this.darkFraction = darkFraction;
            this.sampleCount = sampleCount;
        }
    }

    /** A resolved pair of usable standard stops. */
    public static final class ExposurePair {
        public final boolean aperturePriority;
        public final double aperture;
        public final double shutter;
        public final double exactAperture;
        public final double exactShutter;
        /** Positive means the snapped pair is brighter than exact. */
        public final double deviationEv;
        /** False when the exact value lies beyond the displayed scale. */
        public final boolean withinLimits;

        public ExposurePair(boolean aperturePriority, double aperture, double shutter,
                            double exactAperture, double exactShutter,
                            double deviationEv, boolean withinLimits) {
            this.aperturePriority = aperturePriority;
            this.aperture = aperture;
            this.shutter = shutter;
            this.exactAperture = exactAperture;
            this.exactShutter = exactShutter;
            this.deviationEv = deviationEv;
            this.withinLimits = withinLimits;
        }

        public String exactText() {
            return aperturePriority
                    ? "精确 " + formatShutter(exactShutter)
                    : "精确 " + formatAperture(exactAperture);
        }
    }
}
