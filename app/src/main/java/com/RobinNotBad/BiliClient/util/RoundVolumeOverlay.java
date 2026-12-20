package com.RobinNotBad.BiliClient.util;

import android.app.Activity;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.widget.ProgressBar;
import android.widget.TextView;

import com.RobinNotBad.BiliClient.R;

/**
 * 圆屏播放页表冠调系统音量的临时浮层（顶部胶囊：「音量 60%」+ 喇叭图标 + 进度条）。
 *
 * <p>交互口径来自实机反馈：不是一碰表冠就弹，而是连续转动累计达到一定角度
 * （{@link #REVEAL_THRESHOLD}，按表冠轴值累计）后才出现；出现后持续调整只刷新数值与
 * 进度条，最后一次操作约 3 秒后自动淡出；下次再调需重新累计。
 *
 * <p>只负责显示系统媒体音量百分比，不读写音量；数值由调用方在调完系统音量后传入。
 */
public final class RoundVolumeOverlay {

    /** 累计转动的轴值达到该阈值才显示浮层（标准一格 = 1.0） */
    static final float REVEAL_THRESHOLD = 0.6f;
    /** 最后一次操作后自动隐藏的延时 */
    static final long HIDE_DELAY_MS = 3000L;

    private final View root;
    private final TextView text;
    private final ProgressBar bar;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final float density;
    private float revealAccum;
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
     * 表冠输入一次：先累计显示角度，达到阈值才出现；返回本次是否已显示浮层。
     *
     * @param axis   本次表冠轴值（AXIS_SCROLL / AXIS_VSCROLL，可正可负）
     * @param percent 当前系统媒体音量百分比 0~100
     */
    public boolean onAxis(float axis, int percent) {
        if (root == null || axis == 0f || Float.isNaN(axis)) return false;
        revealAccum += Math.abs(axis);
        if (!showing && revealAccum < REVEAL_THRESHOLD) return false;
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
            revealAccum = 0f;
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
        if (bar != null) bar.setProgress(value);
    }

    private void scheduleHide() {
        handler.removeCallbacks(hideRunnable);
        handler.postDelayed(hideRunnable, HIDE_DELAY_MS);
    }

    private void hide() {
        if (root == null || !showing) return;
        showing = false;
        revealAccum = 0f;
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
        revealAccum = 0f;
        if (root != null) {
            root.animate().cancel();
            root.setVisibility(View.GONE);
            root.setAlpha(0f);
        }
    }
}
