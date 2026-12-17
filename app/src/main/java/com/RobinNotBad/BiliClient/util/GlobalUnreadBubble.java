package com.RobinNotBad.BiliClient.util;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.TextView;

import com.RobinNotBad.BiliClient.activity.message.MessageActivity;
import com.RobinNotBad.BiliClient.api.MessageApi;

import org.json.JSONObject;

/**
 * 全局「新消息」悬浮气泡（qookie 需求：全局可弹出，而非仅消息页面）。
 *
 * <p>原实现把气泡绑死在 MessageActivity 内，只有停在消息页拉到未读增长才会显示；
 * 本类把气泡的显示/移除收敛为进程级单例，任何前台 Activity 都能挂气泡：
 * <ul>
 *   <li>{@link #onAppForeground(Activity)} / {@link #onAppBackground()}：只有应用在前台才轮询；</li>
 *   <li>{@link #check(Activity)}：前台拉未读，比上次增长才弹（首包建基线不弹），带节流避免频繁请求；
 *       按账号 + 会话代次丢弃过期回包，避免切号后旧账号迟到响应污染基线；</li>
 *   <li>{@link #show(Activity, int, int, int, int)}：addContentView 挂到宿主，从屏幕正右侧滑入，
 *       6 秒自动消失，点击直达消息页 MessageActivity；</li>
 *   <li>消息页自己会弹，{@code check} 对其跳过以免重复；消息页的显示同样委托到 {@code show}。</li>
 * </ul>
 * 全局气泡有独立开关 GLOBAL_UNREAD_BUBBLE_ENABLE（默认关）；消息页原有气泡仍只看 REFIX_MSG_BUBBLE。
 */
public final class GlobalUnreadBubble {

    /** 距上次检查至少间隔，避免每次切页/轮询都发网络请求。 */
    private static final long CHECK_INTERVAL_MS = 20_000L;
    /** 气泡自动消失时长。 */
    private static final long BUBBLE_TTL_MS = 6_000L;

    private static final long NO_MID = Long.MIN_VALUE;
    private static int sLastTotal = -1;          // 进程级上次未读总数，-1=未建立基线
    private static long sLastCheckAt = 0L;
    private static volatile boolean sForeground = false;
    private static volatile long sCurrentMid = NO_MID;
    private static volatile int sSessionGeneration = 0;
    private static View sBubble;
    private static Handler sHandler;

    private GlobalUnreadBubble() { }

    /** 应用进入前台：记录状态并触发一次受节流保护的检查。 */
    public static void onAppForeground(Activity host) {
        sForeground = true;
        check(host);
    }

    /** 应用整体退到后台：停止后续轮询与回包处理；已弹出的气泡按自身 TTL 结束，不强行改动消息页。 */
    public static void onAppBackground() {
        sForeground = false;
    }

    /** 是否具备全局气泡前提（登录 + 消息提醒开 + 独立全局开关开 + 前台）。 */
    private static boolean enabled() {
        if (!sForeground) return false;
        if (SharedPreferencesUtil.getLong(SharedPreferencesUtil.mid, 0) == 0) return false;
        if (!SharedPreferencesUtil.getBoolean(SharedPreferencesUtil.MESSAGE_UPDATE_CHECK_ENABLE, true)) return false;
        return SharedPreferencesUtil.getBoolean(SharedPreferencesUtil.GLOBAL_UNREAD_BUBBLE_ENABLE, false);
    }

    /**
     * 切号/退出登录时递增会话代次并重置基线：旧账号的迟到回包带旧代次，回来后直接丢弃。
     * 返回本次检查对应的代次，调用方须原样带入异步回包的校验。
     */
    private static int syncAccountGeneration(long mid) {
        if (sCurrentMid != mid) {
            sCurrentMid = mid;
            sSessionGeneration++;
            sLastTotal = -1;
            sLastCheckAt = 0L;
        }
        return sSessionGeneration;
    }

    /** 回包是否过期（纯逻辑，供单测）：账号变了、会话代次变了、退到后台都算过期。 */
    public static boolean isStaleResponse(boolean foreground, int capturedGeneration, int currentGeneration,
                                           long capturedMid, long currentMid) {
        return !foreground || capturedGeneration != currentGeneration || capturedMid != currentMid;
    }

    /**
     * 检查未读并在增长时弹气泡。由前台 resume / 前台周期轮询调用（内部自带节流）。
     */
    public static void check(Activity host) {
        if (host == null || host.isFinishing() || host.isDestroyed()) return;
        //消息页有自己的未读链路会弹，跳过以免同一批消息弹两次
        if (host instanceof MessageActivity) return;
        if (!enabled()) return;
        final long accountMid = SharedPreferencesUtil.getLong(SharedPreferencesUtil.mid, 0);
        final int generation = syncAccountGeneration(accountMid);
        long now = SystemClock.uptimeMillis();
        if (now - sLastCheckAt < CHECK_INTERVAL_MS) return;
        sLastCheckAt = now;
        CenterThreadPool.run(() -> {
            try {
                JSONObject stats = MessageApi.getUnread();
                if (stats == null) return;
                final int reply = stats.optInt("reply", 0);
                final int like = stats.optInt("like", 0);
                final int at = stats.optInt("at", 0);
                final int total = reply + like + at;
                new Handler(Looper.getMainLooper()).post(() -> {
                    if (host.isFinishing() || host.isDestroyed()) return;
                    if (isStaleResponse(sForeground, generation, sSessionGeneration,
                            accountMid, SharedPreferencesUtil.getLong(SharedPreferencesUtil.mid, 0))) return;
                    if (sLastTotal < 0) {
                        //首次拉到的未读只建基线：冷启动/刚进前台不把历史未读误报成新消息
                        sLastTotal = total;
                        return;
                    }
                    if (total > sLastTotal) {
                        sLastTotal = total;
                        show(host, total, reply, like, at);
                    } else {
                        sLastTotal = total;
                    }
                });
            } catch (Exception ignored) {
                //弱网/接口异常：本次不提示，下次检查再试
            }
        });
    }

    /** 显示气泡（供消息页与全局检查共用）。 */
    public static synchronized void show(Activity host, int total, int reply, int like, int at) {
        if (host == null || host.isFinishing() || host.isDestroyed()) return;
        if (total <= 0) return;
        if (!SharedPreferencesUtil.getBoolean(SharedPreferencesUtil.REFIX_MSG_BUBBLE, true)) return;
        dismiss();
        try {
            TextView bubble = new TextView(host);
            bubble.setText(total + " 条新消息 · 点这里查看");
            bubble.setTextColor(Color.WHITE);
            bubble.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
            bubble.setGravity(Gravity.CENTER);
            bubble.setSingleLine(true);
            bubble.setEllipsize(android.text.TextUtils.TruncateAt.END);
            bubble.setPadding(ToolsUtil.dp2px(14), ToolsUtil.dp2px(8), ToolsUtil.dp2px(14), ToolsUtil.dp2px(8));
            GradientDrawable bg = new GradientDrawable();
            bg.setColor(0xE6262626);
            bg.setCornerRadius(ToolsUtil.dp2px(20));
            bubble.setBackground(bg);
            bubble.setOnClickListener(v -> {
                dismiss();
                //本轮：点击直达消息页面（原按未读类型跳 NoticeActivity），与入口语义一致。
                Intent intent = new Intent(host, MessageActivity.class);
                intent.addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP);
                host.startActivity(intent);
            });

            //本轮：气泡从屏幕正右侧弹出（原底部居中），垂直居中偏上，不遮底部导航。
            FrameLayout.LayoutParams params = new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ToolsUtil.dp2px(36),
                    Gravity.RIGHT | Gravity.CENTER_VERTICAL);
            params.rightMargin = 0;
            host.addContentView(bubble, params);
            sBubble = bubble;
            //从右缘滑入的弹出动画
            android.view.animation.Animation slideIn = new android.view.animation.TranslateAnimation(
                    android.view.animation.Animation.RELATIVE_TO_SELF, 1f,
                    android.view.animation.Animation.RELATIVE_TO_SELF, 0f,
                    android.view.animation.Animation.RELATIVE_TO_SELF, 0f,
                    android.view.animation.Animation.RELATIVE_TO_SELF, 0f);
            slideIn.setDuration(280L);
            bubble.startAnimation(slideIn);
            sHandler = new Handler(Looper.getMainLooper());
            sHandler.postDelayed(GlobalUnreadBubble::dismiss, BUBBLE_TTL_MS);
        } catch (Throwable t) {
            Logu.e("bubble", "全局新消息气泡显示失败：" + t);
            dismiss();
        }
    }

    /** 移除当前气泡并取消自动消失任务（Activity 销毁/消息页摘除时调用）。 */
    public static synchronized void dismiss() {
        if (sHandler != null) {
            sHandler.removeCallbacksAndMessages(null);
            sHandler = null;
        }
        if (sBubble != null) {
            ViewGroup parent = sBubble.getParent() instanceof ViewGroup ? (ViewGroup) sBubble.getParent() : null;
            if (parent != null) parent.removeView(sBubble);
            sBubble = null;
        }
    }
}
