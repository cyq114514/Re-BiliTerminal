package com.RobinNotBad.BiliClient.service;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;

import com.RobinNotBad.BiliClient.BiliTerminal;
import com.RobinNotBad.BiliClient.model.AudioQueue;
import com.RobinNotBad.BiliClient.model.VideoCard;
import com.RobinNotBad.BiliClient.util.SharedPreferencesUtil;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.util.ReflectionHelpers;
import org.robolectric.util.ReflectionHelpers.ClassParameter;

import java.util.Collections;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.TimeUnit;

import static org.junit.Assert.*;

/** Real service source issuance and release queue; synthetic URLs, ShadowIjk, no media network. */
@RunWith(RobolectricTestRunner.class)
@Config(manifest = Config.NONE, sdk = 33, instrumentedPackages = "tv.danmaku.ijk.media.player",
        shadows = AudioPlayerSetupReleaseTest.ShadowIjk.class)
public class AudioPlayerCacheOwnershipTest {
    @Test public void oldNativeRetirementDoesNotDropNewSameCidSource() throws Exception {
        Context app = RuntimeEnvironment.getApplication();
        Context previousContext = BiliTerminal.context;
        SharedPreferences previousPrefs = SharedPreferencesUtil.sharedPreferences;
        SharedPreferences prefs = app.getSharedPreferences("audio-owner-fixture", 0);
        prefs.edit().clear().putBoolean(SharedPreferencesUtil.AUDIO_FAST_LOAD, true).commit();
        BiliTerminal.context = app;
        SharedPreferencesUtil.sharedPreferences = prefs;
        AudioCacheProxy priorProxy = ReflectionHelpers.getStaticField(AudioCacheProxy.class, "instance");
        ReflectionHelpers.setStaticField(AudioCacheProxy.class, "instance", null);

        AudioPlayerSetupReleaseTest.ShadowIjk.created.clear();
        AudioPlayerSetupReleaseTest.ShadowIjk.released.clear();
        AudioPlayerService service = Robolectric.buildService(AudioPlayerService.class).get();
        ReflectionHelpers.setField(service, "mainHandler", new Handler(Looper.getMainLooper()));

        ExecutorService ops = ReflectionHelpers.getStaticField(AudioPlayerService.class, "AUDIO_OPS");
        CountDownLatch entered = new CountDownLatch(1), unblock = new CountDownLatch(1);
        ops.execute(() -> {
            entered.countDown();
            try { unblock.await(8, TimeUnit.SECONDS); }
            catch (InterruptedException interrupted) { Thread.currentThread().interrupt(); }
        });
        try {
            assertTrue(entered.await(5, TimeUnit.SECONDS));
            VideoCard item = new VideoCard();
            item.aid = 9876501L;
            item.cid = 9876502L;
            AudioQueue.get().setQueue(Collections.singletonList(item), -1, "", "");
            prepare(service, item, "https://fixture.invalid/old");
            AudioCacheProxy.PlaybackSource old = ReflectionHelpers.getField(service, "cachePlaybackSource");
            assertNotNull(old);
            prepare(service, item, "https://fixture.invalid/replacement");
            AudioCacheProxy.PlaybackSource next = ReflectionHelpers.getField(service, "cachePlaybackSource");
            assertNotNull(next);
            assertNotSame(old, next);
            assertNotEquals(old.url(), next.url());
            // The old native instance has been detached but AUDIO_OPS cannot retire it yet.
            try (AudioCacheOwnership.Lease stillOwned = old.requestUse()) {
                assertNotNull("old native source still owns its Range route until release", stillOwned);
            }
            assertEquals(0, AudioPlayerSetupReleaseTest.ShadowIjk.released.size());
            unblock.countDown();
            ops.submit(() -> {}).get(5, TimeUnit.SECONDS);
            assertNull("old source invalid after its own native release", old.requestUse());
            try (AudioCacheOwnership.Lease current = next.requestUse()) {
                assertNotNull("new same-cid generation survived stale retire", current);
            }
            assertSame(next, ReflectionHelpers.getField(service, "cachePlaybackSource"));
            ReflectionHelpers.callInstanceMethod(service, "releasePlayer");
            ops.submit(() -> {}).get(5, TimeUnit.SECONDS);
            assertNull(next.requestUse());
        } finally {
            unblock.countDown();
            ReflectionHelpers.callInstanceMethod(service, "releasePlayer");
            ops.submit(() -> {}).get(5, TimeUnit.SECONDS);
            AudioCacheProxy proxy = ReflectionHelpers.getStaticField(AudioCacheProxy.class, "instance");
            if (proxy != null) proxy.release();
            ReflectionHelpers.setStaticField(AudioCacheProxy.class, "instance", priorProxy);
            AudioQueue.get().clear();
            SharedPreferencesUtil.sharedPreferences = previousPrefs;
            BiliTerminal.context = previousContext;
        }
    }

    private static void prepare(AudioPlayerService service, VideoCard item, String url) {
        ReflectionHelpers.callInstanceMethod(service, "prepareAndPlay",
                ClassParameter.from(List.class, Collections.singletonList(url)),
                ClassParameter.from(VideoCard.class, item),
                ClassParameter.from(boolean.class, false),
                ClassParameter.from(int.class, 0));
    }
}
