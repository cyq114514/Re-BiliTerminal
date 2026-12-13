package com.RobinNotBad.BiliClient.ui.theme;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.fail;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;

import org.junit.Test;

public class FontImportTest {
    @Test public void acceptedHeadersPreserveEveryByte() throws IOException {
        byte[][] fonts = {
                {0, 1, 0, 0, 5, 6}, {'O', 'T', 'T', 'O', 1, -1},
                {'t', 't', 'c', 'f', -7, 8}, {'t', 'r', 'u', 'e', -43, 32}
        };
        for (byte[] data : fonts) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            FontImport.copy(new ByteArrayInputStream(data), out, data.length);
            assertArrayEquals(data, out.toByteArray());
        }
    }

    @Test public void rejectsInvalidOrShortHeadersBeforeWriting() throws IOException {
        for (byte[] data : new byte[][]{{1, 2, 3}, {'W', 'O', 'F', '2', 4}}) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            try {
                FontImport.copy(new ByteArrayInputStream(data), out, 100);
                fail("invalid header was accepted");
            } catch (IOException expected) {
                assertEquals(0, out.size());
            }
        }
    }

    @Test public void overLimitNeverWritesExcessBytes() throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try {
            FontImport.copy(new ByteArrayInputStream(new byte[]{0, 1, 0, 0, 5, 6}), out, 5);
            fail("oversized font was accepted");
        } catch (IOException expected) {
            assertEquals(5, out.size());
        }
    }
}
