"""Giữ nguyên resource IDs và thư viện. Chỉ cập nhật chuỗi định danh trong binary manifest."""
from pathlib import Path
import struct,zipfile,hashlib,re
old='com.google.android.GoogleCameraEngR18F1'
new='com.google.android.GoogleCameraLive18'
special='com.google.android.apps.camera.specialtypes.SpecialTypesProvider'
def manifest(data):
    assert data[:4]==b'\x03\0\x08\0'
    typ,h,size,count,styles,flags,start,st=struct.unpack_from('<HH6I',data,8)
    assert typ==1 and not styles and not st and h==28
    buf=bytearray(data[:8+start])
    utf8=flags&256
    for i in range(count):
        pos=8+h+4*i
        offset=8+start+struct.unpack_from('<I',data,pos)[0]
        if utf8:
            assert data[offset]<128 and data[offset+1]<128
            end=offset+2+data[offset+1]
            s=data[offset+2:end].decode()
        else:
            length=struct.unpack_from('<H',data,offset)[0]
            assert length<32768
            s=data[offset+2:offset+2+2*length].decode('utf-16le')
        if s==old or s.startswith(old+'.'): s=new+s[len(old):]
        if s==special+'ENGR18F1': s=special+'LIVE18'
        if s=='LMC8.4': s='LMC 8.4 Live'
        struct.pack_into('<I',buf,pos,len(buf)-8-start)
        u=s.encode('utf-16le')
        buf.extend(bytes([len(u)//2,len(s.encode())])+s.encode()+b'\0' if utf8 else struct.pack('<H',len(u)//2)+u+b'\0\0')
    buf.extend(b'\0'*(-len(buf)%4))
    struct.pack_into('<I',buf,12,len(buf)-8)
    buf.extend(data[8+size:])
    struct.pack_into('<I',buf,4,len(buf))
    if any(v.encode(enc) in data for v in ('AndroidManifest.xml', 'versionCode') for enc in ('utf-8','utf-16le')):
        # Change the typed versionCode on the manifest element, retaining its resource ID.
        pos=8+struct.unpack_from('<I',buf,12)[0]
        resource_ids=[]
        while pos<len(buf):
            kind,header,length=struct.unpack_from('<HHI',buf,pos)
            assert length>=8 and pos+length<=len(buf)
            if kind==0x0180:
                resource_ids=list(struct.unpack_from('<'+'I'*((length-header)//4),buf,pos+header))
            if kind==0x0102:
                attr_start,attr_size,attr_count=struct.unpack_from('<HHH',buf,pos+24)
                for j in range(attr_count):
                    a=pos+16+attr_start+j*attr_size
                    idx=struct.unpack_from('<I',buf,a+4)[0]
                    if idx<len(resource_ids) and resource_ids[idx]==0x0101021b:
                        assert struct.unpack_from('<I',buf,a+16)[0]==64764891
                        struct.pack_into('<I',buf,a+16,64764894)
                        return buf
            pos+=length
        raise ValueError('versionCode missing')
    return buf
with zipfile.ZipFile('base.apk') as src, zipfile.ZipFile('unsigned.apk','w') as dst:
    for z in src.infolist():
        name=z.filename
        if re.fullmatch(r'META-INF/[^/]+\.(RSA|DSA|EC|SF|MF)',name,re.I): continue
        b=src.read(z)
        if name=="AndroidManifest.xml" or (name.endswith(".xml") and (old.encode("utf-16le") in b or old.encode() in b)):
            b=manifest(b)
        elif name=='resources.arsc':
            # Tên package nằm trong trường UTF-16 cố định của ResTable_package.
            k=12
            while k<len(b):
                tag,hs,n=struct.unpack_from('<HHI',b,k)
                assert n>=8
                if tag==512 and b[k+12:k+268].decode('utf-16le').rstrip('\0')==old:
                    b=b[:k+12]+new.encode('utf-16le').ljust(256,b'\0')+b[k+268:]
                k+=n
            assert old.encode('utf-16le') not in b
        elif name.startswith('lib/') or name.endswith('.dex') or name=='resources.arsc':
            if any(o.encode(enc) in b for o in (old,special+'ENGR18F1') for enc in ('utf8','utf-16le')):
                print('Check package reference',name)
        patch=Path('replace')/name
        if patch.is_file() and re.fullmatch(r'classes\d*\.dex',name): b=patch.read_bytes()
        dst.writestr(z,b)
    if Path('extra/classes.dex').exists():
        dst.write('extra/classes.dex','classes5.dex')
