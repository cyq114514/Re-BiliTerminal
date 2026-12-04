package com.RobinNotBad.BiliClient.util.audio;

/**
 * LAME 编码器的 Java 封装（JNI 实现在 {@code app/src/main/cpp/lame_jni.c}）。
 *
 * <p>输入是 16bit 交错 PCM（MediaCodec 解码 AAC 得到），输出是 mp3 字节流。
 * 一个实例只能编一条流；用完必须 {@link #close()}。
 *
 * <p>{@code libmp3lame.so} 只随 armeabi-v7a（release）与 x86（debug）打包，
 * 加载失败时 {@link #isAvailable()} 返回 false，调用方应直接隐藏导出入口而不是崩溃。
 */
public final class Mp3Encoder {

    private static final boolean LIB_LOADED;

    static {
        boolean loaded = false;
        try {
            System.loadLibrary("mp3lame");
            loaded = true;
        } catch (Throwable ignored) {
            //设备 ABI 不在打包范围（如 arm64 但走 v7a 兼容层异常）
        }
        LIB_LOADED = loaded;
    }

    /** 本机是否具备 mp3 编码能力（so 是否加载成功） */
    public static boolean isAvailable() {
        return LIB_LOADED;
    }

    private long handle;
    private final int channels;

    /**
     * @param sampleRate   源采样率（Hz），LAME 支持 8k-48k
     * @param channels     1 或 2；多声道源需调用方先降混
     * @param bitrateKbps  CBR 码率，建议 192
     */
    public Mp3Encoder(int sampleRate, int channels, int bitrateKbps) {
        this.channels = channels;
        if (LIB_LOADED && sampleRate > 0 && channels >= 1 && channels <= 2) {
            this.handle = nativeInit(sampleRate, sampleRate, channels, bitrateKbps);
        }
    }

    public boolean isReady() {
        return handle != 0;
    }

    /**
     * 编码一段 PCM。
     *
     * @param pcm               交错 short 数组，长度必须 = samplesPerChannel * channels
     * @param samplesPerChannel 每声道样本数
     * @return mp3 字节（可能为空数组或 null）
     */
    public byte[] encode(short[] pcm, int samplesPerChannel) {
        if (handle == 0 || pcm == null || samplesPerChannel <= 0) return null;
        try {
            return nativeEncode(handle, pcm, samplesPerChannel);
        } catch (Throwable t) {
            return null;
        }
    }

    /** 收尾：把编码器里剩余的帧吐出来 */
    public byte[] flush() {
        if (handle == 0) return null;
        try {
            return nativeFlush(handle);
        } catch (Throwable t) {
            return null;
        }
    }

    public void close() {
        if (handle != 0) {
            try {
                nativeClose(handle);
            } catch (Throwable ignored) {
            }
            handle = 0;
        }
    }

    public int getChannels() {
        return channels;
    }

    private static native long nativeInit(int inSampleRate, int outSampleRate, int channels, int bitrateKbps);

    private static native byte[] nativeEncode(long handle, short[] pcm, int samplesPerChannel);

    private static native byte[] nativeFlush(long handle);

    private static native void nativeClose(long handle);
}
