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

    @Override public void onCreate(Bundle arguments) {
        this.arguments = arguments;
        start();
    }

    @Override public void onStart() {
        Bundle result = new Bundle();
        Object player = null;
        Method release = null;
        int code = Activity.RESULT_CANCELED;
        try {
            waitForIdleSync(); // Application.attachBaseContext installs the target's secondary DEX files.
            ClassLoader loader = getTargetContext().getClassLoader();
            Class<?> config = loader.loadClass("com.RobinNotBad.BiliClient.BuildConfig");
            Class<?> backend = loader.loadClass("com.RobinNotBad.BiliClient.util.IjkBackend");
            String fixture = arguments.getString("kitkatFixture");
            int expectedSdk = Integer.parseInt(arguments.getString("legacyExpectedSdk", "19"));
            boolean unified = config.getField("IJK_API19_CANDIDATE").getBoolean(null);
            if (fixture == null || Build.VERSION.SDK_INT != expectedSdk
                    || !(unified || config.getField("IJK_DASH_DUAL").getBoolean(null))
                    || Boolean.TRUE.equals(backend.getMethod("supportsDash").invoke(null))) {
                throw new AssertionError("Expected the chosen old Android SDK, a test candidate and a media fixture");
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
            type.getMethod("start").invoke(player);
            final long deadline = SystemClock.elapsedRealtime() + 10000;
            Method clock = type.getMethod("getCurrentPosition");
            long position;
            while ((position = ((Number) clock.invoke(player)).longValue()) < 300
                    && SystemClock.elapsedRealtime() < deadline) {
                SystemClock.sleep(100);
            }
            if (position < 300) throw new AssertionError("Playback clock did not advance: " + position);
            result.putString("stream", "\nPASS: API " + expectedSdk + (unified ? " unified" : " legacy") + " IJK software playback at " + position + "ms\n");
            code = Activity.RESULT_OK;
        } catch (Throwable t) {
            android.util.Log.e("LegacyIjkPlaybackTest", "KitKat playback failed", t);
            result.putString("stream", "\nFAIL: " + t + "\n");
        } finally {
            if (player != null && release != null) {
                try {
                    release.invoke(player);
                } catch (Exception e) {
                    android.util.Log.e("LegacyIjkPlaybackTest", "Unable to release test player", e);
                }
            }
            finish(code, result);
        }
    }

    private static void verifyNativeBackend() throws Exception {
        boolean old = false;
        try (BufferedReader maps = new BufferedReader(new FileReader("/proc/self/maps"))) {
            for (String line; (line = maps.readLine()) != null;) {
                if (line.endsWith("/librbdplayer.so")) throw new AssertionError("New IJK loaded on KitKat");
                old |= line.endsWith("/libijkplayer.so");
            }
        }
        if (!old) throw new AssertionError("Original IJK is missing from process mappings");
    }
}
