"""Kiểm tra điểm móc và chạy bộ lập yêu cầu với phiên Camera2 mô phỏng trên CI."""
from pathlib import Path
import subprocess
root=Path('test-preview')
def source(path,code):
    path=root/(path+'.java')
    path.parent.mkdir(exist_ok=True,parents=True)
    path.write_text(code)
def check():
    patch=Path('patch.py').read_text()
    assert 'Llive/Preview;->submit(' in patch, 'repeating request still submits every RAW target on every frame'
    assert 'Llive/Preview;->target(' in patch
    assert 'Llive/Preview;->prepare(' in patch
    assert 'Llive/Preview;->beforeCapture(' in patch
if __name__!='__main__':
    raise RuntimeError('run as a script')
check()
source('android/view/Surface','package android.view; public class Surface {}')
source('android/os/Handler','''package android.os; public class Handler {\n public Runnable pending;\n public boolean postDelayed(Runnable r,long ms){pending=r;return true;}\n public void removeCallbacks(Runnable r){if(pending==r)pending=null;}\n}''')
source('android/util/Log','''package android.util; public class Log {
 public static int i(String t,String s){return 0;}
 public static int w(String t,String s,Throwable e){return 0;}
}''')
source('android/hardware/camera2/CameraAccessException','package android.hardware.camera2; public class CameraAccessException extends Exception {}')
source('android/hardware/camera2/CaptureRequest','''package android.hardware.camera2;
import java.util.*;
import android.view.Surface;
public final class CaptureRequest {
 public final Set<Surface> targets;
 final Object tag;
 CaptureRequest(Builder b){targets=new HashSet<>(b.targets);tag=b.tag;}
 public Object getTag(){return tag;}
 public static class Builder {
   public final Set<Surface> targets=new HashSet<>();
   Object tag=new Object();
   public void addTarget(Surface s){targets.add(s);}
   public void removeTarget(Surface s){targets.remove(s);}
   public CaptureRequest build(){return new CaptureRequest(this);}
 }
}''')
source('android/hardware/camera2/CameraCaptureSession','''package android.hardware.camera2;
import java.util.*;
import android.os.Handler;
public class CameraCaptureSession {
 public static class CaptureCallback {}
 public boolean reject;
 public int tries;
 public List<CaptureRequest> requests;
 public int setRepeatingBurst(List<CaptureRequest> r,CaptureCallback c,Handler h)throws CameraAccessException {
   tries++;
   if(reject)throw new IllegalArgumentException();
   requests=r;return 101;
 }
 public int setRepeatingRequest(CaptureRequest r,CaptureCallback c,Handler h)throws CameraAccessException {
   requests=Collections.singletonList(r);return 100;
 }
}''')
source('live/Live','''package live;
class Live {
 static final String TAG="test";
 static boolean photoMode,live,smooth,only;
 static boolean rawOnly(){return only;}
 static boolean enhanced;
 static boolean enhancedHdr(){return enhanced;}
 static int previewTemplate(int template){return CapturePolicy.previewTemplate(live,smooth,template);}
}''')
source('live/PreviewTest','''package live;
import android.hardware.camera2.*;
import android.view.Surface;
import java.util.*;
public class PreviewTest {
 public static void main(String[] args)throws Exception {
  for(int mask=0;mask<256;mask++) {
   Live.only=(mask&128)!=0; Live.live=(mask&1)!=0; Live.smooth=(mask&2)!=0; Live.photoMode=(mask&4)!=0;
   boolean useRaw=(mask&8)!=0, useYuv=(mask&16)!=0,extra=(mask&32)!=0, reject=(mask&64)!=0;
   Preview plan=new Preview();
   CaptureRequest.Builder b=new CaptureRequest.Builder();
   Surface raw=new Surface(),yuv=new Surface(),screen=new Surface();
   plan.target(screen,34);b.addTarget(screen);
   if(useRaw){plan.target(raw,32);b.addTarget(raw);}
   if(useYuv){plan.target(yuv,35);b.addTarget(yuv);}
   if(extra){Surface other=new Surface();plan.target(other,33);b.addTarget(other);}
   CaptureRequest full=b.build();
   plan.prepare(b);
   assert b.targets.equals(full.targets);
   CameraCaptureSession s=new CameraCaptureSession();s.reject=reject;
   int seq=Preview.submit(plan,s,full,null,null);
   boolean expected=Live.photoMode&&((Live.live&&Live.smooth)||Live.only)&&useRaw&&useYuv&&!extra;
   assert s.tries==(expected?1:0):mask;
   assert s.requests.get(0)==full;
   if(expected&&!reject){
     assert seq==101&&s.requests.size()==4;
     assert new HashSet<>(s.requests).size()==4;
     for(int i=0;i<4;i++) {
       CaptureRequest q=s.requests.get(i);
       assert q.getTag()==full.getTag();
       assert q.targets.contains(screen)&&q.targets.contains(yuv);
       assert q.targets.contains(raw)==(i==0);
     }
   }else assert seq==100&&s.requests.size()==1;
   assert Preview.submit(null,s,full,null,null)==100;
   assert s.requests.get(0)==full;
  }
  for(boolean enhanced:new boolean[]{false,true}) {
   Live.enhanced=enhanced;Live.only=true;Live.photoMode=true;
   Preview plan=new Preview();
   CaptureRequest.Builder b=new CaptureRequest.Builder();
   Surface raw=new Surface(),yuv=new Surface(),screen=new Surface();
   plan.target(screen,34);plan.target(raw,32);plan.target(yuv,35);
   b.addTarget(screen);b.addTarget(raw);b.addTarget(yuv);
   CaptureRequest full=b.build();plan.prepare(b);
   CameraCaptureSession s=new CameraCaptureSession();
   android.os.Handler h=new android.os.Handler();
   Preview.submit(plan,s,full,null,h);
   Preview.beforeCapture(s);
   assert s.requests.size()==(enhanced?1:4);
   assert (h.pending!=null)==enhanced;
   if(enhanced){
    Preview.submit(plan,s,full,null,h);
    assert s.requests.size()==1;
    h.pending.run();
    assert s.requests.size()==4;
   }
  }
  System.out.println("Preview capture hold OK");
  System.out.println("Preview RAW cadence, 256 cases, original fallback and tags OK");
 }
}''')
subprocess.run(['javac','--release','8','-d',str(root),'java/CapturePolicy.java','java/Preview.java',
                *map(str,root.rglob('*.java'))],check=True)
subprocess.run(['java','-ea','-cp',str(root),'live.PreviewTest'],check=True)
