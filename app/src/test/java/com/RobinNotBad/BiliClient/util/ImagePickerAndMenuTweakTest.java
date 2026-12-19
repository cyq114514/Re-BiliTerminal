package com.RobinNotBad.BiliClient.util;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import android.content.Context;
import android.content.SharedPreferences;

import androidx.test.core.app.ApplicationProvider;

import com.RobinNotBad.BiliClient.ui.widget.WheelMenuView;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.lang.reflect.Field;

/** 本轮优化回归：qookie 按压缩小、表情光标插入口径、qookie 非圆屏放开。 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33, manifest = Config.NONE)
public class ImagePickerAndMenuTweakTest {

    private SharedPreferences original;
    private SharedPreferences prefs;

    @Before public void prepare() {
        original = SharedPreferencesUtil.sharedPreferences;
        Context context = ApplicationProvider.getApplicationContext();
        prefs = context.getSharedPreferences("tweak_test", 0);
        prefs.edit().clear().commit();
        SharedPreferencesUtil.sharedPreferences = prefs;
    }

    @After public void cleanUp() {
        SharedPreferencesUtil.sharedPreferences = original;
        prefs.edit().clear().commit();
    }

    @Test public void qookiePressShrinksRatherThanEnlarges() throws Exception {
        Field f = WheelMenuView.class.getDeclaredField("PRESS_SHRINK");
        f.setAccessible(true);
        float shrink = f.getFloat(null);
        assertTrue("按压缩放必须小于 1（缩小而非放大）", shrink > 0f && shrink < 1f);
    }

    @Test public void themeSwitchIsPermissionOnlyAndNonRoundCanOptIn() {
        //主题开关只写总许可位，不默认打开菜单/私信样式。
        SharedPreferencesUtil.putBoolean(SharedPreferencesUtil.PLAYER_QOOKIE_GLOBAL_ENABLE, true);
        assertTrue(prefs.getBoolean(SharedPreferencesUtil.PLAYER_QOOKIE_GLOBAL_ENABLE, false));
        assertFalse("开主题不应默认打开菜单样式",
                prefs.getBoolean(SharedPreferencesUtil.QOOKIE_MENU_ENABLE, false));
        assertFalse("开主题不应默认打开私信样式",
                prefs.getBoolean(SharedPreferencesUtil.QOOKIE_PM_COMPOSE_ENABLE, false));

        //主题总开关 + 用户主动开启菜单样式 => 轮盘生效，与屏幕是否圆屏无关。
        assertTrue("非圆屏开主题+菜单样式应可用轮盘",
                QookieWheelPaging.shouldUseWheel(true, true, false));
        //缺少任一条件都不生效
        assertFalse(QookieWheelPaging.shouldUseWheel(false, true, false));
        assertFalse(QookieWheelPaging.shouldUseWheel(true, false, false));

        //播放器样式切回非 qookie 不应连带关掉主题总许可（样式与许可解耦）。
        RoundQookie.setStyle(prefs, 0);
        assertEquals(0, prefs.getInt(SharedPreferencesUtil.PLAYER_UI_STYLE, -1));
        assertTrue("切播放器样式不应关掉主题总许可",
                prefs.getBoolean(SharedPreferencesUtil.PLAYER_QOOKIE_GLOBAL_ENABLE, false));
    }
}
