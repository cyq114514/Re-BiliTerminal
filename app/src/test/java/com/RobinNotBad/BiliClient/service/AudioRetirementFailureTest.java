package com.RobinNotBad.BiliClient.service;

import com.RobinNotBad.BiliClient.util.IjkBackend;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.Implements;
import org.robolectric.annotation.Implementation;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.atomic.AtomicInteger;

import tv.danmaku.ijk.media.player.IjkLibLoader;
import tv.danmaku.ijk.media.player.IjkMediaPlayer;

import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@Config(manifest = Config.NONE, sdk = 33, instrumentedPackages = "tv.danmaku.ijk.media.player",
        shadows = AudioRetirementFailureTest.FailingIjk.class)
public class AudioRetirementFailureTest {
    @Test public void nativeReleaseExceptionIsNotAProofOfRetirement() throws Exception {
        FailingIjk.releases.set(0);
        IjkMediaPlayer nativePlayer = IjkBackend.createPlayer();
        CountDownLatch complete = new CountDownLatch(1);
        AtomicReference<Boolean> released = new AtomicReference<>();
        AtomicReference<Thread> callbackThread = new AtomicReference<>();
        AudioPlayerService.retireWithCompletion(nativePlayer, proof -> {
            released.set(proof);
            callbackThread.set(Thread.currentThread());
            complete.countDown();
        });
        assertTrue(complete.await(5, TimeUnit.SECONDS));
        assertEquals(1, FailingIjk.releases.get());
        assertEquals(Boolean.FALSE, released.get());
        assertNotSame(Thread.currentThread(), callbackThread.get());
    }

    @Implements(value = IjkMediaPlayer.class, isInAndroidSdk = false)
    public static class FailingIjk {
        static final AtomicInteger releases = new AtomicInteger();
        @Implementation protected void __constructor__() {}
        @Implementation protected void __constructor__(IjkLibLoader ignored) {}
        @Implementation protected void stop() {}
        @Implementation protected void release() {
            releases.incrementAndGet();
            throw new IllegalStateException("synthetic uncertain JNI retirement");
        }
    }
}
