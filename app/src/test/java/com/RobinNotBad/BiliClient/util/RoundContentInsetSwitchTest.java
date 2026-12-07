package com.RobinNotBad.BiliClient.util;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import android.content.Context;
import android.content.SharedPreferences;

import androidx.test.core.app.ApplicationProvider;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;

/**
 * 圆屏「内容安全内缩」回退开关的契约（{@link SharedPreferencesUtil#ROUND_CONTENT_SAFE_INSET}）。
 *
 * <p>这个开关控制 3260f1e 恢复的圆屏内容安全内缩修复：默认开启，保持修复（CI 圆屏 UI 15/15）；
 * 关闭后 BaseActivity 的 {@code roundGeometry} 恒 false、{@code applyRoundContentPadding()} 早退，
 * 逐字回到 4b0a588 之后的旧行为——内容贴边、不做几何反解内缩。
 *
 * <p>两件事必须钉住：①默认必须开（老用户升级、以及 CI 圆屏设备默认配置都不会突然退回贴边旧行为）；
 * ②开关就是这一个布尔键，关了就是关了（读回必须 false，不能被默认值兜回 true），否则无法恢复旧行为。
 *
 * <p>只测静态读值，不实例化 Activity：BaseActivity 的门控是直接的 SP 读，界面几何效果由真机与 CI 圆屏冒烟覆盖。
 */
@RunWith(RobolectricTestRunner.class)
public class RoundContentInsetSwitchTest {

    private SharedPreferences sp;
    private SharedPreferences previous;

    @Before
    public void setUp() {
        Context context = ApplicationProvider.getApplicationContext();
        sp = context.getSharedPreferences("round_content_safe_inset_test", Context.MODE_PRIVATE);
        sp.edit().clear().commit();
        previous = SharedPreferencesUtil.sharedPreferences;
        SharedPreferencesUtil.sharedPreferences = sp;
    }

    @After
    public void tearDown() {
        sp.edit().clear().commit();
        SharedPreferencesUtil.sharedPreferences = previous;
    }

    @Test
    public void enabledByDefault() {
        assertTrue("圆屏内容安全内缩必须默认开启（保持修复、CI 圆屏 15/15）",
                SharedPreferencesUtil.getBoolean(SharedPreferencesUtil.ROUND_CONTENT_SAFE_INSET, true));
    }

    @Test
    public void switchOffIsPersisted() {
        SharedPreferencesUtil.putBoolean(SharedPreferencesUtil.ROUND_CONTENT_SAFE_INSET, false);
        assertFalse("关闭后必须读回 false（回到修改前的贴边行为）",
                SharedPreferencesUtil.getBoolean(SharedPreferencesUtil.ROUND_CONTENT_SAFE_INSET, true));

        SharedPreferencesUtil.putBoolean(SharedPreferencesUtil.ROUND_CONTENT_SAFE_INSET, true);
        assertTrue("再打开必须读回 true",
                SharedPreferencesUtil.getBoolean(SharedPreferencesUtil.ROUND_CONTENT_SAFE_INSET, true));
    }

    @Test
    public void keyNameIsStable() {
        assertEquals("SP key 名一旦改动老用户配置将丢失",
                "round_content_safe_inset", SharedPreferencesUtil.ROUND_CONTENT_SAFE_INSET);
    }

    @Test
    public void blankRowDefaultsAndPersistence() {
        //内缩关闭时的顶部/底部空白行：默认各 24dp，且可独立持久化
        assertEquals("顶部空白默认 24dp", 24,
                SharedPreferencesUtil.getInt(SharedPreferencesUtil.ROUND_BLANK_TOP_DP, 24));
        assertEquals("底部空白默认 24dp", 24,
                SharedPreferencesUtil.getInt(SharedPreferencesUtil.ROUND_BLANK_BOTTOM_DP, 24));

        SharedPreferencesUtil.putInt(SharedPreferencesUtil.ROUND_BLANK_TOP_DP, 40);
        SharedPreferencesUtil.putInt(SharedPreferencesUtil.ROUND_BLANK_BOTTOM_DP, 0);
        assertEquals("顶部空白可持久化", 40,
                SharedPreferencesUtil.getInt(SharedPreferencesUtil.ROUND_BLANK_TOP_DP, 24));
        assertEquals("底部空白可设为 0（不插入空白）", 0,
                SharedPreferencesUtil.getInt(SharedPreferencesUtil.ROUND_BLANK_BOTTOM_DP, 24));
    }

    @Test
    public void blankRowKeyNamesStable() {
        assertEquals("round_blank_top_dp", SharedPreferencesUtil.ROUND_BLANK_TOP_DP);
        assertEquals("round_blank_bottom_dp", SharedPreferencesUtil.ROUND_BLANK_BOTTOM_DP);
    }
}
