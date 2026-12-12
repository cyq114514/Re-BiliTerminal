package com.RobinNotBad.BiliClient.adapter.message;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import android.app.Application;
import android.content.Context;
import android.content.SharedPreferences;
import android.text.Spanned;
import android.text.TextUtils;
import android.view.View;
import android.widget.TextView;

import androidx.appcompat.view.ContextThemeWrapper;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;
import androidx.test.core.app.ApplicationProvider;

import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.model.PrivateMessage;
import com.RobinNotBad.BiliClient.model.PrivateMsgSession;
import com.RobinNotBad.BiliClient.ui.widget.PrivateNicknameView;
import com.RobinNotBad.BiliClient.util.SharedPreferencesUtil;

import org.json.JSONObject;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;

import java.util.ArrayList;
import java.util.HashMap;

@RunWith(RobolectricTestRunner.class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = 33, application = Application.class)
public class PrivateNicknameLayoutTest {
    @Test public void narrowRowKeepsTheFullNicknameWhilePreviewStillTruncates() throws Exception {
        Context context = new ContextThemeWrapper(
                ApplicationProvider.getApplicationContext(), R.style.Theme_BiliClient);
        SharedPreferences previous = SharedPreferencesUtil.sharedPreferences;
        SharedPreferences prefs = context.getSharedPreferences("private-nickname-test", Context.MODE_PRIVATE);
        prefs.edit().clear().putBoolean("marquee_enable", true)
                .putBoolean(SharedPreferencesUtil.PRIVATE_MSG_UNREAD_BADGE_ENABLE, true).commit();
        SharedPreferencesUtil.sharedPreferences = prefs;
        try {
            PrivateMsgSession session = new PrivateMsgSession();
            session.talkerUid = 42;
            session.talkerName = "一段特别长的私信昵称ABC123456789";
            session.topTs = 1;
            session.unread = 1;
            session.contentType = PrivateMessage.TYPE_TEXT;
            session.content = new JSONObject().put("content", "一条很长的消息预览，只显示第一行，仍应截断。");
            ArrayList<PrivateMsgSession> sessions = new ArrayList<>();
            sessions.add(session);
            PrivateMsgSessionsAdapter adapter = new PrivateMsgSessionsAdapter(context, sessions, new HashMap<>());
            RecyclerView list = new RecyclerView(context);
            list.setLayoutManager(new LinearLayoutManager(context));
            PrivateMsgSessionsAdapter.PrivateMsgSessionsHolder holder = adapter.onCreateViewHolder(list, 0);
            PrivateNicknameView clip = holder.nickname;
            TextView nickname = (TextView) clip.getChildAt(0);
            adapter.onBindViewHolder(holder, 0);
            measure(holder.itemView, 160);

            assertTrue(clip.getWidth() > 0);
            assertTrue(clip.getRight() <= ((View) clip.getParent()).getWidth());
            assertTrue(nickname.getWidth() > clip.getWidth());
            assertEquals(0, nickname.getLayout().getEllipsisCount(0));
            assertTrue(nickname.getText() instanceof Spanned);
            assertTrue(nickname.getText().toString().endsWith("（置顶）" + session.talkerName));
            assertNull(nickname.getEllipsize());
            assertEquals(TextUtils.TruncateAt.END, holder.contentText.getEllipsize());

            // Reuse the same row and opt out of marquee; neither old text nor scroll survives.
            prefs.edit().putBoolean("marquee_enable", false).commit();
            adapter.onBindViewHolder(holder, 0);
            measure(holder.itemView, 160);
            assertEquals(TextUtils.TruncateAt.END, nickname.getEllipsize());
            assertTrue(nickname.getLayout().getEllipsisCount(0) > 0);

            session.unread = 0;
            session.topTs = 0;
            session.talkerName = "短名42";
            adapter.onBindViewHolder(holder, 0);
            measure(holder.itemView, 160);
            assertEquals(session.talkerName, nickname.getText().toString());
            assertEquals(0f, nickname.getTranslationX(), 0f);
            assertEquals(TextUtils.TruncateAt.END, nickname.getEllipsize());
            assertTrue(nickname.getWidth() <= clip.getWidth());
        } finally {
            SharedPreferencesUtil.sharedPreferences = previous;
        }
    }

    private static void measure(View view, int width) {
        view.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
        view.layout(0, 0, width, view.getMeasuredHeight());
    }
}
