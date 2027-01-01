package live;
import android.app.*;
import android.content.*;
import android.database.Cursor;
import android.graphics.Color;
import android.hardware.camera2.*;
import android.media.Image;
import android.net.Uri;
import android.os.*;
import android.util.Log;
import android.util.Size;
import android.util.Range;
import android.hardware.camera2.params.StreamConfigurationMap;
import android.view.*;
import android.widget.*;
import java.io.*;
import java.nio.*;
import java.nio.channels.FileChannel;
import java.nio.file.*;
import java.text.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;

public final class Live {
 static final String TAG="LMC-Live";
 static final Handler main=new Handler(Looper.getMainLooper());
 public static volatile boolean photoMode;
 static volatile Recorder active,retired;
 static volatile Activity owner;
 static volatile Context app;
 static Button button;
 private static boolean reopenAfterPermission;
 static volatile SharedPreferences prefs;
 static volatile Size motionInput;
 private static final Map<String,CameraCharacteristics> lenses = new ConcurrentHashMap<>();
 private static OrientationEventListener rotationListener;
 static volatile int angle;

 static CameraCharacteristics lens(String id) throws CameraAccessException {
  CameraCharacteristics info=lenses.get(id);
  if(info==null){
   info=app.getSystemService(CameraManager.class).getCameraCharacteristics(id);
   lenses.put(id,info);
  }
  return info;
 }

 // LMC: "on" = HDR+ Enhanced (chụp chùm sau khi bấm), "auto" = HDR+ thường (ZSL).
 private static volatile SharedPreferences lmcPrefs;
 private static SharedPreferences.OnSharedPreferenceChangeListener hdrListener;
 private static boolean lastEnhanced;
 static final String HDR_KEY="pref_camera_hdr_plus_key";

 static boolean enhancedHdr(){
  SharedPreferences p=lmcPrefs;
  if(p==null)return false;
  try{return "on".equals(p.getString(HDR_KEY,null));}
  catch(ClassCastException ex){return false;}
 }

 // Đổi HDR thì mở lại phiên camera để template và stream khớp chế độ mới.
 private static synchronized void watchHdr(){
  if(hdrListener!=null)return;
  lmcPrefs=app.getSharedPreferences(app.getPackageName()+"_preferences",0);
  lastEnhanced=enhancedHdr();
  hdrListener=(p,key)->{
   if(!HDR_KEY.equals(key))return;
   boolean enhanced=enhancedHdr();
   if(enhanced==lastEnhanced)return;
   lastEnhanced=enhanced;
   Log.i(TAG,"hdr_enhanced="+enhanced);
   main.post(()->{
    Activity a=owner;Recorder r=active;
    if(a==null||inVideo||saving.get()||(r!=null&&r.hasPendingShot()))return;
    if(prefs.getBoolean("live",false)&&prefs.getBoolean("smooth",true))applySettings(a,true);
   });
  };
  lmcPrefs.registerOnSharedPreferenceChangeListener(hdrListener);
 }

 // Preview khi HDR+ Enhanced: 0 gốc, 1 bớt RAW. Không khóa 30 fps: chùm chụp phơi lâu hơn
 // 33 ms xen với preview 30 fps thì ra khung đen.
 private static volatile CaptureRequest.Builder plannedBuilder;
 static int hdrPreview(){
  SharedPreferences s=prefs;
  return s==null||s.getInt("hdr_preview",1)==0?0:1;
 }
 static boolean rawOnly(){
  SharedPreferences s=prefs;
  if(s==null||!enhancedHdr())return false;
  int mode=hdrPreview();
  return mode==1&&photoMode&&s.getBoolean("live",false)&&s.getBoolean("smooth",true);
 }
 public static boolean wantPlan(boolean record){return record||rawOnly();}
 public static void planned(CaptureRequest.Builder request){plannedBuilder=request;}
 public static void repeating(CaptureRequest.Builder request,String id,boolean record){
  if(record)preview(request,id,false);
 }

 private static void lock30(CaptureRequest.Builder request,CameraCharacteristics info){
  Integer ae=request.get(CaptureRequest.CONTROL_AE_MODE);
  Range<Integer>[] ranges=info.get(CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES);
  if(ae==null||ae==CaptureRequest.CONTROL_AE_MODE_OFF||ranges==null)return;
  for(Range<Integer> range:ranges){
   if(range.getLower()==30&&range.getUpper()==30){
    request.set(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE,range);
    return;
   }
  }
 }

 public static int previewTemplate(int original){
  SharedPreferences settings=prefs;
  // HDR nâng cao: giữ template gốc, không khóa 30 fps.
  if(settings==null||enhancedHdr())return original;
  return CapturePolicy.previewTemplate(settings.getBoolean("live",false),
      settings.getBoolean("smooth",true),original);
 }

 // Invoked only for builders that were successfully created from TEMPLATE_RECORD.
 public static void preview(CaptureRequest.Builder request,String id,boolean session){
  if(id==null)return;
  try{
   CameraCharacteristics info=lens(id);
   if(session){
    List<CaptureRequest.Key<?>> keys=info.getAvailableSessionKeys();
    if(keys==null||!keys.contains(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE))return;
   }else{
    request.set(CaptureRequest.CONTROL_CAPTURE_INTENT,CaptureRequest.CONTROL_CAPTURE_INTENT_VIDEO_RECORD);
   }
   lock30(request,info);
   Log.i(TAG,"smooth camera="+id+" template=RECORD session="+session+
       " fps="+request.get(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE));
  }catch(Exception ex){Log.w(TAG,"preview",ex);}
 }

 private static void trackRotation(boolean enabled){
  if(rotationListener!=null){
   rotationListener.disable();
   rotationListener=null;
  }
  if(!enabled)return;
  rotationListener=new OrientationEventListener(app){
   @Override public void onOrientationChanged(int value){
    if(value!=ORIENTATION_UNKNOWN)angle=value;
   }
  };
  if(rotationListener.canDetectOrientation())rotationListener.enable();
 }
 static final int DEFAULT_HEIGHT = 1080;

 public static void init(Context context){
  app=context.getApplicationContext();
  prefs=app.getSharedPreferences("live_local_v1",0);
  watchHdr();
 }

 public static Size motionSize(String cameraId,int format,int width,int height){
  SharedPreferences settings=prefs;
  if(format==android.graphics.ImageFormat.YUV_420_888)motionInput=null;
  if(settings==null||!settings.getBoolean("live",false)||format!=android.graphics.ImageFormat.YUV_420_888)return null;
  int limit=settings.getInt("height",DEFAULT_HEIGHT);
  if(limit<=480)return null;
  try{
   StreamConfigurationMap map=lens(cameraId)
     .get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP);
   if(map==null)return null;
   Size[] sizes=map.getOutputSizes(format);
   if(sizes==null)return null;
   Size best=null;
   long bestDuration=0;
   boolean smooth=settings.getBoolean("smooth",true)&&photoMode;
   for(Size candidate:sizes){
    int w=candidate.getWidth(),h=candidate.getHeight();
    if(w>1920||h>limit||h<720||w<h||(w&1)!=0||(h&1)!=0)continue;
    long duration=map.getOutputMinFrameDuration(format,candidate);
    if(duration>66666667L)continue;
    boolean closer=best!=null&&Math.abs((long)w*height-(long)width*h)
        <Math.abs((long)best.getWidth()*height-(long)width*h);
    if(best==null||CapturePolicy.preferStream(h,duration,best.getHeight(),bestDuration,smooth,closer)){
     best=candidate;
     bestDuration=duration;
    }
   }
   motionInput=best;
   Log.i(TAG,"motion_input camera="+cameraId+" original="+width+"x"+height+" target="+limit+" selected="+best);
   return best;
  }catch(Exception ex){Log.w(TAG,"motion_input",ex);return null;}
 }

 public static void focus(TotalCaptureResult result){
  Recorder recorder=active;
  if(recorder==null||recorder.stopped)return;
  recorder.focus(result);
 }
 static final AtomicBoolean saving=new AtomicBoolean();
 static final ExecutorService mux=Executors.newSingleThreadExecutor(r->new Thread(r,"Live-Mux"));
 static long now(){return System.nanoTime()/1000;}
 static boolean vi(){return "vi".equals(Locale.getDefault().getLanguage());}
 static void notice(String text){main.post(()->{if(owner!=null)Toast.makeText(app,text,Toast.LENGTH_SHORT).show();});}
 static void status(Recorder r,String text){main.post(()->{if(active==r&&button!=null)button.setText("Live • "+text);});}
 public static void resume(Activity a){
  try{
   if(owner==a&&button!=null)return;
   if(owner!=null)pause(owner);
   owner=a;init(a);
   a.getWindow().getDecorView().post(()->{
    if(owner!=a||a.isFinishing()||a.isDestroyed())return;
    try{
     button=new Button(a);button.setAllCaps(false);button.setTextSize(11);button.setTextColor(Color.WHITE);
     button.setBackgroundColor(0x99000000);button.setPadding(dp(9),0,dp(9),0);
     button.setOnClickListener(v->{
      if(busy())return;
      boolean on=active==null||active.stopped;
      boolean changed=prefs.getBoolean("live",false)!=on;
      prefs.edit().putBoolean("live",on).apply();
      applySettings(a,changed&&prefs.getBoolean("smooth",true));
     });
     button.setOnLongClickListener(v->{menu(a);return true;});
     FrameLayout.LayoutParams lp=new FrameLayout.LayoutParams(-2,dp(38),Gravity.END|Gravity.CENTER_VERTICAL);
     lp.setMarginEnd(dp(6));lp.bottomMargin=dp(90);a.addContentView(button,lp);
     boolean reopen=reopenAfterPermission;
     reopenAfterPermission=false;
     applySettings(a,reopen);
    }catch(Exception ex){Log.e(TAG,"UI",ex);}
   });
  }catch(Exception ex){Log.e(TAG,"resume",ex);}
 }
 static int dp(int n){return Math.round(app.getResources().getDisplayMetrics().density*n);}
 static boolean busy(){
  Recorder recorder=active;
  if(saving.get()||(recorder!=null&&recorder.hasPendingShot())){
   notice(vi()?"Đang lưu ảnh":"Saving photo");
   return true;
  }
  return false;
 }

 static void applySettings(Activity activity,boolean rebuild){
  if(rebuild&&photoMode&&owner==activity&&!activity.isFinishing()&&!activity.isDestroyed()){
   // A new camera session is needed when switching the preview template.
   // The regular pause/resume hooks stop the old encoder and start the new one.
   try{
    activity.recreate();
    return;
   }catch(IllegalStateException ex){
    Log.w(TAG,"reopen",ex);
    notice(vi()?"Mở lại camera để áp dụng preview":"Reopen camera to apply preview settings");
   }
  }
  restart();
 }

 private static volatile boolean inVideo;
 public static void videoMode(boolean video){
  if(inVideo==video)return;
  inVideo=video;
  main.post(()->{
   if(owner==null||button==null||video!=inVideo)return;
   // Keep an in-progress save alive when changing modes.
   Recorder r=active;
   if(video&&(saving.get()||(r!=null&&r.hasPendingShot()))){
    button.setVisibility(View.GONE);
    return;
   }
   restart();
  });
 }

 static void restart(){
  trackRotation(false);
  Recorder prior=active;active=null;if(prior!=null)prior.stop();
  if(button==null||owner==null)return;
  button.setVisibility(inVideo?View.GONE:View.VISIBLE);
  if(inVideo)return;
  if(!prefs.getBoolean("live",false)){button.setText(vi()?"Live • Tắt":"Live • Off");return;}
  button.setText(vi()?"Live • Đang đệm":"Live • Buffering");
  try{active=new Recorder(app,prefs);trackRotation(true);}catch(Exception e){Log.e(TAG,"start",e);button.setText("Live • Error");}
 }
 public static void pause(Activity a){
  if(owner!=a)return;
  trackRotation(false);
  owner=null;Recorder r=active;active=null;
  if(r!=null)r.stop();
  if(button!=null&&button.getParent() instanceof ViewGroup)((ViewGroup)button.getParent()).removeView(button);
  button=null;
 }
 static Spinner option(LinearLayout box,String label,String[] choices,int selected){
  TextView title=new TextView(box.getContext());title.setText(label);box.addView(title);
  Spinner s=new Spinner(box.getContext());ArrayAdapter<String> adapter=new ArrayAdapter<>(box.getContext(),android.R.layout.simple_spinner_dropdown_item,choices);
  s.setAdapter(adapter);s.setSelection(Math.max(0,Math.min(selected,choices.length-1)));box.addView(s);return s;
 }
 static void menu(Activity a){
  LinearLayout box=new LinearLayout(a);box.setOrientation(LinearLayout.VERTICAL);box.setPadding(dp(20),dp(6),dp(20),dp(10));
  ScrollView scroll=new ScrollView(a);scroll.addView(box);
  String[] times=new String[11];for(int i=0;i<11;i++)times[i]=(i/2f)+" s";
  LinearLayout row=new LinearLayout(a);box.addView(row);
  Spinner pre=option(box,vi()?"Trước khi chụp":"Pre-roll",times,prefs.getInt("pre",3));
  Spinner post=option(box,vi()?"Sau khi chụp":"Post-roll",times,prefs.getInt("post",3));
  for(int n:new int[]{3,2,5}){
   Button b=new Button(a);b.setText(n+" s");row.addView(b);
   b.setOnClickListener(v->{pre.setSelection(n);post.setSelection(n);});
  }
  int h=prefs.getInt("height",DEFAULT_HEIGHT),f=prefs.getInt("fps",30);
  Spinner res=option(box,vi()?"Độ phân giải tối đa":"Maximum resolution",new String[]{"480p","720p","1080p"},h==480?0:h==720?1:2);
  Spinner fps=option(box,vi()?"FPS tối đa":"Maximum FPS",new String[]{"15","24","30"},f==15?0:f==24?1:2);
  Spinner codec=option(box,vi()?"Mã hóa":"Codec",new String[]{"HEVC (H.265)","AVC (H.264)"},prefs.getBoolean("avc",false)?1:0);
  Spinner bits=option(box,"Mbps",new String[]{"Auto","2","4","6","8"},prefs.getInt("mbps",0)/2);
  int hdrBefore=hdrPreview();
  Spinner hdr=option(box,vi()?"Preview khi HDR nâng cao":"Preview with HDR+ Enhanced",
    vi()?new String[]{"Gốc (an toàn)","Bớt RAW (mượt hơn)"}
        :new String[]{"Stock (safe)","Fewer RAW (smoother)"},hdrBefore);
  boolean smoothBefore=prefs.getBoolean("smooth",true);
  CheckBox smooth=new CheckBox(a);
  smooth.setText(vi()?"Ưu tiên preview mượt khi bật Live (giảm tần suất RAW)":"Smooth preview with Live (lower RAW cadence)");
  smooth.setChecked(smoothBefore);
  box.addView(smooth);
  CheckBox mic=new CheckBox(a);mic.setText(vi()?"Thu âm khi Live bật":"Record audio while Live is on");mic.setChecked(prefs.getBoolean("mic",false));box.addView(mic);
  new AlertDialog.Builder(a).setTitle("Live Photo").setView(scroll).setNegativeButton(android.R.string.cancel,null).setPositiveButton(android.R.string.ok,(d,i)->{
   int l=pre.getSelectedItemPosition(),r=post.getSelectedItemPosition();
   if(l+r==0){notice(vi()?"Chọn thời lượng lớn hơn 0":"Select a positive duration");return;}
   if(busy())return;
   boolean audio=mic.isChecked();
   prefs.edit().putInt("pre",l).putInt("post",r).putInt("height",new int[]{480,720,1080}[res.getSelectedItemPosition()])
     .putInt("fps",new int[]{15,24,30}[fps.getSelectedItemPosition()]).putInt("mbps",bits.getSelectedItemPosition()*2).putBoolean("smooth",smooth.isChecked()).putInt("hdr_preview",hdr.getSelectedItemPosition()).putBoolean("mic",audio).putBoolean("avc",codec.getSelectedItemPosition()==1).apply();
   boolean rebuild=smoothBefore!=smooth.isChecked()||hdrBefore!=hdr.getSelectedItemPosition()||h!=prefs.getInt("height",DEFAULT_HEIGHT);
   rebuild=rebuild&&prefs.getBoolean("live",false);
   if(audio&&a.checkSelfPermission("android.permission.RECORD_AUDIO")!=0){
    reopenAfterPermission=rebuild&&photoMode;
    a.requestPermissions(new String[]{"android.permission.RECORD_AUDIO"},4718);
    notice(vi()?"Nếu thiếu quyền, clip sẽ không có tiếng":"No permission means silent video");
    return;
   }
   applySettings(a,rebuild);
  }).show();
 }
 public static void image(Image i){
  Recorder r=active;if(r==null||r.stopped)return;
  try{r.offer(i);}catch(Exception e){Log.w(TAG,"frame",e);}
 }
 public static void click(){Recorder r=active;if(r!=null&&!r.stopped)r.shot();}
 public static void capture(CameraCaptureSession s,CaptureRequest req,long ns){
  Recorder r=active;if(r==null||r.stopped)return;
  try{
   String id=s.getDevice().getId();
   if(r.camera==null)r.camera=id;
   else if(!id.equals(r.camera)){r.stop();main.post(()->{if(active==r)restart();});return;}
   Integer intent=req.get(CaptureRequest.CONTROL_CAPTURE_INTENT);
   if(intent!=null&&intent==CaptureRequest.CONTROL_CAPTURE_INTENT_STILL_CAPTURE)r.sensor(ns/1000);
  }catch(Exception e){Log.w(TAG,"capture",e);}
 }
 static long timestamp(String name){
  try{return new SimpleDateFormat("'IMG_'yyyyMMdd_HHmmss_SSS",Locale.US).parse(name).getTime();}
  catch(Exception ignored){return System.currentTimeMillis();}
 }
 static String filename(long time,boolean live){
  return "IMG_"+new SimpleDateFormat("yyyyMMdd_HHmmss_SSS",Locale.US).format(new Date(time))+(live?".MP.jpg":".jpg");
 }
 static String write(String name,Uri uri,File file){
  if(name==null||!name.matches("IMG_[0-9]{8}_[0-9]{6}_[0-9]{3}(?:\\.MP|\\.MV)?\\.jpg")||app==null)return name;
  Recorder r=active;
  boolean tagged=name.endsWith(".MP.jpg")||name.endsWith(".MV.jpg");
  Recorder old=retired;
  if((r==null||r.stopped)&&old==null&&!tagged)return name;
  if(Looper.myLooper()==Looper.getMainLooper()||!saving.compareAndSet(false,true))return name;
  try{
   long wall=timestamp(name);
   Recorder.Shot shot=r==null||r.stopped?null:r.take(wall);
   Recorder from=r;
   if(shot==null&&old!=null){
    shot=old.take(wall);from=old;
    if(old.shots.isEmpty()&&retired==old)retired=null;
   }
   final Recorder source=from;
   final Recorder.Shot taken=shot;
   if(shot==null&&!tagged)return name;
   ContentResolver cr=app.getContentResolver();
   if(uri!=null){
    if(!"media".equals(uri.getAuthority()))return name;
    try(Cursor cur=cr.query(uri,new String[]{"is_pending","owner_package_name"},null,null,null)){
     if(cur==null||!cur.moveToFirst()||cur.getInt(0)!=1||!app.getPackageName().equals(cur.getString(1)))return name;
    }
   }
   byte[] b;
   try(InputStream in=uri==null?new FileInputStream(file):cr.openInputStream(uri)){
    ByteArrayOutputStream out=new ByteArrayOutputStream();byte[] block=new byte[65536];int n;
    while((n=in.read(block))>0){if(out.size()+n>32000000)return name;out.write(block,0,n);}b=out.toByteArray();
   }
   Photo.J j=new Photo.J(b);
   boolean valid=false;
   if(j.end<b.length){
    for(int i=j.end;i+20<b.length;i++)if(Photo.at(b,i,"hdlr")&&Photo.at(b,i+12,"vide")){valid=true;break;}
    if(valid&&shot==null)return name;
   }
   byte[] result=null;boolean live=false;
   if(shot!=null){
    try{result=mux.submit(()->source.finish(b,taken)).get(8,TimeUnit.SECONDS);live=true;}
    catch(Exception error){Log.w(TAG,"still",error);notice(vi()?"Thiếu video, giữ ảnh tĩnh":"No usable video, saved still");}
   }
   if(!live){
    if(valid||!tagged)return name;
    result=Photo.join(b,new byte[0],0);
   }
   String finalName=filename(wall,live);
   if(file!=null){
    File temp=File.createTempFile(".live",".part",file.getParentFile());
    try{
     try(FileOutputStream out=new FileOutputStream(temp)){out.write(result);out.getFD().sync();}
     Files.move(temp.toPath(),file.toPath(),StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);
    }finally{temp.delete();}
   }else{
    try(ParcelFileDescriptor fd=cr.openFileDescriptor(uri,"rw");FileOutputStream out=new ParcelFileDescriptor.AutoCloseOutputStream(fd)){
     FileChannel ch=out.getChannel();
     if(ch.size()!=b.length)return name;
     try{put(ch,result);}catch(IOException ex){put(ch,b);throw ex;}
    }
   }
   Log.i(TAG,"published live="+live+" bytes="+result.length);
   return finalName;
  }catch(Exception e){Log.e(TAG,"publish",e);return name;}
  finally{saving.set(false);}
 }
 static void put(FileChannel ch,byte[] data)throws IOException{
  ch.position(0);ByteBuffer src=ByteBuffer.wrap(data);
  while(src.hasRemaining())if(ch.write(src)<=0)throw new EOFException();
  ch.truncate(data.length);ch.force(true);
 }
 public static String publish(Uri uri,String name){return write(name,uri,null);}
 public static File file(File src,File dst){
  if(dst==null||src==null||dst.exists())return dst;
  String name=write(dst.getName(),null,src);
  File renamed=new File(dst.getParentFile(),name);return renamed.exists()?dst:renamed;
 }
}
