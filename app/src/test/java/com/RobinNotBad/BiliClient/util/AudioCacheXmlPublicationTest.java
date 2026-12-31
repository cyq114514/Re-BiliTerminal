package com.RobinNotBad.BiliClient.util;

import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@Config(manifest = Config.NONE, sdk = 33)
public class AudioCacheXmlPublicationTest {
    private static final byte[] XML = "<?xml version=\"1.0\"?><i><d p=\"1\">测试</d></i>"
            .getBytes(StandardCharsets.UTF_8);
    @Rule public TemporaryFolder tmp = new TemporaryFolder();
    private File audio, ordinary;
    private AudioCacheWriteBoundary boundary;

    @Before public void setup() throws IOException {
        File appData = tmp.newFolder("data");
        audio = new File(appData, "cache/audio_cache_v2");
        assertTrue(audio.mkdirs());
        ordinary = tmp.newFolder("ordinary");
        boundary = new AudioCacheWriteBoundary(appData);
    }

    private boolean guarded(ByteArrayInputStream input, File target, LegacyDanmakuXml.Current current)
            throws IOException {
        return LegacyDanmakuXml.writeOutsideAudioCache(input, XML.length, target, current, boundary);
    }

    @Test public void optionalXmlUsesSameProtectedNamespaceWithoutCreatingAnyFile() throws IOException {
        File oldTarget = new File(audio, "19283.xml");
        assertTrue(LegacyDanmakuXml.write(new ByteArrayInputStream(XML), -1, oldTarget, () -> true));
        assertArrayEquals(XML, Files.readAllBytes(oldTarget.toPath()));
        Files.write(oldTarget.toPath(), new byte[]{7, 8, 9});
        assertFalse(guarded(new ByteArrayInputStream(XML), oldTarget, () -> true));
        assertArrayEquals(new byte[]{7, 8, 9}, Files.readAllBytes(oldTarget.toPath()));
        File newTarget = new File(audio, "new.xml");
        assertFalse(guarded(new ByteArrayInputStream(XML), newTarget, () -> true));
        assertFalse(newTarget.exists());
        assertArrayEquals(new String[]{"19283.xml"}, audio.list());
    }

    @Test public void optionalXmlStillPublishesValidatedOrdinaryFile() throws IOException {
        File target = new File(ordinary, "danmaku.xml");
        assertTrue(guarded(new ByteArrayInputStream(XML), target, () -> true));
        assertArrayEquals(XML, Files.readAllBytes(target.toPath()));
        assertArrayEquals(new String[]{"danmaku.xml"}, ordinary.list());
    }

    @Test public void parentSwapAfterStageCreationButBeforeResponseHeaderNeverWritesProtectedStage() throws Exception {
        File target = new File(ordinary, "danmaku.xml");
        File protectedTarget = new File(audio, target.getName());
        Files.write(protectedTarget.toPath(), new byte[]{1, 2});
        File oldParent = new File(tmp.getRoot(), "previous");
        AtomicBoolean swapped = new AtomicBoolean();
        File[] protectedStage = new File[1];
        ByteArrayInputStream response = new ByteArrayInputStream(XML) {
            @Override public synchronized int read(byte[] bytes, int offset, int count) {
                if (swapped.compareAndSet(false, true)) {
                    try {
                        File[] stages = ordinary.listFiles();
                        assertNotNull(stages);
                        assertEquals(1, stages.length);
                        String stage = stages[0].getName();
                        Files.move(ordinary.toPath(), oldParent.toPath());
                        Files.createSymbolicLink(ordinary.toPath(), audio.toPath());
                        protectedStage[0] = new File(audio, stage);
                        Files.write(protectedStage[0].toPath(), new byte[]{3, 4});
                    } catch (IOException e) { throw new AssertionError(e); }
                }
                return super.read(bytes, offset, count);
            }
        };
        assertFalse(guarded(response, target, () -> true));
        assertTrue(swapped.get());
        assertArrayEquals(new byte[]{1, 2}, Files.readAllBytes(protectedTarget.toPath()));
        assertArrayEquals(new byte[]{3, 4}, Files.readAllBytes(protectedStage[0].toPath()));
        assertEquals(1, oldParent.list().length);
    }

    @Test public void priorXmlPublisherOverwritesProtectedStageAndTargetInControlledSwap() throws Exception {
        File target = new File(ordinary, "danmaku.xml");
        File protectedTarget = new File(audio, target.getName());
        Files.write(protectedTarget.toPath(), new byte[]{1, 2});
        File oldParent = new File(tmp.getRoot(), "previous");
        AtomicBoolean swapped = new AtomicBoolean();
        ByteArrayInputStream response = new ByteArrayInputStream(XML) {
            @Override public synchronized int read(byte[] bytes, int offset, int count) {
                if (swapped.compareAndSet(false, true)) {
                    try {
                        File[] stages = ordinary.listFiles();
                        assertNotNull(stages);
                        assertEquals(1, stages.length);
                        String stage = stages[0].getName();
                        Files.move(ordinary.toPath(), oldParent.toPath());
                        Files.createSymbolicLink(ordinary.toPath(), audio.toPath());
                        Files.write(new File(audio, stage).toPath(), new byte[]{3, 4});
                    } catch (IOException e) { throw new AssertionError(e); }
                }
                return super.read(bytes, offset, count);
            }
        };
        assertTrue(LegacyDanmakuXml.write(response, XML.length, target, () -> true));
        assertTrue(swapped.get());
        assertArrayEquals(XML, Files.readAllBytes(protectedTarget.toPath()));
        assertEquals(1, oldParent.list().length);
    }

    @Test public void capturedXmlTargetIsRecheckedAfterResponseWait() throws IOException {
        File alias = new File(tmp.getRoot(), "alias");
        Files.createSymbolicLink(alias.toPath(), ordinary.toPath());
        File target = new File(alias, "danmaku.xml");
        AudioCacheWriteBoundary.BoundFile bound = boundary.bind(target);
        assertNotNull(bound);
        Files.delete(alias.toPath());
        Files.createSymbolicLink(alias.toPath(), audio.toPath());
        assertFalse(LegacyDanmakuXml.writeOutsideAudioCache(new ByteArrayInputStream(XML),
                XML.length, bound, () -> true));
        assertEquals(0, ordinary.list().length);
        assertEquals(0, audio.list().length);
    }

    @Test public void finalCancellationAfterOriginalCommitSamplePreservesOldXml() throws IOException {
        File target = new File(ordinary, "danmaku.xml");
        AtomicInteger originalSamples = new AtomicInteger();
        assertTrue(LegacyDanmakuXml.write(new ByteArrayInputStream(XML), XML.length, target,
                () -> { originalSamples.incrementAndGet(); return true; }));
        int lastOriginalSample = originalSamples.get();
        assertTrue(lastOriginalSample > 3);
        Files.write(target.toPath(), new byte[]{5, 6});
        AtomicBoolean active = new AtomicBoolean(true);
        AtomicInteger checks = new AtomicInteger();
        LegacyDanmakuXml.Current interleaved = () -> {
            boolean seen = active.get();
            if (checks.incrementAndGet() == lastOriginalSample) active.set(false);
            return seen;
        };
        assertFalse(guarded(new ByteArrayInputStream(XML), target, interleaved));
        assertArrayEquals(new byte[]{5, 6}, Files.readAllBytes(target.toPath()));
        assertEquals(1, ordinary.list().length);
        checks.set(0);
        active.set(true);
        assertTrue(LegacyDanmakuXml.write(new ByteArrayInputStream(XML), XML.length, target, interleaved));
        assertFalse(active.get());
        assertArrayEquals(XML, Files.readAllBytes(target.toPath()));
    }
}
