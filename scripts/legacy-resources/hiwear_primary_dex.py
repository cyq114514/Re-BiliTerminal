"""Inspect actual Legacy androidTest APK class_defs (not string-pool matches).

On Dalvik API19 the separately started provider process must load the exact
fixture class without relying on the test runner's MultiDex installation.
No APK modification, real device or production permission is involved.
"""
import hashlib
import json
from pathlib import Path
import re
import struct
import sys
import zipfile
import zlib

PROVIDER=b"Lcom/RobinNotBad/BiliClient/hiwear/HiwearFixtureDocuments;"
FRAMEWORK_PROVIDER=b"Landroid/content/ContentProvider;"
LIMIT=64*1024*1024

def require(ok,message):
    if not ok:raise ValueError(message)

def class_defs(data):
    require(112<=len(data)<=LIMIT and data[:8]==b"dex\n035\0","invalid API19 DEX magic/size")
    def u32(off):
        require(0<=off<=len(data)-4,"DEX table range")
        return struct.unpack_from("<I",data,off)[0]
    require(u32(32)==len(data) and u32(36)==112 and u32(40)==0x12345678,
            "invalid DEX header/endian/size")
    require(data[12:32]==hashlib.sha1(data[32:]).digest() and
            u32(8)==zlib.adler32(data[12:])&0xffffffff,"DEX checksum/signature mismatch")
    ns,so,nt,to,nc,co=(u32(i) for i in (0x38,0x3c,0x40,0x44,0x60,0x64))
    for count,off,width in ((ns,so,4),(nt,to,4),(nc,co,32)):
        require(count<=len(data)//width and (count==0 or 112<=off<=len(data)-count*width),
                "DEX table outside file")
    def descriptor(index):
        require(0<=index<nt,"invalid type index")
        si=u32(to+4*index);require(si<ns,"invalid descriptor index")
        off=u32(so+4*si);require(112<=off<len(data),"invalid string data offset")
        for n in range(5):
            require(off<len(data),"short ULEB128")
            x=data[off];off+=1
            if x<128:break
        else:raise ValueError("invalid ULEB128")
        end=data.find(b"\0",off,min(len(data),off+4096))
        require(end>off,"invalid descriptor string")
        return data[off:end]
    seen=set();result=[]
    for i in range(nc):
        pos=co+i*32;idx=u32(pos)
        require(idx not in seen,"duplicate DEX class definition");seen.add(idx)
        name=descriptor(idx)
        if name==PROVIDER or name.startswith(PROVIDER[:-1]+b"$"):
            parent=u32(pos+8)
            require(parent!=0xffffffff,"fixture class lacks superclass")
            result.append((name,descriptor(parent)))
    return result

def apk_witness(path):
    path=Path(path)
    require(path.is_file() and path.stat().st_size<=LIMIT,"invalid bounded test APK")
    with zipfile.ZipFile(path) as apk:
        names=apk.namelist();require(len(names)==len(set(names)),"duplicate APK member")
        dex=[n for n in names if re.fullmatch(r"classes(?:[2-9]|[1-9][0-9]+)?\.dex",n)]
        require(0<len(dex)<=32 and "classes.dex" in dex,"missing primary or excessive DEX entries")
        hits=[]
        for n in dex:
            require(112<=apk.getinfo(n).file_size<=LIMIT,"oversized test DEX")
            for name,parent in class_defs(apk.read(n)):
                hits.append({"class":name.decode("ascii"),"dex":n,"superclass":parent.decode("ascii")})
    return {"schema":1,"apk_sha256":hashlib.sha256(path.read_bytes()).hexdigest(),
            "dex_count":len(dex),"fixture_defs":hits}

def verify(witness):
    primary=[v for v in witness["fixture_defs"] if v["class"]==PROVIDER.decode()]
    require(len(primary)==1,"fixture provider must have exactly one actual class_def")
    require(primary[0]["dex"]=="classes.dex" and primary[0]["superclass"]==FRAMEWORK_PROVIDER.decode(),
            "fixture provider requires actual primary DEX/framework superclass")
    require(len({v["class"] for v in witness["fixture_defs"]})==len(witness["fixture_defs"])
            and all(v["dex"]=="classes.dex" for v in witness["fixture_defs"]),
            "fixture nested dependencies must be unique and in primary DEX")

if __name__=="__main__":
    require(len(sys.argv)==2,"expected actual androidTest APK path")
    witness=apk_witness(sys.argv[1])
    print(json.dumps(witness,sort_keys=True),flush=True)
    verify(witness)
