package live;
import java.util.*;
final class Ring {
 static final class Packet {
  final long us; final int flags; final byte[] data; final boolean audio;
  Packet(long t,int f,byte[] b,boolean a){us=t;flags=f;data=b;audio=a;}
  boolean key(){return !audio&&(flags&1)!=0;}
 }
 static final class Clip {
  long start,end,pts;
  ArrayList<Packet> packets=new ArrayList<>();
 }
 final ArrayDeque<Packet> queue=new ArrayDeque<>();
 final int max;
 int bytes;
 long last=-1,sound=-1;
 Ring(int capacity){max=capacity;}
 synchronized boolean add(Packet p){
  if(p.us<0||p.us<=(p.audio?sound:last)||p.data.length>max||(p.flags&2)!=0)return false;
  if(p.audio)sound=p.us;else last=p.us;
  bytes+=p.data.length;queue.add(p);
  while(!queue.isEmpty()&&(bytes>max||last-queue.peek().us>14500000))bytes-=queue.remove().data.length;
  notifyAll();return true;
 }
 synchronized Clip cut(long shutter,long before,long after){
  if(before<0||after<0||before+after==0)throw new IllegalArgumentException();
  long target=shutter-before,start=-1,dist=Long.MAX_VALUE;
  for(Packet p:queue)if(p.key()&&p.us<=shutter+100000&&Math.abs(p.us-target)<dist){
   start=p.us;dist=Math.abs(p.us-target);
  }
  if(start<0)throw new IllegalStateException("No sync frame");
  Clip c=new Clip(); c.start=start;
  long best=Long.MAX_VALUE;int count=0;
  for(Packet p:queue)if(p.us>=start&&p.us<=shutter+after&&!p.audio){
   // HDR+ chụp sau khi bấm làm preview khựng: clip đứng hình thay vì bị bỏ.
   if(count>0&&p.us-c.end>4000000)throw new IllegalStateException("Preview gap");
   c.end=p.us;count++;
   if(Math.abs(p.us-shutter)<best){best=Math.abs(p.us-shutter);c.pts=p.us-start;}
  }
  if(count<2||best>1500000)throw new IllegalStateException("No video at shutter");
  for(Packet p:queue)if(p.us>=start&&p.us<=c.end)c.packets.add(p);
  c.packets.sort(Comparator.comparingLong(p->p.us));
  return c;
 }
}
