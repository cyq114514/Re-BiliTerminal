package com.RobinNotBad.BiliClient.util.audio;

import android.media.audiofx.LoudnessEnhancer;

import com.RobinNotBad.BiliClient.util.Logu;

/**
 * 听歌模式响度增强（>100% 音量）系统级 LoudnessEnhancer 包装器。
 *
 * <p>与现有 ijk 软件增益（0~100% `player_volume_gain`）独立：不改变 setVolume 语义，
 * 只用系统效果把整个音频会话按目标毫贝放大（125% ≈ +1.75dB，150% = +3.5dB）。
 *
 * <p>兼容 minSdk 19（LoudnessEnhancer API 19 引入）与精简手表 ROM（删了 AudioEffect 服务时
 * 构造会抛 RuntimeException/UnsupportedOperationException/UnsatisfiedLinkError）：
 * 全部调用 try/catch(Throwable)，失败返回 false，调用方按 100% 处理并提示，不影响播放。
 *
 * <p>生命周期：每次实际播放实例 prepared 后绑定其 audioSessionId；切歌/释放/销毁时 release。
 */
public final class AudioLoudnessController {
    private static final String TAG = "AudioLoudnessController";

    private LoudnessEnhancer enhancer;
    private int attachedSessionId = 0;

    /**
     * 绑定音频会话并应用响度放大。
     *
     * @param boostMillibels 目标增益（毫贝）；<=0 表示不放大，直接关闭并释放
     * @return true = 已生效（或不需要放大）；false = 当前设备/会话不支持
     */
    public synchronized boolean attach(int audioSessionId, int boostMillibels) {
        if (boostMillibels <= 0 || audioSessionId <= 0) {
            releaseEnhancer();
            attachedSessionId = audioSessionId > 0 ? audioSessionId : 0;
            return boostMillibels <= 0;
        }
        if (attachedSessionId != audioSessionId || enhancer == null) {
            releaseEnhancer();
            attachedSessionId = audioSessionId;
            enhancer = createEnhancer(audioSessionId);
            if (enhancer == null) return false;
        }
        return applyInternal(enhancer, boostMillibels);
    }

    private static LoudnessEnhancer createEnhancer(int sessionId) {
        try {
            return new LoudnessEnhancer(sessionId);
        } catch (Throwable t) {
            Logu.d(TAG, "设备不支持 LoudnessEnhancer，已降级为 100%: " + t);
            return null;
        }
    }

    private boolean applyInternal(LoudnessEnhancer target, int boostMillibels) {
        try {
            target.setTargetGain(boostMillibels);
            if (target.setEnabled(true) != android.media.audiofx.AudioEffect.SUCCESS || !target.getEnabled()) {
                releaseEnhancer();
                return false;
            }
            return true;
        } catch (Throwable t) {
            Logu.d(TAG, "设置响度增强失败，已释放并降级: " + t);
            releaseEnhancer();
            return false;
        }
    }

    private void releaseEnhancer() {
        LoudnessEnhancer target = enhancer;
        enhancer = null;
        if (target != null) {
            try {
                target.setEnabled(false);
            } catch (Throwable ignored) {
            }
            try {
                target.release();
            } catch (Throwable ignored) {
            }
        }
    }

    /** 释放系统音效对象。可重复调用。 */
    public synchronized void release() {
        releaseEnhancer();
        attachedSessionId = 0;
    }

    /** 当前是否持有已创建的 LoudnessEnhancer（测试/诊断用）。 */
    public synchronized boolean hasEnhancer() {
        return enhancer != null;
    }
}