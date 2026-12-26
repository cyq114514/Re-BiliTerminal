package com.RobinNotBad.BiliClient.activity.player;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import com.RobinNotBad.BiliClient.model.VideoCard;
import com.RobinNotBad.BiliClient.util.LyricProvider;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

/**
 * 歌词后台任务调度单测：代际切换、取消、销毁、并发与失败，全程不访问真实网络。
 */
@RunWith(RobolectricTestRunner.class)
public class LyricLoadCoordinatorTest {

    @Rule
    public TemporaryFolder temp = new TemporaryFolder();

    private final List<Runnable> posted = Collections.synchronizedList(new ArrayList<>());
    private LyricLoadCoordinator coordinator;

    @Before
    public void setUp() {
        posted.clear();
        coordinator = new LyricLoadCoordinator(posted::add);
    }

    @After
    public void tearDown() {
        if (coordinator != null) coordinator.close();
    }

    private static LyricProvider.Lyrics lyrics(String text) {
        LyricProvider.Lyrics out = new LyricProvider.Lyrics();
        out.source = "酷我歌词";
        LyricProvider.Line line = new LyricProvider.Line();
        line.timeMs = 100L;
        line.text = text;
        out.lines.add(line);
        return out;
    }

    private void drainPosted() {
        while (true) {
            Runnable next = null;
            synchronized (posted) {
                if (!posted.isEmpty()) next = posted.remove(0);
            }
            if (next == null) return;
            next.run();
        }
    }

    private static boolean awaitTrue(BooleanSupplier condition, long timeoutMs) throws InterruptedException {
        long deadline = System.currentTimeMillis() + timeoutMs;
        while (System.currentTimeMillis() < deadline) {
            if (condition.get()) return true;
            Thread.sleep(5L);
        }
        return condition.get();
    }

    private interface BooleanSupplier {
        boolean get();
    }

    @Test public void switchTrackCancelsOldTaskAndDropsLateCommitAndDelivery() throws Exception {
        final CountDownLatch enteredA = new CountDownLatch(1);
        final CountDownLatch finishedA = new CountDownLatch(1);
        final AtomicBoolean observedCancelA = new AtomicBoolean(false);
        final AtomicBoolean committedA = new AtomicBoolean(false);
        final AtomicInteger callbackA = new AtomicInteger(0);
        final AtomicReference<LyricProvider.Lyrics> deliveredB = new AtomicReference<>();

        coordinator.start("k1", new LyricLoadCoordinator.Loader() {
            @Override public LyricProvider.Lyrics load(LyricLoadCoordinator.Cancelled cancelled) {
                enteredA.countDown();
                while (!cancelled.isCancelled()) {
                    try {
                        Thread.sleep(5L);
                    } catch (InterruptedException ignored) {
                    }
                }
                observedCancelA.set(true);
                finishedA.countDown();
                return lyrics("旧曲目");
            }

            @Override public void commit(LyricProvider.Lyrics lyrics) {
                committedA.set(true);
            }
        }, (generation, key, loaded) -> callbackA.incrementAndGet());
        assertTrue(enteredA.await(2, TimeUnit.SECONDS));

        coordinator.start("k2", new LyricLoadCoordinator.Loader() {
            @Override public LyricProvider.Lyrics load(LyricLoadCoordinator.Cancelled cancelled) {
                return lyrics("新曲目");
            }

            @Override public void commit(LyricProvider.Lyrics lyrics) {
            }
        }, (generation, key, loaded) -> deliveredB.set(loaded));

        assertTrue("cancelled old loader must exit promptly", finishedA.await(2, TimeUnit.SECONDS));
        assertTrue("old loader must observe cancellation signal", observedCancelA.get());
        assertTrue("new loader must post delivery", awaitTrue(() -> !posted.isEmpty(), 2000L));
        drainPosted();

        assertFalse("old task must never commit after switch", committedA.get());
        assertEquals("old callback must not be delivered", 0, callbackA.get());
        assertTrue(deliveredB.get() != null);
        assertEquals("新曲目", deliveredB.get().lines.get(0).text);
    }

    @Test public void stalePostedDeliveryIsDroppedWhenTrackSwitchesBeforeMainRuns() throws Exception {
        final AtomicInteger callbackA = new AtomicInteger(0);
        final AtomicReference<LyricProvider.Lyrics> deliveredB = new AtomicReference<>();
        coordinator.start("k1", new LyricLoadCoordinator.Loader() {
            @Override public LyricProvider.Lyrics load(LyricLoadCoordinator.Cancelled cancelled) {
                return lyrics("旧曲目");
            }

            @Override public void commit(LyricProvider.Lyrics lyrics) {
            }
        }, (generation, key, loaded) -> callbackA.incrementAndGet());
        assertTrue(awaitTrue(() -> !posted.isEmpty(), 2000L));

        coordinator.start("k2", new LyricLoadCoordinator.Loader() {
            @Override public LyricProvider.Lyrics load(LyricLoadCoordinator.Cancelled cancelled) {
                return lyrics("新曲目");
            }

            @Override public void commit(LyricProvider.Lyrics lyrics) {
            }
        }, (generation, key, loaded) -> deliveredB.set(loaded));
        assertTrue(awaitTrue(() -> {
            drainPosted();
            return deliveredB.get() != null;
        }, 2000L));

        assertEquals("stale main-thread callback must be dropped", 0, callbackA.get());
        assertTrue(deliveredB.get() != null);
        assertEquals("新曲目", deliveredB.get().lines.get(0).text);
    }

    @Test public void destroyBlocksPendingCommitAndDeliveryAndRejectsNewRequests() throws Exception {
        final CountDownLatch entered = new CountDownLatch(1);
        final CountDownLatch finished = new CountDownLatch(1);
        final AtomicBoolean committed = new AtomicBoolean(false);
        final AtomicInteger callback = new AtomicInteger(0);
        coordinator.start("k1", new LyricLoadCoordinator.Loader() {
            @Override public LyricProvider.Lyrics load(LyricLoadCoordinator.Cancelled cancelled) {
                entered.countDown();
                while (!cancelled.isCancelled()) {
                    try {
                        Thread.sleep(5L);
                    } catch (InterruptedException ignored) {
                    }
                }
                finished.countDown();
                return lyrics("退出后的歌词");
            }

            @Override public void commit(LyricProvider.Lyrics lyrics) {
                committed.set(true);
            }
        }, (generation, key, loaded) -> callback.incrementAndGet());
        assertTrue(entered.await(2, TimeUnit.SECONDS));

        coordinator.close();
        assertTrue("closing must cancel running loader", finished.await(2, TimeUnit.SECONDS));
        Thread.sleep(80L);
        assertFalse("pending commit must be skipped after destroy", committed.get());
        assertTrue("no delivery should be posted after destroy", posted.isEmpty());
        assertEquals(0, callback.get());

        final AtomicBoolean lateRan = new AtomicBoolean(false);
        int gen = coordinator.start("k2", new LyricLoadCoordinator.Loader() {
            @Override public LyricProvider.Lyrics load(LyricLoadCoordinator.Cancelled cancelled) {
                lateRan.set(true);
                return lyrics("不应执行");
            }

            @Override public void commit(LyricProvider.Lyrics lyrics) {
            }
        }, (generation, key, loaded) -> callback.incrementAndGet());
        assertEquals("closed coordinator must reject requests", 0, gen);
        Thread.sleep(80L);
        assertFalse(lateRan.get());
        assertTrue(posted.isEmpty());
    }

    @Test public void failedLoadDeliversEmptyWithoutCommitAndNextTrackStillWorks() throws Exception {
        final AtomicInteger committed = new AtomicInteger(0);
        final AtomicReference<LyricProvider.Lyrics> delivered =
                new AtomicReference<>();
        final AtomicInteger callbackCount = new AtomicInteger(0);
        coordinator.start("k1", new LyricLoadCoordinator.Loader() {
            @Override public LyricProvider.Lyrics load(LyricLoadCoordinator.Cancelled cancelled) {
                throw new IllegalStateException("synthetic network failure with ?token=secret");
            }

            @Override public void commit(LyricProvider.Lyrics lyrics) {
                committed.incrementAndGet();
            }
        }, (generation, key, loaded) -> {
            callbackCount.incrementAndGet();
            delivered.set(loaded);
        });
        assertTrue(awaitTrue(() -> !posted.isEmpty(), 2000L));
        drainPosted();
        assertEquals(1, callbackCount.get());
        assertTrue(delivered.get() != null && delivered.get().isEmpty());
        assertEquals("failed load must not commit", 0, committed.get());

        final AtomicReference<LyricProvider.Lyrics> next =
                new AtomicReference<>();
        coordinator.start("k2", new LyricLoadCoordinator.Loader() {
            @Override public LyricProvider.Lyrics load(LyricLoadCoordinator.Cancelled cancelled) {
                return lyrics("恢复后的歌词");
            }

            @Override public void commit(LyricProvider.Lyrics lyrics) {
            }
        }, (generation, key, loaded) -> next.set(loaded));
        assertTrue(awaitTrue(() -> {
            drainPosted();
            return next.get() != null;
        }, 2000L));
        assertEquals("恢复后的歌词", next.get().lines.get(0).text);
    }

    @Test public void sameDirectoryKuwoTracksKeepIsolatedSidecarsAndStaleTaskWritesNothing() throws Exception {
        File dir = temp.newFolder("shared-kuwo");
        final File fileA = new File(dir, "songA.flac");
        final File fileB = new File(dir, "songB.flac");
        assertTrue(fileA.createNewFile());
        assertTrue(fileB.createNewFile());
        final VideoCard a = new VideoCard();
        a.type = "audio";
        a.audioSource = "kuwo";
        a.aid = 930001L;
        a.localPath = fileA.getAbsolutePath();
        final VideoCard b = new VideoCard();
        b.type = "audio";
        b.audioSource = "kuwo";
        b.aid = 930002L;
        b.localPath = fileB.getAbsolutePath();

        final CountDownLatch enteredA = new CountDownLatch(1);
        final CountDownLatch finishedA = new CountDownLatch(1);
        final AtomicInteger callbackA = new AtomicInteger(0);
        final AtomicReference<LyricProvider.Lyrics> deliveredB = new AtomicReference<>();
        coordinator.start("kA", new LyricLoadCoordinator.Loader() {
            @Override public LyricProvider.Lyrics load(LyricLoadCoordinator.Cancelled cancelled) {
                enteredA.countDown();
                while (!cancelled.isCancelled()) {
                    try {
                        Thread.sleep(5L);
                    } catch (InterruptedException ignored) {
                    }
                }
                finishedA.countDown();
                return lyrics("A的歌词");
            }

            @Override public void commit(LyricProvider.Lyrics loaded) {
                LyricProvider.writeLocal(a, loaded);
            }
        }, (generation, key, loaded) -> callbackA.incrementAndGet());

        assertTrue(enteredA.await(2, TimeUnit.SECONDS));
        coordinator.start("kB", new LyricLoadCoordinator.Loader() {
            @Override public LyricProvider.Lyrics load(LyricLoadCoordinator.Cancelled cancelled) {
                return lyrics("B的歌词");
            }

            @Override public void commit(LyricProvider.Lyrics loaded) {
                LyricProvider.writeLocal(b, loaded);
            }
        }, (generation, key, loaded) -> deliveredB.set(loaded));
        assertTrue(awaitTrue(() -> !posted.isEmpty(), 2000L));
        drainPosted();
        assertTrue(finishedA.await(2, TimeUnit.SECONDS));

        assertTrue("new track sidecar must exist", new File(fileB.getAbsolutePath() + ".lyrics.json").isFile());
        assertFalse("stale track task must not write its sidecar after switch",
                new File(fileA.getAbsolutePath() + ".lyrics.json").exists());
        assertFalse("shared directory lyrics.json must never be used for kuwo tracks",
                new File(dir, "lyrics.json").exists());
        assertEquals(0, callbackA.get());
        assertTrue(deliveredB.get() != null);
        assertEquals("B的歌词", deliveredB.get().lines.get(0).text);

        LyricProvider.Lyrics readB = LyricProvider.readLocal(b);
        assertTrue(readB != null && !readB.isEmpty());
        assertEquals("B的歌词", readB.lines.get(0).text);
        assertNull("stale A sidecar must remain absent", LyricProvider.readLocal(a));

        // 之后 A 重新成为当前曲目时可以正常写自己的 sidecar，且不影响 B
        coordinator.start("kA2", new LyricLoadCoordinator.Loader() {
            @Override public LyricProvider.Lyrics load(LyricLoadCoordinator.Cancelled cancelled) {
                return lyrics("A的新歌词");
            }

            @Override public void commit(LyricProvider.Lyrics loaded) {
                LyricProvider.writeLocal(a, loaded);
            }
        }, (generation, key, loaded) -> { });
        assertTrue(awaitTrue(() -> {
            drainPosted();
            return new File(fileA.getAbsolutePath() + ".lyrics.json").isFile();
        }, 2000L));
        LyricProvider.Lyrics readA = LyricProvider.readLocal(a);
        assertTrue(readA != null && !readA.isEmpty());
        assertEquals("A的新歌词", readA.lines.get(0).text);
        String rawB = new String(Files.readAllBytes(new File(fileB.getAbsolutePath() + ".lyrics.json").toPath()),
                StandardCharsets.UTF_8);
        assertFalse("A sidecar write must not touch B's media tag",
                rawB.contains("\"media\":\"songA.flac\""));
    }
}
