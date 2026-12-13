package com.RobinNotBad.BiliClient.activity.player;

import com.RobinNotBad.BiliClient.model.SubtitleLink;

import java.util.Locale;

/** Startup modes from BiliTerminal-RE PlayerDefaults (163ebd64, GPLv3), independently implemented. */
public final class PlayerSubtitlePreference {
    public static final String KEY_START_MODE = "player_subtitle_start_mode";
    public static final int DEFAULT_MANUAL = 0;
    public static final int AUTO_CHINESE = 1;
    public static final int START_OFF = 2;

    enum Action { NONE, PICK, CHINESE }

    private PlayerSubtitlePreference() {}

    static Action startAction(int mode, boolean autoPicker) {
        if (mode == AUTO_CHINESE) return Action.CHINESE;
        if (mode == START_OFF) return Action.NONE;
        return autoPicker ? Action.PICK : Action.NONE;
    }

    static boolean usable(SubtitleLink item) {
        return item != null && item.id != -1L && item.url != null
                && !item.url.isEmpty() && !"null".equals(item.url);
    }

    static boolean isAi(SubtitleLink item) {
        String label = normalizedLabel(item.lang);
        return item.isAI || label.startsWith("ai-") || label.contains("自动生成")
                || label.contains("自動生成") || label.contains("自动字幕");
    }

    static int pickChinese(SubtitleLink[] items, boolean allowAi) {
        if (items == null) return -1;
        int firstAi = -1;
        for (int i = 0; i < items.length; i++) {
            SubtitleLink item = items[i];
            if (!usable(item) || !isChinese(item.lang)) continue;
            if (!isAi(item)) return i;
            if (allowAi && firstAi < 0) firstAi = i;
        }
        return firstAi;
    }

    private static String normalizedLabel(String label) {
        String text = label == null ? "" : label.trim().toLowerCase(Locale.ROOT).replace('_', '-');
        return text.endsWith(".json") ? text.substring(0, text.length() - 5) : text;
    }

    static boolean isChinese(String label) {
        String text = normalizedLabel(label);
        if (text.startsWith("ai-")) text = text.substring(3);
        return text.equals("zh") || text.startsWith("zh-")
                || text.startsWith("中文") || text.startsWith("简体中文") || text.startsWith("繁体中文")
                || text.startsWith("簡體中文") || text.startsWith("繁體中文");
    }

    /** All operations on the UI thread. An explicit picker/action beats any startup action. */
    static final class Session {
        private int epoch;
        private boolean manual;

        int begin(boolean userAction) {
            if (!userAction && manual) return -1;
            if (userAction) manual = true;
            return ++epoch;
        }

        boolean current(int ticket) {
            return ticket > 0 && ticket == epoch;
        }

        void reset() {
            epoch++;
            manual = false;
        }
    }
}
