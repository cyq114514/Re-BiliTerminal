package com.RobinNotBad.BiliClient.activity.message;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import android.app.Application;
import android.content.Context;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.EditText;
import android.widget.ImageButton;
import android.widget.ImageView;

import androidx.appcompat.view.ContextThemeWrapper;
import androidx.test.core.app.ApplicationProvider;

import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.ui.widget.BowSendButton;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33, application = Application.class, qualifiers = "w192dp-h192dp-round-watch")
public class QookiePrivateMsgLayoutTest {
    @Test
    public void qookieComposeIsThemeGatedAndOptInOnAnyScreen() {
        //主题总开关作为许可 + 用户主动开启私信样式即可用弓形输入，与屏幕是否圆屏无关。
        assertTrue(PrivateMsgActivity.useQookieCompose(true, true));
        assertFalse(PrivateMsgActivity.useQookieCompose(true, false));
        assertFalse(PrivateMsgActivity.useQookieCompose(false, true));
        assertFalse(PrivateMsgActivity.useQookieCompose(false, false));
    }

    @Test
    public void bothLayoutsKeepIllustrationAndSeparateSendControls() {
        Context context = new ContextThemeWrapper(ApplicationProvider.getApplicationContext(),
                R.style.Theme_BiliClient);
        View classic = LayoutInflater.from(context).inflate(R.layout.activity_private_msg, null);
        View qookie = LayoutInflater.from(context).inflate(R.layout.activity_private_msg_qookie, null);
        for (View layout : new View[] {classic, qookie}) {
            assertTrue(layout.findViewById(R.id.msg_input_et) instanceof EditText);
            assertNotNull(layout.findViewById(R.id.msg_view));
            assertNotNull(layout.findViewById(R.id.pageName));
            View loading = layout.findViewById(R.id.msg_loading);
            assertTrue(loading instanceof ImageView);
            assertEquals(context.getString(R.string.loading_hint), loading.getContentDescription());
        }
        assertTrue(classic.findViewById(R.id.send_btn) instanceof ImageButton);
        assertTrue(qookie.findViewById(R.id.send_btn) instanceof BowSendButton);
        assertEquals(View.GONE, qookie.findViewById(R.id.layout_input_box).getVisibility());
    }

    @Test
    public void qookieInputRowTopAndBottomMarginsAreSymmetric() {
        Context context = new ContextThemeWrapper(ApplicationProvider.getApplicationContext(),
                R.style.Theme_BiliClient);
        View qookie = LayoutInflater.from(context).inflate(R.layout.activity_private_msg_qookie, null);
        //输入框行与上方功能按钮行的间距（6dp），应与下方弓形发送键的间距（6dp）对称。
        android.widget.LinearLayout.LayoutParams inputLp =
                (android.widget.LinearLayout.LayoutParams) qookie.findViewById(R.id.layout_input).getLayoutParams();
        android.widget.LinearLayout.LayoutParams sendLp =
                (android.widget.LinearLayout.LayoutParams) qookie.findViewById(R.id.send_btn).getLayoutParams();
        float density = context.getResources().getDisplayMetrics().density;
        int expected = Math.round(6 * density);
        assertEquals("输入行上间距应为 6dp", expected, inputLp.topMargin);
        assertEquals("发送键上间距应与输入行上间距对称", inputLp.topMargin, sendLp.topMargin);
    }
}
