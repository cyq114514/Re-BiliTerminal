package com.RobinNotBad.BiliClient.activity.video;

import android.annotation.SuppressLint;
import android.content.Intent;
import android.os.Bundle;
import android.view.View;
import android.widget.TextView;

import androidx.recyclerview.widget.RecyclerView;

import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.activity.base.BaseActivity;
import com.RobinNotBad.BiliClient.adapter.video.PageChooseAdapter;
import com.RobinNotBad.BiliClient.api.PlayerApi;
import com.RobinNotBad.BiliClient.model.PlayerData;
import com.RobinNotBad.BiliClient.model.VideoInfo;
import com.RobinNotBad.BiliClient.ui.widget.recycler.CustomLinearManager;
import com.RobinNotBad.BiliClient.util.FileUtil;
import com.RobinNotBad.BiliClient.util.MsgUtil;
import com.RobinNotBad.BiliClient.util.TerminalContext;
import com.RobinNotBad.BiliClient.util.ToolsUtil;

import java.io.File;

//分页视频选集
//2023-07-17

public class MultiPageActivity extends BaseActivity {
    VideoInfo videoInfo;
    PlayerData playerData;

    @SuppressLint("MissingInflatedId")
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_simple_list);
        RecyclerView recyclerView = findViewById(R.id.recyclerView);
        findViewById(R.id.top).setOnClickListener(view -> finish());

        TextView textView = findViewById(R.id.pageName);
        textView.setText("请选择分页");

        Intent intent = getIntent();
        playerData = intent.getParcelableExtra("data");

        TerminalContext.getInstance().getVideoInfoByAidOrBvId(playerData.aid, "").observe(this, result -> {
            //失败此前无任何反馈：无 loading 无提示，列表永久空白（X-16）
            result.onFailure(e -> {
                MsgUtil.showMsgLong("分集信息获取失败，请返回重试");
                finish();
            });
            result.onSuccess((videoInfo -> {
            if (!ToolsUtil.isHostAlive(this)) return;
            this.videoInfo = videoInfo;

            PageChooseAdapter adapter;
            if (intent.getIntExtra("download", 0) == 1) {    //下载模式
                //列表第一项放「下载全部分P」入口卡（2026-12-05 需求）
                View entry = buildDownloadAllEntry();
                entry.setOnClickListener(view -> confirmDownloadAllPages());
                adapter = new PageChooseAdapter(this, videoInfo.pagenames, entry);
                adapter.setOnItemClickListener(position -> {
                    File rootPath = new File(FileUtil.getVideoDownloadPath(), FileUtil.stringToFile(videoInfo.title));
                    File downPath = new File(rootPath, FileUtil.stringToFile(videoInfo.pagenames.get(position)));
                    if (downPath.exists()) {
                        File file_sign = new File(downPath, ".DOWNLOADING");
                        MsgUtil.showMsg(file_sign.exists() ? "已在下载队列" : "已下载完成");
                    } else {
                        startActivity(
                                new Intent()
                                        .putExtra("page", position)
                                        .setClass(this, QualityChooserActivity.class)
                                        .putExtra("aid", videoInfo.aid)
                                        .putExtra("bvid", videoInfo.bvid)
                        );
                    }
                });
            } else {        //普通播放模式
                adapter = new PageChooseAdapter(this, videoInfo.pagenames);
                //上次观看的P（详情页预取 playurl 时由 last_play_cid 带回），列表里高亮提示
                int historyIndex = playerData.cidHistory > 0 ? videoInfo.cids.indexOf(playerData.cidHistory) : -1;
                if (historyIndex >= 0) {
                    adapter.setHistoryIndex(historyIndex);
                    textView.setText("请选择分页（上次看到P" + (historyIndex + 1) + "）");
                }

                //无论选哪一P都用所选P重建 PlayerData：旧逻辑在"点回上次看的P"时复用了 cid 仍是P1的旧对象，
                //导致实际播放的是P1；续播进度由 PlayerApi 按 last_play_cid 配对校验后填入
                adapter.setOnItemClickListener(position -> {
                    //保留详情页传来的静音起播意图：这里整体重建 PlayerData，
                    //不显式带上就会丢掉"点了静音播放"这个选择
                    boolean muteOnStart = playerData != null && playerData.muteOnStart;
                    playerData = videoInfo.toPlayerData(position);
                    playerData.muteOnStart = muteOnStart;
                    playerData.timeStamp = 0;
                    PlayerApi.startGettingUrl(playerData);
                });
            }

            recyclerView.setLayoutManager(new CustomLinearManager(this));
            recyclerView.setAdapter(adapter);
            }));
        });

    }

    /** 「下载全部分P」入口卡：复用音频入口卡布局，图标换成下载 */
    private View buildDownloadAllEntry() {
        View card = getLayoutInflater().inflate(R.layout.view_audio_entry_card, null, false);
        TextView titleView = card.findViewById(R.id.audioEntryTitle);
        TextView subView = card.findViewById(R.id.audioEntrySub);
        android.widget.ImageView icon = card.findViewById(R.id.audioEntryIcon);
        if (titleView != null) titleView.setText("下载全部分P");
        if (subView != null) subView.setText("选一次清晰度，全部加入下载队列");
        if (icon != null) {
            icon.setImageResource(R.drawable.icon_download);
            if (android.os.Build.VERSION.SDK_INT >= 21) {
                icon.setImageTintList(android.content.res.ColorStateList.valueOf(
                        com.RobinNotBad.BiliClient.ui.theme.ThemeManager.getPrimary()));
            }
        }
        return card;
    }

    /**
     * 批量下载确认：先说清「共 N 个分P」，再进清晰度选择页（batch=1）。
     *
     * <p>不设分P数量上限：队列里已有的、本地已下载完成的分P会由
     * {@code DownloadService.startDownloadBatchMultiP} 自动跳过。
     */
    private void confirmDownloadAllPages() {
        if (videoInfo == null || videoInfo.cids == null || videoInfo.cids.isEmpty()) {
            MsgUtil.showMsg("没有可下载的分P");
            return;
        }
        final int total = videoInfo.cids.size();
        new com.RobinNotBad.BiliClient.util.AdaptiveDialog.Builder(this)
                .setTitle("下载全部分P")
                .setMessage("将把该视频的全部分P加入下载队列：共 " + total + " 个分P。\n\n"
                        + "下一步选清晰度（队列里已有、或本地已下载完成的分P会自动跳过）。"
                        + "视频体积取决于清晰度与分P时长，请留意剩余空间；"
                        + "下载在后台进行，可在「我的 → 下载」查看进度并随时取消。")
                .setPositiveButton("选择清晰度", (dialog, which) ->
                        startActivity(new Intent(this, QualityChooserActivity.class)
                                .putExtra("page", 0)
                                .putExtra("aid", videoInfo.aid)
                                .putExtra("bvid", videoInfo.bvid)
                                .putExtra("batch", 1)))
                .setNegativeButton("取消", null)
                .show();
    }

}