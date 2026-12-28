package com.RobinNotBad.BiliClient.service;

import android.app.Instrumentation;
import android.content.Context;
import android.content.ContextWrapper;
import android.content.SharedPreferences;
import android.content.pm.ApplicationInfo;
import android.os.Build;
import android.os.SystemClock;
import android.util.Log;

import com.RobinNotBad.BiliClient.ui.AudioCacheBudgetUiAcceptance;
import com.RobinNotBad.BiliClient.util.AudioCacheBudget;
import com.RobinNotBad.BiliClient.util.IjkBackend;
import com.RobinNotBad.BiliClient.util.NetWorkUtil;
import com.RobinNotBad.BiliClient.util.NetworkCallScope;
import com.RobinNotBad.BiliClient.util.SharedPreferencesUtil;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.lang.reflect.Field;
import java.net.HttpURLConnection;
import java.net.InetAddress;
import java.net.URL;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import okhttp3.OkHttpClient;
import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.MockWebServer;
import okhttp3.mockwebserver.RecordedRequest;
import okio.Buffer;
import tv.danmaku.ijk.media.player.IjkMediaPlayer;

/** Explicit setting -> actual subsequent safe cache maintenance -> actual IJK playback. */
public final class AudioCacheBudgetDeviceAcceptance {
    private static final long IDLE = 9902001L, ACTIVE = 9902002L, BASE_TRIGGER = 9902003L,
            RANGE = 9902004L, PREFETCH = 9902005L, LOW_TRIGGER = 9902006L;
    private static final long SPARSE = 20L * 1024 * 1024;

    static void run(Instrumentation inst, boolean round) throws Exception {
        Context target = inst.getTargetContext();
        SharedPreferences prefs = target.getSharedPreferences("default", Context.MODE_PRIVATE);
        require("com.RobinNotBad.BiliClient.re.test".equals(target.getPackageName())
                && prefs == SharedPreferencesUtil.getSharedPreferences() && prefs.getLong("mid", 0) == 0,
                "signed-out disposable budget fixture");
        Object oldBudget = prefs.getAll().get(SharedPreferencesUtil.CACHE_AUDIO_LIMIT);
        Object oldFast = prefs.getAll().get(SharedPreferencesUtil.AUDIO_FAST_LOAD);
        try {
            require(prefs.edit().remove(SharedPreferencesUtil.CACHE_AUDIO_LIMIT)
                    .putBoolean(SharedPreferencesUtil.AUDIO_FAST_LOAD, true).commit(), "default budget fixture");
            if (round) AudioCacheBudgetUiAcceptance.run(inst, true);
            else runSquare(inst, target, prefs);
        } finally {
            SharedPreferences.Editor restore = prefs.edit();
            restore(restore, SharedPreferencesUtil.CACHE_AUDIO_LIMIT, oldBudget);
            restore(restore, SharedPreferencesUtil.AUDIO_FAST_LOAD, oldFast);
            require(restore.commit(), "restore only budget fixture preferences");
        }
    }

    private static void runSquare(Instrumentation inst, Context target, SharedPreferences prefs) throws Exception {
        File data = new File(target.getCacheDir(), "audio-budget-fixture-" + System.nanoTime());
        File cache = new File(data, "cache");
        File dir = new File(cache, AudioCachePaths.DIRECTORY);
        require(dir.mkdirs(), "isolated test cache");
        Context fixture = new ContextWrapper(target) {
            @Override public Context getApplicationContext() { return this; }
            @Override public File getCacheDir() { return cache; }
            @Override public ApplicationInfo getApplicationInfo() {
                ApplicationInfo info = new ApplicationInfo(super.getApplicationInfo());
                info.dataDir = data.getAbsolutePath();
                return info;
            }
        };

        Field instance = AudioCacheProxy.class.getDeclaredField("instance");
        instance.setAccessible(true);
        AudioCacheProxy prior = (AudioCacheProxy) instance.get(null);
        Field network = NetWorkUtil.class.getDeclaredField("INSTANCE");
        network.setAccessible(true);
        @SuppressWarnings("unchecked") AtomicReference<OkHttpClient> slot = (AtomicReference<OkHttpClient>) network.get(null);
        OkHttpClient saved = slot.getAndSet(new OkHttpClient.Builder().proxy(java.net.Proxy.NO_PROXY)
                .addInterceptor(chain -> {
                    String host = chain.request().url().host();
                    if (!"127.0.0.1".equals(host) && !"localhost".equals(host))
                        throw new IOException("budget fixture forbids external network");
                    return chain.proceed(chain.request());
                }).build());
        instance.set(null, null);
        Field executorField = AudioPlayerService.class.getDeclaredField("AUDIO_OPS");
        executorField.setAccessible(true);
        ExecutorService nativeOps = (ExecutorService) executorField.get(null);

        Buffer content = new Buffer();
        try (FileInputStream input = new FileInputStream(new File(target.getFilesDir(), "au-qa.m4a"))) {
            content.readFrom(input);
        }
        byte[] bytes = content.readByteArray();
        require(bytes.length > 4, "real generated media fixture");
        Gate rangeGate = new Gate("/budget-range"), prefetchGate = new Gate("/budget-prefetch");
        AtomicInteger credentials = new AtomicInteger(), replayRequests = new AtomicInteger();
        List<AudioCacheProxy.PlaybackSource> sources = new ArrayList<>();
        AudioCacheProxy proxy = null;
        AudioCacheProxy.PlaybackSource nativeSource = null;
        IjkMediaPlayer player = null;
        Thread prefetch = null, reader = null;
        NetworkCallScope scope = new NetworkCallScope();
        File unknown = new File(dir, "foreign.keep");
        try (MockWebServer origin = new MockWebServer()) {
            origin.setDispatcher(new okhttp3.mockwebserver.Dispatcher() {
                @Override public MockResponse dispatch(RecordedRequest request) throws InterruptedException {
                    if (request.getHeader("Cookie") != null || request.getHeader("Authorization") != null)
                        credentials.incrementAndGet();
                    if (!rangeGate.accept(request) || !prefetchGate.accept(request))
                        return new MockResponse().setResponseCode(503);
                    if ("/budget-replay".equals(request.getPath())) replayRequests.incrementAndGet();
                    String range = request.getHeader("Range");
                    if (range != null && range.matches("bytes=[0-9]+-[0-9]*")) {
                        int dash = range.indexOf('-');
                        long from = Long.parseLong(range.substring(6, dash));
                        long to = dash + 1 == range.length() ? bytes.length - 1 : Long.parseLong(range.substring(dash + 1));
                        to = Math.min(to, bytes.length - 1);
                        if (from > to) return new MockResponse().setResponseCode(416);
                        return new MockResponse().setResponseCode(206).setHeader("Content-Type", "audio/mp4")
                                .setHeader("Accept-Ranges", "bytes")
                                .setHeader("Content-Range", "bytes " + from + "-" + to + "/" + bytes.length)
                                .setBody(new Buffer().write(bytes, (int) from, (int) (to - from + 1)));
                    }
                    return new MockResponse().setHeader("Content-Type", "audio/mp4").setHeader("Accept-Ranges", "bytes")
                            .setBody(new Buffer().write(bytes));
                }
            });
            origin.start(InetAddress.getByName("127.0.0.1"), 0);
            String clip = origin.url("/budget-clip").toString();
            proxy = AudioCacheProxy.get(fixture);
            require(proxy != null && AudioCacheBudget.selectedIndex() == AudioCacheBudget.DEFAULT_INDEX,
                    "missing setting must preserve 80MB");
            // The initial lazy indexer is an existing maintenance trigger.
            // Finish it before the fixture proves that the UI itself does not trim.
            awaitIndexIdle();
            AudioCacheProxy.PlaybackSource inactive = issue(proxy, sources, IDLE, clip);
            AudioCacheProxy.PlaybackSource active = issue(proxy, sources, ACTIVE, clip);
            File idleFile = file(dir, IDLE), activeFile = file(dir, ACTIVE);
            sparse(idleFile);
            sparse(activeFile);
            inactive.retired(true);
            try (FileOutputStream out = new FileOutputStream(unknown)) { out.write(91); }
            AudioCacheProxy.PlaybackSource base = issue(proxy, sources, BASE_TRIGGER, clip);
            require(firstFour(base.url(), bytes, 5000) == 206, "default real Range failed");
            base.retired(true);
            require(idleFile.exists() && activeFile.exists(), "default80 prematurely evicted 40MB fixture");

            // Real setting navigation and persisted user selection. No cache
            // request or maintenance is made while changing the setting.
            AudioCacheBudgetUiAcceptance.run(inst, false);
            require(prefs.getInt(SharedPreferencesUtil.CACHE_AUDIO_LIMIT, -1) == 1,
                    "UI did not choose 16MB");
            require(idleFile.isFile() && activeFile.isFile(), "selection itself deleted cached bytes");

            AudioCacheProxy.PlaybackSource range = issue(proxy, sources, RANGE, origin.url(rangeGate.path).toString());
            AudioCacheProxy.PlaybackSource prefetchSeed = issue(proxy, sources, PREFETCH, clip);
            File rangeFile = file(dir, RANGE), prefetchFile = file(dir, PREFETCH);
            prefix(rangeFile, bytes);
            prefix(prefetchFile, bytes);
            prefetchSeed.retired(true);
            final AudioCacheProxy current = proxy;
            FutureTask<Integer> heldRange = new FutureTask<>(() -> firstFour(range.url(), bytes, 12000));
            reader = new Thread(heldRange, "audio-budget-range-fixture");
            prefetch = new Thread(() -> current.prefetch(PREFETCH, origin.url(prefetchGate.path).toString(), scope),
                    "audio-budget-prefetch-fixture");
            reader.start();
            prefetch.start();
            try {
                require(rangeGate.held.await(5, TimeUnit.SECONDS) && prefetchGate.held.await(5, TimeUnit.SECONDS),
                        "both actual file-use requests must be in flight");
                range.retired(true); // Only actual in-flight Range lease still owns its prefix.
                require(!heldRange.isDone() && prefetch.isAlive(), "controlled request ended before eviction");
                AudioCacheProxy.PlaybackSource trigger = issue(proxy, sources, LOW_TRIGGER, clip);
                // Production proxyUpstream invokes its existing background LRU before
                // flushing this exact response; no test call to enforceLimit.
                require(firstFour(trigger.url(), bytes, 5000) == 206, "new request after lower target failed");
                trigger.retired(true);
                require(!idleFile.exists(), "chosen lower budget did not evict an inactive known prefix");
                require(activeFile.isFile() && activeFile.length() == SPARSE,
                        "chosen lower budget deleted an idle but issued source");
                require(rangeFile.isFile() && rangeFile.length() == 4
                        && prefetchFile.isFile() && prefetchFile.length() == 4,
                        "chosen lower budget deleted actual in-flight Range or prefetch");
                require(activeFile.length() > 16L * 1024 * 1024, "active over-budget fixture lost");
                require(unknown.isFile() && unknown.length() == 1, "unknown fixture changed");
            } finally {
                rangeGate.release.countDown();
                prefetchGate.release.countDown();
            }
            require(heldRange.get(5, TimeUnit.SECONDS) == 206, "held Range failed after safe eviction");
            reader.join(5000);
            prefetch.join(7000);
            require(!reader.isAlive() && !prefetch.isAlive(), "controlled requests did not retire");
            require(firstFour(range.url(), bytes, 5000) == 404, "retired route accepted another request");

            // The evicted CID has no saved prefix; it must still open a new legitimate
            // origin and actually decode/play. A small budget is not offline-only mode.
            nativeSource = issue(proxy, sources, IDLE, origin.url("/budget-replay").toString());
            player = IjkBackend.createPlayer();
            player.setOption(IjkMediaPlayer.OPT_CATEGORY_PLAYER, "mediacodec", 0);
            player.setOption(IjkMediaPlayer.OPT_CATEGORY_PLAYER, "vn", 1);
            player.setOption(IjkMediaPlayer.OPT_CATEGORY_PLAYER, "start-on-prepared", 0);
            CountDownLatch ready = new CountDownLatch(1);
            player.setOnPreparedListener(mp -> ready.countDown());
            player.setDataSource(nativeSource.url());
            player.prepareAsync();
            require(ready.await(15, TimeUnit.SECONDS), "native replay of evicted prefix did not prepare");
            player.start();
            long deadline = SystemClock.elapsedRealtime() + 5000;
            while (player.getCurrentPosition() < 150 && SystemClock.elapsedRealtime() < deadline) SystemClock.sleep(40);
            require(player.getCurrentPosition() >= 150 && replayRequests.get() > 0,
                    "real evicted CID did not replay through origin");
            require(activeFile.exists(), "unrelated issued source lost while replaying");
            try (FileInputStream input = new FileInputStream(unknown)) {
                require(input.read() == 91 && input.read() == -1, "unknown file contents changed");
            }
            require(credentials.get() == 0, "synthetic origin saw credentials");
            AudioPlayerService.retireNativePlayer(player, nativeSource);
            player = null;
            nativeOps.submit(() -> {}).get(10, TimeUnit.SECONDS);
            Log.i("AU-QA", "PASS AUDIO-CACHE-BUDGET api=" + Build.VERSION.SDK_INT
                    + " default80=true noImmediate=true selected16=true inactiveEvicted=true idlePin=true"
                    + " rangeLease=true prefetchLease=true overBudgetPin=true unknownUntouched=true"
                    + " replayOrigin=true nativeClock=true credentials=0");
        } finally {
            rangeGate.release.countDown();
            prefetchGate.release.countDown();
            scope.cancel();
            if (reader != null) reader.join(5000);
            if (prefetch != null) prefetch.join(5000);
            if (player != null) AudioPlayerService.retireNativePlayer(player, nativeSource);
            nativeOps.submit(() -> {}).get(10, TimeUnit.SECONDS);
            for (AudioCacheProxy.PlaybackSource source : sources) source.retired(true);
            if (proxy != null) proxy.release();
            instance.set(null, prior);
            slot.set(saved);
            // Only explicitly named fixtures, not an application cache traversal.
            for (long cid : new long[]{IDLE, ACTIVE, BASE_TRIGGER, RANGE, PREFETCH, LOW_TRIGGER})
                file(dir, cid).delete();
            unknown.delete();
            dir.delete();
            cache.delete();
            data.delete();
        }
    }

    private static final class Gate {
        final String path;
        final CountDownLatch held = new CountDownLatch(1), release = new CountDownLatch(1);
        Gate(String path) { this.path = path; }
        boolean accept(RecordedRequest r) throws InterruptedException {
            if (!path.equals(r.getPath())) return true;
            held.countDown();
            return release.await(10, TimeUnit.SECONDS);
        }
    }

    private static AudioCacheProxy.PlaybackSource issue(AudioCacheProxy p, List<AudioCacheProxy.PlaybackSource> sources,
                                                        long cid, String origin) {
        AudioCacheProxy.PlaybackSource source = p.openPlayback(cid, origin);
        require(source != null, "budget fixture source unavailable");
        sources.add(source);
        return source;
    }

    private static void awaitIndexIdle() {
        long deadline = SystemClock.elapsedRealtime() + 5000;
        do {
            boolean active = false;
            for (Thread thread : Thread.getAllStackTraces().keySet())
                if ("audio-proxy-index".equals(thread.getName()) && thread.isAlive()) active = true;
            if (!active) return;
            SystemClock.sleep(40);
        } while (SystemClock.elapsedRealtime() < deadline);
        throw new AssertionError("initial private cache index did not become idle");
    }

    private static File file(File dir, long cid) { return new File(dir, cid + ".m4s"); }
    private static void sparse(File file) throws Exception {
        try (RandomAccessFile out = new RandomAccessFile(file, "rw")) { out.setLength(SPARSE); }
    }
    private static void prefix(File file, byte[] bytes) throws Exception {
        try (FileOutputStream out = new FileOutputStream(file)) { out.write(bytes, 0, 4); }
    }

    private static int firstFour(String url, byte[] expected, int timeout) throws Exception {
        HttpURLConnection connection = (HttpURLConnection) new URL(url).openConnection(java.net.Proxy.NO_PROXY);
        connection.setInstanceFollowRedirects(false);
        connection.setConnectTimeout(3000);
        connection.setReadTimeout(timeout);
        connection.setRequestProperty("Range", "bytes=0-3");
        try {
            int code = connection.getResponseCode();
            if (code == 206) {
                byte[] actual = new byte[4];
                try (InputStream input = connection.getInputStream()) {
                    int offset = 0;
                    while (offset < actual.length) {
                        int n = input.read(actual, offset, actual.length - offset);
                        require(n > 0, "short Range bytes");
                        offset += n;
                    }
                }
                require(Arrays.equals(actual, Arrays.copyOf(expected, 4)), "incorrect actual Range bytes");
            }
            return code;
        } finally { connection.disconnect(); }
    }

    private static void restore(SharedPreferences.Editor editor, String key, Object value) {
        if (value instanceof Integer) editor.putInt(key, (Integer) value);
        else if (value instanceof String) editor.putString(key, (String) value);
        else if (value instanceof Boolean) editor.putBoolean(key, (Boolean) value);
        else if (value instanceof Float) editor.putFloat(key, (Float) value);
        else if (value instanceof Long) editor.putLong(key, (Long) value);
        else editor.remove(key);
    }

    private static void require(boolean check, String detail) {
        if (!check) throw new AssertionError(detail);
    }
}
