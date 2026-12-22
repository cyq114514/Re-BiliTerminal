package com.RobinNotBad.BiliClient.util;

import android.app.Activity;
import android.content.Context;
import android.view.InputDevice;
import android.view.MotionEvent;
import android.view.View;
import android.widget.TextView;

/**
 * 圆屏播放器（音乐播放 / 听音频）共用交互辅助：
 * 表冠/按钮调软件音量增益、音量弹窗、圆屏轻提示浮层。
 */
public final class RoundPlayerUi {

    /** 圆屏播放页滑动结果：退出当前播放页（返回上一页） */
    public static final int PAGE_EXIT = -1;
    /** 表冠累计多少轴值折算成一个音量步进（0.25 = 一格表冠 4 个 1% 步进，与无极调音一致） */
    public static final float VOLUME_AXIS_PER_STEP = 0.25f;
    /** 每个音量步进对应的软件增益（1%） */
    public static final float GAIN_STEP = 0.01f;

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
            // 音量档位：软件增益 1% 一档，表冠一格（axis 1.0）= 4 档 = 4%（无极调音原手感）。
            // 列表档位不变：一格一项。
            float step = target == CrownTarget.VOLUME ? VOLUME_AXIS_PER_STEP : 1f;
            int steps = RotaryScrollHelper.takeSteps(remainder, delta, step);
            if (!mouseStyle) return steps;
            // 鼠标式上报的爆发只算一档，不连跳，也不积攒到下一次再跳档。
            steps = Math.max(-1, Math.min(1, steps));
            if (steps == 0) return 0;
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
     * 圆屏软件音量：在 0~1 增益上按步进调整并夹取（纯函数，便于单测）。
     * 系统音量在手表上通常只有十几档甚至三档，改用 ijk 采样级增益可做 1% 步进。
     */
    public static float nextGain(float current, int steps) {
        float next = current + steps * GAIN_STEP;
        if (next < 0f) return 0f;
        if (next > 1f) return 1f;
        return next;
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

    /**
     * 圆屏音量弹窗（软件增益 0~100%，1% 一档）。拖动即时回调，关闭时由 VolumeGainPanel 落盘。
     */
    public static void showVolumeDialog(Activity activity, float gain,
                                        VolumeGainPanel.OnGainChanged callback) {
        if (activity == null || activity.isFinishing()) return;
        VolumeGainPanel.show(activity, "音量", gain, callback);
    }

    /**
     * 系统媒体音量调一档（dir: +1 增 / -1 减）。
     *
     * @return 调整后的百分比；无法确认写入系统音量时返回 -1
     */
    public static int stepVolume(Context context, int dir) {
        if (context == null || dir == 0) return -1;
        return VolumeKeyHelper.stepSystemVolume(context, dir);
    }

    /** 音量弹窗：无极调音滑条（软件增益 0~100%，1% 一档） */
    public static void showVolumeDialog(Activity activity) {
        if (activity == null || activity.isFinishing()) return;
        showVolumeDialog(activity, VolumeGainPanel.currentGain(), null);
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
