package com.RobinNotBad.BiliClient.activity.music;

import android.os.Bundle;
import android.view.View;
import android.widget.TextView;

import androidx.recyclerview.widget.RecyclerView;

import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.activity.base.BaseActivity;
import com.RobinNotBad.BiliClient.adapter.KuwoListAdapter;
import com.RobinNotBad.BiliClient.ui.widget.recycler.CustomLinearManager;
import com.RobinNotBad.BiliClient.util.AdaptiveDialog;
import com.RobinNotBad.BiliClient.util.KuwoFavoriteDialogs;
import com.RobinNotBad.BiliClient.util.KuwoFavoriteStore;
import com.RobinNotBad.BiliClient.util.MsgUtil;

import java.util.ArrayList;
import java.util.List;

/**
 * 收藏夹列表（音乐首页第二行「收藏」进入）：展示本地收藏夹，支持新建、重命名、删除。
 * 首次进入至少自带一个「默认收藏夹」；点进某个收藏夹查看歌曲；把歌曲加入收藏夹在歌曲列表
 * 长按「收藏到收藏夹」，播放页「更多 → 收藏」也能选收藏夹；歌曲可在收藏夹之间互相迁移。
 */
public class KuwoFavoriteActivity extends BaseActivity {

    private final List<KuwoListAdapter.Row> rows = new ArrayList<>();
    private final List<KuwoFavoriteStore.Folder> folders = new ArrayList<>();
    private KuwoListAdapter adapter;
    private TextView emptyTip, headerMeta, headerAction;
    private int foldersRequestGeneration;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_kuwo_local_list);
        setTopbarExit();

        TextView pageName = findViewById(R.id.pageName);
        pageName.setText("收藏");
        TextView headerTitle = findViewById(R.id.headerTitle);
        headerTitle.setText("收藏夹");
        headerMeta = findViewById(R.id.headerMeta);
        headerAction = findViewById(R.id.headerAction);
        emptyTip = findViewById(R.id.emptyTip);

        headerAction.setText("＋ 新建收藏夹");
        headerAction.setVisibility(View.VISIBLE);
        headerAction.setOnClickListener(v -> KuwoFavoriteDialogs.promptCreateFolder(this, name -> {
            MsgUtil.showMsg("已新建收藏夹「" + name + "」");
            loadFolders();
        }));

        RecyclerView recyclerView = findViewById(R.id.recyclerView);
        adapter = new KuwoListAdapter(rows, this::onRowClick, this::onRowLongClick);
        recyclerView.setLayoutManager(new CustomLinearManager(this));
        recyclerView.setAdapter(adapter);
    }

    @Override
    protected void onResume() {
        super.onResume();
        loadFolders();
    }

    private void loadFolders() {
        final int generation = ++foldersRequestGeneration;
        KuwoFavoriteStore.loadAsync(this, loaded -> {
            if (isFinishing() || isDestroyed() || generation != foldersRequestGeneration) return;
            folders.clear();
            folders.addAll(loaded);
            rows.clear();
            for (int i = 0; i < folders.size(); i++) {
                KuwoFavoriteStore.Folder folder = folders.get(i);
                String cover = "";
                if (!folder.songs.isEmpty() && folder.songs.get(0) != null) {
                    cover = folder.songs.get(0).coverUrl;
                }
                rows.add(new KuwoListAdapter.Row(folder.name, folder.songs.size() + " 首歌曲",
                        cover, "", Integer.valueOf(i)));
            }
            adapter.notifyDataSetChanged();
            headerMeta.setText(folders.size() + " 个收藏夹");
            if (rows.isEmpty()) {
                emptyTip.setText("还没有收藏夹\n点上方「新建收藏夹」");
                emptyTip.setVisibility(View.VISIBLE);
            } else {
                emptyTip.setVisibility(View.GONE);
            }
        });
    }

    private void onRowClick(KuwoListAdapter.Row row) {
        if (row == null || !(row.tag instanceof Integer)) return;
        int index = (Integer) row.tag;
        if (index < 0 || index >= folders.size()) return;
        KuwoFavoriteFolderActivity.start(this, index);
    }

    private boolean onRowLongClick(KuwoListAdapter.Row row) {
        if (row == null || !(row.tag instanceof Integer)) return false;
        final int index = (Integer) row.tag;
        if (index < 0 || index >= folders.size()) return false;
        final KuwoFavoriteStore.Folder folder = folders.get(index);
        new AdaptiveDialog.Builder(this)
                .setTitle(folder.name)
                .setItems(new String[]{"重命名", "删除收藏夹"}, (dialog, which) -> {
                    dialog.dismiss();
                    if (which == 0) {
                        KuwoFavoriteDialogs.promptFolderName(this, "重命名收藏夹", folder.name, name -> {
                            if (isFinishing() || isDestroyed()) return;
                            KuwoFavoriteStore.renameFolderAsync(this, index, name, ok -> {
                                if (isFinishing() || isDestroyed()) return;
                                if (!ok) MsgUtil.showMsg("重命名失败（可能同名或保存失败）");
                                loadFolders();
                            });
                        });
                    } else if (folders.size() <= 1) {
                        MsgUtil.showMsg("至少保留一个收藏夹");
                    } else {
                        new AdaptiveDialog.Builder(this)
                                .setTitle("删除收藏夹")
                                .setMessage("确定删除「" + folder.name + "」？其中收藏的歌曲记录会一并删除。")
                                .setPositiveButton("删除", (confirm, whichButton) -> {
                                    KuwoFavoriteStore.deleteFolderAsync(this, index, ok -> {
                                        if (isFinishing() || isDestroyed()) return;
                                        MsgUtil.showMsg(ok ? "已删除收藏夹" : "删除失败（至少保留一个收藏夹）");
                                        loadFolders();
                                    });
                                })
                                .setNegativeButton("取消", null)
                                .show();
                    }
                })
                .setNegativeButton("取消", null)
                .show();
        return true;
    }
}
