package com.RobinNotBad.BiliClient.util;

import android.app.Application;
import android.content.Context;
import android.content.SharedPreferences;

import androidx.test.core.app.ApplicationProvider;

import com.RobinNotBad.BiliClient.helper.CustomGlideModule;
import com.bumptech.glide.GlideBuilder;
import com.bumptech.glide.load.engine.cache.DiskLruCacheFactory;
import com.bumptech.glide.load.engine.cache.InternalCacheDiskCacheFactory;

import java.lang.reflect.Field;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33, application = Application.class)
public class ImageCacheBudgetTest {
    private static final long MIB = 1024L * 1024L;
    private static final String KEY = SharedPreferencesUtil.CACHE_IMAGE_LIMIT;
    private Context context;
    private SharedPreferences prefs, previous;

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

    @Test public void upgradeWithoutKeyAndInvalidValuesKeepOriginal64Mb() {
        SettingsBackupUtil.repairTypes(prefs);
        assertEquals("3", SettingSchema.defaultText(KEY, "0"));
        assertEquals(64 * MIB, ImageCacheBudget.limitBytes(context));
        assertFalse("upgrade must not materialize a default", prefs.contains(KEY));
        for (int invalid : new int[]{-1, 4, Integer.MAX_VALUE}) {
            prefs.edit().putInt(KEY, invalid).commit();
            SettingsBackupUtil.repairTypes(prefs);
            assertEquals(64 * MIB, ImageCacheBudget.limitBytes(context));
            assertEquals("discard neither historic nor malformed stored values", invalid, prefs.getInt(KEY, -2));
            assertFalse(SettingSchema.accepts(KEY, invalid));
        }
        prefs.edit().putString(KEY, "not-an-index").commit();
        assertEquals(64 * MIB, ImageCacheBudget.limitBytes(context));
        prefs.edit().putFloat(KEY, 1.5f).commit();
        assertEquals(64 * MIB, ImageCacheBudget.limitBytes(context));
    }

    @Test public void originalExplicitIndicesAndBackupImportRoundTripWithoutDefaultDowngrade() {
        for (int i = 0; i <= 3; i++) {
            // Same on-disk index as #294; numeric strings from legacy backups normalize losslessly.
            prefs.edit().putString(KEY, String.valueOf(i)).commit();
            SettingsBackupUtil.repairTypes(prefs);
            assertEquals(i, prefs.getInt(KEY, -1));
            assertTrue(SettingSchema.accepts(KEY, i));
            if (i == 0) {
                long auto = ImageCacheBudget.limitBytes(context);
                assertTrue(auto == 16 * MIB || auto == 32 * MIB);
            } else {
                assertEquals(new long[]{0, 16 * MIB, 32 * MIB, 64 * MIB}[i],
                        ImageCacheBudget.limitBytes(context));
            }
            assertEquals(1, SettingsBackupUtil.importFromJson("{\"cache_image_limit_index\":" + i + "}"));
            assertEquals(i, prefs.getInt(KEY, -1));
        }
        assertEquals(0, SettingsBackupUtil.importFromJson("{\"cache_image_limit_index\":-1}"));
        assertEquals(0, SettingsBackupUtil.importFromJson("{\"cache_image_limit_index\":1.5}"));
        assertEquals(3, prefs.getInt(KEY, -1));
        assertTrue(SettingsBackupUtil.isValidKey(KEY));
    }

    @Test public void automaticChoiceUsesLowMemoryOrSpaceButUnknownSpaceDoesNotTriggerLowCap() {
        assertEquals(16 * MIB, ImageCacheBudget.automaticBytes(true, Long.MAX_VALUE));
        assertEquals(16 * MIB, ImageCacheBudget.automaticBytes(false, 511 * MIB));
        assertEquals(32 * MIB, ImageCacheBudget.automaticBytes(false, 512 * MIB));
        assertEquals(32 * MIB, ImageCacheBudget.automaticBytes(false, 0));
        assertEquals(32 * MIB, ImageCacheBudget.automaticBytes(false, -1));
        prefs.edit().putInt(KEY, 0).commit();
        long auto = ImageCacheBudget.limitBytes(context);
        assertTrue("explicit auto must take one of the two bounded choices", auto == 16 * MIB || auto == 32 * MIB);
    }

    @Test public void realGlideModuleAppliesSelectedLimitOnlyWhenFactoryIsConfiguredAgain() throws Exception {
        // Test the actual module entry point and Glide 4.13.2's supplied factory, not a source-text match.
        // No production cache files or network touched; the factory is not opened.
        Object initial = factory();
        assertEquals(64 * MIB, size(initial));
        prefs.edit().putInt(KEY, 1).commit();
        assertEquals("existing initialized factory remains unchanged", 64 * MIB, size(initial));
        assertEquals(16 * MIB, size(factory()));
        prefs.edit().putInt(KEY, 2).commit();
        assertEquals(32 * MIB, size(factory()));
        prefs.edit().putInt(KEY, 3).commit();
        assertEquals(64 * MIB, size(factory()));
    }

    private Object factory() throws Exception {
        GlideBuilder builder = new GlideBuilder();
        new CustomGlideModule().applyOptions(context, builder);
        Field field = GlideBuilder.class.getDeclaredField("diskCacheFactory");
        field.setAccessible(true);
        Object factory = field.get(builder);
        assertTrue(factory instanceof InternalCacheDiskCacheFactory);
        return factory;
    }

    private long size(Object factory) throws Exception {
        Field field = DiskLruCacheFactory.class.getDeclaredField("diskCacheSize");
        field.setAccessible(true);
        return field.getLong(factory);
    }
}
