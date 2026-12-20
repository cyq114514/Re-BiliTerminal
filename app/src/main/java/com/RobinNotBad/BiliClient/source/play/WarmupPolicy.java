package com.RobinNotBad.BiliClient.source.play;

final class WarmupPolicy {
    private WarmupPolicy() {}
    static boolean eligibleProgress(long position, long duration) {
        return duration > 0 && position >= 0 && position <= duration && position >= duration - duration / 5;
    }
    static boolean healthyBattery(int level, int scale) {
        return scale > 0 && level >= 0 && level <= scale && level * 100L >= scale * 30L;
    }
}
