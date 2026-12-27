package com.RobinNotBad.BiliClient.activity.announcement;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.view.MotionEvent;
import android.view.ViewGroup;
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
    private static final int PAGE = 6;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        if (android.os.Build.VERSION.SDK_INT >= 21
                && getPackageManager().hasSystemFeature("android.hardware.type.watch"))
            getWindow().addFlags(android.view.WindowManager.LayoutParams.FLAG_ALT_FOCUSABLE_IM);
        setContentView(R.layout.activity_hiwear_announcement);
        setPageName("公告");
        setMenuClick();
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
        findViewById(R.id.hiwear_announcement_account).setOnClickListener(v ->
                startActivity(HiwearAccountActivity.open(this)));
        loadButton.setOnClickListener(v -> {
            if (zoom != null) render(data);
            else beginLoad();
        });
    }

    @Override protected void onStart() {
        super.onStart();
        if (data == null) beginLoad();
    }

    @Override protected void onStop() {
        HiwearAnnouncementApi.Cancellation old = current;
        current = null;
        if (old != null) {
            old.markCancelled();
            CenterThreadPool.run(old::cancelTransport);
        }
        super.onStop();
    }

    private void beginLoad() {
        if (current != null) return;
        HiwearAnnouncementApi.Cancellation request = new HiwearAnnouncementApi.Cancellation();
        current = request;
        data = null;
        loadButton.setEnabled(false);
        attachmentActions.removeAllViews();
        body.setText("正在匿名加载公告…");
        offset = 0;
        CenterThreadPool.run(() -> {
            HiwearAnnouncementApi.Result result = null;
            try {
                result = HiwearAnnouncementApi.fetch(request);
            } catch (Exception ignored) {
                // A busy manual or automatic reader never starts a second request.
            }
            final HiwearAnnouncementApi.Result ready = result;
            CenterThreadPool.runOnUiThread(() -> {
                if (request != current || isFinishing() || isDestroyed()) return;
                current = null;
                loadButton.setEnabled(true);
                if (ready == null) body.setText("加载失败或正在检查，请手动重试。");
                else render(ready);
            });
        });
    }

    private void action(String text, Runnable run) {
        MaterialButton button = new MaterialButton(this);
        button.setAllCaps(false);
        button.setSingleLine(false);
        button.setEllipsize(null);
        button.setTextSize(12);
        button.setText(text);
        button.setOnClickListener(v -> run.run());
        attachmentActions.addView(button, -1, -2);
    }

    private void top() {
        findViewById(R.id.hiwear_announcement_scroll).scrollTo(0, 0);
    }

    private void render(HiwearAnnouncementApi.Result result) {
        if (zoom != null) zoom.reset();
        zoom = null;
        data = result;
        attachmentActions.removeAllViews();
        loadButton.setText("刷新公告");
        int unread = 0;
        for (HiwearAnnouncement item : data.announcements)
            if (HiwearAnnouncementManager.unread(item)) unread++;
        int count = data.announcements.size();
        body.setText(count == 0 ? "近期没有符合格式的公告" :
                "未读 " + unread + " / " + count + (data.limited ? " · 仅近期" : ""));
        if (offset > 0) action("上一页", () -> { offset -= PAGE; render(data); });
        for (int i = offset; i < Math.min(offset + PAGE, count); i++) {
            HiwearAnnouncement item = data.announcements.get(i);
            action((HiwearAnnouncementManager.unread(item) ? "未读 · " : "") + item.title
                    + "\n" + item.type + " · 赞 " + item.likes + " · 附件 " + item.attachmentCount,
                    () -> detail(item));
        }
        if (offset + PAGE < count) action("下一页", () -> { offset += PAGE; render(data); });
        top();
    }

    private void detail(HiwearAnnouncement item) {
        attachmentActions.removeAllViews();
        loadButton.setText("返回列表");
        body.setText(item.title + "\n论坛作者：" + item.authorName + "\n" + item.toDetailText());
        zoom = new AnnouncementTextZoom(body);
        action("放大文字", zoom::zoomIn);
        action("缩小文字", zoom::zoomOut);
        action("查看原文", () -> original(item.postId));
        if (HiwearAccountActivity.canOpenNotice(item))
            action("附件与点赞", () -> startActivity(HiwearAccountActivity.openNotice(this, item)));
        action("标记已读并返回", () -> {
            if (!hasWindowFocus() || isFinishing() || isDestroyed()) return;
            HiwearAnnouncementManager.read(item);
            render(data);
        });
        top();
    }

    private void original(long post) {
        String url = "https://bbs.hiwear.net/posts/" + post + "/";
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
        } catch (android.content.ActivityNotFoundException | SecurityException absent) {
            ClipboardManager clipboard = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
            clipboard.setPrimaryClip(ClipData.newPlainText("HiWear", url));
            android.widget.Toast.makeText(this, "已复制原文链接", android.widget.Toast.LENGTH_SHORT).show();
        }
    }

    @Override public boolean dispatchTouchEvent(MotionEvent event) {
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
