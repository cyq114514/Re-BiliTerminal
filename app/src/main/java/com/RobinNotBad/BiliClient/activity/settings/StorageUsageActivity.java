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

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_storage_usage);
        setPageName("存储空间");

        LinearLayout rows = findViewById(R.id.storage_rows);
        if (rows == null) return;
        addRow(rows, "正在统计…", "");

        CenterThreadPool.run(() -> {
            AppStorageStats stats = AppStorageStats.collect(this);
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                rows.removeAllViews();
                addRow(rows, "视频缓存", AppStorageStats.formatBytes(stats.videoBytes));
                addRow(rows, "图片下载", AppStorageStats.formatBytes(stats.pictureBytes));
                addRow(rows, "应用缓存", AppStorageStats.formatBytes(stats.cacheBytes));
                addRow(rows, "安装包", AppStorageStats.formatBytes(stats.apkBytes));
                addRow(rows, "可用空间", AppStorageStats.formatBytes(stats.availableBytes));
                addRow(rows, "设备总空间", AppStorageStats.formatBytes(stats.totalBytes));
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
