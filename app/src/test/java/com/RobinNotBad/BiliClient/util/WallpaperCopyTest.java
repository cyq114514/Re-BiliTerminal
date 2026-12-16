package com.RobinNotBad.BiliClient.util;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.fail;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;

import org.junit.Test;

public class WallpaperCopyTest {
    @Test public void copyAtCapPreservesExactBytes() throws IOException {
        byte[] data = {1, 2, 3, -3};
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        WallpaperCopy.copy(new ByteArrayInputStream(data), out, 4);
        assertArrayEquals(data, out.toByteArray());
    }

    @Test public void oversizedInputCannotPublishOrWriteExcess() throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try {
            WallpaperCopy.copy(new ByteArrayInputStream(new byte[]{1, 2, 3, 4}), out, 3);
            fail("oversized stream was accepted");
        } catch (IOException expected) {
            assertEquals(3, out.size());
        }
    }
}
