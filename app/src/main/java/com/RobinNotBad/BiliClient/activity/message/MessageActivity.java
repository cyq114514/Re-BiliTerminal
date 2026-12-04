package com.RobinNotBad.BiliClient.activity.message;

import android.annotation.SuppressLint;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.recyclerview.widget.RecyclerView;
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout;

import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.activity.base.InstanceActivity;
import com.RobinNotBad.BiliClient.adapter.message.PrivateMsgSessionsAdapter;
import com.RobinNotBad.BiliClient.api.MessageApi;
import com.RobinNotBad.BiliClient.api.PrivateMsgApi;
import com.RobinNotBad.BiliClient.helper.TutorialHelper;
import com.RobinNotBad.BiliClient.model.PrivateMsgSession;
import com.RobinNotBad.BiliClient.model.UserInfo;
import com.RobinNotBad.BiliClient.ui.widget.recycler.CustomLinearManager;
import com.RobinNotBad.BiliClient.util.CenterThreadPool;
import com.RobinNotBad.BiliClient.util.Logu;
import com.RobinNotBad.BiliClient.util.MsgUtil;
import com.RobinNotBad.BiliClient.util.NotifyHelper;
import com.RobinNotBad.BiliClient.util.SharedPreferencesUtil;
import com.RobinNotBad.BiliClient.util.ToolsUtil;
import com.google.android.material.card.MaterialCardView;

import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;

public class MessageActivity extends InstanceActivity {
    private RecyclerView sessionsView;
    private SwipeRefreshLayout swipeRefreshLayout;
    private PrivateMsgSessionsAdapter sessionsAdapter;
    private boolean viewReady;
    private boolean firstResume = true;
    private boolean loadingSessions;
    private boolean loadingUnread;
    /** 旧版（1.3.9）消息页样式：只影响布局与未读文案，其余逻辑两版共用 */
    private boolean legacyUi;

    /** 新版入口的右上角未读红点（旧版布局不用，保持 1.3.9 的「(n未读)」文案） */
    private TextView replyBadge, likeBadge, atBadge;
    /** 底部「新消息」悬浮胶囊；同一时刻只留一个 */
    private View unreadBubble;
    private Handler bubbleHandler;
    /** 上一次拉到的未读总数：只有「比上次多」才发系统通知，避免每次刷新都提醒 */
    private int lastUnreadTotal;

    @SuppressLint({"SetTextI18n", "InflateParams"})
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        //旧版消息页样式开关保留（用户反馈）：开启则回到 1.3.9 的四张全宽卡布局与「(n未读)」文案，
        //关闭为现版的 2×2 入口网格 + 展示模式（14 大列表 / 22 小列表 / 41 小图标）。
        //入口样式由本开关和展示模式共同决定：旧版布局不参与展示模式重排。
        legacyUi = SharedPreferencesUtil.getBoolean(SharedPreferencesUtil.MSG_UI_LEGACY, false);
        asyncInflate(legacyUi ? R.layout.activity_message_legacy : R.layout.activity_message, (layoutView, resId) -> {
            SwipeRefreshLayout swipeRefreshLayout = findViewById(R.id.swipeRefreshLayout);
            this.swipeRefreshLayout = swipeRefreshLayout;
            //此前禁用下拉刷新，会话/未读只能靠重进页面更新；打开后返回消息页也能手动刷
            swipeRefreshLayout.setEnabled(true);
            swipeRefreshLayout.setOnRefreshListener(this::refreshAll);
            swipeRefreshLayout.setRefreshing(true);

            //1.4.5：按「消息页展示模式」重排入口卡（只动新版布局，旧版保持 1.3.9 原样）。
            //必须在绑定点击之前做完：重排只是把同一批入口 View 换父容器，id 不变，
            //后面的 findViewById / 未读数更新走的还是同一套逻辑。
            applyMsgLayoutMode();
            //新版不再把未读数拼进文字，改成入口右上角的红点 + 数字
            if (!legacyUi) installUnreadBadges();

            View settingBtn = findViewById(R.id.setting_btn);
            settingBtn.setOnClickListener(view -> {
                Intent intent = new Intent(this, MessageSettingsActivity.class);
                startActivity(intent);
            });

            View reply = findViewById(R.id.reply);
            reply.setOnClickListener(view -> {
                Intent intent = new Intent();
                intent.setClass(this, NoticeActivity.class);
                intent.putExtra("type", "reply");
                startActivity(intent);
                ((TextView) findViewById(R.id.reply_text)).setText("回复我的");
                setBadgeCount(replyBadge, 0);
            });

            View like = findViewById(R.id.like);
            like.setOnClickListener(view -> {
                Intent intent = new Intent();
                intent.setClass(this, NoticeActivity.class);
                intent.putExtra("type", "like");
                startActivity(intent);
                ((TextView) findViewById(R.id.like_text)).setText("收到的赞");
                setBadgeCount(likeBadge, 0);
            });

            View at = findViewById(R.id.at);
            at.setOnClickListener(view -> {
                Intent intent = new Intent();
                intent.setClass(this, NoticeActivity.class);
                intent.putExtra("type", "at");
                startActivity(intent);
                ((TextView) findViewById(R.id.at_text)).setText("@我");
                setBadgeCount(atBadge, 0);
            });

            View system = findViewById(R.id.system);
            system.setOnClickListener(view -> {
                Intent intent = new Intent();
                intent.setClass(this, NoticeActivity.class);
                intent.putExtra("type", "system");
                startActivity(intent);
            });

            sessionsView = findViewById(R.id.sessions_list);
            sessionsView.setNestedScrollingEnabled(false);

            viewReady = true;
            loadUnread();
            loadSessions();

            View scrollView = findViewById(R.id.scrollView);
            scrollView.setFocusable(true);
            scrollView.setFocusableInTouchMode(true);
            scrollView.requestFocus();

            TutorialHelper.showTutorialList(this, R.array.tutorial_message, 5);
        });
    }

    @Override
    protected void onResume() {
        super.onResume();
        //首次 onResume 由 onCreate 的 loadUnread/loadSessions 负责；
        //从私信页返回时再拉一次，会话未读徽章立即消失。
        if (firstResume) {
            firstResume = false;
            return;
        }
        if (viewReady) refreshAll();
    }

    private void refreshAll() {
        if (swipeRefreshLayout != null) swipeRefreshLayout.setRefreshing(true);
        loadUnread();
        loadSessions();
    }

    /** 顶部三个未读数；与会话列表分开请求，任何一个失败不影响另一个。 */
    private void loadUnread() {
        if (loadingUnread) return;
        loadingUnread = true;
        CenterThreadPool.run(() -> {
            JSONObject stats = null;
            Exception error = null;
            try {
                stats = MessageApi.getUnread();
            } catch (Exception e) {
                error = e;
            }
            final JSONObject finalStats = stats;
            final Exception finalError = error;
            runOnUiThread(() -> {
                loadingUnread = false;
                if (!viewReady || isFinishing() || isDestroyed()) return;
                if (finalError != null) {
                    MsgUtil.err(finalError);
                    return;
                }
                if (finalStats == null) return;
                try {
                    int replyCount = finalStats.optInt("reply", 0);
                    int likeCount = finalStats.optInt("like", 0);
                    int atCount = finalStats.optInt("at", 0);
                    applyUnreadCounts(replyCount, likeCount, atCount);
                } catch (Exception e) {
                    MsgUtil.err(e);
                }
            });
        });
    }

    /** 未读数后缀：只给旧版样式用（1.3.9 的「(n未读)」）；新版把数字放进右上角红点 */
    private String unreadSuffix(int count) {
        if (count <= 0) return "";
        return legacyUi ? ("(" + count + "未读)") : ("(" + count + ")");
    }

    /**
     * 未读数统一落地：新版写右上角红点（文字不带数字），旧版保留 1.3.9 的「(n未读)」文案。
     * 三条消息的红点与底部悬浮胶囊、系统通知都从这一次回调里分发，避免各开一套数据路径。
     */
    private void applyUnreadCounts(int reply, int like, int at) {
        TextView replyText = findViewById(R.id.reply_text);
        TextView likeText = findViewById(R.id.like_text);
        TextView atText = findViewById(R.id.at_text);
        if (legacyUi) {
            //旧版布局的卡片是全宽的，仍按 1.3.9 写法把数字拼在文字里；此时不再叠红点，避免同一数字出现两次
            if (replyText != null) replyText.setText("回复我的" + unreadSuffix(reply));
            if (likeText != null) likeText.setText("收到的赞" + unreadSuffix(like));
            if (atText != null) atText.setText("@我" + unreadSuffix(at));
        } else {
            //有红点时文字只写入口名：数字只在红点里出现一次（半屏宽格子也放得下）
            if (replyText != null) replyText.setText("回复我的");
            if (likeText != null) likeText.setText("收到的赞");
            if (atText != null) atText.setText("@我");
            setBadgeCount(replyBadge, reply);
            setBadgeCount(likeBadge, like);
            setBadgeCount(atBadge, at);
        }
        int total = reply + like + at;
        showUnreadBubble(total, reply, like, at);
        maybeNotifyNewMessages(total, reply, like);
    }

    // ---------------------------------------------------------------- 消息入口展示模式

    /**
     * 按设置重排「回复我的 / 收到的赞 / @我 / 消息设置」四个入口（1.4.5，#7/#12）。
     *
     * <p>三种模式共用同一批入口 View（id 不变），只调整父子关系、尺寸与字号：
     * <ul>
     *   <li>0 = 14 大列表：XML 原样的 2×2 卡（56dp 行高、11sp）</li>
     *   <li>1 = 22 小列表：四个入口竖排，每行 40dp，图标 + 文字 + 红点数字</li>
     *   <li>2 = 41 小图标：并成一行四格，图标在上、10sp 文字在下，高 56dp</li>
     * </ul>
     *
     * <p>旧版布局（1.3.9）是用户显式选择的原样复刻，不参与这里的重排，
     * 否则要把它四张全宽卡再拆成一行四格，等于把兼容样式也改了。
     */
    private void applyMsgLayoutMode() {
        if (legacyUi) return;
        int mode = SharedPreferencesUtil.getInt(SharedPreferencesUtil.REFIX_MSG_LAYOUT_MODE, 0);
        if (mode != 1 && mode != 2) return;
        try {
            View reply = findViewById(R.id.reply);
            View at = findViewById(R.id.at);
            View like = findViewById(R.id.like);
            View setting = findViewById(R.id.setting_btn);
            if (reply == null || at == null || like == null || setting == null) return;
            if (!(reply.getParent() instanceof LinearLayout) || !(like.getParent() instanceof LinearLayout))
                return;
            LinearLayout row1 = (LinearLayout) reply.getParent();
            LinearLayout row2 = (LinearLayout) like.getParent();
            //重排后四个入口会直接挂在竖向容器上，两个 getParent 相同 —— 已是目标结构，不必再来一遍
            if (row1 == row2) return;
            if (mode == 1) {
                applySmallListMode(row1, row2, reply, at, like, setting);
            } else {
                applySmallIconMode(row1, row2, reply, at, like, setting);
            }
        } catch (Throwable t) {
            //布局重排只影响观感，失败时保留 XML 原样（2×2），不能连累消息页启动
            Logu.e("message", "消息入口布局适配失败：" + t);
        }
    }

    /** 22 小列表：把四个入口从两行里摘出来，竖排成四行、每行 40dp */
    private void applySmallListMode(LinearLayout row1, LinearLayout row2,
                                    View reply, View at, View like, View setting) {
        LinearLayout content = (LinearLayout) row1.getParent();
        row1.removeView(reply);
        row1.removeView(at);
        row2.removeView(like);
        row2.removeView(setting);
        //拆掉 2×2 的行容器与行间分隔线；system 行默认 GONE，保留原地
        for (int i = content.getChildCount() - 1; i >= 0; i--) {
            View child = content.getChildAt(i);
            if (child == row1 || child == row2 || !(child instanceof LinearLayout))
                content.removeViewAt(i);
        }
        View[] cells = {reply, like, at, setting};
        int index = 0;
        for (int i = 0; i < cells.length; i++) {
            content.addView(cells[i], index++,
                    new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ToolsUtil.dp2px(40)));
            if (i < cells.length - 1)
                content.addView(makeEntryDivider(), index++,
                        new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ToolsUtil.dp2px(1)));
        }
        //小列表每行只有 40dp，右侧箭头会和右上角红点挤在一起；这一档只保留「图标 + 文字 + 红点」
        hideEntryArrows(content);
    }

    /** 隐藏入口右侧的小箭头（小列表/小图标这类紧凑模式下用不到） */
    private void hideEntryArrows(View root) {
        int[] ids = {R.id.reply_go, R.id.like_go, R.id.at_go, R.id.setting_go};
        for (int id : ids) {
            View go = root.findViewById(id);
            if (go != null) go.setVisibility(View.GONE);
        }
    }

    /** 41 小图标：四个入口并进第一行，格子改成「图标在上、10sp 文字在下」 */
    private void applySmallIconMode(LinearLayout row1, LinearLayout row2,
                                    View reply, View at, View like, View setting) {
        LinearLayout content = (LinearLayout) row1.getParent();
        row2.removeView(like);
        row2.removeView(setting);
        stripDividers(row1);
        //行内顺序按「回复我的 / 收到的赞 / @我 / 消息设置」：原 2×2 的阅读顺序是 上行两个、下行两个，
        //并成一行后要重排，否则会变成「回复我的 / @我 / 收到的赞 / 消息设置」
        int likeIndex = Math.min(1, row1.getChildCount());
        row1.addView(like, likeIndex,
                new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f));
        row1.addView(setting, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f));
        content.removeView(row2);
        //一行四格不需要竖分隔线；行间那条 1dp 线也一并去掉
        for (int i = content.getChildCount() - 1; i >= 0; i--) {
            if (!(content.getChildAt(i) instanceof LinearLayout)) content.removeViewAt(i);
        }
        row1.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ToolsUtil.dp2px(56)));
        styleSmallIconCell((LinearLayout) reply, R.id.reply_icon, R.id.reply_text, R.id.reply_go);
        styleSmallIconCell((LinearLayout) at, R.id.at_icon, R.id.at_text, R.id.at_go);
        styleSmallIconCell((LinearLayout) like, R.id.like_icon, R.id.like_text, R.id.like_go);
        styleSmallIconCell((LinearLayout) setting, R.id.setting_icon, R.id.setting_text, R.id.setting_go);
    }

    /** 去掉容器里的 1dp 分隔线（只认非 LinearLayout 的子 View） */
    private void stripDividers(ViewGroup group) {
        for (int i = group.getChildCount() - 1; i >= 0; i--) {
            if (!(group.getChildAt(i) instanceof LinearLayout)) group.removeViewAt(i);
        }
    }

    /** 小图标模式下的单个入口：纯图标居中（无名称），隐藏文字与右侧箭头 */
    private void styleSmallIconCell(LinearLayout cell, int iconId, int textId, int goId) {
        cell.setOrientation(LinearLayout.VERTICAL);
        cell.setGravity(Gravity.CENTER);
        cell.setPadding(ToolsUtil.dp2px(2), ToolsUtil.dp2px(2), ToolsUtil.dp2px(2), ToolsUtil.dp2px(2));
        ImageView icon = cell.findViewById(iconId);
        if (icon != null)
            icon.setLayoutParams(new LinearLayout.LayoutParams(ToolsUtil.dp2px(22), ToolsUtil.dp2px(22)));
        TextView text = cell.findViewById(textId);
        if (text != null) {
            //41 小图标模式：精简为纯图标，不再显示名称
            text.setVisibility(View.GONE);
        }
        View go = cell.findViewById(goId);
        if (go != null) go.setVisibility(View.GONE);
    }

    /** 竖向小列表临时插入的分隔线（颜色沿用卡片描边 token） */
    private View makeEntryDivider() {
        View divider = new View(this);
        divider.setBackgroundColor(getResources().getColor(R.color.card_border_new));
        return divider;
    }

    // ---------------------------------------------------------------- 未读红点

    /** 给三个消息入口各包一层 FrameLayout，把红点叠在右上角 */
    private void installUnreadBadges() {
        replyBadge = wrapCellWithBadge(R.id.reply);
        likeBadge = wrapCellWithBadge(R.id.like);
        atBadge = wrapCellWithBadge(R.id.at);
    }

    /**
     * 入口本身是 LinearLayout，没法在内部叠右上角浮层；外面套一层 FrameLayout，
     * 把原入口的 LayoutParams 原样交给这层壳，布局位置/权重完全不变。
     * 红点不可点击，点击会穿透到下面的入口（ViewGroup 会继续分发给其他子 View）。
     */
    private TextView wrapCellWithBadge(int cellId) {
        try {
            View cell = findViewById(cellId);
            if (cell == null || !(cell.getParent() instanceof ViewGroup)) return null;
            ViewGroup parent = (ViewGroup) cell.getParent();
            int index = parent.indexOfChild(cell);
            ViewGroup.LayoutParams params = cell.getLayoutParams();
            parent.removeView(cell);

            FrameLayout holder = new FrameLayout(this);
            holder.setLayoutParams(params);
            cell.setLayoutParams(new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
            holder.addView(cell);

            TextView badge = new TextView(this);
            badge.setTextColor(Color.WHITE);
            badge.setTextSize(TypedValue.COMPLEX_UNIT_SP, 9);
            badge.setGravity(Gravity.CENTER);
            badge.setIncludeFontPadding(false);
            badge.setMinWidth(ToolsUtil.dp2px(14));
            badge.setMinHeight(ToolsUtil.dp2px(14));
            badge.setPadding(ToolsUtil.dp2px(3), 0, ToolsUtil.dp2px(3), 0);
            GradientDrawable bg = new GradientDrawable();
            bg.setColor(getResources().getColor(R.color.bili_pink));
            bg.setCornerRadius(ToolsUtil.dp2px(8));
            badge.setBackground(bg);
            badge.setVisibility(View.GONE);

            FrameLayout.LayoutParams badgeParams = new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                    Gravity.TOP | Gravity.END);
            badgeParams.topMargin = ToolsUtil.dp2px(4);
            badgeParams.rightMargin = ToolsUtil.dp2px(4);
            holder.addView(badge, badgeParams);

            parent.addView(holder, index);
            return badge;
        } catch (Throwable t) {
            Logu.e("message", "未读红点装配失败：" + t);
            return null;
        }
    }

    /** 红点数字：> 99 显示 99+，未读为 0 时隐藏 */
    private void setBadgeCount(TextView badge, int count) {
        if (badge == null) return;
        if (count <= 0) {
            badge.setVisibility(View.GONE);
            return;
        }
        badge.setText(count > 99 ? "99+" : String.valueOf(count));
        badge.setVisibility(View.VISIBLE);
    }

    // ---------------------------------------------------------------- 新消息悬浮胶囊

    /**
     * 底部低遮挡胶囊（1.4.5，#8）：叠在内容树上而不是弹 Dialog，
     * 不抢焦点、不挡列表；点击直达回复页，6 秒后自动消失。
     * 宽度 wrap_content 且不超过屏宽 80%，小屏/圆屏上不会被撑到贴边。
     */
    private void showUnreadBubble(int total, int reply, int like, int at) {
        //每次未读刷新都先摘掉旧的，避免叠出多个胶囊（也让 total 归零时立刻消失）
        removeUnreadBubble();
        if (total <= 0) return;
        if (!SharedPreferencesUtil.getBoolean(SharedPreferencesUtil.REFIX_MSG_BUBBLE, true)) return;
        if (isFinishing() || isDestroyed()) return;
        try {
            TextView bubble = new TextView(this);
            bubble.setText(total + " 条新消息 · 点这里查看");
            bubble.setTextColor(Color.WHITE);
            bubble.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
            bubble.setGravity(Gravity.CENTER);
            bubble.setSingleLine(true);
            bubble.setEllipsize(TextUtils.TruncateAt.END);
            bubble.setPadding(ToolsUtil.dp2px(14), 0, ToolsUtil.dp2px(14), 0);
            GradientDrawable bg = new GradientDrawable();
            bg.setColor(0xCC262626);
            bg.setCornerRadius(ToolsUtil.dp2px(14));
            bubble.setBackground(bg);
            int maxWidth = (int) (getResources().getDisplayMetrics().widthPixels * 0.8f);
            if (maxWidth > 0) bubble.setMaxWidth(maxWidth);
            bubble.setOnClickListener(v -> {
                removeUnreadBubble();
                //按未读最多的那一类跳转（之前写死 reply，点胶囊看到的未必是新消息来源）
                String targetType = (like >= reply && like >= at) ? "like"
                        : (at >= reply && at >= like) ? "at" : "reply";
                Intent intent = new Intent();
                intent.setClass(this, NoticeActivity.class);
                intent.putExtra("type", targetType);
                startActivity(intent);
            });

            FrameLayout.LayoutParams params = new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ToolsUtil.dp2px(36),
                    Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
            params.bottomMargin = ToolsUtil.dp2px(24);
            //addContentView 挂在 android.R.id.content 上：跟着「界面边距/圆屏内缩」走，不会掉进圆屏下巴
            addContentView(bubble, params);
            unreadBubble = bubble;

            bubbleHandler = new Handler(Looper.getMainLooper());
            bubbleHandler.postDelayed(this::removeUnreadBubble, 6000);
        } catch (Throwable t) {
            Logu.e("message", "新消息悬浮胶囊显示失败：" + t);
        }
    }

    private void removeUnreadBubble() {
        if (bubbleHandler != null) {
            bubbleHandler.removeCallbacksAndMessages(null);
            bubbleHandler = null;
        }
        if (unreadBubble != null) {
            ViewGroup parent = unreadBubble.getParent() instanceof ViewGroup
                    ? (ViewGroup) unreadBubble.getParent() : null;
            if (parent != null) parent.removeView(unreadBubble);
            unreadBubble = null;
        }
    }

    // ---------------------------------------------------------------- 系统通知

    /**
     * 未读比上次多时发一条系统通知（#20）。
     * 只在「增加」时发：下拉刷新/返回消息页都会重拉未读，不比较的话通知会反复弹。
     * 是否真的发由 {@link NotifyHelper} 再按开关与通知权限把关。
     */
    private void maybeNotifyNewMessages(int total, int reply, int like) {
        boolean grew = total > lastUnreadTotal;
        lastUnreadTotal = total;
        if (!grew || total <= 0) return;
        NotifyHelper.notifyMessage(this, "B 站有新消息",
                "回复 " + reply + " 条 / 赞 " + like + " 条");
    }

    @Override
    protected void onDestroy() {
        //Handler 里挂着本页引用，页面销毁要主动摘掉，别让胶囊的延时任务白等 6 秒
        removeUnreadBubble();
        super.onDestroy();
    }

    /**
     * 拉取会话列表并刷新界面。置顶/删除会话后由适配器回调再次调用（服务端才是唯一真相）。
     * <p>排序：置顶优先（置顶时间晚的靠前）→ 未读优先 → 维持服务端原序。原先只按「未读优先」排，
     * 置顶但没未读的会话会被挤到未读会话后面，表现为「点了置顶、提示已置顶，位置却没变」。
     * Collections.sort 是稳定排序，同档内不打乱服务端给出的时间顺序。
     *
     * <p>刷新时复用已有 adapter（原地 submit），不重建 RecyclerView：从私信页返回时
     * 会话列表不会跳回顶部。并发请求由 loadingSessions 挡掉，避免 onCreate 与 onResume 双发。
     */
    private void loadSessions() {
        if (loadingSessions) return;
        loadingSessions = true;
        CenterThreadPool.run(() -> {
            try {
                ArrayList<PrivateMsgSession> sessionsList = PrivateMsgApi.getNewSessionsList(0, 20, 0, "web");
                //如果新接口返回为空，回退到旧接口
                if (sessionsList.isEmpty()) {
                    sessionsList = PrivateMsgApi.getSessionsList(20);
                }
                Collections.sort(sessionsList, (o1, o2) -> {
                    if (o1.isTop() != o2.isTop()) return o1.isTop() ? -1 : 1;
                    if (o1.isTop() && o1.topTs != o2.topTs) return o1.topTs > o2.topTs ? -1 : 1;
                    boolean o1Unread = o1.unread > 0;
                    boolean o2Unread = o2.unread > 0;
                    if (o1Unread != o2Unread) return o1Unread ? -1 : 1;
                    return 0;
                });
                //使用 session 自带的信息 + 批量用户查询兜底
                ArrayList<Long> uidList = new ArrayList<>();
                for (PrivateMsgSession item : sessionsList) {
                    uidList.add(item.talkerUid);
                }
                HashMap<Long, UserInfo> userMap = new HashMap<>();
                try {
                    if (!uidList.isEmpty()) {
                        userMap = PrivateMsgApi.getUsersInfo(uidList);
                    }
                } catch (Exception ignored) {}

                final ArrayList<PrivateMsgSession> finalSessions = sessionsList;
                final HashMap<Long, UserInfo> finalUsers = userMap;
                //私信未读增长时发系统通知（1.4.4fix #17）：进入消息页拉到会话后比较基线
                int privateUnread = 0;
                for (PrivateMsgSession s : sessionsList) if (s != null) privateUnread += s.unread;
                final int finalPrivateUnread = privateUnread;
                runOnUiThread(() -> {
                    int lastPm = SharedPreferencesUtil.getInt("private_msg_last_notified", 0);
                    if (finalPrivateUnread > lastPm) {
                        NotifyHelper.notifyMessage(this, "B 站有新私信",
                                finalPrivateUnread + " 条未读私信，点此查看");
                        SharedPreferencesUtil.putInt("private_msg_last_notified", finalPrivateUnread);
                    }
                    loadingSessions = false;
                    if (swipeRefreshLayout != null) swipeRefreshLayout.setRefreshing(false);
                    if (!viewReady || isFinishing() || isDestroyed()) return;
                    if (sessionsAdapter == null) {
                        sessionsAdapter = new PrivateMsgSessionsAdapter(this, finalSessions, finalUsers);
                        sessionsAdapter.setOnSessionsChanged(this::loadSessions);
                        sessionsView.setLayoutManager(new CustomLinearManager(this));
                        sessionsView.setAdapter(sessionsAdapter);
                    } else {
                        sessionsAdapter.submit(finalSessions, finalUsers);
                    }
                    SharedPreferencesUtil.putInt(SharedPreferencesUtil.MESSAGE_UPDATE_NUM, 0);
                });
            } catch (Exception e) {
                runOnUiThread(() -> {
                    loadingSessions = false;
                    if (swipeRefreshLayout != null) swipeRefreshLayout.setRefreshing(false);
                    if (viewReady && !isFinishing() && !isDestroyed()) MsgUtil.err(e);
                });
            }
        });
    }
}
