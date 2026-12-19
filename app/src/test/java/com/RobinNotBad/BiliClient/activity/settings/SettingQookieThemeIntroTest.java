package com.RobinNotBad.BiliClient.activity.settings;

import static org.junit.Assert.assertEquals;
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
        assertTrue("简介应说明施工阶段", intro.contains("仍在施工"));
        assertTrue("简介应说明已落地播放器", intro.contains("已落地播放器"));
        assertTrue("简介应提到快捷入口", intro.contains("右缘弧形快捷入口"));
        assertTrue("简介应提到时间/标题置顶", intro.contains("时间/标题置顶"));
        assertTrue("简介应说明所有设备可开总开关", intro.contains("所有设备均可开总开关"));
        assertTrue("简介应说明默认关", intro.contains("默认关"));
        assertTrue("简介应指名反馈入口", intro.contains("@qcumber100 任意动态评论区"));
        assertTrue("简介应提示私信易被顶掉", intro.contains("私信易被顶掉"));
        //简短有用：控制在 120 字以内，避免大段堆砌
        assertTrue("简介应简短（120 字以内）", intro.length() <= 120);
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
