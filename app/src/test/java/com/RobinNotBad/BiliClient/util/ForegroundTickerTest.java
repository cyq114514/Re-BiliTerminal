package com.RobinNotBad.BiliClient.util;

import org.junit.Test;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import static org.junit.Assert.*;

public class ForegroundTickerTest {
    @Test public void stoppedPageHasNoTasksAndAStaleCallbackDoesNoWork() {
        FakeScheduler scheduler = new FakeScheduler();
        AtomicInteger polls = new AtomicInteger();
        ForegroundTicker ticker = new ForegroundTicker(scheduler, 15000, polls::incrementAndGet);
        ticker.start(false);
        ticker.start(true);
        assertEquals(1, scheduler.callbacks.size());
        assertEquals(15000, scheduler.delay);
        Runnable stale = scheduler.callbacks.get(0);
        ticker.stop();
        assertTrue(scheduler.callbacks.isEmpty());
        stale.run();
        assertEquals(0, polls.get());
        assertTrue(scheduler.callbacks.isEmpty());

        ticker.start(true);
        assertEquals(0, scheduler.delay);
        scheduler.fire();
        assertEquals(1, polls.get());
        assertEquals(15000, scheduler.delay);
        assertEquals(1, scheduler.callbacks.size());
    }

    private static final class FakeScheduler implements ForegroundTicker.Scheduler {
        final List<Runnable> callbacks = new ArrayList<>();
        long delay;
        @Override public void post(Runnable callback, long delay) {
            callbacks.add(callback);
            this.delay = delay;
        }
        @Override public void remove(Runnable callback) { callbacks.remove(callback); }
        void fire() { callbacks.remove(0).run(); }
    }
}
