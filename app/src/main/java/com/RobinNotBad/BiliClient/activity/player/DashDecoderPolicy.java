package com.RobinNotBad.BiliClient.activity.player;

/** IJK opens the FFmpeg codec context before selecting the MediaCodec pipeline. */
final class DashDecoderPolicy {
    private DashDecoderPolicy() {}

    // Zero leaves IJK's automatic thread selection untouched. A second worker
    // allows some parallelism if MediaCodec falls back internally to FFmpeg.
    static int videoThreads(int actualQn, int currentQn, boolean hardwareRequested) {
        int selected = actualQn > 0 ? actualQn : currentQn;
        return hardwareRequested && selected == 120 ? 2 : 0;
    }
}
