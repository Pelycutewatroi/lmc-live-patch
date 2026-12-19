package live;
import android.content.*;
import android.media.*;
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
 final HandlerThread worker=new HandlerThread("Live-AVC");
 final Handler h;
 final Gl gl=new Gl();
 final int pre,post,size,rate,mbps;
 final boolean sound;
 volatile boolean stopped,mic,started;
 volatile MediaFormat videoFormat,audioFormat;
 volatile long offset=Long.MIN_VALUE,latest,first;
 volatile String camera;
 MediaCodec video;
 Surface surface;
 int width,height,fps,dropped,srcW,srcH;
 long sync;
 String preset="";
 static final class Shot {
  long at,wall=System.currentTimeMillis();boolean sensor;
  Shot(long t){at=t;}
 }
 Recorder(Context c,SharedPreferences p){
  app=c;pre=p.getInt("pre",3)*500000;post=p.getInt("post",3)*500000;
  size=p.getInt("height",720);rate=p.getInt("fps",30);mbps=p.getInt("mbps",0);sound=p.getBoolean("mic",false);
  for(int i=0;i<3;i++)pool.add(new Gl.Frame());
  worker.start();h=new Handler(worker.getLooper());
  h.postDelayed(new Runnable(){public void run(){
   if(stopped)return;
   if(latest==0||now()-latest>2500000){error("No YUV preview");return;}
   PowerManager pm=app.getSystemService(PowerManager.class);
   if(pm.getCurrentThermalStatus()>=PowerManager.THERMAL_STATUS_SEVERE){error("Thermal");return;}
   h.postDelayed(this,2000);
  }},5500);
 }
 void error(String msg){
  if(stopped)return;
  Log.w(TAG,msg);stop();status(this,"ERROR "+msg);
 }
 void stop(){
  if(stopped)return;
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
 void shot(){
  synchronized(shots){
   if(shots.size()>=4)shots.removeFirst();
   shots.add(new Shot(now()));
  }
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
   shots.removeIf(s->System.currentTimeMillis()-s.wall>13000);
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
   srcW=w;srcH=hh;offset=t-sensor;first=t;
   Log.i(TAG,"YUV "+w+"x"+hh+" offset_us="+offset);
  }
  if(w!=srcW||hh!=srcH)return;
  long pts=sensor+offset;
  if(Math.abs(t-pts)>500000)return;
  if(pts-latest<1000000/(fps==0?rate:fps)-1800)return;
  Gl.Frame f=pool.poll();
  if(f==null){dropped++;return;}
  try{f.fill(im,pts);latest=pts;}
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
   }catch(Exception ex){Log.e(TAG,"video",ex);error("AVC/EGL");}
   finally{pool.offer(f);}
  }))pool.offer(f);
 }
 long readyAt;
 void ready(){status(this,(vi()?"Sẵn sàng ":"Ready ")+preset+(mic?" MIC":""));}
 void open()throws Exception{
  MediaCodecInfo info=null;
  outer:for(MediaCodecInfo i:new MediaCodecList(MediaCodecList.REGULAR_CODECS).getCodecInfos()){
   if(!i.isEncoder()||!i.isHardwareAccelerated())continue;
   for(String type:i.getSupportedTypes())if(type.equals("video/avc")){
    MediaCodecInfo.CodecCapabilities caps=i.getCapabilitiesForType(type);
    boolean surfaceOk=false;
    for(int fmt:caps.colorFormats)if(fmt==MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)surfaceOk=true;
    if(!surfaceOk)continue;
    for(int sh:new int[]{1080,720,480,360}){
     if(sh>size||sh>srcH)continue;
     int sw=Math.round((float)srcW*sh/srcH/2)*2;
     for(int r:new int[]{30,24,15})if(r<=rate&&caps.getVideoCapabilities().areSizeAndRateSupported(sw,sh,r)){
      info=i;width=sw;height=sh;fps=r;break outer;
     }
    }
   }
  }
  if(info==null)throw new IOException("AVC unsupported");
  int bits=info.getCapabilitiesForType("video/avc").getVideoCapabilities().getBitrateRange().clamp((mbps==0?(height>720?8:height>480?4:2):mbps)*1000000);
  MediaFormat fmt=MediaFormat.createVideoFormat("video/avc",width,height);
  fmt.setInteger(MediaFormat.KEY_BIT_RATE,bits);fmt.setInteger(MediaFormat.KEY_FRAME_RATE,fps);
  fmt.setInteger(MediaFormat.KEY_MAX_B_FRAMES,0);fmt.setInteger(MediaFormat.KEY_I_FRAME_INTERVAL,1);
  fmt.setInteger(MediaFormat.KEY_COLOR_FORMAT,MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface);
  video=MediaCodec.createByCodecName(info.getName());
  video.configure(fmt,null,null,MediaCodec.CONFIGURE_FLAG_ENCODE);
  surface=video.createInputSurface();video.start();gl.open(surface,width,height);
  started=true;preset=height+"p/"+fps;
  Log.i(TAG,info.getName()+" "+preset+" bits="+bits);
  if(sound&&app.checkSelfPermission("android.permission.RECORD_AUDIO")==0&&!stopped)new Thread(this::record,"Live-AAC").start();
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
   while(!stopped&&now()-latest<1500000){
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
 byte[] finish(byte[] jpeg,Shot shot)throws Exception{
  if(Looper.myLooper()==Looper.getMainLooper())throw new IOException("UI thread");
  long deadline=now()+post+600000;
  synchronized(ring){
   while(!stopped&&ring.last<shot.at+post&&now()<deadline)ring.wait(65);
  }
  if(stopped||videoFormat==null)throw new IOException("Interrupted");
  status(this,vi()?"Đang lưu":"Saving");
  Ring.Clip c=ring.cut(shot.at,pre,post);
  File tmp=File.createTempFile("live",".mp4",app.getCacheDir());
  try{
   int orientation=new android.media.ExifInterface(new ByteArrayInputStream(jpeg)).getAttributeInt("Orientation",1);
   MediaMuxer mux=new MediaMuxer(tmp.toString(),MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4);
   try{
    mux.setOrientationHint(orientation==6?90:orientation==8?270:orientation==3?180:0);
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
   if(c.pts+250000<pre||c.end-c.start-c.pts+250000<post)notice(vi()?"Clip ngắn do thiếu khung hình":"Short clip: missing frames");
   return Photo.join(jpeg,java.nio.file.Files.readAllBytes(tmp.toPath()),c.pts);
  }finally{tmp.delete();if(!stopped)ready();}
 }
}
