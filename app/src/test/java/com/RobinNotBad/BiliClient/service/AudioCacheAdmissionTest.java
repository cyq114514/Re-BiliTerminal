package com.RobinNotBad.BiliClient.service;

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

import java.io.File;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.Assert.*;

/** Actual issuance racing one disable, with an isolated private cache and no media network. */
@RunWith(RobolectricTestRunner.class)
@Config(manifest = Config.NONE, sdk = 33)
public class AudioCacheAdmissionTest {
    @Rule public TemporaryFolder temporary = new TemporaryFolder();

    @Test public void disableBeforePinCannotIssueNewSourceOrStrandPendingPurge() throws Exception {
        runRace(false);
    }

    @Test public void disableAfterPinCannotIssueNewSourceAndCompletesDeferredPurge() throws Exception {
        runRace(true);
    }

    private void runRace(boolean afterPin) throws Exception {
        Context app = RuntimeEnvironment.getApplication();
        File data = temporary.newFolder("fixture-data").getCanonicalFile();
        File cache = new File(data, "cache");
        File audio = new File(cache, AudioCachePaths.DIRECTORY);
        assertTrue(audio.mkdirs());
        File file = new File(audio, "19.m4s");
        assertTrue(file.createNewFile());

        Context fixture = new ContextWrapper(app) {
            @Override public Context getApplicationContext() { return this; }
            @Override public File getCacheDir() { return cache; }
            @Override public ApplicationInfo getApplicationInfo() {
                ApplicationInfo info = new ApplicationInfo(super.getApplicationInfo());
                info.dataDir = data.getPath();
                return info;
            }
        };

        SharedPreferences prefs = app.getSharedPreferences("audio-admission-fixture", 0);
        assertTrue(prefs.edit().clear().putBoolean(SharedPreferencesUtil.AUDIO_FAST_LOAD, true).commit());
        SharedPreferences priorPrefs = SharedPreferencesUtil.sharedPreferences;
        AudioCacheProxy prior = ReflectionHelpers.getStaticField(AudioCacheProxy.class, "instance");
        AudioCacheMaintenance maintenance = ReflectionHelpers.getStaticField(AudioCacheProxy.class, "MAINTENANCE");
        ExecutorService disk = ReflectionHelpers.getField(maintenance, "diskWorker");
        CountDownLatch reachedGate = new CountDownLatch(1), resume = new CountDownLatch(1);
        AtomicReference<Thread> openerThread = new AtomicReference<>();
        AtomicInteger openerChecks = new AtomicInteger();
        SharedPreferences gated = (SharedPreferences) Proxy.newProxyInstance(
                SharedPreferences.class.getClassLoader(), new Class<?>[]{SharedPreferences.class},
                (proxy, method, args) -> {
                    boolean openerRead = Thread.currentThread() == openerThread.get()
                            && "getBoolean".equals(method.getName())
                            && SharedPreferencesUtil.AUDIO_FAST_LOAD.equals(args[0]);
                    int check = openerRead ? openerChecks.incrementAndGet() : 0;
                    if (afterPin && check == 3) {
                        // Pin exists but no source has been published. OFF must
                        // defer its first purge; read the new value after release.
                        reachedGate.countDown();
                        assertTrue(resume.await(5, TimeUnit.SECONDS));
                    }
                    Object result;
                    try { result = method.invoke(prefs, args); }
                    catch (InvocationTargetException failure) { throw failure.getCause(); }
                    if (!afterPin && check == 2) {
                        // Return the actual ON value read before acquiring the pin,
                        // only after OFF has queued its exclusive writer.
                        assertEquals(Boolean.TRUE, result);
                        reachedGate.countDown();
                        assertTrue(resume.await(5, TimeUnit.SECONDS));
                    }
                    return result;
                });

        SharedPreferencesUtil.sharedPreferences = gated;
        ReflectionHelpers.setStaticField(AudioCacheProxy.class, "instance", null);
        AtomicReference<AudioCacheProxy.PlaybackSource> result = new AtomicReference<>();
        AtomicReference<Throwable> failure = new AtomicReference<>();
        AudioCacheProxy proxy = null;
        Thread opener = null;
        try {
            proxy = AudioCacheProxy.get(fixture);
            assertNotNull(proxy);
            final AudioCacheProxy current = proxy;
            opener = new Thread(() -> {
                try { result.set(current.openPlayback(19, "https://fixture.invalid/media")); }
                catch (Throwable error) { failure.set(error); }
            }, "audio-admission-test");
            openerThread.set(opener);
            opener.start();
            assertTrue(reachedGate.await(5, TimeUnit.SECONDS));
            assertTrue(prefs.edit().putBoolean(SharedPreferencesUtil.AUDIO_FAST_LOAD, false).commit());
            AudioCacheProxy.cleanWhenDisabled(fixture);
            boolean admitted = maintenance.tryUse();
            if (admitted) maintenance.endUse();
            assertEquals("OFF must queue before a pin but defer while a pin exists", afterPin, admitted);
            resume.countDown();
            opener.join(5000);
            assertFalse(opener.isAlive());
            assertNull(failure.get());
            assertNull("a pre-disable admission must not issue a source after OFF", result.get());
            disk.submit(() -> {}).get(5, TimeUnit.SECONDS);
            assertFalse("pending/deferred purge did not complete after rejected issuance", file.exists());
        } finally {
            resume.countDown();
            if (opener != null) opener.join(5000);
            AudioCacheProxy.PlaybackSource issued = result.get();
            if (issued != null) issued.retired(true);
            // Test cleanup only, after the no-extra-trigger assertion above.
            AudioCacheProxy.cleanWhenDisabled(fixture);
            disk.submit(() -> {}).get(5, TimeUnit.SECONDS);
            if (proxy != null) proxy.release();
            ReflectionHelpers.setStaticField(AudioCacheProxy.class, "instance", prior);
            SharedPreferencesUtil.sharedPreferences = priorPrefs;
        }
    }
}
