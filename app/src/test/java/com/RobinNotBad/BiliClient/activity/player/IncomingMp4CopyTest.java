package com.RobinNotBad.BiliClient.activity.player;

import org.junit.Test;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.Arrays;
import static org.junit.Assert.*;

public class IncomingMp4CopyTest {
    private static byte[] source() {
        return new byte[]{0, 0, 0, 16, 'f', 't', 'y', 'p', 'i', 's', 'o', 'm',
                0, 0, 0, 0, 1, 2, 3, 4};
    }

    @Test public void copiesOnlyTheGrantedSlice() throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        IncomingMp4Copy.copy(new ByteArrayInputStream(source()), out, 18, 20, () -> false);
        assertArrayEquals(Arrays.copyOf(source(), 18), out.toByteArray());
    }

    @Test public void rejectsOtherProtocolsAndOversizedHeaderBeforeWriting() {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] fake = "#EXTM3U\nhttps://example.invalid/".getBytes(java.nio.charset.StandardCharsets.US_ASCII);
        assertThrows(IOException.class, () -> IncomingMp4Copy.copy(
                new ByteArrayInputStream(fake), out, fake.length, 100, () -> false));
        byte[] invalid = source();
        invalid[3] = (byte) 255;
        assertThrows(IOException.class, () -> IncomingMp4Copy.copy(
                new ByteArrayInputStream(invalid), out, invalid.length, 100, () -> false));
        assertEquals(0, out.size());
    }

    @Test public void rejectsTooLargeCancelledAndTruncatedCopies() {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        assertThrows(IOException.class, () -> IncomingMp4Copy.copy(
                new ByteArrayInputStream(source()), out, 20, 19, () -> false));
        assertThrows(IOException.class, () -> IncomingMp4Copy.copy(
                new ByteArrayInputStream(source()), out, 20, 20, () -> true));
        assertEquals(0, out.size());
        assertThrows(IOException.class, () -> IncomingMp4Copy.copy(
                new ByteArrayInputStream(source()), out, 21, 30, () -> false));
    }
}
