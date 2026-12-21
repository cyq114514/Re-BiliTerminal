package com.RobinNotBad.BiliClient.util;

import android.app.Activity;
import android.content.Context;
import android.view.InputDevice;
import android.view.MotionEvent;
import android.view.View;
import android.widget.TextView;

/**
 * 圆屏播放器（音乐播放 / 听音频）共用交互辅助：
 * 表冠/按钮调系统媒体音量、音量弹窗、圆屏轻提示浮层。
 */
public final class RoundPlayerUi {

    /** 圆屏播放页滑动结果：退出当前播放页（返回上一页） */
    public static final int PAGE_EXIT = -1;
    /** 保留标准表冠在 100% 灵敏度下的原档位，不使用滚动像素系数。 */
    public static final float VOLUME_AXIS_PER_STEP = RoundSystemVolume.CROWN_AXIS_PER_STEP;

    public enum CrownTarget {
        LIST(45L), VOLUME(120L);

        private final long mouseStepIntervalMs;

        CrownTarget(long mouseStepIntervalMs) {
            this.mouseStepIntervalMs = mouseStepIntervalMs;
        }
    }

    /** 仅对已识别为表冠的鼠标式上报限制爆发速度。 */
    public static final class CrownSteps {
        private final float[] remainder = new float[1];
        private long lastMouseStep = -1L;

        public void reset() {
            remainder[0] = 0f;
            lastMouseStep = -1L;
        }

        int take(float axis, float sensitivity, boolean mouseStyle, long eventTimeMs,
                 CrownTarget target) {
            if (Float.isNaN(axis) || Float.isInfinite(axis)) return 0;
            float delta = axis * sensitivity;
            if (mouseStyle) delta = Math.max(-1f, Math.min(1f, delta));
            int steps = RotaryScrollHelper.takeSteps(remainder, delta, 1f);
            if (!mouseStyle || steps == 0) return steps;
            // 丢掉爆发中的额外整步，不积攒到下一次旋转再跳档。
            if (lastMouseStep >= 0L && eventTimeMs - lastMouseStep < target.mouseStepIntervalMs) {
                return 0;
            }
            lastMouseStep = eventTimeMs;
            return steps;
        }
    }

    private RoundPlayerUi() {
    }

    /**
     * 圆屏播放器横滑翻页（纯函数，便于单测）。页面：0 播放页 / 1 歌词页 / 2 更多页。
     *
     * <p>用户反馈很多品牌全智能手表没有全面屏返回手势，所以统一约定：
     * <ul>
     *   <li>播放页：左滑 → 歌词页；<b>右滑（从左往右）→ 退出播放页</b>；</li>
     *   <li>歌词页：右滑 → 回播放页；左滑不响应（避免误切）；</li>
     *   <li>更多页：右滑 → 回播放页；左滑不响应。</li>
     * </ul>
     *
     * @param currentPage      当前页（0/1/2）
     * @param leftToRightSwipe true = 手指从左往右滑
     * @return 目标页；{@link #PAGE_EXIT} 表示调用方应 finish 返回上一页
     */
    public static int swipePage(int currentPage, boolean leftToRightSwipe) {
        if (currentPage == 2) return leftToRightSwipe ? 0 : 2;
        if (currentPage == 1) return leftToRightSwipe ? 0 : 1;
        return leftToRightSwipe ? PAGE_EXIT : 1;
    }

    /**
     * 圆屏系统音量：在 0~1 比例上按"系统档位"步进并夹取（纯函数，便于单测）。
     * 播放器内部固定 100%，这里算的是系统媒体音量的档位，不是软件增益。
     */
    public static float nextGain(float current, int steps) {
        return RoundSystemVolume.nextPercent(Math.round(current * 100f), steps,
                RoundSystemVolume.DEFAULT_MAX_LEVEL) / 100f;
    }

    /** 接收已经识别为表冠的事件；正轴值增大音量或指向后续歌词、菜单项。 */
    public static int takeCrownSteps(CrownSteps state, MotionEvent event, CrownTarget target) {
        boolean mouseStyle = event.isFromSource(InputDevice.SOURCE_MOUSE)
                && !event.isFromSource(InputDevice.SOURCE_ROTARY_ENCODER);
        return state.take(RotaryScrollHelper.rotaryAxisValue(event),
                RotaryScrollHelper.userScrollMultiplier(), mouseStyle, event.getEventTime(), target);
    }

    public static boolean isPageSwipe(float dx, float dy, float density, boolean verticalClaimed) {
        return !verticalClaimed && Math.abs(dx) > 44f * density
                && Math.abs(dx) > Math.abs(dy) * 1.5f;
    }

    /** 圆屏音量浮层滑块圆心 X 坐标（纯函数，便于单测）：0% 在最左、100% 在最右，端点不被裁切。 */
    public static float volumeKnobX(int widthPx, int percent, float knobRadiusPx) {
        if (widthPx <= 0) return 0f;
        float r = Math.max(0f, Math.min(knobRadiusPx, widthPx / 2f));
        int p = RoundSystemVolume.clampPercent(percent);
        return r + (widthPx - 2f * r) * (p / 100f);
    }

    /** 圆屏音量弹窗：系统媒体音量滑条，一格表冠一档，拖动即生效 */
    public static void showVolumeDialog(Activity activity, float gain,
                                        RoundSystemVolume.OnGainChanged callback) {
        if (activity == null || activity.isFinishing()) return;
        RoundSystemVolume.show(activity, "音量", gain, callback);
    }

    /**
     * 系统媒体音量调档（dir: +1 增 / -1 减）。
     *
     * @return 调整后的百分比；取不到 AudioManager 或异常时返回 -1
     */
    public static int stepVolume(Context context, int dir) {
        if (dir == 0) return -1;
        return RoundSystemVolume.stepLevels(dir);
    }

    /** 音量弹窗：一条系统媒体音量滑条，拖动即生效 */
    public static void showVolumeDialog(Activity activity) {
        if (activity == null || activity.isFinishing()) return;
        RoundSystemVolume.show(activity);
    }

    /**
     * 圆屏轻提示（crownHint）：显示约 1.2 秒后淡出。
     * 连续调用会重置计时，只保留最后一次的隐藏任务。
     */
    public static void showHint(final TextView hint, String text) {
        if (hint == null || text == null) return;
        try {
            Object old = hint.getTag();
            if (old instanceof Runnable) hint.removeCallbacks((Runnable) old);
            hint.animate().cancel();
            hint.setText(text);
            hint.setVisibility(View.VISIBLE);
            hint.setAlpha(1f);
            final Runnable[] holder = new Runnable[1];
            Runnable hide = () -> {
                if (hint.getTag() != holder[0]) return;
                hint.animate().alpha(0f).setDuration(220).withEndAction(() -> {
                    if (hint.getTag() == holder[0]) hint.setVisibility(View.GONE);
                }).start();
            };
            holder[0] = hide;
            hint.setTag(hide);
            hint.postDelayed(hide, 1200L);
        } catch (Throwable ignored) {
        }
    }
}
