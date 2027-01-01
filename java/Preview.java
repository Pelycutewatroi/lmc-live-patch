package live;

import android.hardware.camera2.CameraAccessException;
import android.hardware.camera2.CameraCaptureSession;
import android.hardware.camera2.CaptureRequest;
import android.os.Handler;
import android.util.Log;
import android.view.Surface;
import java.util.Arrays;

/** Kế hoạch riêng cho từng yêu cầu lặp. Chỉ nhớ lệnh lặp gần nhất để trả đủ RAW lúc chụp. */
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

 // HDR+ Enhanced: lệnh chụp xen kẽ với preview. Preview bật/tắt RAW từng khung thì
 // chùm chụp ra khung đen, nên giữ đủ RAW trong lúc chụp.
 private static final long HOLD_MS = 2500;
 private static Preview lastPlan;
 private static CameraCaptureSession lastSession;
 private static CaptureRequest lastFull;
 private static CameraCaptureSession.CaptureCallback lastCallback;
 private static Handler lastHandler;
 private static boolean holding;
 private static final Runnable RESUME = new Runnable() {
  @Override public void run() { resume(); }
 };

 public static synchronized int submit(Preview plan, CameraCaptureSession session, CaptureRequest full,
                          CameraCaptureSession.CaptureCallback callback, Handler handler)
                          throws CameraAccessException {
  if (session != lastSession) holding = false;
  lastPlan = plan;
  lastSession = session;
  lastFull = full;
  lastCallback = callback;
  lastHandler = handler;
  return send(plan, session, full, callback, handler);
 }

 public static synchronized void beforeCapture(CameraCaptureSession session) {
  if (session != lastSession || lastPlan == null || lastPlan.fourth == null
      || lastHandler == null || !Live.enhancedHdr() || !enabled()) return;
  try {
   if (!holding) {
    session.setRepeatingRequest(lastFull, lastCallback, lastHandler);
    holding = true;
    Log.i(Live.TAG, "capture: preview full RAW");
   }
   lastHandler.removeCallbacks(RESUME);
   lastHandler.postDelayed(RESUME, HOLD_MS);
  } catch (Exception e) {
   Log.w(Live.TAG, "capture hold", e);
  }
 }

 private static synchronized void resume() {
  if (!holding) return;
  holding = false;
  try {
   send(lastPlan, lastSession, lastFull, lastCallback, lastHandler);
  } catch (Exception e) {
   Log.w(Live.TAG, "resume cadence", e);
  }
 }

 private static int send(Preview plan, CameraCaptureSession session, CaptureRequest full,
                         CameraCaptureSession.CaptureCallback callback, Handler handler)
                         throws CameraAccessException {
  if (plan != null && enabled() && !(holding && Live.enhancedHdr())) {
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
