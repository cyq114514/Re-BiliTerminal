package com.RobinNotBad.BiliClient.activity;

import android.annotation.SuppressLint;
import android.content.Intent;
import android.graphics.Typeface;
import android.os.Bundle;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.RobinNotBad.BiliClient.BiliTerminal;
import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.activity.announcement.AnnouncementTextZoom;
import com.RobinNotBad.BiliClient.activity.announcement.HiwearAnnouncementDetailText;
import com.RobinNotBad.BiliClient.activity.announcement.HiwearAnnouncementViews;
import com.RobinNotBad.BiliClient.activity.base.BaseActivity;
import com.RobinNotBad.BiliClient.model.HiwearAnnouncement;
import com.RobinNotBad.BiliClient.ui.widget.recycler.ScreenCenterScroll;
import com.RobinNotBad.BiliClient.util.HiwearAnnouncementManager;
import com.RobinNotBad.BiliClient.util.StringUtil;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.card.MaterialCardView;

import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;

public class ShowTextActivity extends BaseActivity {

    /** 公告正文的双指缩放（页面内缩放）。 */
    private AnnouncementTextZoom textZoom;
    /** 本次触摸流是否已被缩放接管：用于给页面补一次 CANCEL，避免按钮/列表卡在按下态。 */
    private boolean zoomConsuming;
    /** 公告详情的当前公告：真正可见（onStart）后才写已读。 */
    private HiwearAnnouncement announcement;
    /** 公告详情页的正文 TextView 与动作区（公告模式下由本页动态绑定）。 */
    private TextView contentView;
    private TextView announcementTitleView;
    private LinearLayout announcementActions;
    private MaterialButton previousButton;
    private MaterialButton nextButton;
    /** 公告模式下可左右翻阅的公告列表与当前下标（单条公告时列表长度为 1）。 */
    private ArrayList<HiwearAnnouncement> announcementList;
    private int announcementIndex;
    private boolean started;

    @SuppressLint("MissingInflatedId")
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_simple_text);

        Intent intent = getIntent();
        TextView pagename = findViewById(R.id.pageName);
        TextView textView = findViewById(R.id.textView);
        contentView = textView;
        String extraTitle = intent.getStringExtra("title");
        pagename.setText(extraTitle);

        textZoom = new AnnouncementTextZoom(contentView);
        java.io.Serializable extra = intent.getSerializableExtra("hiwear_announcement");
        if (extra instanceof HiwearAnnouncement) {
            setupAnnouncementMode((HiwearAnnouncement) extra, intent);
        } else {
            bindPlainText(intent, textView);
        }
        // 与列表页一致的上下内缩：首尾内容可滚进圆屏安全区，末行按钮不被边缘裁掉
        View detailScroll = findViewById(R.id.detail_scroll);
        if (detailScroll instanceof ViewGroup) {
            ScreenCenterScroll.applyDetailScrollView((ViewGroup) detailScroll);
        }
    }

    /** 普通文本详情：保持原有内容解析逻辑不变。 */
    private void bindPlainText(Intent intent, TextView textView) {
        String content = intent.getStringExtra("content");
        if (content != null) {
            content = content.replace("[extra_insert]", "<extra_insert>");
            int extraStart = content.indexOf("<extra_insert>");
            if (extraStart != -1) {
                try {
                    JSONObject jsonObject = new JSONObject(content.substring(extraStart + 14));
                    if (jsonObject.getString("type").equals("video")) {
                        View videoCard = View.inflate(this, R.layout.cell_message_reply, findViewById(R.id.linearLayout));
                        MaterialCardView cardView = videoCard.findViewById(R.id.cardView);
                        cardView.setOnClickListener((view) -> BiliTerminal.jumpToVideo(this, jsonObject.optString("content")));
                        TextView titleVideo = videoCard.findViewById(R.id.content);
                        titleVideo.setText(jsonObject.optString("title"));
                        content = content.substring(0, extraStart);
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
    }

    /**
     * 公告详情：标题放在正文页内（不塞顶栏，长标题也能完整换行显示），
     * 类型行居中，正文下方是附件/点赞/查看原文动作区与左右翻页按钮。
     */
    private void setupAnnouncementMode(HiwearAnnouncement initial, Intent intent) {
        announcement = initial;
        announcementIndex = 0;
        announcementList = new ArrayList<>();
        java.io.Serializable serialized = intent.getSerializableExtra("hiwear_announcement_list");
        if (serialized instanceof ArrayList) {
            @SuppressWarnings("unchecked")
            ArrayList<HiwearAnnouncement> supplied = (ArrayList<HiwearAnnouncement>) serialized;
            for (HiwearAnnouncement item : supplied) {
                if (item != null) announcementList.add(item);
            }
            int requested = intent.getIntExtra("hiwear_announcement_index", 0);
            if (requested >= 0 && requested < announcementList.size()
                    && announcementList.get(requested) == initial) {
                announcementIndex = requested;
            } else {
                int found = announcementList.indexOf(initial);
                if (found >= 0) announcementIndex = found;
                else announcementList.add(0, initial);
            }
        } else {
            announcementList.add(initial);
        }

        setPageName("公告");
        LinearLayout root = findViewById(R.id.linearLayout);
        if (root != null) {
            TextView title = new TextView(this);
            title.setGravity(Gravity.CENTER);
            title.setTextSize(15f);
            title.setTypeface(Typeface.DEFAULT_BOLD);
            title.setTextColor(TextViewColor.of(contentView));
            title.setSingleLine(false);
            title.setEllipsize(null);
            LinearLayout.LayoutParams titleLp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            titleLp.bottomMargin = Math.round(2 * getResources().getDisplayMetrics().density);
            root.addView(title, 0, titleLp);
            announcementTitleView = title;
        }

        if (root != null) {
            announcementActions = new LinearLayout(this);
            announcementActions.setOrientation(LinearLayout.VERTICAL);
            LinearLayout.LayoutParams actionLp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            actionLp.topMargin = Math.round(6 * getResources().getDisplayMetrics().density);
            root.addView(announcementActions, actionLp);

            if (announcementList.size() > 1) {
                LinearLayout pager = new LinearLayout(this);
                pager.setOrientation(LinearLayout.HORIZONTAL);
                LinearLayout.LayoutParams pagerLp = new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
                pagerLp.topMargin = Math.round(4 * getResources().getDisplayMetrics().density);
                previousButton = createPagerButton("上一条");
                previousButton.setOnClickListener(v -> turnPage(-1));
                LinearLayout.LayoutParams leftLp = new LinearLayout.LayoutParams(
                        0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
                leftLp.setMarginEnd(Math.round(3 * getResources().getDisplayMetrics().density));
                pager.addView(previousButton, leftLp);
                nextButton = createPagerButton("下一条");
                nextButton.setOnClickListener(v -> turnPage(1));
                pager.addView(nextButton, new LinearLayout.LayoutParams(
                        0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
                root.addView(pager, pagerLp);
            }
        }
        renderAnnouncement(false);
    }

    private MaterialButton createPagerButton(String label) {
        MaterialButton button = new MaterialButton(this);
        button.setAllCaps(false);
        button.setTextSize(12f);
        button.setText(label);
        button.setMinWidth(0);
        button.setInsetTop(0);
        button.setInsetBottom(0);
        button.setMinHeight(Math.round(36 * getResources().getDisplayMetrics().density));
        return button;
    }

    private void turnPage(int delta) {
        if (announcementList == null) return;
        int next = announcementIndex + delta;
        if (next < 0 || next >= announcementList.size()) return;
        announcementIndex = next;
        renderAnnouncement(true);
    }

    private void renderAnnouncement(boolean markRead) {
        if (announcementList == null || announcementIndex < 0
                || announcementIndex >= announcementList.size()) return;
        announcement = announcementList.get(announcementIndex);
        if (announcement == null) return;
        if (announcementTitleView != null) {
            announcementTitleView.setText(announcement.title == null || announcement.title.trim().isEmpty()
                    ? "公告" : announcement.title.trim());
        }
        if (contentView != null) {
            contentView.setText(HiwearAnnouncementDetailText.format(announcement));
        }
        if (announcementActions != null) {
            HiwearAnnouncementViews.bind(this, announcementActions, announcement, textZoom);
        }
        if (previousButton != null) previousButton.setEnabled(announcementIndex > 0);
        if (nextButton != null) nextButton.setEnabled(announcementIndex < announcementList.size() - 1);
        View scroll = findViewById(R.id.detail_scroll);
        if (scroll != null) scroll.scrollTo(0, 0);
        if (markRead || started) HiwearAnnouncementManager.markReadIfEligible(announcement);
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
    protected void onStart() {
        super.onStart();
        started = true;
        if (announcement != null) {
            // 详情页真正可见后才标已读；滚木公告不写已读
            HiwearAnnouncementManager.markReadIfEligible(announcement);
        }
    }

    @Override
    protected void onStop() {
        started = false;
        super.onStop();
    }

    /** 取一个已有 TextView 的文字色，避免写死颜色。 */
    private static final class TextViewColor {
        static int of(TextView view) {
            return view == null ? android.graphics.Color.WHITE : view.getCurrentTextColor();
        }
    }
}