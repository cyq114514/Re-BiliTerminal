package com.RobinNotBad.BiliClient.util;

import android.content.SharedPreferences;
import android.os.Build;

import com.RobinNotBad.BiliClient.activity.video.QuickCacheQuality;
import com.RobinNotBad.BiliClient.model.AudioQueue;
import com.RobinNotBad.BiliClient.source.SourcePreferenceStore;
import com.RobinNotBad.BiliClient.ui.theme.ThemeManager;

import java.util.HashMap;
import java.util.Map;

/**
 * Stable preferences in the default file. Never materialize defaults on read.
 * Device consent, account state, dynamic defaults and caches keep their own codecs.
 */
public final class SettingSchema {
    private SettingSchema() {}

    private static final Map<String, Rule> RULES = new HashMap<>();
    private static final Rule VISIBLE = new Rule(true, 0, 1);

    static {
        flags(true, SharedPreferencesUtil.ASYNC_INFLATE_ENABLE, SharedPreferencesUtil.AUDIO_FAST_LOAD,
                SharedPreferencesUtil.AUDIO_LYRIC_NETEASE, SharedPreferencesUtil.AUTO_REFRESH_ON_ENTER,
                "battery_low_alert_enable", "cast_capsule", "copy_enable", "cover_play_enable",
                "creative_enable", SharedPreferencesUtil.DOWNLOAD_MP4_RESUME,
                SharedPreferencesUtil.DYNAMIC_UPDATE_CHECK_ENABLE, "fav_notice", "home_app_recommend",
                "like_one_triple", SharedPreferencesUtil.LINK_ENABLE, SharedPreferencesUtil.LOAD_TRANSITION,
                "marquee_enable", SharedPreferencesUtil.MESSAGE_UPDATE_CHECK_ENABLE,
                SharedPreferencesUtil.NEW_DANMAKU_API, SharedPreferencesUtil.NIGHT_REMINDER_ENABLE,
                "player_codec", "player_danmaku_airborne", "player_danmaku_allowoverlap",
                "player_danmaku_feed_mode", "player_danmaku_showsender", "player_doublemove",
                "player_doubletap_reset_first", "player_from_last", "player_local_resume", "player_longclick",
                SharedPreferencesUtil.PLAYER_MUTE_MODE, "player_pause_bg_music",
                SharedPreferencesUtil.PLAYER_QOOKIE_ICON_FOLLOW_THEME,
                SharedPreferencesUtil.PLAYER_QOOKIE_LOCK_ENABLE,
                SharedPreferencesUtil.PLAYER_QOOKIE_PLUS_BOTTOM_ENABLE,
                SharedPreferencesUtil.PLAYER_QOOKIE_PLUS_LEFT_ENABLE,
                SharedPreferencesUtil.PLAYER_QOOKIE_PLUS_RIGHT_ENABLE,
                SharedPreferencesUtil.PLAYER_QOOKIE_PLUS_TOP_ENABLE, "player_scale", "player_seek_buttons",
                "player_show_clock", "player_subtitle_autoshow", "player_swipe_seek",
                "player_ui_showDanmakuBtn", "player_ui_showPageBtn", "player_ui_showQualityBtn",
                "player_ui_showRotateBtn", SharedPreferencesUtil.PRIVATE_MSG_AUTO_READ_ENABLE,
                SharedPreferencesUtil.PRIVATE_MSG_WARN_ENABLE,
                SharedPreferencesUtil.QOOKIE_PM_LONG_PRESS_BOTTOM, SharedPreferencesUtil.QOOKIE_QUICK_LABELS,
                SharedPreferencesUtil.RECENT_UP_DISPLAY_ENABLE, SharedPreferencesUtil.REFIX_MSG_BUBBLE,
                SharedPreferencesUtil.HIWEAR_ANNOUNCEMENT_AUTO_CHECK,
                SharedPreferencesUtil.SHORT_VIDEO_FORK_POLICY,
                SharedPreferencesUtil.REFIX_NETWORK_RESTORE_TOAST,
                SharedPreferencesUtil.REFIX_REPLY_TIMESTAMP_LINK, SharedPreferencesUtil.REFIX_VOLUME_KEY_ADJUST,
                SharedPreferencesUtil.REFIX_VOLUME_PAUSE_VIDEO, "related_enable",
                SharedPreferencesUtil.REPLY_MARQUEE_NAME, "save_ban_gallery", "search_suggestions_enable",
                SharedPreferencesUtil.SNACKBAR_ENABLE, SharedPreferencesUtil.SPLASH_NEW_UI, "tags_enable",
                SharedPreferencesUtil.UPDATE_CHECK_ON_START, SharedPreferencesUtil.VIDEO_SUMMARY_NOTE_ENABLE);
        flags(false, SharedPreferencesUtil.USE_SYSTEM_IMAGE_PICKER, "back_disable", "danmaku_auto_load_limit",
                SharedPreferencesUtil.CACHE_AUTO_CLEAN,
                SharedPreferencesUtil.API_ERROR_DETAIL, "dev_download_old", "dev_http_trace", "dev_log_file",
                "dev_logd", "dev_logi", "dev_logv", "dev_player_rotate_software", "diag_readback",
                "download_summary_failures", "fav_single", SharedPreferencesUtil.FOLDED_REPLY_HINT,
                SharedPreferencesUtil.REPLY_LEGACY_PAGING,
                SharedPreferencesUtil.REFIX_NOTIFY_ENABLE,
                SharedPreferencesUtil.FOLLOW_GROUP_MODE,
                SharedPreferencesUtil.GLOBAL_UNREAD_BUBBLE_ENABLE, SharedPreferencesUtil.HOME_LONG_PRESS_MENU,
                "image_no_load_onscroll", "image_request_jpg", "live_by_guest",
                SharedPreferencesUtil.MENU_PRIVATE_DND, SharedPreferencesUtil.NO_MEDAL,
                SharedPreferencesUtil.NO_VIP_COLOR, SharedPreferencesUtil.PAGE_ECHO_TIPS, "player_audio",
                "player_audio_only", "player_auto_next_default", "player_autolandscape", "player_background",
                "player_battery_audio_offer", "player_danmaku_forceR2L", "player_danmaku_mergeduplicate",
                DashCoreTrace.KEY_DIAGNOSTICS, DashCoreTrace.KEY_PARALLEL, "player_doubletap_seek",
                SharedPreferencesUtil.PLAYER_HIDE_PLAY_BUTTON, "player_high_energy", "player_interaction_debug",
                "player_interaction_portrait", SharedPreferencesUtil.PLAYER_LOAD_TRACE, "player_loop",
                SharedPreferencesUtil.PLAYER_MEDIA_SESSION_ENABLE,
                SharedPreferencesUtil.PLAYER_QOOKIE_GLOBAL_ENABLE, "player_show_online",
                "player_show_viewpoints", "player_speed_remember", "player_subtitle_ai_allowed",
                "player_zoom_boundary_haptic", SharedPreferencesUtil.PRIVACY_MODE,
                SharedPreferencesUtil.PRIVATE_MSG_LEGACY_LAYOUT,
                SharedPreferencesUtil.PRIVATE_MSG_UNREAD_BADGE_ENABLE, SharedPreferencesUtil.QOOKIE_MENU_ENABLE,
                SharedPreferencesUtil.QOOKIE_MENU_HIDE_CONTENT, SharedPreferencesUtil.QOOKIE_MENU_SHOW_LABELS,
                SharedPreferencesUtil.QOOKIE_PM_COMPOSE_ENABLE, SharedPreferencesUtil.QOOKIE_QUICK_ENABLE,
                SharedPreferencesUtil.REFIX_DEFAULT_MUTE, SharedPreferencesUtil.REFIX_IMAGE_DISABLE_SWIPE,
                SharedPreferencesUtil.REPLY_LONG_CLICK_MENU, SharedPreferencesUtil.RESUME_PAGE_ENABLE,
                SharedPreferencesUtil.SCREEN_KEEP_ON_ENABLE,
                SharedPreferencesUtil.SEARCH_DEFAULT_CONTENT_ENABLE, "search_hot_enable",
                SharedPreferencesUtil.SHORT_VIDEO_HOME_FEED, "short_video_prebuffer", "splash_wait_requests",
                SharedPreferencesUtil.DISABLE_ANIMATION, "ui_rotatory_image_zoom", "ui_rotatory_video_zoom");
        flags(SourcePreferenceStore.DEFAULT_SNIFF, SourcePreferenceStore.KEY_SNIFF);
        flags(false, IjkBackend.DASH_KEY,
                ScreenProfile.KEY_ROUND_ENABLED, SharedPreferencesUtil.PLAYER_UI_LEGACY_CONTROL,
                SharedPreferencesUtil.QUICK_SWIPE_ENABLE);
        flags(Build.VERSION.SDK_INT < 26, "player_display");
        clampedInt(SharedPreferencesUtil.UI_CARD_RADIUS, 10, 0, 24, 0, 24);
        clampedInt(SharedPreferencesUtil.UI_CARD_STROKE, 100, 0, 100, 0, 100);
        // DesignTokens accepted 20–300 on disk, although the editor offers only 50–150.
        clampedInt(SharedPreferencesUtil.UI_ANIM_SCALE, 100, 50, 150, 20, 300);
        clampedInt(SharedPreferencesUtil.UI_PANEL_ALPHA, 0, 0, 100, 0, 100);
        //旧全局键仅保留导入/兼容读取；新值按页面独立设置
        clampedInt(SharedPreferencesUtil.ROTARY_SENSITIVITY, 100, 50, 150, 50, 150);
        for (RotaryScrollHelper.RotaryPage page : RotaryScrollHelper.RotaryPage.values()) {
            clampedInt(page.prefKey(), page.defaultPercent,
                    RotaryScrollHelper.SENSITIVITY_MIN, RotaryScrollHelper.SENSITIVITY_MAX,
                    RotaryScrollHelper.SENSITIVITY_MIN, RotaryScrollHelper.SENSITIVITY_MAX);
        }
        //旧版两个倍率键只读兼容迁移，不再提供编辑入口；保留规则让旧备份可导入
        number("ui_rotatory_recycler", 0f, 0, 20);
        number("ui_rotatory_scroll", 0f, 0, 20);
        number("ui_rotatory_image_zoom_step", 0f, 0, 3);
        number("ui_rotatory_video_zoom_step", 0f, 0, 3);
        // The setup wizard historically allowed a wider range than the editor.
        number("dpi", 1f, 0.1, 10);
        for (String key : new String[]{"paddingH_percent", "paddingV_percent",
                "other_paddingH_percent", "other_paddingV_percent"}) number(key, 0, 0, 30);
        number(SharedPreferencesUtil.MYSPACE_GRID_COLUMNS, 3, 2, 3);
        number(ThemeManager.KEY_AMBIENT_PLACEMENT, 0, 0, 5);
        number(SharedPreferencesUtil.PLAYER_UI_STYLE, 0, 0, 2);
        number(SharedPreferencesUtil.PLAYER_QOOKIE_BG_ALPHA, 100, 0, 100);
        number(SharedPreferencesUtil.PLAYER_QOOKIE_ORBIT_RADIUS, 135f, 135, 150);
        number(SharedPreferencesUtil.QOOKIE_MENU_BUTTON_RING, 111f, 102, 113);
        number(SharedPreferencesUtil.PLAYER_QOOKIE_MORE_SIDE, 0, 0, 1);
        number(SharedPreferencesUtil.PLAYER_DEFAULT_ZOOM, 1f, 1, 5);
        number(SharedPreferencesUtil.QOOKIE_MENU_CROWN_MODE, 0, 0, 2);
        number(SharedPreferencesUtil.QOOKIE_MENU_LABEL_SP, 10f, 6, 18);
        number(SharedPreferencesUtil.QOOKIE_MENU_LABEL_RADIUS, 12f, 8, 18);
        number(SharedPreferencesUtil.QOOKIE_QUICK_SIZE, 100, 60, 160);
        number(SharedPreferencesUtil.QOOKIE_QUICK_OFFSET_X, 0, -80, 80);
        number(SharedPreferencesUtil.QOOKIE_QUICK_LABEL_SP, 11, 8, 24);
        number(SharedPreferencesUtil.API_RETRY_INTERVAL_SECONDS, 0.1f, 0, Float.MAX_VALUE);
        number(SharedPreferencesUtil.API_RETRY_MAX_TIMES, 5, 1, Integer.MAX_VALUE);
        number(IjkBackend.DASH_ENGINE_KEY, IjkBackend.DASH_ENGINE_DEFAULT, 0, 1);
        number(NetworkPlaybackQuality.DEFAULT, 16, 0, Integer.MAX_VALUE);
        number(NetworkPlaybackQuality.MOBILE, -1, -1, Integer.MAX_VALUE);
        number(NetworkPlaybackQuality.WIFI, -1, -1, Integer.MAX_VALUE);
        number(FixedPlaybackQuality.KEY, 0, 0, 8);
        number(QuickCacheQuality.PREF_KEY, 0, 0, 6);
        // 读取和导入均严格校验档位；非法值回退 64MB，不能误选较低的自动档。
        number(SharedPreferencesUtil.CACHE_IMAGE_LIMIT, ImageCacheBudget.DEFAULT_INDEX, 0, 3);
        number(RecommendationLayout.KEY, RecommendationLayout.FOLLOW, 0, RecommendationLayout.TWO_COLUMNS);
        number(AudioQueue.KEY_AUDIO_PLAY_MODE, AudioQueue.MODE_LIST_LOOP, 0, AudioQueue.MODE_RANDOM);
        // Strict old index preservation. Missing or invalid values use the legacy 80MB.
        number(SharedPreferencesUtil.CACHE_AUDIO_LIMIT, AudioCacheBudget.DEFAULT_INDEX, 0, 4);
        number(SharedPreferencesUtil.AUDIO_PLAYBACK_SPEED, 1f, 0.25f, 3);
        number("player_volume_gain", 100f, 0, 100);
        number("player_doubletap_seek_seconds", 10, 1, Integer.MAX_VALUE / 1000);
        number(PlayerSeekPolicies.KEY_SWIPE_SEEK_SCALE, 1f, 0.25f, 3);
        number("player_danmaku_max_visible", 30, -1, Integer.MAX_VALUE);
        number("player_danmaku_maxline", 15, 0, Integer.MAX_VALUE);
        number("player_danmaku_transparency", 0.5f, 0, 1);
        number("player_danmaku_speed", 1f, Float.MIN_VALUE, Float.MAX_VALUE);
        number("player_danmaku_size", 0.7f, Float.MIN_VALUE, Float.MAX_VALUE);
        number("player_subtitle_text_size", 11f, Float.MIN_VALUE, Float.MAX_VALUE);
        number("player_subtitle_offset_y", 0, Integer.MIN_VALUE, Integer.MAX_VALUE);
        number("player_subtitle_delta", 0.3f, -Float.MAX_VALUE, Float.MAX_VALUE);
        number("player_interaction_choice_size", 17f, Float.MIN_VALUE, Float.MAX_VALUE);
    }

    private static void flags(boolean value, String... keys) {
        Rule flag = new Rule(value, 0, 1);
        for (String key : keys) RULES.put(key, flag);
    }

    private static void number(String key, Number value, double min, double max) {
        RULES.put(key, new Rule(value, min, max));
    }

    private static void clampedInt(String key, int value, int editMin, int editMax, int readMin, int readMax) {
        RULES.put(key, new Rule(value, editMin, editMax, readMin, readMax));
    }

    static Rule rule(String key) {
        if (key != null && key.startsWith("player_qookie_more_show_") && key.length() > 24) return VISIBLE;
        return RULES.get(key);
    }

    public static String defaultText(String key, String fallback) {
        Rule rule = rule(key);
        return rule == null ? fallback : rule.initial.toString();
    }

    public static boolean accepts(String key, Number value) {
        Rule rule = rule(key);
        if (rule != null) return rule.normalize(key, value) != null;
        return !(value instanceof Float) || (!Float.isInfinite(value.floatValue()) && !Float.isNaN(value.floatValue()));
    }

    static final class Rule {
        final Object initial;
        final double min, max;

        final int readMin, readMax;

        Rule(Object initial, double min, double max) {
            this(initial, min, max, 1, 0); // Empty interval: strict reads, like imports.
        }

        Rule(Object initial, double min, double max, int readMin, int readMax) {
            this.readMin = readMin;
            this.readMax = readMax;
            this.initial = initial;
            this.min = min;
            this.max = max;
        }

        /** Reading legacy data is not an edit: preserve the previous consumers' clamp,
         * without rewriting the disk, widening edit/import limits or coercing malformed data. */
        int readInt(String key, Object stored, int fallback) {
            if (readMin <= readMax && stored instanceof Number) {
                double n = ((Number) stored).doubleValue();
                if (n == (int) n) return Math.max(readMin, Math.min(readMax, (int) n));
            }
            Object value = normalize(key, stored);
            return value instanceof Integer ? (Integer) value : fallback;
        }

        /** null means reject the import or leave the original disk value alone. */
        Object normalize(String key, Object value) {
            if (initial instanceof Boolean) {
                if (value instanceof Boolean) return value;
                if ("true".equalsIgnoreCase(String.valueOf(value))) return true;
                if ("false".equalsIgnoreCase(String.valueOf(value))) return false;
                if (value instanceof Number) {
                    double index = ((Number) value).doubleValue();
                    if (index == 0 || index == 1) {
                        if (SharedPreferencesUtil.PLAYER_MUTE_MODE.equals(key)) return index == 0;
                        if (!IjkBackend.DASH_KEY.equals(key)) return index == 1;
                    }
                }
                return null;
            }
            if (value instanceof String) {
                try {
                    value = Double.valueOf(((String) value).trim());
                } catch (NumberFormatException invalid) {
                    return null;
                }
            }
            if (!(value instanceof Number)) return null;
            double n = ((Number) value).doubleValue();
            if (!(n >= min && n <= max)) return null;
            if (initial instanceof Integer) {
                if (n != (int) n) return null;
                int i = (int) n;
                if (NetworkPlaybackQuality.DEFAULT.equals(key) || NetworkPlaybackQuality.MOBILE.equals(key)
                        || NetworkPlaybackQuality.WIFI.equals(key)) {
                    if (i != -1 && !PlaybackQualityPolicy.valid(i)) return null;
                }
                return i;
            }
            float f = (float) n;
            if (PlayerSeekPolicies.KEY_SWIPE_SEEK_SCALE.equals(key)
                    && Math.abs(PlayerSeekPolicies.swipeScale(f) - f) >= 0.005f) return null;
            return f;
        }
    }

    static void stage(SharedPreferences.Editor editor, String key, Object normalized) {
        if (normalized instanceof Boolean) editor.putBoolean(key, (Boolean) normalized);
        else if (normalized instanceof Integer) editor.putInt(key, (Integer) normalized);
        else if (normalized instanceof Float) editor.putFloat(key, (Float) normalized);
        else throw new IllegalArgumentException("Unsupported setting type");
    }
}
