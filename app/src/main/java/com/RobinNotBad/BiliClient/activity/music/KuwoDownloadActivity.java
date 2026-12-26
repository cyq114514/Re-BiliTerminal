package com.RobinNotBad.BiliClient.activity.music;

import android.content.Context;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;

import androidx.core.view.ViewCompat;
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
 *   <li>顶部「正在下载 / 下载失败」卡片：展示排队/下载中/失败中断的酷我歌曲与 B 站 au/仅音频缓存任务，
 *       实时显示品质、百分比、进度条、下载速度与已下/总大小；点击进行中任务可取消/移出队列，
 *       点击失败或中断任务可重试/移除记录；</li>
 *   <li>下方已下载列表：点击本地播放，长按导出到公共 Music 或删除。</li>
 *   <li>整页放在 RotaryNestedScrollView 内，矮屏/圆屏手表也能下滑看全卡片与列表。</li>
 * </ul>
 */
public class KuwoDownloadActivity extends BaseActivity {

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
    private boolean autoResumeTried;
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
        View pageScroll = findViewById(R.id.pageScroll);
        if (pageScroll instanceof ViewGroup) allowRoundEdgeScroll((ViewGroup) pageScroll);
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
        // 整页滚动交给外层 RotaryNestedScrollView，内嵌列表高度随内容展开
        ViewCompat.setNestedScrollingEnabled(recyclerView, false);
    }

    @Override
    protected void onResume() {
        super.onResume();
        resumed = true;
        completedDirty = true;
        autoResumeTried = false;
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

    private static class BiliLoad {
        final List<KuwoDownloadManager.ActiveTask> tasks = new ArrayList<>();
        /** 服务未运行导致中断的首个音频任务行 id；页面恢复时自动尝试续跑一次 */
        long resumeId = -1L;
    }

    /** 后台线程采集任务与已完成列表快照，回主线程渲染（避免手表上读 SQLite/JSON 卡顿）。 */
    private void requestSnapshot() {
        if (snapshotLoading) return;
        snapshotLoading = true;
        final long generation = ++refreshGeneration;
        final boolean reloadCompleted = completedDirty;
        final Context appContext = getApplicationContext();
        CenterThreadPool.run(() -> {
            final List<KuwoDownloadManager.ActiveTask> active = new ArrayList<>(
                    KuwoDownloadManager.activeTasks());
            // 失败/中断的酷我任务（含上次进程遗留的日志恢复项）
            active.addAll(KuwoDownloadManager.failedTasks(appContext));
            final BiliLoad bili = loadBiliAudioTasks();
            active.addAll(bili.tasks);
            final List<KuwoDownloadManager.DownloadedSong> completed =
                    reloadCompleted ? KuwoDownloadManager.list(appContext) : null;
            final long resumeId = bili.resumeId;
            handler.post(() -> {
                snapshotLoading = false;
                if (!resumed || isFinishing() || isDestroyed()
                        || generation != refreshGeneration) return;
                if (completed != null) {
                    completedDirty = false;
                    bindCompleted(completed, !active.isEmpty());
                }
                bindActive(active);
                maybeAutoResumeBili(resumeId);
            });
        });
    }

    /** 读取 DownloadService 里的音频缓存任务（B 站 au 与视频仅音频），不含普通视频缓存。 */
    private BiliLoad loadBiliAudioTasks() {
        BiliLoad load = new BiliLoad();
        try {
            ArrayList<DownloadSection> all = DownloadService.getAll();
            if (all == null) return load;
            DownloadSection running = DownloadService.section;
            boolean serviceStarted = DownloadService.started;
            for (DownloadSection section : all) {
                if (section == null || !section.isAudioOnly()) continue;
                String state = section.state == null ? "" : section.state;
                boolean isRunning = DownloadService.isTaskRunning(section.id)
                        || (serviceStarted && "downloading".equals(state)
                        && running != null && running.id == section.id);
                boolean isError = "error".equals(state);
                // 错误行只把 B 站 au 音频纳入音乐下载页兜底（视频仅音频缓存失败留在下载列表处理）
                if (isError && !section.isAuAudio()) continue;
                if (!isRunning && !isError && !"none".equals(state) && !"downloading".equals(state)) continue;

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
                } else if (isError) {
                    task.failed = true;
                    task.interrupted = false;
                    task.status = "下载失败";
                    task.error = "缓存失败，点击重试";
                    task.queuedOnly = false;
                } else if (serviceStarted) {
                    // 下载服务仍在运行：none / 遗留 downloading 行按队列顺序等待 worker 处理
                    task.status = "排队中";
                    task.queuedOnly = true;
                } else {
                    // 进程重启或服务已退出：行还留在库里但没有 worker 执行，标记为中断可重试
                    task.failed = true;
                    task.interrupted = true;
                    task.status = "下载失败";
                    task.error = "上次缓存被中断，点击重试";
                    task.queuedOnly = false;
                    if (load.resumeId < 0) load.resumeId = section.id;
                }
                load.tasks.add(task);
            }
        } catch (Throwable ignored) {
            // 下载库不可读时仅不显示 B 站任务，不影响酷我任务展示
        }
        return load;
    }

    /** 页面恢复时若发现被中断的音频缓存任务且服务未运行，自动尝试续跑一次（失败后仍可手动点重试）。 */
    private void maybeAutoResumeBili(long resumeId) {
        if (resumeId <= 0 || autoResumeTried || !resumed || DownloadService.started) return;
        autoResumeTried = true;
        CenterThreadPool.run(() -> DownloadService.retry(resumeId));
        handler.postDelayed(this::requestSnapshot, 400L);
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
        int activeCount = 0;
        int failedCount = 0;
        for (KuwoDownloadManager.ActiveTask task : tasks) {
            if (task.failed) failedCount++;
            else activeCount++;
        }
        lastBoundActive = new ArrayList<>(tasks);
        if (count == 0) {
            activeCard.setVisibility(View.GONE);
            completedLabel.setVisibility(View.GONE);
            activeItemViews.clear();
            activeContainer.removeAllViews();
            activeMore.setVisibility(View.GONE);
            lastActiveKeySignature = "";
            headerMeta.setText(downloads.size() + " 首歌曲");
            if (downloads.isEmpty()) emptyTip.setVisibility(View.VISIBLE);
            syncCompletedReloadFlag(tasks);
            if (completedDirty && !snapshotLoading) requestSnapshot();
            return;
        }

        activeCard.setVisibility(View.VISIBLE);
        activeMore.setVisibility(View.GONE);
        if (failedCount == 0) {
            activeTitle.setText("正在下载（" + activeCount + "）");
        } else if (activeCount == 0) {
            activeTitle.setText("下载失败（" + failedCount + "）");
        } else {
            activeTitle.setText("正在下载（" + activeCount + "）· 失败 " + failedCount);
        }
        completedLabel.setVisibility(downloads.isEmpty() ? View.GONE : View.VISIBLE);
        emptyTip.setVisibility(View.GONE);
        StringBuilder meta = new StringBuilder();
        meta.append(downloads.size()).append(" 首已下载");
        if (activeCount > 0) meta.append(" · ").append(activeCount).append(" 首进行中");
        if (failedCount > 0) meta.append(" · ").append(failedCount).append(" 首失败");
        headerMeta.setText(meta.toString());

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
            for (int i = 0; i < count; i++) {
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

        for (int i = 0; i < count; i++) {
            KuwoDownloadManager.ActiveTask task = tasks.get(i);
            View item = activeItemViews.get(task.key());
            if (item == null) continue;
            ActiveHolder holder = (ActiveHolder) item.getTag();
            bindActiveHolder(holder, task);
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

        if (task.failed) {
            holder.percentText.setText("失败");
            holder.progressBar.setIndeterminate(false);
            holder.progressBar.setProgress(0);
            holder.statusSpeed.setText(task.interrupted ? "已中断 · 点击重试" : "下载失败 · 点击重试");
            holder.sizeText.setText(task.label == null || task.label.isEmpty()
                    || "自动".equals(task.label) ? "" : task.label);
            bindActiveCover(holder, task);
            return;
        }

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

        bindActiveCover(holder, task);
    }

    private void bindActiveCover(ActiveHolder holder, KuwoDownloadManager.ActiveTask task) {
        if (task.cover == null || task.cover.isEmpty()) {
            holder.cover.setImageResource(R.mipmap.akari);
        } else {
            GlideUtil.requestRaw(holder.cover, task.cover, R.mipmap.akari);
        }
    }

    /** 点击任务：进行中查看明细/取消；失败或中断任务提供重试/移除记录。 */
    private void showActiveTaskDialog(KuwoDownloadManager.ActiveTask task) {
        if (task.failed) {
            showFailedTaskDialog(task);
            return;
        }
        String detail = KuwoDownloadManager.statusSpeedText(task.status, task.speedBps) + "\n"
                + KuwoDownloadManager.formatSizeText(task.doneBytes, task.totalBytes);
        AdaptiveDialog.Builder builder = new AdaptiveDialog.Builder(this).setTitle(task.name);
        if ("kuwo".equals(task.source)) {
            builder.setMessage(detail + "\n音质：" + (task.label == null ? "" : task.label))
                    .setPositiveButton("取消下载", (dialog, which) -> {
                        dialog.dismiss();
                        boolean ok = KuwoDownloadManager.cancelDownload(task.id);
                        if (!ok) MsgUtil.showMsg("任务已结束");
                        handler.postDelayed(this::requestSnapshot, 150L);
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

    private void showFailedTaskDialog(final KuwoDownloadManager.ActiveTask task) {
        String reason = task.error == null || task.error.isEmpty() ? "未知错误" : task.error;
        if ("bili".equals(task.source)) {
            new AdaptiveDialog.Builder(this)
                    .setTitle(task.name)
                    .setMessage("下载失败原因：" + reason + "\n\n重试会重新加入缓存队列。")
                    .setPositiveButton("重试下载", (dialog, which) -> {
                        dialog.dismiss();
                        CenterThreadPool.run(() -> DownloadService.retry(task.id));
                        handler.postDelayed(this::requestSnapshot, 400L);
                    })
                    .setNeutralButton("删除任务", (dialog, which) -> {
                        dialog.dismiss();
                        CenterThreadPool.run(() -> DownloadService.deleteSection(task.id));
                        handler.postDelayed(() -> {
                            completedDirty = true;
                            requestSnapshot();
                        }, 300L);
                    })
                    .setNegativeButton("关闭", null)
                    .show();
            return;
        }
        String label = task.label == null || task.label.isEmpty() ? "自动" : task.label;
        new AdaptiveDialog.Builder(this)
                .setTitle(task.name)
                .setMessage("下载失败原因：" + reason + "\n音质：" + label
                        + "\n\n重试会重新按可用音质下载。")
                .setPositiveButton("重试下载", (dialog, which) -> {
                    dialog.dismiss();
                    boolean ok = KuwoDownloadManager.retryFailed(this, task.id);
                    if (!ok) MsgUtil.showMsg("任务记录已失效");
                    handler.postDelayed(this::requestSnapshot, 150L);
                })
                .setNeutralButton("移除记录", (dialog, which) -> {
                    dialog.dismiss();
                    KuwoDownloadManager.dismissFailed(this, task.id);
                    handler.postDelayed(this::requestSnapshot, 150L);
                })
                .setNegativeButton("关闭", null)
                .show();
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
                                    // 删除文件与索引落盘/fsync 放后台线程，避免卡主线程
                                    CenterThreadPool.run(() -> {
                                        boolean ok = KuwoDownloadManager.delete(getApplicationContext(), song.id);
                                        handler.post(() -> {
                                            if (isFinishing() || isDestroyed()) return;
                                            MsgUtil.showMsg(ok ? "已删除下载" : "删除失败");
                                            completedDirty = true;
                                            requestSnapshot();
                                        });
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

    /** 把缓存文件单独导出到公共 Music 目录（私有目录回落缓存用）。 */
    private void exportSong(KuwoDownloadManager.DownloadedSong song) {
        if (!FileUtil.checkStoragePermission()) {
            FileUtil.requestStoragePermission(this);
            MsgUtil.showMsg("请授予存储权限后再次导出");
            return;
        }
        MsgUtil.showMsg("正在导出…");
        // 整文件复制 + fsync 放后台线程，几十 MB FLAC 也不卡主线程
        CenterThreadPool.run(() -> {
            KuwoDownloadManager.ExportResult result =
                    KuwoDownloadManager.exportToPublicMusic(getApplicationContext(), song.id);
            handler.post(() -> {
                if (isFinishing() || isDestroyed()) return;
                MsgUtil.showMsg(result.message);
                completedDirty = true;
                requestSnapshot();
            });
        });
    }
}
