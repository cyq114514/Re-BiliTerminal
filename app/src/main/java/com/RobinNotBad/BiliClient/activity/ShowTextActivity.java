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
import com.RobinNotBad.BiliClient.util.StringUtil;
import com.google.android.material.card.MaterialCardView;

import org.json.JSONException;
import org.json.JSONObject;

public class ShowTextActivity extends BaseActivity {

    /** 公告正文的双指缩放（页面内缩放）。 */
    private AnnouncementTextZoom textZoom;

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

        bindAnnouncementActions();
    }

    /** 双指捏合缩放公告正文：改字号而不是缩放整块 View，文字清晰且滚动高度正常。 */
    @Override
    public boolean dispatchTouchEvent(MotionEvent ev) {
        if (textZoom != null && textZoom.onTouchEvent(ev)) return true;
        return super.dispatchTouchEvent(ev);
    }

    /** 公告详情：正文下方依次列出点赞、查看原文与附件下载按钮。 */
    private void bindAnnouncementActions() {
        java.io.Serializable extra = getIntent().getSerializableExtra("hiwear_announcement");
        if (!(extra instanceof HiwearAnnouncement)) return;
        HiwearAnnouncement announcement = (HiwearAnnouncement) extra;
        LinearLayout root = findViewById(R.id.linearLayout);
        if (root == null) return;
        LinearLayout container = new LinearLayout(this);
        container.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.topMargin = Math.round(8 * getResources().getDisplayMetrics().density);
        root.addView(container, lp);
        HiwearAnnouncementViews.bind(this, container, announcement);
    }
}