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
import com.RobinNotBad.BiliClient.activity.message.NoticeActivity;
import com.RobinNotBad.BiliClient.api.MessageApi;

import org.json.JSONObject;

/**
 * 全局「新消息」悬浮气泡（qookie 需求：全局可弹出，而非仅消息页面）。
 *
 * <p>原实现把气泡绑死在 MessageActivity 内，只有停在消息页拉到未读增长才会显示；
 * 本类把气泡的显示/移除收敛为进程级单例，任何前台 Activity 都能挂气泡：
 * <ul>
 *   <li>{@link #check(Activity)}：后台拉未读，比上次增长才弹（首包建基线不弹），带节流避免频繁请求；</li>
 *   <li>{@link #show(Activity, int, int, int, int)}：addContentView 挂到宿主，6 秒自动消失，点击直达消息页；</li>
 *   <li>消息页自己会弹，{@code check} 对其跳过以免重复；消息页的显示同样委托到 {@code show}。</li>
 * </ul>
 * 气泡样式与文案沿用 1.4.5 的「底部低遮挡胶囊」，开关复用 REFIX_MSG_BUBBLE。
 */
public final class GlobalUnreadBubble {

    /** 距上次检查至少间隔，避免每次切页/轮询都发网络请求。 */
    private static final long CHECK_INTERVAL_MS = 20_000L;
    /** 气泡自动消失时长。 */
    private static final long BUBBLE_TTL_MS = 6_000L;

    private static int sLastTotal = -1;          // 进程级上次未读总数，-1=未建立基线
    private static long sLastCheckAt = 0L;
    private static View sBubble;
    private static Handler sHandler;

    private GlobalUnreadBubble() { }

    /** 是否具备弹气泡的前提条件（登录 + 消息提醒开 + 气泡开关开）。 */
    private static boolean enabled() {
        if (SharedPreferencesUtil.getLong(SharedPreferencesUtil.mid, 0) == 0) return false;
        if (!SharedPreferencesUtil.getBoolean(SharedPreferencesUtil.MESSAGE_UPDATE_CHECK_ENABLE, true)) return false;
        return SharedPreferencesUtil.getBoolean(SharedPreferencesUtil.REFIX_MSG_BUBBLE, true);
    }

    /**
     * 检查未读并在增长时弹气泡。供任意前台页面 resume 及全局周期轮询调用（内部自带节流）。
     */
    public static void check(Activity host) {
        if (host == null || host.isFinishing() || host.isDestroyed()) return;
        //消息页有自己的未读链路会弹，跳过以免同一批消息弹两次
        if (host instanceof MessageActivity) return;
        if (!enabled()) return;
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
                //按未读最多的那一类跳转，点开看到的正是新消息来源
                String targetType = (like >= reply && like >= at) ? "like"
                        : (at >= reply && at >= like) ? "at" : "reply";
                Intent intent = new Intent(host, NoticeActivity.class);
                intent.putExtra("type", targetType);
                host.startActivity(intent);
            });

            FrameLayout.LayoutParams params = new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ToolsUtil.dp2px(36),
                    Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
            params.bottomMargin = ToolsUtil.dp2px(24);
            host.addContentView(bubble, params);
            sBubble = bubble;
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
