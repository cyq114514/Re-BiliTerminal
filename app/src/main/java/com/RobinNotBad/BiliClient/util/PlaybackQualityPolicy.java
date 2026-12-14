package com.RobinNotBad.BiliClient.util;

/**
 * 播放清晰度的纯逻辑策略：把「手动选的画质」和「按网络取的默认画质」合成一个最终请求值。
 *
 * <p>约定：
 * <ul>
 *   <li>手动选过就永远优先，不会被网络默认值覆盖；</li>
 *   <li>未选过时按网络取默认；网络识别不了就回退全局默认；</li>
 *   <li>-1 表示“跟随全局”，不是合法画质，只在网络分档里出现。</li>
 * </ul>
 */
public final class PlaybackQualityPolicy {
    public static final int UNKNOWN = 0, MOBILE = 1, WIFI = 2, INHERIT = -1;

    private PlaybackQualityPolicy() {
    }

    /** 按偏好从低到高排列，设置页与播放选轨共享同一份档位。 */
    public static java.util.LinkedHashMap<String, Integer> choices(boolean dash) {
        java.util.LinkedHashMap<String, Integer> levels = new java.util.LinkedHashMap<>();
        levels.put("360P", 16);
        if (dash) levels.put("480P", 32);
        levels.put("720P", 64);
        if (dash) levels.put("720P 60帧", 74);
        levels.put("1080P", 80);
        if (dash) {
            levels.put("1080P 高码率", 112);
            levels.put("1080P 60帧", 116);
            levels.put("4K 超清", 120);
        }
        return levels;
    }

    private static final java.util.Set<Integer> SUPPORTED = new java.util.HashSet<>(
            choices(IjkBackend.supportsDash()).values());

    public static boolean valid(int quality) {
        return SUPPORTED.contains(quality);
    }

    /** 关闭分轨时临时映射到不高于原偏好的单文件档位，不改写已保存的清晰度。 */
    public static int effective(int quality) {
        if (IjkBackend.dashEnabled() || !valid(quality)) return quality;
        return quality >= 80 ? 80 : quality >= 64 ? 64 : 16;
    }

    /** 仅用于文案；没有服务端/选轨档位时不猜测。 */
    public static String qualityLabel(int quality) {
        for (java.util.Map.Entry<String, Integer> entry : choices(true).entrySet()) {
            if (entry.getValue() == quality) return entry.getKey();
        }
        return null;
    }

    public static boolean isKnownDowngrade(int requested, int actual) {
        return requested > actual && qualityLabel(requested) != null && qualityLabel(actual) != null;
    }

    public static int resolve(int network, int global, int mobile, int wifi) {
        int fallback = valid(global) ? global : 16;
        int choice = network == MOBILE ? mobile : network == WIFI ? wifi : INHERIT;
        if (choice == INHERIT || !valid(choice)) return fallback;
        return choice;
    }

    public static int request(int manual, int network, int global, int mobile, int wifi) {
        return effective(valid(manual) ? manual : resolve(network, global, mobile, wifi));
    }
}
