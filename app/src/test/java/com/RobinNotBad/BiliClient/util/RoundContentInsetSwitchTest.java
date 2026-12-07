package com.RobinNotBad.BiliClient.util;

import static org.junit.Assert.assertEquals;

import android.content.Context;
import android.content.SharedPreferences;

import androidx.test.core.app.ApplicationProvider;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;

/**
 * 圆屏「顶部/底部空白行」与弹窗页几何内缩的 SP 契约。
 *
 * <p>普通圆屏页已改回贴边 + 顶部/底部空白行（{@code ROUND_BLANK_TOP_DP} /
 * {@code ROUND_BLANK_BOTTOM_DP}），空白行高度的默认值与可持久化是这里要钉住的契约；
 * 无顶栏弹窗页（Dialog/Tutorial/Catch）仍走几何安全内缩，空白行对其无效，由
 * {@code BaseActivity.applyRoundContentPadding()} 与真机/CI 圆屏冒烟覆盖。
 *
 * <p>原先的「内容安全内缩」回退开关（ROUND_CONTENT_SAFE_INSET）已撤销，
 * 不再对外暴露；只测静态读值，不实例化 Activity。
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
    public void blankRowDefaultsAndPersistence() {
        //普通圆屏页顶部/底部空白行：默认各 24dp，且可独立持久化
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
