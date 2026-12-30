package com.RobinNotBad.BiliClient.activity.reply;

import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.Rect;
import android.os.Build;
import android.os.Bundle;
import android.util.DisplayMetrics;
import android.util.Log;
import android.view.Display;
import android.view.View;
import android.view.WindowManager;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.LinearLayoutManager;

import com.RobinNotBad.BiliClient.activity.base.RefreshListFragment;
import com.RobinNotBad.BiliClient.adapter.ReplyAdapter;
import com.RobinNotBad.BiliClient.api.ReplyApi;
import com.RobinNotBad.BiliClient.event.ReplyEvent;
import com.RobinNotBad.BiliClient.model.ContentType;
import com.RobinNotBad.BiliClient.model.Reply;
import com.RobinNotBad.BiliClient.model.UserInfo;
import com.RobinNotBad.BiliClient.util.CenterThreadPool;
import com.RobinNotBad.BiliClient.util.Logu;
import com.RobinNotBad.BiliClient.util.MsgUtil;
import com.RobinNotBad.BiliClient.util.NetWorkUtil;
import com.RobinNotBad.BiliClient.util.SharedPreferencesUtil;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

//视频下评论页面，评论详情见ReplyInfoActivity
//部分通用代码在VideoReplyAdapter内
//2023-07-22

public class ReplyFragment extends RefreshListFragment {

    private boolean dontload;
    protected long aid, mid;
    protected int sort = 3;
    protected int type;
    protected int count;
    protected ArrayList<Reply> replyList;
    protected ReplyAdapter replyAdapter;
    public int replyType = ReplyApi.REPLY_TYPE_VIDEO;
    private long seek;
    /** 从消息跳转过来时要高亮的子评论 rpid（-1 表示无） */
    private long seekChild = -1;
    /** 已经就地展开过目标楼，避免每次刷新重复展开 */
    private boolean seekChildExpanded = false;
    /** 就地展开楼中楼时最多拉几页（一页 20 条），再多应提示而不是一直拉 */
    private static final int EXPAND_MAX_PAGES = 5;
    private String pagination = "";
    private boolean isManager = false;
    //游标分页的到底标志：与父类 bottom 配合，到底后阻止继续请求（pagination 会被置空，避免误用空游标重拉第一页导致重复）
    //volatile：主线程写（世代守卫内）、后台加载循环读
    private volatile boolean isEnd = false;
    //已加载评论的 rpid 集合，作为游标分页的兜底去重，防止 B站 API 在游标边界返回重复评论
    //每次刷新单独分配去重集合；分页线程和本地发布回调可能同时写当前集合。
    private Set<Long> loadedRpids = java.util.Collections.synchronizedSet(new HashSet<>());
    //本地刚发出、服务端列表可能还没返回的根评论（最多留 20 条）。
    //B站评论列表有延迟：刚发完立刻重新拉取常常还看不到自己那条，空评论区尤其明显。
    //每次 refresh 成功后会把这些补回列表顶部，保证"发出去就能看到"
    private final java.util.List<Reply> localPostedReplies = new java.util.ArrayList<>();
    //补回的时间窗口：只在发出去的 5 分钟内兜着。窗口外的由服务端列表说话，
    //否则"发完又删掉"的那条会在之后每次刷新时被幽灵般补回来
    private static final long LOCAL_REPLY_MERGE_WINDOW_MS = 5 * 60 * 1000L;
    private final java.util.Map<Long, Long> localPostedAt = new java.util.HashMap<>();
    //主类型拉不到、但头部说有 N 条时再试的评论类型（动态/专栏/视频共用同一个 oid 的历史遗留：
    //接口给的 comment_type 和真正存放评论的类型不一定一致，实测专栏里的图片动态就出现过 type=11 全空）
    private static final int[] FALLBACK_REPLY_TYPES = {17, 12, 1};
    //"有计数却一条没拉到"的提示只弹一次，避免下拉刷新时反复打扰
    private boolean emptyHintShown = false;
    //刷新/翻页世代号：refresh 时自增，旧任务的所有回调按世代丢弃，防止旧数据写进新列表造成通知错位
    private volatile int loadGeneration = 0;
    // Mode and session belong to this list generation, not to each scroll callback.
    private boolean legacyPaging;
    private boolean firstPageAccepted;
    private long replyAccountGeneration = -1;

    private boolean staleLoad(int generation, long account) {
        if (generation != loadGeneration) return true;
        if (account == NetWorkUtil.getAccountGeneration()) return false;
        runOnUiThread(() -> {
            if (generation != loadGeneration || account == NetWorkUtil.getAccountGeneration()) return;
            ++loadGeneration;
            replyAccountGeneration = -1;
            firstPageAccepted = false;
            isEnd = bottom = true;
            pageCounts = null;
            replyAdapter = null;
            if (recyclerView != null) recyclerView.setAdapter(null);
            if (replyList != null) replyList.clear();
            loadedRpids = java.util.Collections.synchronizedSet(new HashSet<>());
            localPostedReplies.clear();
            localPostedAt.clear();
            count = 0;
            isManager = false;
            seekChildExpanded = false;
            setRefreshing(false);
            if (emptyView != null) {
                emptyView.setOnClickListener(v -> triggerRefresh());
                showEmptyView("评论会话已变更\n点击重试");
            }
        });
        return true;
    }
    // One tally per ordinary list generation; no collections/requests for the default-off switch.
    private ReplyPageCounts pageCounts;

    private void bindPageCounts(ReplyPageCounts tally) {
        if (replyAdapter == null || tally != pageCounts) return;
        if (!SharedPreferencesUtil.getBoolean(SharedPreferencesUtil.FOLDED_REPLY_HINT, false)) {
            pageCounts = null;
            replyAdapter.setLoadedCounts(-1, -1, -1);
        } else if (tally != null) {
            synchronized (tally) {
                replyAdapter.setLoadedCounts(tally.reportedTotal(), tally.rootCount(), tally.previewCount());
            }
        }
    }

    @Override public void onResume() {
        super.onResume();
        if (replyAccountGeneration >= 0 && staleLoad(loadGeneration, replyAccountGeneration)) return;
        // 缓存页返回时即使列表几何未变，也复核最新圆屏设置；apply 使用已有监听和原边距。
        if (recyclerView != null) com.RobinNotBad.BiliClient.ui.widget.recycler.ScreenCenterScroll.apply(recyclerView);
        if (!SharedPreferencesUtil.getBoolean(SharedPreferencesUtil.FOLDED_REPLY_HINT, false)) {
            pageCounts = null;
            if (replyAdapter != null) replyAdapter.setLoadedCounts(-1, -1, -1);
        }
    }

    @Override public void onDestroyView() {
        ++loadGeneration;
        firstPageAccepted = false;
        // Keep account ownership for cached/recreated fragments and optimistic rows.
        pageCounts = null;
        replyAdapter = null;
        super.onDestroyView();
    }
    //连续加载空页的总时长上限：弱网+重试瀑布下防止"翻页无反应"无限拖延，超时静默停在当前游标，下次下滑可续传
    private static final long LOAD_DEADLINE_MS = 30_000L;

    public static ReplyFragment newInstance(long aid, int type) {
        ReplyFragment fragment = new ReplyFragment();
        Bundle args = new Bundle();
        args.putLong("aid", aid);
        args.putInt("type", type);
        fragment.setArguments(args);
        return fragment;
    }

    public static ReplyFragment newInstance(long aid, int type, boolean dontload) {
        ReplyFragment fragment = new ReplyFragment();
        Bundle args = new Bundle();
        args.putLong("aid", aid);
        args.putInt("type", type);
        args.putBoolean("dontload", dontload);
        fragment.setArguments(args);
        return fragment;
    }


    public static ReplyFragment newInstance(long aid, int type, long seek_rpid) {
        ReplyFragment fragment = new ReplyFragment();
        Bundle args = new Bundle();
        args.putLong("aid", aid);
        args.putInt("type", type);
        args.putLong("seek", seek_rpid);
        fragment.setArguments(args);
        return fragment;
    }

    public static ReplyFragment newInstance(long aid, int type, boolean dontload, long seek_rpid) {
        ReplyFragment fragment = new ReplyFragment();
        Bundle args = new Bundle();
        args.putLong("aid", aid);
        args.putInt("type", type);
        args.putBoolean("dontload", dontload);
        args.putLong("seek", seek_rpid);
        fragment.setArguments(args);
        return fragment;
    }

    public static ReplyFragment newInstance(long aid, int type, int count, long seek_rpid, long up_mid) {
        return newInstance(aid, type, count, seek_rpid, up_mid, -1);
    }

    /**
     * @param seekChild 从消息跳转进来时要高亮的子评论 rpid（-1 表示无）。
     *                  与 seek_rpid 通常传同一个值：服务端只有收到子评论 rpid，
     *                  才会把它排进主评论预览的第一位，光靠滚动是看不到的。
     */
    public static ReplyFragment newInstance(long aid, int type, int count, long seek_rpid, long up_mid,
                                            long seekChild) {
        ReplyFragment fragment = new ReplyFragment();
        Bundle args = new Bundle();
        args.putLong("aid", aid);
        args.putInt("count", count);
        args.putInt("type", type);
        args.putLong("seek", seek_rpid);
        args.putLong("mid", up_mid);
        args.putLong("seekChild", seekChild);
        fragment.setArguments(args);
        return fragment;
    }

    @Override
    public void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        if (getArguments() != null) {
            aid = getArguments().getLong("aid", 0);
            count = getArguments().getInt("count", 0);
            type = getArguments().getInt("type", 0);
            replyType = type;
            dontload = getArguments().getBoolean("dontload", false);
            seek = getArguments().getLong("seek", -1);
            seekChild = getArguments().getLong("seekChild", -1);
            mid = getArguments().getLong("mid", -1);
            Logu.e("seek-debug", "ReplyFragment aid=" + aid + " type=" + type
                    + " seek=" + seek + " seekChild=" + seekChild);
        }
    }

    @Override
    public void onViewCreated(@NonNull View view, Bundle savedInstanceState) {
        setForceSingleColumn();
        super.onViewCreated(view, savedInstanceState);
        followListEnd();

        if (SharedPreferencesUtil.getBoolean("ui_landscape", false)) {
            WindowManager windowManager = (WindowManager) view.getContext().getSystemService(Context.WINDOW_SERVICE);
            Display display = windowManager.getDefaultDisplay();
            DisplayMetrics metrics = new DisplayMetrics();
            if (Build.VERSION.SDK_INT >= 17) display.getRealMetrics(metrics);
            else display.getMetrics(metrics);
            int paddings = metrics.widthPixels / 6;
            recyclerView.setPadding(paddings, 0, paddings, 0);
        }

        // 评论头的排序/计数也用于无顶栏的短视频评论页。首尾只补实际圆弧所需的滚动行程，
        // 让操作可自然滚到圆内；同一 owner 按列表实际位置与原有边距算差值，不重复叠加顶部内缩。
        // 方屏也登记同一 owner，以便缓存页返回时圆屏开关即时生效；owner 内部才决定圆弧行程。
        com.RobinNotBad.BiliClient.ui.widget.recycler.ScreenCenterScroll.applyWithRoundEdge(
                recyclerView, getResources().getDimensionPixelSize(com.RobinNotBad.BiliClient.R.dimen.activity_padding_horizontal));

        setOnRefreshListener(() -> refresh(aid));
        setOnLoadMoreListener(this::continueLoading);

        Log.e("debug-av号", String.valueOf(aid));

        replyList = new ArrayList<>();

        if (!dontload) refresh(aid);
    }

    public void setManager(Object source) {
        if (SharedPreferencesUtil.getLong(SharedPreferencesUtil.mid, 0) == 0) return;

        try {
            if (source != null) {
                if (source instanceof List<?>) {
                    List<UserInfo> staffs = (List<UserInfo>) source;
                    for (UserInfo userInfo : staffs) {
                        if (userInfo.mid == SharedPreferencesUtil.getLong(SharedPreferencesUtil.mid, 0)) {
                            isManager = true;
                            break;
                        }
                    }
                } else if (source instanceof UserInfo) {
                    isManager = ((UserInfo) source).mid == SharedPreferencesUtil.getLong(SharedPreferencesUtil.mid, 0);
                }
            }
        } catch (Exception e) {
            MsgUtil.err(e);
        }
    }

    /**
     * 从消息跳进来、目标子评论属于某个楼中楼时：<b>就地展开该楼</b>（拉全部子评论）并把列表滚过去。
     *
     * <p>与官方 App 一致：不跳页、不闪一下，直接在评论区把这层楼摊开；
     * 展开后的子评论仍由 {@link ReplyAdapter} 渲染，目标那条靠 seekChildRpid 高亮。
     *
     * <p>只有"目标在别人的 childMsgList 里"才算楼中楼；目标本身就是主评论时不需要展开——
     * 主评论列表已经按 seek 定位到它了。
     */
    private void expandSeekChildRoot() {
        Logu.e("seek-debug", "expandSeekChildRoot 进入: seekChild=" + seekChild
                + " expanded=" + seekChildExpanded
                + " list=" + (replyList == null ? -1 : replyList.size()));
        if (seekChildExpanded || seekChild <= 0) return;
        if (replyList == null || replyList.isEmpty()) return;
        for (int i = 0; i < replyList.size(); i++) {
            final Reply root = replyList.get(i);
            if (root == null || root.rpid == seekChild || root.childMsgList == null) continue;
            boolean hit = containsChild(root.childMsgList, seekChild);
            Logu.e("seek-debug", "  检查第 " + i + " 楼 root=" + root.rpid
                    + " childCount=" + root.childCount
                    + " preview=" + root.childMsgList.size() + " 命中=" + hit);
            if (!hit) continue;

            seekChildExpanded = true;
            //接口预览已经给全了（rcount 不大于预览条数），不用再请求，直接滚过去
            if (root.childCount <= root.childMsgList.size()) {
                Logu.e("seek-debug", "  预览已含全部回复，直接定位到第 " + (i + 1) + " 楼");
                scrollToChildRow(i, seekChild);
                return;
            }
            final int rootIndex = i, generation = loadGeneration;
            final long account = replyAccountGeneration;
            final long requestAid = aid;
            final int requestType = type, requestSort = sort;
            CenterThreadPool.run(() -> {
                //楼中楼一页 20 条，目标子评论可能在更后面：逐页拉直到找到或到底（上限 EXPAND_MAX_PAGES）
                ArrayList<Reply> expanded = new ArrayList<>();
                boolean found = false;
                int pageNo = 0;
                while (pageNo < EXPAND_MAX_PAGES) {
                    if (staleLoad(generation, account)) return;
                    pageNo++;
                    List<Reply> pageData = new ArrayList<>();
                    int state;
                    try {
                        ContentType contentType = ContentType.getContentType(requestType);
                        state = ReplyApi.getReplies(requestAid, root.rpid, pageNo, contentType, requestSort, pageData);
                    } catch (Exception e) {
                        Logu.w("ReplyFragment", "展开楼中楼失败: " + e.getMessage());
                        break;
                    }
                    if (staleLoad(generation, account)) return;
                    Logu.e("seek-debug", "  拉楼中楼 page=" + pageNo + " state=" + state
                            + " 本页=" + pageData.size() + " 累计=" + expanded.size() + " 命中=" + found);
                    if (state == -1) break;
                    for (Reply child : pageData) {
                        //接口会把根评论一起返回，去掉避免同一条出现两次
                        if (child == null || child.rpid == root.rpid) continue;
                        expanded.add(child);
                        if (child.rpid == seekChild) found = true;
                    }
                    if (found || state == 1) break;
                }
                if (expanded.isEmpty()) {
                    Logu.e("seek-debug", "  展开失败：一条子评论都没拿到");
                    return;
                }
                final ArrayList<Reply> finalExpanded = expanded;
                final boolean finalFound = found;
                runOnUiThread(() -> {
                    if (staleLoad(generation, account) || replyAdapter == null) return;
                    root.childMsgList = finalExpanded;
                    if (replyAdapter != null) replyAdapter.notifyItemChanged(rootIndex + 1);
                    Logu.e("seek-debug", "  展开完成 pos=" + (rootIndex + 1)
                            + " 子评论条数=" + finalExpanded.size() + " 命中=" + finalFound);
                    scrollToChildRow(rootIndex, seekChild);
                });
            });
            return;
        }
    }

    private boolean containsChild(List<Reply> children, long rpid) {
        if (children == null) return false;
        for (Reply child : children) {
            if (child != null && child.rpid == rpid) return true;
        }
        return false;
    }

    /**
     * 精确滚到目标子评论：先把楼滚进屏幕，等这一帧布局完成，再按目标行的实际坐标二次微调，
     * 让它落在视口上 1/4 处（参照 PiliPlus 的 {@code getOffsetToReveal(index, 0.25)}）。
     *
     * <p>子评论渲染在楼的 LinearLayout 里、不是独立 item：{@code scrollToPosition} 只能定位到楼，
     * 定位不到"楼里第几行"，所以必须拿到 View 再 {@code scrollBy}。
     */
    private void scrollToChildRow(int rootDataIndex, long childRpid) {
        if (recyclerView == null || replyAdapter == null) return;
        final int generation = loadGeneration;
        final int rootPos = rootDataIndex + 1;   //位 0 是写评论格
        recyclerView.post(() -> {
            if (generation != loadGeneration || replyAdapter == null) return;
            recyclerView.scrollToPosition(rootPos);
            recyclerView.post(() -> {
                if (generation != loadGeneration || replyAdapter == null) return;
                View row = replyAdapter.findChildRow(recyclerView, rootPos, childRpid);
                if (row == null) {
                    Logu.w("ReplyFragment", "定位子评论失败：行还没绑定 rpid=" + childRpid);
                    return;
                }
                Rect rect = new Rect();
                recyclerView.offsetDescendantRectToMyCoords(row, rect);
                int targetTop = (int) (recyclerView.getHeight() * 0.25f);
                int delta = rect.top - targetTop;
                recyclerView.scrollBy(0, delta);
                Logu.e("seek-debug", "  定位完成 rowTop=" + rect.top
                        + " 目标=" + targetTop + " delta=" + delta);
            });
        });
    }

    private ReplyAdapter createReplyAdapter() {
        ReplyAdapter adapter = new ReplyAdapter(requireContext(), replyList, aid, 0, type, sort, mid);
        //从消息跳进来时把目标子评论带过去，让它高亮（-1 时无效果）
        adapter.seekChildRpid = seekChild;
        return adapter;
    }

    @Override
    protected boolean showLoadingFooter() {
        // 视频评论在倒数第三项就开始预取，固定底栏会挤压正在阅读的评论。
        return type != ReplyApi.REPLY_TYPE_VIDEO;
    }

    @SuppressLint("NotifyDataSetChanged")
    private void continueLoading(int page) {
        //到底拦截：已到末页时不再发起请求，避免用空游标重拉第一页导致重复评论
        if (isEnd || bottom || !firstPageAccepted
                || staleLoad(loadGeneration, replyAccountGeneration)) {
            setRefreshing(false);
            return;
        }
        final int generation = loadGeneration;   //期间发生刷新/新翻页则本轮整体作废
        final Set<Long> seen = loadedRpids;
        final ReplyPageCounts tally = pageCounts;
        final long requestAid = aid;
        final int requestType = type, requestSort = sort;
        final String initialCursor = pagination;
        final boolean requestLegacy = legacyPaging;
        final long account = replyAccountGeneration;
        final long deadline = System.currentTimeMillis() + LOAD_DEADLINE_MS;
        CenterThreadPool.run(() -> {
            try {
                //B站对某些游标值可能只返回 cursor 不返回 replies，这里自动连续加载直到拿到评论或到底，避免用户看到"翻页无反应"
                int emptyPages = 0;
                boolean endReached = false;
                long reportedTotal = -1;
                String cursor = initialCursor;   //游标先在局部推进，提交回字段统一走主线程，避免与 refresh 并发写
                while (!isEnd && !bottom && !endReached && emptyPages < 5 && System.currentTimeMillis() < deadline) {
                    if (staleLoad(generation, account)) return;
                    List<Reply> list = new ArrayList<>();
                    ReplyApi.ReplyResult result = ReplyApi.getRepliesForGeneration(requestAid, 0, cursor,
                            requestType, requestSort, list, requestLegacy, false, account);
                    if (staleLoad(generation, account)) return;
                    if (!result.isSuccess()) {
                        //失败时回退 page，使父类页码与游标状态一致；失败不更新游标，允许按原游标重新触发
                        runOnUiThread(() -> {
                            if (staleLoad(generation, account)) return;
                            this.page--;
                            // A legacy refusal/schema/transport failure ends auto-paging for
                            // this generation. Only an explicit fresh refresh may retry.
                            if (requestLegacy) isEnd = bottom = true;
                            setRefreshing(false);
                            showLoadErrorMsg(result);
                        });
                        return;
                    }
                    //仅当本次请求成功时才推进游标
                    cursor = result.nextOffset;
                    if (result.allCount >= 0) reportedTotal = result.allCount;
                    //兜底去重：过滤掉 rpid 已存在的评论
                    if (tally != null) tally.record(result.allCount, list);
                    ReplyApi.filterDuplicateReplies(list, seen);
                    if (result.isEnd()) endReached = true;
                    if (!list.isEmpty()) {
                        final List<Reply> unique = list;
                        final String next = cursor;
                        final boolean finalEnd = endReached;
                        final long total = reportedTotal;
                        runOnUiThread(() -> {
                            if (staleLoad(generation, account)) return;
                            this.pagination = next;
                            replyList.addAll(unique);
                            bindReportedTotal(total);
                            bindPageCounts(tally);
                            if (replyAdapter != null)
                                replyAdapter.notifyItemRangeInserted(replyList.size() - unique.size() + 1, unique.size());
                            //isEnd/bottom 的写入收敛到主线程的世代守卫内：
                            //后台直接写会在新一代 refresh 重置之后到达，把新列表污染成"已到底"
                            if (finalEnd) {
                                isEnd = true;
                                bottom = true;
                            }
                            setRefreshing(false);
                        });
                        return;   //拿到评论，退出等用户继续下滑
                    }
                    //本页无新评论：若未到底则继续加载下一页，连续空页达上限则提示
                    emptyPages++;
                    Logu.d("ReplyFragment", "本页无新评论，自动加载下一页 (empty=" + emptyPages + ")");
                }
                //空页耗尽或超时：把已推进的游标落回字段，下次下滑从断点续传
                final String finalCursor = cursor;
                final boolean finalEnd = endReached;
                final long total = reportedTotal;
                runOnUiThread(() -> {
                    if (staleLoad(generation, account)) return;
                    this.pagination = finalCursor;
                    bindReportedTotal(total);
                    bindPageCounts(tally);
                    if (finalEnd) {
                        isEnd = true;
                        bottom = true;
                    }
                    setRefreshing(false);
                });
                if (!staleLoad(generation, account) && emptyPages >= 5 && !endReached) {
                    runOnUiThread(() -> { if (!staleLoad(generation, account)) MsgUtil.showMsgLong("暂时没有更多评论了"); });
                }
            } catch (Exception e) {
                if (!staleLoad(generation, account)) {
                    runOnUiThread(() -> {
                        if (staleLoad(generation, account)) return;
                        this.page--;
                        if (requestLegacy) {
                            isEnd = bottom = true;
                            setRefreshing(false);
                            showLoadErrorMsg(ReplyApi.ReplyResult.netError("旧版评论加载失败"));
                        } else {
                            report(e);
                            setRefreshing(false);
                        }
                    });
                }
            }
        });
    }

    private void bindReportedTotal(long total) {
        if (replyAdapter == null || total < 0 || replyAdapter.count == total) return;
        replyAdapter.count = total;
        replyAdapter.notifyItemChanged(0);
    }

    /** 首屏失败留在评论页内，诊断信息只送日志和用户主动开启的详情页。 */
    private void showLoadErrorMsg(ReplyApi.ReplyResult result) {
        String shortMsg = null;
        if (result.status == ReplyApi.ReplyResult.STATUS_NET_ERROR) {
            shortMsg = "评论加载失败";
        } else if (result.status == ReplyApi.ReplyResult.STATUS_API_ERROR) {
            String tip;
            switch (result.apiCode) {
                case -101: tip = "请先登录后再查看评论"; break;
                case -404: tip = "评论区不存在"; break;
                case 12002: tip = "评论区已关闭"; break;
                case 12014: tip = "评论已被风控，请稍后再试"; break;
                default: tip = "评论加载失败（" + result.apiCode + "）"; break;
            }
            shortMsg = tip;
        }
        if (shortMsg == null) return;
        if (legacyPaging) shortMsg += "\n" + getString(com.RobinNotBad.BiliClient.R.string.reply_legacy_paging_failed);
        //「显示详细接口错误」打开时，把接口名、参数、返回码与原始返回片段一并给出（可复制）
        String detail = "评论区加载失败\n\n"
                + "type=" + type + "  oid=" + aid + "\n"
                + "seek=" + seek + "  sort=" + sort + "  pagination=\"" + pagination + "\"\n"
                + "status=" + result.status + "  apiCode=" + result.apiCode + "\n"
                + "message=" + result.message + "\n\n"
                + result.detail;
        Logu.e("ReplyFragment", detail.replace("\n", " | "));
        if (getView() == null) return;
        boolean inline = replyList == null || replyList.isEmpty();
        if (inline) {
            emptyView.setOnClickListener(v -> triggerRefresh());
            showEmptyView(shortMsg + "\n点击重试");
        }
        if (SharedPreferencesUtil.getBoolean(SharedPreferencesUtil.API_ERROR_DETAIL, false)) {
            MsgUtil.apiErrorDetail(shortMsg, detail);
        } else if (!inline && isResumed()) {
            MsgUtil.showMsg(shortMsg);
        }
    }

    //由 EventBus MAIN 线程回调（VideoInfoActivity/DynamicInfoActivity 订阅），所有数据修改必须在主线程，
    //否则与 RecyclerView 的布局/滚动并发会造成通知与数据错位，列表直接卡死
    public void notifyReplyInserted(ReplyEvent replyEvent) {
        if (replyEvent.getOid() != aid || (replyAccountGeneration >= 0
                && staleLoad(loadGeneration, replyAccountGeneration))) return;
        Reply reply = replyEvent.getMessage();
        if (reply == null) return;
        //先记下本地发出的根评论：列表还没就绪、或者随后一次 refresh 把列表整体换掉时都能补回来
        if (reply.root == 0) rememberLocalReply(reply);
        if (replyAdapter == null || replyList == null || recyclerView == null || recyclerView.getLayoutManager() == null)
            return;
        if (reply.root == 0) {
            LinearLayoutManager layoutManager = (LinearLayoutManager) recyclerView.getLayoutManager();
            //findFirstCompletelyVisibleItemPosition 返回 adapter 位（0 是头部发送按钮），换算数据位要减 1
            int firstVisible = layoutManager.findFirstCompletelyVisibleItemPosition();
            int dataIndex = Math.max(firstVisible - 1, 0);
            if (dataIndex > replyList.size()) dataIndex = replyList.size();
            boolean wasEmpty = replyList.isEmpty();
            replyList.add(dataIndex, reply);
            loadedRpids.add(reply.rpid);   //手工插入的评论也要进去重集，否则翻页拉到同一条会重复显示
            int adapterPos = dataIndex + 1;   //头部占一格
            if (wasEmpty) {
                hideEmptyView();
                //空评论区插第一条：直接整表刷新。原来单独 notifyItemInserted 在"列表只有头部"
                //这种状态下偶尔不会真正触发重新布局，表现就是"评论发出去了但列表里看不到"，
                //再发一条才被顺带刷出来。这里只有 0→1 这一种情况，整表刷新的代价可以忽略
                replyAdapter.notifyDataSetChanged();
                layoutManager.scrollToPosition(0);
            } else {
                replyAdapter.notifyItemInserted(adapterPos);
                layoutManager.scrollToPositionWithOffset(adapterPos, 0);
            }
        } else {
            //楼中楼回复：按根评论 rpid 定位。事件的 pos 只对发起回复的那个页面有效，
            //视频页/动态页/评论详情页可能同时收到同一事件，用 pos 会改错行甚至越界
            for (int i = 0; i < replyList.size(); i++) {
                Reply root = replyList.get(i);
                if (root != null && root.rpid == reply.root) {
                    root.childMsgList.add(reply);
                    root.childCount++;
                    replyAdapter.notifyItemChanged(i + 1);
                    break;
                }
            }
        }
    }

    /** 记住本地刚发出的根评论（最多 20 条），并顺手进重集 */
    private void rememberLocalReply(Reply reply) {
        loadedRpids.add(reply.rpid);
        localPostedAt.put(reply.rpid, System.currentTimeMillis());
        for (int i = 0; i < localPostedReplies.size(); i++) {
            if (localPostedReplies.get(i).rpid == reply.rpid) {
                localPostedReplies.set(i, reply);
                return;
            }
        }
        localPostedReplies.add(reply);
        while (localPostedReplies.size() > 20) localPostedReplies.remove(0);
    }

    /**
     * 把本地刚发出、但服务端列表还没返回的评论补到最前面。
     *
     * <p>为什么需要：B站的评论列表有延迟，刚发完立刻拉取常常还看不到自己那条；
     * 空评论区更明显——列表直接是 0 条，看起来就像"评论发出去了但没显示"，
     * 再发第二条时服务端才把两条一起返回，于是表现为"第二条发出后两条才出现"。
     */
    private void mergeLocalReplies() {
        if (replyList == null || localPostedReplies.isEmpty()) return;
        int added = 0;
        long now = System.currentTimeMillis();
        for (int i = localPostedReplies.size() - 1; i >= 0; i--) {   //倒着插到 0，最终保持发送顺序
            Reply local = localPostedReplies.get(i);
            Long postedAt = localPostedAt.get(local.rpid);
            if (postedAt == null || now - postedAt > LOCAL_REPLY_MERGE_WINDOW_MS) {
                localPostedReplies.remove(i);   //超出兜底窗口：交给服务端列表
                localPostedAt.remove(local.rpid);
                continue;
            }
            boolean exists = false;
            for (int j = 0; j < replyList.size(); j++) {
                Reply r = replyList.get(j);
                if (r != null && r.rpid == local.rpid) {
                    exists = true;
                    break;
                }
            }
            if (!exists) {
                replyList.add(0, local);
                loadedRpids.add(local.rpid);   //refresh 开头清过重集，这里补回去，防止翻页拉到同一条重复显示
                added++;
            }
        }
        if (added > 0) Logu.d("ReplyFragment", "补回本地刚发出的评论 " + added + " 条");
    }

    @SuppressLint("NotifyDataSetChanged")
    public void refresh(long aid) {
        final int generation = ++loadGeneration;
        final long account = NetWorkUtil.getAccountGeneration();
        boolean accountChanged = replyAccountGeneration >= 0 && replyAccountGeneration != account;
        replyAccountGeneration = account;
        firstPageAccepted = false;
        // A seek generation never switches to the old numbered route, even on later pages.
        final long requestSeek = seek;
        final boolean requestLegacy = requestSeek <= 0
                && SharedPreferencesUtil.getBoolean(SharedPreferencesUtil.REPLY_LEGACY_PAGING, false);
        legacyPaging = requestLegacy;
        if (accountChanged) isManager = false;
        if (this.aid != aid || accountChanged) {
            // The old adapter's write/reply listeners capture its oid. Detach before any
            // async load (also on failure/invalid target); never post under the previous episode.
            this.aid = aid;
            replyAdapter = null;
            if (recyclerView != null) recyclerView.setAdapter(null);
            if (replyList != null) replyList.clear();
            count = 0;
            localPostedReplies.clear();
            localPostedAt.clear();
            seekChildExpanded = false;
        }
        final Set<Long> seen = java.util.Collections.synchronizedSet(new HashSet<>());
        loadedRpids = seen;
        final ReplyPageCounts tally = aid > 0 && seek <= 0
                && SharedPreferencesUtil.getBoolean(SharedPreferencesUtil.FOLDED_REPLY_HINT, false)
                ? new ReplyPageCounts() : null;
        pageCounts = tally;
        if (replyAdapter != null) replyAdapter.setLoadedCounts(-1, -1, -1);
        //oid 非法时不要发请求：动态被删除后上层拿到的 comment_id 是 0，
        //请求只会换回服务端的 "invalid oid"，再把一串无效诊断甩给用户。
        //这里统一兜住——不管哪个页面把 0 传进来。
        if (aid <= 0) {
            Logu.e("ReplyFragment", "跳过评论加载：oid=" + aid);
            setRefreshing(false);
            MsgUtil.showMsg("评论区不可用");
            return;
        }
        hideEmptyView();
        //切换/下拉刷新时重置全部分页状态，确保不残留旧数据与旧游标
        pagination = "";
        isEnd = false;
        bottom = false;
        page = 1;
        final int initialCount = count, initialType = type, initialSort = sort;
        setRefreshing(true);
        CenterThreadPool.run(() -> {
            try {
                List<Reply> list = new ArrayList<>();
                int pageCount = initialCount, pageType = initialType, pageSort = initialSort;
                long verifiedTotal = initialCount > 0 ? initialCount : -1;
                //调用方没给总数时自己问一次：短视频页传的是 0，头部就一直在显示"共0条评论"。
                //这个数字还参与"热度排序拉空 → 换时间排序 / 换评论类型"的兜底判断，值得补齐
                if (staleLoad(generation, account)) return;
                if (!requestLegacy && pageCount <= 0 && requestSeek <= 0) {
                    try {
                        long total = ReplyApi.getReplyCount(aid, pageType, account);
                        if (total >= 0) verifiedTotal = total;
                        if (total > 0) pageCount = (int) Math.min(Integer.MAX_VALUE, total);
                    } catch (Throwable ignored) {
                        //拿不到就维持 0，不影响列表加载
                    }
                }
                if (staleLoad(generation, account)) return;
                ReplyApi.ReplyResult result = ReplyApi.getRepliesForGeneration(aid, requestSeek, "", pageType,
                        pageSort, list, requestLegacy, true, account);
                if (staleLoad(generation, account)) return;
                //seek>0（从消息或某条评论定位进来）时上面的请求带了 seek_rpid，服务端不返回
                //top_replies，置顶评论会整条消失（2026-11-27 反馈：消息跳转后看不到置顶）。
                //这里单独补一次首页、只取置顶插到列表头；与普通列表重复的 rpid
                //由下面的 filterDuplicateReplies 按"先到先得"去掉，所以置顶一定留得住
                if (requestSeek > 0 && result.isSuccess()) {
                    List<Reply> topList = new ArrayList<>();
                    ReplyApi.fillTopReplies(aid, pageType, pageSort, topList, account);
                    if (staleLoad(generation, account)) return;
                    if (!topList.isEmpty()) {
                        Logu.d("ReplyFragment", "补回置顶评论 " + topList.size() + " 条（seek=" + seek + "）");
                        list.addAll(0, topList);
                    }
                }
                //「最终生效」那次请求真正用的游标。下方落库时会把字段 pagination 改成响应回来的
                //nextOffset，错误详情若直接读字段就会显示成"下一页游标"，看的人会以为请求带了旧游标
                //（2026-11-27 排查动态评论区 0 条时就被这行误导过一次）。兜底重拉统一传空游标
                String usedOffset = "";
                //热度排序（mode=3）对"只有一两条新评论"的评论区经常返回空列表，而头部显示的
                //"共 N 条评论"是另一个接口给的数字——于是表现成"读得到数量但加载不出来"。
                //这里在"接口成功、列表为空、但确实说有 N 条"时，换时间排序再拉一次；
                //拉到了就把排序状态一起切过去，保证后续翻页/下拉刷新的口径一致
                String altDetail = null;   //换排序重拉的结果，只有"详细接口错误"会用到
                if (!requestLegacy && result.isSuccess() && list.isEmpty() && pageCount > 0 && requestSeek <= 0 && pageSort != 2) {
                    List<Reply> alt = new ArrayList<>();
                    ReplyApi.ReplyResult altResult = ReplyApi.getRepliesForGeneration(aid, requestSeek, "",
                            pageType, 2, alt, false, true, account);
                    if (staleLoad(generation, account)) return;
                    altDetail = "\n\n【改用时间排序重拉】\n"
                            + "成功=" + altResult.isSuccess() + " 条数=" + alt.size() + "\n"
                            + altResult.detail;
                    if (!altResult.isSuccess()) {
                        // Never let an earlier successful empty page mask a denial (or
                        // malformed/network failure). Do not probe other comment types.
                        result = altResult;
                    } else if (!alt.isEmpty()) {
                        Logu.d("ReplyFragment", "热度排序返回空但共 " + pageCount + " 条，改用时间排序拉到 " + alt.size() + " 条");
                        list = alt;
                        result = altResult;
                        usedOffset = "";
                        pageSort = 2;
                    }
                }
                //换了排序还是一条没有：再按其它评论类型试一遍（接口给的 comment_type 未必是评论真正存放的类型）
                if (!requestLegacy && result.isSuccess() && list.isEmpty() && pageCount > 0 && requestSeek <= 0) {
                    for (int altType : FALLBACK_REPLY_TYPES) {
                        if (altType == pageType) continue;
                        List<Reply> typed = new ArrayList<>();
                        ReplyApi.ReplyResult typedResult = ReplyApi.getRepliesForGeneration(aid, requestSeek, "",
                                altType, pageSort, typed, false, true, account);
                        if (staleLoad(generation, account)) return;
                        altDetail = (altDetail == null ? "" : altDetail) + "\n\n【改用 type=" + altType + " 重拉】\n"
                                + "成功=" + typedResult.isSuccess() + " 条数=" + typed.size() + "\n"
                                + typedResult.detail;
                        if (!typedResult.isSuccess()) {
                            // A denial in one alternate type is terminal. Only another
                            // confirmed successful, empty result may advance the search.
                            result = typedResult;
                            break;
                        } else if (!typed.isEmpty()) {
                            Logu.w("ReplyFragment", "评论类型兜底生效：type " + pageType + " → " + altType
                                    + "，拉到 " + typed.size() + " 条");
                            list = typed;
                            result = typedResult;
                            usedOffset = "";
                            pageType = altType;
                            verifiedTotal = -1; // prior count belonged to the old comment type
                            pageCount = (int) Math.min(Integer.MAX_VALUE, Math.max(0, typedResult.allCount));
                            break;
                        }
                    }
                }
                final int resolvedCount = requestLegacy
                        ? (int) Math.min(Integer.MAX_VALUE, Math.max(0, result.allCount)) : pageCount;
                final int resolvedType = pageType, resolvedSort = pageSort;
                // The selected page's declared aggregate, not a guessed zero nor root count.
                final long headerTotal = result.allCount >= 0 || requestLegacy
                        ? result.allCount : verifiedTotal;
                final String finalAltDetail = altDetail;
                final String finalUsedOffset = usedOffset;
                if (result.isSuccess()) {
                    if (tally != null) tally.record(result.allCount, list);
                    ReplyApi.filterDuplicateReplies(list, seen);
                    final List<Reply> unique = list;
                    //上面可能把 result 换成"时间排序"那次的结果，lambda 里只能用 final 别名
                    final ReplyApi.ReplyResult finalResult = result;
                    //分页状态（pagination/isEnd/bottom）统一在主线程的世代守卫内落库：
                    //后台线程直写会在新一代 refresh 重置之后到达，把新列表污染成"已到底/错游标"
                    runOnUiThread(() -> {
                        if (!isAdded()) return;
                        if (staleLoad(generation, account)) return;
                        firstPageAccepted = true;
                        count = resolvedCount;
                        sort = resolvedSort;
                        type = replyType = resolvedType;
                        this.pagination = finalResult.nextOffset;
                        if (finalResult.isEnd()) {
                            Logu.d("ReplyFragment", "评论到底 type=" + type + " oid=" + aid);
                            isEnd = true;
                            bottom = true;
                        }
                        if (replyAdapter != null && replyAdapter.replyType != resolvedType) {
                            // Same oid can route to another comment type. The adapter's
                            // writer/reaction/detail targets are final: never reuse the old owner.
                            replyAdapter = null;
                            if (recyclerView != null) recyclerView.setAdapter(null);
                            localPostedReplies.clear();
                            localPostedAt.clear();
                            isManager = false;
                        }
                        if (replyList != null) replyList.clear();
                        else replyList = new ArrayList<>();
                        replyList.addAll(unique);
                        //服务端还没返回的那几条本地评论补回顶部（见 mergeLocalReplies 注释）
                        mergeLocalReplies();
                        //仍然是空的、但头部说有 N 条：把这次请求的接口与返回原样抛给用户（开关打开时）
                        if (replyList.isEmpty() && count > 0) {
                            String detail = "评论区一条都没拉到，但接口说共有 " + count + " 条。\n\n"
                                    + "type=" + type + "  oid=" + aid + "\n"
                                    + "seek=" + seek + "  sort=" + sort + "  pagination=\"" + finalUsedOffset + "\"\n\n"
                                    + finalResult.detail
                                    + (finalAltDetail != null ? finalAltDetail : "");
                            Logu.e("ReplyFragment", detail.replace("\n", " | "));
                            if (SharedPreferencesUtil.getBoolean(SharedPreferencesUtil.API_ERROR_DETAIL, false)) {
                                MsgUtil.apiErrorDetail("评论区加载不出来（0 条，但显示共 " + count + " 条）", detail);
                            } else if (!emptyHintShown) {
                                //开关没开时给一句人话，别让用户对着空白页猜（只提示一次）
                                emptyHintShown = true;
                                MsgUtil.showMsgLong("评论接口返回 0 条（共 " + count + " 条），"
                                        + "可能评论仍在审核、已被折叠，或不属于当前评论区");
                            }
                        }
                        if (replyAdapter == null) {
                            replyAdapter = createReplyAdapter();
                            replyAdapter.count = headerTotal;
                            replyAdapter.sort = sort;   //换了排序口径时，适配器里的排序状态也要跟上
                            replyAdapter.isManager = isManager;
                            setOnSortSwitch();
                            setAdapter(replyAdapter);
                        } else {
                            replyAdapter.count = headerTotal;
                            replyAdapter.sort = sort;   //排序口径可能刚被兜底切成时间排序，同步给适配器（按钮文案/行为）
                            replyAdapter.notifyDataSetChanged();
                        }
                        setRefreshing(false);
                        bindPageCounts(tally);
                        expandSeekChildRoot();
                    });
                } else if (isAdded()) {
                    final ReplyApi.ReplyResult errorResult = result;
                    runOnUiThread(() -> {
                        if (staleLoad(generation, account)) return;
                        // Old rows can remain visible, but cannot be appended to a failed first
                        // page's new route/sort. Explicit refresh establishes a new generation.
                        firstPageAccepted = false;
                        isEnd = bottom = true;
                        setRefreshing(false);
                        showLoadErrorMsg(errorResult);
                    });
                }
            } catch (Exception e) {
                if (!staleLoad(generation, account)) {
                    runOnUiThread(() -> {
                        if (staleLoad(generation, account)) return;
                        this.page--;
                        firstPageAccepted = false;
                        isEnd = bottom = true;
                        if (requestLegacy) {
                            showLoadErrorMsg(ReplyApi.ReplyResult.netError("旧版评论加载失败"));
                        } else report(e);
                        setRefreshing(false);
                    });
                }
            }
        });
    }

    private void setOnSortSwitch() {
        replyAdapter.setOnSortSwitchListener(position -> {
            sort = (sort == 2 ? 3 : 2);
            replyAdapter.sort = this.sort;
            refresh(aid);
        });
    }
}