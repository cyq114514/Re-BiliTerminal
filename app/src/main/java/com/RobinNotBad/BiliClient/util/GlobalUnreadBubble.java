package com.RobinNotBad.BiliClient.util;

import android.app.Activity;
import android.content.Intent;
import android.content.SharedPreferences;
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

import java.lang.ref.WeakReference;

/**
 * 前台全局未读提醒（独立开关，默认关闭）；消息页继续使用原有页内提醒。
 * 除后台读取服务器之外，宿主、调度与展示状态只在主线程更新。
 */
public final class GlobalUnreadBubble {

    private static final long CHECK_INTERVAL_MS = 20_000L;
    private static final long POLL_INTERVAL_MS = 60_000L;
    private static final long BUBBLE_TTL_MS = 6_000L;
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final Runnable POLL = GlobalUnreadBubble::poll;
    private static final GlobalUnreadState STATE = new GlobalUnreadState();

    // SharedPreferences 持弱引用，因此这里持有 listener；仅注册一次，跟随进程。
    private static final SharedPreferences.OnSharedPreferenceChangeListener PREFS_LISTENER = (prefs, key) -> {
        if (SharedPreferencesUtil.mid.equals(key)
                || SharedPreferencesUtil.MESSAGE_UPDATE_CHECK_ENABLE.equals(key)
                || SharedPreferencesUtil.REFIX_MSG_BUBBLE.equals(key)
                || SharedPreferencesUtil.GLOBAL_UNREAD_BUBBLE.equals(key)) {
            MAIN.post(GlobalUnreadBubble::refreshSettings);
        }
    };
    private static WeakReference<Activity> resumedHost = new WeakReference<>(null);
    private static WeakReference<Activity> bubbleHost = new WeakReference<>(null);
    private static View sBubble;
    private static Handler sHandler;

    private GlobalUnreadBubble() { }

    public static void install() {
        SharedPreferencesUtil.getSharedPreferences().registerOnSharedPreferenceChangeListener(PREFS_LISTENER);
    }

    public static void onHostResumed(Activity host) {
        if (resumedHost.get() != host) {
            STATE.invalidateHost();
            resumedHost = new WeakReference<>(host);
        }
        schedule(0);
    }

    public static void onHostPaused(Activity host) {
        dismiss(host);
        if (resumedHost.get() != host) return;
        STATE.invalidateHost();
        resumedHost = new WeakReference<>(null);
        MAIN.removeCallbacks(POLL);
    }

    private static boolean globalEnabled() {
        return SharedPreferencesUtil.getBoolean(SharedPreferencesUtil.GLOBAL_UNREAD_BUBBLE, false)
                && SharedPreferencesUtil.getBoolean(SharedPreferencesUtil.MESSAGE_UPDATE_CHECK_ENABLE, true)
                && SharedPreferencesUtil.getBoolean(SharedPreferencesUtil.REFIX_MSG_BUBBLE, true);
    }

    private static boolean usable(Activity host) {
        return host != null && !host.isFinishing() && !host.isDestroyed();
    }

    private static boolean eligible(Activity host) {
        return usable(host) && !(host instanceof MessageActivity) && globalEnabled()
                && SharedPreferencesUtil.getLong(SharedPreferencesUtil.mid, 0) > 0;
    }

    private static void refreshSettings() {
        STATE.reset();
        Activity owner = bubbleHost.get();
        if (!(owner instanceof MessageActivity)) dismiss();
        schedule(0);
    }

    private static void schedule(long delay) {
        MAIN.removeCallbacks(POLL);
        if (eligible(resumedHost.get())) MAIN.postDelayed(POLL, delay);
    }

    private static void poll() {
        Activity host = resumedHost.get();
        if (!eligible(host)) return;

        long generation = NetWorkUtil.getAccountGeneration();
        long uid = SharedPreferencesUtil.getLong(SharedPreferencesUtil.mid, 0);
        if (generation != NetWorkUtil.getAccountGeneration() || uid <= 0) {
            schedule(CHECK_INTERVAL_MS);
            return;
        }
        long now = SystemClock.uptimeMillis();
        GlobalUnreadState.Ticket ticket = STATE.begin(uid, generation, now, CHECK_INTERVAL_MS);
        // 短暂切页不重置节流，且仍在途的请求结束前绝不重复发请求。
        schedule(ticket == null ? CHECK_INTERVAL_MS : POLL_INTERVAL_MS);
        if (ticket == null) return;

        CenterThreadPool.run(() -> {
            JSONObject stats = null;
            try {
                // 已排队但还没发出的请求在退后台、切页、切账号或关闭时直接丢弃。
                if (STATE.isCurrent(ticket) && sameAccount(ticket) && globalEnabled()) {
                    stats = MessageApi.getUnread();
                }
            } catch (Exception ignored) {
                // 弱网/接口异常不更新基线，下一轮再试。
            } finally {
                final JSONObject reply = stats;
                MAIN.post(() -> finish(ticket, reply));
            }
        });
    }

    private static boolean sameAccount(GlobalUnreadState.Ticket ticket) {
        return ticket.generation == NetWorkUtil.getAccountGeneration()
                && ticket.uid == SharedPreferencesUtil.getLong(SharedPreferencesUtil.mid, 0);
    }

    private static void finish(GlobalUnreadState.Ticket ticket, JSONObject stats) {
        Activity host = resumedHost.get();
        int reply = stats == null ? 0 : Math.max(0, stats.optInt("reply", 0));
        int like = stats == null ? 0 : Math.max(0, stats.optInt("like", 0));
        int at = stats == null ? 0 : Math.max(0, stats.optInt("at", 0));
        int total = (int) Math.min(Integer.MAX_VALUE, (long) reply + like + at);
        if (STATE.finish(ticket, stats != null && eligible(host) && sameAccount(ticket), total)) {
            show(host, total, reply, like, at);
        }
    }

    /** 显示气泡（供消息页与全局检查共用）。 */
    public static synchronized void show(Activity host, int total, int reply, int like, int at) {
        if (!usable(host) || resumedHost.get() != host) return;
        if (total <= 0) return;
        if (!SharedPreferencesUtil.getBoolean(SharedPreferencesUtil.REFIX_MSG_BUBBLE, true)) return;
        dismiss();
        final long bubbleGeneration = NetWorkUtil.getAccountGeneration();
        final long bubbleUid = SharedPreferencesUtil.getLong(SharedPreferencesUtil.mid, 0);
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
                dismiss(host);
                if (!usable(host) || resumedHost.get() != host || bubbleGeneration != NetWorkUtil.getAccountGeneration()
                        || bubbleUid != SharedPreferencesUtil.getLong(SharedPreferencesUtil.mid, 0)) return;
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
            bubbleHost = new WeakReference<>(host);
            sHandler = new Handler(Looper.getMainLooper());
            sHandler.postDelayed(GlobalUnreadBubble::dismiss, BUBBLE_TTL_MS);
        } catch (Throwable t) {
            Logu.e("bubble", "全局新消息气泡显示失败：" + t);
            dismiss();
        }
    }

    /** 旧宿主销毁时不撤销新页面上已经展示的气泡。 */
    public static void dismiss(Activity host) {
        if (bubbleHost.get() == host) dismiss();
    }

    /** 移除当前气泡并取消自动消失任务（Activity 销毁/消息页摘除时调用）。 */
    private static synchronized void dismiss() {
        bubbleHost = new WeakReference<>(null);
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
