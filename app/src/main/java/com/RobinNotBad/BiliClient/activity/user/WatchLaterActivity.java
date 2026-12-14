package com.RobinNotBad.BiliClient.activity.user;

import android.annotation.SuppressLint;
import android.content.Intent;
import android.os.Bundle;
import android.view.View;
import android.widget.TextView;

import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.activity.base.RefreshListActivity;
import com.RobinNotBad.BiliClient.activity.video.JumpToPlayerActivity;
import com.RobinNotBad.BiliClient.activity.video.WatchLaterQueue;
import com.RobinNotBad.BiliClient.adapter.video.VideoCardAdapter;
import com.RobinNotBad.BiliClient.api.PlayerApi;
import com.RobinNotBad.BiliClient.api.VideoInfoApi;
import com.RobinNotBad.BiliClient.api.WatchLaterApi;
import com.RobinNotBad.BiliClient.model.PlayerData;
import com.RobinNotBad.BiliClient.model.VideoCard;
import com.RobinNotBad.BiliClient.model.VideoInfo;
import com.RobinNotBad.BiliClient.ui.theme.ThemeManager;
import com.RobinNotBad.BiliClient.util.AdaptiveDialog;
import com.RobinNotBad.BiliClient.util.CenterThreadPool;
import com.RobinNotBad.BiliClient.util.MsgUtil;
import com.RobinNotBad.BiliClient.util.PlayerSentinel;
import com.RobinNotBad.BiliClient.util.SharedPreferencesUtil;
import com.RobinNotBad.BiliClient.util.TerminalContext;

import java.util.ArrayList;

//稍后再看
//2023-08-17
//2026-10-31 新增「全部 / 未看完」筛选与「清除已看完」（服务端 viewed / clear 接口）

public class WatchLaterActivity extends RefreshListActivity {

    private boolean openingPlayback;

    /** 接口返回的当前档位列表；adapter 持有同一个引用，删除时两边是同一张表 */
    private final ArrayList<VideoCard> cards = new ArrayList<>();
    private VideoCardAdapter adapter;

    /** 当前筛选档位，见 {@link WatchLaterApi#VIEWED_ALL} */
    private int viewed = WatchLaterApi.VIEWED_ALL;

    private TextView filterAll, filterUnfinished;
    private int unselectedColor;
    private boolean loading;

    @SuppressLint("MissingInflatedId")
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setPageName("稍后再看");
        recyclerView.setHasFixedSize(true);
        adapter = new VideoCardAdapter(this, cards);
        adapter.setOnLongClickListener(this::showItemActions);
        setAdapter(adapter);

        findViewById(R.id.filterBar).setVisibility(View.VISIBLE);
        filterAll = findViewById(R.id.filterAll);
        filterUnfinished = findViewById(R.id.filterUnfinished);
        // 未选中态直接用布局里的次要文字色，避免再引一份颜色常量
        unselectedColor = filterAll.getCurrentTextColor();
        filterAll.setOnClickListener(view -> switchFilter(WatchLaterApi.VIEWED_ALL));
        filterUnfinished.setOnClickListener(view -> switchFilter(WatchLaterApi.VIEWED_UNFINISHED));

        TextView clearWatched = findViewById(R.id.clearWatched);
        clearWatched.setVisibility(View.VISIBLE);
        clearWatched.setOnClickListener(view -> confirmClearWatched());

        //注册下拉刷新：基类默认禁用且此前未注册，失败后只能退出重进（X-03）
        setOnRefreshListener(this::load);
        updateFilterColors();
        load();
    }

    /** 筛选是服务端参数，切档位必须重新请求：本地这张表里只有当前档位的数据 */
    private void switchFilter(int target) {
        if (loading || viewed == target) {
            updateFilterColors();
            return;
        }
        viewed = target;
        updateFilterColors();
        load();
    }

    private void updateFilterColors() {
        if (filterAll == null || filterUnfinished == null) return;
        int selected = ThemeManager.getPrimary();
        filterAll.setTextColor(viewed == WatchLaterApi.VIEWED_ALL ? selected : unselectedColor);
        filterUnfinished.setTextColor(viewed == WatchLaterApi.VIEWED_UNFINISHED ? selected : unselectedColor);
    }

    private void load() {
        if (loading) return;
        loading = true;
        setRefreshing(true);
        CenterThreadPool.run(() -> {
            try {
                ArrayList<VideoCard> loaded = WatchLaterApi.getWatchLaterList(viewed);
                runOnUiThread(() -> {
                    cards.clear();
                    cards.addAll(loaded);
                    adapter.notifyDataSetChanged();
                    if (cards.isEmpty()) showEmptyView("稍后再看是空的~");
                    else hideEmptyView();
                    loading = false;
                    setRefreshing(false);
                });
            } catch (Exception e) {
                loading = false;
                loadFail(e);
                //失败态与空态区分：此前复用「啥都木有~」误导（X-32 同款）
                if (cards.isEmpty()) showEmptyView("加载失败，请下拉重试");
            }
        });
    }

    private void confirmClearWatched() {
        new AdaptiveDialog.Builder(this)
                .setTitle("清除已看完")
                .setMessage("将删除「稍后再看」里所有已看完的稿件，此操作不可撤销。")
                .setPositiveButton("清除", (dialog, which) -> clearWatched())
                .setNegativeButton("取消", null)
                .show();
    }

    private void clearWatched() {
        CenterThreadPool.run(() -> {
            try {
                int result = WatchLaterApi.clearWatched();
                runOnUiThread(() -> {
                    if (result == 0) {
                        MsgUtil.showMsg("已清除已看完");
                        load();
                    } else {
                        MsgUtil.showMsg("清除失败，错误码：" + result);
                    }
                });
            } catch (Exception e) {
                runOnUiThread(() -> MsgUtil.showMsg("清除失败：" + e.getMessage()));
            }
        });
    }

    private void showItemActions(int position) {
        if (loading || position < 0 || position >= cards.size()) return;
        VideoCard chosen = cards.get(position);
        if (chosen == null || chosen.aid <= 0) return;
        boolean builtInPlayer = "terminalPlayer".equals(SharedPreferencesUtil.getString("player", ""));
        ArrayList<Long> aids = new ArrayList<>();
        for (VideoCard card : cards) {
            if (card != null && !card.invalid) aids.add(card.aid);
        }
        // 固定在打开菜单时的筛选列表；回调不持有 adapter position。
        long[] queue = WatchLaterQueue.fromSelected(aids, chosen.aid);
        ArrayList<String> labels = new ArrayList<>();
        ArrayList<Runnable> actions = new ArrayList<>();
        labels.add(getString(R.string.watch_later_play_item));
        actions.add(() -> playItem(chosen.aid, null));
        if (builtInPlayer && queue.length > 1) {
            labels.add(getString(R.string.watch_later_play_queue));
            actions.add(() -> playItem(chosen.aid, queue));
        }
        labels.add(getString(R.string.watch_later_video_details));
        actions.add(() -> TerminalContext.getInstance().enterVideoDetailPage(this, chosen.aid, chosen.bvid, "video"));
        labels.add(getString(R.string.watch_later_remove));
        actions.add(() -> confirmRemove(chosen));
        new AdaptiveDialog.Builder(this)
                .setTitle(chosen.title)
                .setItems(labels.toArray(new String[0]), (dialog, which) -> actions.get(which).run())
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    private void playItem(long aid, long[] queue) {
        if (openingPlayback) return;
        openingPlayback = true;
        CenterThreadPool.run(() -> {
            PlayerData playerData = null;
            try {
                VideoInfo info = VideoInfoApi.getVideoInfo(aid);
                if (info != null && info.aid == aid && info.cids != null && !info.cids.isEmpty()) {
                    playerData = info.toPlayerData(0);
                    playerData.bvid = info.bvid;
                }
            } catch (Exception ignored) {
                // Media may be unavailable; don't act on another row or remove anything automatically.
            }
            final PlayerData data = playerData;
            runOnUiThread(() -> {
                openingPlayback = false;
                if (isFinishing() || isDestroyed()) return;
                if (data == null) {
                    MsgUtil.showMsg(getString(R.string.watch_later_play_failed));
                } else if (queue == null) {
                    PlayerApi.startGettingUrl(data);
                } else {
                    PlayerSentinel.begin("稍后再看连播");
                    startActivity(new Intent(this, JumpToPlayerActivity.class)
                            .putExtra("data", data).putExtra(WatchLaterQueue.EXTRA_ITEMS, queue));
                }
            });
        });
    }

    private void confirmRemove(VideoCard card) {
        new AdaptiveDialog.Builder(this)
                .setTitle(R.string.watch_later_remove)
                .setMessage(getString(R.string.watch_later_remove_confirm, card.title))
                .setPositiveButton(R.string.watch_later_remove_positive, (dialog, which) -> removeItem(card.aid))
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    private void removeItem(long aid) {
        CenterThreadPool.run(() -> {
            try {
                int result = WatchLaterApi.delete(aid);
                runOnUiThread(() -> {
                    if (isDestroyed() || isFinishing()) return;
                    if (result != 0) {
                        MsgUtil.showMsg("删除失败，错误码：" + result);
                        return;
                    }
                    for (int i = cards.size() - 1; i >= 0; i--) {
                        if (cards.get(i).aid == aid) {
                            cards.remove(i);
                            adapter.notifyItemRemoved(i);
                        }
                    }
                    MsgUtil.showMsg("删除成功");
                    if (cards.isEmpty()) showEmptyView("稍后再看是空的~");
                });
            } catch (Exception e) {
                runOnUiThread(() -> {
                    if (!isFinishing() && !isDestroyed()) MsgUtil.showMsg("删除失败");
                });
            }
        });
    }
}
