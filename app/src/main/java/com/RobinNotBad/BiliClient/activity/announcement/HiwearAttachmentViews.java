package com.RobinNotBad.BiliClient.activity.announcement;

import android.app.Activity;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.RobinNotBad.BiliClient.model.HiwearAnnouncement;
import com.RobinNotBad.BiliClient.util.FileUtil;
import com.RobinNotBad.BiliClient.util.HiwearAttachmentDownloader;
import com.RobinNotBad.BiliClient.util.MsgUtil;
import com.google.android.material.button.MaterialButton;

import java.util.List;

/**
 * 在公告详情页 / 弹窗里渲染附件列表：每个附件一行可点击的下载按钮，
 * 下载到「下载/Re-BiliTerminal/公告附件/」，完成后提示保存位置。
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

        for (final HiwearAnnouncement.Attachment attachment : attachments) {
            if (attachment == null) continue;
            final MaterialButton button = new MaterialButton(activity);
            button.setAllCaps(false);
            button.setTextSize(12f);
            button.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
            button.setInsetTop(0);
            button.setInsetBottom(0);
            button.setMinHeight(dp(activity, 36));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            lp.topMargin = dp(activity, 2);
            button.setLayoutParams(lp);
            final String label = buildLabel(attachment);
            button.setText(label);
            button.setOnClickListener(v -> startDownload(activity, attachment, button, label));
            container.addView(button);
        }
    }

    private static String buildLabel(HiwearAnnouncement.Attachment attachment) {
        String size = attachment.displaySize();
        String prefix = attachment.isLink ? "下载链接  " : "下载附件  ";
        return prefix + attachment.displayName() + (size.isEmpty() ? "" : "（" + size + "）");
    }

    private static void startDownload(final Activity activity, final HiwearAnnouncement.Attachment attachment,
                                      final MaterialButton button, final String label) {
        if (!HiwearAttachmentDownloader.hasStoragePermission()) {
            FileUtil.requestStoragePermission(activity);
            MsgUtil.showMsg("请先授予存储权限，然后再次点击下载");
            return;
        }
        button.setEnabled(false);
        button.setText("正在下载…");
        HiwearAttachmentDownloader.download(activity, attachment, new HiwearAttachmentDownloader.Callback() {
            @Override
            public void onSuccess(java.io.File file) {
                button.setEnabled(true);
                button.setText(label);
                MsgUtil.showMsgLong("已保存到 " + HiwearAttachmentDownloader.describeSavedPath(file));
            }

            @Override
            public void onFailure(String message) {
                button.setEnabled(true);
                button.setText(label);
                MsgUtil.showMsgLong(message);
            }
        });
    }

    private static int dp(Activity activity, int value) {
        return Math.round(value * activity.getResources().getDisplayMetrics().density);
    }
}
