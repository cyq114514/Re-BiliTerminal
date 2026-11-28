package com.RobinNotBad.BiliClient.source.play;

import com.RobinNotBad.BiliClient.source.model.SourceChannel;
import com.RobinNotBad.BiliClient.source.model.SourceEpisode;
import com.RobinNotBad.BiliClient.source.model.SourceInfo;
import com.RobinNotBad.BiliClient.source.model.SourceSubject;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * 跨源合并后的「一集」：同一集号在多个源/线路上的解析目标。
 *
 * <p>合并键优先用数值集号（{@link SourceEpisode#sort}），解析不出时退集号原文/集名；
 * 这样 A 站第 2 话和 B 站第 2 话会进同一条，而特别篇不会和正片撞在一起。
 */
public final class AutoEpisode {

    /** 展示用剧集（取第一个命中源的名字/集号；名字为空时按集号补一个，避免列表串号） */
    public final SourceEpisode display;
    /** 可尝试的 源+线路+剧集 目标，按探测到的顺序排列 */
    public final List<Target> targets = new ArrayList<>();
    private final Set<String> targetKeys = new HashSet<>();

    public AutoEpisode(SourceEpisode source) {
        SourceEpisode src = source == null ? new SourceEpisode() : source;
        SourceEpisode copy = new SourceEpisode();
        copy.name = src.name;
        copy.sort = src.sort;
        copy.sortRaw = src.sortRaw;
        copy.pageUrl = src.pageUrl;
        copy.index = src.index;
        copy.channelId = src.channelId;
        copy.channelIndex = src.channelIndex;
        copy.sourceId = src.sourceId;
        copy.directMediaUrl = src.directMediaUrl;
        if (copy.name == null || copy.name.trim().isEmpty()) {
            String raw = copy.sortRaw == null ? "" : copy.sortRaw.trim();
            if (!raw.isEmpty()) copy.name = raw;
            else if (copy.sort > 0) copy.name = "第" + sortLabel(copy.sort) + "集";
        }
        this.display = copy;
    }

    private static String sortLabel(double sort) {
        if (sort == Math.floor(sort) && !Double.isInfinite(sort))
            return String.format(Locale.US, "%.0f", sort);
        return String.format(Locale.US, "%.1f", sort);
    }

    /** @return true = 新目标；同一线路同一集重复探测到只记一次 */
    public boolean addTarget(SourceInfo info, SourceSubject subject,
                             SourceChannel channel, SourceEpisode episode) {
        String key = (info == null ? "" : info.id) + "|"
                + (channel == null ? "" : channel.id) + "|"
                + (episode == null ? -1 : episode.index);
        if (!targetKeys.add(key)) return false;
        targets.add(new Target(info, subject, channel, episode));
        return true;
    }

    public static final class Target {
        public final SourceInfo info;
        public final SourceSubject subject;
        public final SourceChannel channel;
        public final SourceEpisode episode;

        Target(SourceInfo info, SourceSubject subject, SourceChannel channel, SourceEpisode episode) {
            this.info = info;
            this.subject = subject;
            this.channel = channel;
            this.episode = episode;
        }
    }
}