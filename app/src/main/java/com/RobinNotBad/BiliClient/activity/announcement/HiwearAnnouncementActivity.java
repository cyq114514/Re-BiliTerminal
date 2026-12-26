package com.RobinNotBad.BiliClient.activity.announcement;

import android.os.Bundle;
import android.view.MotionEvent;
import android.view.ViewGroup;
import com.RobinNotBad.BiliClient.util.SharedPreferencesUtil;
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
    private TextView body, toggle;
    private NoticeDialog dialog;
    private HiwearAnnouncementApi.Result shown;
    private LinearLayout attachmentActions;
    // Main-thread ownership; old results cannot deliver to a newer load or hidden page.
    private HiwearAnnouncementApi.Cancellation current;
    private boolean visible;

    // The page owns its round-edge padding (like the Vinland detail page); do not install a
    // second layout listener that repeatedly rewrites those same insets.
    @Override protected boolean applyScreenCenterInsets() { return false; }

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        setContentView(R.layout.activity_hiwear_announcement);
        setPageName("公告");
        setTopbarExit();
        ViewGroup scroll = findViewById(R.id.hiwear_announcement_scroll);
        ScreenProfile.Profile profile = getScreenProfile();
        if (profile != null && profile.roundUi)
            scroll.setPadding(profile.contentInsetH, scroll.getPaddingTop(),
                    profile.contentInsetH, scroll.getPaddingBottom());
        allowRoundEdgeScroll(scroll);
        // The padded ScrollView can be laid out before the header/content geometry is
        // final on a forced-round phone; recompute explicitly after layout and request
        // another pass so the first composition never loses the edge padding.
        scroll.post(() -> {
            if (profile == null || (!profile.roundUi && !profile.deviceRound)) return;
            // The new account and per-notice attachment buttons also need trailing travel
            // when the user chooses square styling on a physically round display.
            if(profile.deviceRound && !profile.roundUi)scroll.setClipToPadding(false);
            int side = getResources().getDimensionPixelSize(R.dimen.activity_padding_horizontal);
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
        loadButton = findViewById(R.id.hiwear_announcement_load);
        body = findViewById(R.id.hiwear_announcement_body);
        attachmentActions=findViewById(R.id.hiwear_announcement_attachment_actions);
        findViewById(R.id.hiwear_announcement_account).setOnClickListener(v->
                startActivity(HiwearAccountActivity.open(this)));
        loadButton.setOnClickListener(v -> beginLoad(0));
        toggle = findViewById(R.id.hiwear_auto_check);
        toggle.setOnClickListener(v -> {
            HiwearChecks.toggle(this);
            updateToggle();
        });
        updateToggle();
    }

    private void updateToggle() {
        android.content.SharedPreferences prefs = HiwearChecks.local(this);
        toggle.setText(prefs.getBoolean("enabled",false) ? "关闭首页自动检查与弹窗" :
                (prefs.getInt("failures",0)>=NoticePolicy.LIMIT ? "连续失败，已暂停 · 重新开启" :
                        "开启首页自动检查与弹窗（当前关闭）"));
    }

    // Q100 #264 left swipe. Leave the quick panel and multi-touch gestures to their owners.
    private float downX, downY;
    private boolean tracking, consumed;

    @Override public boolean dispatchTouchEvent(MotionEvent event) {
        int action = event.getActionMasked();
        if (action == MotionEvent.ACTION_DOWN) {
            downX = event.getX();
            downY = event.getY();
            consumed = false;
            tracking = !SharedPreferencesUtil.getBoolean(SharedPreferencesUtil.QOOKIE_QUICK_ENABLE, false);
        }
        if (consumed) return true;
        if (event.getPointerCount() > 1) tracking = false;
        if (tracking && action == MotionEvent.ACTION_MOVE) {
            float density = getResources().getDisplayMetrics().density;
            float dy = Math.abs(event.getY()-downY);
            if (dy > 24*density) tracking = false;
            else if (downX-event.getX() > Math.min(72*density,getResources().getDisplayMetrics().widthPixels*.45f)
                    && downX-event.getX() > dy*1.5f) {
                consumed = true;
                MotionEvent cancel = MotionEvent.obtain(event);
                cancel.setAction(MotionEvent.ACTION_CANCEL);
                super.dispatchTouchEvent(cancel);
                cancel.recycle();
                startActivity(HiwearAccountActivity.open(this));
                return true;
            }
        }
        return super.dispatchTouchEvent(event);
    }

    @Override protected void onStart() {
        super.onStart();
        visible = true;
    }

    @Override protected void onStop() {
        visible = false;
        if (dialog != null) dialog.dismiss();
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

    private void beginLoad(int cursor) {
        if (!visible || current != null || isFinishing() || isDestroyed()) return;
        HiwearAnnouncementApi.Cancellation request = new HiwearAnnouncementApi.Cancellation();
        current = request;
        shown = null;
        findViewById(R.id.hiwear_announcement_scroll).scrollTo(0,0);
        loadButton.setEnabled(false);
        body.setText("正在加载公开公告…");
        attachmentActions.removeAllViews();
        final WeakReference<HiwearAnnouncementActivity> host = new WeakReference<>(this);
        CenterThreadPool.run(() -> fetchAndDeliver(host, request, cursor));
    }

    private static void fetchAndDeliver(WeakReference<HiwearAnnouncementActivity> host,
                                        HiwearAnnouncementApi.Cancellation request, int cursor) {
        HiwearAnnouncementApi.Result result = null;
        try {
            result = HiwearAnnouncementApi.history(request,cursor);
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
                if (cursor > 0) page.action("重试加载更早公告", () -> page.beginLoad(cursor));
                return;
            }
            if (cursor == 0) HiwearChecks.success(page);
            page.updateToggle();
            page.shown = response;
            page.render();
        });
    }

    private void action(String label, Runnable run) {
        MaterialButton b = new MaterialButton(this);
        b.setAllCaps(false);
        b.setSingleLine(false);
        b.setEllipsize(null);
        b.setTextSize(12);
        b.setText(label);
        b.setOnClickListener(v -> run.run());
        attachmentActions.addView(b, new LinearLayout.LayoutParams(-1,-2));
    }

    private void render() {
        if (shown == null) return;
        attachmentActions.removeAllViews();
        java.util.Set<String> read = HiwearChecks.read();
        int unread = 0;
        for (HiwearAnnouncement item : shown.announcements)
            if (!read.contains(NoticePolicy.key(item))) unread++;
        StringBuilder text = new StringBuilder("本页历史公告 · 未读 ").append(unread);
        if (shown.limited) text.append("\n仅显示有限范围内的公告。");
        if (shown.announcements.isEmpty()) text.append("\n查阅范围内没有符合格式的公告。");
        else {
            HiwearAnnouncement first = shown.announcements.get(0);
            text.append("\n\n").append(first.displayTitle()).append("\n论坛作者：").append(first.authorName)
                    .append("\n").append(first.toDetailText());
        }
        body.setText(text);
        for (HiwearAnnouncement item : shown.announcements) {
            boolean seen = read.contains(NoticePolicy.key(item));
            action((seen ? "已读" : "未读")+" · "+item.displayTitle()+" · "+item.number+" · "+item.likeCount+" 赞", () -> {
                if (!visible || !hasWindowFocus() || (dialog != null && dialog.isShowing())) return;
                dialog = new NoticeDialog(this,item,false);
                dialog.setOnDismissListener(d -> { dialog = null; if (visible) render(); });
                dialog.show();
            });
            if (HiwearAccountActivity.canOpenNotice(item))
                action("查看公告附件 · "+item.number, () -> startActivity(HiwearAccountActivity.openNotice(this,item)));
        }
        int earlier = shown.earlierThrough;
        if (earlier > 0) action("加载更早公告", () -> beginLoad(earlier));
    }
}
