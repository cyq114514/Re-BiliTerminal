package com.RobinNotBad.BiliClient.service.dash;

import org.junit.Test;
import java.io.IOException;
import java.nio.ByteBuffer;
import static org.junit.Assert.*;

public class DashIndexTest {
    static byte[] sidx(int version,long firstOffset,long earliest,int parts) {
        int size=(version==1?40:32)+parts*12;
        ByteBuffer b=ByteBuffer.allocate(size);
        b.putInt(size).putInt(0x73696478).putInt(version<<24).putInt(7).putInt(48000);
        if (version==1) b.putLong(earliest).putLong(firstOffset);
        else b.putInt((int)earliest).putInt((int)firstOffset);
        b.putShort((short)0).putShort((short)parts);
        for (int i=0;i<parts;i++) b.putInt(200+i).putInt(48000+i).putInt(0x90000000);
        return b.array();
    }
    static void bad(byte[] buf,long start,long total) {
        try { DashIndex.parse(buf,start,total); fail("accepted invalid index"); } catch (IOException expected) {}
    }
    @Test public void exactAndExtendedRanges() {
        assertEquals(43,DashIndex.Range.parse("10-52").length());
        for (String value : new String[]{"", "0-", "4-3","-1-5", "4-7-9", "+1-3", " 1-3", "١-٣",
                "0-9223372036854775807","0-9999999999999999999"}) assertNull(DashIndex.Range.parse(value));
        assertNotNull(DashIndex.Hints.parse("0-127","128-1023"));
        assertNull(DashIndex.Hints.parse("0-128","128-1023"));
        assertNull(DashIndex.Hints.parse("0-127","128-999999999"));
        assertNull(DashIndex.Hints.parse("2-127","128-1023"));
    }
    @Test public void v0OffsetRelativeToEndOfBox() throws Exception {
        byte[] b=sidx(0,64,99,2);
        DashIndex.Sidx index=DashIndex.parse(b,120,10000);
        assertEquals(48000,index.timescale); assertEquals(99,index.earliest);
        assertEquals(120+b.length+64,index.segments.get(0).range.first);
        assertEquals(120+b.length+64+200,index.segments.get(1).range.first);
        assertEquals(48001,index.segments.get(1).duration);assertNull(index.inferred);
        try { index.segments.clear(); fail(); } catch(UnsupportedOperationException expected) {}
    }
    @Test public void v1OffsetBeyondFourGiB() throws Exception {
        long fourGiB=1L<<32;
        byte[] b=sidx(1,fourGiB,12345678900L,1);
        DashIndex.Sidx index=DashIndex.parse(b,1024,fourGiB*2);
        assertEquals(fourGiB+b.length+1024,index.segments.get(0).range.first);
        assertEquals(12345678900L,index.earliest);
    }
    @Test public void prefixCanInferInitWithoutGuessingFromMagicInPayload() throws Exception {
        byte[] s=sidx(0,0,0,1);
        ByteBuffer b=ByteBuffer.allocate(8+8+16+s.length);
        b.putInt(8).putInt(0x66747970).putInt(8).putInt(0x6d6f6f76);
        b.putInt(16).putInt(0x66726565).putInt(8).putInt(0x73696478).put(s);
        DashIndex.Sidx r=DashIndex.parse(b.array(),0,10000);
        assertEquals("0-15",r.inferred.init.toString());
        assertEquals(32,r.inferred.index.first);
        assertNull(DashIndex.parse(b.array(),256,10000).inferred);
    }
    @Test public void extendedSizeSidxSupported() throws Exception {
        byte[] s=sidx(0,32,1,1);
        ByteBuffer b=ByteBuffer.allocate(s.length+8);
        b.putInt(1).putInt(0x73696478).putLong(b.capacity()).put(s,8,s.length-8);
        assertEquals(32+b.capacity(),DashIndex.parse(b.array(),0,10000).segments.get(0).range.first);
    }
    @Test public void invalidVersionHierarchyDurationAndOverflows() {
        byte[] b=sidx(0,0,0,1);
        for (int[] field:new int[][]{{8,2<<24},{8,1},{16,0},{16,-1},{32,0x80000003},{32,0},{36,0},{28,0},{28,65535},{0,43},{0,46}}) {
            byte[] x=b.clone(); ByteBuffer.wrap(x).putInt(field[0],field[1]); bad(x,0,9999);
        }
        bad(sidx(1,Long.MAX_VALUE,0,1),20,Long.MAX_VALUE);
        bad(sidx(1,1,Long.MAX_VALUE,1),20,9999);
        bad(sidx(1,1,-1,1),20,9999);
        bad(b,0,b.length+199); bad(b,Long.MAX_VALUE-1,Long.MAX_VALUE);
        bad(b,0,-1); bad(sidx(0,0,0,DashIndex.MAX_PARTS+1),0,999999999);
    }
    @Test public void everyTruncationFailsClosed() {
        for(int version:new int[]{0,1}) {
            byte[] b=sidx(version,4,0,3);
            for(int n=0;n<b.length;n++) bad(java.util.Arrays.copyOf(b,n),0,10000);
        }
    }
    @Test public void manifestNeverInterpolatesRemoteUrls() throws Exception {
        byte[] b=sidx(0,64,0,2); DashIndex.Sidx idx=DashIndex.parse(b,120,10000);
        DashIndex.Hints h=DashIndex.Hints.parse("0-119",idx.box.toString());
        DashManifest.Track v=new DashManifest.Track(true,"v.mp4",500000,"avc1.42c01e",h,idx),
                a=new DashManifest.Track(false,"a.m4a",96000,"mp4a.40.2",h,idx);
        String canonical=DashManifest.build(12050,v,a,false);
        assertTrue(canonical.contains("PT12.050S")); assertTrue(canonical.contains("indexRange=\"120-175\""));
        String list=DashManifest.build(12050,v,a,true);
        assertTrue(list.contains("v.mp4/s1.m4s")); assertTrue(list.contains("a.m4a/init.mp4"));
        assertTrue(list.contains("<SegmentTimeline>")); assertFalse(list.contains("mediaRange"));
        for(String path:new String[]{"https://bad.example/token","/x.mp4","../v.mp4","g/u.mp4?secret=1","v.mp4#x"}) {
            try { DashManifest.build(2000,new DashManifest.Track(true,path,200,"",h,idx),a,true);fail(); } catch(IOException expected) {}
        }
        try { DashManifest.build(2000,new DashManifest.Track(true,"v.mp4",200,"",h,null),a,true);fail(); } catch(IOException expected) {}
    }
}
