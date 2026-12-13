package com.RobinNotBad.BiliClient.activity.message;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import android.view.View;
import android.widget.ImageButton;

import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.ui.widget.BowSendButton;
import com.RobinNotBad.BiliClient.util.SharedPreferencesUtil;

import org.junit.After;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;

/**
 * 私信页 qookie 主题门槛回归（1.5.0-2）：
 * 仅 PLAYER_QOOKIE_GLOBAL_ENABLE（qookie 主题开关，与播放器统一）开启时启用图纸弓形样式；
 * 关闭时保持 1.4.9 经典布局/行为。
 */
@RunWith(RobolectricTestRunner.class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = 33)
public class PrivateMsgThemeGateTest {

    @After
    public void restore() {
        //恢复默认（qookie 主题关闭），避免污染其它测试
        SharedPreferencesUtil.putBoolean(SharedPreferencesUtil.PLAYER_QOOKIE_GLOBAL_ENABLE, false);
    }

    @Test
    public void qookieOnLoadsBlueprintBowButton() {
        SharedPreferencesUtil.putBoolean(SharedPreferencesUtil.PLAYER_QOOKIE_GLOBAL_ENABLE, true);
        ActivityController<PrivateMsgActivity> c = Robolectric.buildActivity(PrivateMsgActivity.class);
        PrivateMsgActivity a = c.setup().get();
        assertTrue("qookie 主题应启用图纸样式", a.qookieStyle);
        View send = a.findViewById(R.id.send_btn);
        assertTrue("qookie 主题发送键应为图纸弓形 BowSendButton", send instanceof BowSendButton);
        c.destroy();
    }

    @Test
    public void qookieOffLoadsClassicImageButton() {
        SharedPreferencesUtil.putBoolean(SharedPreferencesUtil.PLAYER_QOOKIE_GLOBAL_ENABLE, false);
        ActivityController<PrivateMsgActivity> c = Robolectric.buildActivity(PrivateMsgActivity.class);
        PrivateMsgActivity a = c.setup().get();
        assertFalse("关闭 qookie 主题应走经典样式", a.qookieStyle);
        View send = a.findViewById(R.id.send_btn);
        assertTrue("经典主题发送键应为普通 ImageButton", send instanceof ImageButton);
        assertNotNull("经典布局仍须有输入区", a.findViewById(R.id.layout_input_box));
        c.destroy();
    }

    @Test
    public void scrollHideAndRestoreHelpersExist() throws Exception {
        //用户要求：滚动时发私信键隐藏、停滚重现。验证这两个辅助方法与状态字段存在。
        assertNotNull("应有滚动隐藏方法",
                PrivateMsgActivity.class.getDeclaredMethod("onUserScrolling"));
        assertNotNull("应有停滚恢复方法",
                PrivateMsgActivity.class.getDeclaredMethod("scheduleRestoreOnIdle"));
        PrivateMsgActivity.class.getDeclaredField("sendBtnAnimVisible");
        PrivateMsgActivity.class.getDeclaredField("animTimer");
        assertTrue(true);
    }
}
