package live;

final class CapturePolicy {
    private CapturePolicy() {}

    static int rotation(int exif, int width, int height, int sensor, boolean front, int angle) {
        switch (exif) {
            case 3: return 180;
            case 6: return 90;
            case 8: return 270;
        }
        int device = ((angle + 45) / 90 * 90) % 360;
        int degrees = (sensor + (front ? -device : device) + 360) % 360;
        // LMC may rotate the JPEG pixels and reset EXIF to normal.
        if (width == height || width <= 0 || height <= 0) return degrees;
        if (height > width) {
            if (degrees % 180 == 90) return degrees;
            return sensor == 270 ? 270 : 90;
        }
        return degrees == 180 ? 180 : 0;
    }

    static int previewTemplate(boolean live, boolean smooth, int original) {
        // CameraDevice templates 1 (PREVIEW), 5 (ZSL) and 3 (RECORD).
        if (live && smooth && (original == 1 || original == 5)) return 3;
        return original;
    }

    static boolean preferStream(int height, long duration, int bestHeight, long bestDuration, boolean smooth, boolean closerAspect) {
        // The HAL may report zero when a minimum duration is unavailable.
        if (smooth && (duration > 34000000L) != (bestDuration > 34000000L)) {
            return duration <= 34000000L;
        }
        return height > bestHeight || (height == bestHeight && closerAspect);
    }

    // HDR+ Enhanced: sau khi bấm camera tụt fps và GPU bận, nên dồn clip về trước lúc chụp.
    static long[] window(boolean enhanced, long pre, long post) {
        if (!enhanced) return new long[]{pre, post};
        long after = Math.min(post, 300000);
        return new long[]{Math.min(pre + post - after, 5000000), after};
    }

    static long nextFrame(long next, long pts, int fps) {
        long interval = 1000000L / fps;
        // Keep the sampling phase for 30 -> 24 fps. Reset after a source gap.
        if (next == 0 || pts - next >= interval) return pts + interval;
        return next + interval;
    }
}
