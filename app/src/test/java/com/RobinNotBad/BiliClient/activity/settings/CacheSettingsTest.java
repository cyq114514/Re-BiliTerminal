package com.RobinNotBad.BiliClient.activity.settings;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import android.app.Application;
import android.content.Context;
import android.content.SharedPreferences;

import androidx.test.core.app.ApplicationProvider;

import com.RobinNotBad.BiliClient.BiliTerminal;
import com.RobinNotBad.BiliClient.model.SettingSection;
import com.RobinNotBad.BiliClient.util.CacheBudget;
import com.RobinNotBad.BiliClient.util.SharedPreferencesUtil;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.io.File;
import java.util.List;

/** 「下载与存储」页的缓存治理设置项：自动清理开关 + 图片/音频缓存上限档位。 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33, application = Application.class)
public class CacheSettingsTest {

    private Context context;
    private SharedPreferences prefs;
    private SharedPreferences previousPrefs;
    private Context previousContext;

    @Before
    public void setUp() {
        previousContext = BiliTerminal.context;
        previousPrefs = SharedPreferencesUtil.sharedPreferences;
        context = ApplicationProvider.getApplicationContext();
        BiliTerminal.context = context;
        prefs = context.getSharedPreferences("test_cache_settings", Context.MODE_PRIVATE);
        prefs.edit().clear().commit();
        SharedPreferencesUtil.sharedPreferences = prefs;
        File none = new File(context.getCacheDir(), "no-such-cache-settings-dir");
        prefs.edit().putString("save_path_video", new File(none, "video").getAbsolutePath())
                .putString("save_path_pictures", new File(none, "pictures").getAbsolutePath())
                .commit();
    }

    @After
    public void tearDown() {
        SharedPreferencesUtil.sharedPreferences = previousPrefs;
        BiliTerminal.context = previousContext;
    }

    @Test
    public void downloadStoragePageExposesCacheSwitchAndLimits() {
        List<SettingSection> sections = DownloadStorageSettingsActivity.buildSections(context);

        SettingSection autoClean = find(sections, SharedPreferencesUtil.CACHE_AUTO_CLEAN);
        assertNotNull("缺少自动清理过期缓存开关", autoClean);
        assertEquals("switch", autoClean.type);
        assertEquals("自动清理过期缓存", autoClean.name);
        assertEquals("默认开启", "true", autoClean.defaultValue);
        assertTrue("说明应写明不删图片/音频缓存与账号、下载内容",
                autoClean.desc.contains("不删除图片/音频缓存") && autoClean.desc.contains("下载内容"));

        SettingSection imageLimit = find(sections, SharedPreferencesUtil.CACHE_IMAGE_LIMIT);
        assertNotNull("缺少图片缓存上限", imageLimit);
        assertEquals("choose", imageLimit.type);
        assertEquals("图片缓存上限", imageLimit.name);
        assertEquals("默认自动档（下标 0）", "0", imageLimit.defaultValue);
        assertTrue(imageLimit.extra instanceof String[]);
        assertEquals(CacheBudget.OPTION_LABELS.length, ((String[]) imageLimit.extra).length);
        assertEquals("自动（推荐）", ((String[]) imageLimit.extra)[CacheBudget.OPTION_AUTO]);
        assertTrue("说明应写明下次启动生效", imageLimit.desc.contains("下次启动"));

        SettingSection audioLimit = find(sections, SharedPreferencesUtil.CACHE_AUDIO_LIMIT);
        assertNotNull("缺少音频缓存上限", audioLimit);
        assertEquals("choose", audioLimit.type);
        assertEquals("音频缓存上限", audioLimit.name);
        assertEquals("0", audioLimit.defaultValue);
        assertTrue(audioLimit.desc.contains("立即生效"));

        // 存储占用入口仍在
        boolean hasStorageUsage = false;
        for (SettingSection section : sections) {
            if (StorageUsageActivity.class.getName().equals(section.id)) hasStorageUsage = true;
        }
        assertTrue("存储空间占用入口不应丢失", hasStorageUsage);
    }

    @Test
    public void audioFastLoadEntryNoLongerPromisesStale80MbCap() {
        List<SettingSection> sections = SettingTerminalPlayerActivity.buildSections(context);
        SettingSection fastLoad = find(sections, SharedPreferencesUtil.AUDIO_FAST_LOAD);
        assertNotNull("听歌快速加载开关不应丢失", fastLoad);
        assertFalse("旧文案写死 80MB 已不成立: " + fastLoad.desc, fastLoad.desc.contains("80MB"));
        assertTrue(fastLoad.desc.contains("音频缓存上限"));
    }

    private static SettingSection find(List<SettingSection> sections, String id) {
        for (SettingSection section : sections) {
            if (id.equals(section.id)) return section;
        }
        return null;
    }
}
