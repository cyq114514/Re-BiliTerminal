package com.RobinNotBad.BiliClient.activity.message;

import static org.junit.Assert.assertEquals;

import android.widget.EditText;

import com.RobinNotBad.BiliClient.R;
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

import java.lang.reflect.Field;

/**
 * 私信发送回包：不许抹掉用户在等待期间新打的字。
 *
 * <p>回归背景：发送实现原先在后台线程读 {@code contentEt.getText()}，成功回包后无条件
 * {@code setText("")}。弱网下用户等回包时接着输入的内容会被整段吃掉（数据丢失）。
 * 现在点发送时在主线程冻结「文本 + 草稿版本号 + 账号」，只有三样都没变才清空。
 *
 * <p>这里直接驱动 {@code finishTextSend}（回包那一步），把两种时序都钉住。
 */
@RunWith(RobolectricTestRunner.class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = 33)
public class PrivateMsgSendKeepsNewInputTest {

    private static final long ACCOUNT = 41L;
    private static final long PEER = 42L;

    private ActivityController<PrivateMsgActivity> controller;
    private PrivateMsgActivity activity;
    private EditText input;
    private long previousMid;

    @Before
    public void setUp() throws Exception {
        previousMid = SharedPreferencesUtil.getLong(SharedPreferencesUtil.mid, 0);
        SharedPreferencesUtil.putLong(SharedPreferencesUtil.mid, ACCOUNT);
        controller = Robolectric.buildActivity(PrivateMsgActivity.class).setup();
        activity = controller.get();
        input = activity.findViewById(R.id.msg_input_et);
        setField("draftAccountId", ACCOUNT);
        setField("chatVisible", true);
        activity.uid = PEER;
    }

    @After
    public void tearDown() {
        if (controller != null) controller.pause().stop().destroy();
        SharedPreferencesUtil.putLong(SharedPreferencesUtil.mid, previousMid);
    }

    private void setField(String name, Object value) throws Exception {
        Field f = findField(PrivateMsgActivity.class, name);
        f.setAccessible(true);
        f.set(activity, value);
    }

    private static Field findField(Class<?> type, String name) throws NoSuchFieldException {
        Class<?> c = type;
        while (c != null) {
            try {
                return c.getDeclaredField(name);
            } catch (NoSuchFieldException ignored) {
                c = c.getSuperclass();
            }
        }
        throw new NoSuchFieldException(name);
    }

    private void finish(PrivateMsgDraftSnapshot sent, boolean success) throws Exception {
        java.lang.reflect.Method m = PrivateMsgActivity.class.getDeclaredMethod(
                "finishTextSend", PrivateMsgDraftSnapshot.class, String.class, boolean.class);
        m.setAccessible(true);
        m.invoke(activity, sent, PrivateMsgDraftSnapshot.key(ACCOUNT, PEER), success);
    }

    @Test
    public void unchangedEditorIsClearedAfterSuccess() throws Exception {
        input.setText("hello");
        setField("draftRevision", 7L);
        finish(new PrivateMsgDraftSnapshot(ACCOUNT, PEER, 7L, "hello", null), true);
        assertEquals("草稿没动过：发送成功应清空", "", input.getText().toString());
    }

    @Test
    public void textTypedWhileWaitingSurvivesTheReply() throws Exception {
        input.setText("hello");
        setField("draftRevision", 7L);
        PrivateMsgDraftSnapshot sent = new PrivateMsgDraftSnapshot(ACCOUNT, PEER, 7L, "hello", null);

        //用户在等回包时又打了一段（版本号随之自增）
        input.setText("hello 在等回包时新打的字");
        setField("draftRevision", 8L);

        finish(sent, true);

        assertEquals("发送期间新输入的内容不能被抹掉",
                "hello 在等回包时新打的字", input.getText().toString());
    }

    @Test
    public void failedSendKeepsTheOriginalText() throws Exception {
        input.setText("hello");
        setField("draftRevision", 7L);
        finish(new PrivateMsgDraftSnapshot(ACCOUNT, PEER, 7L, "hello", null), false);
        assertEquals("发送失败要保留原文，别让人白打", "hello", input.getText().toString());
    }

    @Test
    public void replyForAnotherAccountIsIgnored() throws Exception {
        input.setText("hello");
        setField("draftRevision", 7L);
        //回包回来时账号已经切走：一个字节都不许动输入框
        SharedPreferencesUtil.putLong(SharedPreferencesUtil.mid, ACCOUNT + 1);
        finish(new PrivateMsgDraftSnapshot(ACCOUNT, PEER, 7L, "hello", null), true);
        assertEquals("账号已切换：不要清空别人的会话", "hello", input.getText().toString());
    }
}
