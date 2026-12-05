package com.RobinNotBad.BiliClient.util;

import android.os.Build;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;

import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.ui.theme.DesignTokens;

/**
 * API 26 以下没有可用的 {@code stateListAnimator} 按压缩放：
 * CardStyle/ButtonStyle 在 values-v21/v23 被置 @null（避 Android 5.x 的 AnimatorSet NPE），
 * 代码版 {@link ToolsUtil#applyPressScale(View)} 又只挂在少数入口。
 *
 * <p>这里用普通触摸监听补一层 0.97 的缩放反馈：只在 API&lt;26 且 View 没有
 * stateListAnimator 时挂载；返回 false，不拦截点击/长按/滚动。
 * 已挂载过的 View 用 tag 去重，避免 ViewHolder 复用后叠多个 listener。
 */
public final class PressFeedback {
    private static final float PRESSED_SCALE = 0.97f;

    private PressFeedback() {
    }

    public static void install(View view) {
        if (view == null || Build.VERSION.SDK_INT >= 26) return;
        if (Build.VERSION.SDK_INT >= 21) {
            try {
                if (view.getStateListAnimator() != null) return;
            } catch (Throwable ignored) {
            }
        }
        if (Boolean.TRUE.equals(view.getTag(R.id.press_feedback_installed))) return;
        view.setTag(R.id.press_feedback_installed, Boolean.TRUE);
        view.setOnTouchListener((v, event) -> {
            // 只对可交互条目做反馈；列表头/占位行不应跟着缩
            if (!v.isClickable() && !v.isLongClickable()) return false;
            switch (event.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    animateScale(v, PRESSED_SCALE);
                    break;
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    animateScale(v, 1f);
                    break;
                default:
                    break;
            }
            return false;
        });
    }

    private static void animateScale(View view, float target) {
        view.animate().cancel();
        int duration = DesignTokens.duration(DesignTokens.DURATION_STATE_MS);
        if (duration <= 0) {
            view.setScaleX(target);
            view.setScaleY(target);
            return;
        }
        view.animate()
                .scaleX(target)
                .scaleY(target)
                .setDuration(duration)
                .setInterpolator(DesignTokens.standard())
                .start();
    }

    /** 关键操作轻触感：长按菜单、锁屏、打卡动作等，不在每次点击上滥用 */
    public static void haptic(View view) {
        if (view == null) return;
        try {
            view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
        } catch (Throwable ignored) {
        }
    }
}