package live;
import java.nio.file.*;
import java.util.*;
public class Test {
 public static void main(String[] args) throws Exception {
   Ring r=new Ring(2048);
   for(int i=0;i<151;i++)r.add(new Ring.Packet(i*40000L,i%12==0?1:0,new byte[8],false));
   Ring.Clip c=r.cut(3000000,1500000,1500000);
   assert c.start==1440000 && c.pts==1560000;
   assert (c.packets.get(0).flags&1)!=0;
   assert r.cut(3000000,0,2000000).start<=3000000;
   assert r.cut(3000000,1000000,2000000).end==5000000;
   assert !r.add(new Ring.Packet(1,0,new byte[4],false));
   r.add(new Ring.Packet(6040000,0,new byte[2000],false));
   assert r.bytes<=2048;
   try {r.cut(3000000,0,0); throw new AssertionError();} catch(IllegalArgumentException ok){}
   Ring empty=new Ring(64);
   empty.add(new Ring.Packet(1000,0,new byte[1],false));
   try {empty.cut(1000,500,500); throw new AssertionError();} catch(IllegalStateException ok){}
   byte[] b=Files.readAllBytes(Paths.get("still.jpg")),v=Files.readAllBytes(Paths.get("clip.mp4"));
   byte[] out=Photo.join(b,v,1500000);
   assert Arrays.equals(b,Photo.original(out));
   assert Arrays.equals(v,Arrays.copyOfRange(out,out.length-v.length,out.length));
   Files.write(Paths.get("test.MP.jpg"),out);
   try {Photo.join(new byte[8],v,0); throw new AssertionError();}catch(java.io.IOException ok){}
   Photo.testGain(b,v);
   System.out.println("Ring, PTS, GOP, JPEG, XMP, MPF OK");
 }
}
