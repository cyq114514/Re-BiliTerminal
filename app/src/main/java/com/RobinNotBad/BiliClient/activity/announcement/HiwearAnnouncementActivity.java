package com.RobinNotBad.BiliClient.activity.announcement;

import android.os.Bundle;
import android.view.ViewGroup;
import android.widget.TextView;
import android.widget.LinearLayout;
import com.google.android.material.button.MaterialButton;
import com.RobinNotBad.BiliClient.hiwear.HiwearAccountActivity;

import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.activity.base.BaseActivity;
import com.RobinNotBad.BiliClient.api.HiwearAnnouncementApi;
import com.RobinNotBad.BiliClient.model.HiwearAnnouncement;
import com.RobinNotBad.BiliClient.util.CenterThreadPool;
import com.RobinNotBad.BiliClient.util.ScreenProfile;

import java.lang.ref.WeakReference;

/** Dedicated manual announcement page. It never loads or opens another page just on lifecycle events. */
public final class HiwearAnnouncementActivity extends BaseActivity {
    private TextView loadButton;
    private TextView body;
    private LinearLayout attachmentActions;
    // Main-thread ownership; old results cannot deliver to a newer load or hidden page.
    private HiwearAnnouncementApi.Cancellation current;
    private boolean visible;

    // The page owns its round-edge padding (like the Vinland detail page); do not install a
    // second layout listener that repeatedly rewrites those same insets.
    @Override protected boolean applyScreenCenterInsets() { return false; }

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        // The Wear keyboard can consume Back after returning from a credential
        // editor even when no keyboard is visible. This read-only window has
        // no editors. The separate account Activity still owns its normal IME.
        if (android.os.Build.VERSION.SDK_INT >= 21
                && getPackageManager().hasSystemFeature("android.hardware.type.watch")) {
            getWindow().addFlags(android.view.WindowManager.LayoutParams.FLAG_ALT_FOCUSABLE_IM);
        }
        setContentView(R.layout.activity_hiwear_announcement);
        setPageName("公告");
        setTopbarExit();
        ViewGroup scroll = findViewById(R.id.hiwear_announcement_scroll);
        ScreenProfile.Profile profile = getScreenProfile();
        if (profile != null && profile.roundUi)
            scroll.setPadding(profile.contentInsetH, scroll.getPaddingTop(),
                    profile.contentInsetH, scroll.getPaddingBottom());
        allowRoundEdgeScroll(scroll);
        pad(scroll, profile);
        loadButton = findViewById(R.id.hiwear_announcement_load);
        body = findViewById(R.id.hiwear_announcement_body);
        attachmentActions=findViewById(R.id.hiwear_announcement_attachment_actions);
        findViewById(R.id.hiwear_announcement_account).setOnClickListener(v->
                startActivity(HiwearAccountActivity.open(this)));
        loadButton.setOnClickListener(v -> beginLoad());
    }

    static void pad(ViewGroup scroll, ScreenProfile.Profile profile) {
        // The padded ScrollView can be laid out before the header/content geometry is
        // final on a forced-round phone; recompute explicitly after layout and request
        // another pass so the first composition never loses the edge padding.
        scroll.post(() -> {
            if (profile == null || (!profile.roundUi && !profile.deviceRound)) return;
            // The new account and per-notice attachment buttons also need trailing travel
            // when the user chooses square styling on a physically round display.
            if(profile.deviceRound && !profile.roundUi)scroll.setClipToPadding(false);
            int side = scroll.getResources().getDimensionPixelSize(R.dimen.activity_padding_horizontal);
            int inset = com.RobinNotBad.BiliClient.util.RoundGeometry.verticalInsetForWidth(
                    profile.widthPx, profile.heightPx,
                    Math.max(0, scroll.getWidth() - scroll.getPaddingLeft()
                            - scroll.getPaddingRight() - 2 * side));
            int[] location = new int[2];
            scroll.getLocationOnScreen(location);
            int height = scroll.getHeight();
            int start = Math.max(0, inset - location[1]);
            int end = Math.max(0, location[1] + height + inset - profile.heightPx);
            if (start + end < height) {
                if (scroll.getPaddingTop() != Math.max(scroll.getPaddingTop(), start)
                        || scroll.getPaddingBottom() != Math.max(scroll.getPaddingBottom(), end)) {
                    scroll.setPadding(scroll.getPaddingLeft(), Math.max(scroll.getPaddingTop(), start),
                            scroll.getPaddingRight(), Math.max(scroll.getPaddingBottom(), end));
                }
            }
            scroll.requestLayout();
        });
    }

    @Override protected void onStart() {
        super.onStart();
        visible = true;
    }

    @Override protected void onStop() {
        visible = false;
        HiwearAnnouncementApi.Cancellation old = current;
        current = null;
        if (old != null) {
            old.markCancelled();
            // Closing a socket must not execute on the UI thread (including TLS close).
            CenterThreadPool.run(old::cancelTransport);
            loadButton.setEnabled(true);
            loadButton.setText("加载公告");
            body.setText("已停止加载，请点击按钮重试。");
        }
        super.onStop();
    }

    private void beginLoad() {
        if (!visible || current != null || isFinishing() || isDestroyed()) return;
        HiwearAnnouncementApi.Cancellation request = new HiwearAnnouncementApi.Cancellation();
        current = request;
        loadButton.setEnabled(false);
        body.setText("正在加载公开公告…");
        attachmentActions.removeAllViews();
        final WeakReference<HiwearAnnouncementActivity> host = new WeakReference<>(this);
        CenterThreadPool.run(() -> fetchAndDeliver(host, request));
    }

    private static void fetchAndDeliver(WeakReference<HiwearAnnouncementActivity> host,
                                        HiwearAnnouncementApi.Cancellation request) {
        HiwearAnnouncementApi.Result result = null;
        try {
            result = HiwearAnnouncementApi.fetch(request);
        } catch (Exception ignored) {
            // No response content, addresses, or server exceptions in logs/UI.
        }
        final HiwearAnnouncementApi.Result response = result;
        CenterThreadPool.runOnUiThread(() -> {
            HiwearAnnouncementActivity page = host.get();
            if (page == null || !page.visible || page.isFinishing() || page.isDestroyed()
                    || page.current != request) return;
            page.current = null;
            page.loadButton.setEnabled(true);
            page.loadButton.setText("刷新公告");
            if (response == null) {
                page.body.setText("公告加载失败。请检查网络后手动重试。");
                return;
            }
            com.RobinNotBad.BiliClient.util.HiwearAnnouncementManager.manualResult(response.announcements);
            StringBuilder text = new StringBuilder();
            java.util.List<HiwearAnnouncement> recent = response.announcements.subList(
                    0, Math.min(6, response.announcements.size()));
            if (response.limited || response.announcements.size() > recent.size()) text.append("仅显示有限范围内的近期公告。\n\n");
            if (response.announcements.isEmpty()) text.append("查阅范围内没有符合格式的公告。");
            for (HiwearAnnouncement item : recent) {
                if (text.length() > 0) text.append("\n\n");
                text.append(item.displayTitle()).append("\n论坛作者：").append(item.authorName)
                        .append("\n").append(item.toDetailText());
            }
            page.body.setText(text);
            page.attachmentActions.removeAllViews();
            for(HiwearAnnouncement item:recent){
                if(!HiwearAccountActivity.canOpenNotice(item))continue;
                MaterialButton action=new MaterialButton(page);
                action.setAllCaps(false);action.setTextSize(12);
                action.setSingleLine(false);action.setEllipsize(null);
                action.setText("查看公告附件 · "+item.number);
                action.setOnClickListener(v->page.startActivity(HiwearAccountActivity.openNotice(page,item)));
                page.attachmentActions.addView(action,new LinearLayout.LayoutParams(-1,-2));
            }
            // Keep the existing attachment actions first. Reuse the verified anonymous
            // response for the full reader, including when automatic checks are off.
            for (HiwearAnnouncement item : recent) {
                MaterialButton reader = new MaterialButton(page);
                reader.setAllCaps(false);
                reader.setTextSize(12);
                reader.setSingleLine(false);
                reader.setEllipsize(null);
                reader.setText("原文、缩放与点赞 · " + item.number);
                reader.setOnClickListener(v -> {
                    if (page.visible && page.current == null && !page.isFinishing())
                        HiwearAnnouncementListActivity.openManual(page, response, item);
                });
                page.attachmentActions.addView(reader, -1, -2);
            }
        });
    }
}
