package com.RobinNotBad.BiliClient.util;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import android.app.Application;
import android.content.Context;
import android.content.SharedPreferences;

import androidx.test.core.app.ApplicationProvider;

import com.RobinNotBad.BiliClient.BiliTerminal;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

/** 表冠默认开启与按页面灵敏度（10%~150%，默认 70%，Qookie 更多 40%）的读写/迁移契约。 */
@RunWith(RobolectricTestRunner.class)
@Config(application = Application.class)
public class RotarySettingsTest {

    private Context previousContext;
    private SharedPreferences previousPrefs;

    @Before
    public void setup() {
        previousContext = BiliTerminal.context;
        previousPrefs = SharedPreferencesUtil.sharedPreferences;
        Context app = ApplicationProvider.getApplicationContext();
        BiliTerminal.context = app;
        SharedPreferences prefs = app.getSharedPreferences("rotary_settings", Context.MODE_PRIVATE);
        prefs.edit().clear().commit();
        SharedPreferencesUtil.sharedPreferences = prefs;
    }

    @After
    public void restore() {
        SharedPreferencesUtil.sharedPreferences = previousPrefs;
        BiliTerminal.context = previousContext;
    }

    @Test
    public void enabledByDefaultUnlessExplicitlyDisabled() {
        Context app = ApplicationProvider.getApplicationContext();
        assertTrue("没设置过开关应默认开启", RotaryScrollHelper.isRotaryEnabled(app));
        SharedPreferencesUtil.putBoolean("ui_rotatory_enable", false);
        assertFalse("用户显式关闭后应尊重", RotaryScrollHelper.isRotaryEnabled(app));
        SharedPreferencesUtil.putBoolean("ui_rotatory_enable", true);
        assertTrue(RotaryScrollHelper.isRotaryEnabled(app));
        //旧设备名检测失败（无 crown 设备）也不影响默认开启
        assertFalse(RotaryScrollHelper.hasRotaryHardware(app));
    }

    @Test
    public void sensitivityDefaultsByPageAndClampsTo10Through150() {
        for (RotaryScrollHelper.RotaryPage page : RotaryScrollHelper.RotaryPage.values()) {
            int expected = page == RotaryScrollHelper.RotaryPage.QOOKIE_MORE ? 40 : 70;
            assertEquals(page.name(), expected, RotaryScrollHelper.sensitivityPercent(page));
            assertEquals(page.name(), expected / 100f, RotaryScrollHelper.scrollMultiplier(page), 0.0001f);
        }
        assertEquals(70, RotaryScrollHelper.sensitivityPercent());
        assertEquals(0.7f, RotaryScrollHelper.scrollMultiplier(RotaryScrollHelper.RotaryPage.LIST), 0.0001f);

        //每个页面独立保存，互不影响
        SharedPreferencesUtil.putInt(RotaryScrollHelper.RotaryPage.LIST.prefKey(), 125);
        assertEquals(125, RotaryScrollHelper.sensitivityPercent(RotaryScrollHelper.RotaryPage.LIST));
        assertEquals(70, RotaryScrollHelper.sensitivityPercent(RotaryScrollHelper.RotaryPage.COMMENT));
        assertEquals(40, RotaryScrollHelper.sensitivityPercent(RotaryScrollHelper.RotaryPage.QOOKIE_MORE));

        SharedPreferencesUtil.putInt(RotaryScrollHelper.RotaryPage.QOOKIE_MORE.prefKey(), 95);
        assertEquals(95, RotaryScrollHelper.sensitivityPercent(RotaryScrollHelper.RotaryPage.QOOKIE_MORE));
        assertEquals(125, RotaryScrollHelper.sensitivityPercent(RotaryScrollHelper.RotaryPage.LIST));

        //越界值夹取到 10~150
        SharedPreferencesUtil.putInt(RotaryScrollHelper.RotaryPage.VIDEO.prefKey(), 5);
        assertEquals(10, RotaryScrollHelper.sensitivityPercent(RotaryScrollHelper.RotaryPage.VIDEO));
        SharedPreferencesUtil.putInt(RotaryScrollHelper.RotaryPage.VIDEO.prefKey(), 999);
        assertEquals(150, RotaryScrollHelper.sensitivityPercent(RotaryScrollHelper.RotaryPage.VIDEO));
    }

    @Test
    public void legacyGlobalAndMultipliersRemainCompatibleFallback() {
        //旧全局键：非 Qookie 更多页面兜底使用，Qookie 更多仍保持默认 40%
        SharedPreferencesUtil.putInt(SharedPreferencesUtil.ROTARY_SENSITIVITY, 85);
        assertEquals(85, RotaryScrollHelper.sensitivityPercent(RotaryScrollHelper.RotaryPage.LIST));
        assertEquals(85, RotaryScrollHelper.sensitivityPercent(RotaryScrollHelper.RotaryPage.VIDEO));
        assertEquals(40, RotaryScrollHelper.sensitivityPercent(RotaryScrollHelper.RotaryPage.QOOKIE_MORE));
        //页面自己的键优先于旧全局键
        SharedPreferencesUtil.putInt(RotaryScrollHelper.RotaryPage.LIST.prefKey(), 60);
        assertEquals(60, RotaryScrollHelper.sensitivityPercent(RotaryScrollHelper.RotaryPage.LIST));
        assertEquals(85, RotaryScrollHelper.sensitivityPercent(RotaryScrollHelper.RotaryPage.DYNAMIC));

        //旧版倍率 key 兜底（没有页面键、也没有旧全局键时）
        SharedPreferencesUtil.sharedPreferences.edit().clear().commit();
        SharedPreferencesUtil.putFloat("ui_rotatory_recycler", 0.5f);
        assertEquals(50, RotaryScrollHelper.sensitivityPercent(RotaryScrollHelper.RotaryPage.LIST));
        SharedPreferencesUtil.putFloat("ui_rotatory_recycler", 2.0f);
        assertEquals(150, RotaryScrollHelper.sensitivityPercent(RotaryScrollHelper.RotaryPage.LIST));
        SharedPreferencesUtil.putFloat("ui_rotatory_recycler", 0f);
        SharedPreferencesUtil.putFloat("ui_rotatory_scroll", 1.2f);
        assertEquals(120, RotaryScrollHelper.sensitivityPercent(RotaryScrollHelper.RotaryPage.LIST));
        assertEquals(40, RotaryScrollHelper.sensitivityPercent(RotaryScrollHelper.RotaryPage.QOOKIE_MORE));
    }

    @Test
    public void pageResolutionCoversVendorAndDetailPages() {
        assertEquals(RotaryScrollHelper.RotaryPage.LIST, RotaryScrollHelper.pageOf(null));
        assertEquals(RotaryScrollHelper.RotaryPage.LIST, RotaryScrollHelper.pageOf(new Object()));
        assertEquals(RotaryScrollHelper.RotaryPage.COMMENT, RotaryScrollHelper.pageOfClassName(
                "com.RobinNotBad.BiliClient.activity.reply.ReplyInfoActivity"));
        assertEquals(RotaryScrollHelper.RotaryPage.DYNAMIC, RotaryScrollHelper.pageOfClassName(
                "com.RobinNotBad.BiliClient.activity.dynamic.DynamicInfoActivity"));
        assertEquals(RotaryScrollHelper.RotaryPage.OPUS, RotaryScrollHelper.pageOfClassName(
                "com.RobinNotBad.BiliClient.activity.article.OpusInfoActivity"));
        assertEquals(RotaryScrollHelper.RotaryPage.OPUS, RotaryScrollHelper.pageOfClassName(
                "com.RobinNotBad.BiliClient.activity.ImageViewerActivity"));
        assertEquals(RotaryScrollHelper.RotaryPage.VIDEO, RotaryScrollHelper.pageOfClassName(
                "com.RobinNotBad.BiliClient.activity.video.info.VideoInfoActivity"));
        assertEquals(RotaryScrollHelper.RotaryPage.VIDEO, RotaryScrollHelper.pageOfClassName(
                "com.RobinNotBad.BiliClient.activity.player.PlayerActivity"));
        assertEquals(RotaryScrollHelper.RotaryPage.AUDIO, RotaryScrollHelper.pageOfClassName(
                "com.RobinNotBad.BiliClient.activity.player.AudioPlayerActivity"));
        assertEquals(RotaryScrollHelper.RotaryPage.LIST, RotaryScrollHelper.pageOfClassName(
                "com.RobinNotBad.BiliClient.activity.user.favorite.FavoriteVideoListActivity"));
    }

    @Test
    public void crownNameRecognizesVendorInputDevices() {
        assertTrue(RotaryScrollHelper.crownName("oplus_crown"));
        assertTrue(RotaryScrollHelper.crownName("rotary_encoder"));
        assertTrue(RotaryScrollHelper.crownName("bezel"));
        assertTrue(RotaryScrollHelper.crownName("表冠"));
        assertFalse(RotaryScrollHelper.crownName("gpio-keys"));
        assertFalse(RotaryScrollHelper.crownName(null));
    }
}
