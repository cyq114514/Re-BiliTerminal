package com.RobinNotBad.BiliClient.util;

import android.content.SharedPreferences;

/**
 * 被 luern0313 创建于 2020/5/4.
 * #以下代码部分来源于腕上哔哩的开源项目，有修改。感谢开源者做出的贡献！
 */
public class SharedPreferencesUtil {
    public static final String LINK_ENABLE = "link_enable";
    public static final String MENU_SORT = "menu_sort";
    //番剧页是否显示「推荐」页签（关闭后退化为 追番/索引/新番 三页签）
    public static final String BANGUMI_SHOW_RECOMMEND = "bangumi_show_recommend";
    //搜索类别排序：分号分隔的类别键序（如 video;bangumi;article;user;live），空串 = 默认顺序。
    //解析入口只有 SearchSortActivity.loadOrderedKeys()，视频钉死首位
    public static final String SEARCH_CATEGORY_SORT = "search_category_sort";
    public static final String ASYNC_INFLATE_ENABLE = "async_inflate_enable";
    public static final String LOAD_TRANSITION = "load_transition";
    public static final String SNACKBAR_ENABLE = "snackbar_enable";
    public static final String NO_VIP_COLOR = "no_vip_color";
    public static final String NO_MEDAL = "no_medal";
    public static final String REPLY_MARQUEE_NAME = "reply_marquee_name";
    public static final String NEW_DANMAKU_API = "new_danmaku_api";
    public static final String DYNAMIC_UPDATE_CHECK_ENABLE = "dynamic_update_check_enable";
    public static final String DYNAMIC_UPDATE_NUM = "dynamic_update_num";
    public static final String MESSAGE_UPDATE_CHECK_ENABLE = "message_update_check_enable";
    public static final String MESSAGE_UPDATE_NUM = "message_update_num";
    public static final String PRIVATE_MSG_UNREAD_BADGE_ENABLE = "private_msg_unread_badge_enable";
    public static final String PRIVATE_MSG_AUTO_READ_ENABLE = "private_msg_auto_read_enable";
    //进入私信页时提示「私信有可能被拦截」（用户反馈 2026-11-07：能不能别每次弹）；关闭后不再出现
    public static final String PRIVATE_MSG_WARN_ENABLE = "private_msg_warn_enable";
    /** 卡片/胶囊背景透明度：0=当前效果，100=完全透明 */
    public static final String UI_PANEL_ALPHA = "ui_panel_alpha";
    /** 卡片圆角（dp），0-24，默认 10（= @dimen/card_round_new）。XML drawable 背景不跟随，只作用于 MaterialCardView */
    public static final String UI_CARD_RADIUS = "ui_card_radius";
    /** 卡片描边明显度（0-100），100 = 当前效果，越小越淡 */
    public static final String UI_CARD_STROKE = "ui_card_stroke";
    /** 卡片底色（ARGB），0 = 跟随默认 #4D262626 */
    public static final String UI_CARD_COLOR = "ui_card_color";
    /** 动画速度（50-150，百分比），100 = 当前速度；小于 100 更慢 */
    public static final String UI_ANIM_SCALE = "ui_anim_scale";
    /** 液态玻璃（降级版：更强的半透明 + 高光描边，不含实时模糊），默认关闭 */
    public static final String UI_LIQUID_GLASS = "ui_liquid_glass";
    /** 右边缘左滑快捷面板（最近观看/历史/稍后再看/搜索） */
    public static final String QUICK_SWIPE_ENABLE = "quick_swipe_enable";
    //启动首页（用户反馈 2026-11-07）：存菜单项的序号，0 = 跟随菜单排序（旧行为）
    public static final String LAUNCH_PAGE = "launch_page";
    public static final String FOLLOW_GROUP_MODE = "follow_group_mode";
    public static final String NIGHT_REMINDER_ENABLE = "night_reminder_enable";
    public static final String SEARCH_DEFAULT_CONTENT_ENABLE = "search_default_content_enable";
    /**
     * 番剧搜索结果页是否查询 Bangumi 番剧库做补漏（把 B 站没有的番以 third_bgm 卡片补在末尾）。
     *
     * <p>默认 true = 与 2026-11 引入的自动补漏行为一致；关闭后完全不请求 BgmApi，
     * 也把已补的 third_bgm 条目从列表移除。开关入口是搜索框左侧的「番剧库」按钮，
     * 只在番剧分类下显示（见 {@code SearchActivity.updateSearchBarAction}）。
     */
    public static final String SEARCH_BGM_SOURCE = "search_bgm_source";
    public static final String PLAYER_MEDIA_SESSION_ENABLE = "player_media_session_enable";
    /**
     * 播放页控制层使用 1.3.9 的旧版布局（true）。
     *
     * <p>默认 false：保持 1.4 的悬浮底卡 + 圆形图标底。用户投诉新版按钮观感时可一键切回，
     * 只换布局与换肤，不影响任何播放/手势逻辑。
     */
    public static final String PLAYER_UI_LEGACY_CONTROL = "player_ui_legacy_control";
    /**
     * 消息页使用 1.3.9 的旧版布局（true）。
     *
     * <p>默认 false：保持 1.4 的「一张卡 + 2×2 入口网格」。开启后回到 1.3.9 的
     * 四张全宽入口卡竖排（含 `(n未读)` 旧文案）。只换布局与文案，加载/点击/下拉刷新逻辑不变。
     */
    public static final String MSG_UI_LEGACY = "msg_ui_legacy";
    public static final String RECENT_UP_DISPLAY_ENABLE = "recent_up_display_enable";
    public static final String API_RETRY_INTERVAL_SECONDS = "api_retry_interval_seconds";
    public static final String API_RETRY_MAX_TIMES = "api_retry_max_times";
    public static final String PRIVACY_MODE = "privacy_mode";
    //主页顶栏刷新按钮显示开关（1.3.3 反馈：老是误触）；关闭后仍可长按顶栏时间刷新
    public static final String TOPBAR_REFRESH_ENABLE = "topbar_refresh_enable";
    //视频详情页的「视频摘要」「笔记」两个入口按钮总开关：有反馈嫌它们碍眼（无笔记的稿件尤其），给个显示/隐藏
    public static final String VIDEO_SUMMARY_NOTE_ENABLE = "video_summary_note_enable";
    //冷启动页面恢复总开关（恢复栈读写见 ResumePageUtil），默认关闭：关闭时不再写入恢复栈、冷启动始终进主页
    public static final String RESUME_PAGE_ENABLE = "resume_page_enable";
    //新版美学设计（移植自 Re-WearBili 的视觉语言）总开关，关闭后回到旧版观感
    public static final String NEW_UI_DESIGN = "new_ui_design";
    /**
     * 开屏文字（设置项在「偏好设置 → 视觉与动画」，SplashActivity 读取）。
     * 空串 = 不显示文字；默认值由 {@link #SPLASH_TEXT_DEFAULT} 统一供给，避免设置页与开屏页两处文案漂移。
     */
    public static final String SPLASH_TEXT = "ui_splashtext";
    public static final String SPLASH_TEXT_DEFAULT = "欢迎使用\nRe：哔哩终端";
    //新版开屏动画单独开关：新版开屏用「图标 + 粉色短线 + 氛围光晕」，部分设备上图标与整体观感不协调，
    //允许单独关掉回到旧版纯黑+文字，而不影响其它页面的新版美学（仅在新版美学开启时生效）
    public static final String SPLASH_NEW_UI = "splash_new_ui";
    //崩溃上报授权：默认关闭，未授权时全程不初始化 Bugly（见 CrashReportUtil）
    public static final String CRASH_REPORT_ENABLE = "crash_report_enable";
    //是否已就崩溃上报征求过意见，避免每次进引导页都弹窗
    public static final String CRASH_REPORT_ASKED = "crash_report_asked";
    //活跃设备统计：每天最多上报一次「匿名安装标识 + 版本 + 机型」，用于统计日活/月活。
    //与崩溃上报分开授权（同一张表、同一通道，crash_type=launch），默认开启，可单独关闭
    public static final String USAGE_STATS_ENABLE = "usage_stats_enable";
    //上次上报活跃统计的日期（yyyyMMdd），用于每天只报一次
    public static final String USAGE_STATS_LAST_DAY = "usage_stats_last_day";
    //关闭界面过渡动画：关掉 Activity 转场与页面渐入渐出（低配设备/晕动症用户），默认关闭（动画照常）
    public static final String DISABLE_ANIMATION = "ui_disable_animation";
    //每次冷启动自动检查更新（GitHub 直连 + 内置镜像），只有打开后才在启动时探测，默认关闭
    public static final String UPDATE_CHECK_ON_START = "update_check_on_start";
    //接口出错时是否展示可复制的完整详情（接口名、参数、B站返回码与原始返回片段），默认关闭
    public static final String API_ERROR_DETAIL = "dev_api_error_detail";
    //听歌快速加载：预取下一首 + 音频落盘缓存（切歌/拖动进度条直接命中本地），默认开启
    public static final String AUDIO_FAST_LOAD = "audio_fast_load";
    //是否已经就"快速加载会占用本地存储"提示过用户，只提示一次
    public static final String AUDIO_FAST_LOAD_ASKED = "audio_fast_load_asked";
    //Bangumi 接口源：auto（镜像优先自动降级）/direct（官方）/bgmapi/kazumi（镜像）
    public static final String BGM_BASE_MODE = "bgm_base_mode";
    //Bangumi 封面是否走 wsrv.nl 图片代理：国内直连 lain.bgm.tv 常失败，默认开启
    public static final String BGM_IMAGE_PROXY = "bgm_image_proxy";

    public static String cookies = "cookies";
    public static String mid = "mid";
    public static String csrf = "csrf";
    public static String access_key = "access_key";
    public static String refresh_token = "refresh_token";
    public static String setup = "setup";
    public static String last_version = "last_version";
    public static String player = "player";
    public static String padding_horizontal = "padding_horizontal";
    public static String padding_vertical = "padding_vertical";
    public static String cookie_refresh = "cookie_refresh";
    public static String search_history = "search_history";
    public static String cover_play_enabled = "cover_play_enabled";
    public static String tutorial_version = "tutorial_version";

    public static SharedPreferences sharedPreferences;

    public static SharedPreferences getSharedPreferences() {
        return sharedPreferences;
    }

    //所有读取方法都做空保护：webHeaders 等静态初始化器会在 Application.onCreate 赋值 sharedPreferences
    //之前触发类加载，不保护的话一个读取顺序变化就是启动即 NPE
    public static String getString(String key, String def) {
        if (sharedPreferences == null) return def;
        try {
            return sharedPreferences.getString(key, def);
        } catch (ClassCastException e) {
            //历史存档类型对不上时的保险丝：SP 里存的是数字/布尔而代码按字符串读
            //（如 player_swipe_seek_scale 曾被 input_float 写成 float），裸读会抛
            //ClassCastException 并崩掉调用页（1.2.9 横滑调进度实测）。这里原地转成字符串，
            //保住用户已存的值；取出失败才退回默认
            try {
                Object value = sharedPreferences.getAll().get(key);
                if (value instanceof Number || value instanceof Boolean) {
                    String converted = String.valueOf(value);
                    Logu.w("sp", "getString 类型兜底 " + key + ": " + converted);
                    return converted;
                }
            } catch (Throwable ignored) {
            }
            return def;
        }
    }

    public static void putString(String key, String value) {
        sharedPreferences.edit().putString(key, value).apply();
    }

    /**
     * 同步写字符串：写盘完成才返回。
     *
     * <p>只用于「写完马上就要杀进程」的路径（用户主动退出、崩溃收尾）。
     * {@link #putString} 走 apply()，写盘任务排在后台队列里，紧接着的
     * {@code Process.killProcess} 是 SIGKILL，队列来不及 flush，那次写入就丢了——
     * 表现就是「点了退出，下次打开又回到退出前的页面」。
     */
    public static void putStringSync(String key, String value) {
        if (sharedPreferences == null) return;
        //noinspection ApplySharedPref
        sharedPreferences.edit().putString(key, value).commit();
    }

    /**
     * 类型对不上时的原始值：SP 里实际存的是别的类型（历史版本改过同一个 key 的类型）。
     *
     * <p>裸调 {@code getInt/getLong/getFloat/getBoolean} 遇到这种情况抛 {@code ClassCastException}，
     * 直接崩掉调用页；这里取原始值做一次宽松转换，转不了才回默认值。
     * 与 {@link #getString} 的兜底是同一条策略（1.2.9 横滑调进度崩在类型不匹配上）。
     */
    private static Object readRaw(String key) {
        try {
            return sharedPreferences.getAll().get(key);
        } catch (Throwable ignored) {
            return null;
        }
    }

    public static int getInt(String key, int def) {
        if (sharedPreferences == null) return def;
        try {
            return sharedPreferences.getInt(key, def);
        } catch (ClassCastException e) {
            Object raw = readRaw(key);
            if (raw instanceof Number) return ((Number) raw).intValue();
            if (raw instanceof Boolean) return ((Boolean) raw) ? 1 : 0;
            if (raw instanceof String) {
                try {
                    return Integer.parseInt(((String) raw).trim());
                } catch (NumberFormatException ignored) {
                }
            }
            Logu.w("sp", "getInt 类型兜底 " + key + " -> " + raw);
            return def;
        }
    }

    public static void putInt(String key, int value) {
        sharedPreferences.edit().putInt(key, value).apply();
    }

    public static long getLong(String key, long def) {
        if (sharedPreferences == null) return def;
        try {
            return sharedPreferences.getLong(key, def);
        } catch (ClassCastException e) {
            Object raw = readRaw(key);
            if (raw instanceof Number) return ((Number) raw).longValue();
            if (raw instanceof Boolean) return ((Boolean) raw) ? 1L : 0L;
            if (raw instanceof String) {
                try {
                    return Long.parseLong(((String) raw).trim());
                } catch (NumberFormatException ignored) {
                }
            }
            Logu.w("sp", "getLong 类型兜底 " + key + " -> " + raw);
            return def;
        }
    }

    public static void putLong(String key, long value) {
        sharedPreferences.edit().putLong(key, value).apply();
    }

    public static boolean getBoolean(String key, boolean def) {
        if (sharedPreferences == null) return def;
        try {
            return sharedPreferences.getBoolean(key, def);
        } catch (ClassCastException e) {
            Object raw = readRaw(key);
            if (raw instanceof Boolean) return (Boolean) raw;
            if (raw instanceof Number) return ((Number) raw).intValue() != 0;
            if (raw instanceof String) {
                String text = ((String) raw).trim();
                if ("true".equalsIgnoreCase(text)) return true;
                if ("false".equalsIgnoreCase(text)) return false;
                try {
                    return Integer.parseInt(text) != 0;
                } catch (NumberFormatException ignored) {
                }
            }
            Logu.w("sp", "getBoolean 类型兜底 " + key + " -> " + raw);
            return def;
        }
    }

    public static void putBoolean(String key, boolean value) {
        sharedPreferences.edit().putBoolean(key, value).apply();
    }

    public static void putFloat(String key, float value) {
        sharedPreferences.edit().putFloat(key, value).apply();
    }

    public static float getFloat(String key, float def) {
        if (sharedPreferences == null) return def;
        try {
            return sharedPreferences.getFloat(key, def);
        } catch (ClassCastException e) {
            Object raw = readRaw(key);
            if (raw instanceof Number) return ((Number) raw).floatValue();
            if (raw instanceof Boolean) return ((Boolean) raw) ? 1f : 0f;
            if (raw instanceof String) {
                try {
                    return Float.parseFloat(((String) raw).trim());
                } catch (NumberFormatException ignored) {
                }
            }
            Logu.w("sp", "getFloat 类型兜底 " + key + " -> " + raw);
            return def;
        }
    }

    public static void removeValue(String key) {
        sharedPreferences.edit().remove(key).apply();
    }

}
