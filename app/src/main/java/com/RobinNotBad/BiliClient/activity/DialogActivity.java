package com.RobinNotBad.BiliClient.activity;

import android.annotation.SuppressLint;
import android.content.Intent;
import android.os.Bundle;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.TextPaint;
import android.text.style.ClickableSpan;
import android.text.style.ForegroundColorSpan;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.activity.announcement.HiwearAttachmentViews;
import com.RobinNotBad.BiliClient.activity.base.BaseActivity;
import com.RobinNotBad.BiliClient.ui.theme.ThemeManager;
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

    @SuppressLint("MissingInflatedId")
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_dialog);

        MaterialButton close_btn = findViewById(R.id.close_btn);

        Intent intent = getIntent();
        markShownKey = intent.getStringExtra("mark_shown_key");

        ((TextView) findViewById(R.id.tip_title)).setText(intent.getStringExtra("title"));
        TextView contentView = findViewById(R.id.content);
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

        bindAnnouncementAttachments(intent);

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

    /** 公告弹窗附带附件时，在正文下方列出可点击的下载按钮。 */
    @SuppressWarnings("unchecked")
    private void bindAnnouncementAttachments(Intent intent) {
        java.io.Serializable extra = intent.getSerializableExtra("hiwear_attachments");
        if (!(extra instanceof java.util.ArrayList)) return;
        java.util.ArrayList<com.RobinNotBad.BiliClient.model.HiwearAnnouncement.Attachment> attachments;
        try {
            attachments = (java.util.ArrayList<com.RobinNotBad.BiliClient.model.HiwearAnnouncement.Attachment>) extra;
        } catch (ClassCastException e) {
            return;
        }
        if (attachments.isEmpty()) return;
        LinearLayout container = findViewById(R.id.attachment_container);
        if (container == null) return;
        HiwearAttachmentViews.bind(this, container, attachments);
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