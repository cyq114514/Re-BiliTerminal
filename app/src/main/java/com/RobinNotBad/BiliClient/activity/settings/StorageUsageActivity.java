package com.RobinNotBad.BiliClient.activity.settings;

import android.app.Dialog;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.Message;
import android.view.Gravity;
import android.view.View;
import android.view.Window;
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

/** 有界只读存储统计，与需要明确确认的 Glide 图片磁盘缓存操作。 */
public class StorageUsageActivity extends BaseActivity {

    private static final StorageScanQueue SCANS = new StorageScanQueue(CenterThreadPool::run);
    private LinearLayout rows;
    private java.util.concurrent.atomic.AtomicBoolean activeScan;
    private MaterialButton imageClear;
    private TextView imageStatus;
    private Dialog confirmation;
    private CleanupReceipt cleanup;
    private boolean visible;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_storage_usage);
        setPageName("存储空间");
        rows = findViewById(R.id.storage_rows);
        imageClear = findViewById(R.id.storage_clear_image_cache);
        imageStatus = findViewById(R.id.storage_image_cleanup_status);
        imageClear.setOnClickListener(v -> confirmImageCleanup());
    }

    @Override
    protected void onStart() {
        super.onStart();
        visible = true;
        // Resume one existing owner scan. A confirmed cleanup may have finished
        // while this page was covered; don't start a second scan for that receipt.
        if (cleanup != null && cleanup.result != null) acceptImageCleanup(cleanup, false);
        restartScan();
    }

    private void restartScan() {
        if (!visible || rows == null || isFinishing() || isDestroyed()) return;
        cancelScan();
        rows.removeAllViews();
        addRow(rows, "正在统计…", "");
        activeScan = new java.util.concurrent.atomic.AtomicBoolean();
        scheduleScan(getApplicationContext(), new java.lang.ref.WeakReference<>(this), activeScan);
    }

    @Override
    protected void onStop() {
        visible = false;
        dismissPendingConfirmation();
        cancelScan();
        super.onStop();
    }

    @Override protected void onDestroy() {
        visible = false;
        dismissPendingConfirmation();
        cleanup = null; // The confirmed worker keeps only app context and a weak receipt.
        super.onDestroy();
    }

    private void dismissPendingConfirmation() {
        Dialog dialog = confirmation;
        confirmation = null;
        if (dialog != null && dialog.isShowing()) dialog.dismiss();
    }

    private void confirmImageCleanup() {
        if (!visible || !hasWindowFocus() || cleanup != null || isFinishing() || isDestroyed()
                || (confirmation != null && confirmation.isShowing())) return;
        confirmation = new AdaptiveDialog.Builder(this)
                .setTitle("清理图片缓存")
                .setMessage("仅清理封面、头像等 Glide 图片磁盘缓存，浏览后可能重新生成。不会删除已下载图片或视频、音频缓存、安装包、账号和设置。")
                .fitWatchConfirmation()
                .setNegativeButton("取消", null)
                .setOnDismissListener(dialog -> {
                    if (dialog == confirmation) confirmation = null;
                })
                .setPositiveButton("清理", (dialog, which) -> {
                    if (dialog == confirmation && visible && !isFinishing() && !isDestroyed()
                            && focusedConfirmation(confirmation)) startImageCleanup();
                })
                .show();
    }

    private static boolean focusedConfirmation(Dialog dialog) {
        Window window = dialog == null ? null : dialog.getWindow();
        return dialog != null && dialog.isShowing() && window != null
                && window.getDecorView() != null && window.getDecorView().isAttachedToWindow()
                && window.getDecorView().isShown() && window.getDecorView().hasWindowFocus();
    }

    private void startImageCleanup() {
        if (cleanup != null || !visible) return;
        try {
            CleanupReceipt receipt = new CleanupReceipt(this);
            cleanup = receipt;
            imageClear.setEnabled(false);
            imageStatus.setVisibility(View.VISIBLE);
            imageStatus.setText("正在清理图片磁盘缓存…");
            GlideImageCacheCleaner.submit(getApplicationContext(), receipt);
        } catch (RuntimeException | OutOfMemoryError failure) {
            // Includes any failure before the worker/receiver was created.
            if (cleanup != null) cleanup.done(GlideImageCacheCleaner.Result.FAILED);
            else showImageCleanupResult(GlideImageCacheCleaner.Result.FAILED);
        }
    }

    private static final class CleanupReceipt implements Runnable, GlideImageCacheCleaner.Completion {
        final java.lang.ref.WeakReference<StorageUsageActivity> owner;
        final Handler main;
        final Message callback;
        volatile GlideImageCacheCleaner.Result result;

        CleanupReceipt(StorageUsageActivity page) {
            owner = new java.lang.ref.WeakReference<>(page);
            main = new Handler(Looper.getMainLooper());
            // Preallocate delivery before the owner enters the low-memory operation.
            callback = Message.obtain(main, this);
        }

        @Override public synchronized void done(GlideImageCacheCleaner.Result result) {
            if (this.result != null) return;
            this.result = result;
            try {
                main.sendMessage(callback);
            } catch (RuntimeException | OutOfMemoryError deliveryFailed) {
                // Keep the terminal result; the same page consumes it on next onStart.
            }
        }

        @Override public void run() {
            StorageUsageActivity page = owner.get();
            if (page != null) page.acceptImageCleanup(this, true);
        }
    }

    private void acceptImageCleanup(CleanupReceipt receipt, boolean refresh) {
        if (cleanup != receipt || receipt.result == null || !visible || isFinishing() || isDestroyed()) return;
        cleanup = null;
        showImageCleanupResult(receipt.result);
        if (refresh && receipt.result != GlideImageCacheCleaner.Result.REFUSED
                && receipt.result != GlideImageCacheCleaner.Result.BUSY)
            restartScan();
    }

    private void showImageCleanupResult(GlideImageCacheCleaner.Result result) {
        imageClear.setEnabled(true);
        imageStatus.setVisibility(View.VISIBLE);
        switch (result) {
            case EMPTY:
                imageStatus.setText("清理完成，检查时图片磁盘缓存为空。");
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
