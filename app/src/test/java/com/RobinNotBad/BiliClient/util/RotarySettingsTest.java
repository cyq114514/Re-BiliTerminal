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

/** 表冠默认开启与三档灵敏度（详情 / 评论 / 通用，10%~150%，默认 100%）的读写/迁移契约。 */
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
        assertEquals(3, RotaryScrollHelper.RotaryPage.values().length);
        for (RotaryScrollHelper.RotaryPage page : RotaryScrollHelper.RotaryPage.values()) {
            assertEquals(page.name(), 100, RotaryScrollHelper.sensitivityPercent(page));
            assertEquals(page.name(), 1f, RotaryScrollHelper.scrollMultiplier(page), 0.0001f);
        }
        assertEquals(100, RotaryScrollHelper.sensitivityPercent());
        assertEquals(1f, RotaryScrollHelper.scrollMultiplier(RotaryScrollHelper.RotaryPage.GENERAL), 0.0001f);

        //三档独立保存，互不影响
        SharedPreferencesUtil.putInt(RotaryScrollHelper.RotaryPage.DETAIL.prefKey(), 125);
        assertEquals(125, RotaryScrollHelper.sensitivityPercent(RotaryScrollHelper.RotaryPage.DETAIL));
        assertEquals(100, RotaryScrollHelper.sensitivityPercent(RotaryScrollHelper.RotaryPage.COMMENT));
        assertEquals(100, RotaryScrollHelper.sensitivityPercent(RotaryScrollHelper.RotaryPage.GENERAL));

        SharedPreferencesUtil.putInt(RotaryScrollHelper.RotaryPage.COMMENT.prefKey(), 95);
        assertEquals(95, RotaryScrollHelper.sensitivityPercent(RotaryScrollHelper.RotaryPage.COMMENT));
        assertEquals(125, RotaryScrollHelper.sensitivityPercent(RotaryScrollHelper.RotaryPage.DETAIL));

        //越界值夹取到 10~150
        SharedPreferencesUtil.putInt(RotaryScrollHelper.RotaryPage.GENERAL.prefKey(), 5);
        assertEquals(10, RotaryScrollHelper.sensitivityPercent(RotaryScrollHelper.RotaryPage.GENERAL));
        SharedPreferencesUtil.putInt(RotaryScrollHelper.RotaryPage.GENERAL.prefKey(), 999);
        assertEquals(150, RotaryScrollHelper.sensitivityPercent(RotaryScrollHelper.RotaryPage.GENERAL));
    }

    @Test
    public void legacyGlobalAndMultipliersRemainCompatibleFallback() {
        //旧全局键：三档都当作兜底，用户单独设过某档后该档以新键为准
        SharedPreferencesUtil.putInt(SharedPreferencesUtil.ROTARY_SENSITIVITY, 85);
        assertEquals(85, RotaryScrollHelper.sensitivityPercent(RotaryScrollHelper.RotaryPage.DETAIL));
        assertEquals(85, RotaryScrollHelper.sensitivityPercent(RotaryScrollHelper.RotaryPage.COMMENT));
        assertEquals(85, RotaryScrollHelper.sensitivityPercent(RotaryScrollHelper.RotaryPage.GENERAL));
        SharedPreferencesUtil.putInt(RotaryScrollHelper.RotaryPage.DETAIL.prefKey(), 60);
        assertEquals(60, RotaryScrollHelper.sensitivityPercent(RotaryScrollHelper.RotaryPage.DETAIL));
        assertEquals(85, RotaryScrollHelper.sensitivityPercent(RotaryScrollHelper.RotaryPage.COMMENT));

        //旧版倍率 key 兜底（没有档位键、也没有旧全局键时）
        SharedPreferencesUtil.sharedPreferences.edit().clear().commit();
        SharedPreferencesUtil.putFloat("ui_rotatory_recycler", 0.5f);
        assertEquals(50, RotaryScrollHelper.sensitivityPercent(RotaryScrollHelper.RotaryPage.DETAIL));
        SharedPreferencesUtil.putFloat("ui_rotatory_recycler", 2.0f);
        assertEquals(150, RotaryScrollHelper.sensitivityPercent(RotaryScrollHelper.RotaryPage.GENERAL));
        SharedPreferencesUtil.putFloat("ui_rotatory_recycler", 0f);
        SharedPreferencesUtil.putFloat("ui_rotatory_scroll", 1.2f);
        assertEquals(120, RotaryScrollHelper.sensitivityPercent(RotaryScrollHelper.RotaryPage.COMMENT));
    }

    @Test
    public void legacyLowValuesStillClampTo50UntilExplicitPerPageChoice() {
        SharedPreferencesUtil.putInt(SharedPreferencesUtil.ROTARY_SENSITIVITY, 25);
        for (RotaryScrollHelper.RotaryPage page : RotaryScrollHelper.RotaryPage.values()) {
            assertEquals(50, RotaryScrollHelper.sensitivityPercent(page));
        }
        SharedPreferencesUtil.putInt(RotaryScrollHelper.RotaryPage.DETAIL.prefKey(), 25);
        assertEquals(25, RotaryScrollHelper.sensitivityPercent(RotaryScrollHelper.RotaryPage.DETAIL));
        assertEquals(50, RotaryScrollHelper.sensitivityPercent(RotaryScrollHelper.RotaryPage.COMMENT));
        SharedPreferencesUtil.sharedPreferences.edit().clear().commit();
        SharedPreferencesUtil.putFloat("ui_rotatory_scroll", 0.25f);
        assertEquals(50, RotaryScrollHelper.sensitivityPercent());
        SharedPreferencesUtil.putFloat("ui_rotatory_recycler", 0.25f);
        assertEquals(50, RotaryScrollHelper.sensitivityPercent(RotaryScrollHelper.RotaryPage.DETAIL));
    }

    @Test
    public void fractionalPixelsBelongToOneSelectedTargetDirectionAndSensitivity() {
        RotaryScrollHelper.ScrollAccumulator carry = new RotaryScrollHelper.ScrollAccumulator();
        Object detailScope = new Object(), commentsScope = new Object();
        Object detail = new Object(), comments = new Object();
        assertEquals(0, carry.take(detailScope, detail, 10, 0.3f));
        assertEquals(1, carry.take(detailScope, detail, 10, 0.3f));
        // Neither a switch of page nor a new view inside the same page inherits the -0.4 remainder.
        assertEquals(1, carry.take(commentsScope, comments, 150, 0.6f));
        assertEquals(1, carry.take(commentsScope, detail, 150, 0.6f));
        // Reversal cannot apply a previous direction's rounding or residual.
        assertEquals(0, carry.take(commentsScope, detail, 150, -0.3f));
        assertEquals(-1, carry.take(commentsScope, detail, 150, -0.3f));
        assertEquals(-1, carry.take(commentsScope, detail, 10, -0.6f));
        // Overlay/paused or boundary reset clears even when the same list returns.
        carry.reset();
        assertEquals(0, carry.take(commentsScope, detail, 10, -0.3f));
        assertEquals(0, carry.take(commentsScope, null, 10, -0.3f));
        assertEquals(0, carry.take(commentsScope, detail, 10, -0.3f));
    }

    @Test
    public void pageResolutionCoversVendorAndDetailPages() {
        assertEquals(RotaryScrollHelper.RotaryPage.GENERAL, RotaryScrollHelper.pageOf(null));
        assertEquals(RotaryScrollHelper.RotaryPage.GENERAL, RotaryScrollHelper.pageOf(new Object()));
        //评论：独立评论页 + 详情页里的评论列表
        assertEquals(RotaryScrollHelper.RotaryPage.COMMENT, RotaryScrollHelper.pageOfClassName(
                "com.RobinNotBad.BiliClient.activity.reply.ReplyInfoActivity"));
        assertEquals(RotaryScrollHelper.RotaryPage.COMMENT, RotaryScrollHelper.pageOfAdapterName(
                "com.RobinNotBad.BiliClient.adapter.ReplyAdapter",
                RotaryScrollHelper.RotaryPage.DETAIL));
        assertEquals(RotaryScrollHelper.RotaryPage.DETAIL, RotaryScrollHelper.pageOfAdapterName(
                "com.RobinNotBad.BiliClient.adapter.VideoCardAdapter",
                RotaryScrollHelper.RotaryPage.DETAIL));
        //详情：视频详情、动态内页、图文详情
        assertEquals(RotaryScrollHelper.RotaryPage.DETAIL, RotaryScrollHelper.pageOfClassName(
                "com.RobinNotBad.BiliClient.activity.video.info.VideoInfoActivity"));
        assertEquals(RotaryScrollHelper.RotaryPage.DETAIL, RotaryScrollHelper.pageOfClassName(
                "com.RobinNotBad.BiliClient.activity.dynamic.DynamicInfoActivity"));
        assertEquals(RotaryScrollHelper.RotaryPage.DETAIL, RotaryScrollHelper.pageOfClassName(
                "com.RobinNotBad.BiliClient.activity.article.OpusInfoActivity"));
        //动态主列表 / 话题动态列表属于普通列表，走「通用」
        assertEquals(RotaryScrollHelper.RotaryPage.GENERAL, RotaryScrollHelper.pageOfClassName(
                "com.RobinNotBad.BiliClient.activity.dynamic.DynamicActivity"));
        assertEquals(RotaryScrollHelper.RotaryPage.GENERAL, RotaryScrollHelper.pageOfClassName(
                "com.RobinNotBad.BiliClient.activity.dynamic.TopicDynamicActivity"));
        //通用：其余全部（列表、搜索、播放器缩放、Qookie 更多、看图、音频）
        assertEquals(RotaryScrollHelper.RotaryPage.GENERAL, RotaryScrollHelper.pageOfClassName(
                "com.RobinNotBad.BiliClient.activity.ImageViewerActivity"));
        assertEquals(RotaryScrollHelper.RotaryPage.GENERAL, RotaryScrollHelper.pageOfClassName(
                "com.RobinNotBad.BiliClient.activity.player.PlayerActivity"));
        assertEquals(RotaryScrollHelper.RotaryPage.GENERAL, RotaryScrollHelper.pageOfClassName(
                "com.RobinNotBad.BiliClient.activity.player.AudioPlayerActivity"));
        assertEquals(RotaryScrollHelper.RotaryPage.GENERAL, RotaryScrollHelper.pageOfClassName(
                "com.RobinNotBad.BiliClient.activity.user.favorite.FavoriteVideoListActivity"));
        assertEquals(RotaryScrollHelper.RotaryPage.GENERAL, RotaryScrollHelper.pageOfClassName(
                "com.RobinNotBad.BiliClient.activity.settings.SettingUIActivity"));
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
