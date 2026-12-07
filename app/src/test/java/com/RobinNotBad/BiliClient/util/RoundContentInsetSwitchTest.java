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
 * 圆屏「四边留白」与弹窗页几何内缩的 SP 契约。
 *
 * <p>普通圆屏页用四边可调留白（{@code ROUND_BLANK_TOP_DP} /
 * {@code ROUND_BLANK_BOTTOM_DP} / {@code ROUND_BLANK_LEFT_DP} /
 * {@code ROUND_BLANK_RIGHT_DP}）：顶/底默认各 24dp，左/右默认各 0dp；留白与几何安全区
 * 取较大值（BaseActivity 负责），保证卡片四角不出圆。默认值与可持久化是这里要钉住的契约；
 * 无顶栏弹窗页（Dialog/Tutorial/Catch）仍走几何安全内缩，由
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
        //普通圆屏页顶部/底部留白：默认各 24dp，且可独立持久化
        assertEquals("顶部留白默认 24dp", 24,
                SharedPreferencesUtil.getInt(SharedPreferencesUtil.ROUND_BLANK_TOP_DP, 24));
        assertEquals("底部留白默认 24dp", 24,
                SharedPreferencesUtil.getInt(SharedPreferencesUtil.ROUND_BLANK_BOTTOM_DP, 24));

        SharedPreferencesUtil.putInt(SharedPreferencesUtil.ROUND_BLANK_TOP_DP, 40);
        SharedPreferencesUtil.putInt(SharedPreferencesUtil.ROUND_BLANK_BOTTOM_DP, 0);
        assertEquals("顶部留白可持久化", 40,
                SharedPreferencesUtil.getInt(SharedPreferencesUtil.ROUND_BLANK_TOP_DP, 24));
        assertEquals("底部留白可设为 0（不插入留白）", 0,
                SharedPreferencesUtil.getInt(SharedPreferencesUtil.ROUND_BLANK_BOTTOM_DP, 24));
    }

    @Test
    public void sideBlankDefaultsAndPersistence() {
        //普通圆屏页左/右留白：默认各 0dp（由几何下限兜底保证不出圆），且可独立持久化
        assertEquals("左侧留白默认 0dp", 0,
                SharedPreferencesUtil.getInt(SharedPreferencesUtil.ROUND_BLANK_LEFT_DP, 0));
        assertEquals("右侧留白默认 0dp", 0,
                SharedPreferencesUtil.getInt(SharedPreferencesUtil.ROUND_BLANK_RIGHT_DP, 0));

        SharedPreferencesUtil.putInt(SharedPreferencesUtil.ROUND_BLANK_LEFT_DP, 30);
        SharedPreferencesUtil.putInt(SharedPreferencesUtil.ROUND_BLANK_RIGHT_DP, 12);
        assertEquals("左侧留白可持久化", 30,
                SharedPreferencesUtil.getInt(SharedPreferencesUtil.ROUND_BLANK_LEFT_DP, 0));
        assertEquals("右侧留白可持久化", 12,
                SharedPreferencesUtil.getInt(SharedPreferencesUtil.ROUND_BLANK_RIGHT_DP, 0));
    }

    @Test
    public void blankRowKeyNamesStable() {
        assertEquals("round_blank_top_dp", SharedPreferencesUtil.ROUND_BLANK_TOP_DP);
        assertEquals("round_blank_bottom_dp", SharedPreferencesUtil.ROUND_BLANK_BOTTOM_DP);
        assertEquals("round_blank_left_dp", SharedPreferencesUtil.ROUND_BLANK_LEFT_DP);
        assertEquals("round_blank_right_dp", SharedPreferencesUtil.ROUND_BLANK_RIGHT_DP);
    }
}
