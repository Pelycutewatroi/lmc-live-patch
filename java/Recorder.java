package live;
import android.content.*;
import android.media.*;
import android.hardware.camera2.CaptureResult;
import android.hardware.camera2.CameraCharacteristics;
import android.graphics.BitmapFactory;
import android.hardware.camera2.TotalCaptureResult;
import android.util.Size;
import android.os.*;
import android.util.Log;
import android.view.Surface;
import java.io.*;
import java.nio.*;
import java.util.*;
import java.util.concurrent.*;
import static live.Live.*;

final class Recorder {
 final Context app;
 final Ring ring=new Ring(16*1024*1024);
 final ArrayBlockingQueue<Gl.Frame> pool=new ArrayBlockingQueue<>(3);
 final ArrayDeque<Shot> shots=new ArrayDeque<>();
 final HandlerThread worker=new HandlerThread("Live-Video");
 final Handler h;
 final Gl gl=new Gl();
 final int pre,post,size,rate,mbps;
 final boolean sound, preferAvc;
 final long createdUs=now();
 volatile boolean stopped,mic,started;
 volatile MediaFormat videoFormat,audioFormat;
 volatile long offset=Long.MIN_VALUE,latest,first;
 volatile String camera;
 MediaCodec video;
 Surface surface;
 int width,height,fps,dropped,srcW,srcH;
 long sync,nextFrameUs,visibleAt,visiblePts;
 int visibleFrames;
 volatile double measuredFps;
 String codecLabel="";
 String preset="";
 static final class Shot {
  long at,wall=System.currentTimeMillis();boolean sensor;
  final int deviceAngle=Live.angle;
  final String cameraId;
  Ring.Clip clip;
  long pre,post;boolean enhanced;
  Shot(long t,String camera){at=t;cameraId=camera;}
 }
 Recorder(Context c,SharedPreferences p){
  app=c;pre=p.getInt("pre",3)*500000;post=p.getInt("post",3)*500000;
  size=p.getInt("height",Live.DEFAULT_HEIGHT);preferAvc=p.getBoolean("avc",false);rate=p.getInt("fps",30);mbps=p.getInt("mbps",0);sound=p.getBoolean("mic",false);
  for(int i=0;i<3;i++)pool.add(new Gl.Frame());
  worker.start();h=new Handler(worker.getLooper());
  h.postDelayed(new Runnable(){public void run(){
   if(stopped)return;
   if(latest==0||now()-latest>(hasPendingShot()?10000000:2500000)){error("No YUV preview");return;}
   PowerManager pm=app.getSystemService(PowerManager.class);
   if(pm.getCurrentThermalStatus()>=PowerManager.THERMAL_STATUS_SEVERE){error("Thermal");return;}
   h.postDelayed(this,2000);
  }},5500);
 }
 void error(String msg){
  if(stopped)return;
  Log.w(TAG,msg);stop();status(this,"ERROR "+msg);
 }
 // Cắt clip ngay sau post-roll: ảnh HDR+ Enhanced lưu chậm, đợi tới lúc lưu thì mất video.
 void grab(Shot s,boolean force){
  synchronized(s){
   if(s.clip!=null||videoFormat==null||(!force&&ring.last<s.at+s.post))return;
   try{s.clip=ring.cut(s.at,s.pre,s.post);}
   catch(IllegalStateException e){Log.w(TAG,"clip",e);}
  }
 }
 void stop(){
  if(stopped)return;
  // Rời app khi ảnh chưa lưu xong: cắt phần đang có và giữ lại cho lúc lưu.
  synchronized(shots){
   for(Shot s:shots)grab(s,true);
   if(!shots.isEmpty())Live.retired=this;
  }
  stopped=true;
  synchronized(ring){ring.notifyAll();}
  h.post(()->{
   try{gl.close();}catch(Exception ignored){}
   if(surface!=null)surface.release();
   if(video!=null)video.release();
   Log.i(TAG,"stop dropped="+dropped);
  });
  worker.quitSafely();
 }
 boolean hasPendingShot(){
  synchronized(shots){
   Shot last=shots.peekLast();
   return !stopped&&last!=null&&now()-last.at<13000000;
  }
 }
 void shot(){
  final Shot shot=new Shot(now(),camera);
  shot.enhanced=Live.enhancedHdr();
  long[] window=CapturePolicy.window(shot.enhanced,pre,post);
  shot.pre=window[0];shot.post=window[1];
  synchronized(shots){
   if(shots.size()>=4)shots.removeFirst();
   shots.add(shot);
  }
  h.postDelayed(new Runnable(){int tries;public void run(){
   if(stopped||shot.clip!=null)return;
   grab(shot,tries>=16);
   if(shot.clip==null&&++tries<=16)h.postDelayed(this,250);
  }},shot.post/1000+300);
  status(this,vi()?"Đang chụp":"Capturing");
 }
 void sensor(long sensorUs){
  synchronized(shots){
   Shot s=shots.peekLast();
   if(offset!=Long.MIN_VALUE&&s!=null&&!s.sensor&&Math.abs(sensorUs+offset-s.at)<350000){
    Log.i(TAG,"shutter_delta_us="+(sensorUs+offset-s.at));s.at=sensorUs+offset;s.sensor=true;
   }
  }
 }
 Shot take(long wall){
  synchronized(shots){
   shots.removeIf(s->System.currentTimeMillis()-s.wall>90000);
   Shot best=null;
   for(Shot s:shots)if(best==null||Math.abs(s.wall-wall)<Math.abs(best.wall-wall))best=s;
   if(best!=null&&Math.abs(best.wall-wall)>3500)return null;
   if(best!=null)shots.remove(best);return best;
  }
 }
 synchronized void offer(Image im){
  if(stopped||im==null||im.getFormat()!=35)return;
  int w=im.getWidth(),hh=im.getHeight();
  if(w<480||hh<360||w>1920||hh>1088||w<hh)return;
  long t=now(),sensor=im.getTimestamp()/1000;
  if(sensor<=0)return;
  if(latest==0){
   Size target=Live.motionInput;
   if(target!=null&&hh<Math.min(size,target.getHeight())&&t-createdUs<1700000)return;
   if(target==null&&hh<size&&t-createdUs<850000)return;
   srcW=w;srcH=hh;offset=t-sensor;first=t;
   Log.i(TAG,"YUV "+w+"x"+hh+" offset_us="+offset);
  }
  if(w!=srcW||hh!=srcH)return;
  long pts=sensor+offset;
  if(Math.abs(t-pts)>500000)return;
  if(pts<=latest||pts<nextFrameUs-1800)return;
  Gl.Frame f=pool.poll();
  if(f==null){dropped++;return;}
  try{
   f.fill(im,pts);
   nextFrameUs=CapturePolicy.nextFrame(nextFrameUs,pts,fps==0?rate:fps);
   latest=pts;
  }
  catch(Exception e){pool.offer(f);error("YUV "+e.getClass().getSimpleName());return;}
  if(!h.post(()->{
   try{
    if(stopped)return;
    if(!started)open();
    drain(video,false);
    if(f.us-sync>=480000){
     Bundle req=new Bundle();req.putInt(MediaCodec.PARAMETER_KEY_REQUEST_SYNC_FRAME,0);
     video.setParameters(req);sync=f.us;
    }
    gl.draw(f);drain(video,false);
    if(f.us-first>=pre&&videoFormat!=null&&ring.last>0&&readyAt==0){
     readyAt=f.us;ready();
    }
   }catch(Exception ex){Log.e(TAG,"video",ex);error("Codec/EGL");}
   finally{pool.offer(f);}
  }))pool.offer(f);
 }
 long readyAt;
 void ready(){
  String timing=measuredFps>0?String.format(Locale.US," %.1f fps",measuredFps):"";
  status(this,codecLabel+" "+height+"p"+timing+(height<size?" ↓"+size+"p":"")+(mic?" MIC":""));
 }
 private long cameraStart;
 private int cameraIntervals;
 private int afMode=-1, afState=-1, captureIntent=-1;
 void focus(TotalCaptureResult result){
  Long timestamp=result.get(CaptureResult.SENSOR_TIMESTAMP);
  if(timestamp!=null){
   if(cameraStart==0)cameraStart=timestamp;
   else cameraIntervals++;
   long elapsed=timestamp-cameraStart;
   if(elapsed>=2000000000L){
    Log.i(TAG,"camera_fps="+(cameraIntervals*1e9/elapsed)+" range="+result.get(CaptureResult.CONTROL_AE_TARGET_FPS_RANGE)
      +" encoder_fps="+measuredFps+" pool_drops="+dropped);
    cameraStart=timestamp;
    cameraIntervals=0;
   }
  }
  Integer mode=result.get(CaptureResult.CONTROL_AF_MODE);
  Integer state=result.get(CaptureResult.CONTROL_AF_STATE);
  Integer intent=result.get(CaptureResult.CONTROL_CAPTURE_INTENT);
  if(mode==null||state==null||intent==null)return;
  if(mode==afMode&&state==afState&&intent==captureIntent)return;
  afMode=mode;afState=state;captureIntent=intent;
  Log.d(TAG,"af mode="+mode+" state="+state+" intent="+intent);
 }
 void open()throws Exception{
  String[] types=preferAvc?new String[]{"video/avc"}:new String[]{"video/hevc","video/avc"};
  MediaCodecInfo[] codecs=new MediaCodecList(MediaCodecList.REGULAR_CODECS).getCodecInfos();
  android.util.Size selected=new android.util.Size(srcW,srcH);
  Exception lastFailure=null;
  for(int sh:new int[]{1080,720,480,360}){
   if(sh>size||sh>selected.getHeight())continue;
   int sw=Math.round((float)selected.getWidth()*sh/selected.getHeight()/2)*2;
   for(String mime:types){
    for(MediaCodecInfo info:codecs){
     if(!info.isEncoder()||!info.isHardwareAccelerated()||
        !Arrays.asList(info.getSupportedTypes()).contains(mime))continue;
     MediaCodecInfo.CodecCapabilities caps=info.getCapabilitiesForType(mime);
     boolean surfaceOk=false;
     for(int fmt:caps.colorFormats)if(fmt==MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)surfaceOk=true;
     if(!surfaceOk)continue;
     for(int r:new int[]{30,24,15}){
      if(r>rate||!caps.getVideoCapabilities().areSizeAndRateSupported(sw,sh,r))continue;
      try{
       startEncoder(info,mime,sw,sh,r,caps.getVideoCapabilities());
      }catch(Exception e){
       lastFailure=e;
       Log.w(TAG,"codec startup failed "+info.getName()+" "+sw+"x"+sh+"@"+r,e);
       if(surface!=null){surface.release();surface=null;}
       if(video!=null){video.release();video=null;}
       continue;
      }
      gl.open(surface,width,height);
      started=true;
      if(sound&&app.checkSelfPermission("android.permission.RECORD_AUDIO")==0&&!stopped)
       new Thread(this::record,"Live-AAC").start();
      return;
     }
    }
   }
  }
  throw new IOException("No supported hardware video encoder",lastFailure);
 }
 void startEncoder(MediaCodecInfo info,String mime,int w,int h,int r,MediaCodecInfo.VideoCapabilities caps)throws IOException{
  int bits=caps.getBitrateRange().clamp((mbps==0?(h>720?8:h>480?4:2):mbps)*1000000);
  MediaFormat fmt=MediaFormat.createVideoFormat(mime,w,h);
  fmt.setInteger(MediaFormat.KEY_BIT_RATE,bits);
  fmt.setInteger(MediaFormat.KEY_FRAME_RATE,r);
  fmt.setInteger(MediaFormat.KEY_MAX_B_FRAMES,0);
  fmt.setInteger(MediaFormat.KEY_I_FRAME_INTERVAL,1);
  fmt.setInteger(MediaFormat.KEY_COLOR_FORMAT,MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface);
  video=MediaCodec.createByCodecName(info.getName());
  video.configure(fmt,null,null,MediaCodec.CONFIGURE_FLAG_ENCODE);
  surface=video.createInputSurface();
  video.start();
  width=w;height=h;fps=r;
  codecLabel=mime.equals("video/hevc")?"HEVC":"AVC";
  preset=codecLabel+" "+height+"p";
  Log.i(TAG,info.getName()+" source="+srcW+"x"+srcH+" output="+w+"x"+h+" target_fps="+r+" bits="+bits);
  if(!preferAvc&&mime.equals("video/avc"))notice(vi()?"HEVC không khả dụng ở kích thước này, dùng AVC":"HEVC unavailable at this size, using AVC");
 }
 void countFrame(long pts){
  if(visibleFrames==0){visibleAt=pts;visiblePts=pts;}
  if(pts<=visiblePts&&visibleFrames!=0)return;
  visiblePts=pts;
  visibleFrames++;
  if(pts-visibleAt>=1500000){
   measuredFps=(visibleFrames-1)*1000000.0/(pts-visibleAt);
   visibleAt=pts;visibleFrames=1;
   if(readyAt!=0&&!Live.saving.get())ready();
  }
 }
 void drain(MediaCodec codec,boolean sound){
  MediaCodec.BufferInfo bi=new MediaCodec.BufferInfo();
  for(int count=0;count<12;count++){
   int k=codec.dequeueOutputBuffer(bi,0);
   if(k==MediaCodec.INFO_OUTPUT_FORMAT_CHANGED){
    if(sound)audioFormat=codec.getOutputFormat();else videoFormat=codec.getOutputFormat();
   }else if(k<0)break;
   else try{
    if(bi.size>0&&(bi.flags&2)==0){
     ByteBuffer b=codec.getOutputBuffer(k);
     byte[] bytes=new byte[bi.size];b.position(bi.offset);b.get(bytes);
     if(!ring.add(new Ring.Packet(bi.presentationTimeUs,bi.flags,bytes,sound)))dropped++;
     else if(!sound)countFrame(bi.presentationTimeUs);
    }
   }finally{codec.releaseOutputBuffer(k,false);}
  }
 }
 void record(){
  AudioRecord audio=null;MediaCodec aac=null;
  try{
   int hz=48000,in=AudioFormat.CHANNEL_IN_MONO,pcm=AudioFormat.ENCODING_PCM_16BIT;
   MediaFormat fmt=MediaFormat.createAudioFormat("audio/mp4a-latm",hz,1);
   fmt.setInteger(MediaFormat.KEY_AAC_PROFILE,MediaCodecInfo.CodecProfileLevel.AACObjectLC);
   fmt.setInteger(MediaFormat.KEY_BIT_RATE,96000);
   aac=MediaCodec.createEncoderByType("audio/mp4a-latm");
   aac.configure(fmt,null,null,MediaCodec.CONFIGURE_FLAG_ENCODE);aac.start();
   audio=new AudioRecord(MediaRecorder.AudioSource.CAMCORDER,hz,in,pcm,Math.max(16384,AudioRecord.getMinBufferSize(hz,in,pcm)*2));
   if(stopped)return;
   audio.startRecording();mic=true;status(this,"MIC • "+preset);
   AudioTimestamp ts=new AudioTimestamp();long samples=0,base=now(),lastLog=0;
   boolean calibrated=false;
   while(!stopped&&now()-latest<10000000){
    drain(aac,true);
    int k=aac.dequeueInputBuffer(10000);if(k<0)continue;
    ByteBuffer b=aac.getInputBuffer(k);b.clear();
    int n=audio.read(b,Math.min(2048,b.capacity()),AudioRecord.READ_BLOCKING);
    if(n<=0)throw new IOException("AudioRecord "+n);
    if(audio.getTimestamp(ts,AudioTimestamp.TIMEBASE_MONOTONIC)==0){
     long anchor=ts.nanoTime/1000-ts.framePosition*1000000/hz;
     if(!calibrated){base=anchor;calibrated=true;}
     if(samples-lastLog>hz*2){Log.i(TAG,"audio_drift_us="+(anchor-base));lastLog=samples;}
    }
    aac.queueInputBuffer(k,0,n,base+samples*1000000/hz,0);samples+=n/2;
   }
  }catch(Exception e){Log.w(TAG,"audio",e);notice(vi()?"Không thu được tiếng":"Audio unavailable");}
  finally{
   mic=false;
   if(audio!=null)audio.release();
   if(aac!=null)aac.release();
   if(!stopped)ready();
  }
 }
 private int rotation(byte[] jpeg,Shot shot)throws IOException{
  int exif=new android.media.ExifInterface(new ByteArrayInputStream(jpeg))
     .getAttributeInt(android.media.ExifInterface.TAG_ORIENTATION,1);
  BitmapFactory.Options dimensions=new BitmapFactory.Options();
  dimensions.inJustDecodeBounds=true;
  BitmapFactory.decodeByteArray(jpeg,0,jpeg.length,dimensions);
  int sensor=90;
  boolean front=false;
  try{
   if(shot.cameraId!=null){
    CameraCharacteristics info=Live.lens(shot.cameraId);
    Integer degrees=info.get(CameraCharacteristics.SENSOR_ORIENTATION);
    if(degrees!=null)sensor=degrees;
    front=Integer.valueOf(CameraCharacteristics.LENS_FACING_FRONT).equals(info.get(CameraCharacteristics.LENS_FACING));
   }
  }catch(Exception ex){Log.w(TAG,"sensor orientation",ex);}
  int degrees=CapturePolicy.rotation(exif,dimensions.outWidth,dimensions.outHeight,sensor,front,shot.deviceAngle);
  Log.i(TAG,"orientation exif="+exif+" sensor="+sensor+" device="+shot.deviceAngle+" mp4="+degrees);
  return degrees;
 }
 byte[] finish(byte[] jpeg,Shot shot)throws Exception{
  if(Looper.myLooper()==Looper.getMainLooper())throw new IOException("UI thread");
  long deadline=now()+shot.post+600000;
  synchronized(ring){
   while(shot.clip==null&&!stopped&&ring.last<shot.at+shot.post&&now()<deadline)ring.wait(65);
  }
  if(!stopped)grab(shot,true);
  Ring.Clip c=shot.clip;
  if(c==null||videoFormat==null)throw new IOException("Interrupted");
  status(this,vi()?"Đang lưu":"Saving");
  File tmp=File.createTempFile("live",".mp4",app.getCacheDir());
  try{
   int orientation=rotation(jpeg,shot);
   MediaMuxer mux=new MediaMuxer(tmp.toString(),MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4);
   try{
    mux.setOrientationHint(orientation);
    int v=mux.addTrack(videoFormat),a=-1;
    if(audioFormat!=null)for(Ring.Packet p:c.packets)if(p.audio){a=mux.addTrack(audioFormat);break;}
    mux.start();MediaCodec.BufferInfo bi=new MediaCodec.BufferInfo();
    for(Ring.Packet p:c.packets){
     if(p.audio&&a<0)continue;
     bi.set(0,p.data.length,p.us-c.start,p.flags);
     mux.writeSampleData(p.audio?a:v,ByteBuffer.wrap(p.data),bi);
    }
    mux.stop();
   }finally{mux.release();}
   Log.i(TAG,"pre_us="+c.pts+" post_us="+(c.end-c.start-c.pts)+" sensor="+shot.sensor+" dropped="+dropped);
   if(c.pts+250000<shot.pre||c.end-c.start-c.pts+250000<shot.post)notice((vi()?"Clip ngắn: trước/sau ":"Short clip: before/after ")+c.pts/100000/10.0+"/"+(c.end-c.start-c.pts)/100000/10.0+" s, "+(vi()?"cài ":"set ")+shot.pre/1000000.0+"/"+shot.post/1000000.0+" s");
   return Photo.join(jpeg,java.nio.file.Files.readAllBytes(tmp.toPath()),c.pts);
  }finally{tmp.delete();if(!stopped)ready();}
 }
}
