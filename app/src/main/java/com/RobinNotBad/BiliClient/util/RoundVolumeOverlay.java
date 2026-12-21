package com.RobinNotBad.BiliClient.util;

import android.app.Activity;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.widget.TextView;

import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.ui.widget.RoundVolumeBar;

/**
 * 圆屏播放页表冠调系统音量的临时浮层（顶部胶囊：「音量 60%」+ 喇叭图标 + 进度条）。
 *
 * <p>交互口径来自实机反馈：不是一碰表冠就弹，而是真正产生一档音量变化
 * （{@link #onSteps}，按普通页面同源的像素步进累积，兼容各厂商表冠轴值差异）
 * 后才出现；出现后持续调整只刷新数值与进度条，最后一次操作约 3 秒后自动淡出；下次再调需重新累计。
 *
 * <p>只负责显示系统媒体音量百分比，不读写音量；数值由调用方在调完系统音量后传入。
 */
public final class RoundVolumeOverlay {

    /** 最后一次操作后自动隐藏的延时 */
    static final long HIDE_DELAY_MS = 3000L;

    private final View root;
    private final TextView text;
    private final RoundVolumeBar bar;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final float density;
    private boolean showing;

    private final Runnable hideRunnable = this::hide;

    public RoundVolumeOverlay(Activity activity, View root) {
        this.root = root;
        this.text = root == null ? null : root.findViewById(R.id.volumeOverlayText);
        this.bar = root == null ? null : root.findViewById(R.id.volumeOverlayBar);
        this.density = activity == null ? 1f
                : Math.max(1f, activity.getResources().getDisplayMetrics().density);
        if (root != null) {
            root.setVisibility(View.GONE);
            root.setAlpha(0f);
        }
    }

    /**
     * 表冠本次产生了整数档位变化：
     *
     * @param steps   本次步数（0 表示还在累积、尚未到一档，不弹浮层）
     * @param percent 当前系统媒体音量百分比 0~100
     * @return 本次是否已显示浮层
     */
    public boolean onSteps(int steps, int percent) {
        if (root == null || steps == 0) return false;
        show(percent);
        return true;
    }

    /** 浮层已显示时刷新数值（例如拖动音量弹窗）；未显示时不做任何事 */
    public void updatePercent(int percent) {
        if (!showing || root == null) return;
        applyPercent(percent);
        scheduleHide();
    }

    private void show(int percent) {
        applyPercent(percent);
        if (!showing) {
            showing = true;
            root.animate().cancel();
            root.setVisibility(View.VISIBLE);
            root.setAlpha(0f);
            root.setTranslationY(-6f * density);
            root.animate().alpha(1f).translationY(0f).setDuration(140L).start();
        }
        scheduleHide();
    }

    private void applyPercent(int percent) {
        int value = RoundSystemVolume.clampPercent(percent);
        if (text != null) text.setText("音量 " + value + "%");
        if (bar != null) bar.setPercent(value);
    }

    private void scheduleHide() {
        handler.removeCallbacks(hideRunnable);
        handler.postDelayed(hideRunnable, HIDE_DELAY_MS);
    }

    private void hide() {
        if (root == null || !showing) return;
        showing = false;
        root.animate().cancel();
        root.animate().alpha(0f).setDuration(200L).withEndAction(() -> {
            if (!showing) {
                root.setVisibility(View.GONE);
                root.setAlpha(0f);
            }
        }).start();
    }

    /** 立即隐藏（切页/销毁时调用，不等待 3 秒） */
    public void dismissNow() {
        handler.removeCallbacks(hideRunnable);
        showing = false;
        if (root != null) {
            root.animate().cancel();
            root.setVisibility(View.GONE);
            root.setAlpha(0f);
        }
    }
}
