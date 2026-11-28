package com.RobinNotBad.BiliClient.util;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertTrue;

import android.content.Context;
import android.content.SharedPreferences;

import androidx.test.core.app.ApplicationProvider;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;

/**
 * 官网更新源（{@link UpdateManager#OFFICIAL_UPDATE_JSON_URL}）的接入契约。
 *
 * <p>它排在所有 GitHub 通道之前，因此有两件事必须钉死：
 * <ol>
 *   <li>地址必须是 https，且不在 github.com 域下——否则会被
 *       {@link UpdateManager#applyMirror(String, String)} 前缀重写，变成"镜像的镜像"；</li>
 *   <li>APK 下载前缀绝不能是官网地址：官网只给元数据，包体必须从 GitHub/镜像取，
 *       否则下载会落到一个我们没有预期、也无法保证是包体的地址上。</li>
 * </ol>
 */
@RunWith(RobolectricTestRunner.class)
public class UpdateOfficialSourceTest {

    private SharedPreferences sp;
    private SharedPreferences previous;

    @Before
    public void setUp() {
        Context context = ApplicationProvider.getApplicationContext();
        sp = context.getSharedPreferences("update_official_source_test", Context.MODE_PRIVATE);
        sp.edit().clear().commit();
        previous = SharedPreferencesUtil.sharedPreferences;
        SharedPreferencesUtil.sharedPreferences = sp;
    }

    @After
    public void tearDown() {
        sp.edit().clear().commit();
        SharedPreferencesUtil.sharedPreferences = previous;
    }

    @Test
    public void officialUrlIsHttpsAndNotOnGitHub() {
        String url = UpdateManager.OFFICIAL_UPDATE_JSON_URL;
        assertTrue("官网源必须是 https：" + url, url.startsWith("https://"));
        assertTrue("官网源必须指向 update.json：" + url, url.endsWith("update.json"));
        assertTrue("官网源不能落在 github.com 域下（会被镜像前缀重写）：" + url,
                !url.startsWith("https://github.com/"));
    }

    @Test
    public void officialUrlIsNotRewrittenByMirrorPrefix() {
        String url = UpdateManager.OFFICIAL_UPDATE_JSON_URL;
        for (String preset : UpdateManager.MIRROR_PRESETS) {
            assertEquals("镜像前缀不应改写官网地址：" + preset,
                    url, UpdateManager.applyMirror(preset, url));
        }
    }

    @Test
    public void downloadPrefixFallsBackToFirstBuiltinMirrorWhenUserChoseNone() {
        // 未设置镜像：不能回退到直连（无代理网络下 release 资产域不可达，点了下载必然失败）
        assertEquals("", UpdateManager.getMirrorPrefix());
        String prefix = UpdateManager.officialDownloadPrefix();
        assertNotEquals("官网源的下载前缀不能为空（空串 = 直连 GitHub 资产域）", "", prefix);
        assertEquals("应取内置镜像里的第一项", firstBuiltinPreset(), prefix);
        assertTrue("下载前缀必须是 https:// 且以 / 结尾：" + prefix,
                prefix.startsWith("https://") && prefix.endsWith("/"));
    }

    @Test
    public void downloadPrefixRespectsUserMirrorChoice() {
        String user = "https://mirror.example.com/";
        UpdateManager.setMirrorPrefix(user);
        assertEquals("用户显式选择的镜像必须优先", user, UpdateManager.officialDownloadPrefix());
    }

    @Test
    public void downloadPrefixIgnoresBlankUserValue() {
        UpdateManager.setMirrorPrefix("   ");
        assertEquals("空白输入等同于未设置", "",
                UpdateManager.getMirrorPrefix());
        assertEquals(firstBuiltinPreset(), UpdateManager.officialDownloadPrefix());
    }

    @Test
    public void officialFirstIsOnByDefaultAndSwitchable() {
        // 老用户升级后不做任何设置就该走官网首通道
        assertTrue("官网优先必须默认开启", UpdateManager.isOfficialFirstEnabled());
        UpdateManager.setOfficialFirstEnabled(false);
        assertFalse("应能显式关掉（选直连/镜像时由检查页置 false）",
                UpdateManager.isOfficialFirstEnabled());
        UpdateManager.setOfficialFirstEnabled(true);
        assertTrue(UpdateManager.isOfficialFirstEnabled());
    }

    private static String firstBuiltinPreset() {
        for (String preset : UpdateManager.MIRROR_PRESETS) {
            if (!preset.isEmpty()) return preset;
        }
        return "";
    }
}
