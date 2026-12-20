package com.RobinNotBad.BiliClient.util;

import android.app.Activity;
import android.app.Dialog;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.TextView;

/**
 * 无极调音面板：0~100 的软件增益，1% 一档，与系统音量档位无关。
 *
 * <p>播放页原本就有一套同样读写 {@code player_volume_gain} 的增益，这里把它抽成共用实现，
 * 让听歌页、短视频也能"按键调 / 长按调出滑条"：同一份偏好、同一套手感，
 * 切页面不会突然变响或变轻。
 *
 * <p>为什么用软件增益而不是系统音量：手表上系统音量常常只有 3~15 档，调不出 35% 这种值；
 * ijk 与 MediaPlayer 的 {@code setVolume} 都是采样级线性乘算，可以做到 1% 一档。
 */
public final class VolumeGainPanel {

    /** 偏好键：与播放页历史版本保持一致，升级后用户原有音量不丢 */
    public static final String KEY = "player_volume_gain";

    /** 表冠每 0.25 轴值换算成 1% 音量，和圆屏播放页保持同一手感 */
    public static final float CROWN_AXIS_PER_PERCENT = RoundPlayerUi.VOLUME_AXIS_PER_STEP;

    public interface OnGainChanged {
        /**
         * @param gain 0~1，已限幅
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

    /** 百分比步进并夹取到 0~100（纯函数，便于单测） */
    public static int nextPercent(int current, int steps) {
        int next = current + steps;
        if (next < 0) return 0;
        if (next > 100) return 100;
        return next;
    }

    public static float currentGain() {
        return clamp(SharedPreferencesUtil.getFloat(KEY, 100f) / 100f);
    }

    public static void persist(float gain) {
        SharedPreferencesUtil.putFloat(KEY, clamp(gain) * 100f);
    }

    /**
     * 按步长调一档并落盘。
     *
     * @return 调整后的增益（0~1）
     */
    public static float step(float current, float delta) {
        float gain = clamp(current + delta);
        persist(gain);
        return gain;
    }

    /**
     * 弹出无极调音滑条。拖动即时回调，松手/关闭时落盘。
     *
     * @return 已显示的 Dialog（调用方可持有，页面销毁时 dismiss）
     */
    public static Dialog show(Activity activity, final OnGainChanged cb) {
        return show(activity, "音量", currentGain(), cb);
    }

    public static Dialog show(Activity activity, String title, float gain, final OnGainChanged cb) {
        if (activity == null || activity.isFinishing()) return null;
        final float start = clamp(gain);

        LinearLayout box = new LinearLayout(activity);
        box.setOrientation(LinearLayout.VERTICAL);
        int pad = ToolsUtil.dp2px(16f);
        box.setPadding(pad, ToolsUtil.dp2px(2f), pad, 0);

        final float[] crownSteps = new float[1];
        final TextView value = new TextView(activity);
        value.setGravity(Gravity.CENTER);
        value.setTextSize(20f);
        value.setText(Math.round(start * 100) + "%");
        box.addView(value, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        SeekBar bar = new SeekBar(activity);
        bar.setMax(100);
        bar.setProgress(Math.round(start * 100));
        bar.setPadding(0, ToolsUtil.dp2px(10f), 0, ToolsUtil.dp2px(10f));
        bar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                value.setText(progress + "%");
                if (cb != null) cb.onGainChanged(progress / 100f);
            }

            @Override
            public void onStartTrackingTouch(SeekBar seekBar) {
            }

            @Override
            public void onStopTrackingTouch(SeekBar seekBar) {
                persist(seekBar.getProgress() / 100f);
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
        //没有点「完成」直接返回/取消也要把最后的位置记住
        if (dialog != null) {
            dialog.setOnDismissListener(d -> persist(bar.getProgress() / 100f));
            //表冠在独立 Dialog 窗口里不会经过 Activity 的全局拦截，给内容根节点单独接上。
            //0.25 轴值=1%，与圆屏播放页一致；未满一步也消费，避免事件漏到背后页面。
            View.OnGenericMotionListener crownListener = (v, event) -> {
                if (!RotaryScrollHelper.isRotaryScroll(event)) return false;
                float axis = RotaryScrollHelper.rotaryAxisValue(event);
                int steps = RotaryScrollHelper.takeSteps(crownSteps, axis, CROWN_AXIS_PER_PERCENT);
                if (steps == 0) return true;
                int next = nextPercent(bar.getProgress(), steps);
                bar.setProgress(next);
                value.setText(next + "%");
                if (cb != null) cb.onGainChanged(next / 100f);
                return true;
            };
            box.setFocusableInTouchMode(true);
            box.setFocusable(true);
            box.setOnGenericMotionListener(crownListener);
            bar.setOnGenericMotionListener(crownListener);
            dialog.setOnShowListener(d -> box.requestFocus());
        }
        return dialog;
    }
}
