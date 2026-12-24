package com.RobinNotBad.BiliClient.util;

import android.app.Activity;
import android.app.Dialog;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.TextView;

import com.RobinNotBad.BiliClient.BiliTerminal;

/** System media volume for the new round audio controls, separate from saved per-player gain. */
public final class RoundSystemVolume {

    /** 表冠一格 = 系统媒体音量一档（手表常见一档约 5~20%，比软件 1% 更跟手） */
    public static final float CROWN_AXIS_PER_STEP = 1.0f;
    /** 兼容旧引用：以前是 1% 一档，现在语义为"一档系统音量" */
    public static final float CROWN_AXIS_PER_PERCENT = CROWN_AXIS_PER_STEP;

    /** 仅用于纯计算；不能把估算档数写进系统媒体音量。 */
    public static final int DEFAULT_MAX_LEVEL = 15;

    public interface OnGainChanged {
        /**
         * @param gain 系统媒体音量比例 0~1（= 当前档 / 最大档）
         */
        void onGainChanged(float gain);
    }

    private RoundSystemVolume() {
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

    /** 系统媒体音量百分比，服务不可用返回 -1。 */
    public static int currentPercent() {
        MediaStreamVolume volume = MediaStreamVolume.read(BiliTerminal.context);
        return volume == null ? -1 : volume.percent();
    }

    /** 表冠只按系统实际档数步进，读取失败时绝不从一个虚构的 0 档写回。 */
    public static int stepLevels(int steps) {
        if (steps == 0) return -1;
        return VolumeKeyHelper.stepSystemVolume(BiliTerminal.context, steps);
    }

    public static Dialog show(Activity activity) {
        return show(activity, null);
    }

    public static Dialog show(Activity activity, final OnGainChanged cb) {
        MediaStreamVolume volume = MediaStreamVolume.read(activity);
        if (volume == null) return null;
        return show(activity, "音量", volume.level, volume.max, cb);
    }

    public static Dialog show(Activity activity, String title, float gain, final OnGainChanged cb) {
        MediaStreamVolume volume = MediaStreamVolume.read(activity);
        if (volume == null) return null;
        return show(activity, title, Math.round(clamp(gain) * volume.max), volume.max, cb);
    }

    private static Dialog show(Activity activity, String title, int start, int max, final OnGainChanged cb) {
        if (activity == null || activity.isFinishing()) return null;
        final int[] level = {start};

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
                if (!fromUser) return;
                MediaStreamVolume from = MediaStreamVolume.read(activity);
                MediaStreamVolume result = from == null ? null : from.apply(progress);
                if (result == null) {
                    seekBar.setProgress(level[0]); // leave the last confirmed value on screen
                    return;
                }
                level[0] = result.level;
                int percent = result.percent();
                value.setText(percent + "%");
                if (cb != null) cb.onGainChanged(percent / 100f);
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
        //与播放页使用同一档位及节流规则；各自累积，避免切换时继承余量。
        final RoundPlayerUi.CrownSteps crownSteps = new RoundPlayerUi.CrownSteps();
        View.OnGenericMotionListener crownListener = (v, event) -> {
            if (!RotaryScrollHelper.isRotaryScroll(event) || !RotaryScrollHelper.isRotaryEnabled(activity)) return false;
            int steps = RoundPlayerUi.takeCrownSteps(crownSteps, event,
                    RotaryScrollHelper.pageOf(activity), RoundPlayerUi.CrownTarget.VOLUME);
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
        if (dialog != null) box.requestFocus();
        return dialog;
    }
}
