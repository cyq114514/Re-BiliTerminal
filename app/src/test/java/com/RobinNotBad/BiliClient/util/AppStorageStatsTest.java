package com.RobinNotBad.BiliClient.util;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.file.Files;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.Assert.*;

/** Only isolated synthetic paths. Exercise actual traversal, not merely display labels. */
public class AppStorageStatsTest {
    @Rule public TemporaryFolder temporary = new TemporaryFolder();

    private File dir(String name) throws Exception {
        return temporary.newFolder(name).getCanonicalFile();
    }

    private static File write(File parent, String name, int bytes) throws Exception {
        File file = new File(parent, name);
        assertTrue(file.getParentFile().isDirectory() || file.getParentFile().mkdirs());
        try (FileOutputStream stream = new FileOutputStream(file)) {
            stream.write(new byte[bytes]);
        }
        return file;
    }

    private static AppStorageStats scan(File internal, File external, File video, File pictures) {
        return AppStorageStats.scan(internal, external, video, pictures, () -> false, () -> 0L, 8, 4096, 100);
    }

    @Test public void onePassSeparatesNestedApksAndCacheBreakdownWithoutDeleting() throws Exception {
        File internal = dir("cache"), external = dir("external"), video = dir("videos"), pictures = dir("pictures");
        File image = write(internal, "image_manager_disk_cache/a", 10);
        File audio = write(internal, "audio_cache_v2/123.m4s", 20);
        File other = write(internal, "lyrics/a.json", 30);
        File apk = write(internal, "update/nested/build.APK", 40);
        File externalApk = write(external, "update/old.apk", 50);
        File externalOther = write(external, "other.tmp", 60);
        File downloadedVideo = write(video, "nested/video.mp4", 70);
        File downloadedPicture = write(pictures, "image.jpg", 80);
        AppStorageStats s = scan(internal, external, video, pictures);
        assertFalse(s.partial);
        assertEquals(10, s.imageBytes);
        assertEquals(20, s.audioBytes);
        assertEquals(90, s.otherBytes);
        assertEquals(120, s.cacheBytes);
        assertEquals(90, s.apkBytes);
        assertEquals(70, s.videoBytes);
        assertEquals(80, s.pictureBytes);
        for (File file : new File[]{image, audio, other, apk, externalApk, externalOther, downloadedVideo, downloadedPicture}) {
            assertTrue(file.exists());
        }
    }

    @Test public void duplicateAndNestedRootsAreNotCountedTwice() throws Exception {
        File cache = dir("cache"), videos = dir("videos");
        write(cache, "x/a", 10);
        write(videos, "nested/a", 20);
        AppStorageStats duplicate = scan(cache, cache, videos, null);
        assertEquals(AppStorageStats.Coverage.COMPLETE, duplicate.cacheCoverage);
        assertEquals(AppStorageStats.Coverage.UNAVAILABLE, duplicate.pictureCoverage);
        assertEquals(10, duplicate.cacheBytes);
        assertEquals(20, duplicate.videoBytes);
        AppStorageStats overlapping = scan(cache, new File(cache, "x"), videos, new File(videos, "nested"));
        assertTrue(overlapping.partial);
        assertEquals(10, overlapping.cacheBytes);
        assertEquals(0, overlapping.videoBytes);
        assertEquals(0, overlapping.pictureBytes);
        assertEquals(AppStorageStats.Coverage.UNAVAILABLE, overlapping.videoCoverage);
        assertEquals(AppStorageStats.Coverage.UNAVAILABLE, overlapping.pictureCoverage);
        assertTrue(new File(videos, "nested/a").exists());
    }

    @Test public void configuredStorageRootMustBeDedicatedAndCanonical() throws Exception {
        File shared = dir("shared");
        File outside = dir("unrelated");
        File custom = new File(shared, "MyCaches");
        assertEquals(custom, AppStorageStats.configuredRoot(shared, shared, custom, "test.app"));
        assertNull(AppStorageStats.configuredRoot(shared, shared, shared, "test.app"));
        assertNull(AppStorageStats.configuredRoot(shared, shared, outside, "test.app"));
        assertNull(AppStorageStats.configuredRoot(shared, shared, new File(shared, "Pictures"), "test.app"));
        assertNull(AppStorageStats.configuredRoot(shared, shared, new File(shared, "Android/data/other.app/files"), "test.app"));
        assertEquals(new File(shared, "Android/media/test.app"),
                AppStorageStats.configuredRoot(shared, shared, new File(shared, "Android/media/test.app"), "test.app"));
        File alias = new File(shared, "alias");
        Files.createSymbolicLink(alias.toPath(), outside.toPath());
        assertNull(AppStorageStats.configuredRoot(shared, shared, alias, "test.app"));
    }

    @Test public void linkedFileDirectoryAndRootNeverFollowOutside() throws Exception {
        File cache = dir("cache"), outside = dir("outside");
        File sentinel = write(outside, "secret.dat", 500);
        write(cache, "legit", 5);
        Files.createSymbolicLink(new File(cache, "linked-dir").toPath(), outside.toPath());
        Files.createSymbolicLink(new File(cache, "linked-file").toPath(), sentinel.toPath());
        File rootAlias = new File(temporary.getRoot().getCanonicalFile(), "root-alias");
        Files.createSymbolicLink(rootAlias.toPath(), outside.toPath());
        AppStorageStats s = scan(cache, null, rootAlias, null);
        assertTrue(s.partial);
        assertEquals(5, s.cacheBytes);
        assertEquals(0, s.videoBytes);
        assertEquals(AppStorageStats.Coverage.PARTIAL, s.otherCoverage);
        assertEquals(AppStorageStats.Coverage.UNAVAILABLE, s.imageCoverage);
        assertEquals(AppStorageStats.Coverage.UNAVAILABLE, s.videoCoverage);
        assertEquals(500, sentinel.length());
    }

    @Test public void missingRootIsNotCreatedAndNonDirectoryIsPartial() throws Exception {
        File parent = dir("parent"), missing = new File(parent, "missing");
        File notDir = write(parent, "file", 20);
        AppStorageStats absent = scan(missing, null, null, null);
        assertEquals(AppStorageStats.Coverage.COMPLETE, absent.imageCoverage);
        assertEquals(0, absent.imageBytes);
        assertFalse(missing.exists());
        AppStorageStats failure = scan(null, null, notDir, null);
        assertTrue(failure.partial);
        assertEquals(0, failure.videoBytes);
        assertEquals(AppStorageStats.Coverage.UNAVAILABLE, failure.videoCoverage);
        assertEquals(20, notDir.length());
    }

    @Test public void sharedEntryBudgetDoesNotRestartForEachRoot() throws Exception {
        File cache = dir("cache"), videos = dir("videos"), pictures = dir("pictures");
        write(cache, "a", 10);
        write(videos, "a", 20);
        write(pictures, "a", 30);
        AppStorageStats bounded = AppStorageStats.scan(cache, null, videos, pictures,
                () -> false, () -> 0L, 8, 3, 100);
        assertTrue(bounded.partial);
        assertEquals(10, bounded.cacheBytes);
        assertEquals(0, bounded.videoBytes);
        assertEquals(0, bounded.pictureBytes);
        assertEquals(AppStorageStats.Coverage.UNAVAILABLE, bounded.videoCoverage);
        assertEquals(AppStorageStats.Coverage.UNAVAILABLE, bounded.pictureCoverage);
    }

    @Test public void missingRootBelowUnsearchableParentIsNotVerifiedEmpty() throws Exception {
        File parent = dir("restricted-parent");
        File missing = new File(parent, "unknown");
        // Exercise the production traversal's inaccessible-parent branch without
        // depending on the CI runner's root UID or OS-specific permission changes.
        AppStorageStats denied = AppStorageStats.scan(null, null, missing, null,
                () -> false, () -> 0L, 8, 100, 100, path -> !parent.equals(path));
        assertEquals(AppStorageStats.Coverage.UNAVAILABLE, denied.videoCoverage);
        assertFalse(missing.exists());
        File notSearchable = new File(parent, "fake") {
            @Override public boolean isDirectory() { return true; }
            @Override public boolean canRead() { return true; }
            @Override public boolean canExecute() { return false; }
        };
        assertFalse(AppStorageStats.readableDirectory(notSearchable));
    }

    @Test public void depthLimitAndMonotonicDeadlineReportIncomplete() throws Exception {
        File cache = dir("cache");
        write(cache, "one/two/three/file", 10);
        AppStorageStats bounded = AppStorageStats.scan(cache, null, null, null,
                () -> false, () -> 0L, 2, 100, 100);
        assertTrue(bounded.partial);
        assertEquals(0, bounded.cacheBytes);
        AtomicInteger ticks = new AtomicInteger();
        AppStorageStats expired = AppStorageStats.scan(cache, null, null, null,
                () -> false, ticks::getAndIncrement, 8, 100, 3);
        assertTrue(expired.partial);
        assertEquals(0, expired.cacheBytes);
    }

    @Test public void cancelledScanDoesNotVisitRemainingRoots() throws Exception {
        File cache = dir("cache"), videos = dir("videos");
        write(cache, "a", 10);
        write(videos, "a", 20);
        AtomicInteger polls = new AtomicInteger();
        AppStorageStats cancelled = AppStorageStats.scan(cache, null, videos, null,
                () -> polls.incrementAndGet() >= 3, () -> 0L, 8, 100, 100);
        assertTrue(cancelled.cancelled);
        assertTrue(cancelled.partial);
        assertEquals(0, cancelled.cacheBytes);
        assertEquals(0, cancelled.videoBytes);
    }
}
