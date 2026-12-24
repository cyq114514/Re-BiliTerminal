package com.RobinNotBad.BiliClient.activity.user.favorite;

import android.annotation.SuppressLint;
import android.content.Intent;
import android.os.Bundle;
import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.activity.base.RefreshListActivity;
import com.RobinNotBad.BiliClient.adapter.favorite.FavoriteFolderAdapter;
import com.RobinNotBad.BiliClient.api.FavoriteApi;
import com.RobinNotBad.BiliClient.model.FavoriteFolder;
import com.RobinNotBad.BiliClient.util.CenterThreadPool;
import com.RobinNotBad.BiliClient.util.MsgUtil;
import com.RobinNotBad.BiliClient.util.NetWorkUtil;
import com.RobinNotBad.BiliClient.util.SharedPreferencesUtil;

import java.util.ArrayList;

public class FavoriteFolderListActivity extends RefreshListActivity {

    private FavoriteFolderAdapter adapter;
    private ArrayList<FavoriteFolder> folderList;
    private long mid;
    /** 只看他人公开收藏夹：不显示创建/编辑入口，加载时过滤私密夹 */
    private boolean readOnly;

    @SuppressLint("MissingInflatedId")
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        long currentMid = SharedPreferencesUtil.getLong("mid", 0);
        mid = getIntent().getLongExtra("mid", currentMid);
        if (mid <= 0) mid = currentMid;
        //默认按「是否自己」判断只读；调用方也可以显式传 readOnly
        readOnly = getIntent().getBooleanExtra("readOnly", mid != currentMid);
        setPageName(readOnly ? "TA 的收藏" : "收藏");

        folderList = new ArrayList<>();

        final long pageAccountGeneration = NetWorkUtil.getAccountGeneration();
        Runnable openSubscriptions = null;
        if (!readOnly && NetWorkUtil.isCurrentReadAccount(mid, pageAccountGeneration)) {
            openSubscriptions = () -> {
                if (NetWorkUtil.isCurrentReadAccount(mid, pageAccountGeneration)) {
                    startActivity(new Intent(this, SubscriptionBrowseActivity.class)
                            .putExtra(SubscriptionBrowseActivity.EXTRA_MID, mid)
                            .putExtra(SubscriptionBrowseActivity.EXTRA_GENERATION, pageAccountGeneration));
                } else {
                    MsgUtil.showMsg(getString(R.string.subscription_account_changed));
                }
            };
        }

        // Only the original subscription entry was available before the first successful
        // folder load. Keep that entry reachable in the scrolling list without exposing
        // create/aggregate/opus earlier than before (including after a failed first load).
        if (openSubscriptions != null) attachAdapter(openSubscriptions, false);

        //注册下拉刷新：基类默认禁用且此前未注册，收藏夹数量此前只在创建/编辑回调后才刷新（X-03）
        setOnRefreshListener(this::loadFolders);
        loadFolders();
    }

    private void attachAdapter(Runnable openSubscriptions, boolean foldersLoaded) {
        adapter = new FavoriteFolderAdapter(this, folderList, mid, readOnly, openSubscriptions, foldersLoaded);
        //只读模式不挂创建/编辑回调：他人的收藏夹只能看
        if (!readOnly) {
            adapter.setOnCreateClickListener(this::showCreateDialog);
            adapter.setOnLongClickListener(this::onFolderLongClick);
        }
        setAdapter(adapter);
    }

    private void loadFolders() {
        CenterThreadPool.run(() -> {
            final java.util.List<FavoriteFolder> loaded;
            try {
                loaded = FavoriteApi.getFavoriteFolders(mid, readOnly);
            } catch (Exception e) {
                loadFail(e);
                return;
            }
            //列表变更必须和 adapter 通知在同一个主线程消息里完成。
            //此前是在后台线程 folderList.clear()，而旧 adapter 仍持有同一个 list 引用：
            //itemCount 会从 N+2 瞬间掉到 2，而 RecyclerView 手里还留着 position=5 的 ViewHolder，
            //下一次 layout 就抛 "Inconsistency detected. Invalid view holder adapter position"
            //（2026-11-05 线上崩溃的直接原因）
            runOnUiThread(() -> applyFolders(loaded));
        });
    }

    private void applyFolders(java.util.List<FavoriteFolder> loaded) {
        if (isFinishing() || isDestroyed()) return;
        folderList.clear();
        folderList.addAll(loaded);
        if (adapter == null) {
            // Guest/read-only/invalid-session screens retain their original first-load timing.
            attachAdapter(null, true);
        } else {
            // First successful load reveals the other actions and folders in the same frame.
            // Later failed refreshes leave the previous rows in place.
            adapter.markFoldersLoaded();
            adapter.notifyDataSetChanged();
        }
        //他人主页没有公开夹时给出明确空态；自己的收藏页仍保留创建入口与图文收藏夹
        if (readOnly && loaded.isEmpty()) {
            showEmptyView("TA 没有公开的收藏夹");
        } else {
            hideEmptyView();
        }
        setRefreshing(false);
    }

    private void onFolderLongClick(int position) {
        if (position < 0 || position >= folderList.size()) return;
        FavoriteFolder folder = folderList.get(position);
        if (folder.mediaId == 0) {
            MsgUtil.showMsg("无法获取收藏夹信息，请稍后重试");
            return;
        }
        Intent intent = new Intent(this, FavoriteFolderEditActivity.class);
        intent.putExtra("mediaId", folder.mediaId);
        intent.putExtra("title", folder.name);
        intent.putExtra("intro", "");
        intent.putExtra("isDefault", folder.isDefault);
        startActivityForResult(intent, 1);
    }

    private void showCreateDialog() {
        Intent intent = new Intent(this, FavoriteFolderCreateActivity.class);
        startActivityForResult(intent, 2);
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if ((requestCode == 1 || requestCode == 2) && resultCode == RESULT_OK) {
            loadFolders();
        }
    }
}