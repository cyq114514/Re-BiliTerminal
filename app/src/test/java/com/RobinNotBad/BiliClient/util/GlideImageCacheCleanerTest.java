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
    private File cacheRoot() throws IOException {
        File root = new File(temporary.newFolder(), "cache");
        assertTrue(root.mkdir());
        return root;
    }
    private GlideImageCacheCleaner.Result run(GlideImageCacheCleaner.Runner runner, File root,
                                               Runnable clear) {
        return runner.run(root.getParentFile(), root, clear);
    }

    private File fixture(File parent, String name) throws IOException {
        if (!parent.isDirectory()) assertTrue(parent.mkdirs());
        File file = new File(parent, name);
        assertTrue(file.createNewFile());
        return file;
    }

    @Test public void returnFromVoidApiIsNotProofOfDeletion() throws Exception {
        File root = cacheRoot();
        File entry = fixture(owner(root), VALUE);
        File unrelated = fixture(root, "resume.part");
        GlideImageCacheCleaner.Runner runner = new GlideImageCacheCleaner.Runner();

        // A provider can return without clearing (or another Glide request can refill it).
        assertEquals(REMAINING, run(runner, root, () -> {}));
        assertTrue(entry.isFile());
        assertEquals(FAILED, run(runner, root, () -> { throw new IllegalStateException("fixture"); }));
        assertTrue(unrelated.isFile());
        // A failed operation must not leave the process permanently busy.
        assertEquals(REMAINING, run(runner, root, () -> {}));
    }

    @Test public void refusesUnknownFilesDirectoriesAndSymlinksBeforeCallingOwner() throws Exception {
        GlideImageCacheCleaner.Runner runner = new GlideImageCacheCleaner.Runner();
        AtomicInteger calls = new AtomicInteger();
        File root = cacheRoot();
        File unexpected = fixture(owner(root), "not-owned.txt");
        assertEquals(REFUSED, run(runner, root, calls::incrementAndGet));
        assertTrue(unexpected.isFile());
        assertTrue(unexpected.delete()); // Only this test's temporary fixture.

        File nested = new File(owner(root), VALUE);
        assertTrue(nested.mkdir());
        assertEquals(REFUSED, run(runner, root, calls::incrementAndGet));
        assertTrue(nested.isDirectory());
        assertTrue(nested.delete()); // Only this test's empty fixture directory.

        File unrelated = fixture(temporary.newFolder(), "sentinel");
        Files.createSymbolicLink(nested.toPath(), unrelated.toPath());
        assertEquals(REFUSED, run(runner, root, calls::incrementAndGet));
        assertTrue(Files.isSymbolicLink(nested.toPath()));
        assertTrue(unrelated.isFile());

        File rootWithLink = cacheRoot();
        Files.createSymbolicLink(owner(rootWithLink).toPath(), unrelated.getParentFile().toPath());
        assertEquals(REFUSED, run(runner, rootWithLink, calls::incrementAndGet));
        assertTrue(unrelated.isFile());
        assertEquals(0, calls.get());
    }

    @Test public void oneUserActionAtATimeAndUnverifiedAfterOwnerReturn() throws Exception {
        File root = cacheRoot();
        fixture(owner(root), VALUE);
        GlideImageCacheCleaner.Runner runner = new GlideImageCacheCleaner.Runner();
        CountDownLatch entered = new CountDownLatch(1), release = new CountDownLatch(1);
        ExecutorService worker = Executors.newSingleThreadExecutor();
        AtomicInteger calls = new AtomicInteger();
        try {
            Future<GlideImageCacheCleaner.Result> first = worker.submit(() -> run(runner, root, () -> {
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
            assertEquals(BUSY, run(runner, root, calls::incrementAndGet));
            release.countDown();
            assertEquals(UNVERIFIED, first.get(5, TimeUnit.SECONDS));
            assertEquals(1, calls.get());
            assertTrue(new File(owner(root), "unexpected-late-file").isFile());
        } finally {
            release.countDown();
            worker.shutdownNow();
        }
    }

    @Test public void refusesCacheRootSymlinkAndWrongDataBoundaryButAcceptsDataAlias() throws Exception {
        File realRoot = cacheRoot();
        File entry = fixture(owner(realRoot), VALUE);
        File otherData = temporary.newFolder();
        File reported = new File(otherData, "cache");
        Files.createSymbolicLink(reported.toPath(), realRoot.toPath());
        AtomicInteger calls = new AtomicInteger();
        GlideImageCacheCleaner.Runner runner = new GlideImageCacheCleaner.Runner();
        assertEquals(REFUSED, runner.run(otherData, reported, calls::incrementAndGet));
        assertEquals(REFUSED, runner.run(otherData, realRoot, calls::incrementAndGet));
        assertEquals(0, calls.get());
        assertTrue(entry.isFile());
        File parent = temporary.newFolder();
        File alias = new File(parent, "system-data-alias");
        Files.createSymbolicLink(alias.toPath(), realRoot.getParentFile().toPath());
        assertEquals(REMAINING, runner.run(alias, new File(alias, "cache"), calls::incrementAndGet));
        assertEquals(1, calls.get());
    }

    @Test public void absentOrAlreadyEmptyOwnerDoesNotInitializeGlide() throws Exception {
        File root = cacheRoot();
        AtomicInteger calls = new AtomicInteger();
        GlideImageCacheCleaner.Runner runner = new GlideImageCacheCleaner.Runner();
        assertEquals(REFUSED, run(runner, root, calls::incrementAndGet));
        assertTrue(owner(root).mkdir());
        assertEquals(EMPTY, run(runner, root, calls::incrementAndGet));
        assertEquals(0, calls.get());
    }

    @Test public void deterministicSearchDenialNeverClears() throws Exception {
        File root = cacheRoot();
        File entry = fixture(owner(root), VALUE);
        AtomicInteger calls = new AtomicInteger();
        File denied = owner(root).getCanonicalFile();
        GlideImageCacheCleaner.Runner restricted = new GlideImageCacheCleaner.Runner(dir ->
                !dir.equals(denied) && dir.isDirectory() && dir.canRead() && dir.canExecute());
        assertEquals(REFUSED, run(restricted, root, calls::incrementAndGet));
        assertEquals(0, calls.get());
        assertTrue(entry.isFile());
    }

    @Test public void realReadableButUnsearchableDirectoryIsRefused() throws Exception {
        File root = cacheRoot();
        File entry = fixture(owner(root), VALUE);
        File denied = owner(root);
        AtomicInteger calls = new AtomicInteger();
        org.junit.Assume.assumeTrue(Files.getFileStore(denied.toPath()).supportsFileAttributeView("posix"));
        java.util.Set<java.nio.file.attribute.PosixFilePermission> old =
                Files.getPosixFilePermissions(denied.toPath());
        try {
            Files.setPosixFilePermissions(denied.toPath(), java.util.EnumSet.of(
                    java.nio.file.attribute.PosixFilePermission.OWNER_READ,
                    java.nio.file.attribute.PosixFilePermission.OWNER_WRITE));
            // Github's unprivileged Linux runner exercises the real mode. The explicit
            // deterministic denial case remains separate for privileged hosts.
            org.junit.Assume.assumeFalse("host overrides effective directory search permissions", denied.canExecute());
            assertTrue(denied.canRead());
            assertEquals(REFUSED, run(new GlideImageCacheCleaner.Runner(), root, calls::incrementAndGet));
            assertEquals(0, calls.get());
        } finally {
            Files.setPosixFilePermissions(denied.toPath(), old);
        }
        assertTrue(entry.isFile());
    }

    @Test public void dispatchAlwaysReturnsOneTerminalReceiptAfterRejectionOrOom() {
        AtomicInteger calls = new AtomicInteger(), receipts = new AtomicInteger();
        java.util.concurrent.atomic.AtomicReference<GlideImageCacheCleaner.Result> status =
                new java.util.concurrent.atomic.AtomicReference<>();
        GlideImageCacheCleaner.Completion receive = result -> {
            receipts.incrementAndGet();
            status.set(result);
        };
        GlideImageCacheCleaner.ManualAction action = () -> {
            calls.incrementAndGet();
            throw new OutOfMemoryError("synthetic");
        };
        GlideImageCacheCleaner.dispatch(work -> { throw new java.util.concurrent.RejectedExecutionException(); },
                action, receive);
        assertEquals(BUSY, status.get());
        assertEquals(1, receipts.get());
        assertEquals(0, calls.get());
        GlideImageCacheCleaner.dispatch(work -> { throw new OutOfMemoryError("synthetic executor"); },
                action, receive);
        assertEquals(FAILED, status.get());
        assertEquals(2, receipts.get());
        assertEquals(0, calls.get());
        GlideImageCacheCleaner.dispatch(Runnable::run, action, receive);
        assertEquals(FAILED, status.get());
        assertEquals(3, receipts.get());
        assertEquals(1, calls.get());
    }

    @Test public void oomBeforeDuringAndAfterClearAlwaysReleasesRunner() throws Exception {
        File root = cacheRoot();
        fixture(owner(root), VALUE);
        AtomicInteger calls = new AtomicInteger();
        java.util.concurrent.atomic.AtomicBoolean limited = new java.util.concurrent.atomic.AtomicBoolean(true);
        GlideImageCacheCleaner.Runner runner = new GlideImageCacheCleaner.Runner(dir -> {
            if (limited.get()) throw new OutOfMemoryError("synthetic");
            return dir.isDirectory() && dir.canRead() && dir.canExecute();
        });
        assertEquals(REFUSED, run(runner, root, calls::incrementAndGet));
        assertEquals(0, calls.get());
        limited.set(false);
        assertEquals(FAILED, run(runner, root, () -> {
            calls.incrementAndGet();
            throw new OutOfMemoryError("synthetic");
        }));
        assertEquals(REMAINING, run(runner, root, calls::incrementAndGet));
        assertEquals(UNVERIFIED, run(runner, root, () -> {
            calls.incrementAndGet();
            limited.set(true);
        }));
        limited.set(false);
        assertEquals(REMAINING, run(runner, root, () -> {}));
        assertEquals(3, calls.get());
    }
}
