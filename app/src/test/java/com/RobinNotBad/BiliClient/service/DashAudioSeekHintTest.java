package com.RobinNotBad.BiliClient.service;

import static org.junit.Assert.*;

import java.nio.ByteBuffer;
import java.util.Arrays;
import org.junit.Test;

public class DashAudioSeekHintTest {
    private static byte[] prefix(int version, boolean extended, long origin) {
        int size = 32 + 3 * 12 + version * 8 + (extended ? 8 : 0);
        ByteBuffer b = ByteBuffer.allocate(40 + size);
        b.putInt(16).putInt(0x66747970).putLong(0);
        b.putInt(16).putInt(0x6d6f6f76).putLong(0);
        b.putInt(8).putInt(0x66726565);
        b.putInt(extended ? 1 : size).putInt(0x73696478);
        if (extended) b.putLong(size);
        b.putInt(version << 24).putInt(1).putInt(48000);
        if (version == 1) b.putLong(origin).putLong(5);
        else b.putInt((int) origin).putInt(5);
        b.putShort((short) 0).putShort((short) 3);
        b.putInt(1000).putInt(48000 * 60).putInt(0);
        b.putInt(2000).putInt(48000 * 10).putInt(0x90000000);
        b.putInt(3000).putInt(48000 * 30).putInt(0x10000000);
        return b.array();
    }

    private static DashAudioSeekHint parse(byte[] bytes) {
        DashAudioSeekHint hint = new DashAudioSeekHint();
        hint.feed(bytes, bytes.length);
        return hint;
    }

    @Test public void zeroAndNonzeroOriginsSelectDifferentFragmentsNearBoundary() {
        for (int version = 0; version <= 1; version++) {
            for (boolean extended : new boolean[]{false, true}) {
                byte[] original = prefix(version, extended, 0);
                byte[] shifted = prefix(version, extended, 1024);
                long first = original.length + 5;
                long total = first + 6000;
                assertEquals(first + 1000, parse(original).offset(60010, 100000, total));
                assertEquals(first, parse(shifted).offset(60010, 100000, total));
                assertEquals(first + 1000, parse(shifted).offset(60022, 100000, total));
                assertEquals(first + 3000, parse(shifted).offset(70123, 100000, total));
                assertEquals(-1, parse(shifted).offset(1, 100000, total));
            }
        }
    }

    @Test public void packetBoundariesAndReusedForwardingBufferDoNotChangeOffset() {
        byte[] bytes = prefix(1, true, 1024);
        long total = bytes.length + 6005;
        for (int chunk = 1; chunk <= bytes.length; chunk++) {
            DashAudioSeekHint hint = new DashAudioSeekHint();
            byte[] buffer = new byte[chunk];
            for (int i = 0; i < bytes.length; i += chunk) {
                assertEquals(-1, hint.offset(65000, 100000, total));
                int n = Math.min(chunk, bytes.length - i);
                System.arraycopy(bytes, i, buffer, 0, n);
                hint.feed(buffer, n);
                Arrays.fill(buffer, (byte) 0);
            }
            hint.feed(new byte[4096], 4096);
            assertEquals(bytes.length + 1005L, hint.offset(65000, 100000, total));
        }
    }

    @Test public void rejectsTruncationHierarchyImpossibleLengthsAndOverflow() {
        byte[] bytes = prefix(1, false, 0);
        long total = bytes.length + 6005;
        for (int n = 0; n < bytes.length; n++) {
            assertEquals(-1, parse(Arrays.copyOf(bytes, n)).offset(65000, 100000, total));
        }
        int[] where = {0, 4, 16, 20, 32, 36, 40, 44, 48, 52, 56, 60, 68, 76, 80, 84, 104};
        int[] bad = {0, 0, 7, 0, 200000, 0x6d646174, 32769, 0, 2 << 24, 0, 0, -1, -1,
                4, 0x80000001, 0, 65535};
        for (int i = 0; i < where.length; i++) {
            byte[] wrong = bytes.clone();
            ByteBuffer.wrap(wrong).putInt(where[i], bad[i]);
            assertEquals("malformed field " + where[i], -1, parse(wrong).offset(65000, 100000, total));
        }
        byte[] over = bytes.clone();
        ByteBuffer.wrap(over).putLong(60, Long.MAX_VALUE - 2);
        assertEquals(-1, parse(over).offset(65000, 100000, total));
        assertEquals(-1, parse(bytes).offset(65000, 100000, total - 1));
        assertEquals(-1, parse(bytes).offset(65000, 100000, total + 200000));
        assertEquals(-1, parse(bytes).offset(65000, 200000, total));
        assertEquals(-1, parse(bytes).offset(Long.MAX_VALUE - 1, Long.MAX_VALUE, total));
    }

    @Test public void noSearchingInsideContentOrSplicingLaterResponses() {
        byte[] bytes = prefix(0, false, 0);
        byte[] fake = ByteBuffer.allocate(bytes.length + 8).putInt(bytes.length + 8)
                .putInt(0x6d646174).put(bytes).array();
        DashAudioSeekHint hint = parse(fake);
        hint.feed(bytes, bytes.length);
        assertEquals(-1, hint.offset(65000, 100000, bytes.length + 6005));
        DashAudioSeekHint invalid = new DashAudioSeekHint();
        invalid.feed(bytes, bytes.length + 1);
        invalid.feed(bytes, bytes.length);
        assertEquals(-1, invalid.offset(65000, 100000, bytes.length + 6005));
    }
}
