package live;
import java.io.*;
import java.nio.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.regex.*;
final class Photo {
 static final String HEADER="http://ns.adobe.com/xap/1.0/\0";
 static final String DESC="<rdf:Description rdf:about=\"\"";
 static final String EMPTY="<x:xmpmeta xmlns:x=\"adobe:ns:meta/\"><rdf:RDF xmlns:rdf=\"http://www.w3.org/1999/02/22-rdf-syntax-ns#\">"+DESC+"></rdf:Description></rdf:RDF></x:xmpmeta>";
 static byte[] utf(String s){return s.getBytes(StandardCharsets.UTF_8);}
 static boolean at(byte[] b,int i,String s){
  if(i<0||i+s.length()>b.length)return false;
  for(int j=0;j<s.length();j++)if((b[i+j]&255)!=s.charAt(j))return false;
  return true;
 }
 static void require(boolean b)throws IOException{if(!b)throw new IOException("Unexpected JPEG layout");}
 static String item(String mime,String role,int n){
  return "<rdf:li rdf:parseType=\"Resource\"><Container:Item Item:Mime=\""+mime+"\" Item:Semantic=\""+role+"\" Item:Length=\""+n+"\"/></rdf:li>";
 }
 static byte[] segment(String xml)throws IOException{
  byte[] s=utf(HEADER+xml);require(s.length<=65533);
  return ByteBuffer.allocate(s.length+4).putShort((short)0xffe1).putShort((short)(s.length+2)).put(s).array();
 }
 static final class J {
  int a=2,z=2,mpf=-1,end;String x=EMPTY;
  J(byte[] b)throws IOException{
   require(at(b,0,"\u00ff\u00d8"));
   int i=2;
   while(i+4<=b.length&&(b[i]&255)==255){
    int k=b[i+1]&255;
    if(k==218)break;
    int n=i+2+((b[i+2]&255)<<8)+(b[i+3]&255);
    require(n>=i+4&&n<=b.length);
    if(k==225&&at(b,i+4,HEADER)){
     require(a==z);a=i;z=n;
     int p=i+4+HEADER.length();x=new String(b,p,n-p,StandardCharsets.UTF_8);
    }
    if(k==226&&at(b,i+4,"MPF\0"))mpf=i+8;
    i=n;
   }
   end=b.length;
   if(x.contains(":MotionPhoto=\"1\"")){
    Matcher m=Pattern.compile("<Container:Item\\s+[^>]+>").matcher(x);
    boolean found=false;
    while(m.find())if(m.group().contains("Semantic=\"MotionPhoto\"")){
     Matcher l=Pattern.compile("Item:Length=\"(\\d+)\"").matcher(m.group());
     require(l.find());end-=Integer.parseInt(l.group(1));found=true;
    }
    require(found&&at(b,end+4,"ftyp"));
   }
   require(end>i+2&&at(b,end-2,"\u00ff\u00d9"));
  }
 }
 static byte[] original(byte[] b)throws IOException{
  J j=new J(b);
  return splice(b,j,new byte[0],new byte[0]);
 }
 static byte[] splice(byte[] b,J j,byte[] seg,byte[] v)throws IOException{
  int delta=seg.length-(j.z-j.a);
  byte[] out=new byte[j.end+delta+v.length];
  System.arraycopy(b,0,out,0,j.a);
  System.arraycopy(seg,0,out,j.a,seg.length);
  System.arraycopy(b,j.z,out,j.a+seg.length,j.end-j.z);
  System.arraycopy(v,0,out,j.end+delta,v.length);
  if(j.mpf>0&&delta!=0){
   int t=j.mpf+(j.mpf>j.a?delta:0);
   ByteBuffer bb=ByteBuffer.wrap(out).order(at(out,t,"II")?ByteOrder.LITTLE_ENDIAN:ByteOrder.BIG_ENDIAN);
   require(bb.getShort(t+2)==42);
   int d=t+bb.getInt(t+4),count=bb.getShort(d)&65535;boolean ok=false;
   for(int k=0;k<count;k++){
    int p=d+2+k*12;
    if((bb.getShort(p)&65535)!=0xb002)continue;
    require(bb.getInt(p+4)==32);
    int e=t+bb.getInt(p+8);
    bb.putInt(e+4,bb.getInt(e+4)+delta);
    if(j.mpf<j.a)bb.putInt(e+24,bb.getInt(e+24)+delta);
    require(at(out,t+bb.getInt(e+24),"\u00ff\u00d8"));ok=true;
   }
   require(ok);
  }
  return out;
 }
 static byte[] join(byte[] b,byte[] v,long us)throws IOException{
  J j=new J(b);boolean motion=v.length>0;
  if(motion)require(at(v,4,"ftyp")&&us>=0);
  String x=j.x.replaceAll("\\s+(?:G?Camera):(?:MotionPhoto(?:Version|PresentationTimestampUs)?|MicroVideo(?:Offset|Version|PresentationTimestampUs)?)=\"[^\"]*\"","");
  x=x.replaceAll("(?s)<rdf:li\\b(?:(?!</rdf:li>).)*?Item:Semantic=\"MotionPhoto\".*?</rdf:li>","");
  if(j.mpf>0)require(x.contains("Semantic=\"GainMap\""));
  if(!motion&&j.mpf<0)x=x.replaceAll("(?s)<Container:Directory>.*?</Container:Directory>","");
  if(motion){
   String attrs=" GCamera:MotionPhoto=\"1\" GCamera:MotionPhotoVersion=\"1\" GCamera:MotionPhotoPresentationTimestampUs=\""+us+"\"";
   for(String[] kv:new String[][]{{"GCamera","camera"},{"Container","container"},{"Item","container/item"}})
    if(!x.contains("xmlns:"+kv[0]+"="))attrs+=" xmlns:"+kv[0]+"=\"http://ns.google.com/photos/1.0/"+kv[1]+"/\"";
   int start=x.indexOf("<rdf:Description");require(start>=0);
   int pos=start+"<rdf:Description".length();
   x=x.substring(0,pos)+attrs+x.substring(pos);
   String video=item("video/mp4","MotionPhoto",v.length);
   if(x.contains("<Container:Directory>")){
    int p=x.indexOf("</rdf:Seq>",x.indexOf("<Container:Directory>"));require(p>=0);
    x=x.substring(0,p)+video+x.substring(p);
   }else{
    String dir="<Container:Directory><rdf:Seq>"+item("image/jpeg","Primary",0)+video+"</rdf:Seq></Container:Directory>";
    int p=x.indexOf(">",pos);require(p>0);
    if(x.charAt(p-1)=='/')x=x.substring(0,p-1)+">"+dir+"</rdf:Description>"+x.substring(p+1);
    else x=x.substring(0,p+1)+dir+x.substring(p+1);
   }
  }
  return splice(b,j,segment(x),v);
 }
}
