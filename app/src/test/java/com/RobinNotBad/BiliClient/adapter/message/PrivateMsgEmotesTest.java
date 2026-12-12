package com.RobinNotBad.BiliClient.adapter.message;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import android.app.Application;
import android.content.Context;
import android.text.SpannableStringBuilder;
import android.view.LayoutInflater;

import androidx.appcompat.view.ContextThemeWrapper;
import androidx.test.core.app.ApplicationProvider;

import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.model.PrivateMessage;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Deque;
import java.util.List;

@RunWith(RobolectricTestRunner.class)
@Config(application = Application.class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class PrivateMsgEmotesTest {
    private static final String FIRST = "https://example.invalid/first";
    private static final String SECOND = "https://example.invalid/second";

    @Test
    public void plainTextBindDoesNotScheduleAnyImageWork() throws Exception {
        Fixture f = new Fixture("这只是普通文字，不用下载表情。", "括号不是表情 []", "近似 [笑但没闭合");
        for (int i = 0; i < f.messages.size(); i++) f.adapter.onBindViewHolder(f.holder, i);

        assertEquals("近似 [笑但没闭合", f.holder.textContentTv.getText().toString());
        assertTrue(f.worker.isEmpty());
        assertTrue(f.ui.isEmpty());
        assertTrue(f.imageRequests.isEmpty());
    }

    @Test
    public void matchedResourcesOnlyAndRepeatedTokenLoadsOncePerBind() throws Exception {
        Fixture f = new Fixture("文字 [笑] [笑]");
        f.adapter.onBindViewHolder(f.holder, 0);
        assertEquals("文字 [笑] [笑]", f.holder.textContentTv.getText().toString());
        assertEquals(1, f.worker.size());
        f.worker.removeFirst().run();

        assertEquals(Arrays.asList(FIRST), f.imageRequests);
        f.ui.removeFirst().run();
        assertEquals("完成：文字 [笑] [笑]", f.holder.textContentTv.getText().toString());
    }

    @Test
    public void oldResultCannotReplaceNewTextAtSamePosition() throws Exception {
        Fixture f = new Fixture("旧消息 [笑]");
        f.adapter.onBindViewHolder(f.holder, 0);
        f.worker.removeFirst().run(); // 已解析，UI 回调尚未执行

        f.messages.set(0, message("新消息"));
        f.adapter.onBindViewHolder(f.holder, 0);
        f.ui.removeFirst().run();

        assertEquals("新消息", f.holder.textContentTv.getText().toString());
    }

    @Test
    public void obsoleteQueuedBindDoesNotLoadImages() throws Exception {
        Fixture f = new Fixture("消息 [笑]", "下一条普通文字");
        f.adapter.onBindViewHolder(f.holder, 0);
        f.adapter.onBindViewHolder(f.holder, 1);
        f.worker.removeFirst().run();

        assertTrue(f.imageRequests.isEmpty());
        assertTrue(f.ui.isEmpty());
        assertEquals("下一条普通文字", f.holder.textContentTv.getText().toString());
    }

    @Test
    public void recycledHolderRejectsPendingResult() throws Exception {
        Fixture f = new Fixture("旧消息 [笑]");
        f.adapter.onBindViewHolder(f.holder, 0);
        f.worker.removeFirst().run();
        f.adapter.onViewRecycled(f.holder);
        f.ui.removeFirst().run();
        assertEquals("旧消息 [笑]", f.holder.textContentTv.getText().toString());
    }

    @Test
    public void mergeSkipsOnlyExactDuplicatesAndUpdatesFutureBinds() throws Exception {
        Fixture f = new Fixture("文字 [笑] [新增]");
        f.adapter.addEmotes(new JSONArray()
                .put(entry("[笑]", FIRST, 1))
                .put(entry("[笑]", "https://example.invalid/other-pack", 1))
                .put(entry("[新增]", "https://example.invalid/new", 1))
                .put(entry("", "https://example.invalid/invalid", 1))
                .put(JSONObject.NULL));

        f.adapter.onBindViewHolder(f.holder, 0);
        f.worker.removeFirst().run();
        assertEquals(Arrays.asList(FIRST, "https://example.invalid/other-pack", "https://example.invalid/new"),
                f.imageRequests);
    }

    private static final class Fixture {
        final Deque<Runnable> worker = new ArrayDeque<>();
        final Deque<Runnable> ui = new ArrayDeque<>();
        final List<String> imageRequests = new ArrayList<>();
        final ArrayList<PrivateMessage> messages = new ArrayList<>();
        final PrivateMsgAdapter.ViewHolder holder;
        final PrivateMsgAdapter adapter;

        Fixture(String... contents) throws JSONException {
            Context context = new ContextThemeWrapper(ApplicationProvider.getApplicationContext(),
                    R.style.Theme_BiliClient);
            holder = new PrivateMsgAdapter.ViewHolder(
                    LayoutInflater.from(context).inflate(R.layout.cell_private_msg, null));
            for (String text : contents) messages.add(message(text));
            adapter = new PrivateMsgAdapter(messages, new JSONArray()
                    .put(entry("[笑]", FIRST, 1))
                    .put(entry("[哭]", SECOND, 1)), context, 1, worker::addLast, ui::addLast,
                    (text, matches, ignored) -> {
                        for (PrivateMsgEmotes.Entry match : matches) imageRequests.add(match.url);
                        return new SpannableStringBuilder("完成：" + text);
                    });
        }
    }

    private static PrivateMessage message(String text) throws JSONException {
        return new PrivateMessage(1, PrivateMessage.TYPE_TEXT, new JSONObject().put("content", text),
                0, "fixture", 1, 1);
    }

    private static JSONObject entry(String name, String url, int size) throws JSONException {
        return new JSONObject().put("text", name).put("url", url).put("size", size);
    }
}
