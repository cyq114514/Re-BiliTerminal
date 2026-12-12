package com.RobinNotBad.BiliClient.ui;

import android.os.Looper;
import android.os.SystemClock;

import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;

import org.junit.Test;
import org.junit.runner.RunWith;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import master.flame.danmaku.controller.DrawHandler;
import master.flame.danmaku.danmaku.model.BaseDanmaku;
import master.flame.danmaku.danmaku.model.DanmakuTimer;
import master.flame.danmaku.danmaku.model.android.DanmakuContext;
import master.flame.danmaku.danmaku.model.android.Danmakus;
import master.flame.danmaku.danmaku.parser.BaseDanmakuParser;
import master.flame.danmaku.ui.widget.DanmakuView;

import static org.junit.Assert.*;

/** Uses real DFM loopers with offline parsers; no network, account, or media fixture. */
@RunWith(AndroidJUnit4.class)
public class DanmakuRetirementDeviceTest {
    @Test
    public void slowReleaseDoesNotBlockUiAndSameViewStartsOnlyAfterOldEngineQuits() throws Exception {
        DanmakuView view = makeView();
        SlowParser oldParser = new SlowParser();
        CountDownLatch oldPrepared = new CountDownLatch(1);
        CountDownLatch newPrepared = new CountDownLatch(1);
        try {
            onMain(() -> prepare(view, oldParser, oldPrepared));
            assertTrue("old engine prepared", oldPrepared.await(5, TimeUnit.SECONDS));
            onMain(() -> {
                long now = SystemClock.uptimeMillis();
                view.resetForPlayback();
                assertTrue("reset must not wait up to 2s for the old draw thread",
                        SystemClock.uptimeMillis() - now < 750);
                prepare(view, new EmptyParser(), newPrepared);
                view.start(1234);
                assertNull("new engine must not bind the same View while the old one is releasing",
                        view.getHandler());
            });
            assertTrue("old parser release reached", oldParser.releasing.await(5, TimeUnit.SECONDS));
            assertFalse("parser release ran off main", oldParser.onMain.get());
            assertFalse("new prepare remains deferred", newPrepared.await(250, TimeUnit.MILLISECONDS));
            oldParser.allowRelease.countDown();
            assertTrue("same View prepares after old QUIT", newPrepared.await(5, TimeUnit.SECONDS));
        } finally {
            oldParser.allowRelease.countDown();
            onMain(view::releaseForPlaybackEnd);
        }
    }

    @Test
    public void closeCancelsPendingPrepareAndAllowsAnotherViewToOpen() throws Exception {
        DanmakuView view = makeView();
        DanmakuView newView = makeView();
        SlowParser oldParser = new SlowParser();
        CountDownLatch oldPrepared = new CountDownLatch(1);
        CountDownLatch stalePrepared = new CountDownLatch(1);
        CountDownLatch freshPrepared = new CountDownLatch(1);
        try {
            onMain(() -> prepare(view, oldParser, oldPrepared));
            assertTrue(oldPrepared.await(5, TimeUnit.SECONDS));
            onMain(() -> {
                view.resetForPlayback();
                prepare(view, new EmptyParser(), stalePrepared);
                view.releaseForPlaybackEnd();
                view.start(0);
                assertNull("closed View must not resurrect its handler", view.getHandler());
                prepare(newView, new EmptyParser(), freshPrepared);
            });
            assertTrue(oldParser.releasing.await(5, TimeUnit.SECONDS));
            assertFalse(freshPrepared.await(250, TimeUnit.MILLISECONDS));
            oldParser.allowRelease.countDown();
            assertTrue("a different View can open once retirement is complete",
                    freshPrepared.await(5, TimeUnit.SECONDS));
            assertEquals("stale callback must not be delivered", 1, stalePrepared.getCount());
        } finally {
            oldParser.allowRelease.countDown();
            onMain(view::releaseForPlaybackEnd);
            onMain(newView::releaseForPlaybackEnd);
        }
    }

    @Test(timeout = 22000)
    public void stuckRetirementStopsWaitingWithoutStartingAnotherEngine() throws Exception {
        DanmakuView view = makeView();
        SlowParser old = new SlowParser(16);
        CountDownLatch oldPrepared = new CountDownLatch(1);
        CountDownLatch stalePrepared = new CountDownLatch(1);
        CountDownLatch discarded = new CountDownLatch(1);
        EmptyParser pending = new EmptyParser() {
            @Override public void release() {
                discarded.countDown();
                super.release();
            }
        };
        try {
            onMain(() -> prepare(view, old, oldPrepared));
            assertTrue(oldPrepared.await(5, TimeUnit.SECONDS));
            onMain(() -> {
                view.resetForPlayback();
                prepare(view, pending, stalePrepared);
                view.start(0);
            });
            assertTrue(old.releasing.await(5, TimeUnit.SECONDS));
            assertTrue("待启动解析器应该在超时后释放，而不是无期限轮询",
                    discarded.await(9, TimeUnit.SECONDS));
            assertEquals(1, stalePrepared.getCount());
            onMain(() -> {
                view.start(0);
                assertNull("没有显式准备时不可绕过隔离", view.getHandler());
            });
        } finally {
            old.allowRelease.countDown();
            onMain(view::releaseForPlaybackEnd);
        }
    }

    private static DanmakuView makeView() {
        DanmakuView[] result = new DanmakuView[1];
        onMain(() -> {
            DanmakuView view = new DanmakuView(InstrumentationRegistry.getInstrumentation().getTargetContext());
            view.enableDanmakuDrawingCache(false);
            view.layout(0, 0, 220, 160);
            result[0] = view;
        });
        return result[0];
    }

    private static void prepare(DanmakuView view, BaseDanmakuParser parser, CountDownLatch prepared) {
        view.setCallback(new DrawHandler.Callback() {
            @Override public void prepared() { prepared.countDown(); }
            @Override public void updateTimer(DanmakuTimer timer) {}
            @Override public void danmakuShown(BaseDanmaku item) {}
            @Override public void drawingFinished() {}
        });
        view.prepare(parser, DanmakuContext.create());
    }

    private static void onMain(Runnable runnable) {
        InstrumentationRegistry.getInstrumentation().runOnMainSync(runnable);
    }

    private static class EmptyParser extends BaseDanmakuParser {
        @Override protected Danmakus parse() { return new Danmakus(); }
    }

    private static final class SlowParser extends EmptyParser {
        final CountDownLatch releasing = new CountDownLatch(1);
        final CountDownLatch allowRelease = new CountDownLatch(1);
        final AtomicBoolean onMain = new AtomicBoolean();
        final int maxHoldSeconds;

        SlowParser() { this(7); }
        SlowParser(int maxHoldSeconds) { this.maxHoldSeconds = maxHoldSeconds; }

        @Override public void release() {
            onMain.set(Looper.myLooper() == Looper.getMainLooper());
            releasing.countDown();
            try {
                allowRelease.await(maxHoldSeconds, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            super.release();
        }
    }
}
