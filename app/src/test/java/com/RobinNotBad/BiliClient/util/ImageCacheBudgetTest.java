package com.RobinNotBad.BiliClient.util;

import android.app.ActivityManager;
import android.app.Application;
import android.content.Context;
import android.content.ContextWrapper;
import android.content.SharedPreferences;
import android.os.Looper;

import androidx.test.core.app.ApplicationProvider;

import com.RobinNotBad.BiliClient.helper.CustomGlideModule;
import com.bumptech.glide.GlideBuilder;
import com.bumptech.glide.load.engine.cache.DiskCache;
import com.bumptech.glide.load.engine.cache.DiskLruCacheFactory;
import com.bumptech.glide.load.engine.cache.DiskLruCacheWrapper;
import com.bumptech.glide.load.engine.cache.InternalCacheDiskCacheFactory;

import java.io.File;
import java.lang.reflect.Field;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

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

import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33, application = Application.class)
public class ImageCacheBudgetTest {
    private static final long MIB = 1024L * 1024L;
    private static final String KEY = SharedPreferencesUtil.CACHE_IMAGE_LIMIT;
    private Context context;
    private SharedPreferences prefs, previous;
    @Rule public TemporaryFolder temp = new TemporaryFolder();

    @Before public void setUp() {
        previous = SharedPreferencesUtil.sharedPreferences;
        context = ApplicationProvider.getApplicationContext();
        prefs = context.getSharedPreferences("image-budget-test", Context.MODE_PRIVATE);
        prefs.edit().clear().commit();
        SharedPreferencesUtil.sharedPreferences = prefs;
    }

    @After public void tearDown() {
        SharedPreferencesUtil.sharedPreferences = previous;
    }

    @Test public void upgradeWithoutKeyAndInvalidValuesKeepOriginal64Mb() throws Exception {
        SettingsBackupUtil.repairTypes(prefs);
        assertEquals("3", SettingSchema.defaultText(KEY, "0"));
        assertEquals(64 * MIB, fixedSize(factory(context)));
        assertFalse("upgrade must not materialize a default", prefs.contains(KEY));
        for (int invalid : new int[]{-1, 4, Integer.MAX_VALUE}) {
            prefs.edit().putInt(KEY, invalid).commit();
            SettingsBackupUtil.repairTypes(prefs);
            assertEquals(64 * MIB, fixedSize(factory(context)));
            assertEquals("discard neither historic nor malformed stored values", invalid, prefs.getInt(KEY, -2));
            assertFalse(SettingSchema.accepts(KEY, invalid));
        }
        prefs.edit().putString(KEY, "not-an-index").commit();
        assertEquals(64 * MIB, fixedSize(factory(context)));
        prefs.edit().putFloat(KEY, 1.5f).commit();
        assertEquals(64 * MIB, fixedSize(factory(context)));
    }

    @Test public void originalExplicitIndicesAndBackupImportKeepUserChoices() throws Exception {
        for (int i = 0; i <= 3; i++) {
            prefs.edit().putString(KEY, String.valueOf(i)).commit();
            SettingsBackupUtil.repairTypes(prefs);
            assertEquals(i, prefs.getInt(KEY, -1));
            assertTrue(SettingSchema.accepts(KEY, i));
            if (i == 0) assertFalse(factory(context) instanceof InternalCacheDiskCacheFactory);
            else assertEquals(new long[]{0, 16 * MIB, 32 * MIB, 64 * MIB}[i], fixedSize(factory(context)));
            assertEquals(1, SettingsBackupUtil.importFromJson("{\"cache_image_limit_index\":" + i + "}"));
            assertEquals(i, prefs.getInt(KEY, -1));
        }
        assertEquals(0, SettingsBackupUtil.importFromJson("{\"cache_image_limit_index\":-1}"));
        assertEquals(0, SettingsBackupUtil.importFromJson("{\"cache_image_limit_index\":1.5}"));
        assertEquals(3, prefs.getInt(KEY, -1));
        assertTrue(SettingsBackupUtil.isValidKey(KEY));
    }

    @Test public void automaticChoiceDistinguishesKnownFullDiskFromUnknownSpace() {
        assertEquals(16 * MIB, ImageCacheBudget.automaticBytes(true, Long.MAX_VALUE));
        assertEquals(16 * MIB, ImageCacheBudget.automaticBytes(false, 0));
        assertEquals(16 * MIB, ImageCacheBudget.automaticBytes(false, 511 * MIB));
        assertEquals(32 * MIB, ImageCacheBudget.automaticBytes(false, 512 * MIB));
        assertEquals(32 * MIB, ImageCacheBudget.automaticBytes(false, ImageCacheBudget.UNKNOWN_SPACE));
    }

    @Test public void realGlideModuleAppliesSelectedLimitOnlyWhenFactoryIsConfiguredAgain() throws Exception {
        // No production cache files or network touched; the fixed factory is not opened.
        DiskCache.Factory initial = factory(context);
        assertEquals(64 * MIB, fixedSize(initial));
        prefs.edit().putInt(KEY, 1).commit();
        assertEquals("existing initialized factory remains unchanged", 64 * MIB, fixedSize(initial));
        assertEquals(16 * MIB, fixedSize(factory(context)));
        prefs.edit().putInt(KEY, 2).commit();
        assertEquals(32 * MIB, fixedSize(factory(context)));
        prefs.edit().putInt(KEY, 3).commit();
        assertEquals(64 * MIB, fixedSize(factory(context)));
    }

    @Test public void autoFactoryDefersTheSpaceProbeToWorkerAndFreezesExplicitChoice() throws Exception {
        ActivityManager am = (ActivityManager) context.getSystemService(Context.ACTIVITY_SERVICE);
        Shadows.shadowOf(am).setMemoryClass(128);
        Shadows.shadowOf(am).setIsLowRamDevice(false);
        int blocksPerMib = (int) (MIB / ShadowStatFs.BLOCK_SIZE);
        File root = temp.newFolder("glide-cache");
        AtomicInteger accesses = new AtomicInteger();
        Context fixture = new ContextWrapper(context) {
            @Override public File getCacheDir() {
                assertNotSame("automatic storage probe must be off the main thread",
                        Looper.getMainLooper(), Looper.myLooper());
                accesses.incrementAndGet();
                return root;
            }
        };
        prefs.edit().putInt(KEY, 0).commit();
        DiskCache.Factory auto = factory(fixture); // actual Glide module applyOptions
        assertEquals(0, accesses.get());
        assertNull("defensive unexpected UI build must not inspect storage", auto.build());
        assertEquals(0, accesses.get());
        prefs.edit().putInt(KEY, 3).commit(); // old factory is still the previously selected auto
        assertEquals(64 * MIB, fixedSize(factory(fixture)));
        assertEquals(0, accesses.get());
        try {
            int totalBlocks = 1024 * blocksPerMib;
            ShadowStatFs.registerStats(root, totalBlocks, 0, 0);
            assertEquals(16 * MIB, builtSize(workerBuild(auto)));
            assertEquals(1, accesses.get());
            prefs.edit().putInt(KEY, 0).commit();
            ShadowStatFs.registerStats(root, totalBlocks, 511 * blocksPerMib, 511 * blocksPerMib);
            assertEquals(16 * MIB, builtSize(workerBuild(factory(fixture))));
            ShadowStatFs.registerStats(root, totalBlocks, 512 * blocksPerMib, 512 * blocksPerMib);
            assertEquals(32 * MIB, builtSize(workerBuild(factory(fixture))));
            ShadowStatFs.registerStats(root, 0, 0, 0);
            assertEquals(32 * MIB, builtSize(workerBuild(factory(fixture))));
            assertEquals("one synthetic cache-directory lookup per worker build", 4, accesses.get());
        } finally {
            ShadowStatFs.unregisterStats(root);
        }
    }

    private DiskCache.Factory factory(Context ctx) throws Exception {
        GlideBuilder builder = new GlideBuilder();
        new CustomGlideModule().applyOptions(ctx, builder);
        Field field = GlideBuilder.class.getDeclaredField("diskCacheFactory");
        field.setAccessible(true);
        return (DiskCache.Factory) field.get(builder);
    }

    private long fixedSize(DiskCache.Factory factory) throws Exception {
        assertTrue(factory instanceof InternalCacheDiskCacheFactory);
        Field field = DiskLruCacheFactory.class.getDeclaredField("diskCacheSize");
        field.setAccessible(true);
        return field.getLong(factory);
    }

    private static DiskCache workerBuild(DiskCache.Factory factory) throws Exception {
        FutureTask<DiskCache> task = new FutureTask<>(factory::build);
        Thread worker = new Thread(task, "glide-fixture-worker");
        worker.setDaemon(true);
        worker.start();
        return task.get(5, TimeUnit.SECONDS);
    }

    private long builtSize(DiskCache cache) throws Exception {
        assertTrue(cache instanceof DiskLruCacheWrapper);
        Field field = DiskLruCacheWrapper.class.getDeclaredField("maxSize");
        field.setAccessible(true);
        return field.getLong(cache);
    }
}
