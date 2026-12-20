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

/** 第一批改动设置项契约：更多列表左右显示 + 进入视频默认缩放倍率。 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33)
public class FirstBatchSettingsTest {

    private static Context ctx() { return ApplicationProvider.getApplicationContext(); }

    private static SettingSection firstWithId(List<SettingSection> s, String id) {
        for (SettingSection x : s) if (x.id != null && x.id.equals(id)) return x;
        return null;
    }

    @Test
    public void morePageHasLeftRightChoice() {
        List<SettingSection> s = SettingQookieMoreActivity.buildSections(ctx());
        SettingSection side = firstWithId(s, SharedPreferencesUtil.PLAYER_QOOKIE_MORE_SIDE);
        assertNotNull("更多菜单设置页应有左右显示项", side);
        assertEquals("choose_dialog", side.type);
        assertEquals("0", side.defaultValue);          //默认右侧
        assertTrue(side.extra instanceof String[]);
        String[] labels = (String[]) side.extra;
        assertEquals(2, labels.length);
        assertTrue(labels[0].contains("右"));
        assertTrue(labels[1].contains("左"));
    }

    @Test
    public void playerSettingsHasDefaultZoom() {
        List<SettingSection> s = SettingTerminalPlayerActivity.buildSections(ctx());
        SettingSection zoom = firstWithId(s, SharedPreferencesUtil.PLAYER_DEFAULT_ZOOM);
        assertNotNull("播放器设置页应有默认缩放倍率项", zoom);
        assertEquals("input_float", zoom.type);
        assertEquals("1.0", zoom.defaultValue);        //默认不缩放
    }
}
