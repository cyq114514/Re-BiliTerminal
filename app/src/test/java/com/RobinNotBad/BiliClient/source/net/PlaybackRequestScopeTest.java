package com.RobinNotBad.BiliClient.source.net;
import java.io.IOException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import okhttp3.Call;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import org.junit.Test;
import static org.junit.Assert.*;
public class PlaybackRequestScopeTest {
    private Call call() {
        return new OkHttpClient().newCall(new Request.Builder().url("https://fixture.invalid").build());
    }
    @Test public void cancellationReachesActiveCallAndRefusesTheNextHop() throws Exception {
        PlaybackRequestScope scope = new PlaybackRequestScope(5000,false);
        CountDownLatch bound = new CountDownLatch(1), proceed = new CountDownLatch(1);
        Call first = call(), other = call();
        AtomicReference<Throwable> error = new AtomicReference<>();
        Thread worker = new Thread(() -> scope.run(() -> {
            try {
                PlaybackRequestScope.bind(first,10000); bound.countDown();
                assertTrue(proceed.await(3,TimeUnit.SECONDS));
                try { PlaybackRequestScope.bind(call(),5000); fail("closed scope"); }
                catch (java.io.InterruptedIOException expected) {}
            } catch (Throwable t) { error.set(t); }
        }));
        worker.start();
        try {
            assertTrue(bound.await(3, TimeUnit.SECONDS));
            assertTrue(first.timeout().timeoutNanos() <= TimeUnit.SECONDS.toNanos(5));
            PlaybackRequestScope.bind(other,3000); scope.cancel();
            assertTrue(first.isCanceled()); assertFalse(other.isCanceled());
        } finally { proceed.countDown(); worker.join(4000); }
        assertFalse(worker.isAlive()); assertNull(error.get());
    }
    @Test public void expiredScopeAndSpeculationFlagAreWorkerLocal() {
        PlaybackRequestScope scope = new PlaybackRequestScope(0,true);
        scope.run(() -> { assertTrue(PlaybackRequestScope.metadataOnly());
            try { PlaybackRequestScope.bind(call(),0); fail("expired scope"); }
            catch (IOException expected) {}
        });
        assertFalse(PlaybackRequestScope.metadataOnly());
    }
}
