package com.RobinNotBad.BiliClient.util;

import android.app.Activity;
import android.app.Dialog;
import android.content.Context;
import android.media.AudioManager;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.TextView;

import com.RobinNotBad.BiliClient.BiliTerminal;

/**
 * 系统媒体音量面板（圆屏播放页 / 视频播放页 / 短视频 / 设置页共用）。
 *
 * <p>2026-12-20 实机反馈纠正：播放器内部必须保持 100%（ijk / MediaPlayer 的
 * {@code setVolume} 固定 1.0，不再做软件增益乘算），所有"调音量"入口一律改系统
 * {@link AudioManager#STREAM_MUSIC}。手表系统音量档位少（常见 3~16 档），
 * 所以表冠按"一格一档"换算，滑条按档位拖动，显示百分比 = 当前档 / 最大档。
 *
 * <p>类名与历史偏好键 {@code player_volume_gain} 保留，只为兼容老调用方与设置备份；
 * 新实现不再读写这份偏好，音量只存在于系统媒体音量里。
 */
public final class VolumeGainPanel {

    /** 历史偏好键，保留兼容；新实现不读写 */
    public static final String KEY = "player_volume_gain";

    /** 表冠一格 = 系统媒体音量一档（手表常见一档约 5~20%，比软件 1% 更跟手） */
    public static final float CROWN_AXIS_PER_STEP = 1.0f;
    /** 兼容旧引用：以前是 1% 一档，现在语义为"一档系统音量" */
    public static final float CROWN_AXIS_PER_PERCENT = CROWN_AXIS_PER_STEP;

    /** 取不到 AudioManager 时的兜底档数（手表常见 15 档） */
    public static final int DEFAULT_MAX_LEVEL = 15;

    public interface OnGainChanged {
        /**
         * @param gain 系统媒体音量比例 0~1（= 当前档 / 最大档）
         */
        void onGainChanged(float gain);
    }

    private VolumeGainPanel() {
    }

    public static float clamp(float gain) {
        if (gain < 0f) return 0f;
        if (gain > 1f) return 1f;
        return gain;
    }

    public static int clampPercent(int percent) {
        if (percent < 0) return 0;
        if (percent > 100) return 100;
        return percent;
    }

    /**
     * 按系统音量档位步进（纯函数，便于单测）。
     *
     * @param currentPercent 当前百分比（档位换算出来的）
     * @param steps          表冠步数，正增负减
     * @param maxLevel       系统最大档位
     * @return 新百分比，夹取到 0~100
     */
    public static int nextPercent(int currentPercent, int steps, int maxLevel) {
        int max = maxLevel > 0 ? maxLevel : DEFAULT_MAX_LEVEL;
        int level = Math.round(clampPercent(currentPercent) * max / 100f);
        int next = level + steps;
        if (next < 0) next = 0;
        if (next > max) next = max;
        return Math.round(next * 100f / max);
    }

    /** 用默认档数步进，供没有 Context 的调用方使用 */
    public static int nextPercent(int current, int steps) {
        return nextPercent(current, steps, DEFAULT_MAX_LEVEL);
    }

    private static AudioManager audioManager() {
        Context context = BiliTerminal.context;
        if (context == null) return null;
        try {
            return (AudioManager) context.getSystemService(Context.AUDIO_SERVICE);
        } catch (Throwable t) {
            return null;
        }
    }

    /** 系统媒体音量最大档位；取不到时用 {@link #DEFAULT_MAX_LEVEL} */
    public static int maxLevel() {
        AudioManager am = audioManager();
        if (am == null) return DEFAULT_MAX_LEVEL;
        try {
            return Math.max(1, am.getStreamMaxVolume(AudioManager.STREAM_MUSIC));
        } catch (Throwable t) {
            return DEFAULT_MAX_LEVEL;
        }
    }

    /** 系统媒体音量当前档位；取不到时返回 0 */
    public static int currentLevel() {
        AudioManager am = audioManager();
        if (am == null) return 0;
        try {
            return Math.max(0, Math.min(maxLevel(), am.getStreamVolume(AudioManager.STREAM_MUSIC)));
        } catch (Throwable t) {
            return 0;
        }
    }

    /** 系统媒体音量百分比 0~100 */
    public static int currentPercent() {
        int max = maxLevel();
        return Math.round(currentLevel() * 100f / max);
    }

    /** 系统媒体音量比例 0~1（兼容旧签名） */
    public static float currentGain() {
        return currentPercent() / 100f;
    }

    /** 把档位写进系统媒体音量，返回实际生效的百分比 */
    public static int applyLevel(int level) {
        AudioManager am = audioManager();
        if (am == null) return -1;
        int max = maxLevel();
        int target = Math.max(0, Math.min(max, level));
        try {
            am.setStreamVolume(AudioManager.STREAM_MUSIC, target, 0);
            return Math.round(target * 100f / max);
        } catch (Throwable t) {
            return -1;
        }
    }

    /** 把百分比写进系统媒体音量 */
    public static void applyPercent(int percent) {
        int max = maxLevel();
        applyLevel(Math.round(clampPercent(percent) * max / 100f));
    }

    /** 兼容旧签名：0~1 转成系统媒体音量档位 */
    public static void persist(float gain) {
        applyPercent(Math.round(clamp(gain) * 100f));
    }

    /** 按表冠步数调系统音量档位，返回生效后的百分比；取不到 AudioManager 返回 -1 */
    public static int stepLevels(int steps) {
        if (steps == 0) return -1;
        int next = currentLevel() + steps;
        return applyLevel(next);
    }

    /** 兼容旧签名：delta 按"满量程比例"折算成档位 */
    public static float step(float current, float delta) {
        int max = maxLevel();
        int steps = Math.round(Math.min(1f, Math.abs(delta)) * max);
        if (steps == 0 && delta > 0f) steps = 1;
        if (steps == 0 && delta < 0f) steps = -1;
        int percent = stepLevels(steps);
        return percent < 0 ? clamp(current) : percent / 100f;
    }

    /**
     * 系统媒体音量面板：滑条按档位拖动即时生效，表冠一格一档。
     * 拖动即时回调，关闭时不再落盘（音量本身就在系统里）。
     */
    /** 只弹系统音量滑条，不需要回调 */
    public static Dialog show(Activity activity) {
        return show(activity, "音量", currentGain(), null);
    }

    public static Dialog show(Activity activity, final OnGainChanged cb) {
        return show(activity, "音量", currentGain(), cb);
    }

    public static Dialog show(Activity activity, String title, float gain, final OnGainChanged cb) {
        if (activity == null || activity.isFinishing()) return null;
        final int max = maxLevel();
        final int start = Math.round(clamp(gain) * max);
        final int[] level = {Math.max(0, Math.min(max, start))};

        LinearLayout box = new LinearLayout(activity);
        box.setOrientation(LinearLayout.VERTICAL);
        int pad = ToolsUtil.dp2px(16f);
        box.setPadding(pad, ToolsUtil.dp2px(2f), pad, 0);

        final TextView value = new TextView(activity);
        value.setGravity(Gravity.CENTER);
        value.setTextSize(20f);
        value.setText(Math.round(level[0] * 100f / max) + "%");
        box.addView(value, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        final SeekBar bar = new SeekBar(activity);
        bar.setMax(max);
        bar.setProgress(level[0]);
        bar.setPadding(0, ToolsUtil.dp2px(10f), 0, ToolsUtil.dp2px(10f));
        bar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                level[0] = progress;
                int percent = Math.round(progress * 100f / max);
                value.setText(percent + "%");
                if (fromUser) {
                    applyLevel(progress);
                    if (cb != null) cb.onGainChanged(percent / 100f);
                }
            }

            @Override
            public void onStartTrackingTouch(SeekBar seekBar) {
            }

            @Override
            public void onStopTrackingTouch(SeekBar seekBar) {
            }
        });
        box.addView(bar, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        Dialog dialog = new AdaptiveDialog.Builder(activity)
                .setTitle(title)
                .setView(box)
                .setPositiveButton("完成", (d, which) -> {
                })
                .show();
        //表冠在独立 Dialog 窗口不经过 Activity 的全局拦截，给内容根节点单独接上。
        //一格 = 一档系统音量；未满一步也消费，避免事件漏到背后页面。
        final float[] crownSteps = new float[1];
        View.OnGenericMotionListener crownListener = (v, event) -> {
            if (!RotaryScrollHelper.isRotaryScroll(event)) return false;
            float axis = RotaryScrollHelper.rotaryAxisValue(event);
            int steps = RotaryScrollHelper.takeSteps(crownSteps, axis, CROWN_AXIS_PER_STEP);
            if (steps == 0) return true;
            int applied = stepLevels(steps);
            if (applied >= 0) {
                level[0] = Math.round(applied * max / 100f);
                bar.setProgress(level[0]);
                value.setText(applied + "%");
                if (cb != null) cb.onGainChanged(applied / 100f);
            }
            return true;
        };
        box.setFocusableInTouchMode(true);
        box.setFocusable(true);
        box.setOnGenericMotionListener(crownListener);
        bar.setOnGenericMotionListener(crownListener);
        if (dialog != null) dialog.setOnShowListener(d -> box.requestFocus());
        return dialog;
    }
}
