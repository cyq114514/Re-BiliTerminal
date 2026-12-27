package com.RobinNotBad.BiliClient.activity;

import android.annotation.SuppressLint;
import android.content.Intent;
import android.os.Bundle;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.TextPaint;
import android.text.style.ClickableSpan;
import android.text.style.ForegroundColorSpan;
import android.view.MotionEvent;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.activity.announcement.AnnouncementTextZoom;
import com.RobinNotBad.BiliClient.activity.announcement.HiwearAnnouncementViews;
import com.RobinNotBad.BiliClient.activity.base.BaseActivity;
import com.RobinNotBad.BiliClient.model.HiwearAnnouncement;
import com.RobinNotBad.BiliClient.ui.theme.ThemeManager;
import com.RobinNotBad.BiliClient.ui.widget.recycler.ScreenCenterScroll;
import com.RobinNotBad.BiliClient.util.SharedPreferencesUtil;
import com.RobinNotBad.BiliClient.util.StringUtil;
import com.google.android.material.button.MaterialButton;

import java.util.Timer;
import java.util.TimerTask;

public class DialogActivity extends BaseActivity {

    int wait_time = 0;
    private Timer waitTimer;
    /** 一次性提示的已展示标记：只在 Activity 真正可见后写入，避免"没弹却已读"。 */
    private String markShownKey;
    /** 公告正文的双指缩放（页面内缩放）。 */
    private AnnouncementTextZoom textZoom;
    /** 本次触摸流是否已被缩放接管：用于给页面补一次 CANCEL，避免按钮卡在按下态。 */
    private boolean zoomConsuming;
    /** 公告弹窗携带的公告；真正可见（onStart）后才写已读，避免启动失败也标已读。 */
    private HiwearAnnouncement announcement;

    @SuppressLint("MissingInflatedId")
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_dialog);

        MaterialButton close_btn = findViewById(R.id.close_btn);

        Intent intent = getIntent();
        markShownKey = intent.getStringExtra("mark_shown_key");

        TextView titleView = findViewById(R.id.tip_title);
        TextView contentView = findViewById(R.id.content);
        java.io.Serializable announcementExtra = intent.getSerializableExtra("hiwear_announcement");
        if (announcementExtra instanceof HiwearAnnouncement) announcement = (HiwearAnnouncement) announcementExtra;

        if (announcement != null) {
            // 公告标题在页面正文区完整换行显示，不因标题栏单行/两行截断而显示不全。
            String title = announcement.title == null ? "" : announcement.title.trim();
            titleView.setText(title.isEmpty() ? "公告" : title);
            titleView.setMaxLines(Integer.MAX_VALUE);
            titleView.setEllipsize(null);
            contentView.setText(com.RobinNotBad.BiliClient.activity.announcement
                    .HiwearAnnouncementDetailText.format(announcement));
        } else {
            titleView.setText(intent.getStringExtra("title"));
            String content = intent.getStringExtra("content");
            String whyContent = intent.getStringExtra("why_content");
            //可选的「为什么会这样」：正文末尾追加可点击链接，点击后把正文切换成原因说明，再点可切回。
            //仅用于需要额外解释的弹窗；不传 why_content 时行为与原来完全一致。
            if (whyContent != null && !whyContent.isEmpty() && content != null) {
                contentView.setText(buildWhyLink(content, whyContent, true));
                contentView.setOnTouchListener(StringUtil.CLICKABLE_SPAN_TOUCH_LISTENER);
            } else {
                contentView.setText(content);
            }
        }

        textZoom = new AnnouncementTextZoom(contentView);
        bindAnnouncementActions(intent);
        // 与列表/文本详情页一致的上下内缩：首尾内容可滚进圆屏安全区
        View dialogScroll = findViewById(R.id.dialog_scroll);
        if (dialogScroll instanceof android.view.ViewGroup) {
            ScreenCenterScroll.applyDetailScrollView((android.view.ViewGroup) dialogScroll);
        }

        if (intent.getIntExtra("wait_time", -1) > 0) {
            close_btn.setEnabled(false);
            wait_time = intent.getIntExtra("wait_time", 0);
            waitTimer = new Timer();
            Timer timer = waitTimer;
            timer.scheduleAtFixedRate(new TimerTask() {
                @SuppressLint("SetTextI18n")
                @Override
                public void run() {
                    runOnUiThread(() -> {
                        if (wait_time-- > 0) {
                            close_btn.setText("知道了(" + wait_time + "s)");
                            close_btn.setEnabled(false);
                        } else {
                            close_btn.setText("知道了");
                            close_btn.setEnabled(true);
                            timer.cancel();
                        }
                    });
                }
            }, 0, 1000);
        } else close_btn.setEnabled(true);
        close_btn.setOnClickListener(view -> finish());
    }

    /** 公告弹窗：正文下方依次列出点赞、查看原文与附件下载按钮。 */
    private void bindAnnouncementActions(Intent intent) {
        if (announcement == null) return;
        LinearLayout container = findViewById(R.id.attachment_container);
        if (container == null) return;
        HiwearAnnouncementViews.bind(this, container, announcement, textZoom);
    }

    /**
     * 在正文后拼接「为什么会这样」/「返回正文」的可点击链接。
     * showReason=true 时正文是简短说明、链接指向原因；false 时正文是原因、链接指回简短说明。
     */
    private CharSequence buildWhyLink(String body, final String reason, final boolean showReason) {
        final String linkText = getString(showReason ? R.string.folded_reply_hint_why : R.string.folded_reply_hint_back);
        SpannableStringBuilder sb = new SpannableStringBuilder();
        sb.append(showReason ? body : reason).append("\n\n");
        int start = sb.length();
        sb.append(linkText);
        int color = ThemeManager.getPrimary();
        sb.setSpan(new ForegroundColorSpan(color), start, sb.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        sb.setSpan(new ClickableSpan() {
            @Override
            public void onClick(View widget) {
                TextView tv = findViewById(R.id.content);
                if (tv != null) {
                    tv.setText(buildWhyLink(body, reason, !showReason));
                }
            }

            @Override
            public void updateDrawState(TextPaint ds) {
                super.updateDrawState(ds);
                ds.setUnderlineText(false);
            }
        }, start, sb.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        return sb;
    }

    @Override
    protected void onStart() {
        super.onStart();
        //Activity 已进入可见状态才算真正弹出；启动回调里宿主提前销毁时不会走到这里。
        if (markShownKey != null && !markShownKey.isEmpty()) {
            SharedPreferencesUtil.putBoolean(markShownKey, true);
            markShownKey = null;
        }
        if (announcement != null) {
            //公告弹窗真正展示给用户后才标已读；滚木公告不显示已读状态，也不写已读
            com.RobinNotBad.BiliClient.util.HiwearAnnouncementManager.markReadIfEligible(announcement);
        }
    }

    /** 双指捏合缩放公告正文；单指点击、按钮和滚动照常交给页面处理。 */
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

    @Override
    public void onBackPressed() {
    }

    @Override
    protected void onDestroy() {
        //倒计时用的 Timer 此前只在倒数完才 cancel：页面被提前关闭时仍会 post 一轮 runOnUiThread（批次8）
        if (waitTimer != null) waitTimer.cancel();
        super.onDestroy();
    }
}