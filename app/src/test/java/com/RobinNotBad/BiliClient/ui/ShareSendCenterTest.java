package com.RobinNotBad.BiliClient.ui;

import static org.junit.Assert.assertTrue;

import android.content.Context;
import android.view.LayoutInflater;
import android.view.View;

import androidx.appcompat.view.ContextThemeWrapper;
import androidx.test.core.app.ApplicationProvider;

import com.RobinNotBad.BiliClient.R;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;

/**
 * 「转发到消息」输入行布局回归：附言输入框与发送键放在同一行——
 * 输入框占剩余宽度，发送键固定在其右侧，两者垂直居中对齐、互不重叠。
 */
@RunWith(RobolectricTestRunner.class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = 33)
public class ShareSendCenterTest {

    @Test
    public void sendButtonSitsBesideInputOnSameRow() {
        Context context = new ContextThemeWrapper(
                ApplicationProvider.getApplicationContext(), R.style.Theme_BiliClient_BottomSheet);
        View root = LayoutInflater.from(context).inflate(R.layout.dialog_share_to_msg, null);

        root.measure(View.MeasureSpec.makeMeasureSpec(384, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(800, View.MeasureSpec.AT_MOST));
        root.layout(0, 0, root.getMeasuredWidth(), root.getMeasuredHeight());

        View input = root.findViewById(R.id.share_input);
        View send = root.findViewById(R.id.share_send);
        assertTrue("输入框与发送键必须存在", input != null && send != null);

        //两者同属一个水平 LinearLayout，getLeft/getTop 相对同一父容器，可直接比较
        //（Robolectric 下 getLocationOnScreen 不可靠，故用相对坐标）
        //同一行：两者垂直中心基本对齐
        int inputVCenter = input.getTop() + input.getHeight() / 2;
        int sendVCenter = send.getTop() + send.getHeight() / 2;
        assertTrue("发送键与输入框必须在同一行：inputY=" + inputVCenter + " sendY=" + sendVCenter,
                Math.abs(inputVCenter - sendVCenter) <= 4);

        //发送键在输入框右侧，且不重叠
        assertTrue("发送键必须位于输入框右侧：inputRight=" + (input.getLeft() + input.getWidth())
                        + " sendLeft=" + send.getLeft(),
                send.getLeft() >= input.getLeft() + input.getWidth());
    }
}