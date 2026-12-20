package com.RobinNotBad.BiliClient.util;

import android.app.Activity;
import android.content.Context;
import android.media.AudioManager;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.TextView;

/**
 * 圆屏播放器（音乐播放 / 听音频）共用交互辅助：
 * 表冠/按钮调系统媒体音量、音量弹窗、圆屏轻提示浮层。
 */
public final class RoundPlayerUi {

    /** 圆屏播放页滑动结果：退出当前播放页（返回上一页） */
    public static final int PAGE_EXIT = -1;
    /** 表冠累计多少轴值折算成一个音量步进（1.0 = 一格表冠，一格约 4 步 = 4%） */
    public static final float VOLUME_AXIS_PER_STEP = 0.25f;
    /** 每个音量步进对应的软件增益（1%） */
    public static final float GAIN_STEP = 0.01f;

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
     * @return 调整后的百分比；取不到 AudioManager 或异常时返回 -1
     */
    public static int stepVolume(Context context, int dir) {
        if (context == null || dir == 0) return -1;
        try {
            AudioManager am = (AudioManager) context.getSystemService(Context.AUDIO_SERVICE);
            if (am == null) return -1;
            int max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC);
            if (max <= 0) return -1;
            int now = am.getStreamVolume(AudioManager.STREAM_MUSIC);
            int next = Math.max(0, Math.min(max, now + dir));
            am.setStreamVolume(AudioManager.STREAM_MUSIC, next, 0);
            return Math.round(next * 100f / max);
        } catch (Throwable t) {
            return -1;
        }
    }

    /** 音量弹窗：一条系统媒体音量滑条，拖动即生效 */
    public static void showVolumeDialog(Activity activity) {
        if (activity == null || activity.isFinishing()) return;
        try {
            AudioManager am = (AudioManager) activity.getSystemService(Context.AUDIO_SERVICE);
            if (am == null) return;
            int max = Math.max(1, am.getStreamMaxVolume(AudioManager.STREAM_MUSIC));
            int now = am.getStreamVolume(AudioManager.STREAM_MUSIC);
            float density = activity.getResources().getDisplayMetrics().density;
            int padH = Math.round(18 * density);
            int padV = Math.round(8 * density);
            final SeekBar bar = new SeekBar(activity);
            bar.setMax(max);
            bar.setProgress(Math.max(0, Math.min(max, now)));
            bar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
                @Override
                public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                    if (!fromUser) return;
                    try {
                        am.setStreamVolume(AudioManager.STREAM_MUSIC, progress, 0);
                    } catch (Throwable ignored) {
                    }
                }

                @Override
                public void onStartTrackingTouch(SeekBar seekBar) {
                }

                @Override
                public void onStopTrackingTouch(SeekBar seekBar) {
                }
            });
            LinearLayout wrap = new LinearLayout(activity);
            wrap.setOrientation(LinearLayout.VERTICAL);
            wrap.setPadding(padH, padV, padH, padV);
            wrap.addView(bar, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            new AdaptiveDialog.Builder(activity)
                    .setTitle("音量")
                    .setView(wrap)
                    .setPositiveButton("好", null)
                    .show();
        } catch (Throwable ignored) {
        }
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
