package com.RobinNotBad.BiliClient.util;

import android.content.Context;
import android.content.SharedPreferences;

import androidx.test.core.app.ApplicationProvider;

import com.RobinNotBad.BiliClient.R;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * 圆屏设备首次询问是否启用 qookie 主题：触发条件与「先问再改」的联动。
 *
 * <p>旧行为是「识别到圆屏就直接改样式、再弹窗告知」，用户反馈不该替自己选，改为询问；
 * 这里钉住三件事：非圆屏不问、已启用不问、问过不再问。
 */
@RunWith(RobolectricTestRunner.class)
public class RoundQookieTest {
    private SharedPreferences prefs;
    private final ScreenProfile.Profile round =
            ScreenProfile.of(466, 466, 2f, true, ScreenProfile.MODE_AUTO, false);

    @Before public void prepare() {
        Context context = ApplicationProvider.getApplicationContext();
        prefs = context.getSharedPreferences("round_qookie_test", 0);
        prefs.edit().clear().commit();
    }

    @After public void cleanUp() {
        prefs.edit().clear().commit();
    }

    @Test public void asksOnlyWhenRoundAndNotEnabledAndNotAsked() {
        assertTrue(RoundQookie.shouldAsk(true, false, false));
        assertFalse("已问过不再问", RoundQookie.shouldAsk(true, false, true));
        assertFalse("已启用不必问", RoundQookie.shouldAsk(true, true, false));
        assertFalse("非圆屏不问", RoundQookie.shouldAsk(false, false, false));
    }

    @Test public void squareAndPhoneAreNotRound() {
        assertFalse(RoundQookie.isRoundScreen(ScreenProfile.of(384, 384, 2f, false, 0, true)));
        assertFalse(RoundQookie.isRoundScreen(ScreenProfile.of(1080, 2400, 3f, false, 0, false)));
        assertFalse("显式选了方屏就不算圆屏",
                RoundQookie.isRoundScreen(ScreenProfile.of(384, 384, 2f, true, ScreenProfile.MODE_SQUARE, true)));
        assertTrue("方屏开了圆屏适配算圆屏",
                RoundQookie.isRoundScreen(ScreenProfile.of(384, 384, 2f, false, ScreenProfile.MODE_ROUND, true)));
        assertTrue(RoundQookie.isRoundScreen(round));
    }

    @Test public void askingStopsAfterUserEnables() {
        assertTrue("圆屏且未启用 → 该问", RoundQookie.shouldAskNow(prefs, round));
        //用户点「启用」：写样式 + 打开开关，此后不再问
        RoundQookie.setStyle(prefs, 2);
        assertEquals(2, prefs.getInt(SharedPreferencesUtil.PLAYER_UI_STYLE, -1));
        assertTrue(prefs.getBoolean(SharedPreferencesUtil.PLAYER_QOOKIE_GLOBAL_ENABLE, false));
        assertFalse(RoundQookie.shouldAskNow(prefs, round));
    }

    @Test public void askingStopsAfterDismiss() {
        //用户点「暂不」：只落「已问过」标志，样式保持原样，也不再追着问
        prefs.edit().putBoolean(SharedPreferencesUtil.QOOKIE_ROUND_PROMPT_SHOWN, true).commit();
        assertFalse(RoundQookie.shouldAskNow(prefs, round));
        assertEquals(-1, prefs.getInt(SharedPreferencesUtil.PLAYER_UI_STYLE, -1));
        assertFalse(prefs.getBoolean(SharedPreferencesUtil.PLAYER_QOOKIE_GLOBAL_ENABLE, false));
    }

    @Test public void askCopyIsUserCopy() {
        Context context = ApplicationProvider.getApplicationContext();
        String title = context.getString(R.string.round_qookie_title);
        String message = context.getString(R.string.round_qookie_intro);
        assertTrue("标题应在问「是否启用」", title.contains("启用 qookie 主题"));
        assertTrue("文案应说明为圆屏而生", message.contains("本主题为圆屏而生"));
        assertTrue("文案应说明仍在施工", message.contains("目前仍然处于施工阶段"));
        assertTrue("文案应邀请圆屏用户测试", message.contains("邀请所有圆屏用户参与测试"));
        assertTrue("文案应给出反馈口径", message.contains("有任何建议或者问题可以即时反馈"));
    }
}
