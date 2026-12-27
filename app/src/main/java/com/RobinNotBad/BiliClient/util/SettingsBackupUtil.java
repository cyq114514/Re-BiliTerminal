package com.RobinNotBad.BiliClient.util;

import android.content.Context;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Environment;

import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.util.Map;

/**
 * 设置导入/导出工具。
 *
 * <p>把应用默认 SharedPreferences（"default"）序列化为一个 JSON 文件，导出到公开外部存储
 * {@code 0/bilibili/备份}（用户能在任何文件管理器里直接找到，测29：原来写应用私有目录导致
 * "点了导出却找不到文件"）；导入从用户选择的 Uri 读取，恢复后可选择删除源文件。
 * 出于安全，Cookie 相关键默认排除，只有显式 includeCookie=true 才写入（调用方须先弹强烈警告）。
 */
public final class SettingsBackupUtil {

    private SettingsBackupUtil() { }

    /** 导出文件名。 */
    public static final String EXPORT_FILE_NAME = "settings_backup.json";

    /**
     * JSON 内嵌的类型元数据键：记录每个键导出时的真实 SP 类型。
     * org.json 解析数字只会给出 Integer/Double，不记类型就无法把 Long/Float 正确还原。
     */
    private static final String TYPES_KEY = "_types";

    /** SP 内部键：保存最近一次备份的类型快照，供启动自愈修复已损坏的安装（不参与导出）。 */
    private static final String SNAPSHOT_KEY = "__backup_types";

    /**
     * 导出目录（相对外部存储根）：{@code 0/bilibili/备份}。
     * 用户反馈"导出没反应"的根因是旧版写进 {@code getFilesDir()/backup}，文件管理器看不到。
     */
    public static final String EXPORT_SUB_DIR = "bilibili/备份";

    /** 导出目录：外部存储根/bilibili/备份。调用前由 Activity 申请存储权限。 */
    public static File getExportDir() {
        return new File(Environment.getExternalStorageDirectory(), EXPORT_SUB_DIR);
    }

    /** 导出文件。 */
    public static File getExportFile() {
        return new File(getExportDir(), EXPORT_FILE_NAME);
    }

    /**
     * 敏感键：默认导出（includeCookie=false）一律排除，只有 includeCookie=true 才写入。
     *
     * <p>口径是「登录凭据 / 账号身份 / 设备指纹 Cookie / 隐私锁密码 / 接口签名密钥」，
     * 不只排除 cookies 这一个键：UI 承诺"默认导出不含登录 Cookie"
     * （{@code activity_setting_backup.xml}），而 account_list 嵌套了每个账号的完整
     * 凭据（cookies/refresh_token/access_key/csrf）、bili_ticket 是风控票据、
     * privacy_lock_password_hash 是密码哈希——漏掉任何一个都让承诺落空（审查 P1）。
     * 本清单只影响默认导出；includeCookie=true 路径仍可迁移原有哔哩账号凭据；设备同意与 HiWear 本机凭据除外。
     *
     * <p>维护约束：新增凭据类 SP 键必须同步加入本清单，由
     * {@code SettingsBackupTypesTest.defaultExportExcludesAllCredentialKeys} 钉死。
     */
    private static final String[] SENSITIVE_KEYS = {
            // 登录 Cookie / Token（原有）
            "cookies", "mid", "csrf", "access_key", "refresh_token", "cookie_refresh",
            // 多账号快照：AccountInfo.toJson() 内含 cookies/refresh_token/access_key/csrf
            "account_list", "current_account_mid",
            // 开发者功能使用的外部 API 凭据
            "dev_catgirl_apikey",
            // B 站风控登录票据
            "bili_ticket", "bili_ticket_expires",
            // 隐私锁密码哈希
            "privacy_lock_password_hash",
            // 番剧反代凭据
            "rb_token", "rb_tid", "rb_device",
            // 推荐接口签名凭据
            "home_app_recommend_access_key", "home_app_recommend_sign",
            // WBI 签名缓存密钥
            "wbi_mixin_key",
            // 设备指纹（本质是随请求发送的 Cookie 字段；换设备也不应沿用）
            "_uuid", "buvid3", "buvid4", "buvid_fp", "b_lsid", "b_nut", "app_buvid",
            // HiWear 会话 Cookie（旧版曾存 SP，现已迁到 no_backup）与账号身份/资料缓存
            "hiwear_login_cookies", "hiwear_login_username", "hiwear_login_user_id",
            "hiwear_login_icon_url", "hiwear_login_display_text",
            "hiwear_login_post_count", "hiwear_login_registration_time", "hiwear_login_trophy_points"
    };

    /** 导出到公开目录 {@code 0/bilibili/备份}，返回文件；失败返回 null。 */
    public static File exportToFile(Context context, boolean includeCookie) {
        try {
            SharedPreferences sp = SharedPreferencesUtil.getSharedPreferences();
            if (sp == null) return null;
            JSONObject root = new JSONObject();
            JSONObject types = new JSONObject();
            for (Map.Entry<String, ?> e : sp.getAll().entrySet()) {
                String key = e.getKey();
                if (SNAPSHOT_KEY.equals(key) || isHiwearDeviceOnly(key) || CrashReportUtil.isDeviceConsentKey(key)) continue;
                if (!includeCookie && isSensitive(key)) continue;
                Object v = e.getValue();
                //记下真实类型，导入时按它恢复；否则 1.0f 的 dpi 会被还原成 Integer 并在
                //Application 启动读 getFloat 时崩溃（测30「导入设置后再也打不开」根因）。
                types.put(key, typeTag(v));
                if (v instanceof String) root.put(key, v);
                else if (v instanceof Boolean) root.put(key, v);
                else if (v instanceof Integer) root.put(key, v);
                else if (v instanceof Long) root.put(key, v);
                else if (v instanceof Float) root.put(key, v);
                else root.put(key, String.valueOf(v));
            }
            root.put(TYPES_KEY, types);
            File dir = getExportDir();
            if (!dir.exists() && !dir.mkdirs()) {
                Logu.e("设置导出失败", "无法创建目录 " + dir.getAbsolutePath());
                return null;
            }
            if (!dir.isDirectory() || !dir.canWrite()) {
                Logu.e("设置导出失败", "目录不可写 " + dir.getAbsolutePath());
                return null;
            }
            File out = new File(dir, EXPORT_FILE_NAME);
            Writer w = new OutputStreamWriter(new FileOutputStream(out), StandardCharsets.UTF_8);
            try {
                w.write(root.toString(2));
            } finally {
                w.close();
            }
            Logu.d("设置导出", "已导出 " + root.length() + " 项到 " + out.getAbsolutePath());
            return out;
        } catch (Throwable t) {
            Logu.e("设置导出失败", String.valueOf(t));
            return null;
        }
    }

    /** 读取 Uri 指向的备份文件文本。 */
    public static String readUri(Context context, Uri uri) {
        if (uri == null) return null;
        StringBuilder sb = new StringBuilder();
        try (InputStream in = context.getContentResolver().openInputStream(uri)) {
            if (in == null) return null;
            BufferedReader br = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8));
            String line;
            while ((line = br.readLine()) != null) sb.append(line).append('\n');
            return sb.toString();
        } catch (Throwable t) {
            Logu.e("读取设置文件失败", String.valueOf(t));
            return null;
        }
    }

    /**
     * 从 JSON 文本导入设置。返回导入的项数，-1 表示格式错误。
     */
    public static int importFromJson(String json) {
        return importFromJson(json, null);
    }

    /**
     * 从 JSON 文本导入设置，并通过 {@code skippedOut} 回传「无对应项被跳过」的数量（长度 1 的数组）。
     *
     * <p>测31：备份里的键若不是当前版本会读写的设置项（{@link #isValidKey}），
     * 一律跳过不写入，避免旧版废弃键/他人设备的陌生键污染 SP。
     *
     * @return 导入的项数，-1 表示格式错误
     */
    public static int importFromJson(String json, int[] skippedOut) {
        if (skippedOut != null && skippedOut.length > 0) skippedOut[0] = 0;
        try {
            JSONObject root = new JSONObject(json);
            SharedPreferences sp = SharedPreferencesUtil.getSharedPreferences();
            if (sp == null) return -1;
            JSONObject types = root.optJSONObject(TYPES_KEY);
            if (types != null) {
                // Old/imported metadata must not smuggle device-only login fields into the snapshot.
                java.util.Iterator<String> typeKeys = types.keys();
                while (typeKeys.hasNext()) if (isHiwearDeviceOnly(typeKeys.next())) typeKeys.remove();
            }
            SharedPreferences.Editor ed = sp.edit();
            final boolean hasCatalog = root.has("third_sources_v1");
            if (hasCatalog) {
                Object catalog = root.get("third_sources_v1");
                if (!(catalog instanceof String) || !com.RobinNotBad.BiliClient.source.SourceStore.canRestoreCatalog((String) catalog))
                    return -1; // Never replace a working catalog with a mistyped/corrupt one.
                if (root.has("third_sources_seeded_v1") && !(root.get("third_sources_seeded_v1") instanceof Boolean)) return -1;
            }
            String rotarySensitivity = SharedPreferencesUtil.ROTARY_SENSITIVITY;
            boolean restoreLegacyRotary = !root.has(rotarySensitivity);
            float legacyRecycler = 0f;
            float legacyScroll = 0f;
            java.util.Iterator<String> keys = root.keys();
            int count = 0;
            int skipped = 0;
            java.util.List<String> skippedKeys = new java.util.ArrayList<>();
            while (keys.hasNext()) {
                String key = keys.next();
                if (TYPES_KEY.equals(key) || SNAPSHOT_KEY.equals(key)) continue;
                if (isHiwearDeviceOnly(key)) { skipped++; continue; }
                //测31：没有对应项（当前版本不读写）的键直接跳过
                if (!isValidKey(key)) {
                    skipped++;
                    if (skippedKeys.size() < 8) skippedKeys.add(key);
                    continue;
                }
                Object v = root.get(key);
                // The two menu orders are strings regardless of a stale type hint.
                if (SharedPreferencesUtil.PLAYER_AUDIO_MORE_ORDER.equals(key)
                        || SharedPreferencesUtil.PLAYER_MUSIC_MORE_ORDER.equals(key)) {
                    if (!(v instanceof String)) { skipped++; continue; }
                    ed.putString(key, (String) v);
                    count++;
                    continue;
                }
                // Known settings win over stale or conflicting JSON type hints.
                SettingSchema.Rule rule = SettingSchema.rule(key);
                if (rule != null) {
                    Object normalized = rule.normalize(key, v);
                    if (normalized == null) {
                        skipped++;
                        continue;
                    }
                    SettingSchema.stage(ed, key, normalized);
                    if (restoreLegacyRotary && normalized instanceof Float) {
                        if ("ui_rotatory_recycler".equals(key)) legacyRecycler = (Float) normalized;
                        else if ("ui_rotatory_scroll".equals(key)) legacyScroll = (Float) normalized;
                    }
                    count++;
                    continue;
                }
                //优先按导出时记录的真实类型恢复；旧备份没有元数据时用内置关键键表兜底。
                String tag = types == null ? null : types.optString(key, null);
                if (tag == null) tag = knownTag(key);
                boolean typed = false;
                if (v instanceof Number) {
                    Number n = (Number) v;
                    if ("l".equals(tag)) { ed.putLong(key, n.longValue()); typed = true; }
                    else if ("f".equals(tag)) { ed.putFloat(key, n.floatValue()); typed = true; }
                    else if ("i".equals(tag)) { ed.putInt(key, n.intValue()); typed = true; }
                }
                if (!typed) {
                    if (v instanceof String) ed.putString(key, (String) v);
                    else if (v instanceof Boolean) ed.putBoolean(key, (Boolean) v);
                    else if (v instanceof Integer) ed.putInt(key, (Integer) v);
                    else if (v instanceof Long) ed.putLong(key, (Long) v);
                    else if (v instanceof Double) {
                        double d = (Double) v;
                        //无类型信息的历史文件：整数值存 int，其余存 float（SP 只支持 float）
                        if (d == Math.rint(d) && d >= Integer.MIN_VALUE && d <= Integer.MAX_VALUE)
                            ed.putInt(key, (int) d);
                        else ed.putFloat(key, (float) d);
                    }
                }
                count++;
            }
            // Convert only values from this backup, not old keys left on this device.
            // A zero multiplier meant unset. An explicit modern key is never replaced here.
            if (restoreLegacyRotary) {
                float legacy = legacyRecycler > 0f ? legacyRecycler : legacyScroll;
                if (legacy > 0f) {
                    ed.putInt(rotarySensitivity, RotaryScrollHelper.clampLegacySensitivity(Math.round(legacy * 100f)));
                }
            }
            //保存类型快照供启动自愈；旧备份没有元数据则清掉过期快照
            if (types != null) ed.putString(SNAPSHOT_KEY, types.toString());
            else ed.remove(SNAPSHOT_KEY);
            if (hasCatalog && !root.has("third_sources_seeded_v1")) ed.putBoolean("third_sources_seeded_v1", true);
            ed.apply();
            if (hasCatalog) {
                com.RobinNotBad.BiliClient.source.SourceStore.invalidateCache();
                com.RobinNotBad.BiliClient.source.SourceManager.get().resetCatalogState();
            }
            if (skippedOut != null && skippedOut.length > 0) skippedOut[0] = skipped;
            Logu.d("设置导入", "已导入 " + count + " 项（含类型元数据 "
                    + (types == null ? "无" : "有") + "），跳过无对应项 " + skipped
                    + (skippedKeys.isEmpty() ? "" : "：" + skippedKeys));
            return count;
        } catch (Throwable t) {
            Logu.e("导入设置失败", t.getClass().getSimpleName());
            return -1;
        }
    }

    /** 删除用户选择的备份文件（导入后可选）。 */
    public static boolean deleteUri(Context context, Uri uri) {
        if (uri == null) return false;
        try {
            int n = context.getContentResolver().delete(uri, null, null);
            return n > 0;
        } catch (Throwable t) {
            Logu.e("删除备份文件失败", String.valueOf(t));
            return false;
        }
    }

    /*
     * 测31「没有对应项直接跳过」：只导入当前版本代码里确实会读写的键。
     * 备份文件可能来自旧版本或他人设备，含本版本已删除/从未有过的键——
     * 这些键导入后没有任何读取方，只会污染 SP（甚至在类型错配时埋启动崩溃隐患），
     * 因此一律跳过。下面的清单由全量扫描 app/src/main/java 的 SP 读写点生成：
     *   SharedPreferencesUtil.getXxx("字面量") / putXxx("字面量") /
     *   .edit().putXxx("字面量") / new SettingSection(...,"key",...) 以及
     *   SharedPreferencesUtil 的全部 String 常量值。
     * 新增设置项时若常量/字面量键未纳入，导入会跳过它——故配套回归测试钉死覆盖。
     */
    private static final java.util.Set<String> VALID_EXACT_KEYS = new java.util.HashSet<>(java.util.Arrays.asList(
            "_uuid", "api_retry_interval_seconds", "api_retry_max_times", "app_version_last",
            "async_inflate_enable", "audio_fast_load", "audio_fast_load_asked", "audio_lyric_netease_enable",
            "audio_playback_speed", "audio_eq_enabled", "audio_eq_preset", "audio_eq_custom_bands",
            "audio_loudness_boost", "auto_refresh_on_enter", "avatar", "b_lsid", "b_nut",
            "back_disable", "bangumi_show_recommend", "battery_low_alert_enable",
            "battery_low_threshold", "bgm_base_mode", "bgm_image_proxy", "bili_ticket",
            "bili_ticket_expires", "buvid3", "buvid4", "buvid_fp", "cookies", "copy_enable",
            "cover_play_enable", "crash_report_asked", "crash_report_enable", "creative_enable",
            "csrf", "danmaku_blocked_words", "density", "dev_api_error_detail",
            "dev_catgirl_apikey", "dev_download_old", "dev_jsonerr_detailed", "dev_logd",
            "dev_logi", "dev_logv", "dev_player_rotate_software", "dev_recyclererr_detailed",
            "dev_test_link", "developer", "diag_readback", "dialog_cancel_on_touch_outside",
            "myspace_menu_sections", "composer_quick_phrases",
            "disclaimer_shown", "dpi", "dynamic_update_baseline", "dynamic_update_check_enable",
            "dynamic_update_num", "egg_seen_count", "episode_progress_cleared_v6", "fav_notice",
            "fav_single", "first_play", "first_videoinfo", "follow_group_mode",
            "force_high_quality_options", "home_long_press_menu", "image_no_load_onscroll",
            "image_request_jpg", "last_wbi_time", "launch_page", "like_one_triple", "link_enable",
            "live_by_guest", "list_edge_fade", "list_edge_motion", "list_edge_scale",
            "load_transition", "marquee_enable", "menu_bangumi", "menu_movie", "menu_follow_videos", "menu_music",
            "menu_dynamic", "menu_myspace", "menu_message", "menu_show_hidden_entries",
            "menu_grid_columns", "menu_hotsearch", "menu_live", "menu_popular", "menu_precious",
            "menu_ranking", "menu_short_video", "menu_sort", "menu_timeline",
            "message_update_check_enable", "message_update_num", "mid", "msg_ui_legacy",
            "myspace_round_buttons", "myspace_show_labels", "new_danmaku_api", "new_ui_design",
            "night_reminder_enable", "no_medal", "no_vip_color", "paddingH_percent",
            "paddingV_percent", "other_paddingH_percent", "other_paddingV_percent", "play_qn", "player", "player_audio", "player_audio_only", "player_battery_audio_offer",
            "player_audio_more_order", "player_music_more_order",
            "player_auto_next_default", "player_autolandscape", "player_background",
            "player_codec", "player_danmaku_airborne", "player_danmaku_allowoverlap",
            "player_danmaku_feed_mode", "player_danmaku_forceR2L", "player_danmaku_max_visible",
            "player_danmaku_maxline", "player_danmaku_mergeduplicate", "player_danmaku_showsender",
            "player_danmaku_size", "player_danmaku_speed", "player_danmaku_transparency",
            "player_display", "player_doublemove", "player_doubletap_reset_first",
            "player_doubletap_seek", "player_doubletap_seek_seconds", "player_from_last",
            "player_high_energy", "player_interaction_choice_size", "player_interaction_debug",
            "player_interaction_portrait", "player_load_trace", "player_local_resume",
            "player_longclick", "player_loop", "player_media_session_enable", "player_mute_mode",
            "player_pause_bg_music", "player_qookie_bg_alpha", "player_qookie_button_order",
            "player_qookie_cap_action", "player_qookie_global_enable",
            "player_qookie_icon_follow_theme", "player_qookie_lock_enable",
            "player_qookie_more_hidden", "player_qookie_more_order", "player_qookie_plus_bottom",
            "player_qookie_plus_bottom_enable", "player_qookie_plus_right",
            "player_qookie_plus_right_enable", "player_qookie_plus_top",
            "player_qookie_plus_top_enable", "player_qookie_plus_left", "player_qookie_plus_left_enable",
            "player_scale", "player_seek_buttons", "player_zoom_boundary_haptic",
            "qookie_menu_enable", "qookie_menu_style", "qookie_menu_padding_exempt", "qookie_menu_show_labels",
            "qookie_quick_enable", "qookie_quick_sensitivity", "qookie_quick_size", "qookie_quick_actions", "qookie_quick_labels",
            "qookie_quick_offset_x", "qookie_quick_label_sp", "quick_panel_migration_applied",
            //上游 ea8ab4cc 新增「短视频使用首页推荐」开关：护栏测试 everySpKeyConstantIsAcceptedByBackup
            //会遍历所有 SP 常量，合并上游后缺此项会变红，换机恢复备份也会丢这个设置。
            "short_video_home_feed",
            "player_show_clock", "player_show_online", "player_show_viewpoints",
            "player_speed_remember", "player_speed_value", "player_subtitle_ai_allowed",
            "player_subtitle_autoshow", "player_subtitle_delta", "player_subtitle_offset_y", "player_subtitle_start_mode",
            "player_subtitle_text_size", "player_swipe_seek", "player_swipe_seek_scale",
            "player_ui_legacy_control", "player_ui_round", "player_ui_showDanmakuBtn",
            "player_ui_showPageBtn", "player_ui_showQualityBtn", "player_ui_showRotateBtn",
            "cast_capsule", "local_cache_sort", "danmaku_auto_load_limit",
            "player_button_layouts_v1", "player_ui_style", "player_volume_gain", "pref_switch_danmaku", "privacy_mode",
            "private_msg_auto_read_enable", "private_msg_legacy_layout",
            "private_msg_unread_badge_enable", "private_msg_warn_enable", "quick_swipe_enable",
            "qookie_pm_compose_enable", "qookie_pm_hide_threshold_dp", "qookie_pm_long_press_bottom",
            "qookie_pm_follow_bottom_threshold_dp", "qookie_pm_padding_exempt",
            "recent_up_display_enable", "refix_default_mute", "refix_image_disable_swipe",
            "refix_key_binding_enable", "refix_key_binding_map", "refix_key_binding_volume_system",
            "refix_msg_bubble", "global_unread_bubble_enable",
            "refix_msg_layout_mode", "refix_mute_entry_style", "refix_network_restore_toast",
            "refix_reply_timestamp_link", "refix_volume_key_adjust", "refix_volume_pause_video",
            "qookie_cover_card_style", "qookie_cover_only_recommend", "qookie_cover_title_size",
            "related_enable", "reply_long_click_menu", "reply_marquee_name", "resume_page_enable",
            "round_15_migration_applied", "round_legacy_padding_applied", "save_ban_gallery",
            "save_path_pictures", "save_path_video", "screen_center_gap_dp", "search_bgm_source", "search_category_sort",
            "search_default_content_enable", "search_hot_enable", "search_suggestions_enable",
            "setup", "share_exp_aids", "share_exp_day", "short_video_prebuffer",
            SharedPreferencesUtil.SHORT_VIDEO_FORK_POLICY, "snackbar_enable",
            "splash_new_ui", "splash_wait_requests", "tags_enable", "terminal_update_pkg",
            "time_center_title", "titlebar_fade", "topbar_refresh_enable", "ui_anim_scale",
            "ui_card_color", "ui_card_radius", "ui_card_stroke", "ui_disable_animation",
            "ui_landscape", "ui_liquid_glass", "ui_panel_alpha", "ui_rotatory_enable",
            "ui_rotatory_sensitivity",
            "ui_rotatory_image_zoom", "ui_rotatory_image_zoom_step", "ui_rotatory_recycler",
            "ui_rotatory_scroll", "ui_rotatory_video_zoom", "ui_rotatory_video_zoom_step",
            "ui_splashtext", "update_check_on_start", "usage_stats_enable", "usage_stats_last_day",
            "video_summary_note_enable", "wbi_mixin_key",
            //以下为定义在别的类常量里、同样被 SP 读写使用的键（第二遍扫描补漏）
            "account_list", "app_buvid", "audio_progress_state", "bg_image_dim", "bg_image_enable", "bg_image_fit",
            "bg_image_luma", "bg_image_path", "bg_image_seed", "bg_image_seed_done", "bg_image_seed_ver",
            "bgm_device_id", "bgm_local_follow", "calc_haptic", "cookie_refresh_last_auth_fail",
            "cookie_refresh_last_check", "crash_fp_index", "crash_report_device_id",
            "crash_report_notice_121", "current_account_mid", "debug_crash_test", "device_display_id",
            "dynamic_up_read_marks", "emote_usage", "exit_reason_last_ts", "home_app_recommend",
            "home_app_recommend_access_key", "home_app_recommend_sign", "play_sentinel_active",
            "play_sentinel_backgrounded", "play_sentinel_stage", "player_clip_skip_mode",
            "player_mute_pending_volume", "privacy_lock_enable", "privacy_lock_password_hash",
            "rb_device", "rb_tid", "rb_token", "rcmd_block_mids", "rcmd_block_words",
            "resume_page_stack", "round_ui_mode", "search_last_keyword", "short_video_seen_aids",
            "theme_seed_color", "third_channel_health_v1", "third_sources_seeded_v1", "third_sources_v1",
            "update_last_auto_check_ms", "update_mirror_prefix", "update_official_first",
            "update_skipped_version",
            //第三遍补漏：editor.putXxx(CONST) / getXxx(CONST) 形式引用的常量键
            "audio_only", "challenge", "count", "cover", "dev_log_file", "gt", "keyword",
            "original", "play_sentinel_start", "play_sentinel_streak", "play_sentinel_trail",
            "position", "share_aid", "share_author", "share_author_mid", "share_bvid",
            "share_cover", "share_title", "sleep_minutes", "state_search_keyword",
            "state_search_page", "title", "url",
            //第四遍补漏（测52）：qookie 系列 + 滚动类设置键，导出会写出但导入此前被误判非法跳过，
            //导致恢复备份后这些项全部回默认。含一次性状态 qookie_round_prompt_shown（换机迁移也应一并恢复）。
            "player_qookie_icon_follow_theme", "qookie_round_prompt_shown",
            "player_qookie_more_side", "player_default_zoom",
            "qookie_menu_style", "qookie_menu_double_tap", "qookie_menu_hide_content",
            "qookie_menu_sensitivity", "qookie_menu_label_sp", "qookie_menu_label_radius",
            "qookie_menu_crown_mode",
            "qookie_pm_long_press_bottom", "qookie_pm_hide_threshold_dp",
            "qookie_cover_card_style", "qookie_cover_only_recommend",
            "refresh_scroll_button_enable", "screen_center_scroll_enable", "screen_keep_on_enable", "page_echo_tips_enable",
            //上游主线新增、此前白名单漏收的设置键（导出写出但导入被误判非法跳过）
            "download_mp4_resume", "menu_private_dnd", "player_hide_play_button",
            "title_navigation_mode", "update_log_seen_code",
            //HiWear 公告已读/提醒状态（非凭据；凭据类在 SENSITIVE_KEYS 默认剔除）
            "hiwear_login_prompt_shown", "hiwear_announcement_last_check_ms",
            "hiwear_announcement_last_attempt_ms", "hiwear_announcement_read_key",
            "hiwear_announcement_read_keys", "hiwear_announcement_fail_count",
            "hiwear_announcement_minor_keys", "hiwear_announcement_notice_scopes"
    ));

    /** 动态拼接键：以这些前缀开头的键也有效（如 bangumi_follow_<aid>、l0~lN 崩溃栈）。 */
    private static final String[] VALID_KEY_PREFIXES = {
            "bangumi_follow_", "first_", "tutorial_pager_", "tutorial_ver_", "l"
    };

    // HiWear session, device trust and account identity are never transferable, even in
    // an explicit Bilibili account backup. Also covers values left by preview builds.
    private static boolean isHiwearDeviceOnly(String key) {
        return key != null && key.startsWith("hiwear_login_");
    }

    /** 备份内部元数据键，允许导入（在循环里另行处理，不写普通值）。包可见供护栏测试调用。 */
    static boolean isValidKey(String key) {
        if (key == null || isHiwearDeviceOnly(key) || CrashReportUtil.isDeviceConsentKey(key)) return false;
        if (SettingSchema.rule(key) != null || VALID_EXACT_KEYS.contains(key) || isSensitive(key)) return true;
        for (String p : VALID_KEY_PREFIXES) if (key.startsWith(p)) return true;
        return false;
    }

    /** SP 值 → 类型标记，与导入恢复/启动自愈共用。 */
    private static String typeTag(Object v) {
        if (v instanceof String) return "s";
        if (v instanceof Boolean) return "b";
        if (v instanceof Integer) return "i";
        if (v instanceof Long) return "l";
        if (v instanceof Float) return "f";
        return "s";
    }

    /**
     * 关键键的已知类型：给没有类型元数据的历史备份兜底，并供启动自愈使用。
     * 只列被 org.json 破坏后会直接让启动链崩溃的键；其余靠读取端的类型兜底。
     */
    private static String knownTag(String key) {
        if (SharedPreferencesUtil.ROTARY_SENSITIVITY.equals(key)) return "i";
        for (RotaryScrollHelper.RotaryPage page : RotaryScrollHelper.RotaryPage.values()) {
            if (page.prefKey().equals(key)) return "i";
        }
        if ("dpi".equals(key) || "player_volume_gain".equals(key) || "player_speed_value".equals(key)
                || SharedPreferencesUtil.AUDIO_PLAYBACK_SPEED.equals(key)
                || "ui_rotatory_recycler".equals(key) || "ui_rotatory_scroll".equals(key)
                || "player_swipe_seek_scale".equals(key)) return "f";
        if ("dynamic_update_baseline".equals(key) || "last_wbi_time".equals(key)
                || "current_account_mid".equals(key) || "mid".equals(key)) return "l";
        return null;
    }

    /**
     * 启动自愈：把被 org.json 破坏类型的键恢复成应有类型。
     * 由 Application 在首次读取 SP（getFitDisplayContext 读 dpi）之前调用，
     * 修复"导入设置后再也打不开软件"的已损坏安装；无快照时只用关键键表兜底。
     */
    public static void repairTypes(SharedPreferences sp) {
        if (sp == null) return;
        try {
            JSONObject types = null;
            try {
                String snapshot = sp.getString(SNAPSHOT_KEY, null);
                if (snapshot != null) types = new JSONObject(snapshot);
            } catch (Throwable ignored) {
            }
            SharedPreferences.Editor ed = null;
            for (Map.Entry<String, ?> e : sp.getAll().entrySet()) {
                String key = e.getKey();
                Object v = e.getValue();
                if (SNAPSHOT_KEY.equals(key) || isHiwearDeviceOnly(key) || CrashReportUtil.isDeviceConsentKey(key)) continue;
                SettingSchema.Rule rule = SettingSchema.rule(key);
                if (rule != null) {
                    Object normalized = rule.normalize(key, v);
                    if (normalized != null && !normalized.equals(v)) {
                        if (ed == null) ed = sp.edit();
                        SettingSchema.stage(ed, key, normalized);
                    }
                    continue;
                }
                String tag = types == null ? null : types.optString(key, null);
                if (tag == null) tag = knownTag(key);
                if (tag == null || !(v instanceof Number)) continue;
                Number n = (Number) v;
                boolean bad = ("i".equals(tag) && !(v instanceof Integer))
                        || ("l".equals(tag) && !(v instanceof Long))
                        || ("f".equals(tag) && !(v instanceof Float));
                if (!bad) continue;
                if (ed == null) ed = sp.edit();
                if ("i".equals(tag)) ed.putInt(key, n.intValue());
                else if ("l".equals(tag)) ed.putLong(key, n.longValue());
                else if ("f".equals(tag)) ed.putFloat(key, n.floatValue());
                Logu.w("设置类型自愈", key + ": " + v.getClass().getSimpleName() + " -> " + tag);
            }
            if (ed != null) ed.apply();
        } catch (Throwable t) {
            Logu.e("设置类型自愈失败", String.valueOf(t));
        }
    }

    private static boolean isSensitive(String key) {
        if (AppAuthStore.isAccountCredentialKey(key)) return true;
        for (String s : SENSITIVE_KEYS) if (s.equals(key)) return true;
        return false;
    }
}
