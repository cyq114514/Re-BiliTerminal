package com.RobinNotBad.BiliClient.util;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import android.app.Application;
import android.content.Context;
import android.content.SharedPreferences;

import androidx.test.core.app.ApplicationProvider;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

/** 缓存上限档位：自动档按内存/可用空间取 16/32MB，固定档忽略自动；越界值回落自动。 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33, application = Application.class)
public class CacheBudgetTest {

    private static final long MIB = 1024L * 1024L;

    private Context context;
    private SharedPreferences prefs;
    private SharedPreferences previous;

    @Before
    public void setUp() {
        previous = SharedPreferencesUtil.sharedPreferences;
        context = ApplicationProvider.getApplicationContext();
        prefs = context.getSharedPreferences("test_cache_budget", Context.MODE_PRIVATE);
        prefs.edit().clear().commit();
        SharedPreferencesUtil.sharedPreferences = prefs;
    }

    @After
    public void tearDown() {
        SharedPreferencesUtil.sharedPreferences = previous;
    }

    @Test
    public void chooseIndexIsStoredAsIntAndOutOfRangeFallsBackToAuto() {
        assertEquals(CacheBudget.OPTION_AUTO,
                CacheBudget.optionIndex(context, SharedPreferencesUtil.CACHE_IMAGE_LIMIT));
        prefs.edit().putInt(SharedPreferencesUtil.CACHE_IMAGE_LIMIT, 3).commit();
        assertEquals(3, CacheBudget.optionIndex(context, SharedPreferencesUtil.CACHE_IMAGE_LIMIT));
        // 读侧由 SettingSchema 的 clampedInt 收回 0..3：99 夹到 3，-1 夹到 0
        prefs.edit().putInt(SharedPreferencesUtil.CACHE_IMAGE_LIMIT, 99).commit();
        assertEquals(3, CacheBudget.optionIndex(context, SharedPreferencesUtil.CACHE_IMAGE_LIMIT));
        prefs.edit().putInt(SharedPreferencesUtil.CACHE_IMAGE_LIMIT, -1).commit();
        assertEquals(CacheBudget.OPTION_AUTO,
                CacheBudget.optionIndex(context, SharedPreferencesUtil.CACHE_IMAGE_LIMIT));
        assertEquals("直接传入非法档位也必须回落自动值", 12345L,
                CacheBudget.resolve(99, 12345L));
    }

    @Test
    public void fixedOptionsResolveToExactMegabytes() {
        assertEquals(16 * MIB, CacheBudget.resolve(CacheBudget.OPTION_16MB, 999));
        assertEquals(32 * MIB, CacheBudget.resolve(CacheBudget.OPTION_32MB, 999));
        assertEquals(64 * MIB, CacheBudget.resolve(CacheBudget.OPTION_64MB, 999));
        assertEquals("自动档使用传入的自动值", 12345L,
                CacheBudget.resolve(CacheBudget.OPTION_AUTO, 12345L));
    }

    @Test
    public void autoDropsTo16MbOnLowMemoryOrLowSpace() {
        assertEquals("低内存设备自动档取 16MB", 16 * MIB,
                CacheBudget.autoBytes(true, Long.MAX_VALUE));
        assertEquals("可用空间低于 512MB 自动档取 16MB", 16 * MIB,
                CacheBudget.autoBytes(false, 100 * MIB));
        assertEquals("普通设备自动档取 32MB", 32 * MIB,
                CacheBudget.autoBytes(false, 4096 * MIB));
        assertEquals("取不到可用空间时不误降档", 32 * MIB,
                CacheBudget.autoBytes(false, 0));
    }

    @Test
    public void imageAndAudioLimitsFollowTheirOwnKeys() {
        prefs.edit().putInt(SharedPreferencesUtil.CACHE_IMAGE_LIMIT, CacheBudget.OPTION_64MB)
                .putInt(SharedPreferencesUtil.CACHE_AUDIO_LIMIT, CacheBudget.OPTION_16MB).commit();
        assertEquals(64 * MIB, CacheBudget.imageLimitBytes(context));
        assertEquals(16 * MIB, CacheBudget.audioLimitBytes(context));

        prefs.edit().remove(SharedPreferencesUtil.CACHE_IMAGE_LIMIT)
                .remove(SharedPreferencesUtil.CACHE_AUDIO_LIMIT).commit();
        long auto = CacheBudget.autoBytes(context);
        assertEquals(auto, CacheBudget.imageLimitBytes(context));
        assertEquals(auto, CacheBudget.audioLimitBytes(context));
    }

    @Test
    public void schemaProvidesDefaultsAndRejectsOutOfRangeLimits() {
        assertTrue(SettingSchema.defaultText(SharedPreferencesUtil.CACHE_AUTO_CLEAN, "false")
                .equals("true"));
        assertEquals("0", SettingSchema.defaultText(SharedPreferencesUtil.CACHE_IMAGE_LIMIT, "9"));
        assertEquals("0", SettingSchema.defaultText(SharedPreferencesUtil.CACHE_AUDIO_LIMIT, "9"));
        assertTrue(SettingSchema.accepts(SharedPreferencesUtil.CACHE_IMAGE_LIMIT, 0));
        assertTrue(SettingSchema.accepts(SharedPreferencesUtil.CACHE_IMAGE_LIMIT, 3));
        assertFalse(SettingSchema.accepts(SharedPreferencesUtil.CACHE_IMAGE_LIMIT, 4));
        assertFalse(SettingSchema.accepts(SharedPreferencesUtil.CACHE_AUDIO_LIMIT, -1));
    }
}
