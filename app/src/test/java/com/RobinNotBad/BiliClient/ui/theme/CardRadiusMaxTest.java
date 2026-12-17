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
 * <p>圆角上限已按用户要求从 999dp 改回 24dp：不再支持「填大数值到左右半圆」。
 * 本测试钉住 0-24 的钳制口径。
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
    public void radiusIsClampedTo24() throws Exception {
        sp.edit().putInt(SharedPreferencesUtil.UI_CARD_RADIUS, 100).commit();
        assertEquals("100dp 应被压回 24dp", 24, radius());

        sp.edit().putInt(SharedPreferencesUtil.UI_CARD_RADIUS, 300).commit();
        assertEquals("300dp 应被压回 24dp", 24, radius());

        sp.edit().putInt(SharedPreferencesUtil.UI_CARD_RADIUS, 1500).commit();
        assertEquals("超大值应钳到 24", 24, radius());
    }

    @Test
    public void radiusIsClampedToLegalRange() throws Exception {
        sp.edit().putInt(SharedPreferencesUtil.UI_CARD_RADIUS, -5).commit();
        assertEquals("负数应钳到 0", 0, radius());

        sp.edit().putInt(SharedPreferencesUtil.UI_CARD_RADIUS, 18).commit();
        assertEquals("合法值原样保留", 18, radius());
    }

    @Test
    public void defaultRadiusStays10() throws Exception {
        assertEquals("未设置时应回到默认 10dp", 10, radius());
    }
}
