package live;

import android.hardware.camera2.CameraAccessException;
import android.hardware.camera2.CameraCaptureSession;
import android.hardware.camera2.CaptureRequest;
import android.os.Handler;
import android.util.Log;
import android.view.Surface;
import java.util.Arrays;

/** Kế hoạch riêng cho từng yêu cầu lặp. Không giữ Session hoặc Surface toàn cục. */
public final class Preview {
 private Surface raw;
 private int targets, rawCount, yuvCount;
 private CaptureRequest second, third, fourth;

 public void target(Surface surface, int format) {
  targets++;
  if (format == 32) { // ImageFormat.RAW_SENSOR
   raw = surface;
   rawCount++;
  }
  if (format == 35) yuvCount++; // ImageFormat.YUV_420_888
 }

 private static boolean enabled() {
  return Live.photoMode && (Live.previewTemplate(1) == 3 || Live.rawOnly());
 }

 // Full request has already been built with the original targets and LMC tag.
 public void prepare(CaptureRequest.Builder builder) {
  if (!enabled() || targets != 3 || rawCount != 1 || yuvCount != 1 || raw == null) return;
  try {
   builder.removeTarget(raw);
   try {
    // Keep both preview and the Live input at every slot. Distinct objects are
    // important when Camera2 converts surfaces to stream IDs during submission.
    second = builder.build();
    third = builder.build();
    fourth = builder.build();
   } finally {
    builder.addTarget(raw);
   }
  } catch (RuntimeException e) {
   fourth = null;
   Log.w(Live.TAG, "RAW preview setup", e);
  }
 }

 public static int submit(Preview plan, CameraCaptureSession session, CaptureRequest full,
                          CameraCaptureSession.CaptureCallback callback, Handler handler)
                          throws CameraAccessException {
  if (plan != null && enabled()) {
   if (plan.fourth != null && plan.fourth.getTag() == full.getTag()) {
    try {
     int sequence = session.setRepeatingBurst(
        Arrays.asList(full, plan.second, plan.third, plan.fourth), callback, handler);
     Log.i(Live.TAG, "preview RAW=1/4 YUV=4/4 sequence=" + sequence);
     return sequence;
    } catch (IllegalArgumentException | UnsupportedOperationException | CameraAccessException e) {
     Log.w(Live.TAG, "RAW cadence rejected, using full request", e);
    }
   } else {
    Log.i(Live.TAG, "preview full targets=" + plan.targets + " RAW=" + plan.rawCount +
                    " YUV=" + plan.yuvCount);
   }
  }
  return session.setRepeatingRequest(full, callback, handler);
 }
}
