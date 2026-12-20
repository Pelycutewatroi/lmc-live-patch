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

    static boolean smooth(boolean live, boolean enabled, int intent, int ae) {
        // Camera2 preview and ZSL only. The caller filters by module and repeating request.
        return live && enabled && (intent == 1 || intent == 5) && ae != 0;
    }

    static long nextFrame(long next, long pts, int fps) {
        long interval = 1000000L / fps;
        // Keep the sampling phase for 30 -> 24 fps. Reset after a source gap.
        if (next == 0 || pts - next >= interval) return pts + interval;
        return next + interval;
    }
}
