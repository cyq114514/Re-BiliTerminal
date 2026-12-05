package com.RobinNotBad.BiliClient.activity.message;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import android.content.Context;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.TextView;

import androidx.appcompat.view.ContextThemeWrapper;
import androidx.test.core.app.ApplicationProvider;

import com.RobinNotBad.BiliClient.R;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;

/**
 * 旧版消息页布局回归（2026-12-06 恢复）。
 *
 * <p>1.4.6 的 PR 曾把 activity_message_legacy.xml 整体删除；维护者决定保留旧版消息页和开关，
 * 布局已从 037ff43e 恢复。这里把两版共用的关键 id 钉住：MessageActivity 的绑定逻辑
 * 两版共用同一批 id，缺一个就会在旧版路径上 NPE。
 */
@RunWith(RobolectricTestRunner.class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = 33)
public class MessageLegacyLayoutTest {

    private static View inflate() {
        Context context = new ContextThemeWrapper(
                ApplicationProvider.getApplicationContext(), R.style.Theme_BiliClient);
        return LayoutInflater.from(context).inflate(R.layout.activity_message_legacy, null);
    }

    @Test
    public void legacyLayoutKeepsSharedIds() {
        View root = inflate();
        int[] required = {
                R.id.top, R.id.pageName, R.id.swipeRefreshLayout, R.id.scrollView,
                R.id.reply, R.id.like, R.id.at, R.id.system, R.id.setting_btn,
                R.id.sessions_list, R.id.reply_text, R.id.like_text, R.id.at_text
        };
        for (int id : required) {
            assertNotNull("旧版消息页缺少 id：" + root.getResources().getResourceEntryName(id),
                    root.findViewById(id));
        }
    }

    @Test
    public void legacyLayoutKeepsOldEntryLabels() {
        View root = inflate();
        assertEquals("回复我的", ((TextView) root.findViewById(R.id.reply_text)).getText().toString());
        assertEquals("收到的赞", ((TextView) root.findViewById(R.id.like_text)).getText().toString());
        assertEquals("@我", ((TextView) root.findViewById(R.id.at_text)).getText().toString());
        assertTrue("旧版顶栏标题不能为空",
                ((TextView) root.findViewById(R.id.pageName)).getText().toString().trim().length() > 0);
    }
}