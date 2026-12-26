package com.RobinNotBad.BiliClient.util;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 公告点赞状态的内存覆盖层。
 *
 * <p>公告可以在弹窗、详情页（都持有公告的独立副本）或公告列表里显示，
 * 点赞后需要让列表里的点赞数/已赞标记立刻跟上，而列表不会因为点赞重新拉接口。
 * 这里用 postId 记录本次进程内最新的点赞状态，列表绑定时优先取这里的值；
 * 下次下拉刷新拉到服务端数据时仍然以服务端为准。退出登录时清空（点赞属于账号态）。
 */
public final class HiwearLikeStore {
    /** 某个公告楼层当前的点赞状态。 */
    public static final class LikeState {
        public final boolean liked;
        public final int count;

        public LikeState(boolean liked, int count) {
            this.liked = liked;
            this.count = Math.max(0, count);
        }
    }

    private static final Map<Long, LikeState> STATES = new ConcurrentHashMap<>();

    private HiwearLikeStore() {
    }

    /** 记录一次点赞/取消点赞的结果。 */
    public static void record(long postId, boolean liked, int count) {
        if (postId <= 0) return;
        STATES.put(postId, new LikeState(liked, count));
    }

    /** 取某个楼层的点赞状态；没有记录时返回 null。 */
    public static LikeState get(long postId) {
        if (postId <= 0) return null;
        return STATES.get(postId);
    }

    /** 当前是否已赞：没有记录时退回公告自带的值。 */
    public static boolean isLiked(long postId, boolean fallback) {
        LikeState state = get(postId);
        return state == null ? fallback : state.liked;
    }

    /** 当前点赞数：没有记录时退回公告自带的值。 */
    public static int likeCount(long postId, int fallback) {
        LikeState state = get(postId);
        return state == null ? fallback : state.count;
    }

    /** 清空全部覆盖状态（退出登录时调用）。 */
    public static void clear() {
        STATES.clear();
    }
}
