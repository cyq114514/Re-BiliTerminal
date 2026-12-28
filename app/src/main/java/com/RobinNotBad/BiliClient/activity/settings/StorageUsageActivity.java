package com.RobinNotBad.BiliClient.activity.settings;

import android.content.Context;
import android.os.Bundle;
import android.view.Gravity;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.activity.base.BaseActivity;
import com.RobinNotBad.BiliClient.util.AdaptiveDialog;
import com.RobinNotBad.BiliClient.util.AppStorageStats;
import com.RobinNotBad.BiliClient.util.CacheCleaner;
import com.RobinNotBad.BiliClient.util.CenterThreadPool;
import com.RobinNotBad.BiliClient.util.MsgUtil;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.card.MaterialCardView;

/**
 * 存储空间：分类统计 + 清理应用缓存。
 *
 * <p>反馈：用了三天「应用缓存」就到 100MB。此前本页只统计、没有任何清理入口，
 * 且「应用缓存」是一个笼统合计数，用户看不出是谁占的。现在把图片缓存（Glide）、
 * 音频缓存（听歌快速加载）单独列出，其余归为「其他缓存」；底部提供清理按钮，
 * 只清可再生的缓存与临时文件，不动账号、设置、消息和用户下载到公共目录的文件。
 */
public class StorageUsageActivity extends BaseActivity {

    private LinearLayout rows;
    private MaterialButton clearButton;
    private boolean clearing;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_storage_usage);
        setPageName("存储空间");

        rows = findViewById(R.id.storage_rows);
        clearButton = findViewById(R.id.clear_cache_button);
        if (clearButton != null) {
            clearButton.setOnClickListener(v -> confirmClear());
        }
        refreshStats();
    }

    /** 重新统计并刷新页面（后台线程统计，完成后回主线程渲染）。 */
    private void refreshStats() {
        if (rows == null) return;
        final Context app = getApplicationContext();
        CenterThreadPool.run(() -> {
            AppStorageStats stats = AppStorageStats.collect(app);
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                renderStats(stats);
            });
        });
    }

    /** 渲染分类统计（包内可见便于单测直接校验各行文案，不依赖后台线程时序）。 */
    void renderStats(AppStorageStats stats) {
        if (rows == null || stats == null) return;
        long otherCache = Math.max(0, stats.cacheBytes - stats.imageBytes - stats.audioBytes);
        rows.removeAllViews();
        addRow(rows, "应用缓存合计", AppStorageStats.formatBytes(stats.cacheBytes));
        addRow(rows, "其中：图片缓存", AppStorageStats.formatBytes(stats.imageBytes));
        addRow(rows, "其中：音频缓存", AppStorageStats.formatBytes(stats.audioBytes));
        addRow(rows, "其中：其他缓存", AppStorageStats.formatBytes(otherCache));
        addRow(rows, "安装包", AppStorageStats.formatBytes(stats.apkBytes));
        addRow(rows, "视频缓存", AppStorageStats.formatBytes(stats.videoBytes));
        addRow(rows, "图片下载", AppStorageStats.formatBytes(stats.pictureBytes));
        addRow(rows, "可用空间", AppStorageStats.formatBytes(stats.availableBytes));
        addRow(rows, "设备总空间", AppStorageStats.formatBytes(stats.totalBytes));
    }

    private void confirmClear() {
        if (clearing) return;
        new AdaptiveDialog.Builder(this)
                .setTitle("清理应用缓存")
                .setMessage("将清理图片缓存、音频缓存（保留正在播放的那一首）、过期的歌词/弹幕/临时文件"
                        + "与已下载的更新安装包；不会删除登录信息、消息、设置和已下载的视频/图片。")
                .setPositiveButton("清理", (dialog, which) -> clearCache())
                .setNegativeButton("取消", null)
                .show();
    }

    private void clearCache() {
        if (clearing) return;
        clearing = true;
        if (clearButton != null) clearButton.setEnabled(false);
        final Context app = getApplicationContext();
        CenterThreadPool.run(() -> {
            long freed = CacheCleaner.clearAll(app);
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                clearing = false;
                if (clearButton != null) clearButton.setEnabled(true);
                MsgUtil.showMsg(freed > 0
                        ? "已清理 " + AppStorageStats.formatBytes(freed)
                        : "没有可清理的缓存");
                refreshStats();
            });
        });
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
