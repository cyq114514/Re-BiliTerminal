package com.RobinNotBad.BiliClient.util;

import android.util.JsonReader;
import android.util.JsonToken;
import org.json.JSONArray;

import java.io.IOException;
import java.io.StringReader;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;

/** 搜索历史按最新在前保留 60 条；磁盘编码在一个后台线程合并执行。 */
public final class SearchHistoryStore {
    public static final int LIMIT = 60;
    private static final Object LOCK = new Object();
    private static final Executor WRITER = Executors.newSingleThreadExecutor(task -> {
        Thread thread = new Thread(task, "search-history");
        thread.setDaemon(true);
        return thread;
    });
    private static ArrayList<String> pending;
    private static boolean writing;

    private SearchHistoryStore() {}

    public static ArrayList<String> load() {
        // 重建页面时，如果上一次更改尚未落盘，直接使用最新快照。
        synchronized (LOCK) {
            if (pending != null) return new ArrayList<>(pending);
        }
        return parse(SharedPreferencesUtil.getString(SharedPreferencesUtil.search_history, "[]"));
    }

    static ArrayList<String> parse(String json) {
        LinkedHashSet<String> recent = new LinkedHashSet<>();
        if (json == null) return new ArrayList<>();
        try (JsonReader reader = new JsonReader(new StringReader(json))) {
            reader.beginArray();
            // 老版本的存档可能很大；达到上限后不解析剩余条目。
            while (recent.size() < LIMIT && reader.hasNext()) {
                if (reader.peek() != JsonToken.STRING) {
                    reader.skipValue();
                    continue;
                }
                String value = reader.nextString();
                if (!value.trim().isEmpty()) recent.add(value);
            }
        } catch (IOException | IllegalStateException ignored) {
            // 留下已成功读取的条目；历史文件出错也不影响搜索。
        }
        return new ArrayList<>(recent);
    }

    /** 返回原下标：-1 为新增，0 为已是第一条。 */
    public static int record(ArrayList<String> entries, String keyword) {
        int previous = entries.indexOf(keyword);
        if (previous == 0) return 0;
        if (previous >= 0) entries.remove(previous);
        entries.add(0, keyword);
        while (entries.size() > LIMIT) entries.remove(entries.size() - 1);
        return previous;
    }

    public static void save(ArrayList<String> entries) {
        synchronized (LOCK) {
            pending = new ArrayList<>(entries);
            if (writing) return;
            writing = true;
        }
        WRITER.execute(SearchHistoryStore::drain);
    }

    private static void drain() {
        while (true) {
            ArrayList<String> snapshot;
            synchronized (LOCK) {
                snapshot = pending;
            }
            try {
                SharedPreferencesUtil.putString(SharedPreferencesUtil.search_history,
                        new JSONArray(snapshot).toString());
            } catch (RuntimeException e) {
                Logu.w("search-history", "保存搜索历史失败");
            }
            synchronized (LOCK) {
                if (pending == snapshot) {
                    pending = null;
                    writing = false;
                    return;
                }
            }
        }
    }
}
