package com.RobinNotBad.BiliClient.activity.video;

import android.annotation.SuppressLint;
import android.os.Bundle;
import android.text.TextUtils;
import android.util.Log;
import android.view.View;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;
import com.RobinNotBad.BiliClient.ui.widget.recycler.CustomGridManager;
import com.RobinNotBad.BiliClient.ui.widget.recycler.CustomLinearManager;
import com.RobinNotBad.BiliClient.util.RecommendationLayout;
import com.RobinNotBad.BiliClient.util.RoundGeometry;

import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.activity.base.RefreshMainActivity;
import com.RobinNotBad.BiliClient.adapter.video.VideoCardAdapter;
import com.RobinNotBad.BiliClient.api.RecommendApi;
import com.RobinNotBad.BiliClient.helper.TutorialHelper;
import com.RobinNotBad.BiliClient.model.VideoCard;
import com.RobinNotBad.BiliClient.util.CenterThreadPool;
import com.RobinNotBad.BiliClient.util.MsgUtil;
import com.RobinNotBad.BiliClient.util.UpdateManager;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

//推荐页面
//2023-07-13

public class RecommendActivity extends RefreshMainActivity {

    private List<VideoCard> videoCardList;
    private VideoCardAdapter videoCardAdapter;
    private boolean firstRefresh = true;
    private int layoutMode;

    @Override
    public RecyclerView.LayoutManager getLayoutManager() {
        layoutMode = RecommendationLayout.current();
        if (layoutMode == RecommendationLayout.TWO_COLUMNS) return new CustomGridManager(this, 2);
        if (layoutMode == RecommendationLayout.LARGE) return new CustomLinearManager(this);
        return super.getLayoutManager();
    }

    private void applyRecommendationLayout() {
        if (layoutMode == RecommendationLayout.current()) return;
        LinearLayoutManager previous = (LinearLayoutManager) recyclerView.getLayoutManager();
        int position = previous.findFirstVisibleItemPosition();
        View anchor = position == RecyclerView.NO_POSITION ? null : previous.findViewByPosition(position);
        int offset = anchor == null ? 0 : previous.getDecoratedTop(anchor) - recyclerView.getPaddingTop();
        LinearLayoutManager next = (LinearLayoutManager) getLayoutManager();
        recyclerView.setLayoutManager(next);
        if (position != RecyclerView.NO_POSITION) next.scrollToPositionWithOffset(position, offset);
    }

    /**
     * 客户端兜底去重：服务端换批（fresh_idx/idx 游标）已经能保证"相邻两页不重复"，
     * 但网络重试、切回旧页面、两个数据源交替时仍可能拿到同一批，这里按 aid/bvid 再挡一层。
     * 刷新（page<=1）时清空，语义与「下拉刷新=重新开始」一致。
     */
    private final Set<Long> seenAids = new HashSet<>();
    private final Set<String> seenBvids = new HashSet<>();
    /** 请求代际：刷新/重进页面时自增，旧请求（含错误回调）迟到一律丢弃；也保证 seen 集合只在主线程读写。 */
    private volatile int requestGeneration = 0;

    @SuppressLint("MissingInflatedId")
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        positionRoundEmptyTip();
        setMenuClick();
        Log.e("debug", "进入推荐页");

        setOnRefreshListener(this::refreshRecommend);
        setOnLoadMoreListener(this::addRecommend);

        setPageName("推荐");

        recyclerView.setHasFixedSize(true);

        TutorialHelper.showTutorialList(this, R.array.tutorial_recommend, 0);

        refreshRecommend();
    }

    /** The feed frame starts below the title, so its centre is not the centre of a round display. */
    private void positionRoundEmptyTip() {
        if (!screenProfile.roundUi || emptyView == null) return;
        fitRoundEmptyTip();
        final View decor = getWindow().getDecorView();
        final int[] location = new int[2];
        emptyView.addOnLayoutChangeListener((tip, left, top, right, bottom, ol, ot, or, ob) -> {
            View frame = (View) tip.getParent();
            decor.getLocationInWindow(location);
            int w = decor.getWidth(), h = decor.getHeight();
            int cx = location[0] + w / 2, cy = location[1] + h / 2;
            frame.getLocationInWindow(location);
            cx -= location[0];
            cy -= location[1];
            // Use untransformed layout bounds. Leave a safe item exactly where FrameLayout placed it.
            int halfWidth = Math.max(Math.abs(left - cx), Math.abs(right - cx));
            int halfBand = RoundGeometry.maxHeightForWidth(w, h, 2 * halfWidth) / 2;
            int height = bottom - top;
            int safeStart = cy - halfBand, safeEnd = cy + halfBand - height;
            int y = safeStart <= safeEnd ? Math.max(safeStart, Math.min(top, safeEnd)) : cy - height / 2;
            // Safe interval may be above the title on a tiny display: never cross the hosting frame.
            int lastTop = frame.getHeight() - frame.getPaddingBottom() - height;
            y = Math.max(frame.getPaddingTop(), Math.min(y, lastTop));
            // Fractional translation makes getGlobalVisibleRect round the edges outwards by one pixel.
            tip.setTranslationY(y - top);
        });
    }

    @Override
    protected void onResume() {
        super.onResume();
        noticeChecks.resume(this);
        applyRecommendationLayout();
        //封面卡片样式由 VideoCardAdapter 的实时 SP 监听自动刷新，无需在 onResume 手动同步
        //自动检查更新：推荐页是新版默认首页，回到这里时触发
        //（UpdateManager 内部读开关、6h 节流、失败重试；不在这里直接发请求）
        UpdateManager.autoCheck(this);
    }

    @SuppressLint("NotifyDataSetChanged")
    public void refreshRecommend() {
        Log.e("debug", "刷新");
        setRefreshing(true);
        page = 1;
        requestGeneration++;
        if (firstRefresh) {
            videoCardList = new ArrayList<>();
        } else {
            int last = videoCardList.size();
            videoCardList.clear();
            videoCardAdapter.notifyItemRangeRemoved(0, last);
        }
        //刷新=重新开始：去重集合必须一起清空，否则刷新后整批都被当成"已看过"
        seenAids.clear();
        seenBvids.clear();
        setBottom(false);

        addRecommend(1);
    }

    private void addRecommend(int page) {
        Log.e("debug", "加载下一页 page=" + page);
        final int generation = requestGeneration;
        CenterThreadPool.run(() -> {
            List<VideoCard> list = new ArrayList<>();
            int count;
            try {
                count = RecommendApi.getRecommend(list, page);
            } catch (Exception e) {
                if (generation != requestGeneration) return;   //旧刷新/旧页的失败不再干扰当前列表
                loadFail(e);
                if (page <= 1) showEmptyView("推荐加载失败，下拉重试");
                return;
            }
            final int received = count;
            final List<VideoCard> fetched = list;
            runOnUiThread(() -> {
                //刷新/退页后的迟到响应一律丢弃，避免旧页插到新列表前面或重复触发上屏
                if (generation != requestGeneration || isFinishing() || isDestroyed()) return;
                //去重后再上屏（只比较身份字段，不影响卡片内容）。
                //seen 集合只在主线程读写：refreshRecommend 的清空与这里的 add 同线程，消除 HashSet 并发竞争。
                List<VideoCard> filtered = new ArrayList<>(fetched.size());
                for (VideoCard card : fetched) {
                    if (card == null) continue;
                    if (card.aid > 0) {
                        if (!seenAids.add(card.aid)) continue;
                    } else if (!TextUtils.isEmpty(card.bvid)) {
                        if (!seenBvids.add(card.bvid)) continue;
                    }
                    filtered.add(card);
                }
                Log.e("debug", "推荐返回 " + received + " 条，去重后 " + filtered.size() + " 条");
                if (filtered.isEmpty()) {
                    //整页都被去重/接口没数据：到底了，别再无限触发加载
                    setBottom(true);
                    if (page <= 1) {
                        //空态上屏而非只 toast：emptyTip 此前从未接线，用户看到的是纯空白（X-44）
                        showEmptyView("暂无推荐内容\n下拉刷新重试");
                    }
                    //空态与收转圈同帧完成，避免"转圈停了却还没内容"的空窗
                    setRefreshing(false);
                    return;
                }
                hideEmptyView();
                int start = videoCardList.size();
                videoCardList.addAll(filtered);
                if (firstRefresh) {
                    firstRefresh = false;
                    videoCardAdapter = new VideoCardAdapter(this, videoCardList, true);
                    setAdapter(videoCardAdapter);
                } else if (videoCardAdapter != null) {
                    videoCardAdapter.notifyItemRangeInserted(start, filtered.size());
                }
                //转圈必须等列表真正上屏后再收：此前 setRefreshing(false) 在 runOnUiThread 之前调用，
                //转圈先停、卡片后到，首屏/下拉都表现为"加载中一闪就没、然后空一下才出内容"
                //（2026-11-29 反馈：进推荐页顿一下、加载中不出现）。多等一帧让首屏布局完成。
                recyclerView.post(() -> setRefreshing(false));
            });
        });
    }

    @Override protected void onPause() {
        noticeChecks.pause();
        super.onPause();
    }

    private final com.RobinNotBad.BiliClient.activity.announcement.HiwearChecks noticeChecks =
            new com.RobinNotBad.BiliClient.activity.announcement.HiwearChecks();

    @Override public void onWindowFocusChanged(boolean focused) {
        super.onWindowFocusChanged(focused);
        noticeChecks.focus(this, focused);
    }
}
