package com.RobinNotBad.BiliClient.service.dashqa;

import android.app.Activity;
import android.app.Instrumentation;
import android.content.Intent;
import android.os.SystemClock;

import java.io.Closeable;
import java.io.File;
import java.io.InputStream;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import okhttp3.ConnectionPool;
import okhttp3.OkHttpClient;
import tv.danmaku.ijk.media.player.IjkMediaPlayer;

/** Only the existing ephemeral fixture CA is trusted. Exercise the production owners on the UI looper. */
final class LegacyProxyExitCheck {
    private LegacyProxyExitCheck() {}

    private interface Checked { void run() throws Exception; }

    private static void onMain(Instrumentation inst, Checked step) throws Exception {
        AtomicReference<Throwable> failure = new AtomicReference<>();
        inst.runOnMainSync(() -> {
            try { step.run(); } catch (Throwable t) { failure.set(t); }
        });
        if (failure.get() != null) throw new AssertionError("release callback failed", failure.get());
    }

    private static Field field(Object owner, String name) throws Exception {
        Field f = owner.getClass().getDeclaredField(name);
        f.setAccessible(true);
        return f;
    }

    private static void require(boolean ok, String what) {
        if (!ok) throw new AssertionError(what);
    }

    private static void warm(String loop, ConnectionPool pool) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(loop).openConnection();
        c.setRequestProperty("Range", "bytes=0-7");
        c.setConnectTimeout(5000);
        c.setReadTimeout(5000);
        try {
            require(c.getResponseCode() == 206, "fixture range");
            try (InputStream in = c.getInputStream()) {
                for (int i = 0; i < 8; i++) require(in.read() >= 0, "fixture eof");
                require(in.read() == -1, "fixture range too long");
            }
        } finally { c.disconnect(); }
        long end = SystemClock.elapsedRealtime() + 3000;
        while (pool.idleConnectionCount() == 0 && SystemClock.elapsedRealtime() < end)
            SystemClock.sleep(10);
        require(pool.idleConnectionCount() > 0, "exit must exercise a pooled real TLS connection");
    }

    static void run(Instrumentation inst, OkHttpClient fixture, String prefix) throws Exception {
        ClassLoader loader = inst.getTargetContext().getClassLoader();
        Class<?> type = loader.loadClass("com.RobinNotBad.BiliClient.service.DashPlaybackProxy");
        for (String action : new String[]{"finish", "replace", "onError"}) {
            ConnectionPool pool = new ConnectionPool();
            try (Closeable proxy = (Closeable) type.getConstructor(String.class, String.class, long.class)
                    .newInstance(prefix+"video.mp4", null, 12000L)) {
                field(proxy, "client").set(proxy, fixture.newBuilder().connectionPool(pool).build());
                String loop = (String) type.getMethod("url").invoke(proxy);
                if ("finish".equals(action)) {
                    Intent intent = new Intent().setClassName(inst.getTargetContext(),
                            "com.RobinNotBad.BiliClient.activity.player.PlayerActivity")
                            .putExtra("url", loop).putExtra("title", "本地退出测试")
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    Activity page = inst.startActivitySync(intent);
                    try {
                        long end = SystemClock.elapsedRealtime() + 10000;
                        boolean[] ready = {false};
                        do {
                            onMain(inst, () -> ready[0] = field(page, "ijkPlayer").get(page) != null);
                            if (!ready[0]) SystemClock.sleep(20);
                        } while (!ready[0] && SystemClock.elapsedRealtime() < end);
                        require(ready[0], "player was never created");
                        warm(loop, pool);
                        onMain(inst, () -> {
                            Field owner = field(page, "dashProxy");
                            require(owner.get(page) == null, "unexpected nested proxy");
                            owner.set(page, proxy);
                            page.finish();
                            require(page.isFinishing() && owner.get(page) == null, "finish did not retire proxy");
                        });
                    } finally { if (!page.isFinishing()) inst.runOnMainSync(page::finish); }
                } else {
                    warm(loop, pool);
                    Object[] state = {null};
                    onMain(inst, () -> {
                        Class<?> fc = loader.loadClass("com.RobinNotBad.BiliClient.activity.video.shortvideo.ShortVideoFeedFragment");
                        Class<?> ic = loader.loadClass("com.RobinNotBad.BiliClient.model.ShortVideoItem");
                        Object fragment = fc.getConstructor().newInstance();
                        state[0] = fragment;
                        Object item = ic.getConstructor().newInstance();
                        ic.getField("videoUrl").set(item, loop);
                        ((List) field(fragment, "items").get(fragment)).add(item);
                        field(fragment, "currentIndex").setInt(fragment, 0);
                        field(fragment, "activeProxy").set(fragment, proxy);
                        if ("replace".equals(action)) {
                            field(fragment, "surfaceReady").setBoolean(fragment, true);
                            Method m = fc.getDeclaredMethod("startPlayback", ic, int.class);
                            m.setAccessible(true);
                            m.invoke(fragment, item, 0);
                            // Don't start another player on this intentionally unmounted feed.
                            field(fragment, "destroyed").setBoolean(fragment, true);
                        } else {
                            // A missing *local fixture* makes IJK deliver its real asynchronous
                            // MEDIA_ERROR through EventHandler -> bound onError -> onAttemptFailed.
                            // This unmounted owner must stop on the native callback rather
                            // than scheduling a new decoder. Consume the actual retry plan.
                            Object plan = field(fragment, "attempts").get(fragment);
                            Method advance = plan.getClass().getDeclaredMethod("advance",boolean.class,int.class);
                            advance.setAccessible(true);
                            int passes = 0;
                            while (Boolean.TRUE.equals(advance.invoke(plan,false,1))) {
                                require(++passes < 4,"unbounded one-candidate startup retry plan");
                            }
                            IjkMediaPlayer player = (IjkMediaPlayer) loader.loadClass(
                                    "com.RobinNotBad.BiliClient.util.IjkBackend").getMethod("createPlayer").invoke(null);
                            field(fragment, "player").set(fragment, player);
                            Method bind = fc.getDeclaredMethod("bindPlayerListeners", IjkMediaPlayer.class, int.class);
                            bind.setAccessible(true);
                            bind.invoke(fragment, player, 0);
                            File missing = new File(inst.getTargetContext().getCacheDir(), "qa-missing-legacy-dash-source.mp4");
                            require(!missing.exists(), "invalid error fixture");
                            player.setDataSource(missing.getAbsolutePath());
                            player.prepareAsync();
                        }
                    });
                    long end = SystemClock.elapsedRealtime() + 6000;
                    boolean[] dropped = {false};
                    do {
                        onMain(inst, () -> dropped[0] = field(state[0], "activeProxy").get(state[0]) == null);
                        if (!dropped[0]) SystemClock.sleep(20);
                    } while (!dropped[0] && SystemClock.elapsedRealtime() < end);
                    require(dropped[0], action + " did not retire proxy");
                    if ("onError".equals(action)) {
                        // Observe beyond the 400 ms retry delay; no replacement player or relay.
                        long quietEnd = SystemClock.elapsedRealtime() + 700;
                        do {
                            onMain(inst, () -> require(field(state[0], "player").get(state[0]) == null
                                    && field(state[0], "activeProxy").get(state[0]) == null,
                                    "terminal native error unexpectedly opened another player or relay"));
                            SystemClock.sleep(40);
                        } while (SystemClock.elapsedRealtime() < quietEnd);
                    }
                }
                onMain(inst, proxy::close); // idempotent, even during asynchronous teardown
                long end = SystemClock.elapsedRealtime() + 4000;
                while (pool.connectionCount() != 0 && SystemClock.elapsedRealtime() < end)
                    SystemClock.sleep(10);
                require(pool.connectionCount() == 0, action + " retained connections");
            }
        }
    }
}
