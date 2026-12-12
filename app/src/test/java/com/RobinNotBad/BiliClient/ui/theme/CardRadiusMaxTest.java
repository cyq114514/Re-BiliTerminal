package com.RobinNotBad.BiliClient.ui.theme;

import static org.junit.Assert.assertEquals;

import android.content.Context;
import android.content.SharedPreferences;

import androidx.test.core.app.ApplicationProvider;

import com.RobinNotBad.BiliClient.util.SharedPreferencesUtil;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;

import java.lang.reflect.Method;

/**
 * 卡片圆角上限回归用例。
 *
 * <p>背景：圆角上限曾硬编码为 24dp，导致卡片左右两边无法呈现半圆。
 * 上限已放宽到 {@link SharedPreferencesUtil#UI_CARD_RADIUS_MAX}（999dp），
 * MaterialCardView 内部会把超大圆角钳制到卡片高度一半，得到胶囊/半圆效果。
 */
@RunWith(RobolectricTestRunner.class)
public class CardRadiusMaxTest {

    private SharedPreferences sp;
    private SharedPreferences previous;
    private Method cardRadiusDp;

    @Before
    public void setUp() throws Exception {
        Context context = ApplicationProvider.getApplicationContext();
        sp = context.getSharedPreferences("card_radius_max_test", Context.MODE_PRIVATE);
        sp.edit().clear().commit();
        previous = SharedPreferencesUtil.sharedPreferences;
        SharedPreferencesUtil.sharedPreferences = sp;
        cardRadiusDp = UiAlpha.class.getDeclaredMethod("cardRadiusDp");
        cardRadiusDp.setAccessible(true);
    }

    @After
    public void tearDown() {
        sp.edit().clear().commit();
        SharedPreferencesUtil.sharedPreferences = previous;
    }

    private int radius() throws Exception {
        return (Integer) cardRadiusDp.invoke(null);
    }

    @Test
    public void maxIsLargeEnoughForHalfCircle() throws Exception {
        assertEquals("上限应放宽到 999", 999, SharedPreferencesUtil.UI_CARD_RADIUS_MAX);
    }

    @Test
    public void largeRadiusIsNotClampedTo24() throws Exception {
        sp.edit().putInt(SharedPreferencesUtil.UI_CARD_RADIUS, 100).commit();
        assertEquals("100dp 不应被压到 24dp", 100, radius());

        sp.edit().putInt(SharedPreferencesUtil.UI_CARD_RADIUS, 300).commit();
        assertEquals("300dp 不应被压到 24dp", 300, radius());
    }

    @Test
    public void radiusIsClampedToLegalRange() throws Exception {
        sp.edit().putInt(SharedPreferencesUtil.UI_CARD_RADIUS, -5).commit();
        assertEquals("负数应钳到 0", 0, radius());

        sp.edit().putInt(SharedPreferencesUtil.UI_CARD_RADIUS, 1500).commit();
        assertEquals("超过上限应钳到 999", SharedPreferencesUtil.UI_CARD_RADIUS_MAX, radius());
    }

    @Test
    public void defaultRadiusStays10() throws Exception {
        assertEquals("未设置时应回到默认 10dp", 10, radius());
    }
}
