package com.RobinNotBad.BiliClient.util;

import android.app.ActivityManager;
import android.app.Application;
import android.content.Context;
import android.content.ContextWrapper;
import android.content.SharedPreferences;
import android.os.Looper;

import androidx.test.core.app.ApplicationProvider;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.Shadows;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowStatFs;

import java.io.File;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33, application = Application.class)
public class AudioCacheBudgetTest {
    private static final String KEY = SharedPreferencesUtil.CACHE_AUDIO_LIMIT;
    private static final long MIB = 1024L * 1024L;
    private SharedPreferences prefs, previous;
    private Context context;
    @Rule public TemporaryFolder temp = new TemporaryFolder();

    @Before public void setUp() {
        context = ApplicationProvider.getApplicationContext();
        previous = SharedPreferencesUtil.sharedPreferences;
        prefs = context.getSharedPreferences("audio-budget-policy-fixture", Context.MODE_PRIVATE);
        assertTrue(prefs.edit().clear().commit());
        SharedPreferencesUtil.sharedPreferences = prefs;
    }

    @After public void tearDown() { SharedPreferencesUtil.sharedPreferences = previous; }

    @Test public void missingOrInvalidChoiceKeepsLegacy80WithoutMaterializingOrRewriting() {
        SettingsBackupUtil.repairTypes(prefs);
        assertEquals("4", SettingSchema.defaultText(KEY, "0"));
        assertEquals(4, AudioCacheBudget.selectedIndex());
        assertEquals(80 * MIB, AudioCacheBudget.limitBytes(AudioCacheBudget.selectedIndex(), null, null));
        assertFalse(prefs.contains(KEY));
        for (int invalid : new int[]{-1, 5, Integer.MAX_VALUE}) {
            prefs.edit().putInt(KEY, invalid).commit();
            SettingsBackupUtil.repairTypes(prefs);
            assertEquals(invalid, prefs.getInt(KEY, -2));
            assertEquals(4, AudioCacheBudget.selectedIndex());
            assertEquals(80 * MIB, AudioCacheBudget.resolve(invalid, true, 0));
            assertFalse(SettingSchema.accepts(KEY, invalid));
        }
        prefs.edit().putFloat(KEY, 1.5f).commit();
        assertEquals(4, AudioCacheBudget.selectedIndex());
        SettingsBackupUtil.repairTypes(prefs);
        assertEquals(1.5f, prefs.getFloat(KEY, -1), 0f);
        prefs.edit().putString(KEY, "bad").commit();
        assertEquals(4, AudioCacheBudget.selectedIndex());
        assertEquals("bad", prefs.getString(KEY, null));
    }

    @Test public void historicIndicesAndExplicit80SurviveTypeRepairAndBackupImport() {
        prefs.edit().putInt("cache_image_limit_index", 2).commit();
        long[] fixed = {32 * MIB, 16 * MIB, 32 * MIB, 64 * MIB, 80 * MIB};
        for (int i = 0; i <= 4; i++) {
            prefs.edit().putString(KEY, String.valueOf(i)).commit();
            SettingsBackupUtil.repairTypes(prefs);
            assertEquals(i, prefs.getInt(KEY, -1));
            assertEquals(i, AudioCacheBudget.selectedIndex());
            assertEquals(fixed[i], AudioCacheBudget.resolve(i, false, AudioCacheBudget.UNKNOWN_SPACE));
            assertTrue(SettingSchema.accepts(KEY, i));
            assertEquals(1, SettingsBackupUtil.importFromJson("{\"cache_audio_limit_index\":" + i + "}"));
            assertEquals(i, prefs.getInt(KEY, -1));
        }
        assertTrue(SettingsBackupUtil.isValidKey(KEY));
        assertEquals(0, SettingsBackupUtil.importFromJson("{\"cache_audio_limit_index\":5}"));
        assertEquals(0, SettingsBackupUtil.importFromJson("{\"cache_audio_limit_index\":1.5}"));
        assertEquals(4, prefs.getInt(KEY, -1));
        assertEquals(2, prefs.getInt("cache_image_limit_index", -1));
    }

    @Test public void explicitAutoDistinguishesLowMemoryKnownFullAndUnknownSpace() {
        assertEquals(16 * MIB, AudioCacheBudget.resolve(0, true, Long.MAX_VALUE));
        assertEquals(16 * MIB, AudioCacheBudget.resolve(0, false, 0));
        assertEquals(16 * MIB, AudioCacheBudget.resolve(0, false, 512 * MIB - 1));
        assertEquals(32 * MIB, AudioCacheBudget.resolve(0, false, 512 * MIB));
        assertEquals(32 * MIB, AudioCacheBudget.resolve(0, false, AudioCacheBudget.UNKNOWN_SPACE));
        assertEquals(80 * MIB, AudioCacheBudget.resolve(4, true, 0));
    }

    @Test public void explicitAutoUsesActualStatFsAndMemoryOnWorkerButFixedChoiceDoesNotProbe() throws Exception {
        ActivityManager am = (ActivityManager) context.getSystemService(Context.ACTIVITY_SERVICE);
        Shadows.shadowOf(am).setMemoryClass(128);
        Shadows.shadowOf(am).setIsLowRamDevice(false);
        File root = temp.newFolder("private-cache-fixture");
        AtomicInteger queries = new AtomicInteger();
        Context checked = new ContextWrapper(context) {
            @Override public Object getSystemService(String name) {
                if (Context.ACTIVITY_SERVICE.equals(name)) {
                    assertNotSame("memory query must be in the background cache operation",
                            Looper.getMainLooper(), Looper.myLooper());
                    queries.incrementAndGet();
                }
                return super.getSystemService(name);
            }
        };
        prefs.edit().putInt(KEY, 4).commit();
        assertEquals(80 * MIB, AudioCacheBudget.limitBytes(AudioCacheBudget.selectedIndex(), checked, root));
        assertEquals(0, queries.get());

        int blocksPerMib = (int) (MIB / ShadowStatFs.BLOCK_SIZE);
        int totalBlocks = 1024 * blocksPerMib;
        try {
            prefs.edit().putInt(KEY, 0).commit();
            ShadowStatFs.registerStats(root, totalBlocks, 0, 0);
            assertEquals(16 * MIB, evaluateOnWorker(checked, root));
            ShadowStatFs.registerStats(root, totalBlocks, 512 * blocksPerMib, 512 * blocksPerMib);
            assertEquals(32 * MIB, evaluateOnWorker(checked, root));
            ShadowStatFs.registerStats(root, 0, 0, 0);
            assertEquals(32 * MIB, evaluateOnWorker(checked, root));
            Shadows.shadowOf(am).setMemoryClass(64);
            assertEquals(16 * MIB, evaluateOnWorker(checked, root));
            assertEquals(4, queries.get());
        } finally { ShadowStatFs.unregisterStats(root); }
    }

    private static long evaluateOnWorker(Context context, File root) throws Exception {
        FutureTask<Long> work = new FutureTask<>(() ->
                AudioCacheBudget.limitBytes(AudioCacheBudget.selectedIndex(), context, root));
        Thread thread = new Thread(work, "audio-budget-probe-fixture");
        thread.start();
        try { return work.get(5, TimeUnit.SECONDS); }
        finally { thread.join(5000); }
    }
}
