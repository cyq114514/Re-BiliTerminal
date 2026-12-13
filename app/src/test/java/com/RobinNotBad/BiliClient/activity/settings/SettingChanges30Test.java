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
    public void themePageKeepsIntroAuthorAndPlayerAndLinksNewFeatureSettings() {
        List<SettingSection> s = SettingQookieThemeActivity.buildSections(ctx());
        assertEquals(6, s.size());
        assertEquals("text", s.get(1).type);
        assertEquals("open", s.get(2).type);
        assertEquals("@qcumber100", s.get(2).name);
        assertEquals(UserInfoActivity.class.getName(), s.get(2).id);
        assertEquals("作者卡片应带头像", SettingQookieThemeActivity.AUTHOR_MID, s.get(2).avatarMid);
        assertEquals("播放器设置", s.get(3).name);
        assertEquals(SettingQookiePlayerActivity.class.getName(), s.get(3).id);
        assertEquals("open", s.get(4).type);
        assertEquals(SettingQookiePrivateMsgActivity.class.getName(), s.get(4).id);
        assertEquals("open", s.get(5).type);
        assertEquals(SettingQookieMenuActivity.class.getName(), s.get(5).id);
    }

    @Test
    public void playerPageHoldsAllFormerPlayerSettings() {
        List<SettingSection> s = SettingQookiePlayerActivity.buildSections(ctx());
        assertTrue("全局开关应迁入", hasId(s, SharedPreferencesUtil.PLAYER_QOOKIE_GLOBAL_ENABLE));
        assertTrue("右上随心应迁入", hasId(s, SharedPreferencesUtil.PLAYER_QOOKIE_PLUS_TOP));
        assertTrue("左下随心应迁入", hasId(s, SharedPreferencesUtil.PLAYER_QOOKIE_PLUS_BOTTOM));
        assertTrue("右下随心应迁入", hasId(s, SharedPreferencesUtil.PLAYER_QOOKIE_PLUS_RIGHT));
        assertTrue("锁定按钮应迁入", hasId(s, SharedPreferencesUtil.PLAYER_QOOKIE_LOCK_ENABLE));
        assertTrue("圆周顺序应迁入", hasId(s, SharedPreferencesUtil.PLAYER_QOOKIE_BUTTON_ORDER));
        assertTrue("胶囊操作应迁入", hasId(s, SharedPreferencesUtil.PLAYER_QOOKIE_CAP_ACTION));
        assertTrue("透明度应迁入", hasId(s, SharedPreferencesUtil.PLAYER_QOOKIE_BG_ALPHA));
        assertTrue("按钮对照表入口应迁入", hasName(s, "按钮名称对照表"));
        assertTrue("更多菜单设置入口应迁入", hasName(s, "更多菜单设置"));
    }

    @Test
    public void hidePlaybackButtonIsAnOptInPlayerSetting() {
        SettingSection button = SettingTerminalPlayerActivity.buildSections(ctx()).stream()
                .filter(row -> SharedPreferencesUtil.PLAYER_HIDE_PLAY_BUTTON.equals(row.id))
                .findFirst().orElseThrow(AssertionError::new);
        assertEquals("switch", button.type);
        assertEquals("false", button.defaultValue);
        assertTrue(button.desc.contains("双击画面中央"));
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
