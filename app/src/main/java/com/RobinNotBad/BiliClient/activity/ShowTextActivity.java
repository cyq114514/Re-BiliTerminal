package com.RobinNotBad.BiliClient.activity;

import android.annotation.SuppressLint;
import android.content.Intent;
import android.os.Bundle;
import android.view.MotionEvent;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.RobinNotBad.BiliClient.BiliTerminal;
import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.activity.announcement.AnnouncementTextZoom;
import com.RobinNotBad.BiliClient.activity.announcement.HiwearAnnouncementViews;
import com.RobinNotBad.BiliClient.activity.base.BaseActivity;
import com.RobinNotBad.BiliClient.model.HiwearAnnouncement;
import com.RobinNotBad.BiliClient.ui.widget.recycler.ScreenCenterScroll;
import com.RobinNotBad.BiliClient.util.StringUtil;
import com.google.android.material.card.MaterialCardView;

import org.json.JSONException;
import org.json.JSONObject;

public class ShowTextActivity extends BaseActivity {

    /** 公告正文的双指缩放（页面内缩放）。 */
    private AnnouncementTextZoom textZoom;
    /** 本次触摸流是否已被缩放接管：用于给页面补一次 CANCEL，避免按钮/列表卡在按下态。 */
    private boolean zoomConsuming;
    /** 公告详情的公告对象：真正可见（onStart）后才写已读。 */
    private HiwearAnnouncement announcement;

    @SuppressLint("MissingInflatedId")
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_simple_text);

        Intent intent = getIntent();
        String content = intent.getStringExtra("content");

        TextView pagename = findViewById(R.id.pageName);
        pagename.setText(intent.getStringExtra("title"));


        TextView textView = findViewById(R.id.textView);

        if (content != null) {
            content = content.replace("[extra_insert]", "<extra_insert>");
            int extra_start = content.indexOf("<extra_insert>");
            if (extra_start != -1) {
                try {
                    JSONObject jsonObject = new JSONObject(content.substring(extra_start + 14));
                    if (jsonObject.getString("type").equals("video")) {
                        View videoCard = View.inflate(this, R.layout.cell_message_reply, findViewById(R.id.linearLayout));
                        MaterialCardView cardView = videoCard.findViewById(R.id.cardView);
                        cardView.setOnClickListener((view) -> BiliTerminal.jumpToVideo(this, jsonObject.optString("content")));
                        TextView title_video = videoCard.findViewById(R.id.content);
                        title_video.setText(jsonObject.optString("title"));
                        content = content.substring(0, extra_start);
                    } else {
                        content = content + "\n文本中存在无法识别的附加信息，请更新版本查看";
                    }
                } catch (JSONException e) {
                    content = content + "\n文本中存在无法识别的附加信息，请更新版本查看";
                }
            }
        }
        if (intent.getData() != null) {
            content = intent.getData().toString();
        }

        textView.setText(content);
        StringUtil.setCopy(textView);
        textZoom = new AnnouncementTextZoom(textView);
        // 与列表页一致的上下内缩：首尾内容可滚进圆屏安全区，末行按钮不被边缘裁掉
        View detailScroll = findViewById(R.id.detail_scroll);
        if (detailScroll instanceof android.view.ViewGroup) {
            ScreenCenterScroll.applyDetailScrollView((android.view.ViewGroup) detailScroll);
        }

        bindAnnouncementActions();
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

    /** 公告详情：正文下方依次列出点赞、查看原文与附件下载按钮。 */
    private void bindAnnouncementActions() {
        java.io.Serializable extra = getIntent().getSerializableExtra("hiwear_announcement");
        if (!(extra instanceof HiwearAnnouncement)) return;
        announcement = (HiwearAnnouncement) extra;
        LinearLayout root = findViewById(R.id.linearLayout);
        if (root == null) return;
        LinearLayout container = new LinearLayout(this);
        container.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.topMargin = Math.round(8 * getResources().getDisplayMetrics().density);
        root.addView(container, lp);
        HiwearAnnouncementViews.bind(this, container, announcement, textZoom);
    }

    @Override
    protected void onStart() {
        super.onStart();
        if (announcement != null) {
            // 详情页真正可见后才标已读；启动失败/被系统拦截时不会走到这里
            com.RobinNotBad.BiliClient.util.HiwearAnnouncementManager.markRead(announcement);
        }
    }
}