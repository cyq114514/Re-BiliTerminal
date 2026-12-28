package com.RobinNotBad.BiliClient.activity.settings;

import android.os.Bundle;
import android.view.Gravity;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.activity.base.BaseActivity;
import com.RobinNotBad.BiliClient.util.AppStorageStats;
import com.RobinNotBad.BiliClient.util.CenterThreadPool;
import com.google.android.material.card.MaterialCardView;

/**
 * 存储空间（只读统计）。
 *
 * <p>老设备上「装不下新缓存」是最常见的反馈，此前用户只能靠系统设置里的总占用猜是本应用
 * 的视频、图片还是安装包占的。本页只统计、不删除：清理仍然走缓存页逐条删除，
 * 删除是破坏性操作，不在这里顺手做。
 */
public class StorageUsageActivity extends BaseActivity {

    private static final StorageScanQueue SCANS = new StorageScanQueue(CenterThreadPool::run);
    private LinearLayout rows;
    private java.util.concurrent.atomic.AtomicBoolean activeScan;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_storage_usage);
        setPageName("存储空间");
        rows = findViewById(R.id.storage_rows);
    }

    @Override
    protected void onStart() {
        super.onStart();
        if (rows == null) return;
        cancelScan();
        rows.removeAllViews();
        addRow(rows, "正在统计…", "");
        activeScan = new java.util.concurrent.atomic.AtomicBoolean();
        scheduleScan(getApplicationContext(), new java.lang.ref.WeakReference<>(this), activeScan);
    }

    @Override
    protected void onStop() {
        cancelScan();
        super.onStop();
    }

    private void cancelScan() {
        if (activeScan != null) activeScan.set(true);
        activeScan = null;
    }

    private static void scheduleScan(android.content.Context app,
                                     java.lang.ref.WeakReference<StorageUsageActivity> owner,
                                     java.util.concurrent.atomic.AtomicBoolean cancel) {
        SCANS.submit(() -> {
            if (cancel.get()) return;
            AppStorageStats stats;
            try {
                stats = AppStorageStats.collect(app, cancel::get);
            } catch (RuntimeException failure) {
                stats = AppStorageStats.collect(null);
            }
            if (cancel.get() || stats.cancelled) return;
            final AppStorageStats result = stats;
            new android.os.Handler(android.os.Looper.getMainLooper()).post(() -> {
                StorageUsageActivity page = owner.get();
                if (page != null) page.acceptScan(cancel, result);
            });
        });
    }

    void acceptScan(java.util.concurrent.atomic.AtomicBoolean owner, AppStorageStats stats) {
        if (activeScan != owner || owner.get() || isFinishing() || isDestroyed()) return;
        renderStats(stats);
    }

    void renderStats(AppStorageStats stats) {
        if (rows == null || stats == null || stats.cancelled) return;
        rows.removeAllViews();
        if (stats.partial) addRow(rows, "统计状态", "部分结果");
        addRow(rows, "视频缓存", display(stats.videoBytes, stats.videoCoverage));
        addRow(rows, "图片下载", display(stats.pictureBytes, stats.pictureCoverage));
        addRow(rows, "应用缓存", display(stats.cacheBytes, stats.cacheCoverage));
        addRow(rows, "其中：图片缓存", display(stats.imageBytes, stats.imageCoverage));
        addRow(rows, "其中：音频缓存", display(stats.audioBytes, stats.audioCoverage));
        addRow(rows, "其中：其他缓存", display(stats.otherBytes, stats.otherCoverage));
        addRow(rows, "安装包", display(stats.apkBytes, stats.apkCoverage));
        addRow(rows, "可用空间", stats.spaceAvailable ? AppStorageStats.formatBytes(stats.availableBytes) : "未取得");
        addRow(rows, "设备总空间", stats.spaceAvailable ? AppStorageStats.formatBytes(stats.totalBytes) : "未取得");
    }

    private static String display(long bytes, AppStorageStats.Coverage coverage) {
        if (coverage == AppStorageStats.Coverage.UNAVAILABLE) return "未取得";
        return (coverage == AppStorageStats.Coverage.PARTIAL ? "已计 " : "") + AppStorageStats.formatBytes(bytes);
    }

    /** 一行一张卡：左侧名称，右侧数值（数值用等宽感更强的默认字体，右对齐） */
    private void addRow(LinearLayout parent, String name, String value) {
        float density = getResources().getDisplayMetrics().density;
        MaterialCardView card = new MaterialCardView(this);
        LinearLayout.LayoutParams cardParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        cardParams.bottomMargin = (int) (6 * density + 0.5f);
        card.setLayoutParams(cardParams);

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        int padH = (int) (10 * density + 0.5f);
        int padV = (int) (10 * density + 0.5f);
        row.setPadding(padH, padV, padH, padV);

        TextView nameView = new TextView(this);
        nameView.setText(name);
        nameView.setTextSize(13);
        LinearLayout.LayoutParams nameParams = new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        nameView.setLayoutParams(nameParams);

        TextView valueView = new TextView(this);
        valueView.setText(value);
        valueView.setTextSize(13);
        valueView.setAlpha(0.7f);

        row.addView(nameView);
        row.addView(valueView);
        card.addView(row);
        parent.addView(card);
    }
}
