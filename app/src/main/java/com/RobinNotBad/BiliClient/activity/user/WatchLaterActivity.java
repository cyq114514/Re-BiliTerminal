package com.RobinNotBad.BiliClient.activity.user;

import android.annotation.SuppressLint;
import android.app.Dialog;
import android.content.Intent;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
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
    // Main-thread state only; never use a recycled adapter position as a menu owner.
    private Dialog itemMenu, removeConfirmation;
    private long itemMenuAid;
    private boolean removingItem, deferredRefresh;

    @SuppressLint("MissingInflatedId")
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setPageName("稍后再看");
        recyclerView.setHasFixedSize(true);
        adapter = new VideoCardAdapter(this, cards);
        adapter.setOnLongClickListener(this::showItemActions);
        setAdapter(adapter);
        // Full-width rows are wider than the circle at their top/bottom corners.
        // Register the round-edge padding owner so the first/last row can scroll
        // into the interactive safe band on round watches and forced-round previews.
        com.RobinNotBad.BiliClient.util.ScreenProfile.Profile profile = getScreenProfile();
        if (profile != null && profile.roundUi) {
            com.RobinNotBad.BiliClient.ui.widget.recycler.ScreenCenterScroll.applyWithRoundEdge(
                    recyclerView,
                    getResources().getDimensionPixelSize(R.dimen.activity_padding_horizontal));
        }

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
        if (loading || removingItem || removeConfirmation != null || viewed == target) {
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
        // Do not allow an in-flight read to restore the row after deletion.
        // A refresh requested during confirmation/removal runs after it settles.
        if (removingItem || removeConfirmation != null) {
            deferredRefresh = true;
            return;
        }
        if (loading || isFinishing() || isDestroyed()) return;
        loading = true;
        setRefreshing(true);
        final int requestedFilter = viewed;
        CenterThreadPool.run(() -> {
            try {
                ArrayList<VideoCard> loaded = WatchLaterApi.getWatchLaterListForPage(requestedFilter);
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed()) return;
                    cards.clear();
                    cards.addAll(loaded);
                    adapter.notifyDataSetChanged();
                    if (itemMenu != null && !containsAid(itemMenuAid)) closeItemMenu(itemMenu);
                    if (cards.isEmpty()) showEmptyView("稍后再看是空的~");
                    else hideEmptyView();
                    loading = false;
                    setRefreshing(false);
                });
            } catch (Exception e) {
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed()) return;
                    loading = false;
                    loadFail(e);
                    //失败态与空态区分：此前复用「啥都木有~」误导（X-32 同款）
                    if (cards.isEmpty()) showEmptyView("加载失败，请下拉重试");
                });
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
        if (loading || removingItem || itemMenu != null || removeConfirmation != null
                || isFinishing() || isDestroyed() || position < 0 || position >= cards.size()) return;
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
        final int removeIndex = labels.size() - 1;
        itemMenuAid = chosen.aid;
        itemMenu = new AdaptiveDialog.Builder(this)
                .setTitle(chosen.title)
                .fitWatchActions()
                .setItems(labels.toArray(new String[0]), (dialog, which) -> {
                    if (dialog != itemMenu || !containsAid(chosen.aid) || removingItem
                            || removeConfirmation != null) return;
                    if (which == removeIndex) confirmRemove(chosen, itemMenu);
                    else actions.get(which).run();
                })
                .setNegativeButton(R.string.watch_later_cancel, null)
                .setOnDismissListener(dialog -> {
                    if (dialog == itemMenu) {
                        itemMenu = null;
                        itemMenuAid = 0;
                    }
                }).show();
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

    private boolean containsAid(long aid) {
        for (VideoCard card : cards) if (card != null && card.aid == aid) return true;
        return false;
    }

    private void closeItemMenu(Dialog owner) {
        if (itemMenu != owner) return;
        Dialog confirmation = removeConfirmation;
        removeConfirmation = null;
        itemMenu = null;
        itemMenuAid = 0;
        if (confirmation != null) confirmation.dismiss();
        owner.dismiss();
    }

    private void runDeferredRefresh() {
        if (deferredRefresh && !removingItem && removeConfirmation == null) {
            deferredRefresh = false;
            load();
        }
    }

    private void confirmRemove(VideoCard card, Dialog owner) {
        if (itemMenu != owner || !owner.isShowing() || removeConfirmation != null
                || removingItem || !containsAid(card.aid)) return;
        if (loading) {
            MsgUtil.showMsg("列表刷新中，请稍后重试");
            return;
        }
        removeConfirmation = new AdaptiveDialog.Builder(this)
                .setTitle(R.string.watch_later_remove)
                .setMessage(getString(R.string.watch_later_remove_confirm, card.title))
                .setPositiveButton(R.string.watch_later_remove_positive, (dialog, which) -> {
                    if (dialog == removeConfirmation) removeItem(card.aid, owner);
                })
                .setNegativeButton(R.string.watch_later_cancel, null)
                .setOnDismissListener(dialog -> {
                    if (dialog == removeConfirmation) {
                        removeConfirmation = null;
                        runDeferredRefresh();
                    }
                }).show();
    }

    private void removeItem(long aid, Dialog owner) {
        if (removingItem || loading || itemMenu != owner || itemMenuAid != aid || !containsAid(aid)) return;
        removingItem = true;
        CenterThreadPool.run(() -> {
            try {
                int result = WatchLaterApi.deleteForPage(aid);
                runOnUiThread(() -> finishRemoval(aid, owner, result == 0,
                        "删除失败，错误码：" + result));
            } catch (Exception e) {
                runOnUiThread(() -> finishRemoval(aid, owner, false, "删除失败"));
            }
        });
    }

    private void finishRemoval(long aid, Dialog owner, boolean success, String error) {
        removingItem = false;
        if (isDestroyed() || isFinishing()) return;
        if (!success) {
            MsgUtil.showMsg(error);
            runDeferredRefresh();
            return;
        }
        // Invalidate only the menu for this exact removed item. Ordinary actions,
        // cancelled confirmation, and failed deletes never dismiss the item menu.
        if (itemMenu == owner && itemMenuAid == aid) closeItemMenu(owner);
        for (int i = cards.size() - 1; i >= 0; i--) {
            VideoCard card = cards.get(i);
            if (card != null && card.aid == aid) {
                cards.remove(i);
            }
        }
        // Rebind the remaining rows now: the adapter's bound long-click positions
        // must not survive a shift if the following authoritative read fails.
        adapter.notifyDataSetChanged();
        MsgUtil.showMsg("删除成功");
        if (cards.isEmpty()) showEmptyView("稍后再看是空的~");
        // Reconcile with the current server-side filter; retain the confirmed local
        // deletion if the refresh fails. No competing pre-delete load is allowed.
        deferredRefresh = false;
        load();
    }

    @Override
    public void showEmptyView(String message) {
        super.showEmptyView(message);
        fitEmptyTip();
    }

    private void fitEmptyTip() {
        if (emptyView == null) return;
        emptyView.post(() -> {
            if (emptyView == null || !emptyView.isShown()) return;
            View parent = emptyView.getParent() instanceof View ? (View) emptyView.getParent() : null;
            if (parent == null || parent.getHeight() <= 0 || emptyView.getHeight() <= 0) return;
            int available = parent.getHeight() - dp(8);
            // At large UI scale on a tiny watch the decorative icon pushes the
            // empty message below the content window. Keep the actual message
            // readable instead: drop the icon and pin the text near the top of
            // the content frame where the round safe chord is widest.
            if (emptyView.getHeight() > available) {
                emptyView.setCompoundDrawablesWithIntrinsicBounds(0, 0, 0, 0);
                emptyView.setCompoundDrawablePadding(0);
                ViewGroup.LayoutParams params = emptyView.getLayoutParams();
                if (params instanceof FrameLayout.LayoutParams) {
                    FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) params;
                    lp.gravity = Gravity.TOP | Gravity.CENTER_HORIZONTAL;
                    lp.topMargin = dp(8);
                    lp.bottomMargin = 0;
                    emptyView.setLayoutParams(lp);
                }
            }
        });
    }

    private int dp(float value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    @Override
    protected void onDestroy() {
        if (itemMenu != null) closeItemMenu(itemMenu);
        else if (removeConfirmation != null) {
            Dialog confirmation = removeConfirmation;
            removeConfirmation = null;
            confirmation.dismiss();
        }
        deferredRefresh = false;
        super.onDestroy();
    }
}
