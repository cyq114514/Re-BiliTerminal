package com.RobinNotBad.BiliClient.activity.message;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import android.view.View;
import android.widget.EditText;

import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.ui.widget.BowSendButton;
import com.RobinNotBad.BiliClient.util.SharedPreferencesUtil;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;

/**
 * 私信 · 发送页状态机回归（README §6 / 测2）。
 *
 * <p>验证：①初始收起、弓形键显「发私信」；②点击展开、输入区 VISIBLE、弓形键箭头态；
 * ③收起不影响已输入内容（EditText 文本不被清空）；④有新消息纹理只在收起态生效。
 */
@RunWith(RobolectricTestRunner.class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = 33)
public class PrivateMsgStateMachineTest {

    @Before
    public void enableQookie() {
        //状态机是 qookie 图纸页专属：显式打开 qookie 主题开关（现由 PLAYER_QOOKIE_GLOBAL_ENABLE 门控）
        SharedPreferencesUtil.putBoolean(SharedPreferencesUtil.PLAYER_QOOKIE_GLOBAL_ENABLE, true);
    }

    @After
    public void restore() {
        SharedPreferencesUtil.putBoolean(SharedPreferencesUtil.PLAYER_QOOKIE_GLOBAL_ENABLE, false);
    }

    @Test
    public void initialStateIsCollapsed() {
        ActivityController<PrivateMsgActivity> c = Robolectric.buildActivity(PrivateMsgActivity.class);
        PrivateMsgActivity a = c.setup().get();
        assertFalse("初始应为收起态", a.inputExpanded);
        View box = a.findViewById(R.id.layout_input_box);
        assertEquals("收起态输入区应 GONE", View.GONE, box.getVisibility());
        BowSendButton send = a.findViewById(R.id.send_btn);
        assertFalse("收起态弓形键非展开态", send.isExpanded());
        assertEquals("收起态文案应为发私信", "发私信", send.getLabel());
        c.destroy();
    }

    @Test
    public void expandShowsInputAndSendArrow() {
        ActivityController<PrivateMsgActivity> c = Robolectric.buildActivity(PrivateMsgActivity.class);
        PrivateMsgActivity a = c.setup().get();
        a.expandInput();
        assertTrue("点击后应展开", a.inputExpanded);
        assertEquals("展开态输入区应 VISIBLE", View.VISIBLE,
                a.findViewById(R.id.layout_input_box).getVisibility());
        assertTrue("展开态弓形键应为发送箭头",
                ((BowSendButton) a.findViewById(R.id.send_btn)).isExpanded());
        c.destroy();
    }

    @Test
    public void collapseKeepsTypedText() {
        ActivityController<PrivateMsgActivity> c = Robolectric.buildActivity(PrivateMsgActivity.class);
        PrivateMsgActivity a = c.setup().get();
        a.expandInput();
        EditText et = a.findViewById(R.id.msg_input_et);
        et.setText("这是一段不该被收起动作清空的草稿");
        String before = et.getText().toString();

        a.collapseInput(); //滚动/点空白触发收起

        assertFalse("收起后应非展开态", a.inputExpanded);
        assertEquals("收起态输入区应 GONE", View.GONE,
                a.findViewById(R.id.layout_input_box).getVisibility());
        assertEquals("收起绝不能清空已输入内容", before, et.getText().toString());
        assertEquals("收起后文案回到发私信", "发私信",
                ((BowSendButton) a.findViewById(R.id.send_btn)).getLabel());
        c.destroy();
    }

    @Test
    public void newMessageOnlySignalsWhenCollapsed() {
        ActivityController<PrivateMsgActivity> c = Robolectric.buildActivity(PrivateMsgActivity.class);
        PrivateMsgActivity a = c.setup().get();
        BowSendButton send = a.findViewById(R.id.send_btn);
        //收起态收到新消息 → 文案变「新消息」
        a.showNewMessage();
        assertTrue(a.hasNewMessage);
        assertEquals("收起态应显示新消息", "新消息", send.getLabel());
        //展开态收到新消息 → 不打断（文案不被覆盖为「新消息」，保持箭头态）
        a.expandInput();
        a.showNewMessage();
        assertTrue("展开态弓形键应保持发送箭头", send.isExpanded());
        a.clearNewMessage();
        assertFalse(a.hasNewMessage);
        c.destroy();
    }

    /**
     * 陌生人提示横幅：两套布局都要有，且默认不显示（只在"对方未回关 + 从未回复"时才挂出来）。
     *
     * <p>回归背景：四类移植时整份文件取自 fork 旧版，上游 v1.5.1 的这条横幅连布局带逻辑全丢了，
     * 用户看不到"发送数量可能受限"的提示。
     */
    @Test
    public void strangerWarningBannerExistsAndStartsHidden() {
        ActivityController<PrivateMsgActivity> c = Robolectric.buildActivity(PrivateMsgActivity.class);
        PrivateMsgActivity a = c.setup().get();
        View banner = a.findViewById(R.id.stranger_message_warning);
        assertNotNull("qookie 布局缺陌生人提示横幅", banner);
        assertEquals(View.GONE, banner.getVisibility());
    }

    @Test
    public void classicLayoutHasStrangerWarningBannerToo() {
        SharedPreferencesUtil.putBoolean(SharedPreferencesUtil.PLAYER_QOOKIE_GLOBAL_ENABLE, false);
        ActivityController<PrivateMsgActivity> c = Robolectric.buildActivity(PrivateMsgActivity.class);
        PrivateMsgActivity a = c.setup().get();
        View banner = a.findViewById(R.id.stranger_message_warning);
        assertNotNull("经典布局缺陌生人提示横幅", banner);
        assertEquals(View.GONE, banner.getVisibility());
    }
}
