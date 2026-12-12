package com.RobinNotBad.BiliClient.service;

import com.RobinNotBad.BiliClient.util.NetworkCallScope;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import okhttp3.Call;
import okhttp3.OkHttpClient;
import okhttp3.Request;

import static org.junit.Assert.*;

public class LatestAudioWorkTest {
    @Test
    public void changingTrackDiscardsAllButTheLatestQueuedItemAndCancelsCurrentHttp() throws Exception {
        ThreadPoolExecutor executor = LatestAudioWork.executor("audio-test", 1, 2);
        LatestAudioWork work = new LatestAudioWork(executor);
        CountDownLatch running = new CountDownLatch(1);
        CountDownLatch letFirstFinish = new CountDownLatch(1);
        CountDownLatch newestFinished = new CountDownLatch(1);
        List<Integer> executed = Collections.synchronizedList(new ArrayList<>());
        AtomicReference<Call> call = new AtomicReference<>();
        OkHttpClient client = new OkHttpClient();
        Request request = new Request.Builder().url("https://example.invalid/audio").build();
        try {
            work.submit(scope -> {
                executed.add(0);
                call.set(scope.newCall(client, request));
                running.countDown();
                // Simulate a worker briefly still unwinding after its HTTP call was cancelled.
                long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
                while (System.nanoTime() < end && letFirstFinish.getCount() > 0) {
                    try {
                        letFirstFinish.await(50, TimeUnit.MILLISECONDS);
                    } catch (InterruptedException ignored) {
                    }
                }
            });
            assertTrue(running.await(3, TimeUnit.SECONDS));
            for (int i = 1; i < 100; i++) {
                final int track = i;
                work.submit(scope -> {
                    executed.add(track);
                    if (track == 99) newestFinished.countDown();
                });
                assertTrue(executor.getQueue().size() <= 1);
            }
            assertTrue("The actual OkHttp Call is cancelled without sending it", call.get().isCanceled());
            letFirstFinish.countDown();
            assertTrue(newestFinished.await(3, TimeUnit.SECONDS));
            assertEquals(Arrays.asList(0, 99), executed);
        } finally {
            letFirstFinish.countDown();
            work.cancel();
            executor.shutdownNow();
        }
    }

    @Test
    public void cancellationOnlyTargetsCallsInTheSelectedScope() {
        NetworkCallScope scope = new NetworkCallScope();
        OkHttpClient client = new OkHttpClient();
        Request request = new Request.Builder().url("https://example.invalid/never-sent").build();
        Call owned = scope.newCall(client, request);
        Call unrelated = client.newCall(request);
        scope.cancel();
        assertTrue(owned.isCanceled());
        assertFalse(unrelated.isCanceled());
        assertTrue("Late registrations are immediately cancelled", scope.newCall(client, request).isCanceled());
    }
}
