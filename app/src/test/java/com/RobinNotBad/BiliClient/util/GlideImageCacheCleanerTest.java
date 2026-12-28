package com.RobinNotBad.BiliClient.util;

import com.bumptech.glide.load.engine.cache.DiskCache;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static com.RobinNotBad.BiliClient.util.GlideImageCacheCleaner.Result.*;
import static org.junit.Assert.*;

public class GlideImageCacheCleanerTest {
    @Rule public TemporaryFolder temporary = new TemporaryFolder();
    private static final String VALUE = new String(new char[64]).replace('\0', 'a') + ".0";

    private File owner(File root) { return new File(root, DiskCache.Factory.DEFAULT_DISK_CACHE_DIR); }

    private File fixture(File parent, String name) throws IOException {
        if (!parent.isDirectory()) assertTrue(parent.mkdirs());
        File file = new File(parent, name);
        assertTrue(file.createNewFile());
        return file;
    }

    @Test public void returnFromVoidApiIsNotProofOfDeletion() throws Exception {
        File root = temporary.newFolder();
        File entry = fixture(owner(root), VALUE);
        File unrelated = fixture(root, "resume.part");
        GlideImageCacheCleaner.Runner runner = new GlideImageCacheCleaner.Runner();

        // A provider can return without clearing (or another Glide request can refill it).
        assertEquals(REMAINING, runner.run(root, () -> {}));
        assertTrue(entry.isFile());
        assertEquals(FAILED, runner.run(root, () -> { throw new IllegalStateException("fixture"); }));
        assertTrue(unrelated.isFile());
        // A failed operation must not leave the process permanently busy.
        assertEquals(REMAINING, runner.run(root, () -> {}));
    }

    @Test public void refusesUnknownFilesDirectoriesAndSymlinksBeforeCallingOwner() throws Exception {
        GlideImageCacheCleaner.Runner runner = new GlideImageCacheCleaner.Runner();
        AtomicInteger calls = new AtomicInteger();
        File root = temporary.newFolder();
        File unexpected = fixture(owner(root), "not-owned.txt");
        assertEquals(REFUSED, runner.run(root, calls::incrementAndGet));
        assertTrue(unexpected.isFile());
        assertTrue(unexpected.delete()); // Only this test's temporary fixture.

        File nested = new File(owner(root), VALUE);
        assertTrue(nested.mkdir());
        assertEquals(REFUSED, runner.run(root, calls::incrementAndGet));
        assertTrue(nested.isDirectory());
        assertTrue(nested.delete()); // Only this test's empty fixture directory.

        File unrelated = fixture(temporary.newFolder(), "sentinel");
        Files.createSymbolicLink(nested.toPath(), unrelated.toPath());
        assertEquals(REFUSED, runner.run(root, calls::incrementAndGet));
        assertTrue(Files.isSymbolicLink(nested.toPath()));
        assertTrue(unrelated.isFile());

        File rootWithLink = temporary.newFolder();
        Files.createSymbolicLink(owner(rootWithLink).toPath(), unrelated.getParentFile().toPath());
        assertEquals(REFUSED, runner.run(rootWithLink, calls::incrementAndGet));
        assertTrue(unrelated.isFile());
        assertEquals(0, calls.get());
    }

    @Test public void oneUserActionAtATimeAndUnverifiedAfterOwnerReturn() throws Exception {
        File root = temporary.newFolder();
        GlideImageCacheCleaner.Runner runner = new GlideImageCacheCleaner.Runner();
        CountDownLatch entered = new CountDownLatch(1), release = new CountDownLatch(1);
        ExecutorService worker = Executors.newSingleThreadExecutor();
        AtomicInteger calls = new AtomicInteger();
        try {
            Future<GlideImageCacheCleaner.Result> first = worker.submit(() -> runner.run(root, () -> {
                calls.incrementAndGet();
                entered.countDown();
                try {
                    if (!release.await(5, TimeUnit.SECONDS)) throw new IllegalStateException("fixture timeout");
                    fixture(owner(root), "unexpected-late-file");
                } catch (IOException | InterruptedException e) {
                    throw new IllegalStateException(e);
                }
            }));
            assertTrue(entered.await(5, TimeUnit.SECONDS));
            assertEquals(BUSY, runner.run(root, calls::incrementAndGet));
            release.countDown();
            assertEquals(UNVERIFIED, first.get(5, TimeUnit.SECONDS));
            assertEquals(1, calls.get());
            assertTrue(new File(owner(root), "unexpected-late-file").isFile());
        } finally {
            release.countDown();
            worker.shutdownNow();
        }
    }
}
