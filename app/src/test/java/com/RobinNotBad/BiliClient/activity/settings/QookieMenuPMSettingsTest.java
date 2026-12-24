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
        return firstWithId(s, id) != null;
    }

    private static SettingSection firstWithId(List<SettingSection> s, String id) {
        for (SettingSection x : s) if (x.id != null && x.id.equals(id)) return x;
        return null;
    }

    @Test
    public void themePageHasNewEntries() {
        List<SettingSection> s = SettingQookieThemeActivity.buildSections(ctx());
        assertEquals(9, s.size());
        assertTrue(hasId(s, SettingQookieMenuActivity.class.getName()));
        assertTrue(hasId(s, SettingQookiePrivateMsgActivity.class.getName()));
        assertTrue(hasId(s, SettingQookiePageActivity.class.getName()));
        assertTrue("主题页应有独立的快捷面板设置入口",
                hasId(s, SettingQookieQuickPanelActivity.class.getName()));
    }

    @Test
    public void menuStylePageHasAllSwitches() {
        List<SettingSection> s = SettingQookieMenuActivity.buildSections(ctx());
        assertTrue("应有启用 qookie 菜单样式总开关",
                hasId(s, SharedPreferencesUtil.QOOKIE_MENU_ENABLE));
        //测33：原「菜单页豁免界面边距」开关已删除——qookie 主题启用时自动豁免边距与 density
        assertFalse("旧菜单边距豁免开关应已移除",
                hasId(s, SharedPreferencesUtil.QOOKIE_MENU_PADDING_EXEMPT));
        SettingSection style = firstWithId(s, SharedPreferencesUtil.QOOKIE_MENU_STYLE);
        assertTrue("菜单样式项应存在", style != null);
        assertTrue("菜单样式应改为开关式(switch_int)，不再手输数值", "switch_int".equals(style.type));
        //按钮顺序复用已有排序设置页
        assertTrue(hasId(s, com.RobinNotBad.BiliClient.activity.settings.SortSettingActivity.class.getName()));
        assertTrue(hasId(s, SharedPreferencesUtil.QOOKIE_MENU_HIDE_CONTENT));
        assertTrue(hasId(s, SharedPreferencesUtil.QOOKIE_MENU_SENSITIVITY));
        assertEquals(24, SettingQookieMenuActivity.SENSITIVITY_DEFAULT);
        //A2：名称字号 / 名称轨道半径可自定义
        SettingSection labelSp = firstWithId(s, SharedPreferencesUtil.QOOKIE_MENU_LABEL_SP);
        SettingSection labelRadius = firstWithId(s, SharedPreferencesUtil.QOOKIE_MENU_LABEL_RADIUS);
        assertTrue("应有名称字号设置", labelSp != null && "input_float".equals(labelSp.type));
        assertTrue("应有名称轨道半径设置", labelRadius != null && "input_float".equals(labelRadius.type));
        //本轮：按钮所在轨道半径可调
        SettingSection buttonRing = firstWithId(s, SharedPreferencesUtil.QOOKIE_MENU_BUTTON_RING);
        assertTrue("应有按钮轨道半径设置", buttonRing != null && "input_float".equals(buttonRing.type));
        assertTrue("按钮轨道半径描述应写明默认值", buttonRing.desc.contains("默认 111"));
        //A5：表冠滚动菜单三模式
        SettingSection crown = firstWithId(s, SharedPreferencesUtil.QOOKIE_MENU_CROWN_MODE);
        assertTrue("应有表冠滚动菜单设置", crown != null && "choose_dialog".equals(crown.type));
        assertNotNull("表冠模式应有三选项", crown.extra);
        org.junit.Assert.assertArrayEquals(new String[]{"关", "滚动按钮", "翻页"}, (String[]) crown.extra);
        org.junit.Assert.assertArrayEquals(new int[]{0, 1, 2}, crown.choiceValues);
    }

    @Test
    public void privateMsgPageHasBothSettings() {
        List<SettingSection> s = SettingQookiePrivateMsgActivity.buildSections(ctx());
        assertTrue("应有启用 qookie 私信样式总开关",
                hasId(s, SharedPreferencesUtil.QOOKIE_PM_COMPOSE_ENABLE));
        //测33：原「私信页豁免界面边距」开关已删除——qookie 主题启用时自动豁免边距与 density
        assertFalse("旧私信边距豁免开关应已移除",
                hasId(s, SharedPreferencesUtil.QOOKIE_PM_PADDING_EXEMPT));
        assertTrue(hasId(s, SharedPreferencesUtil.QOOKIE_PM_LONG_PRESS_BOTTOM));
        assertTrue(hasId(s, SharedPreferencesUtil.QOOKIE_PM_HIDE_THRESHOLD_DP));
        assertTrue("应有跳转底部触发阈值设置",
                hasId(s, SharedPreferencesUtil.QOOKIE_PM_FOLLOW_BOTTOM_THRESHOLD_DP));
        assertEquals(48, SettingQookiePrivateMsgActivity.HIDE_THRESHOLD_DEFAULT);
        assertEquals(60, SettingQookiePrivateMsgActivity.FOLLOW_BOTTOM_THRESHOLD_DEFAULT);
        // 数值项旁同时显示默认值与当前值（desc 带“默认”）
        for (SettingSection x : s) {
            if (SharedPreferencesUtil.QOOKIE_PM_HIDE_THRESHOLD_DP.equals(x.id))
                assertTrue(x.desc.contains("默认"));
        }
    }

    @Test
    public void pageStylePageHasNewSwitches() {
        List<SettingSection> s = SettingQookiePageActivity.buildSections(ctx());
        //视频卡片封面样式开关已按需求移到「设置 → 界面设置」，本页不再保留
        assertFalse("封面卡片开关不应再留在 qookie 页面样式页",
                hasId(s, SharedPreferencesUtil.QOOKIE_COVER_CARD_STYLE));
        assertFalse("随滚动刷新按钮已删除，不应再有该开关", hasId(s, SharedPreferencesUtil.REFRESH_SCROLL_BUTTON_ENABLE));
        assertTrue("应有屏幕正中滚动开关", hasId(s, SharedPreferencesUtil.SCREEN_CENTER_SCROLL_ENABLE));
        assertTrue("应有正中滚动上下留白调节", hasId(s, SharedPreferencesUtil.SCREEN_CENTER_GAP_DP));
        //渐隐黑豁免边距功能已整体删除，本页与「界面设置」都不应再有该开关。
        assertFalse("渐隐黑豁免开关不应再留在 qookie 页面样式页",
                hasId(s, "titlebar_fade_padding_exempt"));
        //半圆边缘已按用户要求移除
        for (SettingSection x : s) {
            assertTrue("不应残留半圆边缘开关",
                    x.id == null || !x.id.equals("qookie_half_circle_edge"));
        }
    }

    @Test
    public void quickPanelSettingsMovedToDedicatedPage() {
        //快捷面板设置已分离为独立页，页面样式页不再承载这些项
        List<SettingSection> pageStyle = SettingQookiePageActivity.buildSections(ctx());
        assertFalse("页面样式页不应再有快捷面板开关",
                hasId(pageStyle, SharedPreferencesUtil.QOOKIE_QUICK_ENABLE));

        List<SettingSection> s = SettingQookieQuickPanelActivity.buildSections(ctx());
        //测37：右缘左滑快捷面板——单独开关 + 灵敏度 + 大小 + 名称 + 偏移 + 字号 + 功能自定义入口
        assertTrue("应有快捷面板开关", hasId(s, SharedPreferencesUtil.QOOKIE_QUICK_ENABLE));
        assertTrue("应有灵敏度设置", hasId(s, SharedPreferencesUtil.QOOKIE_QUICK_SENSITIVITY));
        assertTrue("应有面板大小设置", hasId(s, SharedPreferencesUtil.QOOKIE_QUICK_SIZE));
        assertTrue("应有名称开关", hasId(s, SharedPreferencesUtil.QOOKIE_QUICK_LABELS));
        assertTrue("应有水平偏移设置", hasId(s, SharedPreferencesUtil.QOOKIE_QUICK_OFFSET_X));
        assertTrue("应有名称字号设置", hasId(s, SharedPreferencesUtil.QOOKIE_QUICK_LABEL_SP));
        assertTrue("应有功能自定义入口",
                hasId(s, com.RobinNotBad.BiliClient.activity.settings.QookieQuickActionsActivity.class.getName()));
    }

    @Test
    public void quickPanelPageIsRegisteredInSearchIndex() throws Exception {
        java.lang.reflect.Field f = SettingSearchActivity.class.getDeclaredField("AUTO_PAGES");
        f.setAccessible(true);
        Object[] pages = (Object[]) f.get(null);
        boolean found = false;
        for (Object page : pages) {
            java.lang.reflect.Field target = page.getClass().getDeclaredField("target");
            target.setAccessible(true);
            if (target.get(page) == SettingQookieQuickPanelActivity.class) found = true;
        }
        assertTrue("独立快捷面板设置页应注册进设置搜索索引", found);
    }

    @Test
    public void pageStylePageIsRegisteredInSearchIndex() throws Exception {
        //qookie 页面样式页承载「屏幕正中滚动」，必须注册进设置搜索，
        //否则该开关搜不到。反射读 AUTO_PAGES 钉死注册。
        java.lang.reflect.Field f = SettingSearchActivity.class.getDeclaredField("AUTO_PAGES");
        f.setAccessible(true);
        Object[] pages = (Object[]) f.get(null);
        boolean found = false;
        for (Object page : pages) {
            java.lang.reflect.Field target = page.getClass().getDeclaredField("target");
            target.setAccessible(true);
            if (target.get(page) == SettingQookiePageActivity.class) found = true;
        }
        assertTrue("qookie 页面样式页应注册进设置搜索索引", found);
    }

    @Test
    public void menuAndPmPagesAreRegisteredInSearchIndex() throws Exception {
        //菜单/私信页新增启用开关后必须能被搜到，反射读 AUTO_PAGES 钉死注册
        java.lang.reflect.Field f = SettingSearchActivity.class.getDeclaredField("AUTO_PAGES");
        f.setAccessible(true);
        Object[] pages = (Object[]) f.get(null);
        boolean menuFound = false, pmFound = false;
        for (Object page : pages) {
            java.lang.reflect.Field target = page.getClass().getDeclaredField("target");
            target.setAccessible(true);
            Object t = target.get(page);
            if (t == SettingQookieMenuActivity.class) menuFound = true;
            if (t == SettingQookiePrivateMsgActivity.class) pmFound = true;
        }
        assertTrue("qookie 菜单设置页应注册进设置搜索索引", menuFound);
        assertTrue("qookie 私信设置页应注册进设置搜索索引", pmFound);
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
