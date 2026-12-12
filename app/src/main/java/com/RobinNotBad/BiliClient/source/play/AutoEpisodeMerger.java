package com.RobinNotBad.BiliClient.source.play;

import com.RobinNotBad.BiliClient.source.model.SourceChannel;
import com.RobinNotBad.BiliClient.source.model.SourceEpisode;
import com.RobinNotBad.BiliClient.source.model.SourceInfo;
import com.RobinNotBad.BiliClient.source.model.SourceSubject;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 跨源剧集合并器：把各源各线路的剧集按集号合并成统一列表。
 *
 * <p>合并键：数值集号 > 集号原文 > 集名 > 页面 URL。只用下标会把不同站的集串在一起，
 * 所以下标不参与合并。合并后每个 {@link AutoEpisode} 保留全部「源+线路+剧集」目标，
 * 播放/缓存时按目标顺序自动试。
 */
public final class AutoEpisodeMerger {

    private final Map<String, AutoEpisode> merged = new LinkedHashMap<>();

    /**
     * 合并一个源的全部线路。
     *
     * @return 新增的「源+线路+剧集」目标数（用于状态栏显示进度）
     */
    public synchronized int merge(SourceInfo info, SourceSubject subject,
                                   List<SourceChannel> channels) {
        if (info == null || subject == null || channels == null) return 0;
        int added = 0;
        for (SourceChannel channel : channels) {
            if (channel == null || channel.episodes == null) continue;
            for (SourceEpisode episode : channel.episodes) {
                if (episode == null) continue;
                String key = episodeKey(episode);
                AutoEpisode auto = merged.get(key);
                if (auto == null) {
                    auto = new AutoEpisode(episode);
                    merged.put(key, auto);
                }
                if (auto.addTarget(info, subject, channel, episode)) added++;
            }
        }
        return added;
    }

    /** 按集号排序后的快照；探测过程中可反复调用 */
    public synchronized List<AutoEpisode> snapshot() {
        List<AutoEpisode> list = new ArrayList<>(merged.values());
        Collections.sort(list, EPISODE_ORDER);
        return list;
    }

    public synchronized int size() {
        return merged.size();
    }

    public synchronized void clear() {
        merged.clear();
    }

    // ---------------------------------------------------------------- 键与排序

    static String episodeKey(SourceEpisode episode) {
        if (episode.sort > 0) {
            return "s:" + BigDecimal.valueOf(episode.sort).stripTrailingZeros().toPlainString();
        }
        String raw = normalize(episode.sortRaw);
        if (!raw.isEmpty()) return "r:" + raw;
        String name = normalize(episode.name);
        if (!name.isEmpty()) return "n:" + name;
        String url = normalize(episode.pageUrl);
        return "u:" + url;
    }

    private static String normalize(String value) {
        if (value == null) return "";
        String text = value.trim().toLowerCase(Locale.ROOT);
        return text.length() > 96 ? text.substring(0, 96) : text;
    }

    private static final Comparator<AutoEpisode> EPISODE_ORDER = (left, right) -> {
        int bySort = Double.compare(left.display.sort, right.display.sort);
        if (bySort != 0) return bySort;
        int byRaw = normalize(left.display.sortRaw).compareTo(normalize(right.display.sortRaw));
        if (byRaw != 0) return byRaw;
        return normalize(left.display.name).compareTo(normalize(right.display.name));
    };
}