package com.RobinNotBad.BiliClient.activity.settings;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import android.content.Context;

import androidx.test.core.app.ApplicationProvider;

import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.activity.user.info.UserInfoActivity;
import com.RobinNotBad.BiliClient.model.SettingSection;
import com.RobinNotBad.BiliClient.util.SharedPreferencesUtil;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.util.List;

/** 测30 设置页改动的回归：作者卡片头像、播放器设置收纳、偏好设置去掉版本标题。 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33)
public class SettingChanges30Test {

    private static Context ctx() {
        return ApplicationProvider.getApplicationContext();
    }

    @Test
    public void themePageOnlyKeepsIntroAuthorAndPlayerEntry() {
        List<SettingSection> s = SettingQookieThemeActivity.buildSections(ctx());
        // 8 - 1：「页面样式」入口（随滚动刷新按钮 / 屏幕正中滚动）本次未保留，已从主题页移除
        assertEquals(7, s.size());
        assertEquals("text", s.get(1).type);
        assertEquals("open", s.get(2).type);
        assertEquals("@qcumber100", s.get(2).name);
        assertEquals(UserInfoActivity.class.getName(), s.get(2).id);
        assertEquals("作者卡片应带头像", SettingQookieThemeActivity.AUTHOR_MID, s.get(2).avatarMid);
        //用户要求：qookie 主题全局开关移到上一级、作者卡片下方
        assertEquals("switch_qookie_global", s.get(3).type);
        assertEquals(SharedPreferencesUtil.PLAYER_QOOKIE_GLOBAL_ENABLE, s.get(3).id);
        assertEquals("播放器设置", s.get(4).name);
        assertEquals(SettingQookiePlayerActivity.class.getName(), s.get(4).id);
    }

    @Test
    public void playerPageHoldsAllFormerPlayerSettings() {
        List<SettingSection> s = SettingQookiePlayerActivity.buildSections(ctx());
        //全局开关已移到上一级 qookie 主题设置页，不再在本页
        assertFalse("全局开关应已移出播放器页", hasId(s, SharedPreferencesUtil.PLAYER_QOOKIE_GLOBAL_ENABLE));
        assertTrue("右上随心应迁入", hasId(s, SharedPreferencesUtil.PLAYER_QOOKIE_PLUS_TOP));
        assertTrue("左下随心应迁入", hasId(s, SharedPreferencesUtil.PLAYER_QOOKIE_PLUS_BOTTOM));
        assertTrue("右下随心应迁入", hasId(s, SharedPreferencesUtil.PLAYER_QOOKIE_PLUS_RIGHT));
        assertTrue("锁定按钮应迁入", hasId(s, SharedPreferencesUtil.PLAYER_QOOKIE_LOCK_ENABLE));
        assertFalse("圆周顺序卡片应删除", hasId(s, SharedPreferencesUtil.PLAYER_QOOKIE_BUTTON_ORDER));
        assertTrue("胶囊操作应迁入", hasId(s, SharedPreferencesUtil.PLAYER_QOOKIE_CAP_ACTION));
        assertTrue("透明度应迁入", hasId(s, SharedPreferencesUtil.PLAYER_QOOKIE_BG_ALPHA));
        assertFalse("按钮对照表入口应删除", hasName(s, "按钮名称对照表"));
        assertTrue("更多菜单设置入口应迁入", hasName(s, "更多菜单设置"));
        //测42：删除播放器设置页首张空的「播放器设置」标题卡片（其下无归属设置项）
        assertFalse("空的播放器设置标题卡片应删除", hasName(s, "播放器设置"));
        assertEquals("随心按钮应为首张卡片", "title", s.get(0).type);
        assertEquals("随心按钮", s.get(0).name);
    }

    @Test
    public void prefPageHasNo145Title() {
        List<SettingSection> s = SettingPrefActivity.buildSections(ctx());
        for (SettingSection item : s) {
            assertFalse("偏好设置不应再显示 1.4.5 标题行",
                    item.name != null && item.name.contains("1.4.5"));
        }
    }

    @Test
    public void specialLoginPasteButtonLabelExists() {
        assertNotNull(ctx().getString(R.string.btn_login_paste));
        assertEquals("粘贴并登录", ctx().getString(R.string.btn_login_paste));
    }

    private static boolean hasId(List<SettingSection> s, String id) {
        for (SettingSection item : s) if (id.equals(item.id)) return true;
        return false;
    }

    private static boolean hasName(List<SettingSection> s, String name) {
        for (SettingSection item : s) if (name.equals(item.name)) return true;
        return false;
    }
}
