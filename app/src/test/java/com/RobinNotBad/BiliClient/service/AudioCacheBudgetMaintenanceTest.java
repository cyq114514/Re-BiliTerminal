package com.RobinNotBad.BiliClient.service;

import android.app.Application;
import android.content.Context;
import android.content.ContextWrapper;
import android.content.SharedPreferences;
import android.content.pm.ApplicationInfo;

import com.RobinNotBad.BiliClient.util.SharedPreferencesUtil;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.util.ReflectionHelpers;
import org.robolectric.util.ReflectionHelpers.ClassParameter;

import java.io.File;
import java.io.RandomAccessFile;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.Assert.*;

/** Actual LRU policy change during an admitted private-file eviction, using only sparse fixture bytes. */
@RunWith(RobolectricTestRunner.class)
@Config(manifest = Config.NONE, sdk = 33, application = Application.class)
public class AudioCacheBudgetMaintenanceTest {
    @Rule public TemporaryFolder temp = new TemporaryFolder();

    @Test public void raisingTargetBeforeDeleteStopsObsoleteLowBudgetPass() throws Exception {
        Context app = RuntimeEnvironment.getApplication();
        File data = temp.newFolder("data").getCanonicalFile();
        File cache = new File(data, "cache");
        File dir = new File(cache, AudioCachePaths.DIRECTORY);
        assertTrue(dir.mkdirs());
        Context fixture = new ContextWrapper(app) {
            @Override public Context getApplicationContext() { return this; }
            @Override public File getCacheDir() { return cache; }
            @Override public ApplicationInfo getApplicationInfo() {
                ApplicationInfo info = new ApplicationInfo(super.getApplicationInfo());
                info.dataDir = data.getPath();
                return info;
            }
        };
        SharedPreferences prefs = app.getSharedPreferences("audio-budget-lru-fixture", 0);
        assertTrue(prefs.edit().clear().putBoolean(SharedPreferencesUtil.AUDIO_FAST_LOAD, true)
                .putInt(SharedPreferencesUtil.CACHE_AUDIO_LIMIT, 1).commit());
        SharedPreferences previous = SharedPreferencesUtil.sharedPreferences;
        AudioCacheProxy prior = ReflectionHelpers.getStaticField(AudioCacheProxy.class, "instance");
        AtomicReference<Thread> thread = new AtomicReference<>();
        AtomicInteger reads = new AtomicInteger();
        CountDownLatch beforeDelete = new CountDownLatch(1), allow = new CountDownLatch(1);
        AtomicReference<Throwable> failure = new AtomicReference<>();
        SharedPreferences gated = (SharedPreferences) Proxy.newProxyInstance(
                SharedPreferences.class.getClassLoader(), new Class<?>[]{SharedPreferences.class},
                (proxy, method, args) -> {
                    if (Thread.currentThread() == thread.get() && "getInt".equals(method.getName())
                            && SharedPreferencesUtil.CACHE_AUDIO_LIMIT.equals(args[0])
                            && reads.incrementAndGet() == 3) {
                        // The pass has read the low target and reserved the one file.
                        // Raise before the final real preference read preceding delete.
                        beforeDelete.countDown();
                        assertTrue(allow.await(5, TimeUnit.SECONDS));
                    }
                    try { return method.invoke(prefs, args); }
                    catch (InvocationTargetException error) { throw error.getCause(); }
                });
        SharedPreferencesUtil.sharedPreferences = gated;
        AudioCacheProxy proxy = null;
        AudioCacheProxy.PlaybackSource seed = null;
        Thread worker = null;
        try {
            // Exact production proxy without starting the unrelated asynchronous
            // indexer: the test will exercise the existing maintenance method once.
            proxy = ReflectionHelpers.callConstructor(AudioCacheProxy.class,
                    ClassParameter.from(Context.class, fixture));
            ReflectionHelpers.setStaticField(AudioCacheProxy.class, "instance", proxy);
            seed = proxy.openPlayback(19, "https://fixture.invalid/audio");
            assertNotNull(seed);
            File file = new File(dir, "19.m4s");
            try (RandomAccessFile output = new RandomAccessFile(file, "rw")) {
                output.setLength(20L * 1024 * 1024);
            }
            seed.retired(true);
            AudioCacheProxy actual = proxy;
            worker = new Thread(() -> {
                try { ReflectionHelpers.callInstanceMethod(actual, "enforceLimit"); }
                catch (Throwable error) { failure.set(error); }
            }, "audio-budget-lru-test");
            thread.set(worker);
            worker.start();
            assertTrue(beforeDelete.await(5, TimeUnit.SECONDS));
            assertTrue(prefs.edit().putInt(SharedPreferencesUtil.CACHE_AUDIO_LIMIT, 4).commit());
            allow.countDown();
            worker.join(5000);
            assertFalse(worker.isAlive());
            assertNull(failure.get());
            assertTrue("obsolete 16MB pass removed file after explicit 80MB", file.isFile());
            // A later explicit 16MB choice must actually evict this now-unowned file.
            prefs.edit().putInt(SharedPreferencesUtil.CACHE_AUDIO_LIMIT, 1).commit();
            FutureTask<Void> next = new FutureTask<>(() -> {
                ReflectionHelpers.callInstanceMethod(actual, "enforceLimit");
                return null;
            });
            Thread nextWorker = new Thread(next, "audio-budget-next-maintenance");
            nextWorker.start();
            try { next.get(5, TimeUnit.SECONDS); }
            finally { nextWorker.join(5000); }
            assertFalse(file.exists());
        } finally {
            allow.countDown();
            if (worker != null) worker.join(5000);
            if (seed != null) seed.retired(true);
            if (proxy != null) proxy.release();
            ReflectionHelpers.setStaticField(AudioCacheProxy.class, "instance", prior);
            SharedPreferencesUtil.sharedPreferences = previous;
        }
    }
}
