package com.RobinNotBad.BiliClient.activity.player;

import com.RobinNotBad.BiliClient.model.SubtitleLink;

import org.junit.Test;

import static org.junit.Assert.*;

public class PlayerSubtitlePreferenceTest {
    @Test public void preservesExistingManualDefaultAndSupportsTwoNewModes() {
        assertEquals(PlayerSubtitlePreference.Action.PICK, PlayerSubtitlePreference.startAction(0, true));
        assertEquals(PlayerSubtitlePreference.Action.NONE, PlayerSubtitlePreference.startAction(0, false));
        assertEquals(PlayerSubtitlePreference.Action.CHINESE, PlayerSubtitlePreference.startAction(1, false));
        assertEquals(PlayerSubtitlePreference.Action.NONE, PlayerSubtitlePreference.startAction(2, true));
        assertEquals(PlayerSubtitlePreference.Action.PICK, PlayerSubtitlePreference.startAction(99, true));
    }

    @Test public void prefersHumanChineseRegardlessOfApiOrder() {
        SubtitleLink[] links = {track("中文（自动生成）", true), track("English", false),
                track("繁體中文.json", false), new SubtitleLink(-1, "中文", "null", false)};
        assertEquals(2, PlayerSubtitlePreference.pickChinese(links, true));
    }

    @Test public void aiFallbackRequiresExistingAiPermissionAndSkipsEmptyTrack() {
        SubtitleLink[] links = {null, new SubtitleLink(1, "中文", "", false),
                track("ai-zh-Hans.json", false), track("English", false)};
        assertEquals(-1, PlayerSubtitlePreference.pickChinese(links, false));
        assertEquals(2, PlayerSubtitlePreference.pickChinese(links, true));
        assertEquals(-1, PlayerSubtitlePreference.pickChinese(
                new SubtitleLink[]{track("非中文", false), track("zhuhai", false)}, true));
    }

    @Test public void manualSelectionSupersedesEarlierRequestsAndResetsOnlyOnContentChange() {
        PlayerSubtitlePreference.Session session = new PlayerSubtitlePreference.Session();
        int automatic = session.begin(false);
        int picker = session.begin(true);
        assertFalse(session.current(automatic));
        assertTrue(session.current(picker));
        assertEquals(-1, session.begin(false));
        int chooseOrOff = session.begin(true);
        assertFalse(session.current(picker));
        assertTrue(session.current(chooseOrOff));
        session.reset();
        assertFalse(session.current(chooseOrOff));
        assertTrue(session.current(session.begin(false)));
    }

    private static SubtitleLink track(String language, boolean isAi) {
        return new SubtitleLink(1, language, "track.json", isAi);
    }
}
