package com.RobinNotBad.BiliClient.util;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import android.content.Context;

import androidx.test.core.app.ApplicationProvider;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** 音乐搜索历史：去重置顶、上限裁剪、持久化增删清。 */
@RunWith(RobolectricTestRunner.class)
public class MusicSearchHistoryTest {

    @Test
    public void insertFirstDedupesTrimsAndCapsAtLimit() {
        List<String> base = new ArrayList<>(Arrays.asList("晴天", "夜曲", "晴天"));
        List<String> next = MusicSearchHistory.insertFirst(base, "  稻香  ".trim());
        assertEquals("稻香", next.get(0));
        assertEquals(3, next.size()); // 原列表按插入序去重后正好 3 条

        List<String> many = new ArrayList<>();
        for (int i = 0; i < MusicSearchHistory.LIMIT + 5; i++) {
            many = MusicSearchHistory.insertFirst(many, "kw" + i);
        }
        assertEquals(MusicSearchHistory.LIMIT, many.size());
        assertEquals("kw34", many.get(0));
        assertEquals("kw5", many.get(many.size() - 1));

        assertEquals("[]", MusicSearchHistory.encode(null));
        assertTrue(MusicSearchHistory.parse("not json").isEmpty());
    }

    @Test
    public void persistsRecordRemoveAndClearWithoutTouchingVideoHistory() {
        Context context = ApplicationProvider.getApplicationContext();
        MusicSearchHistory.clear(context);
        assertTrue(MusicSearchHistory.load(context).isEmpty());

        MusicSearchHistory.record(context, "晴天");
        MusicSearchHistory.record(context, "夜曲");
        MusicSearchHistory.record(context, "晴天"); // 再次搜索提到最前，不重复
        List<String> loaded = MusicSearchHistory.load(context);
        assertEquals(Arrays.asList("晴天", "夜曲"), loaded);

        // 不影响 B 站视频搜索历史
        String videoHistoryBefore = SharedPreferencesUtil.getString(
                SharedPreferencesUtil.search_history, "[]");

        loaded = MusicSearchHistory.remove(context, "夜曲");
        assertEquals(Arrays.asList("晴天"), loaded);
        assertEquals(Arrays.asList("晴天"), MusicSearchHistory.load(context));

        MusicSearchHistory.clear(context);
        assertTrue(MusicSearchHistory.load(context).isEmpty());
        assertEquals(videoHistoryBefore, SharedPreferencesUtil.getString(
                SharedPreferencesUtil.search_history, "[]"));
    }
}
