package com.RobinNotBad.BiliClient.util;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.zip.Deflater;
import java.util.zip.DeflaterOutputStream;
import java.util.zip.GZIPOutputStream;

import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@Config(manifest = Config.NONE, sdk = 33)
public class LegacyDanmakuXmlTest {
    private static final byte[] XML = "<?xml version=\"1.0\"?><i><d p=\"1\">测试</d></i>"
            .getBytes(StandardCharsets.UTF_8);
    @Rule public TemporaryFolder directory = new TemporaryFolder();

    @Test public void knownFormatsReplacePreviouslySavedFile() throws IOException {
        ByteArrayOutputStream gzip = new ByteArrayOutputStream();
        try (GZIPOutputStream stream = new GZIPOutputStream(gzip)) {
            stream.write(XML);
        }
        File target = directory.newFile("danmaku.xml");
        for (byte[] bytes : new byte[][] {XML, gzip.toByteArray(), compressed(XML, true), compressed(XML, false)}) {
            Files.write(target.toPath(), new byte[] {1, 2});
            assertTrue(LegacyDanmakuXml.write(new ByteArrayInputStream(bytes), bytes.length, target, () -> true));
            assertArrayEquals(XML, Files.readAllBytes(target.toPath()));
            assertNoTemporaryFiles();
        }
    }

    @Test public void declaredAndUnknownWireSizeLimitsPreservePreviousResult() throws IOException {
        File target = directory.newFile("danmaku.xml");
        Files.write(target.toPath(), XML);
        byte[] raw = compressed(XML, true);
        assertThrows(IOException.class, () -> LegacyDanmakuXml.write(new ByteArrayInputStream(raw),
                raw.length, target, () -> true, raw.length - 1, XML.length));
        assertThrows(IOException.class, () -> LegacyDanmakuXml.write(new ByteArrayInputStream(raw),
                -1, target, () -> true, raw.length - 1, XML.length));
        assertArrayEquals(XML, Files.readAllBytes(target.toPath()));
        assertNoTemporaryFiles();
    }

    @Test public void decodedSizeLimitAndTruncationNeverPublishPartialXml() throws IOException {
        File target = directory.newFile("danmaku.xml");
        Files.write(target.toPath(), XML);
        byte[] raw = compressed(XML, true);
        assertThrows(IOException.class, () -> LegacyDanmakuXml.write(new ByteArrayInputStream(raw),
                raw.length, target, () -> true, raw.length, XML.length - 1));
        byte[] truncated = Arrays.copyOf(raw, raw.length - 3);
        assertThrows(IOException.class, () -> LegacyDanmakuXml.write(new ByteArrayInputStream(truncated),
                -1, target, () -> true, raw.length, XML.length));
        assertArrayEquals(XML, Files.readAllBytes(target.toPath()));
        assertNoTemporaryFiles();
    }

    @Test public void wrongRootAndStalePlaybackDoNotPublish() throws IOException {
        File target = directory.newFile("danmaku.xml");
        Files.write(target.toPath(), XML);
        byte[] wrong = "<html>service unavailable</html>".getBytes(StandardCharsets.UTF_8);
        assertThrows(IOException.class, () -> LegacyDanmakuXml.write(new ByteArrayInputStream(wrong),
                -1, target, () -> true));
        AtomicInteger checks = new AtomicInteger();
        assertFalse(LegacyDanmakuXml.write(new ByteArrayInputStream(XML), -1, target,
                () -> checks.incrementAndGet() < 4));
        assertArrayEquals(XML, Files.readAllBytes(target.toPath()));
        assertNoTemporaryFiles();
    }

    private void assertNoTemporaryFiles() {
        assertArrayEquals(new String[] {"danmaku.xml"}, directory.getRoot().list());
    }

    private static byte[] compressed(byte[] bytes, boolean raw) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        Deflater deflater = new Deflater(Deflater.DEFAULT_COMPRESSION, raw);
        try (DeflaterOutputStream stream = new DeflaterOutputStream(out, deflater)) {
            stream.write(bytes);
        } finally {
            deflater.end();
        }
        return out.toByteArray();
    }
}
