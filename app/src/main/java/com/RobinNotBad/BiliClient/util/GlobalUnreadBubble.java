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
import com.RobinNotBad.BiliClient.api.MessageApi;

import org.json.JSONObject;

import java.lang.ref.WeakReference;

/** 仅在符合条件的当前页轮询未读；消息页保留自己的提醒。 */
public final class GlobalUnreadBubble {

    /** 距上次检查至少间隔，避免每次切页/轮询都发网络请求。 */
    private static final long CHECK_INTERVAL_MS = 20_000L;
    /** 气泡自动消失时长。 */
    private static final long BUBBLE_TTL_MS = 6_000L;

    private static final java.util.concurrent.Executor WORKER = java.util.concurrent.Executors.newSingleThreadExecutor();
    private static final UnreadPollState POLL = new UnreadPollState(CHECK_INTERVAL_MS);
    private static volatile WeakReference<Activity> resumedHost = new WeakReference<>(null);
    private static SharedPreferences observedPrefs;
    private static final SharedPreferences.OnSharedPreferenceChangeListener PREFS = (prefs, key) -> {
        if (key == null || SharedPreferencesUtil.mid.equals(key)
                || SharedPreferencesUtil.MESSAGE_UPDATE_CHECK_ENABLE.equals(key)
                || SharedPreferencesUtil.GLOBAL_UNREAD_BUBBLE_ENABLE.equals(key)
                || SharedPreferencesUtil.REFIX_NOTIFY_ENABLE.equals(key)
                || SharedPreferencesUtil.REFIX_MSG_BUBBLE.equals(key)) {
            POLL.invalidate(true);
            dismiss();
        }
    };
    // The host hierarchy owns the attached view. Never keep an Activity alive from a static field.
    private static WeakReference<View> sBubble = new WeakReference<>(null);
    private static Handler sHandler;

    private GlobalUnreadBubble() { }

    public static void onAppForeground(Activity host) {
        SharedPreferences prefs = SharedPreferencesUtil.sharedPreferences;
        if (prefs != observedPrefs) {
            if (observedPrefs != null) observedPrefs.unregisterOnSharedPreferenceChangeListener(PREFS);
            observedPrefs = prefs;
            if (observedPrefs != null) observedPrefs.registerOnSharedPreferenceChangeListener(PREFS);
            POLL.invalidate(true);
        }
        resumedHost = new WeakReference<>(host);
        check(host);
    }

    public static void onHostPaused(Activity host) {
        if (resumedHost.get() != host) return;
        resumedHost = new WeakReference<>(null);
        POLL.invalidate(false);
        dismiss();
    }

    public static void onAppBackground() {
        resumedHost = new WeakReference<>(null);
        POLL.invalidate(true);
        dismiss();
    }

    private static boolean enabled(Activity host) {
        return host != null && resumedHost.get() == host && !host.isFinishing() && !host.isDestroyed()
                && !(host instanceof MessageActivity)
                && SharedPreferencesUtil.getLong(SharedPreferencesUtil.mid, 0) != 0
                && SharedPreferencesUtil.getBoolean(SharedPreferencesUtil.MESSAGE_UPDATE_CHECK_ENABLE, true)
                && (bubbleEnabled() || SharedPreferencesUtil.getBoolean(SharedPreferencesUtil.REFIX_NOTIFY_ENABLE, false));
    }

    private static boolean bubbleEnabled() {
        return SharedPreferencesUtil.getBoolean(SharedPreferencesUtil.GLOBAL_UNREAD_BUBBLE_ENABLE, false)
                && SharedPreferencesUtil.getBoolean(SharedPreferencesUtil.REFIX_MSG_BUBBLE, true);
    }

    public static boolean isStaleResponse(boolean foreground, int capturedGeneration, int currentGeneration,
                                           long capturedMid, long currentMid) {
        return UnreadPollState.isStale(foreground, capturedGeneration, currentGeneration, capturedMid, currentMid);
    }

    public static void check(Activity host) {
        if (!enabled(host)) return;
        UnreadPollState.Ticket ticket = POLL.begin(SystemClock.uptimeMillis(),
                SharedPreferencesUtil.getLong(SharedPreferencesUtil.mid, 0), NetWorkUtil.getAccountGeneration());
        if (ticket == null) return;
        NotifyHelper.Observation feedNotification = NotifyHelper.begin(
                NotifyHelper.Kind.MESSAGE, ticket.mid, ticket.accountGeneration, true);
        NotifyHelper.Observation privateNotification = NotifyHelper.begin(
                NotifyHelper.Kind.PRIVATE, ticket.mid, ticket.accountGeneration, true);
        WeakReference<Activity> requestHost = resumedHost;
        Handler main = new Handler(Looper.getMainLooper());
        Runnable request = () -> {
            JSONObject result = null;
            try {
                if (ticket.accountGeneration == NetWorkUtil.getAccountGeneration())
                    result = MessageApi.getUnreadForAccount(ticket.mid, ticket.accountGeneration);
            } catch (Exception ignored) {
                // 网络错误仍然释放这一轮，下一轮可以重试。
            } finally {
                JSONObject stats = result;
                main.post(() -> {
                    Activity visibleHost = requestHost.get();
                    int reply = stats == null ? 0 : stats.optInt("reply", 0);
                    int like = stats == null ? 0 : stats.optInt("like", 0);
                    int at = stats == null ? 0 : stats.optInt("at", 0);
                    int total = reply + like + at;
                    UnreadPollState.Result outcome = POLL.finishResult(ticket, enabled(visibleHost),
                            SharedPreferencesUtil.getLong(SharedPreferencesUtil.mid, 0),
                            NetWorkUtil.getAccountGeneration(), stats == null ? null : total);
                    if (outcome != UnreadPollState.Result.INVALID) {
                        NotifyHelper.onUnreadObserved(feedNotification, total);
                        if (outcome == UnreadPollState.Result.INCREASED && bubbleEnabled())
                            show(visibleHost, total, reply, like, at);
                    }
                    // The existing worker/foreground timer is reused. Check the host on the
                    // main thread before scheduling an optional extra read; pause never starts a timer.
                    if (enabled(visibleHost) && NotifyHelper.isCurrent(privateNotification)) {
                        WORKER.execute(() -> {
                            if (resumedHost != requestHost || requestHost.get() == null) return;
                            MessageApi.UnreadData direct = MessageApi.fetchPrivateUnreadForNotification(privateNotification);
                            if (direct != null) main.post(() -> {
                                if (resumedHost == requestHost && enabled(requestHost.get()))
                                    MessageApi.publishPrivateUnreadForNotification(privateNotification, direct);
                            });
                        });
                    }
                });
            }
        };
        try {
            WORKER.execute(request);
        } catch (RuntimeException e) {
            POLL.finish(ticket, false, 0, 0, null);
        }
    }

    /** 显示气泡（不用于消息页原有气泡）。 */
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
            int maxWidth = (int) (host.getResources().getDisplayMetrics().widthPixels * 0.8f);
            if (maxWidth > 0) bubble.setMaxWidth(maxWidth);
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
            sBubble = new WeakReference<>(bubble);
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
        View bubble = sBubble.get();
        sBubble.clear();
        if (bubble != null && bubble.getParent() instanceof ViewGroup) {
            ((ViewGroup) bubble.getParent()).removeView(bubble);
        }
    }
}
