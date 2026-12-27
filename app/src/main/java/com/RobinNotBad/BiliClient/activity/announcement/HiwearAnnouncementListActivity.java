package com.RobinNotBad.BiliClient.activity.announcement;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import com.RobinNotBad.BiliClient.hiwear.HiwearPrivateStore;
import com.RobinNotBad.BiliClient.hiwear.HiwearForeground;
import com.RobinNotBad.BiliClient.hiwear.HiwearSessions;
import com.RobinNotBad.BiliClient.util.AdaptiveDialog;
import com.RobinNotBad.BiliClient.util.DownloadSpeedMeter;
import com.RobinNotBad.BiliClient.util.SharedPreferencesUtil;
import android.widget.TextView;
import android.widget.LinearLayout;
import com.RobinNotBad.BiliClient.activity.base.InstanceActivity;
import com.RobinNotBad.BiliClient.util.CenterThreadPool;
import com.RobinNotBad.BiliClient.util.ScreenProfile;

import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.api.HiwearAnnouncementApi;
import com.RobinNotBad.BiliClient.hiwear.HiwearAccountActivity;
import com.RobinNotBad.BiliClient.model.HiwearAnnouncement;
import com.RobinNotBad.BiliClient.util.HiwearAnnouncementManager;
import com.google.android.material.button.MaterialButton;

/** Explicit menu/quick action. About retains the click-to-load manual reader. */
public final class HiwearAnnouncementListActivity extends InstanceActivity {
    private TextView loadButton, body;
    private LinearLayout attachmentActions;
    private HiwearAnnouncementApi.Cancellation current;

    @Override protected boolean applyScreenCenterInsets() { return false; }

    private HiwearAnnouncementApi.Result data;
    private AnnouncementTextZoom zoom;
    private int offset;
    private float downX, downY;
    private boolean tracking, consumed;
    private HiwearAnnouncement selected;
    private HiwearForeground foreground;
    private int operation;
    private boolean busy;
    private TextView result;
    private MaterialButton cancel;
    private android.widget.ProgressBar progress;
    private static final String PROMPT = "hiwear_login_prompt_shown";
    private static final int PAGE = 6;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        if (android.os.Build.VERSION.SDK_INT >= 21
                && getPackageManager().hasSystemFeature("android.hardware.type.watch"))
            getWindow().addFlags(android.view.WindowManager.LayoutParams.FLAG_ALT_FOCUSABLE_IM);
        setContentView(R.layout.activity_hiwear_announcement);
        setPageName("公告");
        if ("announcement".equals(getIntent().getStringExtra("from")) || isTaskRoot()) setMenuClick();
        else setTopbarExit();
        ViewGroup scroll = findViewById(R.id.hiwear_announcement_scroll);
        ScreenProfile.Profile profile = getScreenProfile();
        if (profile != null && profile.roundUi)
            scroll.setPadding(profile.contentInsetH, scroll.getPaddingTop(),
                    profile.contentInsetH, scroll.getPaddingBottom());
        allowRoundEdgeScroll(scroll);
        HiwearAnnouncementActivity.pad(scroll, profile);
        body = findViewById(R.id.hiwear_announcement_body);
        loadButton = findViewById(R.id.hiwear_announcement_load);
        attachmentActions = findViewById(R.id.hiwear_announcement_attachment_actions);
        TextView account = findViewById(R.id.hiwear_announcement_account);
        account.setText("我的 · 账号与已保存附件");
        account.setOnClickListener(v -> profile());
        long post = getIntent().getLongExtra("notice_post", 0);
        data = HiwearAnnouncementManager.snapshot(post);
        if (data != null) {
            for (HiwearAnnouncement item : data.announcements) {
                if (post == item.postId) { selected = item; break; }
            }
        }
        loadButton.setOnClickListener(v -> {
            if (zoom != null) render(data);
            else beginLoad();
        });
    }

    @Override protected void onStart() {
        super.onStart();
        if (data == null) beginLoad();
        else if (selected != null) detail(selected);
        else render(data);
    }

    @Override protected void onStop() {
        stopAction();
        HiwearAnnouncementApi.Cancellation old = current;
        current = null;
        if (old != null) {
            old.markCancelled();
            CenterThreadPool.run(old::cancelTransport);
        }
        super.onStop();
    }

    private void profile() {
        startActivity(HiwearAccountActivity.open(this).putExtra("show_profile", true));
    }

    private void beginLoad() { load(null); }

    private void load(HiwearAnnouncementApi.Result previous) {
        if (current != null) return;
        HiwearAnnouncementApi.Cancellation request = new HiwearAnnouncementApi.Cancellation();
        current = request;
        if (previous == null) data = null;
        loadButton.setEnabled(false);
        attachmentActions.removeAllViews();
        body.setText("正在匿名加载公告…");
        offset = 0;
        attempt(request, previous, 0);
    }

    private void attempt(HiwearAnnouncementApi.Cancellation request,
                         HiwearAnnouncementApi.Result previous, int retries) {
        if (request != current || isFinishing() || isDestroyed()) return;
        CenterThreadPool.run(() -> {
            HiwearAnnouncementApi.Result result = null;
            try {
                result = previous == null ? HiwearAnnouncementApi.fetch(request)
                        : HiwearAnnouncementApi.older(previous, request);
            } catch (HiwearAnnouncementApi.Busy occupied) {
                if (retries < 6) {
                    CenterThreadPool.runOnUIThreadAfter(1000, () -> attempt(request, previous, retries + 1));
                    return;
                }
            } catch (Exception ignored) {
                // A busy manual or automatic reader never starts a second request.
            }
            final HiwearAnnouncementApi.Result ready = result;
            CenterThreadPool.runOnUiThread(() -> {
                if (request != current || isFinishing() || isDestroyed()) return;
                current = null;
                loadButton.setEnabled(true);
                if (ready == null) {
                    if (previous != null) render(previous);
                    body.setText("加载失败或正在检查，请手动重试。");
                } else {
                    render(ready);
                    if (!SharedPreferencesUtil.getBoolean(PROMPT, false) && hasWindowFocus()
                            && HiwearPrivateStore.current() == null) {
                        SharedPreferencesUtil.putBoolean(PROMPT, true);
                        new AdaptiveDialog.Builder(this).fitWatchConfirmation().setTitle("登录 HiWear")
                                .setMessage("公告可匿名阅读。登录后可点赞或下载需授权的附件。")
                                .setNegativeButton("暂不", null)
                                .setPositiveButton("去登录", (d,w) -> profile()).show();
                    }
                }
            });
        });
    }

    private MaterialButton action(String text, Runnable run) {
        MaterialButton button = new MaterialButton(this);
        button.setAllCaps(false);
        button.setSingleLine(false);
        button.setEllipsize(null);
        button.setTextSize(12);
        button.setText(text);
        button.setOnClickListener(v -> run.run());
        attachmentActions.addView(button, -1, -2);
        return button;
    }

    private void top() {
        findViewById(R.id.hiwear_announcement_scroll).scrollTo(0, 0);
    }

    private void render(HiwearAnnouncementApi.Result result) {
        stopAction();
        selected = null;
        if (zoom != null) zoom.reset();
        zoom = null;
        data = result;
        attachmentActions.removeAllViews();
        loadButton.setEnabled(true);
        loadButton.setText("刷新公告");
        int unread = 0;
        for (HiwearAnnouncement item : data.announcements)
            if (HiwearAnnouncementManager.unread(item)) unread++;
        int count = data.announcements.size();
        setPageName(unread == 0 ? "公告" : "公告 · " + unread + " 未读");
        body.setText(count == 0 ? "本批没有符合格式的公告" :
                "未读 " + unread + " / " + count + (data.limited ? " · 本批" : ""));
        if (offset > 0) action("上一页", () -> { offset -= PAGE; render(data); });
        for (int i = offset; i < Math.min(offset + PAGE, count); i++) {
            HiwearAnnouncement item = data.announcements.get(i);
            action((HiwearAnnouncementManager.unread(item) ? "未读 · " : "") + item.title
                    + "\n" + item.type + " · " + item.authorName
                    + (item.publishTime.isEmpty() ? "" : "\n" + item.publishTime)
                    + "\n" + (Boolean.TRUE.equals(HiwearPrivateStore.reaction(item.postId)) ? "已赞 " : "赞 ")
                    + HiwearPrivateStore.count(item.postId, item.likes) + " · 附件 " + (item.attachmentCount + item.files.size()),
                    () -> detail(item));
        }
        if (offset + PAGE < count) action("下一页", () -> { offset += PAGE; render(data); });
        else if (data.olderEnd > 0) action("更早公告 · 继续匿名加载", () -> load(data));
        top();
    }

    private void detail(HiwearAnnouncement item) {
        attachmentActions.removeAllViews();
        selected = item;
        if (zoom != null) zoom.reset();
        setPageName("公告详情");
        loadButton.setText("返回列表");
        body.setText(item.title + "\n论坛作者：" + item.authorName + "\n" + item.toDetailText());
        zoom = new AnnouncementTextZoom(body);
        action("放大文字", zoom::zoomIn);
        action("缩小文字", zoom::zoomOut);
        action("查看原文", () -> original(this, item.postId));
        result = new TextView(this);
        result.setTextSize(12);
        result.setText((Boolean.TRUE.equals(HiwearPrivateStore.reaction(item.postId)) ? "已赞 " : "赞 ")
                + HiwearPrivateStore.count(item.postId, item.likes));
        attachmentActions.addView(result, -1, -2);
        progress = new android.widget.ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        progress.setVisibility(View.GONE);
        attachmentActions.addView(progress, -1, -2);
        cancel = action("取消操作", () -> {
            stopAction();
            result.setText("已停止等待，请核对操作结果");
        });
        cancel.setVisibility(View.GONE);
        if (HiwearAccountActivity.canOpenNotice(item)) {
            Boolean liked = HiwearPrivateStore.reaction(item.postId);
            if (!Boolean.TRUE.equals(liked)) action("点赞", () -> operate(item, true, null));
            if (!Boolean.FALSE.equals(liked)) action("取消赞", () -> operate(item, false, null));
            action("查看公告附件", () -> startActivity(HiwearAccountActivity.openNotice(this, item)));
        }
        for (String link : item.files) {
            Uri uri = Uri.parse(link);
            action("匿名保存 · " + uri.getHost() + "\n" + uri.getLastPathSegment(),
                    () -> operate(item, false, link));
        }
        for (String page : item.shares) {
            action("复制分享页链接 · " + Uri.parse(page).getHost(), () -> {
                ClipboardManager clipboard = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
                clipboard.setPrimaryClip(ClipData.newPlainText("HiWear", page));
                result.setText("已复制分享页链接");
            });
        }
        action("标记已读并返回", () -> {
            if (!hasWindowFocus() || isFinishing() || isDestroyed()) return;
            HiwearAnnouncementManager.read(item);
            render(data);
        });
        top();
    }

    private void stopAction() {
        operation++;
        busy = false;
        if (foreground != null) foreground.detach();
        foreground = null;
        if (cancel != null) cancel.setVisibility(View.GONE);
        if (progress != null) progress.setVisibility(View.GONE);
    }

    private void operate(HiwearAnnouncement item, boolean like, String link) {
        if (busy || selected != item) return;
        busy = true;
        int token = ++operation;
        HiwearSessions.Handle owner = HiwearPrivateStore.current();
        result.setText(link == null ? "核对点赞状态…" : "准备匿名下载…");
        result.post(() -> {
            if (token == operation) result.requestRectangleOnScreen(
                    new android.graphics.Rect(0, 0, result.getWidth(), result.getHeight() + cancel.getHeight()), true);
        });
        cancel.setVisibility(View.VISIBLE);
        CenterThreadPool.run(() -> {
            HiwearForeground opened = null;
            try { opened = HiwearPrivateStore.foreground(getApplicationContext()); }
            catch (RuntimeException unavailable) { /* Surface local failure without account details. */ }
            HiwearForeground ready = opened;
            CenterThreadPool.runOnUiThread(() -> {
                if (token != operation || isFinishing() || isDestroyed()) return;
                if (ready == null || (owner != null && !owner.isCurrent())
                        || (owner == null && ready.signedIn() && link == null)) {
                    stopAction();
                    result.setText(ready != null && ready.signedIn() ?
                            "当前账号：" + ready.displayName() + "，请再次点击确认" : "账号状态已变更或不可用，请重试");
                    return;
                }
                foreground = ready;
                HiwearForeground.Result receipt = (ok, message, providers, file) -> {
                    if (token != operation || isFinishing() || isDestroyed()) return;
                    stopAction();
                    if (ok && link == null) detail(item);
                    result.setText(message);
                };
                if (link == null) {
                    if (!ready.signedIn()) {
                        stopAction();
                        profile();
                        return;
                    }
                    ready.react(item, like, receipt);
                } else {
                    DownloadSpeedMeter meter = new DownloadSpeedMeter();
                    ready.savePublic(item, link, (bytes, total) -> {
                        if (token != operation) return;
                        progress.setVisibility(View.VISIBLE);
                        progress.setIndeterminate(total <= 0);
                        if (total > 0) progress.setProgress((int)(100L * bytes / total));
                        result.setText((total > 0 ? bytes * 100 / total + "% · " : "")
                                + bytes / 1024 + " KB · " + DownloadSpeedMeter.formatSpeed(
                                meter.update(android.os.SystemClock.elapsedRealtime(), bytes)));
                    }, receipt);
                }
            });
        });
    }

    static void original(android.content.Context context, long post) {
        String url = "https://bbs.hiwear.net/posts/" + post + "/";
        try {
            context.startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
        } catch (android.content.ActivityNotFoundException | SecurityException absent) {
            ClipboardManager clipboard = (ClipboardManager) context.getSystemService(CLIPBOARD_SERVICE);
            clipboard.setPrimaryClip(ClipData.newPlainText("HiWear", url));
            android.widget.Toast.makeText(context, "已复制原文链接", android.widget.Toast.LENGTH_SHORT).show();
        }
    }

    @Override public boolean dispatchTouchEvent(MotionEvent event) {
        int type = event.getActionMasked();
        float dp = getResources().getDisplayMetrics().density;
        if (type == MotionEvent.ACTION_DOWN) {
            consumed = false;
            downX = event.getX();
            downY = event.getY();
            tracking = zoom == null && !isQuickPanelShowing() && !(downX >= getWindow().getDecorView().getWidth() * .8f
                    && SharedPreferencesUtil.getBoolean(SharedPreferencesUtil.QOOKIE_QUICK_ENABLE, false));
        }
        if (consumed) return true;
        if (event.getPointerCount() != 1 || Math.abs(event.getY() - downY) > 24 * dp) tracking = false;
        if (type == MotionEvent.ACTION_MOVE && tracking && downX - event.getX() > 72 * dp) {
            consumed = true;
            MotionEvent stop = MotionEvent.obtain(event);
            stop.setAction(MotionEvent.ACTION_CANCEL);
            super.dispatchTouchEvent(stop);
            stop.recycle();
            profile();
            return true;
        }
        if (zoom != null && zoom.onTouchEvent(event)) {
            if (event.getActionMasked() == MotionEvent.ACTION_POINTER_DOWN) {
                MotionEvent cancel = MotionEvent.obtain(event);
                cancel.setAction(MotionEvent.ACTION_CANCEL);
                super.dispatchTouchEvent(cancel);
                cancel.recycle();
            }
            return true;
        }
        return super.dispatchTouchEvent(event);
    }

    @Override public void onBackPressed() {
        if (zoom != null) render(data);
        else super.onBackPressed();
    }
}
