package com.RobinNotBad.BiliClient.activity.announcement;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.net.Uri;
import android.view.Gravity;
import android.widget.LinearLayout;

import com.RobinNotBad.BiliClient.api.HiwearAnnouncementApi;
import com.RobinNotBad.BiliClient.model.HiwearAnnouncement;
import com.RobinNotBad.BiliClient.util.CenterThreadPool;
import com.RobinNotBad.BiliClient.util.HiwearAuth;
import com.RobinNotBad.BiliClient.util.HiwearLikeStore;
import com.RobinNotBad.BiliClient.util.Logu;
import com.RobinNotBad.BiliClient.util.MsgUtil;
import com.RobinNotBad.BiliClient.util.StringUtil;
import com.google.android.material.button.MaterialButton;

/**
 * 公告详情页 / 弹窗的动作区：点赞、查看原文，以及附件的下载按钮。
 *
 * <p>点赞状态是账号态，未登录时点击只给提示（引导到公告页左滑进入「我的」页登录）。
 * 点赞成功后同时写回公告对象与 {@link HiwearLikeStore}，公告列表回到前台时能立刻显示新状态。
 * 「查看原文」用浏览器打开该楼层在 HiWear 论坛的地址。
 */
public final class HiwearAnnouncementViews {
    private HiwearAnnouncementViews() {
    }

    public static void bind(final Activity activity, final LinearLayout container,
                            final HiwearAnnouncement announcement) {
        bind(activity, container, announcement, null);
    }

    /**
     * 绑定公告动作区；{@code zoom} 非空时在按钮区补一行「缩小文字 / 放大文字」，
     * 手表上两指捏合不好操作，用点按也能调整正文大小。
     */
    public static void bind(final Activity activity, final LinearLayout container,
                            final HiwearAnnouncement announcement,
                            final AnnouncementTextZoom zoom) {
        if (activity == null || container == null) return;
        container.removeAllViews();
        if (announcement == null) {
            container.setVisibility(android.view.View.GONE);
            return;
        }
        container.setVisibility(android.view.View.VISIBLE);

        // 附件区放在点赞上方；图片附件会展示预览图。
        HiwearAttachmentViews.append(activity, container, announcement.attachments);
        appendLikeAndOriginal(activity, container, announcement);
        if (zoom != null) appendZoomButtons(activity, container, zoom);
    }

    /**
     * 只在已有容器末尾追加「点赞 / 查看原文」动作行，不清空附件或其它公告块。
     * 供手动公告页逐条补互动按钮使用（无附件、旧公告同样有点赞与查看原文）。
     */
    public static void bindActions(final Activity activity, final LinearLayout container,
                                   final HiwearAnnouncement announcement) {
        if (activity == null || container == null || announcement == null) return;
        container.setVisibility(android.view.View.VISIBLE);
        appendLikeAndOriginal(activity, container, announcement);
    }

    /** 追加页面级「缩小文字 / 放大文字」一行，作用于传入的正文缩放器。 */
    public static void bindZoomButtons(final Activity activity, final LinearLayout container,
                                       final AnnouncementTextZoom zoom) {
        if (activity == null || container == null || zoom == null) return;
        container.setVisibility(android.view.View.VISIBLE);
        appendZoomButtons(activity, container, zoom);
    }

    private static void appendLikeAndOriginal(final Activity activity, final LinearLayout container,
                                              final HiwearAnnouncement announcement) {
        // 点赞与查看原文并排一行。
        LinearLayout actionRow = new LinearLayout(activity);
        actionRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams rowLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        rowLp.topMargin = Math.round(2 * activity.getResources().getDisplayMetrics().density);
        actionRow.setLayoutParams(rowLp);

        final MaterialButton likeButton = createButton(activity,
                likeLabel(announcement, HiwearAuth.isLoggedIn()));
        likeButton.setOnClickListener(v -> onLikeClick(activity, announcement, likeButton));
        actionRow.addView(likeButton, new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        final String originalUrl = announcement.originalUrl();
        if (!originalUrl.isEmpty()) {
            MaterialButton originalButton = createButton(activity, "查看原文");
            originalButton.setOnClickListener(v -> openOriginal(activity, originalUrl));
            LinearLayout.LayoutParams originalLp = new LinearLayout.LayoutParams(
                    0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
            originalLp.setMarginStart(Math.round(3 * activity.getResources().getDisplayMetrics().density));
            actionRow.addView(originalButton, originalLp);
        }
        container.addView(actionRow);
    }

    /** 一行两个按钮：缩小 / 放大正文字号，点一下调一档（10%）。 */
    private static void appendZoomButtons(final Activity activity, final LinearLayout container,
                                          final AnnouncementTextZoom zoom) {
        LinearLayout row = new LinearLayout(activity);
        row.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams rowLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        rowLp.topMargin = Math.round(2 * activity.getResources().getDisplayMetrics().density);
        row.setLayoutParams(rowLp);

        final MaterialButton zoomOut = createZoomButton(activity, "缩小文字");
        zoomOut.setOnClickListener(v -> zoom.zoomOut());
        LinearLayout.LayoutParams outLp = new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        outLp.setMarginEnd(Math.round(3 * activity.getResources().getDisplayMetrics().density));
        row.addView(zoomOut, outLp);

        final MaterialButton zoomIn = createZoomButton(activity, "放大文字");
        zoomIn.setOnClickListener(v -> zoom.zoomIn());
        row.addView(zoomIn, new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        container.addView(row);
    }

    private static MaterialButton createZoomButton(Activity activity, String text) {
        MaterialButton button = new MaterialButton(activity);
        button.setAllCaps(false);
        button.setTextSize(11f);
        button.setGravity(Gravity.CENTER);
        button.setInsetTop(0);
        button.setInsetBottom(0);
        button.setMinWidth(0);
        button.setMinHeight(Math.round(34 * activity.getResources().getDisplayMetrics().density));
        button.setPadding(0, 0, 0, 0);
        button.setText(text);
        return button;
    }

    /** 按钮文案：已赞 / 点赞（N）。未登录时不显示旧的「已赞」，与列表口径一致。 */
    static String likeLabel(HiwearAnnouncement announcement) {
        return likeLabel(announcement, true);
    }

    static String likeLabel(HiwearAnnouncement announcement, boolean loggedIn) {
        if (announcement == null) return "点赞";
        boolean liked = loggedIn && HiwearLikeStore.isLiked(announcement.postId, announcement.isLiked);
        int count = HiwearLikeStore.likeCount(announcement.postId, announcement.likeCount);
        String base = liked ? "已赞" : "点赞";
        return count > 0 ? base + "（" + count + "）" : base;
    }

    private static void onLikeClick(final Activity activity, final HiwearAnnouncement announcement,
                                    final MaterialButton button) {
        if (announcement == null || button == null) return;
        if (!HiwearAuth.isLoggedIn()) {
            MsgUtil.showMsgLong("登录后才能给公告点赞，可在公告页左滑进入「我的」页登录");
            return;
        }
        final long postId = announcement.postId;
        if (postId <= 0) {
            MsgUtil.showMsg("这条公告缺少楼层信息，无法点赞");
            return;
        }
        final boolean liked = HiwearLikeStore.isLiked(postId, announcement.isLiked);
        button.setEnabled(false);
        button.setText("处理中…");
        CenterThreadPool.run(() -> {
            try {
                HiwearAnnouncementApi.LikeResult result = liked
                        ? HiwearAnnouncementApi.unlikePost(announcement)
                        : HiwearAnnouncementApi.likePost(announcement);
                announcement.isLiked = result.liked;
                announcement.likeCount = result.likeCount;
                HiwearLikeStore.record(postId, result.liked, result.likeCount);
                activity.runOnUiThread(() -> {
                    if (activity.isFinishing() || activity.isDestroyed()) return;
                    button.setEnabled(true);
                    button.setText(likeLabel(announcement, HiwearAuth.isLoggedIn()));
                    MsgUtil.showMsgLong(result.liked ? "已点赞" : "已取消点赞");
                });
            } catch (Exception e) {
                Logu.e("announcement", "公告点赞失败：" + e);
                final String message = e.getMessage() == null ? "" : e.getMessage().trim();
                final String hint = message.isEmpty() ? "点赞失败，请检查网络后重试"
                        : (message.contains("登录") || message.contains("401") || message.contains("403"))
                        ? "登录状态可能已失效，请到「我的」页重新登录 HiWear"
                        : message;
                activity.runOnUiThread(() -> {
                    if (activity.isFinishing() || activity.isDestroyed()) return;
                    button.setEnabled(true);
                    button.setText(likeLabel(announcement, HiwearAuth.isLoggedIn()));
                    MsgUtil.showMsgLong(hint);
                });
            }
        });
    }

    private static void openOriginal(Activity activity, String url) {
        try {
            Intent intent = new Intent(Intent.ACTION_VIEW, Uri.parse(url));
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            activity.startActivity(intent);
        } catch (ActivityNotFoundException e) {
            // 手表上通常没有浏览器：退回复制原文链接，用户可在手机上打开
            StringUtil.copyText(activity, url);
            MsgUtil.showMsgLong("没有可打开网页的浏览器，已复制原文链接");
        } catch (Exception e) {
            Logu.e("announcement", "打开公告原文失败：" + e);
            MsgUtil.showMsgLong("打开原文失败");
        }
    }

    private static MaterialButton createButton(Activity activity, String text) {
        MaterialButton button = new MaterialButton(activity);
        button.setAllCaps(false);
        button.setTextSize(12f);
        button.setGravity(Gravity.CENTER);
        button.setInsetTop(0);
        button.setInsetBottom(0);
        button.setMinWidth(0);
        button.setPadding(0, 0, 0, 0);
        button.setMinHeight(Math.round(36 * activity.getResources().getDisplayMetrics().density));
        button.setText(text);
        return button;
    }
}
