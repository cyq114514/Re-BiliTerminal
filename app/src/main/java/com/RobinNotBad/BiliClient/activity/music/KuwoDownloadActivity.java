package com.RobinNotBad.BiliClient.activity.music;

import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;

import androidx.recyclerview.widget.RecyclerView;

import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.activity.base.BaseActivity;
import com.RobinNotBad.BiliClient.activity.video.local.DownloadListActivity;
import com.RobinNotBad.BiliClient.adapter.KuwoListAdapter;
import com.RobinNotBad.BiliClient.model.DownloadSection;
import com.RobinNotBad.BiliClient.service.DownloadService;
import com.RobinNotBad.BiliClient.ui.widget.recycler.CustomLinearManager;
import com.RobinNotBad.BiliClient.util.AdaptiveDialog;
import com.RobinNotBad.BiliClient.util.CenterThreadPool;
import com.RobinNotBad.BiliClient.util.FileUtil;
import com.RobinNotBad.BiliClient.util.GlideUtil;
import com.RobinNotBad.BiliClient.util.KuwoDownloadManager;
import com.RobinNotBad.BiliClient.util.KuwoPlayback;
import com.RobinNotBad.BiliClient.util.MsgUtil;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 下载页（音乐首页第三行「下载」进入）：
 * <ul>
 *   <li>上方「正在下载」卡片：展示排队/下载中的酷我歌曲与 B 站 au/仅音频缓存任务，
 *       实时显示品质、百分比、进度条、下载速度与已下/总大小，点击可取消或移出队列；</li>
 *   <li>下方已下载列表：点击本地播放，长按导出到公共 Music 或删除。</li>
 * </ul>
 */
public class KuwoDownloadActivity extends BaseActivity {

    /** 卡片内最多同时展示的任务条数，超出用底部汇总行提示，避免小圆屏被卡片占满 */
    private static final int MAX_VISIBLE_ACTIVE = 4;
    private static final long POLL_INTERVAL_MS = 1000L;

    private static class ActiveHolder {
        TextView title, subtitle, percentText, statusSpeed, sizeText;
        ImageView cover;
        ProgressBar progressBar;
    }

    private final List<KuwoListAdapter.Row> rows = new ArrayList<>();
    private final List<KuwoDownloadManager.DownloadedSong> downloads = new ArrayList<>();
    private final Map<String, View> activeItemViews = new LinkedHashMap<>();
    private final Handler handler = new Handler(Looper.getMainLooper());

    private KuwoListAdapter adapter;
    private TextView emptyTip, headerMeta, activeTitle, activeMore, completedLabel;
    private LinearLayout activeContainer;
    private View activeCard;

    private volatile boolean resumed;
    private volatile boolean snapshotLoading;
    private volatile boolean completedDirty = true;
    private long refreshGeneration;
    private List<KuwoDownloadManager.ActiveTask> lastBoundActive = new ArrayList<>();
    private Set<Long> lastKuwoIds = new HashSet<>();
    private String lastActiveKeySignature = "";

    private final Runnable poller = new Runnable() {
        @Override
        public void run() {
            if (!resumed || isFinishing() || isDestroyed()) return;
            requestSnapshot();
            handler.postDelayed(this, POLL_INTERVAL_MS);
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_kuwo_download);
        setTopbarExit();

        TextView pageName = findViewById(R.id.pageName);
        pageName.setText("下载");
        headerMeta = findViewById(R.id.headerMeta);
        emptyTip = findViewById(R.id.emptyTip);

        activeCard = findViewById(R.id.activeCard);
        activeTitle = findViewById(R.id.activeTitle);
        activeMore = findViewById(R.id.activeMore);
        activeContainer = findViewById(R.id.activeContainer);
        completedLabel = findViewById(R.id.completedLabel);

        RecyclerView recyclerView = findViewById(R.id.recyclerView);
        adapter = new KuwoListAdapter(rows, this::onRowClick, this::onRowLongClick);
        recyclerView.setLayoutManager(new CustomLinearManager(this));
        recyclerView.setAdapter(adapter);
    }

    @Override
    protected void onResume() {
        super.onResume();
        resumed = true;
        completedDirty = true;
        handler.removeCallbacks(poller);
        requestSnapshot();
        handler.postDelayed(poller, POLL_INTERVAL_MS);
    }

    @Override
    protected void onPause() {
        resumed = false;
        handler.removeCallbacks(poller);
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        resumed = false;
        refreshGeneration++;
        handler.removeCallbacksAndMessages(null);
        super.onDestroy();
    }

    /** 后台线程采集任务与已完成列表快照，回主线程渲染（避免手表上读 SQLite/JSON 卡顿）。 */
    private void requestSnapshot() {
        if (snapshotLoading) return;
        snapshotLoading = true;
        final long generation = ++refreshGeneration;
        final boolean reloadCompleted = completedDirty;
        CenterThreadPool.run(() -> {
            final List<KuwoDownloadManager.ActiveTask> active = new ArrayList<>(
                    KuwoDownloadManager.activeTasks());
            active.addAll(loadBiliAudioTasks());
            final List<KuwoDownloadManager.DownloadedSong> completed =
                    reloadCompleted ? KuwoDownloadManager.list(this) : null;
            handler.post(() -> {
                snapshotLoading = false;
                if (!resumed || isFinishing() || isDestroyed()
                        || generation != refreshGeneration) return;
                if (completed != null) {
                    completedDirty = false;
                    bindCompleted(completed, !active.isEmpty());
                }
                bindActive(active);
            });
        });
    }

    /** 读取 DownloadService 里的音频缓存任务（B 站 au 与视频仅音频），不含普通视频缓存。 */
    private List<KuwoDownloadManager.ActiveTask> loadBiliAudioTasks() {
        List<KuwoDownloadManager.ActiveTask> out = new ArrayList<>();
        try {
            ArrayList<DownloadSection> all = DownloadService.getAll();
            if (all == null) return out;
            DownloadSection running = DownloadService.section;
            boolean serviceStarted = DownloadService.started;
            for (DownloadSection section : all) {
                if (section == null || !section.isAudioOnly()) continue;
                String state = section.state == null ? "" : section.state;
                boolean isRunning = DownloadService.isTaskRunning(section.id)
                        || (serviceStarted && "downloading".equals(state)
                        && running != null && running.id == section.id);
                boolean queued = "none".equals(state);
                if (!isRunning && !queued) continue; // error / 其它状态不进正在下载卡片

                KuwoDownloadManager.ActiveTask task = new KuwoDownloadManager.ActiveTask(section.id);
                task.source = "bili";
                task.name = section.title == null ? "" : section.title;
                task.artist = section.isAuAudio() ? "B站音频" : "仅音频缓存";
                task.cover = section.url_cover == null ? "" : section.url_cover;
                task.label = "";
                if (isRunning) {
                    task.status = DownloadService.state == null || DownloadService.state.isEmpty()
                            ? "下载中" : DownloadService.state;
                    task.doneBytes = DownloadService.doneBytes;
                    task.totalBytes = DownloadService.totalBytes;
                    task.speedBps = DownloadService.speedBps;
                    task.queuedOnly = false;
                } else {
                    task.status = "排队中";
                    task.queuedOnly = true;
                }
                out.add(task);
            }
        } catch (Throwable ignored) {
            // 下载库不可读时仅不显示 B 站任务，不影响酷我任务展示
        }
        return out;
    }

    private void bindCompleted(List<KuwoDownloadManager.DownloadedSong> completed,
                               boolean hasActiveTasks) {
        downloads.clear();
        downloads.addAll(completed);
        rows.clear();
        for (KuwoDownloadManager.DownloadedSong song : downloads) {
            rows.add(new KuwoListAdapter.Row(song.name, song.artist, song.cover,
                    song.label == null ? "" : song.label, song));
        }
        adapter.notifyDataSetChanged();
        if (downloads.isEmpty()) {
            if (!hasActiveTasks) {
                emptyTip.setText("还没有下载或缓存的音乐\n在播放器「更多」点「缓存音频」，或在歌曲列表长按「下载」");
                emptyTip.setVisibility(View.VISIBLE);
            } else {
                emptyTip.setVisibility(View.GONE);
            }
        } else {
            emptyTip.setVisibility(View.GONE);
        }
    }

    private void bindActive(List<KuwoDownloadManager.ActiveTask> tasks) {
        int count = tasks.size();
        lastBoundActive = new ArrayList<>(tasks);
        if (count == 0) {
            activeCard.setVisibility(View.GONE);
            completedLabel.setVisibility(View.GONE);
            activeItemViews.clear();
            activeContainer.removeAllViews();
            lastActiveKeySignature = "";
            headerMeta.setText(downloads.size() + " 首歌曲");
            if (downloads.isEmpty()) emptyTip.setVisibility(View.VISIBLE);
            syncCompletedReloadFlag(tasks);
            if (completedDirty && !snapshotLoading) requestSnapshot();
            return;
        }

        activeCard.setVisibility(View.VISIBLE);
        activeTitle.setText("正在下载（" + count + "）");
        completedLabel.setVisibility(downloads.isEmpty() ? View.GONE : View.VISIBLE);
        emptyTip.setVisibility(View.GONE);
        headerMeta.setText(downloads.size() + " 首已下载 · " + count + " 首进行中");

        // 集合成员变了才重建子视图；同一批任务每秒只刷文字/进度，不闪动
        StringBuilder signature = new StringBuilder();
        for (KuwoDownloadManager.ActiveTask task : tasks) {
            signature.append(task.key()).append(',');
        }
        String signatureText = signature.toString();
        if (!signatureText.equals(lastActiveKeySignature)) {
            lastActiveKeySignature = signatureText;
            activeItemViews.clear();
            activeContainer.removeAllViews();
            LayoutInflater inflater = LayoutInflater.from(this);
            int visible = Math.min(count, MAX_VISIBLE_ACTIVE);
            for (int i = 0; i < visible; i++) {
                KuwoDownloadManager.ActiveTask task = tasks.get(i);
                View item = inflater.inflate(R.layout.item_kuwo_downloading, activeContainer, false);
                ActiveHolder holder = new ActiveHolder();
                holder.cover = item.findViewById(R.id.cover);
                holder.title = item.findViewById(R.id.title);
                holder.subtitle = item.findViewById(R.id.subtitle);
                holder.percentText = item.findViewById(R.id.percentText);
                holder.progressBar = item.findViewById(R.id.progressBar);
                holder.statusSpeed = item.findViewById(R.id.statusSpeed);
                holder.sizeText = item.findViewById(R.id.sizeText);
                item.setTag(holder);
                final String taskKey = task.key();
                item.setOnClickListener(v -> {
                    KuwoDownloadManager.ActiveTask target = findTaskByKey(taskKey);
                    if (target != null) showActiveTaskDialog(target);
                });
                activeItemViews.put(task.key(), item);
                activeContainer.addView(item);
            }
        }

        for (int i = 0; i < Math.min(count, MAX_VISIBLE_ACTIVE); i++) {
            KuwoDownloadManager.ActiveTask task = tasks.get(i);
            View item = activeItemViews.get(task.key());
            if (item == null) continue;
            ActiveHolder holder = (ActiveHolder) item.getTag();
            bindActiveHolder(holder, task);
        }

        if (count > MAX_VISIBLE_ACTIVE) {
            activeMore.setText("还有 " + (count - MAX_VISIBLE_ACTIVE) + " 首排队等待…");
            activeMore.setVisibility(View.VISIBLE);
        } else {
            activeMore.setVisibility(View.GONE);
        }

        // 有酷我任务结束（成功/失败离开队列）时立刻重新读一次索引，让成品马上出现在下方列表
        syncCompletedReloadFlag(tasks);
        if (completedDirty && !snapshotLoading) requestSnapshot();
    }

    private void syncCompletedReloadFlag(List<KuwoDownloadManager.ActiveTask> tasks) {
        Set<Long> nowIds = new HashSet<>();
        for (KuwoDownloadManager.ActiveTask task : tasks) {
            if ("kuwo".equals(task.source)) nowIds.add(task.id);
        }
        // 上一次的活跃集合里有 rid 这次不在了，说明有任务离开队列（完成、失败或取消）
        for (Long previous : lastKuwoIds) {
            if (!nowIds.contains(previous)) {
                completedDirty = true;
                break;
            }
        }
        lastKuwoIds = nowIds;
    }

    private KuwoDownloadManager.ActiveTask findTaskByKey(String key) {
        if (key == null) return null;
        for (KuwoDownloadManager.ActiveTask task : lastBoundActive) {
            if (key.equals(task.key())) return task;
        }
        return null;
    }

    private void bindActiveHolder(ActiveHolder holder, KuwoDownloadManager.ActiveTask task) {
        holder.title.setText(task.name == null || task.name.isEmpty() ? "未命名" : task.name);
        String subtitle;
        if ("bili".equals(task.source)) {
            subtitle = task.artist == null || task.artist.isEmpty() ? "音频缓存" : task.artist;
        } else {
            String artist = task.artist == null ? "" : task.artist;
            String label = task.label == null ? "" : task.label;
            if (label.isEmpty() || "自动".equals(label)) subtitle = artist;
            else subtitle = artist.isEmpty() ? label : artist + " · " + label;
        }
        holder.subtitle.setText(subtitle);

        int percent = KuwoDownloadManager.progressPercent(task.doneBytes, task.totalBytes);
        if (percent >= 0) {
            holder.percentText.setText(percent + "%");
            holder.progressBar.setIndeterminate(false);
            holder.progressBar.setProgress(percent);
        } else {
            holder.percentText.setText("");
            holder.progressBar.setIndeterminate(!"排队中".equals(task.status));
            holder.progressBar.setProgress(0);
        }
        holder.statusSpeed.setText(
                KuwoDownloadManager.statusSpeedText(task.status, task.speedBps));
        // 排队中的任务还没产生流量，大小栏不显示 0B 干扰
        if ("排队中".equals(task.status)) {
            holder.sizeText.setText("");
        } else {
            holder.sizeText.setText(
                    KuwoDownloadManager.formatSizeText(task.doneBytes, task.totalBytes));
        }

        if ("bili".equals(task.source)) {
            if (task.cover == null || task.cover.isEmpty()) holder.cover.setImageResource(R.mipmap.akari);
            else GlideUtil.requestRaw(holder.cover, task.cover, R.mipmap.akari);
        } else if (task.cover == null || task.cover.isEmpty()) {
            holder.cover.setImageResource(R.mipmap.akari);
        } else {
            GlideUtil.requestRaw(holder.cover, task.cover, R.mipmap.akari);
        }
    }

    /** 点击进行中任务：查看明细，并提供取消（酷我）/移出队列（排队中的 B 站缓存）或跳转下载列表。 */
    private void showActiveTaskDialog(KuwoDownloadManager.ActiveTask task) {
        String detail = KuwoDownloadManager.statusSpeedText(task.status, task.speedBps) + "\n"
                + KuwoDownloadManager.formatSizeText(task.doneBytes, task.totalBytes);
        AdaptiveDialog.Builder builder = new AdaptiveDialog.Builder(this).setTitle(task.name);
        if ("kuwo".equals(task.source)) {
            builder.setMessage(detail + "\n音质：" + (task.label == null ? "" : task.label))
                    .setPositiveButton("取消下载", (dialog, which) -> {
                        dialog.dismiss();
                        KuwoDownloadManager.cancelDownload(task.id);
                        handler.postDelayed(this::requestSnapshot, 300L);
                    })
                    .setNegativeButton("关闭", null)
                    .show();
            return;
        }

        builder.setMessage(detail + "\n\n完成后在「本地缓存」音频页查看，可在那里导出 MP3。")
                .setPositiveButton("打开下载列表", (dialog, which) -> {
                    dialog.dismiss();
                    startActivity(new android.content.Intent(this, DownloadListActivity.class));
                });
        if (task.queuedOnly) {
            builder.setNeutralButton("移出队列", (dialog, which) -> {
                dialog.dismiss();
                CenterThreadPool.run(() -> DownloadService.deleteSection(task.id));
                handler.postDelayed(() -> {
                    completedDirty = true;
                    requestSnapshot();
                }, 300L);
            });
        }
        builder.setNegativeButton("关闭", null).show();
    }

    private void onRowClick(KuwoListAdapter.Row row) {
        if (row == null || !(row.tag instanceof KuwoDownloadManager.DownloadedSong)) return;
        KuwoDownloadManager.DownloadedSong clicked = (KuwoDownloadManager.DownloadedSong) row.tag;
        int start = 0;
        for (int i = 0; i < downloads.size(); i++) {
            if (downloads.get(i) != null && downloads.get(i).id == clicked.id) {
                start = i;
                break;
            }
        }
        KuwoPlayback.playDownloaded(this, downloads, start);
    }

    private boolean onRowLongClick(KuwoListAdapter.Row row) {
        if (row == null || !(row.tag instanceof KuwoDownloadManager.DownloadedSong)) return false;
        final KuwoDownloadManager.DownloadedSong song = (KuwoDownloadManager.DownloadedSong) row.tag;
        new AdaptiveDialog.Builder(this)
                .setTitle(song.name)
                .setItems(new String[]{"导出到 Music 目录", "删除下载"}, (dialog, which) -> {
                    dialog.dismiss();
                    if (which == 0) {
                        exportSong(song);
                    } else {
                        new AdaptiveDialog.Builder(this)
                                .setTitle("删除下载")
                                .setMessage("确定删除「" + song.name + "」？本地文件会一并删除。")
                                .setPositiveButton("删除", (confirm, whichButton) -> {
                                    boolean ok = KuwoDownloadManager.delete(this, song.id);
                                    MsgUtil.showMsg(ok ? "已删除下载" : "删除失败");
                                    completedDirty = true;
                                    requestSnapshot();
                                })
                                .setNegativeButton("取消", null)
                                .show();
                    }
                })
                .setNegativeButton("取消", null)
                .show();
        return true;
    }

    /** 把缓存文件单独导出到公共 Music 目录（私有目录回落缓存用）。 */
    private void exportSong(KuwoDownloadManager.DownloadedSong song) {
        if (!FileUtil.checkStoragePermission()) {
            FileUtil.requestStoragePermission(this);
            MsgUtil.showMsg("请授予存储权限后再次导出");
            return;
        }
        KuwoDownloadManager.ExportResult result =
                KuwoDownloadManager.exportToPublicMusic(this, song.id);
        MsgUtil.showMsg(result.message);
        completedDirty = true;
        requestSnapshot();
    }
}
