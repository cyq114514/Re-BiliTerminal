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

import java.util.List;

/**
 * 「偏好设置 → 视觉与动画」里的开屏文字入口。
 *
 * <p>这个设置从 1.0.2 起就存在（key {@code ui_splashtext}，SplashActivity 至今仍读它），
 * 2026-11-07 设置页重构时条目丢失、读取侧却一直保留。这里把「入口必须在清单里」钉住，
 * 防止下一次重构又把它顺手删掉；同时锁住 type/default，避免写错成数字输入或改了默认文案。
 */
@RunWith(RobolectricTestRunner.class)
public class SettingPrefSplashTextTest {

    @Test
    public void splashTextEntryExistsWithOriginalContract() {
        Context context = ApplicationProvider.getApplicationContext();
        List<SettingSection> sections = SettingPrefActivity.buildSections(context);

        SettingSection target = null;
        for (SettingSection section : sections) {
            if (SharedPreferencesUtil.SPLASH_TEXT.equals(section.id)) {
                target = section;
                break;
            }
        }

        assertNotNull("偏好设置清单缺少 ui_splashtext 入口", target);
        assertEquals("input_string", target.type);
        assertEquals("开屏文字", target.name);
        assertEquals("欢迎使用\nRe：哔哩终端", SharedPreferencesUtil.SPLASH_TEXT_DEFAULT);
        assertEquals(SharedPreferencesUtil.SPLASH_TEXT_DEFAULT, target.defaultValue);
        assertNotNull(target.desc);
        assertTrue("说明里应写明支持换行", target.desc.contains("换行"));
    }
}