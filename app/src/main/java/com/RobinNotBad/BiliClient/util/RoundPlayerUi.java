package com.RobinNotBad.BiliClient.util;

import android.app.Activity;
import android.content.Context;
import android.view.View;
import android.widget.TextView;

/**
 * 圆屏播放器（音乐播放 / 听音频）共用交互辅助：
 * 表冠/按钮调系统媒体音量、音量弹窗、圆屏轻提示浮层。
 */
public final class RoundPlayerUi {

    /** 圆屏播放页滑动结果：退出当前播放页（返回上一页） */
    public static final int PAGE_EXIT = -1;
    /**
     * 离散步进换算成「等效滚动距离」（dp）：与普通页面滚动同源（先经
     * {@link RotaryScrollHelper#rotaryStepPixels} 折算像素），不再直接拿原始轴值当步数。
     *
     * <p>各厂商表冠轴值密度差几十倍（详见 {@link RotaryScrollHelper#rotaryStepPixels}），
     * 用像素口径后，表冠转过的角度对应的步数与普通页面滚动的视觉速度一致。
     */
    /** 系统音量：每档约等效滚动 96dp */
    public static final float VOLUME_STEP_DP = 96f;
    /** 歌词页/更多页：每行/每项约等效滚动 40dp（约一行高度） */
    public static final float LIST_STEP_DP = 40f;
    /** 兼容旧引用：保留轴值常量，实际步进已改走 {@link #takeCrownSteps} */
    public static final float VOLUME_AXIS_PER_STEP = RoundSystemVolume.CROWN_AXIS_PER_STEP;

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

    /**
     * 圆屏离散步进：把本次表冠事件折算成像素增量，按 {@code stepDp} 累积成整数步。
     * 方向与旧实现一致（轴值为正 → 下一步：音量增大 / 歌词向下 / 菜单下一项）。
     */
    public static int takeCrownSteps(float[] statePx, android.view.MotionEvent ev,
                                     Context context, float stepDp) {
        if (statePx == null || context == null || stepDp <= 0f) return 0;
        float density = context.getResources().getDisplayMetrics().density;
        if (density <= 0f) density = 1f;
        float deltaPx = RotaryScrollHelper.rotaryStepPixels(
                ev, context, RotaryScrollHelper.userScrollMultiplier());
        return RotaryScrollHelper.takeSteps(statePx, deltaPx, stepDp * density);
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
