package com.RobinNotBad.BiliClient.service;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;

import com.RobinNotBad.BiliClient.BiliTerminal;
import com.RobinNotBad.BiliClient.model.VideoCard;
import com.RobinNotBad.BiliClient.model.AudioQueue;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.Implementation;
import org.robolectric.annotation.Implements;
import org.robolectric.annotation.RealObject;
import org.robolectric.shadows.ShadowLog;
import org.robolectric.shadows.ShadowToast;
import org.robolectric.util.ReflectionHelpers;
import org.robolectric.util.ReflectionHelpers.ClassParameter;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.TimeUnit;

import tv.danmaku.ijk.media.player.IjkLibLoader;
import tv.danmaku.ijk.media.player.IjkMediaPlayer;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.assertNotSame;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.robolectric.Shadows.shadowOf;

@RunWith(RobolectricTestRunner.class)
@Config(manifest = Config.NONE, sdk = 33,
        instrumentedPackages = "tv.danmaku.ijk.media.player",
        shadows = AudioPlayerSetupReleaseTest.ShadowIjk.class)
public class AudioPlayerSetupReleaseTest {
    @Test public void failedSetupReleasesOnceOffMainAndNextLineKeepsItsOwnPlayer() throws Exception {
        ShadowIjk.created.clear();
        ShadowIjk.released.clear();
        ShadowIjk.releaseThreads.clear();
        AudioPlayerService service = Robolectric.buildService(AudioPlayerService.class).get();
        ReflectionHelpers.setField(service, "mainHandler", new Handler(Looper.getMainLooper()));

        try {
            // URLs are fixture labels; the Ijk shadow never opens a connection.
            ReflectionHelpers.callInstanceMethod(service, "prepareAndPlay",
                    ClassParameter.from(List.class, Arrays.asList("https://first.invalid/audio",
                            "https://second.invalid/audio")),
                    ClassParameter.from(VideoCard.class, ownFixture()),
                    ClassParameter.from(boolean.class, false), ClassParameter.from(int.class, 0));
            drainReleases();

            assertEquals(ShadowLog.getLogs().toString(), 2, ShadowIjk.created.size());
            assertEquals(Arrays.asList(ShadowIjk.created.get(0)), ShadowIjk.released);
            assertNotSame(Thread.currentThread(), ShadowIjk.releaseThreads.get(0));
            IjkMediaPlayer replacement = ShadowIjk.created.get(1);
            assertSame(replacement, ReflectionHelpers.getField(service, "player"));
            assertSame(replacement, ReflectionHelpers.getField(service, "currentPlayer"));
        } finally {
            ReflectionHelpers.callInstanceMethod(service, "releasePlayer");
            drainReleases();
            AudioQueue.get().clear();
        }
        assertEquals(ShadowIjk.created, ShadowIjk.released);
        assertNull(ReflectionHelpers.getField(service, "player"));
        assertNull(ReflectionHelpers.getField(service, "currentPlayer"));
    }

    @Test public void coldOfflinePrepareCanFinishAfterThreeSeconds() throws Exception {
        ShadowIjk.created.clear();
        AudioPlayerService service = Robolectric.buildService(AudioPlayerService.class).get();
        ReflectionHelpers.setField(service, "mainHandler", new Handler(Looper.getMainLooper()));
        try {
            IjkMediaPlayer localPlayer = prepareOfflineFixture(service);
            shadowOf(Looper.getMainLooper()).idleFor(4, TimeUnit.SECONDS);
            assertSame(localPlayer, ReflectionHelpers.getField(service, "player"));

            ReflectionHelpers.callInstanceMethod(localPlayer, "notifyOnPrepared");
            shadowOf(Looper.getMainLooper()).idleFor(5, TimeUnit.SECONDS);
            assertSame(localPlayer, ReflectionHelpers.getField(service, "player"));
            assertTrue(ReflectionHelpers.<Boolean>getField(service, "prepared"));
            assertNull(ReflectionHelpers.getField(service, "startupWatchdog"));
        } finally {
            ReflectionHelpers.callInstanceMethod(service, "releasePlayer");
            drainReleases();
            AudioQueue.get().clear();
        }
    }

    @Test public void coldOfflinePrepareStillTimesOutWithoutReportingQueueBoundary() throws Exception {
        ShadowIjk.created.clear();
        Context previousContext = BiliTerminal.context;
        BiliTerminal.context = RuntimeEnvironment.getApplication();
        AudioPlayerService service = Robolectric.buildService(AudioPlayerService.class).get();
        ReflectionHelpers.setField(service, "mainHandler", new Handler(Looper.getMainLooper()));

        try {
            IjkMediaPlayer localPlayer = prepareOfflineFixture(service);

            shadowOf(Looper.getMainLooper()).idleFor(4, TimeUnit.SECONDS);
            assertSame(localPlayer, ReflectionHelpers.getField(service, "player"));

            shadowOf(Looper.getMainLooper()).idleFor(4, TimeUnit.SECONDS);
            assertNull(ReflectionHelpers.getField(service, "player"));
            assertEquals("音频加载超时，已停止", ShadowToast.getTextOfLatestToast());
        } finally {
            BiliTerminal.context = previousContext;
            ReflectionHelpers.callInstanceMethod(service, "releasePlayer");
            drainReleases();
            AudioQueue.get().clear();
        }
    }

    @Test public void savedZeroGainIsAppliedToReplacementBeforeExplicitStart() throws Exception {
        ShadowIjk.created.clear(); ShadowIjk.events.clear();
        AudioPlayerService service = Robolectric.buildService(AudioPlayerService.class).get();
        ReflectionHelpers.setField(service, "mainHandler", new Handler(Looper.getMainLooper()));
        android.content.SharedPreferences prefs=RuntimeEnvironment.getApplication().getSharedPreferences("gain-fixture",0);
        prefs.edit().putFloat("player_volume_gain",0f).commit();
        android.content.SharedPreferences before=ReflectionHelpers.getStaticField(com.RobinNotBad.BiliClient.util.SharedPreferencesUtil.class,"sharedPreferences");
        ReflectionHelpers.setStaticField(com.RobinNotBad.BiliClient.util.SharedPreferencesUtil.class,"sharedPreferences",prefs);
        try {
            IjkMediaPlayer first=prepareOfflineFixture(service);
            // Replace before preparation: stale callbacks must not apply gain or start old JNI.
            ReflectionHelpers.callInstanceMethod(service, "prepareAndPlay",
                    ClassParameter.from(List.class, Collections.singletonList("/fixture/second.mp4")),
                    ClassParameter.from(VideoCard.class,ownFixture()),ClassParameter.from(boolean.class,true),ClassParameter.from(int.class,0));
            IjkMediaPlayer second=ShadowIjk.created.get(1);
            ReflectionHelpers.callInstanceMethod(first,"notifyOnPrepared");
            ReflectionHelpers.callInstanceMethod(second,"notifyOnPrepared");
            shadowOf(Looper.getMainLooper()).idle();
            assertEquals(Arrays.asList("auto:0","auto:0","gain:0.0","start"),ShadowIjk.events);
            assertSame(second, ReflectionHelpers.getField(service,"player"));
        } finally {
            ReflectionHelpers.callInstanceMethod(service,"releasePlayer"); drainReleases();
            ReflectionHelpers.setStaticField(com.RobinNotBad.BiliClient.util.SharedPreferencesUtil.class,"sharedPreferences",before);
            AudioQueue.get().clear();
        }
    }

    private static VideoCard ownFixture() {
        VideoCard card = new VideoCard();
        card.aid = 1;
        AudioQueue.get().setQueue(Collections.singletonList(card), -1, "", "");
        return card;
    }
    private static IjkMediaPlayer prepareOfflineFixture(AudioPlayerService service) {
        ReflectionHelpers.callInstanceMethod(service, "prepareAndPlay",
                ClassParameter.from(List.class, Collections.singletonList("/fixture/video.mp4")),
                ClassParameter.from(VideoCard.class, ownFixture()),
                ClassParameter.from(boolean.class, true), ClassParameter.from(int.class, 0));
        return ShadowIjk.created.get(0);
    }

    private static void drainReleases() throws Exception {
        ExecutorService ops = ReflectionHelpers.getStaticField(AudioPlayerService.class, "AUDIO_OPS");
        ops.submit(() -> {}).get(5, TimeUnit.SECONDS);
    }

    @Implements(value = IjkMediaPlayer.class, isInAndroidSdk = false)
    public static class ShadowIjk {
        static final List<IjkMediaPlayer> created = new ArrayList<>();
        static final List<String> events = new ArrayList<>();
        static final List<IjkMediaPlayer> released = new ArrayList<>();
        static final List<Thread> releaseThreads = new ArrayList<>();

        @RealObject private IjkMediaPlayer original;
        private boolean first;
        private boolean local;

        @Implementation protected void __constructor__() {
            first = created.isEmpty();
            created.add(original);
        }

        @Implementation protected void __constructor__(IjkLibLoader ignored) {}

        @Implementation protected void setOption(int category, String name, long value) {
            if ("start-on-prepared".equals(name)) events.add("auto:"+value);
        }
        @Implementation protected void setVolume(float left, float right) {
            assertEquals(left,right,0f);events.add("gain:"+left);
        }
        @Implementation protected void setOption(int category, String name, String value) {}
        @Implementation protected void setDataSource(String source, Map<String, String> headers) {}
        @Implementation protected void setDataSource(String source) { local = true; }
        @Implementation protected void prepareAsync() {
            if (first && !local) throw new IllegalStateException("test: prepare rejected before callbacks");
        }
        @Implementation protected long getDuration() { return 10_000L; }
        @Implementation protected void start() { events.add("start"); }
        @Implementation protected void stop() {
            if (first && !local) throw new IllegalStateException("test: cannot stop an unprepared player");
        }
        @Implementation protected void release() {
            releaseThreads.add(Thread.currentThread());
            released.add(original);
        }
    }
}
