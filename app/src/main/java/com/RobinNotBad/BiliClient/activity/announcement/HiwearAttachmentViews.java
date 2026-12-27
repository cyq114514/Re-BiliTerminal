package com.RobinNotBad.BiliClient.activity.announcement;

import android.app.Activity;
import android.view.Gravity;
import android.view.View;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;

import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.model.HiwearAnnouncement;
import com.RobinNotBad.BiliClient.util.FileUtil;
import com.RobinNotBad.BiliClient.util.GlideUtil;
import com.RobinNotBad.BiliClient.util.HiwearAttachmentDownloader;
import com.RobinNotBad.BiliClient.util.MsgUtil;
import com.google.android.material.button.MaterialButton;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * 在公告详情页 / 弹窗里渲染附件列表：每个附件一行下载按钮，下载时显示进度条、
 * 百分比、速度与已下载量，按钮变成「取消下载」，再点一下即中断下载并丢弃临时文件。
 * 文件保存到「下载/Re-BiliTerminal/公告附件/」，完成后提示保存位置。
 */
public final class HiwearAttachmentViews {
    private HiwearAttachmentViews() {
    }

    public static void bind(final Activity activity, final LinearLayout container,
                            final List<HiwearAnnouncement.Attachment> attachments) {
        if (container == null) return;
        container.removeAllViews();
        if (activity == null || attachments == null || attachments.isEmpty()) {
            container.setVisibility(View.GONE);
            return;
        }
        append(activity, container, attachments);
    }

    /** 在现有内容后面追加附件区（不清空容器，供公告的点赞/查看原文按钮共用同一个容器）。 */
    public static void append(final Activity activity, final LinearLayout container,
                              final List<HiwearAnnouncement.Attachment> attachments) {
        if (activity == null || container == null) return;
        if (attachments == null || attachments.isEmpty()) {
            if (container.getChildCount() == 0) container.setVisibility(View.GONE);
            return;
        }
        container.setVisibility(View.VISIBLE);

        TextView header = new TextView(activity);
        header.setText("附件（点击下载到设备）");
        header.setTextSize(12f);
        header.setPadding(0, 4, 0, 2);
        container.addView(header);

        final List<AttachmentSlot> slots = new ArrayList<>();
        //容器销毁（弹窗关闭 / 页面退出）时取消还在跑的下载，别让后台空跑占带宽。
        //重新 bind 时先摘掉上一次挂的监听，避免同一容器上叠加多个监听持有旧 slot 列表。
        Object previous = container.getTag();
        if (previous instanceof AttachmentCleaner) {
            container.removeOnAttachStateChangeListener((AttachmentCleaner) previous);
        }
        AttachmentCleaner cleaner = new AttachmentCleaner(slots);
        container.setTag(cleaner);
        container.addOnAttachStateChangeListener(cleaner);

        for (final HiwearAnnouncement.Attachment attachment : attachments) {
            if (attachment == null) continue;
            AttachmentSlot slot = new AttachmentSlot(activity, attachment, dp(activity, 4));
            container.addView(slot.row);
            slots.add(slot);
        }
    }

    /** 容器从窗口摘下时统一取消下载；由 {@link #append} 绑定并在重新绑定时替换。 */
    private static final class AttachmentCleaner implements View.OnAttachStateChangeListener {
        private final List<AttachmentSlot> slots;

        AttachmentCleaner(List<AttachmentSlot> slots) {
            this.slots = slots;
        }

        @Override
        public void onViewAttachedToWindow(View v) {
        }

        @Override
        public void onViewDetachedFromWindow(View v) {
            for (AttachmentSlot slot : slots) slot.cancelIfRunning();
            slots.clear();
        }
    }

    /** 图片附件的预览地址：只接受可解析的 https 地址，缺缩略图时退回原图地址。 */
    static String previewUrl(HiwearAnnouncement.Attachment attachment) {
        if (attachment == null || !attachment.isImage) return null;
        for (String candidate : new String[]{attachment.thumbnailUrl, attachment.downloadUrl()}) {
            if (candidate == null || candidate.trim().isEmpty()) continue;
            String url = candidate.trim();
            okhttp3.HttpUrl parsed = okhttp3.HttpUrl.parse(url);
            if (parsed != null && parsed.isHttps()) return url;
        }
        return null;
    }

    private static String buildLabel(HiwearAnnouncement.Attachment attachment) {
        String size = attachment.displaySize();
        String prefix = attachment.isLink ? "下载链接  " : "下载附件  ";
        return prefix + attachment.displayName() + (size.isEmpty() ? "" : "（" + size + "）");
    }

    /** 字节数展示：1.2 KB / 3.4 MB。 */
    static String formatBytes(long bytes) {
        if (bytes < 0) return "--";
        if (bytes < 1024) return bytes + " B";
        double kb = bytes / 1024.0;
        if (kb < 1024) return String.format(Locale.ROOT, "%.1f KB", kb);
        return String.format(Locale.ROOT, "%.1f MB", kb / 1024.0);
    }

    /** 下载百分比；总大小未知（<=0）返回 -1，界面改用不确定进度条。 */
    static int progressPercent(long downloaded, long total) {
        if (total <= 0) return -1;
        long percent = downloaded * 100 / total;
        if (percent < 0) return 0;
        return (int) Math.min(100, percent);
    }

    /** 进度下方的小字：速度 + 已下载/总量。 */
    static String formatProgressText(long downloaded, long total, String speedText) {
        String speed = (speedText == null || speedText.isEmpty()) ? "--" : speedText;
        if (total > 0) {
            return speed + " · " + formatBytes(downloaded) + "/" + formatBytes(total);
        }
        return speed + " · 已下载 " + formatBytes(downloaded);
    }

    /** 单个附件行：按钮 + 进度条 + 状态文字，负责自身下载状态流转与取消。 */
    private static final class AttachmentSlot {
        final Activity activity;
        final HiwearAnnouncement.Attachment attachment;
        final MaterialButton button;
        final ProgressBar progress;
        final TextView status;
        final String label;
        final LinearLayout row;
        private HiwearAttachmentDownloader.Task task;
        private boolean downloading;

        AttachmentSlot(Activity activity, HiwearAnnouncement.Attachment attachment, int rowMargin) {
            this.activity = activity;
            this.attachment = attachment;
            this.label = buildLabel(attachment);

            row = new LinearLayout(activity);
            row.setOrientation(LinearLayout.VERTICAL);
            LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            rlp.topMargin = rowMargin;
            row.setLayoutParams(rlp);

            button = new MaterialButton(activity);
            button.setAllCaps(false);
            button.setTextSize(12f);
            button.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
            button.setInsetTop(0);
            button.setInsetBottom(0);
            button.setMinHeight(dp(activity, 36));
            button.setText(label);
            button.setOnClickListener(v -> {
                if (downloading) cancel();
                else start();
            });
            String preview = previewUrl(attachment);
            if (preview != null) {
                // 图片附件先展示缩略预览图，点击预览与点击下载按钮等价。
                ImageView image = new ImageView(activity);
                image.setScaleType(ImageView.ScaleType.CENTER_CROP);
                LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT, dp(activity, 110));
                ilp.bottomMargin = dp(activity, 3);
                image.setLayoutParams(ilp);
                GlideUtil.requestRaw(image, preview, R.mipmap.placeholder);
                image.setOnClickListener(v -> button.performClick());
                row.addView(image);
            }
            row.addView(button);

            progress = new ProgressBar(activity, null, android.R.attr.progressBarStyleHorizontal);
            progress.setMax(100);
            progress.setVisibility(View.GONE);
            LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, dp(activity, 4));
            plp.topMargin = dp(activity, 2);
            progress.setLayoutParams(plp);
            row.addView(progress);

            status = new TextView(activity);
            status.setTextSize(11f);
            status.setVisibility(View.GONE);
            row.addView(status);
        }

        void start() {
            if (!HiwearAttachmentDownloader.hasStoragePermission()) {
                FileUtil.requestStoragePermission(activity);
                MsgUtil.showMsg("请先授予存储权限，然后再次点击下载");
                return;
            }
            downloading = true;
            button.setText("正在连接…");
            progress.setVisibility(View.VISIBLE);
            progress.setIndeterminate(true);
            status.setVisibility(View.VISIBLE);
            status.setText("准备下载…");
            HiwearAttachmentDownloader.Task started = HiwearAttachmentDownloader.download(activity, attachment,
                    new HiwearAttachmentDownloader.Callback() {
                        @Override
                        public void onProgress(long downloaded, long total, String speedText) {
                            if (!downloading) return;
                            int percent = progressPercent(downloaded, total);
                            if (percent < 0) {
                                progress.setIndeterminate(true);
                                button.setText("取消下载…");
                            } else {
                                progress.setIndeterminate(false);
                                progress.setProgress(percent);
                                button.setText("取消下载 " + percent + "%");
                            }
                            status.setText(formatProgressText(downloaded, total, speedText));
                        }

                        @Override
                        public void onSuccess(java.io.File file) {
                            reset();
                            MsgUtil.showMsgLong("已保存到 " + HiwearAttachmentDownloader.describeSavedPath(file));
                        }

                        @Override
                        public void onFailure(String message) {
                            reset();
                            MsgUtil.showMsgLong(message);
                        }

                        @Override
                        public void onCancelled() {
                            reset();
                            MsgUtil.showMsg("已取消下载");
                        }
                    });
            //地址缺失等错误会在 download() 内同步回调，此时 downloading 已被 reset() 清掉，
            //不能再把已结束的任务挂上去，否则按钮会被当成「下载中」只能取消
            if (downloading) task = started;
        }

        void cancel() {
            if (!downloading) return;
            HiwearAttachmentDownloader.Task running = task;
            //任务还没挂上（正在同步回调/刚发起）时也要中断，所以先置取消标记
            if (running != null) running.cancel();
            task = null;
            downloading = false;
            button.setText("正在取消…");
            button.setEnabled(false);
            progress.setVisibility(View.GONE);
            status.setVisibility(View.GONE);
        }

        void cancelIfRunning() {
            if (!downloading) return;
            downloading = false;
            HiwearAttachmentDownloader.Task running = task;
            if (running != null) running.cancel();
            task = null;
        }

        private void reset() {
            downloading = false;
            task = null;
            button.setEnabled(true);
            button.setText(label);
            progress.setVisibility(View.GONE);
            status.setVisibility(View.GONE);
        }
    }

    private static int dp(Activity activity, int value) {
        return Math.round(value * activity.getResources().getDisplayMetrics().density);
    }
}
