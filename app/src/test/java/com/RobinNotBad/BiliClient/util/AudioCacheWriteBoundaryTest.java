package com.RobinNotBad.BiliClient.util;

import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import okhttp3.MediaType;
import okhttp3.Protocol;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;

import static org.junit.Assert.*;

public class AudioCacheWriteBoundaryTest {
    @Rule public TemporaryFolder tmp = new TemporaryFolder();
    private File data, cache, audio, ordinary;
    private AudioCacheWriteBoundary boundary;

    @Before public void setup() throws IOException {
        data = tmp.newFolder("appData");
        cache = new File(data, "cache");
        audio = new File(cache, "audio_cache_v2");
        assertTrue(audio.mkdirs());
        ordinary = tmp.newFolder("Pictures");
        // Every file here is a synthetic temporary fixture, not user media.
        boundary = new AudioCacheWriteBoundary(data);
    }

    private static Response response() {
        return new Response.Builder().request(new Request.Builder().url("https://fixture.invalid/19283.m4s").build())
                .protocol(Protocol.HTTP_1_1).code(200).message("offline fixture")
                .body(ResponseBody.create(MediaType.get("application/octet-stream"), "fresh")).build();
    }

    private static void write(File file, String bytes) throws IOException {
        Files.write(file.toPath(), bytes.getBytes(StandardCharsets.UTF_8));
    }

    private static String read(File file) throws IOException {
        return new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8);
    }

    private CompletedDownload.Result guarded(File target, CompletedDownload.Active active,
                                             CompletedDownload.Progress progress) {
        try (Response response = response()) {
            return CompletedDownload.saveOutsideAudioCache(response, target, true,
                    active, progress, boundary);
        }
    }

    @Test public void formerlyConfiguredPicturePathCanPublishNumericUserNameOnOldCodeButNewGuardRefuses() throws Exception {
        File captured = audio;
        File oldTarget = new File(captured, "19283.m4s");
        // The former publisher did not consult current path settings. The downloaded basename
        // could look exactly like a proxy CID, so its later ownership was unknowable.
        try (Response response = response()) {
            assertEquals(CompletedDownload.Result.OK,
                    CompletedDownload.save(response, oldTarget, true, () -> true, null));
        }
        assertEquals("fresh", read(oldTarget));
        File refused = new File(captured, "19284.m4s");
        assertEquals(CompletedDownload.Result.PATH_REFUSED, guarded(refused, () -> true, null));
        assertFalse(refused.exists());
        write(oldTarget, "historical user media");
        assertEquals(CompletedDownload.Result.PATH_REFUSED, guarded(oldTarget, () -> true, null));
        assertEquals("historical user media", read(oldTarget));
        assertArrayEquals(new String[]{"19283.m4s"}, audio.list());
    }

    @Test public void normalPathPublishesExistingBasenameAndRetainsReplaceSemantics() throws Exception {
        File target = new File(ordinary, "19283.m4s");
        write(target, "old");
        assertEquals(CompletedDownload.Result.OK, guarded(target, () -> true, null));
        assertEquals("fresh", read(target));
        assertArrayEquals(new String[]{"19283.m4s"}, ordinary.list());
    }

    @Test public void designatedRootAndAncestorsRejectedWithoutCreatingAnything() {
        File newChild = new File(audio, "never-created");
        assertNull(boundary.prepareDirectory(newChild));
        assertFalse(newChild.exists());
        assertNull(boundary.directory(cache));
        assertNull(boundary.directory(data));
        assertNull(boundary.directory(tmp.getRoot()));
        assertNull(boundary.bind(new File(audio, "not-created.m4s")));
        assertEquals(0, audio.list().length);
    }

    @Test public void similarlyNamedSiblingAndNestedOrdinaryMediaStayAllowed() throws Exception {
        File sibling = new File(cache, "audio_cache_v2-backup");
        File child = new File(sibling, "new/part");
        assertEquals(child, boundary.prepareDirectory(child));
        assertTrue(child.isDirectory());
        File target = new File(child, "video.mp4");
        assertEquals(CompletedDownload.Result.OK, guarded(target, () -> true, null));
        assertEquals("fresh", read(target));
        assertEquals(0, audio.list().length);
    }

    @Test public void osDataAliasAndUserSymlinksToProtectedRootCannotBeUsedForPublication() throws Exception {
        File appAlias = new File(tmp.getRoot(), "dataAlias");
        Files.createSymbolicLink(appAlias.toPath(), data.toPath());
        AudioCacheWriteBoundary aliasBoundary = new AudioCacheWriteBoundary(appAlias);
        assertNull(aliasBoundary.directory(audio));
        File pathAlias = new File(ordinary, "audioAlias");
        Files.createSymbolicLink(pathAlias.toPath(), audio.toPath());
        assertNull(boundary.directory(pathAlias));
        File target = new File(pathAlias, "19283.m4s");
        assertEquals(CompletedDownload.Result.PATH_REFUSED, guarded(target, () -> true, null));
        assertFalse(new File(audio, "19283.m4s").exists());
    }

    @Test public void normalDirectoryAliasOutsideReservedNamespaceRetainsBehavior() throws Exception {
        File pathAlias = new File(tmp.getRoot(), "externalAlias");
        Files.createSymbolicLink(pathAlias.toPath(), ordinary.toPath());
        File nested = new File(pathAlias, "new");
        assertEquals(new File(ordinary, "new"), boundary.prepareDirectory(nested));
        File target = new File(nested, "file");
        assertEquals(CompletedDownload.Result.OK, guarded(target, () -> true, null));
        assertEquals("fresh", read(new File(ordinary, "new/file")));
    }

    @Test public void danglingLeafAndAncestorAreNotTreatedAsAvailableDestinations() throws Exception {
        File missingFile = new File(audio, "future.m4s");
        File leaf = new File(ordinary, "target.m4s");
        Files.createSymbolicLink(leaf.toPath(), missingFile.toPath());
        assertNull(boundary.bind(leaf));
        assertEquals(CompletedDownload.Result.PATH_REFUSED, guarded(leaf, () -> true, null));
        assertFalse(missingFile.exists());
        File missingDir = new File(audio, "futureDir");
        File dangling = new File(ordinary, "dangling");
        Files.createSymbolicLink(dangling.toPath(), missingDir.toPath());
        assertNull(boundary.prepareDirectory(new File(dangling, "subdir")));
        assertFalse(missingDir.exists());
        assertTrue(Files.isSymbolicLink(leaf.toPath()));
        assertTrue(Files.isSymbolicLink(dangling.toPath()));
    }

    @Test public void existingOrdinaryTargetSymlinkIntoAudioCacheIsNotReplacedOrFollowed() throws Exception {
        File protectedFile = new File(audio, "19283.m4s");
        write(protectedFile, "protected");
        File leaf = new File(ordinary, "target.m4s");
        Files.createSymbolicLink(leaf.toPath(), protectedFile.toPath());
        assertEquals(CompletedDownload.Result.PATH_REFUSED, guarded(leaf, () -> true, null));
        assertEquals("protected", read(protectedFile));
        assertTrue(Files.isSymbolicLink(leaf.toPath()));
    }

    @Test public void dotTraversalAndMissingDataDirectoryFailSafely() {
        assertNull(boundary.directory(new File(ordinary, "../appData/cache/audio_cache_v2")));
        assertNull(boundary.bind(new File(ordinary, "..")));
        assertNull(new AudioCacheWriteBoundary(new File(tmp.getRoot(), "missing")).directory(ordinary));
    }

    @Test public void actualCacheRootAliasAlsoRemainsReservedEvenIfProxyWouldRejectIt() throws Exception {
        // Synthetic separate app data with cache symlink, not modification of an actual app.
        File otherData = tmp.newFolder("otherData");
        File cacheAlias = new File(otherData, "cache");
        File aliasTarget = tmp.newFolder("aliasTarget");
        Files.createSymbolicLink(cacheAlias.toPath(), aliasTarget.toPath());
        File actualAudio = new File(aliasTarget, "audio_cache_v2");
        assertTrue(actualAudio.mkdir());
        AudioCacheWriteBoundary guard = new AudioCacheWriteBoundary(otherData);
        assertNull(guard.directory(actualAudio));
        assertNull(guard.directory(new File(cacheAlias, "audio_cache_v2")));
        assertNotNull(guard.directory(ordinary));
    }

    @Test public void concurrentOrdinaryMkdirReturningFalseIsAcceptedAfterDirectoryRecheck() {
        File target = new File(ordinary, "concurrent");
        File interleaved = new File(target.getPath()) {
            @Override public boolean mkdirs() {
                // Another legitimate task wins between isDirectory and mkdirs.
                assertTrue(target.mkdirs());
                return false;
            }
        };
        assertTrue(AudioCacheWriteBoundary.ensureDirectory(interleaved));
        assertEquals(target, boundary.prepareDirectory(target));
    }

    @Test public void parentSwapDuringActualTransferNeverRenamesOrDeletesAmbiguousStage() throws Exception {
        File target = new File(ordinary, "19283.m4s");
        File oldParent = new File(tmp.getRoot(), "previous");
        File protectedFile = new File(audio, target.getName());
        write(protectedFile, "protected");
        AtomicBoolean swapped = new AtomicBoolean();
        File[] protectedStage = new File[1];
        assertEquals(CompletedDownload.Result.PATH_REFUSED, guarded(target, () -> true, (done, total) -> {
            if (!swapped.compareAndSet(false, true)) return;
            try {
                File[] stages = ordinary.listFiles();
                assertNotNull(stages);
                assertEquals(1, stages.length);
                String stageName = stages[0].getName();
                Files.move(ordinary.toPath(), oldParent.toPath());
                Files.createSymbolicLink(ordinary.toPath(), audio.toPath());
                protectedStage[0] = new File(audio, stageName);
                write(protectedStage[0], "ambiguous protected stage");
            } catch (IOException e) { throw new AssertionError(e); }
        }));
        assertTrue(swapped.get());
        assertEquals("protected", read(protectedFile));
        assertEquals("ambiguous protected stage", read(protectedStage[0]));
        assertEquals(1, oldParent.list().length);
    }

    @Test public void onceBoundTargetCannotBeRetargetedWhileResponseIsPending() throws Exception {
        File requestedAlias = new File(tmp.getRoot(), "captured");
        Files.createSymbolicLink(requestedAlias.toPath(), ordinary.toPath());
        File requested = new File(requestedAlias, "file.m4s");
        AudioCacheWriteBoundary.BoundFile bound = boundary.bind(requested);
        assertNotNull(bound);
        File ordinaryOther = tmp.newFolder("otherPictures");
        Files.delete(requestedAlias.toPath());
        Files.createSymbolicLink(requestedAlias.toPath(), ordinaryOther.toPath());
        try (Response response = response()) {
            assertEquals(CompletedDownload.Result.PATH_REFUSED,
                    CompletedDownload.saveOutsideAudioCache(response, bound, true, () -> true, null));
        }
        assertEquals(0, ordinary.list().length);
        assertEquals(0, ordinaryOther.list().length);
        // An unbound legacy caller would still follow the changed alias.
        try (Response response = response()) {
            assertEquals(CompletedDownload.Result.OK,
                    CompletedDownload.save(response, requested, true, () -> true, null));
        }
        assertEquals("fresh", read(new File(ordinaryOther, "file.m4s")));
    }

    @Test public void priorPublisherCanRenameIntoProtectedParentDuringControlledSwap() throws Exception {
        File target = new File(ordinary, "19283.m4s");
        File oldParent = new File(tmp.getRoot(), "previous");
        File protectedFile = new File(audio, target.getName());
        write(protectedFile, "protected");
        AtomicBoolean swapped = new AtomicBoolean();
        try (Response response = response()) {
            assertEquals(CompletedDownload.Result.OK, CompletedDownload.save(response, target, true,
                    () -> true, (done, total) -> {
                if (!swapped.compareAndSet(false, true)) return;
                try {
                    File[] stages = ordinary.listFiles();
                    assertNotNull(stages);
                    assertEquals(1, stages.length);
                    String stage = stages[0].getName();
                    Files.move(ordinary.toPath(), oldParent.toPath());
                    Files.createSymbolicLink(ordinary.toPath(), audio.toPath());
                    write(new File(audio, stage), "ambiguous synthetic stage");
                } catch (IOException e) { throw new AssertionError(e); }
            }));
        }
        assertTrue(swapped.get());
        assertEquals("ambiguous synthetic stage", read(protectedFile));
    }

    @Test public void finalCancellationAfterFirstCommitSampleDoesNotPublish() throws Exception {
        File target = new File(ordinary, "target.m4s");
        write(target, "old");
        AtomicInteger samples = new AtomicInteger();
        AtomicBoolean active = new AtomicBoolean(true);
        // Return the sampled value, not the new flag, to model cancellation immediately
        // after the original synchronization check and before final path validation.
        CompletedDownload.Active interleaved = () -> {
            boolean seen = active.get();
            if (samples.incrementAndGet() == 5) active.set(false);
            return seen;
        };
        assertEquals(CompletedDownload.Result.CANCELED, guarded(target, interleaved, null));
        assertEquals("old", read(target));
        assertEquals(1, ordinary.list().length);

        samples.set(0);
        active.set(true);
        try (Response response = response()) {
            assertEquals(CompletedDownload.Result.OK,
                    CompletedDownload.save(response, target, true, interleaved, null));
        }
        assertFalse(active.get());
        assertEquals("fresh", read(target));
    }

    @Test public void guardedMarkerCannotEnterPrivateCacheButOrdinaryIdentityStillWorks() {
        File protectedDirectory = DownloadDestination.media(audio, "标题", null, 1, 10, 0, false, "");
        assertTrue(protectedDirectory.mkdirs());
        DownloadDestination.mark(protectedDirectory, boundary);
        assertEquals(0, protectedDirectory.list().length);
        File safeDirectory = DownloadDestination.media(ordinary, "标题", "分P", 1, 10, 0, false, "");
        assertNotNull(boundary.prepareDirectory(safeDirectory));
        DownloadDestination.mark(safeDirectory, boundary);
        assertEquals("分P", DownloadDestination.label(safeDirectory));
    }
}
