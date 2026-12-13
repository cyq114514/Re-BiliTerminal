package com.RobinNotBad.BiliClient.activity.settings;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import android.content.Context;

import androidx.test.core.app.ApplicationProvider;

import com.RobinNotBad.BiliClient.model.SettingSection;
import com.RobinNotBad.BiliClient.util.SharedPreferencesUtil;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.util.List;

/** qookie 菜单样式 / 私信设置页回归。 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33)
public class QookieMenuPMSettingsTest {

    private static Context ctx() { return ApplicationProvider.getApplicationContext(); }

    private static boolean hasId(List<SettingSection> s, String id) {
        for (SettingSection x : s) if (x.id != null && x.id.equals(id)) return true;
        return false;
    }

    @Test
    public void themePageHasNewEntries() {
        List<SettingSection> s = SettingQookieThemeActivity.buildSections(ctx());
        assertEquals(7, s.size());
        assertTrue(hasId(s, SettingQookieMenuActivity.class.getName()));
        assertTrue(hasId(s, SettingQookiePrivateMsgActivity.class.getName()));
        assertFalse("「页面样式」页承载的随滚动刷新/屏正中滚动本次未保留，入口应一并移除",
                hasId(s, "com.RobinNotBad.BiliClient.activity.settings.SettingQookiePageActivity"));
    }

    @Test
    public void menuStylePageHasAllSwitches() {
        List<SettingSection> s = SettingQookieMenuActivity.buildSections(ctx());
        assertTrue(hasId(s, SharedPreferencesUtil.QOOKIE_MENU_STYLE));
        //按钮顺序复用已有排序设置页
        assertTrue(hasId(s, com.RobinNotBad.BiliClient.activity.settings.SortSettingActivity.class.getName()));
        assertTrue(hasId(s, SharedPreferencesUtil.QOOKIE_MENU_HIDE_CONTENT));
        assertTrue(hasId(s, SharedPreferencesUtil.QOOKIE_MENU_SENSITIVITY));
        assertEquals(24, SettingQookieMenuActivity.SENSITIVITY_DEFAULT);
    }

    @Test
    public void privateMsgPageHasBothSettings() {
        List<SettingSection> s = SettingQookiePrivateMsgActivity.buildSections(ctx());
        assertTrue(hasId(s, SharedPreferencesUtil.QOOKIE_PM_LONG_PRESS_BOTTOM));
        assertTrue(hasId(s, SharedPreferencesUtil.QOOKIE_PM_HIDE_THRESHOLD_DP));
        assertEquals(48, SettingQookiePrivateMsgActivity.HIDE_THRESHOLD_DEFAULT);
        // 数值项旁同时显示默认值与当前值（desc 带“默认”）
        for (SettingSection x : s) {
            if (SharedPreferencesUtil.QOOKIE_PM_HIDE_THRESHOLD_DP.equals(x.id))
                assertTrue(x.desc.contains("默认"));
        }
    }

    @Test
    public void coverCardSwitchMovedToUiSettings() {
        //「界面设置」页布局里应有封面卡片开关，且是一个可勾选的 SwitchMaterial
        android.view.View root = android.view.LayoutInflater.from(
                new androidx.appcompat.view.ContextThemeWrapper(
                        ctx(), com.RobinNotBad.BiliClient.R.style.Theme_BiliClient))
                .inflate(com.RobinNotBad.BiliClient.R.layout.activity_setting_ui, null);
        android.view.View sw = root.findViewById(
                com.RobinNotBad.BiliClient.R.id.switch_cover_card);
        assertNotNull("界面设置页应有视频卡片封面样式开关", sw);
        assertTrue("封面卡片开关应为 SwitchMaterial",
                sw instanceof com.google.android.material.switchmaterial.SwitchMaterial);
    }
}
