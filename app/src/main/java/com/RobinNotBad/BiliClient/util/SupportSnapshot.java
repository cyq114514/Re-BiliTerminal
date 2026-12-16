package com.RobinNotBad.BiliClient.util;

/** Formats only the small, explicitly listed configuration fields used for support. */
public final class SupportSnapshot {
    private SupportSnapshot() {}

    public static String format(String appVersion, int build, int api, int screenWidthDp,
                                boolean round, String preferredAbi) {
        return "Re：哔哩终端诊断摘要"
                + "\n应用版本：" + version(appVersion) + "（" + positive(build) + "）"
                + "\nAndroid API：" + positive(api)
                + "\n屏幕：" + (round ? "圆形" : "非圆形") + "，" + widthBand(screenWidthDp)
                + "\n设备首选架构：" + architecture(preferredAbi);
    }

    private static String version(String value) {
        return value != null && value.length() <= 32
                && value.matches("[0-9]+(?:[.][0-9]+){0,3}(?:[-.](?:alpha|beta|rc|dev)[0-9.]*)?")
                ? value : "未知";
    }

    private static String positive(int value) {
        return value > 0 ? Integer.toString(value) : "未知";
    }

    private static String widthBand(int width) {
        if (width <= 0) return "宽度未知";
        if (width < 240) return "小于 240 dp";
        if (width < 360) return "240–359 dp";
        if (width < 600) return "360–599 dp";
        return "600 dp 及以上";
    }

    private static String architecture(String abi) {
        if (abi == null) return "未知";
        switch (abi) {
            case "armeabi":
            case "armeabi-v7a": return "ARM 32 位";
            case "arm64-v8a": return "ARM 64 位";
            case "x86": return "x86 32 位";
            case "x86_64": return "x86 64 位";
            default: return "未知";
        }
    }
}
