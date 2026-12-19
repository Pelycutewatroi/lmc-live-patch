"""Đọc XMP APP1, đối chiếu MP4 thực và kiểm tra timestamp."""
import argparse,hashlib,json,struct,subprocess,xml.etree.ElementTree as ET
from pathlib import Path
def xmp(b):
    assert b[:2]==b'\xff\xd8'
    pos=2
    while pos+4<len(b) and b[pos]==255 and b[pos+1] not in (218,217):
        size=int.from_bytes(b[pos+2:pos+4],'big')
        assert size>=2 and pos+2+size<=len(b)
        item=b[pos+4:pos+size+2]
        if b[pos+1]==225 and item.startswith(b'http://ns.adobe.com/xap/1.0/\0'):
            yield ET.fromstring(item.split(b'\0',1)[1].rstrip(b'\0'))
        pos+=size+2
def boxes(b):
    i=0
    while i<len(b):
        n,tag=struct.unpack_from('>I4s',b,i)
        h=8
        if n==1:
            n=struct.unpack_from('>Q',b,i+8)[0]
            h=16
        if n==0: n=len(b)-i
        assert h<=n<=len(b)-i
        yield tag.decode('latin1'), b[i+h:i+n]
        i+=n
def check(path,ffprobe,expected=None):
    b=Path(path).read_bytes()
    attrs=[{k.split('}')[-1]:v for k,v in e.attrib.items()} for x in xmp(b) for e in x.iter()]
    c=next(d for d in attrs if d.get('MotionPhoto')=='1')
    assert c['MotionPhotoVersion']=='1'
    ts=int(c['MotionPhotoPresentationTimestampUs'])
    video=next(d for d in attrs if d.get('Semantic')=='MotionPhoto')
    n=int(video['Length'])
    assert video['Mime']=='video/mp4' and 0<n<len(b)
    data=b[-n:]
    if expected: assert Path(expected).read_bytes()==data
    atoms=dict(boxes(data))
    assert {'ftyp','moov','mdat'}<=atoms.keys()
    tracks=[dict(boxes(dict(boxes(t))['mdia']))['hdlr'][8:12].decode() for k,t in boxes(atoms['moov']) if k=='trak']
    print('offset',len(b)-n,'bytes',n,'timestampUs',ts,'tracks',tracks,'sha256',hashlib.sha256(data).hexdigest())
    import tempfile
    with tempfile.TemporaryDirectory() as tmp:
        name=Path(tmp)/'video.mp4'
        name.write_bytes(data)
        result=json.loads(subprocess.check_output([ffprobe,'-v','error','-count_frames','-show_entries','stream=duration,codec_name,codec_type,nb_read_frames,width,height','-of','json',name]))
        print(result)
        assert 'vide' in tracks,'MP4 thiếu track video'
        v=next(s for s in result['streams'] if s['codec_type']=='video')
        assert int(v['nb_read_frames'])>=2 and 0<=ts<=float(v['duration'])*1e6
        frames=json.loads(subprocess.check_output([ffprobe,'-v','error','-select_streams','v:0','-show_entries','frame=key_frame,best_effort_timestamp_time','-of','json',name]))['frames']
        assert frames[0]['key_frame']==1
        pts=[round(float(f['best_effort_timestamp_time'])*1e6) for f in frames]
        assert all(i<j for i,j in zip(pts,pts[1:]))
        print('nearest_us',min(abs(t-ts) for t in pts),'pre_s',ts/1e6,'post_s',float(v['duration'])-ts/1e6)
if __name__=='__main__':
    p=argparse.ArgumentParser()
    p.add_argument('image')
    p.add_argument('--ffprobe',default='ffprobe')
    p.add_argument('--expected')
    a=p.parse_args()
    check(a.image,a.ffprobe,a.expected)
