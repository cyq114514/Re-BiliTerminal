package com.RobinNotBad.BiliClient.activity.settings;

import com.RobinNotBad.BiliClient.activity.player.PlayerSubtitlePreference;
import com.RobinNotBad.BiliClient.model.SettingSection;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33)
public class SubtitleStartupSettingsTest {
    @Test public void threeModesAreExposedWithoutReplacingTheExistingPickerAndAiControls() {
        SettingSection startup = null;
        boolean oldPicker = false;
        boolean ai = false;
        for (SettingSection section : SettingTerminalPlayerActivity.buildSections(RuntimeEnvironment.getApplication())) {
            if (PlayerSubtitlePreference.KEY_START_MODE.equals(section.id)) startup = section;
            if ("player_subtitle_autoshow".equals(section.id)) oldPicker = true;
            if ("player_subtitle_ai_allowed".equals(section.id)) ai = true;
        }
        assertNotNull(startup);
        assertEquals(String.valueOf(PlayerSubtitlePreference.DEFAULT_MANUAL), startup.defaultValue);
        assertArrayEquals(new String[]{"手动", "中文", "关闭"}, (String[]) startup.extra);
        assertTrue(oldPicker);
        assertTrue(ai);
    }
}
