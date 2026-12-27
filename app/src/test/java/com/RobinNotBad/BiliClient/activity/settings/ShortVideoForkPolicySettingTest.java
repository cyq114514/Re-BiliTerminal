package com.RobinNotBad.BiliClient.activity.settings;

import static org.junit.Assert.assertEquals;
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

/** 实验室里短视频 Fork 策略开关存在且默认打开，关闭时回到上游策略。 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33)
public class ShortVideoForkPolicySettingTest {

    @Test
    public void laboratoryExposesForkPolicySwitchEnabledByDefault() {
        Context context = ApplicationProvider.getApplicationContext();
        List<SettingSection> sections = SettingLaboratoryActivity.buildSections(context);
        SettingSection target = null;
        boolean insideShortVideoSection = false;
        for (SettingSection section : sections) {
            if ("title".equals(section.type) && "短视频".equals(section.name)) {
                insideShortVideoSection = true;
                continue;
            }
            if ("title".equals(section.type)) insideShortVideoSection = false;
            if (SharedPreferencesUtil.SHORT_VIDEO_FORK_POLICY.equals(section.id)) {
                target = section;
                assertTrue("开关应位于短视频分组内", insideShortVideoSection);
            }
        }
        assertNotNull("实验室应包含短视频 Fork 策略开关", target);
        assertEquals("switch", target.type);
        assertEquals("true", target.defaultValue);
        assertTrue(target.name.contains("Fork"));
        assertTrue("说明应写明开关两个方向的行为", target.desc.contains("关闭"));
        assertTrue("说明应说明 fork 策略的加速效果", target.desc.contains("显著"));
    }
}
