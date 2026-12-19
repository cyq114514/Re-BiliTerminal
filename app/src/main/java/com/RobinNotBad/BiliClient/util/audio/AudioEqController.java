package com.RobinNotBad.BiliClient.util.audio;

import android.media.audiofx.Equalizer;

import com.RobinNotBad.BiliClient.util.Logu;

/**
 * 听歌模式系统级 Equalizer 包装器。
 *
 * <p>兼容 minSdk 19 与精简手表 ROM（部分手表删掉 AudioEffect 服务/没有相应 native 库，
 * 构造 Equalizer 会抛 RuntimeException / UnsupportedOperationException / UnsatisfiedLinkError）：
 * 所有系统调用都包在 try/catch(Throwable) 内，失败静默降级为原声并返回 false，
 * 绝不崩溃、不影响播放器继续播放。
 *
 * <p>生命周期：每次实际播放实例准备好后 bind 到它的 audioSessionId（设备重新创建 Equalizer）；
 * 切歌/释放播放器/服务销毁时 release（关闭并释放原生音效对象）。所有方法同步，
 * 只使用一个系统 Equalizer 实例，避免累积多个 effect 占 DSP 资源。
 */
public final class AudioEqController {
    private static final String TAG = "AudioEqController";

    private Equalizer equalizer;
    private int attachedSessionId = 0;

    /**
     * 绑定到音频会话并应用当前 EQ 设置。
     *
     * @return true = 已应用（或不需要应用）；false = 当前会话/设备无法应用（调用方按原声处理）
     */
    public synchronized boolean attach(int audioSessionId, boolean enabled, AudioEqPreset preset, int[] customBands) {
        if (preset == null) preset = AudioEqPreset.ORIGINAL;
        if (!enabled || preset == AudioEqPreset.ORIGINAL) {
            // 原声/关闭：主动释放硬件音效，省电且避免残留底噪与底包处理
            releaseEqualizer();
            attachedSessionId = audioSessionId;
            return true;
        }
        if (audioSessionId <= 0) {
            releaseEqualizer();
            return false;
        }
        if (attachedSessionId != audioSessionId || equalizer == null) {
            releaseEqualizer();
            attachedSessionId = audioSessionId;
            equalizer = createEqualizer(audioSessionId);
            if (equalizer == null) return false;
        }
        return applyInternal(equalizer, preset, customBands);
    }

    private static Equalizer createEqualizer(int sessionId) {
        try {
            return new Equalizer(0, sessionId);
        } catch (Throwable t) {
            Logu.d(TAG, "设备不支持系统 Equalizer，已静默降级为原声: " + t);
            return null;
        }
    }

    private boolean applyInternal(Equalizer eq, AudioEqPreset preset, int[] customBands) {
        try {
            int bands = eq.getNumberOfBands();
            short[] range = eq.getBandLevelRange();
            if (bands <= 0 || range == null || range.length < 2) {
                Logu.d(TAG, "Equalizer 无可用频段，已降级为原声");
                releaseEqualizer();
                return false;
            }
            short minLevel = range[0];
            short maxLevel = range[1];
            for (int b = 0; b < bands; b++) {
                short bandShort = (short) b;
                int centerHz = Math.max(30, eq.getCenterFreq(bandShort) / 1000);
                short target = AudioEqPolicy.bandLevelForHz(preset, customBands, centerHz,
                        minLevel, maxLevel);
                eq.setBandLevel(bandShort, target);
            }
            if (eq.setEnabled(true) != android.media.audiofx.AudioEffect.SUCCESS || !eq.getEnabled()) {
                releaseEqualizer();
                return false;
            }
            return true;
        } catch (Throwable t) {
            Logu.d(TAG, "应用均衡器失败，已释放并降级为原声: " + t);
            releaseEqualizer();
            return false;
        }
    }

    private void releaseEqualizer() {
        Equalizer eq = equalizer;
        equalizer = null;
        if (eq != null) {
            try {
                eq.setEnabled(false);
            } catch (Throwable ignored) {
            }
            try {
                eq.release();
            } catch (Throwable ignored) {
            }
        }
    }

    /** 释放系统音效对象（切歌/停止/服务销毁）。可重复调用。 */
    public synchronized void release() {
        releaseEqualizer();
        attachedSessionId = 0;
    }

    /** 当前是否持有已创建的系统 Equalizer（测试/诊断用）。 */
    public synchronized boolean hasEqualizer() {
        return equalizer != null;
    }
}