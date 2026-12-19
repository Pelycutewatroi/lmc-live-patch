package live;
import android.media.Image;
import android.opengl.*;
import android.view.Surface;
import java.nio.*;
import static android.opengl.EGL14.*;
import static android.opengl.GLES20.*;

/** Đọc các plane trước khi trả lại Image cho LMC. Không giữ Image của camera. */
final class Gl {
 static final class Frame {
  ByteBuffer[] buf=new ByteBuffer[3];
  int[] stride=new int[3],step=new int[3];
  int w,h; long us;
  void fill(Image im,long t){
   w=im.getWidth();h=im.getHeight();us=t;
   Image.Plane[] planes=im.getPlanes();
   for(int i=0;i<3;i++){
    Image.Plane p=planes[i];
    int s=stride[i]=p.getRowStride(),ps=step[i]=p.getPixelStride();
    if((ps!=1&&ps!=2)||s%ps!=0||s>4096)throw new IllegalArgumentException();
    int size=s*(i==0?h:h/2);
    ByteBuffer src=p.getBuffer().duplicate();
    if(buf[i]==null||buf[i].capacity()<size)buf[i]=ByteBuffer.allocateDirect(size);
    ByteBuffer dst=buf[i];dst.clear();
    src.limit(src.position()+Math.min(size,src.remaining()));dst.put(src);dst.position(0);dst.limit(size);
   }
  }
 }
 EGLDisplay display=EGL_NO_DISPLAY;
 EGLContext context=EGL_NO_CONTEXT;
 EGLSurface window=EGL_NO_SURFACE;
 int program;
 int[] textures=new int[3],widths=new int[3],heights=new int[3],types=new int[3];
 FloatBuffer points=ByteBuffer.allocateDirect(32).order(ByteOrder.nativeOrder()).asFloatBuffer();
 static void check(boolean ok){if(!ok)throw new IllegalStateException("EGL "+eglGetError());}
 int shader(int type,String text){
  int id=glCreateShader(type);glShaderSource(id,text);glCompileShader(id);
  int[] status=new int[1];glGetShaderiv(id,GL_COMPILE_STATUS,status,0);
  if(status[0]==0)throw new IllegalStateException(glGetShaderInfoLog(id));
  return id;
 }
 void open(Surface surface,int w,int h){
  display=eglGetDisplay(EGL_DEFAULT_DISPLAY);int[] n=new int[2];
  check(eglInitialize(display,n,0,n,1));
  EGLConfig[] config=new EGLConfig[1];
  check(eglChooseConfig(display,new int[]{EGL_RENDERABLE_TYPE,4,EGL_SURFACE_TYPE,EGL_WINDOW_BIT,EGL_RED_SIZE,8,EGL_GREEN_SIZE,8,EGL_BLUE_SIZE,8,0x3142,1,EGL_NONE},0,config,0,1,n,0)&&n[0]>0);
  context=eglCreateContext(display,config[0],EGL_NO_CONTEXT,new int[]{EGL_CONTEXT_CLIENT_VERSION,2,EGL_NONE},0);
  window=eglCreateWindowSurface(display,config[0],surface,new int[]{EGL_NONE},0);
  check(eglMakeCurrent(display,window,window,context));
  program=glCreateProgram();
  glAttachShader(program,shader(GL_VERTEX_SHADER,"attribute vec2 p; varying vec2 uv; void main(){uv=vec2(p.x,-p.y)*0.5+0.5;gl_Position=vec4(p,0.,1.);}"));
  glAttachShader(program,shader(GL_FRAGMENT_SHADER,
   "precision mediump float; varying vec2 uv; uniform sampler2D a,b,c; uniform vec3 s; void main(){"+
   "float y=(texture2D(a,vec2(uv.x*s.x,uv.y)).r-0.062745)*1.164;"+
   "float u=texture2D(b,vec2(uv.x*s.y,uv.y)).r-0.50196; float v=texture2D(c,vec2(uv.x*s.z,uv.y)).r-0.50196;"+
   "gl_FragColor=vec4(y+1.596*v,y-0.392*u-0.813*v,y+2.017*u,1.0);}"));
  glBindAttribLocation(program,0,"p");glLinkProgram(program);glGetProgramiv(program,GL_LINK_STATUS,n,0);check(n[0]!=0);
  glUseProgram(program);glViewport(0,0,w,h);glPixelStorei(GL_UNPACK_ALIGNMENT,1);
  points.put(new float[]{-1,-1,1,-1,-1,1,1,1}).position(0);
  glEnableVertexAttribArray(0);glVertexAttribPointer(0,2,GL_FLOAT,false,0,points);
  glGenTextures(3,textures,0);
  for(int i=0;i<3;i++){
   glUniform1i(glGetUniformLocation(program,new String[]{"a","b","c"}[i]),i);
   glActiveTexture(GL_TEXTURE0+i);glBindTexture(GL_TEXTURE_2D,textures[i]);
   glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_MIN_FILTER,GL_LINEAR);glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_MAG_FILTER,GL_LINEAR);
   glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_WRAP_S,GL_CLAMP_TO_EDGE);glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_WRAP_T,GL_CLAMP_TO_EDGE);
  }
 }
 void draw(Frame f){
  for(int i=0;i<3;i++){
   glActiveTexture(GL_TEXTURE0+i);
   int fmt=f.step[i]==1?GL_LUMINANCE:GL_LUMINANCE_ALPHA,w=f.stride[i]/f.step[i],h=i==0?f.h:f.h/2;
   if(widths[i]!=w||heights[i]!=h||types[i]!=fmt){
    widths[i]=w;heights[i]=h;types[i]=fmt;
    glTexImage2D(GL_TEXTURE_2D,0,fmt,w,h,0,fmt,GL_UNSIGNED_BYTE,f.buf[i]);
   }else glTexSubImage2D(GL_TEXTURE_2D,0,0,0,w,h,fmt,GL_UNSIGNED_BYTE,f.buf[i]);
  }
  glUniform3f(glGetUniformLocation(program,"s"),(float)f.w/widths[0],0.5f*f.w/widths[1],0.5f*f.w/widths[2]);
  glDrawArrays(GL_TRIANGLE_STRIP,0,4);check(glGetError()==GL_NO_ERROR);
  check(EGLExt.eglPresentationTimeANDROID(display,window,f.us*1000));check(eglSwapBuffers(display,window));
 }
 void close(){
  if(display==EGL_NO_DISPLAY)return;
  eglMakeCurrent(display,EGL_NO_SURFACE,EGL_NO_SURFACE,EGL_NO_CONTEXT);
  if(window!=EGL_NO_SURFACE)eglDestroySurface(display,window);
  if(context!=EGL_NO_CONTEXT)eglDestroyContext(display,context);
  eglReleaseThread();eglTerminate(display);
 }
}
