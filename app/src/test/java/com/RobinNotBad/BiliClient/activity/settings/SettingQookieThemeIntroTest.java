package com.RobinNotBad.BiliClient.activity.settings;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import androidx.test.core.app.ApplicationProvider;

import com.RobinNotBad.BiliClient.activity.user.info.UserInfoActivity;
import com.RobinNotBad.BiliClient.model.SettingSection;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.util.List;

/**
 * qookie 主题设置顶部简介与作者卡片回归（测29）。
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33)
public class SettingQookieThemeIntroTest {

    @Test
    public void introContainsRequiredText() {
        String intro = SettingQookieThemeActivity.THEME_INTRO;
        assertTrue("简介应说明施工阶段", intro.contains("本主题仍处于施工阶段"));
        assertTrue("简介应说明仅支持播放器", intro.contains("目前仅支持播放器"));
        assertTrue("简介应说明别的还在优化", intro.contains("别的还在优化，未落地"));
        assertTrue("简介应邀请圆屏用户测试", intro.contains("诚恳邀请所有圆屏用户参加测试"));
        assertTrue("简介应指名反馈入口", intro.contains("@qcumber100任意动态评论区提出"));
        assertTrue("简介应提示私信易被顶掉", intro.contains("私信容易被顶掉"));
        // The edge-panel layer adds these features and verifies their introduction separately.
        assertFalse("布局层不能宣传尚未上线的快捷入口", intro.contains("快捷入口"));
        assertFalse("布局层不能宣传尚未上线的联动按键", intro.contains("联动按键"));
        assertFalse("布局层不能宣传尚未上线的弹出动画", intro.contains("弹出动画"));
    }

    @Test
    public void introAndAuthorCardAreTopSections() {
        List<SettingSection> sections = SettingQookieThemeActivity.buildSections(
                ApplicationProvider.getApplicationContext());
        assertTrue("简介必须在前三行", sections.size() >= 3);
        assertEquals("text", sections.get(1).type);
        assertEquals(SettingQookieThemeActivity.THEME_INTRO, sections.get(1).desc);
        assertEquals("open", sections.get(2).type);
        assertEquals("@qcumber100", sections.get(2).name);
        assertEquals(UserInfoActivity.class.getName(), sections.get(2).id);
        assertEquals(Long.valueOf(SettingQookieThemeActivity.AUTHOR_MID), sections.get(2).extra);
    }
}
