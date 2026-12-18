package com.RobinNotBad.BiliClient.activity.video.local;

import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.view.View;
import android.view.WindowManager;
import android.widget.RelativeLayout;
import android.widget.TextView;

import androidx.annotation.Nullable;

import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.activity.base.RefreshListActivity;
import com.RobinNotBad.BiliClient.adapter.video.DownloadAdapter;
import com.RobinNotBad.BiliClient.model.DownloadSection;
import com.RobinNotBad.BiliClient.service.DownloadService;
import com.RobinNotBad.BiliClient.util.AdaptiveDialog;
import com.RobinNotBad.BiliClient.util.CenterThreadPool;
import com.RobinNotBad.BiliClient.util.Logu;
import com.RobinNotBad.BiliClient.util.MsgUtil;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.List;
import java.util.HashSet;
import java.util.Set;

public class DownloadListActivity extends RefreshListActivity {

    public static volatile WeakReference<DownloadListActivity> weakRef;
    private DownloadAdapter adapter;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private boolean destroyed;
    private int refreshSequence;
    private ArrayList<DownloadSection> allSections = new ArrayList<>();
    private ArrayList<DownloadSection> sections = new ArrayList<>();
    private View searchButton;
    private String searchQuery = "";
    private final Set<Long> pendingDeletes = new HashSet<>();
    private float lastPercent = -1;
    private String lastState = null;
    private long lastDownloadingId = -1;
    //批量删除
    private TextView btnBatch;
    private boolean managing;

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        fitRoundEmptyTip();
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        allowRoundEdgeScroll(recyclerView);
        setPageName("下载列表");
        if (savedInstanceState != null)
            searchQuery = savedInstanceState.getString(LocalListSearch.STATE_QUERY, "");
        setRefreshing(false);
        weakRef = new WeakReference<>(this);

        findViewById(R.id.download_actions).setVisibility(View.VISIBLE);
        btnBatch = findViewById(R.id.btn_batch);
        btnBatch.setOnClickListener(v -> toggleManage());
        searchButton = findViewById(R.id.download_search);
        searchButton.setVisibility(View.VISIBLE);
        searchButton.setOnClickListener(v -> showSearch());
        updateSearchButton();
        if (!getScreenProfile().specialPagesRound) {
            TextView title = findViewById(R.id.pageName);
            title.addOnLayoutChangeListener((v, left, top, right, bottom, ol, ot, or, ob) -> {
                int needed = title.getCompoundPaddingLeft() + title.getCompoundPaddingRight()
                        + (int) Math.ceil(title.getPaint().measureText(title.getText().toString()));
                if (right - left < needed) stackDownloadActions(title);
            });
        }

        refreshList();
        mainHandler.postDelayed(updateProgress, 300);
    }

    @Override
    protected void onSaveInstanceState(Bundle outState) {
        outState.putString(LocalListSearch.STATE_QUERY, searchQuery);
        super.onSaveInstanceState(outState);
    }

    // 标题、时钟或批量数量变宽时，将按钮移到下一行。先解除标题对按钮的依赖。
    private void stackDownloadActions(TextView title) {
        View actions = findViewById(R.id.download_actions);
        RelativeLayout.LayoutParams row = (RelativeLayout.LayoutParams) actions.getLayoutParams();
        if (row.getRules()[RelativeLayout.BELOW] == R.id.pageName) return;
        RelativeLayout.LayoutParams label = (RelativeLayout.LayoutParams) title.getLayoutParams();
        label.addRule(RelativeLayout.START_OF, R.id.timeText);
        label.addRule(RelativeLayout.LEFT_OF, R.id.timeText);
        title.setLayoutParams(label);
        row = new RelativeLayout.LayoutParams(row.width, row.height);
        row.addRule(RelativeLayout.BELOW, R.id.pageName);
        row.addRule(RelativeLayout.CENTER_HORIZONTAL);
        row.bottomMargin = getResources().getDimensionPixelSize(R.dimen.list_margin_vertical);
        actions.setLayoutParams(row);
    }

    private void showSearch() {
        if (managing) return;
        LocalListSearch.show(this, R.string.local_list_search_downloads, searchQuery, query -> {
            if (managing) return;
            searchQuery = query;
            updateSearchButton();
            showFilteredSections();
            recyclerView.scrollToPosition(0);
        });
    }

    private void updateSearchButton() {
        searchButton.setEnabled(!managing);
        searchButton.setSelected(!searchQuery.isEmpty());
        searchButton.setAlpha(managing ? 0.35f : 1f);
        searchButton.setContentDescription(searchQuery.isEmpty()
                ? getString(R.string.local_list_search)
                : getString(R.string.local_list_search_active, searchQuery));
    }

    private final Runnable updateProgress = new Runnable() {
        @Override
        public void run() {
            if (destroyed || isFinishing()) return;
            DownloadSection active = DownloadService.section;
            float percent = DownloadService.percent;
            String state = DownloadService.state;
            long id = active == null ? -1 : active.id;
            if (id != lastDownloadingId || percent != lastPercent
                    || !TextUtils.equals(state, lastState)) {
                if (id != lastDownloadingId) notifyProgressRow(lastDownloadingId);
                notifyProgressRow(id);
                lastDownloadingId = id;
                lastPercent = percent;
                lastState = state;
            }
            mainHandler.postDelayed(this, 500);
        }
    };

    private void notifyProgressRow(long id) {
        if (adapter == null || id < 0) return;
        for (int i = 0; i < sections.size(); i++) {
            if (sections.get(i).id == id) {
                adapter.notifyItemChanged(i);
                return;
            }
        }
    }

    //确认框点「删除」后的实际删除动作：原长按直删逻辑原样迁移（后台线程执行）
    private void deleteSection(final DownloadSection delete) {
        try {
            if (DownloadService.needsServiceStop(delete.id)) {
                stopService(new Intent(DownloadListActivity.this, DownloadService.class));
                try {
                    Thread.sleep(500);
                } catch (InterruptedException ignored) {
                }
            }

            // Removing a queue row must never recursively remove published media.
            DownloadService.deleteSection(delete.id);

            MsgUtil.showMsg("删除成功");
        } catch (Exception e) {
            MsgUtil.err(e);
        } finally {
            runOnUiThread(() -> {
                pendingDeletes.remove(delete.id);
                refreshList();
            });
        }
    }

    private void confirmDelete(DownloadSection item) {
        new AdaptiveDialog.Builder(this)
                .setTitle("删除下载")
                .setMessage("将移除「" + item.title + "」的下载任务及未完成的暂存，已完成缓存不受影响。")
                .setPositiveButton("删除", (dialog, which) -> {
                    if (!pendingDeletes.add(item.id)) return;
                    // 文件操作期间先隐藏该行，刷新也不会在后台删除完成前把它加回来。
                    showFilteredSections();
                    CenterThreadPool.run(() -> deleteSection(item));
                })
                .setNegativeButton("取消", null)
                .show();
    }

    //------------------------------------------------------------ 批量删除

    /**
     * 「批量」按钮的三态：
     * 未进入 → 进入批量模式；已进入且没选 → 退出；已进入且有选中 → 二次确认后批量删除。
     * 只用一个顶栏按钮，避免在小屏/手表上再挤一个「删除」入口。
     */
    private void toggleManage() {
        if (adapter == null) {
            MsgUtil.showMsg("列表还没加载好");
            return;
        }
        if (!managing) {
            if (sections.isEmpty()) {
                MsgUtil.showMsg("没有可删除的下载");
                return;
            }
            managing = true;
            updateSearchButton();
            adapter.setSelectionMode(true);
            updateBatchButton(0);
            MsgUtil.showMsg("点选要删除的下载，选完点「删除」");
            return;
        }
        final int count = adapter.getSelectedCount();
        if (count == 0) {
            exitManage();
            return;
        }
        new AdaptiveDialog.Builder(this)
                .setTitle("批量删除")
                .setMessage("将移除选中的 " + count + " 个下载任务及未完成的暂存，已完成缓存不受影响。")
                .setPositiveButton("删除", (dialog, which) -> {
                    //先取选中快照再退出管理模式（退出会清空选中集合）
                    Set<Long> ids = new HashSet<>(adapter.getSelectedIds());
                    List<DownloadSection> targets = new ArrayList<>();
                    for (DownloadSection item : sections) {
                        if (ids.contains(item.id) && pendingDeletes.add(item.id)) targets.add(item);
                    }
                    exitManage();
                    if (!targets.isEmpty()) {
                        showFilteredSections();
                        CenterThreadPool.run(() -> deleteSections(targets));
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void exitManage() {
        managing = false;
        updateSearchButton();
        if (adapter != null) adapter.setSelectionMode(false);
        updateBatchButton(0);
    }

    private void updateBatchButton(int count) {
        if (btnBatch == null) return;
        if (!managing) btnBatch.setText("批量");
        else if (count == 0) btnBatch.setText("取消");
        else btnBatch.setText("删除(" + count + ")");
    }

    /**
     * 批量删除：取消选中的任务，移除队列记录及任务自己的未完成暂存，
     * 只把「每删一条就刷一次列表」提到最后统一做一次。单条的 {@link #deleteSection} 不变，
     * 长按删除仍走原链路。
     */
    private void deleteSections(List<DownloadSection> targets) {
        try {
            //有正在下载的项：先停服务再删，避免删到一半后台还在往里写文件
            boolean hasDownloading = false;
            for (DownloadSection s : targets) {
                if (DownloadService.needsServiceStop(s.id)) {
                    hasDownloading = true;
                    break;
                }
            }
            if (hasDownloading) {
                stopService(new Intent(DownloadListActivity.this, DownloadService.class));
                try {
                    Thread.sleep(500);
                } catch (InterruptedException ignored) {
                }
            }

            int ok = 0;
            for (DownloadSection s : targets) {
                try {
                    DownloadService.deleteSection(s.id);
                    ok++;
                } catch (Exception e) {
                    Logu.e("download", "批量删除失败：" + s.id + " " + e);
                }
            }

            MsgUtil.showMsg("已删除 " + ok + " 项");
        } catch (Exception e) {
            MsgUtil.err(e);
        } finally {
            runOnUiThread(() -> {
                for (DownloadSection item : targets) pendingDeletes.remove(item.id);
                refreshList();
            });
        }
    }

    public void refreshList() {
        runOnUiThread(() -> {
            if (destroyed || isFinishing()) return;
            int sequence = ++refreshSequence;
            CenterThreadPool.run(() -> {
                ArrayList<DownloadSection> rows = DownloadService.getAll();
                runOnUiThread(() -> {
                    if (destroyed || isFinishing() || sequence != refreshSequence) return;
                    allSections = rows == null ? new ArrayList<>() : rows;
                    showFilteredSections();
                });
            });
        });
    }

    private void showFilteredSections() {
        ArrayList<DownloadSection> rows = LocalListSearch.downloadResults(allSections, searchQuery);
        for (int i = rows.size() - 1; i >= 0; i--) {
            if (pendingDeletes.contains(rows.get(i).id)) rows.remove(i);
        }
        sections = rows;
        if (adapter == null) {
            adapter = new DownloadAdapter(this, rows);
            adapter.setOnSelectionChangedListener(this::updateBatchButton);
            adapter.setOnClickListener(position -> {
                DownloadSection item = sections.get(position);
                CenterThreadPool.run(() -> {
                    DownloadService.retry(item.id);
                    refreshList();
                });
            });
            adapter.setOnLongClickListener(position -> confirmDelete(sections.get(position)));
            setAdapter(adapter);
        } else {
            adapter.setDownloadList(rows);
        }
        if (rows.isEmpty()) {
            showEmptyView(searchQuery.isEmpty() ? "下载列表为空"
                    : getString(R.string.local_list_search_no_results));
        } else {
            hideEmptyView();
        }
    }

    @Override
    protected void onDestroy() {
        destroyed = true;
        mainHandler.removeCallbacks(updateProgress);
        getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        if (weakRef != null && weakRef.get() == this) weakRef = null;
        super.onDestroy();
    }
}
