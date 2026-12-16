package com.RobinNotBad.BiliClient.service;

import static org.junit.Assert.*;

import java.nio.ByteBuffer;
import java.util.Arrays;
import org.junit.Test;

public class DashSegmentIndexTest {
    private static byte[] prefix(boolean v1) {
        int sz = v1 ? 64 : 56;
        ByteBuffer b = ByteBuffer.allocate(32 + sz);
        b.putInt(16).putInt(0x66747970).putLong(0);
        b.putInt(16).putInt(0x6d6f6f76).putLong(0);
        b.putInt(sz).putInt(0x73696478).putInt(v1 ? 0x01000000 : 0).putInt(1).putInt(1000);
        if (v1) b.putLong(0).putLong(5);
        else b.putInt(0).putInt(5);
        b.putShort((short) 0).putShort((short) 2);
        b.putInt(100).putInt(800).putInt(0x90000000);
        b.putInt(200).putInt(1200).putInt(0x90000000);
        return b.array();
    }

    @Test public void parsesFlatV0AndV1AndMapsNonUniformTime() {
        DashSegmentIndex idx = DashSegmentIndex.parsePrefix(prefix(false), 393);
        assertNotNull(idx);
        assertEquals("bytes=93-192", idx.rangeFor(799));
        assertEquals("bytes=193-392", idx.rangeFor(800));
        assertEquals("bytes=193-392", idx.rangeFor(1999));
        assertNull(idx.rangeFor(2000));
        DashSegmentIndex v1 = DashSegmentIndex.parsePrefix(prefix(true), 401);
        assertNotNull(v1);
        assertEquals("bytes=101-200", v1.rangeFor(0));
        assertEquals("bytes=201-400", v1.rangeFor(800));
    }

    @Test public void rejectsTruncationHierarchyBadSapOffsetsAndTimelineOrigin() {
        byte[] raw = prefix(false);
        assertNull(DashSegmentIndex.parsePrefix(Arrays.copyOf(raw, raw.length - 1), 393));
        assertNull(DashSegmentIndex.parsePrefix(raw, 392));
        int[] offsets = {4, 20, 40, 48, 52, 56, 64, 68, 72};
        int[] bad = {0x6d6f6f66, 0x6d646174, 0x02000000, 0, 1, -1, 0x80000064, 0, 0x90000001};
        for (int i = 0; i < offsets.length; i++) {
            byte[] bytes = raw.clone();
            ByteBuffer.wrap(bytes).putInt(offsets[i], bad[i]);
            assertNull("mutated byte offset " + offsets[i], DashSegmentIndex.parsePrefix(bytes, 393));
        }
    }

    @Test public void aacLcMayOmitSapWhileVideoStillRequiresIt() {
        byte[] index = Arrays.copyOfRange(prefix(false), 32, 88);
        ByteBuffer.wrap(index).putInt(40, 0).putInt(52, 0);
        DashSegmentIndex.Failure[] why = {null};
        assertNull(DashSegmentIndex.parseIndexRange(index, 32, 31, 393, false, f -> why[0] = f));
        assertEquals(DashSegmentIndex.Failure.BAD_SAP, why[0]);
        DashSegmentIndex parsed = DashSegmentIndex.parseIndexRange(index, 32, 31, 393, true, f -> fail(f.name()));
        assertNotNull(parsed);
        assertEquals("bytes=193-392", parsed.rangeFor(800));
        ByteBuffer.wrap(index).putInt(52, 0x90000001);
        assertNull(DashSegmentIndex.parseIndexRange(index, 32, 31, 393, true, f -> why[0] = f));
        assertEquals(DashSegmentIndex.Failure.BAD_SAP, why[0]);
        ByteBuffer.wrap(index).putInt(52, 0).putInt(20, 1024);
        assertNull(DashSegmentIndex.parseIndexRange(index, 32, 31, 393, true, f -> why[0] = f));
        assertEquals(DashSegmentIndex.Failure.TIMELINE_ORIGIN, why[0]);
    }

    @Test public void onlyCompleteTopLevelPaddingIsAllowedAndOffsetsAreBoxRelative() {
        byte[] index = Arrays.copyOfRange(prefix(false), 32, 88);
        byte[] range = ByteBuffer.allocate(72).putInt(8).putInt(0x73747970)
                .put(index).putInt(8).putInt(0x66726565).array();
        ByteBuffer.wrap(range).putInt(8 + 24, 8); // first_offset skips the trailing free box
        DashSegmentIndex parsed = DashSegmentIndex.parseIndexRange(range, 32, 31, 408, false, f -> fail(f.name()));
        assertNotNull(parsed);
        assertEquals("bytes=104-203", parsed.rangeFor(0));
        assertNull(DashSegmentIndex.parseIndexRange(Arrays.copyOf(range, 71), 32, 31, 408, false, f -> {}));
        assertNull(DashSegmentIndex.parseIndexRange(ByteBuffer.allocate(112).put(index).put(index).array(),
                32, 31, 512, false, f -> {}));
    }

    @Test public void onlyBuildsWhenBothTracksAreUsableAndEmitsBoundedRanges() {
        DashSegmentIndex idx = DashSegmentIndex.parsePrefix(prefix(false), 393);
        assertNotNull(idx);
        assertNull(DashSegmentIndex.build("http://127.0.0.1:9/x/", 2000, 1500, idx, null, 1, 1));
        assertNull(DashSegmentIndex.build("http://127.0.0.1:9/x/", 9000, 1500, idx, idx, 1, 1));
        String xml = DashSegmentIndex.build("http://127.0.0.1:9/x/", 2000, 1500, idx, idx, 1800000, 120000);
        assertNotNull(xml);
        assertTrue(xml.contains("<SegmentList startNumber='0' timescale='1000'><SegmentTimeline>"));
        assertTrue(xml.contains("<S t='800' d='1200'/>"));
        assertTrue(xml.contains("<Initialization range='0-31'/>"));
        assertTrue(xml.contains("<SegmentURL mediaRange='193-392'/>"));
        assertTrue(xml.contains("<BaseURL>http://127.0.0.1:9/x/audio.m4a</BaseURL>"));
    }
}
