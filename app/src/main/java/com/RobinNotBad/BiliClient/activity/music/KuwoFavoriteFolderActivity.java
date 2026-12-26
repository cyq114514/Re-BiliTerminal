package com.RobinNotBad.BiliClient.activity.music;

import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.view.View;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.activity.base.BaseActivity;
import com.RobinNotBad.BiliClient.adapter.KuwoListAdapter;
import com.RobinNotBad.BiliClient.model.KuwoSong;
import com.RobinNotBad.BiliClient.ui.widget.recycler.CustomLinearManager;
import com.RobinNotBad.BiliClient.util.AdaptiveDialog;
import com.RobinNotBad.BiliClient.util.KuwoDownloadDialogs;
import com.RobinNotBad.BiliClient.util.KuwoFavoriteDialogs;
import com.RobinNotBad.BiliClient.util.KuwoFavoriteStore;
import com.RobinNotBad.BiliClient.util.KuwoPlayback;
import com.RobinNotBad.BiliClient.util.MsgUtil;

import java.util.ArrayList;
import java.util.List;

/** 收藏夹内歌曲列表：点歌按当前收藏夹队列播放，长按可迁移到其他收藏夹、下载或移出收藏夹。 */
public class KuwoFavoriteFolderActivity extends BaseActivity {

    private static final String EXTRA_INDEX = "folder_index";

    public static void start(Context context, int folderIndex) {
        if (context == null) return;
        Intent intent = new Intent(context, KuwoFavoriteFolderActivity.class);
        intent.putExtra(EXTRA_INDEX, folderIndex);
        context.startActivity(intent);
    }

    private int folderIndex;
    private String folderName = "";
    private final List<KuwoListAdapter.Row> rows = new ArrayList<>();
    private final List<KuwoSong> songs = new ArrayList<>();
    private KuwoListAdapter adapter;
    private TextView headerTitle, headerMeta, headerAction, emptyTip;
    private int folderRequestGeneration;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_kuwo_local_list);
        setTopbarExit();

        folderIndex = getIntent().getIntExtra(EXTRA_INDEX, -1);
        TextView pageName = findViewById(R.id.pageName);
        pageName.setText("收藏夹");
        headerTitle = findViewById(R.id.headerTitle);
        headerMeta = findViewById(R.id.headerMeta);
        headerAction = findViewById(R.id.headerAction);
        emptyTip = findViewById(R.id.emptyTip);

        headerAction.setText("播放全部");
        headerAction.setOnClickListener(v -> {
            if (!songs.isEmpty()) KuwoPlayback.play(this, songs, 0);
        });

        RecyclerView recyclerView = findViewById(R.id.recyclerView);
        adapter = new KuwoListAdapter(rows, this::onRowClick, this::onRowLongClick);
        recyclerView.setLayoutManager(new CustomLinearManager(this));
        recyclerView.setAdapter(adapter);
    }

    @Override
    protected void onResume() {
        super.onResume();
        loadFolder();
    }

    private void loadFolder() {
        final int generation = ++folderRequestGeneration;
        KuwoFavoriteStore.loadAsync(this, folders -> {
            if (isFinishing() || isDestroyed() || generation != folderRequestGeneration) return;
            if (folderIndex < 0 || folderIndex >= folders.size()) {
                MsgUtil.showMsg("收藏夹不存在");
                finish();
                return;
            }
            KuwoFavoriteStore.Folder folder = folders.get(folderIndex);
            folderName = folder.name;
            songs.clear();
            songs.addAll(folder.songs);
            rows.clear();
            for (KuwoSong song : songs) {
                if (song != null) rows.add(KuwoListAdapter.songRow(song));
            }
            adapter.notifyDataSetChanged();
            headerTitle.setText(folderName);
            headerMeta.setText(songs.size() + " 首歌曲");
            headerAction.setVisibility(songs.isEmpty() ? View.GONE : View.VISIBLE);
            if (songs.isEmpty()) {
                emptyTip.setText("这个收藏夹还是空的\n在歌曲列表长按歌曲可收藏到这里");
                emptyTip.setVisibility(View.VISIBLE);
            } else {
                emptyTip.setVisibility(View.GONE);
            }
        });
    }

    private void onRowClick(KuwoListAdapter.Row row) {
        if (row == null || !(row.tag instanceof KuwoSong)) return;
        KuwoSong clicked = (KuwoSong) row.tag;
        int start = 0;
        for (int i = 0; i < songs.size(); i++) {
            if (songs.get(i) != null && songs.get(i).id == clicked.id) {
                start = i;
                break;
            }
        }
        KuwoPlayback.play(this, songs, start);
    }

    private boolean onRowLongClick(@NonNull KuwoListAdapter.Row row) {
        if (!(row.tag instanceof KuwoSong)) return false;
        final KuwoSong song = (KuwoSong) row.tag;
        new AdaptiveDialog.Builder(this)
                .setTitle(song.name)
                .setItems(new String[]{"移动到其他收藏夹", "下载", "从收藏夹移除"}, (dialog, which) -> {
                    dialog.dismiss();
                    if (which == 0) {
                        KuwoFavoriteDialogs.pickFolderToMove(this, song, folderIndex, this::loadFolder);
                    } else if (which == 1) {
                        KuwoDownloadDialogs.chooseDownloadQuality(this, song);
                    } else {
                        KuwoFavoriteStore.removeSongAsync(this, folderIndex, song.id, ok -> {
                            if (isFinishing() || isDestroyed()) return;
                            MsgUtil.showMsg(ok ? "已从收藏夹移除" : "移除失败");
                            loadFolder();
                        });
                    }
                })
                .setNegativeButton("取消", null)
                .show();
        return true;
    }
}
