package com.RobinNotBad.BiliClient.activity.announcement;

import android.os.Bundle;
import android.view.MotionEvent;
import android.view.View;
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
import com.RobinNotBad.BiliClient.util.HiwearAnnouncementScope;
import com.RobinNotBad.BiliClient.util.ScreenProfile;

import java.lang.ref.WeakReference;
import java.util.List;

/** Dedicated manual announcement page. It never loads or opens another page just on lifecycle events. */
public final class HiwearAnnouncementActivity extends BaseActivity {
    private TextView loadButton;
    private TextView body;
    private LinearLayout attachmentActions;
    /** 整页公告正文的双指缩放与按钮缩放（手动公告页同样支持放大缩小）。 */
    private AnnouncementTextZoom textZoom;
    /** 本次触摸流是否已被缩放接管：用于给页面补一次 CANCEL，避免按钮卡在按下态。 */
    private boolean zoomConsuming;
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
        // The padded ScrollView can be laid out before the header/content geometry is
        // final on a forced-round phone; recompute explicitly after layout and request
        // another pass so the first composition never loses the edge padding.
        scroll.post(() -> {
            if (profile == null) return;
            // 圆屏布局（roundUi）已交给 ScreenCenterScroll 统一管理上下内缩，避免两个监听
            // 在内容/高度变化时互相覆盖导致内缩跳动。这里只兜底「物理圆屏 + 选择方屏样式」：
            // 新加的账号/附件/互动按钮同样需要尾部行程才能滚到圆内。
            if (profile.roundUi || !profile.deviceRound) return;
            scroll.setClipToPadding(false);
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
        textZoom = new AnnouncementTextZoom(body);
        attachmentActions=findViewById(R.id.hiwear_announcement_attachment_actions);
        findViewById(R.id.hiwear_announcement_account).setOnClickListener(v->
                startActivity(HiwearAccountActivity.open(this)));
        loadButton.setOnClickListener(v -> beginLoad());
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
            page.renderLoaded(response);
        });
    }

    /**
     * 展示公开公告并补齐互动能力：每条公告都有「点赞 / 查看原文」，旧公告与无附件公告也不例外；
     * 正文仍集中在 {@code hiwear_announcement_body}（保持无链接、完整行与作者行），
     * 附件入口继续保留在动作区上方，页面末尾提供整页正文字号缩放。
     */
    void renderLoaded(HiwearAnnouncementApi.Result response) {
        renderAnnouncements(response.announcements, response.limited);
    }

    /** 按已获取的公告列表渲染正文、附件入口、逐条互动按钮与页面缩放按钮。 */
    void renderAnnouncements(List<HiwearAnnouncement> source, boolean limited) {
        StringBuilder text = new StringBuilder();
        if (limited) text.append("仅显示有限范围内的近期公告。\n\n");
        List<HiwearAnnouncement> sourceList = source == null
                ? java.util.Collections.emptyList() : source;
        // 只展示适用于当前安装版本的公告。
        List<HiwearAnnouncement> installed = HiwearAnnouncementScope.filterInstalled(sourceList);
        if (installed.isEmpty()) {
            text.append(sourceList.isEmpty()
                    ? "查阅范围内没有符合格式的公告。" : "暂无适用于当前版本的公告。");
        }
        for (HiwearAnnouncement item : installed) {
            if (text.length() > 0) text.append("\n\n");
            text.append(item.displayTitle()).append("\n论坛作者：").append(item.authorName)
                    .append("\n").append(item.toDetailText());
        }
        body.setText(text);
        attachmentActions.removeAllViews();
        if (installed.isEmpty()) {
            attachmentActions.setVisibility(View.GONE);
            return;
        }
        attachmentActions.setVisibility(View.VISIBLE);
        boolean multiple = installed.size() > 1;
        for (HiwearAnnouncement item : installed) {
            if (multiple) attachmentActions.addView(createItemLabel(item));
            if (HiwearAccountActivity.canOpenNotice(item)) {
                MaterialButton action = new MaterialButton(this);
                action.setAllCaps(false);
                action.setTextSize(12);
                action.setSingleLine(false);
                action.setEllipsize(null);
                action.setText("查看公告附件 · " + item.number);
                action.setOnClickListener(v -> startActivity(HiwearAccountActivity.openNotice(this, item)));
                attachmentActions.addView(action, new LinearLayout.LayoutParams(-1, -2));
            }
            // 旧公告（仅 topicId、无附件）也在这里生成点赞与「查看原文」按钮。
            HiwearAnnouncementViews.bindActions(this, attachmentActions, item);
        }
        HiwearAnnouncementViews.bindZoomButtons(this, attachmentActions, textZoom);
    }

    /** 多条公告时为每条互动按钮补一个标题，避免分不清点赞对应哪条公告。 */
    private TextView createItemLabel(HiwearAnnouncement item) {
        TextView label = new TextView(this);
        label.setText(item.displayTitle());
        label.setTextSize(11f);
        label.setSingleLine(false);
        label.setEllipsize(null);
        int pad = Math.round(2 * getResources().getDisplayMetrics().density);
        label.setPadding(0, pad, 0, 0);
        label.setLayoutParams(new LinearLayout.LayoutParams(-1, -2));
        return label;
    }

    /** 双指捏合缩放整页公告正文；单指点击、按钮与表冠滚动照常交给页面处理。 */
    @Override
    public boolean dispatchTouchEvent(MotionEvent ev) {
        if (textZoom != null) {
            int action = ev.getActionMasked();
            if (textZoom.onTouchEvent(ev)) {
                if (!zoomConsuming) {
                    zoomConsuming = true;
                    MotionEvent cancel = MotionEvent.obtain(ev);
                    cancel.setAction(MotionEvent.ACTION_CANCEL);
                    super.dispatchTouchEvent(cancel);
                    cancel.recycle();
                }
                if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
                    zoomConsuming = false;
                }
                return true;
            }
            zoomConsuming = false;
        }
        return super.dispatchTouchEvent(ev);
    }
}
