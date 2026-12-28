package com.RobinNotBad.BiliClient.service;

import android.app.Instrumentation;
import android.content.Context;
import android.content.ContextWrapper;
import android.content.SharedPreferences;
import android.content.pm.ApplicationInfo;
import android.os.Build;
import android.os.SystemClock;
import android.util.Log;

import com.RobinNotBad.BiliClient.util.IjkBackend;
import com.RobinNotBad.BiliClient.util.NetWorkUtil;
import com.RobinNotBad.BiliClient.util.NetworkCallScope;
import com.RobinNotBad.BiliClient.util.SharedPreferencesUtil;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.RandomAccessFile;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.net.HttpURLConnection;
import java.net.InetAddress;
import java.net.URL;
import java.util.Arrays;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import okhttp3.OkHttpClient;
import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.MockWebServer;
import okhttp3.mockwebserver.RecordedRequest;
import okio.Buffer;
import tv.danmaku.ijk.media.player.IjkMediaPlayer;

/**
 * Real loopback, actual generated CI audio and native IJK. Only a dedicated
 * synthetic cache tree; the sparse over-budget file has no media content.
 */
public final class AudioCacheOwnershipDeviceAcceptance {
    private static final long MEDIA = 9901001L, LARGE = 9901002L, PREFETCH = 9901003L;

    static void run(Instrumentation inst) throws Exception {
        Context target = inst.getTargetContext();
        SharedPreferences prefs = target.getSharedPreferences("default", 0);
        boolean hadFast = prefs.contains(SharedPreferencesUtil.AUDIO_FAST_LOAD);
        boolean oldFast = prefs.getBoolean(SharedPreferencesUtil.AUDIO_FAST_LOAD, true);
        require(prefs.edit().putBoolean(SharedPreferencesUtil.AUDIO_FAST_LOAD, true).commit(), "fast load fixture preference");
        File root = new File(target.getCacheDir(), "ownership-fixture-" + System.nanoTime());
        File cacheRoot = new File(root, "cache");
        File dir = new File(cacheRoot, "audio_cache_v2");
        require(dir.mkdirs(), "isolated fixture directory");
        Context fixtureContext = fixtureContext(target, root, cacheRoot);

        Field instance = AudioCacheProxy.class.getDeclaredField("instance");
        instance.setAccessible(true);
        AudioCacheProxy prior = (AudioCacheProxy) instance.get(null);
        Field network = NetWorkUtil.class.getDeclaredField("INSTANCE");
        network.setAccessible(true);
        @SuppressWarnings("unchecked") AtomicReference<OkHttpClient> slot =
                (AtomicReference<OkHttpClient>) network.get(null);
        OkHttpClient saved = slot.getAndSet(new OkHttpClient.Builder().proxy(java.net.Proxy.NO_PROXY).build());
        instance.set(null, null);
        Field executorField = AudioPlayerService.class.getDeclaredField("AUDIO_OPS");
        executorField.setAccessible(true);
        ExecutorService nativeOps = (ExecutorService) executorField.get(null);
        Method trim = AudioCacheProxy.class.getDeclaredMethod("enforceLimit");
        trim.setAccessible(true);

        Buffer fixture = new Buffer();
        try (FileInputStream input = new FileInputStream(new File(target.getFilesDir(), "au-qa.m4a"))) {
            fixture.readFrom(input);
        }
        byte[] bytes = fixture.readByteArray();
        require(bytes.length > 4, "generated audio fixture");
        CountDownLatch heldRequest = new CountDownLatch(1), releaseRequest = new CountDownLatch(1);
        java.util.concurrent.atomic.AtomicInteger leaks = new java.util.concurrent.atomic.AtomicInteger();
        CountDownLatch heldRetire = new CountDownLatch(1), releaseRetire = new CountDownLatch(1);
        RangeGate networkOnly = new RangeGate("/network-only", 9901004L, "bytes=0-3");
        RangeGate diskRead = new RangeGate("/disk-read", 9901005L, "bytes=0-0");
        NetworkCallScope scope = new NetworkCallScope();
        AudioCacheProxy proxy = null;
        AudioCacheProxy.PlaybackSource media = null, large = null, fresh = null, candidate = null;
        IjkMediaPlayer player = null;
        Thread prefetch = null;
        try (MockWebServer origin = new MockWebServer()) {
            origin.setDispatcher(new okhttp3.mockwebserver.Dispatcher() {
                @Override public MockResponse dispatch(RecordedRequest request) throws InterruptedException {
                    if (request.getHeader("Cookie") != null || request.getHeader("Authorization") != null) leaks.incrementAndGet();
                    if (!networkOnly.accept(request) || !diskRead.accept(request))
                        return new MockResponse().setResponseCode(503);
                    if ("/held".equals(request.getPath())) {
                        heldRequest.countDown();
                        if (!releaseRequest.await(10, TimeUnit.SECONDS))
                            return new MockResponse().setResponseCode(503);
                    }
                    String range = request.getHeader("Range");
                    if (range != null && range.matches("bytes=[0-9]+-[0-9]*")) {
                        int dash = range.indexOf('-');
                        long start = Long.parseLong(range.substring(6, dash));
                        long end = dash + 1 == range.length() ? bytes.length - 1 : Long.parseLong(range.substring(dash + 1));
                        end = Math.min(end, bytes.length - 1);
                        if (start > end) return new MockResponse().setResponseCode(416);
                        return new MockResponse().setResponseCode(206).setHeader("Content-Type", "audio/mp4")
                                .setHeader("Accept-Ranges", "bytes")
                                .setHeader("Content-Range", "bytes " + start + "-" + end + "/" + bytes.length)
                                .setBody(new Buffer().write(bytes, (int) start, (int) (end - start + 1)));
                    }
                    return new MockResponse().setHeader("Content-Type", "audio/mp4").setHeader("Accept-Ranges", "bytes")
                            .setBody(new Buffer().write(bytes));
                }
            });
            origin.start(InetAddress.getByName("127.0.0.1"), 0);
            String url = origin.url("/clip").toString();
            proxy = AudioCacheProxy.get(fixtureContext);
            require(proxy != null, "fixture proxy");
            media = proxy.openPlayback(MEDIA, url);
            large = proxy.openPlayback(LARGE, url);
            require(media != null && large != null, "fixture source acquisition");
            File mediaFile = new File(dir, MEDIA + ".m4s");
            File largeFile = new File(dir, LARGE + ".m4s");
            try (FileOutputStream output = new FileOutputStream(mediaFile)) { output.write(bytes); }
            try (RandomAccessFile sparse = new RandomAccessFile(largeFile, "rw")) {
                sparse.setLength(AudioCacheProxy.MAX_CACHE_BYTES + 1024L);
            }
            trim.invoke(proxy);
            require(mediaFile.exists() && largeFile.exists(), "issued but idle source was evicted");

            player = IjkBackend.createPlayer();
            player.setOption(IjkMediaPlayer.OPT_CATEGORY_PLAYER, "mediacodec", 0);
            player.setOption(IjkMediaPlayer.OPT_CATEGORY_PLAYER, "vn", 1);
            player.setOption(IjkMediaPlayer.OPT_CATEGORY_PLAYER, "start-on-prepared", 0);
            CountDownLatch ready = new CountDownLatch(1);
            player.setOnPreparedListener(mp -> ready.countDown());
            String oldUrl = media.url();
            player.setDataSource(oldUrl);
            player.prepareAsync();
            require(ready.await(15, TimeUnit.SECONDS), "real native prepare through fast load proxy");
            player.start();
            long deadline = SystemClock.elapsedRealtime() + 5000;
            while (player.getCurrentPosition() < 150 && SystemClock.elapsedRealtime() < deadline) SystemClock.sleep(40);
            require(player.getCurrentPosition() >= 150, "real native audio did not advance");

            // Disabling quick-load must not erase the source already issued to native.
            require(prefs.edit().putBoolean(SharedPreferencesUtil.AUDIO_FAST_LOAD, false).commit(), "disable fixture");
            AudioCacheProxy.cleanWhenDisabled(fixtureContext);
            require(readFirstFour(oldUrl, bytes) == 206 && mediaFile.exists(), "active source lost on disable");
            require(prefs.edit().putBoolean(SharedPreferencesUtil.AUDIO_FAST_LOAD, true).commit(), "enable fixture");

            nativeOps.execute(() -> {
                heldRetire.countDown();
                try { releaseRetire.await(10, TimeUnit.SECONDS); }
                catch (InterruptedException interrupted) { Thread.currentThread().interrupt(); }
            });
            require(heldRetire.await(5, TimeUnit.SECONDS), "native retire barrier");
            AudioPlayerService.retireNativePlayer(player, media);
            player = null;
            trim.invoke(proxy);
            require(mediaFile.exists(), "file evicted before paired native release");
            releaseRetire.countDown();
            nativeOps.submit(() -> {}).get(10, TimeUnit.SECONDS);
            require(media.requestUse() == null, "retired source still valid");
            awaitEviction(trim, proxy, mediaFile);
            require(largeFile.exists(), "LRU evicted still-issued large source");

            // Reissue the same CID; the old generation is not a route into the new one.
            fresh = proxy.openPlayback(MEDIA, url);
            require(fresh != null && !oldUrl.equals(fresh.url()), "same CID reused old source id");
            require(readFirstFour(oldUrl, bytes) == 404, "stale source read new generation");
            require(readFirstFour(fresh.url(), bytes) == 206, "new source cannot play");
            fresh.retired(true);
            fresh = null;

            // Hold a real prefetch request while an over-budget pinned file forces LRU
            // to inspect this otherwise-unpinned candidate.
            candidate = proxy.openPlayback(PREFETCH, url);
            require(candidate != null, "prefetch fixture index");
            File prefix = new File(dir, PREFETCH + ".m4s");
            try (FileOutputStream output = new FileOutputStream(prefix)) { output.write(bytes, 0, 4); }
            candidate.retired(true);
            candidate = null;
            final AudioCacheProxy current = proxy;
            final String heldUrl = origin.url("/held").toString();
            prefetch = new Thread(() -> current.prefetch(PREFETCH, heldUrl, scope), "audio-owner-fixture");
            prefetch.start();
            require(heldRequest.await(5, TimeUnit.SECONDS), "actual prefetch request not in flight");
            trim.invoke(proxy);
            require(prefix.exists() && prefix.length() == 4, "LRU deleted active prefetch");
            releaseRequest.countDown();
            prefetch.join(7000);
            require(!prefetch.isAlive(), "prefetch did not finish");
            trim.invoke(proxy);
            require(!prefix.exists() && largeFile.exists(), "LRU could not reclaim released prefetch");
            large.retired(true);
            large = null;
            verifyPurge(fixtureContext, prefs, origin, bytes, dir, networkOnly, false);
            verifyPurge(fixtureContext, prefs, origin, bytes, dir, diskRead, true);
            verifyPathSafety(target, fixtureContext, prefs, origin, bytes, root, dir, proxy);
            require(leaks.get() == 0, "fixture origin received account credentials");
            Log.i("AU-QA", "PASS AUDIO-CACHE-OWNERSHIP api=" + Build.VERSION.SDK_INT
                    + " nativeClock=true idlePin=true disablePassthrough=true releasePair=true staleSource=true prefetchLease=true"
                    + " noDiskPurge=true diskReleasePurge=true privateRoot=true nonregularFallback=true danglingLink=true");
        } finally {
            releaseRequest.countDown();
            releaseRetire.countDown();
            scope.cancel();
            if (prefetch != null) prefetch.join(5000);
            if (player != null) AudioPlayerService.retireNativePlayer(player, media);
            nativeOps.submit(() -> {}).get(10, TimeUnit.SECONDS);
            if (large != null) large.retired(true);
            if (fresh != null) fresh.retired(true);
            if (candidate != null) candidate.retired(true);
            // For failures before native creation, no native source was issued.
            if (media != null && player == null) {
                // If the paired retire already ran this is idempotent. A failure before
                // assignment is handled by the actual player-retire path above.
                media.retired(true);
            }
            if (proxy != null) proxy.release();
            instance.set(null, prior);
            slot.set(saved);
            SharedPreferences.Editor editor = prefs.edit();
            if (hadFast) editor.putBoolean(SharedPreferencesUtil.AUDIO_FAST_LOAD, oldFast);
            else editor.remove(SharedPreferencesUtil.AUDIO_FAST_LOAD);
            editor.commit();
            // Only explicitly named synthetic files created by this test.
            for (long cid : new long[]{MEDIA, LARGE, PREFETCH}) new File(dir, cid + ".m4s").delete();
            dir.delete();
            cacheRoot.delete();
            root.delete();
        }
    }

    private static Context fixtureContext(Context target, File data, File cache) {
        return new ContextWrapper(target) {
            @Override public Context getApplicationContext() { return this; }
            @Override public File getCacheDir() { return cache; }
            @Override public ApplicationInfo getApplicationInfo() {
                ApplicationInfo info = new ApplicationInfo(super.getApplicationInfo());
                // Isolated test-only dataDir/cache pair. Production uses the OS
                // ApplicationInfo directly and never accepts a test override.
                info.dataDir = data.getAbsolutePath();
                return info;
            }
        };
    }

    private static ExecutorService diskWorker() throws Exception {
        Field maintenance = AudioCacheProxy.class.getDeclaredField("MAINTENANCE");
        maintenance.setAccessible(true);
        Field executor = AudioCacheMaintenance.class.getDeclaredField("diskWorker");
        executor.setAccessible(true);
        return (ExecutorService) executor.get(maintenance.get(null));
    }

    /** Real cache fallback and existing disable maintenance against isolated non-files/links. */
    private static void verifyPathSafety(Context target, Context fixture, SharedPreferences prefs,
                                         MockWebServer origin, byte[] bytes, File root, File dir,
                                         AudioCacheProxy original) throws Exception {
        ExecutorService worker = diskWorker();
        require(prefs.edit().putBoolean(SharedPreferencesUtil.AUDIO_FAST_LOAD, true).commit(), "enable path fixture");
        require(AudioCacheProxy.get(fixture) == original, "path fixture original proxy");

        long badCid = 9901006L, linkCid = 9901007L, rootCid = 9901008L;
        File nonregular = new File(dir, badCid + ".m4s");
        File child = new File(nonregular, "child.keep");
        File outside = new File(root, "isolated-unowned");
        File missing = new File(outside, "missing");
        File dangling = new File(dir, linkCid + ".m4s");
        AudioCacheProxy.PlaybackSource bad = null, linked = null;
        String originUrl = origin.url("/clip").toString();
        try {
            require(nonregular.mkdir() && outside.mkdir(), "nonregular/link fixture directories");
            try (FileOutputStream output = new FileOutputStream(child)) { output.write(91); }
            symlink(missing, dangling);
            require(!dangling.exists() && !missing.exists() && entryExists(dir, dangling.getName()),
                    "fixture is not a dangling link");
            bad = original.openPlayback(badCid, originUrl);
            linked = original.openPlayback(linkCid, originUrl);
            require(bad != null && linked != null, "nonregular/link fixture routes");
            require(readFirstFour(bad.url(), bytes) == 206, "nonregular path blocked origin playback");
            require(readFirstFour(linked.url(), bytes) == 206, "dangling path blocked origin playback");
            require(!missing.exists(), "fallback followed dangling link to create bytes");
            require(prefs.edit().putBoolean(SharedPreferencesUtil.AUDIO_FAST_LOAD, false).commit(), "disable path fixture");
            AudioCacheProxy.cleanWhenDisabled(fixture);
            bad.retired(true);
            linked.retired(true);
            worker.submit(() -> {}).get(5, TimeUnit.SECONDS);
            require(nonregular.isDirectory() && child.isFile() && entryExists(dir, dangling.getName())
                    && !missing.exists(), "disable purge touched an unknown path");
            try (FileInputStream input = new FileInputStream(child)) {
                require(input.read() == 91 && input.read() == -1, "nonregular child changed");
            }
        } finally {
            if (bad != null) bad.retired(true);
            if (linked != null) linked.retired(true);
            worker.submit(() -> {}).get(5, TimeUnit.SECONDS);
            // Only explicitly created fixture names, never following directory links.
            child.delete();
            nonregular.delete();
            dangling.delete();
            missing.delete(); // Still required absent on the success path.
            outside.delete();
        }

        // A normal dataDir whose cache component itself is a symlink. The target's
        // numeric file looks cache-owned to the old parent-canonical check.
        original.release();
        File otherData = new File(root, "linked-data");
        File foreignCache = new File(root, "isolated-other-cache");
        File foreignAudio = new File(foreignCache, "audio_cache_v2");
        File cacheLink = new File(otherData, "cache");
        File sentinel = new File(foreignAudio, rootCid + ".m4s");
        File unexpected = new File(foreignAudio, (rootCid + 1) + ".m4s");
        AudioCacheProxy unsafe = null;
        AudioCacheProxy.PlaybackSource source = null;
        byte[] sentinelBytes = Arrays.copyOf(bytes, 4);
        sentinelBytes[0] ^= (byte) 0xff;
        try {
            require(otherData.mkdir() && foreignAudio.mkdirs(), "redirected cache fixture directories");
            try (FileOutputStream output = new FileOutputStream(sentinel)) { output.write(sentinelBytes); }
            symlink(foreignCache, cacheLink);
            require(cacheLink.isDirectory() && cacheLink.getCanonicalFile().equals(foreignCache.getCanonicalFile()),
                    "fixture cache component is not a real link");
            Context unsafeContext = fixtureContext(target, otherData, cacheLink);
            require(prefs.edit().putBoolean(SharedPreferencesUtil.AUDIO_FAST_LOAD, true).commit(), "enable redirected fixture");
            unsafe = AudioCacheProxy.get(unsafeContext);
            require(unsafe != null, "redirected fixture must retain network fallback");
            source = unsafe.openPlayback(rootCid, originUrl);
            require(source != null && readFirstFour(source.url(), bytes) == 206,
                    "non-private cache link read foreign prefix or blocked origin");
            NetworkCallScope prefetchScope = new NetworkCallScope();
            try { unsafe.prefetch(rootCid + 1, originUrl, prefetchScope); }
            finally { prefetchScope.cancel(); }
            require(!unexpected.exists(), "prefetch wrote outside app dataDir/cache");
            require(prefs.edit().putBoolean(SharedPreferencesUtil.AUDIO_FAST_LOAD, false).commit(), "disable redirected fixture");
            AudioCacheProxy.cleanWhenDisabled(unsafeContext);
            source.retired(true);
            worker.submit(() -> {}).get(5, TimeUnit.SECONDS);
            require(sentinel.isFile() && sentinel.length() == 4 && !unexpected.exists(),
                    "redirected cache maintenance modified foreign fixture");
            byte[] retained = new byte[4];
            try (FileInputStream input = new FileInputStream(sentinel)) {
                int offset = 0;
                while (offset < retained.length) {
                    int n = input.read(retained, offset, retained.length - offset);
                    require(n > 0, "redirected cache sentinel truncated");
                    offset += n;
                }
            }
            require(Arrays.equals(sentinelBytes, retained), "redirected cache sentinel content changed");
        } finally {
            if (source != null) source.retired(true);
            worker.submit(() -> {}).get(5, TimeUnit.SECONDS);
            if (unsafe != null) unsafe.release();
            cacheLink.delete();
            otherData.delete();
            sentinel.delete();
            unexpected.delete();
            foreignAudio.delete();
            foreignCache.delete();
        }
    }

    private static boolean entryExists(File parent, String name) {
        String[] matches = parent.list((directory, entry) -> name.equals(entry));
        return matches != null && matches.length == 1;
    }

    private static void symlink(File target, File link) throws Exception {
        // The stock Android 4.4/5/9 emulator toolbox/toybox provides this command.
        // Run as the existing test UID with literal synthetic private paths; no
        // shell, root, hidden Android API, permission change or user file access.
        Process process = new ProcessBuilder("/system/bin/ln", "-s", target.getAbsolutePath(), link.getAbsolutePath()).start();
        long deadline = SystemClock.elapsedRealtime() + 5000;
        try {
            while (SystemClock.elapsedRealtime() < deadline) {
                try {
                    require(process.exitValue() == 0, "could not create synthetic link fixture");
                    return;
                } catch (IllegalThreadStateException running) { SystemClock.sleep(20); }
            }
            throw new AssertionError("synthetic link fixture timed out");
        } finally {
            process.destroy();
        }
    }

    private static final class RangeGate {
        final CountDownLatch held = new CountDownLatch(1), release = new CountDownLatch(1);
        final String path, range;
        final long cid;

        RangeGate(String path, long cid, String range) {
            this.path = path;
            this.cid = cid;
            this.range = range;
        }

        boolean accept(RecordedRequest request) throws InterruptedException {
            if (!path.equals(request.getPath())) return true;
            // An existing file with unknown total probes 0-0 before reading disk.
            if (!range.equals(request.getHeader("Range"))) return false;
            held.countDown();
            return release.await(10, TimeUnit.SECONDS);
        }
    }

    private static void verifyPurge(Context context, SharedPreferences prefs, MockWebServer origin,
                                    byte[] bytes, File dir, RangeGate gate, boolean disk) throws Exception {
        ExecutorService worker = diskWorker();
        require(prefs.edit().putBoolean(SharedPreferencesUtil.AUDIO_FAST_LOAD, true).commit(), "enable before range");
        AudioCacheProxy proxy = AudioCacheProxy.get(context);
        require(proxy != null, "range fixture proxy");
        File data = new File(dir, gate.cid + ".m4s");
        File sentinel = new File(dir, gate.cid + ".keep");
        require(data.createNewFile() && sentinel.createNewFile(), "range fixtures not fresh");
        AudioCacheProxy.PlaybackSource source = null, peer = null;
        Thread reader = null;
        try {
            try (FileOutputStream output = new FileOutputStream(data)) { output.write(bytes, 0, 4); }
            try (FileOutputStream output = new FileOutputStream(sentinel)) { output.write(91); }
            source = proxy.openPlayback(gate.cid, origin.url(gate.path).toString());
            require(source != null, "range source");
            if (!disk) {
                peer = proxy.openPlayback(gate.cid, origin.url("/clip").toString());
                require(peer != null, "same CID peer");
                require(prefs.edit().putBoolean(SharedPreferencesUtil.AUDIO_FAST_LOAD, false).commit(), "disable before range");
            }
            String route = source.url();
            FutureTask<Integer> response = new FutureTask<>(() -> readFirstFour(route, bytes));
            reader = new Thread(response, "audio-owner-range");
            reader.start();
            require(gate.held.await(5, TimeUnit.SECONDS), "expected Range never arrived");
            if (disk) {
                require(prefs.edit().putBoolean(SharedPreferencesUtil.AUDIO_FAST_LOAD, false).commit(), "disable during read");
            }
            source.retired(true);
            if (!disk) {
                worker.submit(() -> {}).get(2, TimeUnit.SECONDS);
                require(data.isFile() && readFirstFour(peer.url(), bytes) == 206, "peer pin lost");
                peer.retired(true);
                worker.submit(() -> {}).get(2, TimeUnit.SECONDS);
                require(!data.exists(), "network-only request retained cache file");
            } else {
                require(data.length() == 4, "purged while disk read pending");
            }
            require(!response.isDone(), "fixture Range ended before release");
            gate.release.countDown();
            require(response.get(5, TimeUnit.SECONDS) == 206, "held range failed");
            // Join the original scheduled purge, without requesting another one.
            worker.submit(() -> {}).get(3, TimeUnit.SECONDS);
            require(!data.exists() && readFirstFour(route, bytes) == 404, "file retained or stale route accepted");
            try (FileInputStream input = new FileInputStream(sentinel)) {
                require(input.read() == 91 && input.read() == -1, "non-cache sentinel changed");
            }
        } finally {
            gate.release.countDown();
            if (reader != null) reader.join(5000);
            if (source != null) source.retired(true);
            if (peer != null) peer.retired(true);
            worker.submit(() -> {}).get(5, TimeUnit.SECONDS);
            data.delete();
            sentinel.delete();
        }
    }

    private static void awaitEviction(Method trim, AudioCacheProxy proxy, File file) throws Exception {
        long deadline = SystemClock.elapsedRealtime() + 5000;
        do {
            trim.invoke(proxy);
            if (!file.exists()) return;
            SystemClock.sleep(40);
        } while (SystemClock.elapsedRealtime() < deadline);
        throw new AssertionError("retired native/cache request never released ownership");
    }

    private static int readFirstFour(String url, byte[] expected) throws Exception {
        HttpURLConnection connection = (HttpURLConnection) new URL(url).openConnection(java.net.Proxy.NO_PROXY);
        connection.setInstanceFollowRedirects(false);
        connection.setConnectTimeout(3000);
        connection.setReadTimeout(3000);
        connection.setRequestProperty("Range", "bytes=0-3");
        try {
            int code = connection.getResponseCode();
            if (code == 206) {
                byte[] actual = new byte[4];
                try (InputStream input = connection.getInputStream()) {
                    int offset = 0;
                    while (offset < 4) {
                        int n = input.read(actual, offset, 4 - offset);
                        if (n <= 0) throw new AssertionError("short fixture range");
                        offset += n;
                    }
                }
                require(Arrays.equals(actual, Arrays.copyOf(expected, 4)), "wrong fixture range bytes");
            }
            return code;
        } finally { connection.disconnect(); }
    }

    private static void require(boolean value, String detail) {
        if (!value) throw new AssertionError(detail);
    }
}
