package com.RobinNotBad.BiliClient.activity.settings;

import android.app.Dialog;
import android.content.Context;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.activity.base.BaseActivity;
import com.RobinNotBad.BiliClient.util.AdaptiveDialog;
import com.RobinNotBad.BiliClient.util.AppStorageStats;
import com.RobinNotBad.BiliClient.util.CenterThreadPool;
import com.RobinNotBad.BiliClient.util.GlideImageCacheCleaner;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.card.MaterialCardView;

/** 存储空间统计与明确确认的 Glide 图片磁盘缓存清理。 */
public class StorageUsageActivity extends BaseActivity {
    private LinearLayout rows;
    private MaterialButton imageClear;
    private TextView imageStatus;
    private Dialog confirmation;
    private boolean cleanupRunning, scanRunning, scanAgain;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_storage_usage);
        setPageName("存储空间");

        rows = findViewById(R.id.storage_rows);
        imageClear = findViewById(R.id.storage_clear_image_cache);
        imageStatus = findViewById(R.id.storage_image_cleanup_status);
        imageClear.setOnClickListener(v -> confirmImageCleanup());
        if (rows == null) return;
        addRow(rows, "正在统计…", "");
        requestStorageScan();
    }

    private void confirmImageCleanup() {
        if (cleanupRunning || isFinishing() || isDestroyed()
                || (confirmation != null && confirmation.isShowing())) return;
        confirmation = new AdaptiveDialog.Builder(this)
                .setTitle("清理图片缓存")
                .setMessage("仅清理封面、头像等 Glide 图片磁盘缓存，浏览后可能重新生成。不会删除已下载图片或视频、音频缓存、安装包、账号和设置。")
                .fitWatchConfirmation()
                .setNegativeButton("取消", null)
                .setPositiveButton("清理", (dialog, which) -> {
                    if (dialog == confirmation && confirmation.isShowing()
                            && !isFinishing() && !isDestroyed()) startImageCleanup();
                })
                .show();
    }

    private void startImageCleanup() {
        if (cleanupRunning) return;
        cleanupRunning = true;
        imageClear.setEnabled(false);
        imageStatus.setVisibility(View.VISIBLE);
        imageStatus.setText("正在清理图片磁盘缓存…");
        Context app = getApplicationContext();
        java.lang.ref.WeakReference<StorageUsageActivity> owner = new java.lang.ref.WeakReference<>(this);
        CenterThreadPool.run(() -> {
            GlideImageCacheCleaner.Result result = GlideImageCacheCleaner.clear(app);
            new Handler(Looper.getMainLooper()).post(() -> {
                StorageUsageActivity page = owner.get();
                if (page != null) page.acceptImageCleanup(result);
            });
        });
    }

    private void acceptImageCleanup(GlideImageCacheCleaner.Result result) {
        if (!cleanupRunning || isFinishing() || isDestroyed()) return;
        cleanupRunning = false;
        imageClear.setEnabled(true);
        switch (result) {
            case EMPTY:
                imageStatus.setText("图片磁盘缓存已清理，检查时未发现剩余文件。");
                break;
            case REMAINING:
                imageStatus.setText("已执行清理，仍检测到图片缓存（也可能已重新生成）。");
                break;
            case UNVERIFIED:
                imageStatus.setText("清理请求已完成，但无法确认磁盘结果。");
                break;
            case REFUSED:
                imageStatus.setText("无法安全确认图片缓存目录，本次未清理。");
                break;
            case BUSY:
                imageStatus.setText("已有图片缓存清理正在进行，请稍后重试。");
                break;
            case FAILED:
            default:
                imageStatus.setText("图片缓存清理失败，请稍后重试。");
                break;
        }
        if (result != GlideImageCacheCleaner.Result.REFUSED && result != GlideImageCacheCleaner.Result.BUSY)
            requestStorageScan();
    }

    private void requestStorageScan() {
        if (rows == null || isFinishing() || isDestroyed()) return;
        if (scanRunning) {
            scanAgain = true;
            return;
        }
        scanRunning = true;
        Context app = getApplicationContext();
        java.lang.ref.WeakReference<StorageUsageActivity> owner = new java.lang.ref.WeakReference<>(this);
        CenterThreadPool.run(() -> {
            AppStorageStats collected = null;
            try {
                collected = AppStorageStats.collect(app);
            } catch (RuntimeException ignored) {
                // Do not treat an unreadable storage scan as zero occupancy.
            }
            AppStorageStats stats = collected;
            new Handler(Looper.getMainLooper()).post(() -> {
                StorageUsageActivity page = owner.get();
                if (page != null) page.acceptStorageScan(stats);
            });
        });
    }

    private void acceptStorageScan(AppStorageStats stats) {
        if (isFinishing() || isDestroyed()) return;
        scanRunning = false;
        if (scanAgain) {
            scanAgain = false;
            requestStorageScan();
            return;
        }
        rows.removeAllViews();
        if (stats == null) {
            addRow(rows, "暂无法统计", "");
            return;
        }
        addRow(rows, "视频缓存", AppStorageStats.formatBytes(stats.videoBytes));
        addRow(rows, "图片下载", AppStorageStats.formatBytes(stats.pictureBytes));
        addRow(rows, "应用缓存", AppStorageStats.formatBytes(stats.cacheBytes));
        addRow(rows, "安装包", AppStorageStats.formatBytes(stats.apkBytes));
        addRow(rows, "可用空间", AppStorageStats.formatBytes(stats.availableBytes));
        addRow(rows, "设备总空间", AppStorageStats.formatBytes(stats.totalBytes));
    }

    @Override
    protected void onDestroy() {
        if (confirmation != null && confirmation.isShowing()) confirmation.dismiss();
        confirmation = null;
        super.onDestroy();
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
