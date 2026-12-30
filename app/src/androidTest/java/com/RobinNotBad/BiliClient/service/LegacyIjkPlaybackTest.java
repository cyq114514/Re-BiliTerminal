package com.RobinNotBad.BiliClient.service;

import android.app.Activity;
import android.app.Instrumentation;
import android.os.Build;
import android.os.Bundle;
import android.os.SystemClock;

import java.io.BufferedReader;
import java.io.FileReader;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/** Uses platform Instrumentation because the AndroidX runner fails on Dalvik API 19. */
public final class LegacyIjkPlaybackTest extends Instrumentation {
    private Bundle arguments;

    @Override public Activity newActivity(ClassLoader cl, String name, android.content.Intent intent)
            throws InstantiationException, IllegalAccessException, ClassNotFoundException {
        if (arguments != null && arguments.containsKey("musicFixture")
                && name.equals("com.RobinNotBad.BiliClient.activity.music.MusicPlayerActivity")) {
            if(intent!=null&&intent.getBooleanExtra("com.RobinNotBad.BiliClient.test.API28_MUSIC_WARNING_PROBE",false)){
                if(Build.VERSION.SDK_INT!=28||!"round".equals(arguments.getString("musicFixture")))
                    throw new IllegalAccessException("API28 round warning probe only");
                return (Activity)getClass().getClassLoader().loadClass(
                        "com.RobinNotBad.BiliClient.activity.music.Api28MusicWarningProbe$ProbeActivity").newInstance();
            }
            return (Activity)getClass().getClassLoader().loadClass(
                    "com.RobinNotBad.BiliClient.activity.music.MusicDeviceAcceptance$FixturePage").newInstance();
        }
        return super.newActivity(cl, name, intent);
    }

    @Override public void onCreate(Bundle arguments) {
        this.arguments = arguments;
        start();
    }

    @Override public void onStart() {
        Bundle result = new Bundle();
        Object player = null;
        Method release = null;
        java.io.Closeable proxy = null;
        int code = Activity.RESULT_CANCELED;
        try {
            waitForIdleSync(); // Application.attachBaseContext installs the target's secondary DEX files.
            if (arguments.containsKey("liveSync") || "1".equals(arguments.getString("indexedFixture")) || arguments.getString("episodeFixture") != null
                    || arguments.getString("ugcMirrorFixture") != null || arguments.containsKey("musicFixture") || arguments.containsKey("auQueueFixture") || arguments.containsKey("shortTransport")) {
                // The target's MultiDexApplication mounts only the target APK. Dalvik also
                // needs the instrumentation APK's secondary DEX where the pixel probe lives.
                if (Build.VERSION.SDK_INT < 21) {
                    Class<?> multiDex = getTargetContext().getClassLoader().loadClass("androidx.multidex.MultiDex");
                    multiDex.getMethod("installInstrumentation", android.content.Context.class,
                            android.content.Context.class).invoke(null, getContext(), getTargetContext());
                }
                // Resolve only after the test and target DEX files are visible.
                Class<?> audit = getClass().getClassLoader().loadClass(
                        arguments.containsKey("liveSync") ? "com.RobinNotBad.BiliClient.activity.player.LiveSyncProbe" :
                        arguments.containsKey("shortTransport") ? "com.RobinNotBad.BiliClient.ui.ShortVideoLoadDeviceTest" :
                        arguments.containsKey("auQueueFixture") ? "com.RobinNotBad.BiliClient.service.StandaloneQueueDeviceAcceptance" :
                        arguments.containsKey("musicFixture") ? "com.RobinNotBad.BiliClient.activity.music.MusicDeviceAcceptance" :
                        arguments.getString("ugcMirrorFixture") != null ? "com.RobinNotBad.BiliClient.activity.player.UgcMirrorDeviceAcceptance" :
                        arguments.getString("episodeFixture") != null ? "com.RobinNotBad.BiliClient.source.play.EpisodeFrameAcceptance" : "com.RobinNotBad.BiliClient.service.dashqa.FixtureDecoder");
                String evidence = (String) audit.getMethod("run", Instrumentation.class, Bundle.class)
                        .invoke(null, this, arguments);
                result.putString("stream", "\n" + evidence + "\n");
                code = Activity.RESULT_OK;
                return; // finally still finishes the instrumentation exactly once.
            }
            ClassLoader loader = getTargetContext().getClassLoader();
            Class<?> backend = loader.loadClass("com.RobinNotBad.BiliClient.util.IjkBackend");
            String fixture = arguments.getString("kitkatFixture");
            int expectedSdk = Integer.parseInt(arguments.getString("legacyExpectedSdk", "19"));
            if (fixture == null || Build.VERSION.SDK_INT != expectedSdk
                    || !Boolean.TRUE.equals(backend.getMethod("supportsDash").invoke(null))
                    || !Boolean.FALSE.equals(backend.getMethod("dashDefault").invoke(null))) {
                throw new AssertionError("Expected DASH capability, DASH default off and a media fixture");
            }
            String audio = arguments.getString("legacyDashAudio");
            if (audio != null) {
                Class<?> proxyType = loader.loadClass("com.RobinNotBad.BiliClient.service.DashPlaybackProxy");
                proxy = (java.io.Closeable) proxyType.getConstructor(String.class, String.class, long.class)
                        .newInstance(fixture, audio, 15000L);
                fixture = (String) proxyType.getMethod("url").invoke(proxy);
            }
            // Dalvik can pre-resolve direct references against only the primary DEX.
            // Load through the target's now initialized classloader instead.
            player = backend.getMethod("createPlayer").invoke(null);
            verifyNativeBackend();
            Class<?> type = player.getClass();
            release = type.getMethod("release");
            int optionPlayer = type.getField("OPT_CATEGORY_PLAYER").getInt(null);
            int avcodec = type.getField("FFP_PROPV_DECODER_AVCODEC").getInt(null);
            type.getMethod("setOption", int.class, String.class, long.class)
                    .invoke(player, optionPlayer, "mediacodec", 0L);
            CountDownLatch ready = new CountDownLatch(1);
            Class<?> listener = loader.loadClass("tv.danmaku.ijk.media.player.IMediaPlayer$OnPreparedListener");
            Object callback = Proxy.newProxyInstance(loader, new Class<?>[]{listener}, (obj, method, args) -> {
                if ("onPrepared".equals(method.getName())) ready.countDown();
                return null;
            });
            type.getMethod("setOnPreparedListener", listener).invoke(player, callback);
            type.getMethod("setDataSource", String.class).invoke(player, fixture);
            type.getMethod("prepareAsync").invoke(player);
            if (!ready.await(30, TimeUnit.SECONDS) || ((Number) type.getMethod("getVideoWidth").invoke(player)).intValue() <= 0
                    || ((Number) type.getMethod("getVideoDecoder").invoke(player)).intValue() != avcodec) {
                throw new AssertionError("Legacy IJK could not prepare H.264 in software");
            }
            if (proxy != null) {
                Object[] tracks = (Object[]) type.getMethod("getTrackInfo").invoke(player);
                boolean videoTrack = false, audioTrack = false;
                for (Object track : tracks) {
                    int kind = (Integer) track.getClass().getMethod("getTrackType").invoke(track);
                    videoTrack |= kind == 1;
                    audioTrack |= kind == 2;
                }
                if (!videoTrack || !audioTrack) throw new AssertionError("DASH needs both tracks");
            }
            type.getMethod("start").invoke(player);
            final long deadline = SystemClock.elapsedRealtime() + 10000;
            Method clock = type.getMethod("getCurrentPosition");
            long position;
            while ((position = ((Number) clock.invoke(player)).longValue()) < 300
                    && SystemClock.elapsedRealtime() < deadline) {
                SystemClock.sleep(100);
            }
            if (position < 300) throw new AssertionError("Playback clock did not advance: " + position);
            result.putString("stream", "\nPASS: API " + expectedSdk + (proxy == null ? " MP4" : " DASH") + " unified IJK software playback at " + position + "ms\n");
            code = Activity.RESULT_OK;
        } catch (Throwable t) {
            Throwable cause = t;
            while (cause instanceof java.lang.reflect.InvocationTargetException && cause.getCause() != null) {
                cause = cause.getCause();
            }
            android.util.Log.e("LegacyIjkPlaybackTest", "Legacy playback failed", cause);
            result.putString("stream", "\nFAIL: " + cause + "\n");
        } finally {
            if (player != null && release != null) {
                try {
                    release.invoke(player);
                } catch (Exception e) {
                    android.util.Log.e("LegacyIjkPlaybackTest", "Unable to release test player", e);
                }
            }
            if (proxy != null) {
                try {
                    proxy.close();
                } catch (java.io.IOException e) {
                    android.util.Log.e("LegacyIjkPlaybackTest", "Unable to close DASH proxy", e);
                }
            }
            finish(code, result);
        }
    }

    private static void verifyNativeBackend() throws Exception {
        boolean unified = false;
        try (BufferedReader maps = new BufferedReader(new FileReader("/proc/self/maps"))) {
            for (String line; (line = maps.readLine()) != null;) {
                if (line.endsWith("/librbdplayer.so")) throw new AssertionError("Unexpected DASH sidecar loaded on the old Android runtime");
                unified |= line.endsWith("/libijkplayer.so");
            }
        }
        if (!unified) throw new AssertionError("Unified IJK is missing from process mappings");
    }
}

