package com.RobinNotBad.BiliClient.ui;

import static org.junit.Assert.assertTrue;
import static org.junit.Assume.assumeTrue;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.SystemClock;

import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;

import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.activity.settings.SettingMainActivity;
import com.RobinNotBad.BiliClient.util.ScreenProfile;
import com.RobinNotBad.BiliClient.util.SharedPreferencesUtil;

import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

/**
 * 诊断/复现测试（UI 卡死与 ANR 专项审计，2026-12-20）：在圆屏设备上开启「列表上下内缩」
 * （screen_center_scroll_enable=true）后打开设置主页，统计 1.5 秒内根窗口的 layout 次数。
 *
 * <p>期望（修复后）：内缩开/关都应只在首帧布局数次（&lt;= 15 次/1.5s）。
 * 若出现持续重排（每帧一次 layout 回调），说明 {@code BaseActivity.allowRoundEdgeScroll}
 * 与 {@code ScreenCenterScroll} 对同一 ScrollView 的 padding 目标互相覆盖形成布局风暴
 * （见审计报告）。
 */
@RunWith(AndroidJUnit4.class)
public class RoundInsetLayoutLoopDeviceTest {
    private static final String KEY_INSET = "screen_center_scroll_enable";
    private static final String KEY_TIPS = "page_echo_tips_enable";
    private static final int LIMIT = 15;

    private Context context;
    private SharedPreferences prefs;
    private Map<String, ?> previous;

    @Before
    public void setUp() {
        context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        prefs = context.getSharedPreferences("default", Context.MODE_PRIVATE);
        previous = prefs.getAll();
        assumeTrue("仅在圆屏（roundUi）设备上运行", ScreenProfile.isRoundUi(context));
    }

    @After
    public void restorePreferences() {
        SharedPreferences.Editor editor = prefs.edit();
        for (String key : new String[]{KEY_INSET, KEY_TIPS}) {
            Object value = previous.get(key);
            if (value instanceof Boolean) editor.putBoolean(key, (Boolean) value);
            else editor.remove(key);
        }
        editor.commit();
    }

    @Test(timeout = 180_000)
    public void settingPageLayoutCountWithInsetOnAndOff() throws Exception {
        prefs.edit().putBoolean(KEY_INSET, false).putBoolean(KEY_TIPS, false).commit();
        int off = countDecorLayouts(1500);
        System.out.println("DIAG round-inset layout events in 1.5s: off=" + off + " padding=" + lastPadding);

        prefs.edit().putBoolean(KEY_INSET, true).commit();
        int on = countDecorLayouts(1500);
        System.out.println("DIAG round-inset layout events in 1.5s: on=" + on + " padding=" + lastPadding);

        assertTrue("开启列表内缩后设置主页持续重排（布局风暴）：off=" + off + "，on=" + on
                + "（阈值 " + LIMIT + " 次/1.5s）", on <= LIMIT);
    }

    private volatile String lastPadding = "";

    private int countDecorLayouts(long ms) {
        AtomicInteger layouts = new AtomicInteger();
        try (ActivityScenario<SettingMainActivity> scenario = ActivityScenario.launch(SettingMainActivity.class)) {
            scenario.onActivity(activity -> {
                final int[] last = new int[]{-1, -1};
                activity.getWindow().getDecorView().addOnLayoutChangeListener(
                        (v, l, t, r, b, ol, ot, or, ob) -> {
                            layouts.incrementAndGet();
                            android.view.View scroll = activity.findViewById(R.id.scrollView);
                            if (scroll != null) {
                                last[0] = scroll.getPaddingTop();
                                last[1] = scroll.getPaddingBottom();
                            }
                        });
                lastPadding = "";
            });
            SystemClock.sleep(ms);
            scenario.onActivity(activity -> {
                android.view.View scroll = activity.findViewById(R.id.scrollView);
                if (scroll != null) {
                    lastPadding = "top=" + scroll.getPaddingTop() + ",bottom=" + scroll.getPaddingBottom()
                            + ",tagg=" + (scroll.getTag(R.id.screen_center_original_padding) != null);
                }
            });
        }
        SystemClock.sleep(200);
        return layouts.get();
    }
}