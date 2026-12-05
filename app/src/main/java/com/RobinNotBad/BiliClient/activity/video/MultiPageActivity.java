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
import com.RobinNotBad.BiliClient.util.AdaptiveDialog;
import com.RobinNotBad.BiliClient.util.CenterThreadPool;
import com.RobinNotBad.BiliClient.util.FileUtil;
import com.RobinNotBad.BiliClient.util.MsgUtil;
import com.RobinNotBad.BiliClient.util.TerminalContext;
import com.RobinNotBad.BiliClient.util.ToolsUtil;

import java.io.File;
import java.util.ArrayList;
import java.util.Set;

//分页视频选集
//2023-07-17

public class MultiPageActivity extends BaseActivity {
    VideoInfo videoInfo;
    PlayerData playerData;
    PageChooseAdapter pageAdapter;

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
            final boolean downloadMode = intent.getIntExtra("download", 0) == 1;

            //下载模式下给已下完的分P加前缀（1.4.5）。
            //列表用的就是这个数组，后面点条目仍按真实下标取原始 pagenames，不受前缀影响
            ArrayList<String> pageNames = new ArrayList<>();
            for (int i = 0; i < videoInfo.pagenames.size(); i++) {
                String name = videoInfo.pagenames.get(i);
                pageNames.add(downloadMode && isPageCached(i) ? "【已缓存】" + name : name);
            }

            PageChooseAdapter adapter;
            if (downloadMode) {
                //列表第一项放「下载全部分P」入口卡（上游 2026-12-05 需求）；
                //它占 adapter position 0，但不影响下方分P的「真实下标」口径。
                View entry = buildDownloadAllEntry();
                entry.setOnClickListener(view -> confirmDownloadAllPages());
                pageAdapter = new PageChooseAdapter(this, pageNames, entry);
                //一键全选：顶栏长按缓存全部；长按单个分P可进入多选，勾选后顶栏长按只缓存勾选项
                textView.setText("长按分P多选，长按这里缓存（默认全部）");
            } else {
                pageAdapter = new PageChooseAdapter(this, pageNames);
            }
            adapter = pageAdapter;

            if (downloadMode) {    //下载模式
                adapter.setOnItemClickListener(position -> {
                    //多选模式下，点击条目切换勾选；无勾选时保持原来的单P下载
                    if (!adapter.getSelectedPositions().isEmpty()) {
                        adapter.toggleSelected(position);
                        return;
                    }
                    File downPath = FileUtil.getVideoDownloadPath(videoInfo.title, videoInfo.pagenames.get(position));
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
                //长按条目勾选/取消；顶部标题在多选时点击可清空勾选
                adapter.setOnItemLongClickListener(position -> {
                    boolean selected = adapter.toggleSelected(position);
                    int n = adapter.getSelectedPositions().size();
                    MsgUtil.showMsg(selected ? "已勾选 " + n + " 个分P" : (n == 0 ? "已取消多选" : "已取消勾选，剩 " + n + " 个"));
                });
                findViewById(R.id.top).setOnClickListener(v -> {
                    if (!adapter.getSelectedPositions().isEmpty()) {
                        adapter.clearSelected();
                        MsgUtil.showMsg("已取消多选");
                    } else {
                        finish();
                    }
                });
                findViewById(R.id.top).setOnLongClickListener(v -> {
                    Set<Integer> selected = adapter.getSelectedPositions();
                    if (selected.isEmpty()) {
                        confirmCacheAll();               //无勾选：一键缓存全部
                    } else {
                        confirmCacheSelected(selected);  //有勾选：只缓存勾选项
                    }
                    return true;
                });
            } else {        //普通播放模式
                //上次观看的P（详情页预取 playurl 时由 last_play_cid 带回），列表里高亮提示
                int historyIndex = playerData.cidHistory > 0 ? videoInfo.cids.indexOf(playerData.cidHistory) : -1;
                if (historyIndex >= 0) {
                    adapter.setHistoryIndex(historyIndex);
                    textView.setText("请选择分页（上次看到P" + (historyIndex + 1) + "）");
                }

                //无论选哪一P都用所选P重建 PlayerData：旧逻辑在"点回上次看的P"时复用了 cid 仍是P1的旧对象，
                //导致实际播放的是P1；续播进度由 PlayerApi 按 last_play_cid 配对校验后填入
                adapter.setOnItemClickListener(position -> {
                    playerData = videoInfo.toPlayerData(position);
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
     * 批量下载确认（上游 2026-12-05）：先说清「共 N 个分P」，再进清晰度选择页（batch=1）。
     * 队列里已有的、本地已下载完成的分P会由 DownloadService.startDownloadBatchMultiP 自动跳过。
     */
    private void confirmDownloadAllPages() {
        if (videoInfo == null || videoInfo.cids == null || videoInfo.cids.isEmpty()) {
            MsgUtil.showMsg("没有可下载的分P");
            return;
        }
        final int total = videoInfo.cids.size();
        new AdaptiveDialog.Builder(this)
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

    /**
     * 该分P是否已经下完：目录存在且没有 .DOWNLOADING 标记。
     */
    private boolean isPageCached(int index) {
        try {
            File downPath = FileUtil.getVideoDownloadPath(videoInfo.title, videoInfo.pagenames.get(index));
            if (!downPath.exists()) return false;
            return !new File(downPath, ".DOWNLOADING").exists();
        } catch (Exception e) {
            return false;
        }
    }

    /** 分P一键全部缓存（1.4.5 多选功能）：只补没下过的，已缓存的不重复入队 */
    private void confirmCacheAll() {
        if (videoInfo == null || videoInfo.pagenames == null) return;
        int pending = 0;
        for (int i = 0; i < videoInfo.pagenames.size(); i++) {
            if (!isPageCached(i)) pending++;
        }
        if (pending == 0) {
            MsgUtil.showMsg("所有分P都已缓存");
            return;
        }
        final int count = pending;
        final int qn = bestQn();
        new AdaptiveDialog.Builder(this)
                .setTitle("缓存全部")
                .setMessage("将把 " + count + " 个未缓存的分P加入下载队列，清晰度用当前可用的最高档。")
                .setPositiveButton("开始缓存", (dialog, which) ->
                        enqueueUncached(null, qn))
                .setNegativeButton("取消", null)
                .show();
    }

    /** 缓存勾选的分P：跳过已缓存的，只把选中的未缓存项加入队列 */
    private void confirmCacheSelected(Set<Integer> selected) {
        if (videoInfo == null || videoInfo.pagenames == null || selected == null || selected.isEmpty()) return;
        int pending = 0;
        for (int i : selected) {
            if (i >= 0 && i < videoInfo.pagenames.size() && !isPageCached(i)) pending++;
        }
        if (pending == 0) {
            MsgUtil.showMsg("选中的分P都已缓存");
            return;
        }
        final int count = pending;
        final int qn = bestQn();
        new AdaptiveDialog.Builder(this)
                .setTitle("缓存选中分P")
                .setMessage("将把选中的 " + count + " 个未缓存分P加入下载队列。")
                .setPositiveButton("开始缓存", (dialog, which) -> {
                    enqueueUncached(selected, qn);
                    if (pageAdapter != null) pageAdapter.clearSelected();
                })
                .setNegativeButton("取消", null)
                .show();
    }

    /**
     * 把未缓存的分P批量入队（P2：后台做文件 IO，主线程入队）。
     *
     * <p>isPageCached 每个分P都要访问文件系统，批量时逐个在主线程做会卡顿；但入队最终
     * 走到 {@link PlayerApi#startDownloading}，其中旧模式分支会 startActivity，必须留在主线程。
     * 因此拆成两段：后台只判断并收集未缓存下标，回到主线程再统一入队。
     *
     * @param selected 为 null 时表示全部分P；否则只处理勾选的分P
     */
    private void enqueueUncached(final Set<Integer> selected, final int qn) {
        if (videoInfo == null || videoInfo.pagenames == null) return;
        CenterThreadPool.run(() -> {
            final ArrayList<Integer> pendingPages = new ArrayList<>();
            int total = videoInfo.pagenames.size();
            if (selected == null) {
                for (int i = 0; i < total; i++) {
                    if (!isPageCached(i)) pendingPages.add(i);
                }
            } else {
                for (int i : selected) {
                    if (i >= 0 && i < total && !isPageCached(i)) pendingPages.add(i);
                }
            }
            CenterThreadPool.runOnUiThread(() -> {
                if (!ToolsUtil.isHostAlive(this)) return;
                if (pendingPages.isEmpty()) {
                    MsgUtil.showMsg("所选分P都已缓存");
                    return;
                }
                for (int i : pendingPages) {
                    PlayerApi.startDownloading(videoInfo, i, qn);
                }
                MsgUtil.showMsg("已加入下载队列\n可在「缓存」页查看进度");
            });
        });
    }

    /** 批量缓存的清晰度：详情页预取的 qn 列表里取最高一档，拿不到就退回 16（360P） */
    private int bestQn() {
        int best = 16;
        try {
            if (playerData != null && playerData.qnValueList != null) {
                for (int q : playerData.qnValueList) {
                    if (q > best) best = q;
                }
            }
        } catch (Throwable ignored) {
        }
        return best;
    }

}
