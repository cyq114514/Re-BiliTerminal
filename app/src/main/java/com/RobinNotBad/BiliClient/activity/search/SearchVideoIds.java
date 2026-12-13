package com.RobinNotBad.BiliClient.activity.search;

import java.util.HashSet;

/** 仅由搜索结果页在主线程使用，生命周期与当前列表一致。 */
final class SearchVideoIds {
    private final HashSet<String> seen = new HashSet<>();

    boolean accept(String type, String bvid) {
        // 综合搜索里番剧把 season_id 放在 bvid 字段，不能和稿件共用身份。
        if (!"video".equals(type) || bvid == null || bvid.trim().isEmpty()) return true;
        return seen.add(bvid);
    }

    void clear() {
        seen.clear();
    }
}
