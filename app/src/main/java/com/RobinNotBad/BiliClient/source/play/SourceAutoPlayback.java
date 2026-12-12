package com.RobinNotBad.BiliClient.source.play;

import android.app.Activity;

import com.RobinNotBad.BiliClient.source.SourceManager;
import com.RobinNotBad.BiliClient.source.model.SourceChannel;
import com.RobinNotBad.BiliClient.source.model.SourceEpisode;
import com.RobinNotBad.BiliClient.source.model.SourceInfo;
import com.RobinNotBad.BiliClient.source.model.SourceMedia;
import com.RobinNotBad.BiliClient.source.model.SourceSubject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 跨源自动播放/缓存编排器。
 *
 * <p>输入是 {@link AutoEpisode} 里合并好的全部「源+线路+剧集」目标；按源健康度/tier 分组，
 * 一组一组交给 {@link ThirdPartyPlayback}（组内它自己并行试线路），首组成功即结束。
 * 某源全部线路失败就记入 exhausted，继续下一个源——这就是「自动探测可用源和线路」。
 *
 * <p>播放失败回传由 {@link ThirdPartyPlayback} 的 autoSelect 负责：播放页报错后回到本页，
 * 把失败线路加入 exhausted 再调一次本类，就会从下一个源/线路继续。
 */
public final class SourceAutoPlayback {

    public interface Callback {
        void onStatus(String text);

        void onStarted();

        void onFailed(String reason);
    }

    public interface ResolveCallback {
        void onStatus(String text);

        void onResolved(SourceInfo info, SourceSubject subject, SourceChannel channel,
                        SourceEpisode episode, SourceMedia media);

        void onFailed(String reason);
    }

    private SourceAutoPlayback() {
    }

    public static void start(Activity activity, AutoEpisode episode, String scope,
                             Set<String> exhaustedChannels, int startProgressMs, Callback callback) {
        new Runner(activity, episode, scope, exhaustedChannels, startProgressMs, callback, null).next(0);
    }

    public static void resolve(Activity activity, AutoEpisode episode, String scope,
                               Set<String> exhaustedChannels, ResolveCallback callback) {
        new Runner(activity, episode, scope, exhaustedChannels, 0, null, callback).next(0);
    }

    /** 一个源下的可尝试线路；同一源的多条线路一次交给 ThirdPartyPlayback 自动选 */
    private static final class Group {
        final SourceInfo info;
        final SourceSubject subject;
        final SourceEpisode targetEpisode;
        final List<SourceChannel> channels = new ArrayList<>();
        final Set<String> channelIds = new HashSet<>();
        final int order;

        Group(SourceInfo info, SourceSubject subject, SourceEpisode targetEpisode, int order) {
            this.info = info;
            this.subject = subject;
            this.targetEpisode = targetEpisode;
            this.order = order;
        }
    }

    private static final class Runner {
        private final Activity activity;
        private final String scope;
        private final Set<String> exhausted;
        private final int startProgressMs;
        private final Callback callback;
        private final ResolveCallback resolveCallback;
        private final List<Group> groups = new ArrayList<>();
        private final List<String> reasons = new ArrayList<>();

        Runner(Activity activity, AutoEpisode episode, String scope,
               Set<String> exhaustedChannels, int startProgressMs,
               Callback callback, ResolveCallback resolveCallback) {
            this.activity = activity;
            this.scope = scope == null ? "" : scope;
            this.exhausted = exhaustedChannels == null ? new HashSet<>() : exhaustedChannels;
            this.startProgressMs = Math.max(0, startProgressMs);
            this.callback = callback;
            this.resolveCallback = resolveCallback;
            buildGroups(episode);
        }

        private void buildGroups(AutoEpisode episode) {
            if (episode == null) return;
            Map<String, Group> bySource = new LinkedHashMap<>();
            int order = 0;
            for (AutoEpisode.Target target : episode.targets) {
                if (target == null || target.info == null || target.subject == null
                        || target.channel == null || target.episode == null) continue;
                if (exhausted.contains(target.channel.id)) continue;
                String key = target.info.id + "|" + target.subject.key();
                Group group = bySource.get(key);
                if (group == null) {
                    group = new Group(target.info, target.subject, target.episode, order++);
                    bySource.put(key, group);
                }
                if (group.channelIds.add(target.channel.id)) group.channels.add(target.channel);
            }
            groups.addAll(bySource.values());
            //源顺序：健康度 → tier → 探测顺序；组内线路顺序交给 ThirdPartyPlayback 按 lastSuccess 排
            Collections.sort(groups, (left, right) -> {
                int byHealth = Integer.compare(
                        SourceManager.get().penalty(left.info.id),
                        SourceManager.get().penalty(right.info.id));
                if (byHealth != 0) return byHealth;
                int byTier = Integer.compare(left.info.tier, right.info.tier);
                if (byTier != 0) return byTier;
                return Integer.compare(left.order, right.order);
            });
        }

        void next(int index) {
            if (activity == null || activity.isFinishing() || activity.isDestroyed()) return;
            if (index >= groups.size()) {
                emitFail();
                return;
            }
            final Group group = groups.get(index);
            if (group.channels.isEmpty()) {
                next(index + 1);
                return;
            }
            if (callback != null) callback.onStatus("正在尝试 " + group.info.displayName() + "…");
            else if (resolveCallback != null)
                resolveCallback.onStatus("正在尝试 " + group.info.displayName() + "…");

            ThirdPartyPlayback.Callback playCallback = callback == null ? null
                    : new ThirdPartyPlayback.Callback() {
                @Override
                public void onStatus(String text) {
                    callback.onStatus(text);
                }

                @Override
                public void onStarted() {
                    callback.onStarted();
                }

                @Override
                public void onFailed(String reason) {
                    groupFailed(group, reason);
                    next(index + 1);
                }
            };
            ThirdPartyPlayback.ResolveCallback resolveCb = resolveCallback == null ? null
                    : new ThirdPartyPlayback.ResolveCallback() {
                @Override
                public void onStatus(String text) {
                    resolveCallback.onStatus(text);
                }

                @Override
                public void onResolved(SourceChannel channel, SourceEpisode episode, SourceMedia media) {
                    resolveCallback.onResolved(group.info, group.subject, channel, episode, media);
                }

                @Override
                public void onFailed(String reason) {
                    groupFailed(group, reason);
                    next(index + 1);
                }
            };

            try {
                if (callback != null) {
                    ThirdPartyPlayback.start(activity, group.info, group.subject, group.channels,
                            -1, group.targetEpisode, scope, true, startProgressMs, playCallback);
                } else {
                    ThirdPartyPlayback.resolve(activity, group.info, group.subject, group.channels,
                            -1, group.targetEpisode, scope, true, resolveCb);
                }
            } catch (Throwable t) {
                groupFailed(group, t.getClass().getSimpleName());
                next(index + 1);
            }
        }

        private void groupFailed(Group group, String reason) {
            //这个源的所有线路本轮都试过了：下一轮直接跳过，避免播放失败回传后重复等同一个坏源
            exhausted.addAll(group.channelIds);
            String clean = reason == null ? "" : reason.replace('\n', ' ').trim();
            if (clean.length() > 80) clean = clean.substring(0, 80) + "…";
            if (clean.isEmpty()) clean = "没有可用线路";
            reasons.add(group.info.displayName() + "：" + clean);
            if (reasons.size() > 6) reasons.remove(0);
        }

        private void emitFail() {
            String message;
            if (reasons.isEmpty()) {
                message = "没有可用的源和线路";
            } else {
                StringBuilder builder = new StringBuilder("没有可用的源和线路：\n");
                for (int i = 0; i < reasons.size(); i++) {
                    if (i > 0) builder.append('\n');
                    builder.append("· ").append(reasons.get(i));
                }
                message = builder.toString();
            }
            if (callback != null) callback.onFailed(message);
            else if (resolveCallback != null) resolveCallback.onFailed(message);
        }
    }
}