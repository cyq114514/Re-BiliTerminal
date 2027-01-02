package com.RobinNotBad.BiliClient.util;

import android.content.SharedPreferences;

/**
 * 被 luern0313 创建于 2020/5/4.
 * #以下代码部分来源于腕上哔哩的开源项目，有修改。感谢开源者做出的贡献！
 */
public class SharedPreferencesUtil {
    public static final String DOWNLOAD_MP4_RESUME = "download_mp4_resume";
    /** 图片磁盘缓存档位：0 自动，1 16MB，2 32MB，3 64MB（默认）；保留原 #294 的取值。 */
    public static final String USE_SYSTEM_IMAGE_PICKER = "use_system_image_picker";
    public static final String CACHE_IMAGE_LIMIT = "cache_image_limit_index";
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
    public static final String MENU_PRIVATE_DND = "menu_private_dnd";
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
    /** 表冠适配灵敏度（50-150，百分比），默认 100；统一作用于列表和离散播放页步进 */
    public static final String ROTARY_SENSITIVITY = "ui_rotatory_sensitivity";
    public static final String LIST_EDGE_MOTION = "list_edge_motion";
    public static final String LIST_EDGE_SCALE = "list_edge_scale";
    public static final String LIST_EDGE_FADE = "list_edge_fade";
    /** 液态玻璃（透明底、高光及部分页面的壁纸透镜），默认关闭 */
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
     * 播放页控制层样式三选一（qookie 图纸圆形表盘 HUD）。
     * 0=新版悬浮底卡(activity_player)，1=旧版1.3.9(activity_player_legacy)，2=qookie 圆形表盘。
     * 读取时以本键为准；为兼容旧版本，仅当本键从未设置过时才回退到 PLAYER_UI_LEGACY_CONTROL。
     */
    public static final String PLAYER_UI_STYLE = "player_ui_style";
    public static final String PLAYER_LAYOUTS = "player_button_layouts_v1";
    public static final String PLAYER_HIDE_PLAY_BUTTON = "player_hide_play_button";
    /** qookie 圆盘左上加号(-38°)绑定的功能下标，见 QookieHudView.PLUS_ACTIONS */
    public static final String PLAYER_QOOKIE_PLUS_TOP = "player_qookie_plus_top";
    /** qookie 圆盘左下加号(142°)绑定的功能下标，见 QookieHudView.PLUS_ACTIONS */
    public static final String PLAYER_QOOKIE_PLUS_BOTTOM = "player_qookie_plus_bottom";
    /** qookie 圆盘右下加号(原"更多"38°)绑定的功能下标，默认=展开更多菜单 */
    public static final String PLAYER_QOOKIE_PLUS_RIGHT = "player_qookie_plus_right";
    /** 本轮：qookie 圆盘左上按钮(-142°)改为第4个随心按钮，绑定的功能下标。 */
    public static final String PLAYER_QOOKIE_PLUS_LEFT = "player_qookie_plus_left";
    // ---- qookie 随心按钮（三个加号 + 左上第4个）分别开关 ----
    public static final String PLAYER_QOOKIE_PLUS_LEFT_ENABLE = "player_qookie_plus_left_enable";
    public static final String PLAYER_QOOKIE_PLUS_TOP_ENABLE = "player_qookie_plus_top_enable";
    public static final String PLAYER_QOOKIE_PLUS_BOTTOM_ENABLE = "player_qookie_plus_bottom_enable";
    public static final String PLAYER_QOOKIE_PLUS_RIGHT_ENABLE = "player_qookie_plus_right_enable";
    /** qookie 左侧锁定按钮(180°)是否显示 */
    public static final String PLAYER_QOOKIE_LOCK_ENABLE = "player_qookie_lock_enable";
    /** qookie 顶部胶囊点击操作：0=无，1=退出，2=视频详细信息。默认=退出(返回) */
    public static final String PLAYER_QOOKIE_CAP_ACTION = "player_qookie_cap_action";
    /** qookie 按钮背景透明度 0~100（默认 100） */
    public static final String PLAYER_QOOKIE_BG_ALPHA = "player_qookie_bg_alpha";
    /** qookie 圆盘按钮所在轨道半径（图纸单位，圆屏半径 175）；默认 135，允许 135~150。 */
    public static final String PLAYER_QOOKIE_ORBIT_RADIUS = "player_qookie_orbit_radius";
    /** Qookie 普通态按钮图标用主题色（默认）还是纯白。 */
    public static final String PLAYER_QOOKIE_ICON_FOLLOW_THEME = "player_qookie_icon_follow_theme";
    /**
     * qookie 圆周按钮显示顺序串（逗号分隔的按钮 id）。空/缺省=全部按钮按默认顺序显示。
     * 不写在串里的按钮隐藏（"不落下按钮"=缺省时包含全部）。见 QookieHudView.BUTTON_IDS。
     */
    public static final String PLAYER_QOOKIE_BUTTON_ORDER = "player_qookie_button_order";
    /**
     * qookie「更多」菜单功能顺序串（逗号分隔的功能 id，见 QookieHudView.MoreAction id）。
     * 空/缺省=全部功能按默认顺序显示；不写在串里的功能排到末尾。
     */
    public static final String PLAYER_QOOKIE_MORE_ORDER = "player_qookie_more_order";
    /** qookie「更多」菜单被隐藏的功能 id 串（逗号分隔）；与顺序串配合实现"开关显示哪些按钮"。 */
    public static final String PLAYER_QOOKIE_MORE_HIDDEN = "player_qookie_more_hidden";
    /**
     * qookie「更多」菜单展开弧显示在屏幕哪一侧：0=右（默认，历史行为），1=左。
     * 左侧展开弧是整个右侧弧槽的角度镜像（含渐隐、判定矩形、展开轨道描边）。
     */
    public static final String PLAYER_QOOKIE_MORE_SIDE = "player_qookie_more_side";
    /**
     * 进入视频时的默认缩放倍率（1.0~5.0，默认 1.0=不缩放）。仅首次就绪时应用一次，
     * 之后用户的手动缩放/复位不受影响；换P/重进重新按此值应用。
     */
    public static final String PLAYER_DEFAULT_ZOOM = "player_default_zoom";
    /**
     * qookie 主题全局开关（qookie 主题设置页）：仅作"允许使用 qookie 样式"的总许可，任何设备均可开启。
     * 开启本开关不会默认打开菜单/私信/播放器等任何具体样式——那些由各自设置页单独控制（默认关）；
     * 非圆屏在打开本许可并主动开启某样式后，同样可以使用该 qookie 样式。
     */
    public static final String PLAYER_QOOKIE_GLOBAL_ENABLE = "player_qookie_global_enable";
    public static final String QOOKIE_PM_COMPOSE_ENABLE = "qookie_pm_compose_enable";
    public static final String QOOKIE_PM_LONG_PRESS_BOTTOM = "qookie_pm_long_press_bottom";
    public static final String QOOKIE_PM_HIDE_THRESHOLD_DP = "qookie_pm_hide_threshold_dp";
    /** 新私信「在底部」跟随阈值(dp)：距底部多少 dp 内算作在底部、来新消息时自动跳到底。默认 60。 */
    public static final String QOOKIE_PM_FOLLOW_BOTTOM_THRESHOLD_DP = "qookie_pm_follow_bottom_threshold_dp";
    public static final String QOOKIE_MENU_ENABLE = "qookie_menu_enable";
    /** qookie 主页菜单豁免「界面边距控制」：开启后菜单页不套 15% 等界面边距。默认关。 */
    public static final String QOOKIE_MENU_PADDING_EXEMPT = "qookie_menu_padding_exempt";
    /** qookie 私信页豁免「界面边距控制」：开启后私信页不套界面边距。默认关。 */
    public static final String QOOKIE_PM_PADDING_EXEMPT = "qookie_pm_padding_exempt";
    public static final String QOOKIE_MENU_STYLE = "qookie_menu_style";
    // 本地保留：菜单呼出隐藏内容 / 呼出灵敏度（上游主线尚未纳入设置项）
    public static final String QOOKIE_MENU_HIDE_CONTENT = "qookie_menu_hide_content";
    public static final String QOOKIE_MENU_SENSITIVITY = "qookie_menu_sensitivity";
    // —— 测37：右缘左滑 qookie 快捷面板（替换旧 2×2 快捷操作）——
    /** 快捷面板单独开关。默认关（右缘手势易误触，沿用旧快捷面板的默认口径）。 */
    public static final String QOOKIE_QUICK_ENABLE = "qookie_quick_enable";
    /** 旧 2×2 快捷面板开关迁移完成标记：避免用户后来关掉新面板又被迁移重新打开。 */
    public static final String QUICK_PANEL_MIGRATION_APPLIED = "quick_panel_migration_applied";
    /** 呼出灵敏度：触发所需最小横向滑动距离(dp)，越小越灵敏。默认 70。 */
    public static final String QOOKIE_QUICK_SENSITIVITY = "qookie_quick_sensitivity";
    /** 面板大小：弧槽按钮尺寸缩放百分比(60~160)，100 = 基准。默认 100。 */
    public static final String QOOKIE_QUICK_SIZE = "qookie_quick_size";
    /** 自定义动作 id 串（逗号分隔），见 QookieQuickActions。 */
    public static final String QOOKIE_QUICK_ACTIONS = "qookie_quick_actions";
    /** 测39：是否在按钮右侧显示名称。默认开。 */
    public static final String QOOKIE_QUICK_LABELS = "qookie_quick_labels";
    /** 本轮：面板整体水平偏移(dp)，正数右移、负数左移，默认 0。 */
    public static final String QOOKIE_QUICK_OFFSET_X = "qookie_quick_offset_x";
    /** 本轮：按钮名称字号(sp)，默认 11。 */
    public static final String QOOKIE_QUICK_LABEL_SP = "qookie_quick_label_sp";
    /** 本轮：qookie 环形主菜单在按钮下方显示功能名称（默认关）。 */
    public static final String QOOKIE_MENU_SHOW_LABELS = "qookie_menu_show_labels";
    /** A2：qookie 菜单按钮下方名称的字号(sp)。默认 10。 */
    public static final String QOOKIE_MENU_LABEL_SP = "qookie_menu_label_sp";
    /** A2：qookie 菜单名称所在轨道相对按钮环的外扩距离(dp/设计域)，可为负(内移)。默认 12。 */
    public static final String QOOKIE_MENU_LABEL_RADIUS = "qookie_menu_label_radius";
    /** qookie 主菜单按钮所在轨道半径（图纸单位，圆屏半径 175）；默认 111，允许 102~113。 */
    public static final String QOOKIE_MENU_BUTTON_RING = "qookie_menu_button_ring";
    /** A5：表冠滚动菜单模式：0=关(默认) / 1=滚动按钮(移动高亮) / 2=翻页。 */
    public static final String QOOKIE_MENU_CROWN_MODE = "qookie_menu_crown_mode";
    public static final String QOOKIE_COVER_CARD_STYLE = "qookie_cover_card_style";
    public static final String QOOKIE_COVER_ONLY_RECOMMEND = "qookie_cover_only_recommend";
    public static final String QOOKIE_COVER_TITLE_SIZE = "qookie_cover_title_size";
    // —— 本地保留：屏幕正中滚动 / 圆屏首次 qookie 提示（上游主线尚无）——
    /** 历史遗留键：随滚动刷新按钮已删除，保留常量仅为兼容老备份导入（设置页与消费者均已移除）。 */
    public static final String REFRESH_SCROLL_BUTTON_ENABLE = "refresh_scroll_button_enable";
    /** 列表上下内缩开关（测32 起由「屏幕正中滚动」改为固定内缩）。默认开 */
    public static final String SCREEN_CENTER_SCROLL_ENABLE = "screen_center_scroll_enable";
    /** 列表上下固定内缩(dp)：测32 起不再按屏幕中心动态算 padding，用此值让首尾卡片完整滚入并为 tips 留位。默认 40。 */
    public static final String SCREEN_CENTER_GAP_DP = "screen_center_gap_dp";
    public static final String PAGE_ECHO_TIPS = "page_echo_tips_enable";
    /** 全局保持屏幕常亮：开启后所有页面窗口都加 FLAG_KEEP_SCREEN_ON。默认关。 */
    public static final String SCREEN_KEEP_ON_ENABLE = "screen_keep_on_enable";

    public static boolean pageEchoTipsEnabled() {
        return getBoolean(PAGE_ECHO_TIPS, false);
    }
    /** 历史遗留键：「要不要尝试新主题」弹窗已移除，保留常量仅为兼容老备份导入（弹窗类与消费者均已删除）。 */
    public static final String QOOKIE_ROUND_PROMPT_SHOWN = "qookie_round_prompt_shown";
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
    public static final String SHORT_VIDEO_HOME_FEED = "short_video_home_feed";
    /**
     * 短视频加载策略开关（实验室）：
     * true = Fork 策略（所有设备优先走本地代理，仅限验证过的官方媒体 HTTPS 地址），
     * false = 上游策略（Android 6.0 以下先 native 直连，跳转仅限 B 站域名）。
     */
    public static final String SHORT_VIDEO_FORK_POLICY = "short_video_fork_policy";
    // 与活跃统计一样，仅首次采用新键时重置旧版选择。
    public static final String CRASH_REPORT_ENABLE = "crash_report_enabled_v2";
    public static final boolean CRASH_REPORT_DEFAULT = true;
    //活跃设备统计：每天最多上报一次「匿名安装标识 + 版本 + 机型」，用于统计日活/月活。
    //与崩溃上报分开授权（同一张表、同一通道，crash_type=launch），默认开启，可单独关闭
    // 本次升级统一恢复默认开启。忽略 usage_stats_enable 和 usage_stats_opt_in，之后保留用户的新选择。
    public static final String USAGE_STATS_ENABLE = "usage_stats_enabled_v2";
    public static final boolean USAGE_STATS_DEFAULT = true;
    //上次上报活跃统计的日期（yyyyMMdd），用于每天只报一次
    public static final String USAGE_STATS_LAST_DAY = "usage_stats_last_day";
    //关闭界面过渡动画：关掉 Activity 转场与页面渐入渐出（低配设备/晕动症用户），默认关闭（动画照常）
    public static final String DISABLE_ANIMATION = "ui_disable_animation";
    //每次冷启动自动检查更新（GitHub 直连 + 内置镜像），只有打开后才在启动时探测，默认关闭
    public static final String UPDATE_CHECK_ON_START = "update_check_on_start";
    //接口出错时是否展示可复制的完整详情（接口名、参数、B站返回码与原始返回片段），默认关闭
    public static final String API_ERROR_DETAIL = "dev_api_error_detail";
    //加载阶段可视化（实验室）：播放时在底部显示当前卡在哪个阶段及各步耗时，默认关闭
    public static final String PLAYER_LOAD_TRACE = "player_load_trace";
    //听歌快速加载：预取下一首 + 音频落盘缓存（切歌/拖动进度条直接命中本地），默认开启
    public static final String AUDIO_FAST_LOAD = "audio_fast_load";
    /** 0 auto, 1 16MB, 2 32MB, 3 64MB; appended 4=legacy 80MB default. */
    public static final String CACHE_AUDIO_LIMIT = "cache_audio_limit_index";
    /** 冷启动后台清理过期的临时缓存（歌词/弹幕/导入视频/旧更新包）；默认关闭，开关在「下载与存储」 */
    public static final String CACHE_AUTO_CLEAN = "cache_auto_clean_enable";
    /** Feature reference: BiliTerminal-RE AudioLyricProvider (163ebd64, GPLv3). */
    public static final String AUDIO_LYRIC_NETEASE = "audio_lyric_netease_enable";
    public static final boolean AUDIO_LYRIC_NETEASE_DEFAULT = true;

    public static final String SETTINGS_HOME_LAYOUT = "settings_home_layout_v1";

    // Separate round More menu orders, stored by stable action ID.
    public static final String PLAYER_AUDIO_MORE_ORDER = "player_audio_more_order";
    public static final String PLAYER_MUSIC_MORE_ORDER = "player_music_more_order";

    //音乐播放器倍速（0.25~3.0，默认 1.0）：换歌重建 ijk 实例后按此值重套
    public static final String AUDIO_PLAYBACK_SPEED = "audio_playback_speed";
    //听歌音效（仅收藏夹音频播放器）：均衡器总开关 / 预设 / 自定义 5 段增益 / 响度增强百分比
    public static final String AUDIO_EQ_ENABLED = "audio_eq_enabled";
    public static final String AUDIO_EQ_PRESET = "audio_eq_preset";
    public static final String AUDIO_EQ_CUSTOM_BANDS = "audio_eq_custom_bands";
    public static final String AUDIO_LOUDNESS_BOOST = "audio_loudness_boost";
    //私信输入区旧版样式：默认新版（图片/表情/换行同一行，无收起按钮）；开启后恢复 2x2 带收起按钮
    public static final String PRIVATE_MSG_LEGACY_LAYOUT = "private_msg_legacy_layout";
    //标题栏「长按呼出菜单」：开启后非圆屏视频详情页隐藏回首页小房子，长按标题栏弹菜单
    public static final String TITLE_NAVIGATION_MODE = "title_navigation_mode";
    public static final String HOME_LONG_PRESS_MENU = "home_long_press_menu";
    //是否已经就"快速加载会占用本地存储"提示过用户，只提示一次
    public static final String AUDIO_FAST_LOAD_ASKED = "audio_fast_load_asked";
    //Bangumi 接口源：auto（镜像优先自动降级）/direct（官方）/bgmapi/kazumi（镜像）
    public static final String BGM_BASE_MODE = "bgm_base_mode";
    //Bangumi 封面是否走 wsrv.nl 图片代理：国内直连 lain.bgm.tv 常失败，默认开启
    public static final String BGM_IMAGE_PROXY = "bgm_image_proxy";

    // ================= 1.4.5 新增（各设置项放在日志指定的对应设置页面） =================
    /** 联动按键：软件在前台时把实体按键映射成自定义动作（偏好设置） */
    public static final String REFIX_KEY_BINDING_ENABLE = "refix_key_binding_enable";
    /** 按键映射，格式 "键码:动作;键码:动作"（动作见 {@code util/KeyActionBinder}）。同一动作可绑多个键码。 */
    public static final String REFIX_KEY_BINDING_MAP = "refix_key_binding_map";
    /** 联动按键「音量+/-」动作的模式：false=无极(应用内细粒度调节)，true=系统(还原音量键原生行为)。默认 false。 */
    public static final String REFIX_KEY_BINDING_VOLUME_SYSTEM = "refix_key_binding_volume_system";
    /** 图片观看页禁用右滑退出（默认开：右滑返回容易误触）（偏好设置） */
    public static final String REFIX_IMAGE_DISABLE_SWIPE = "refix_image_disable_swipe";
    /** 视频详情页默认静音播放（默认关）（内置播放器设置） */
    public static final String REFIX_DEFAULT_MUTE = "refix_default_mute";
    /** 静音起播的两档设置：true=软件增益，false=系统媒体音量。 */
    public static final String PLAYER_MUTE_MODE = "player_mute_mode";
    /** 视频详情页「静音播放」入口样式：0 = 默认（与播放并排）/ 1 = 自定义（移到播放按钮下方单独一行）/ 2 = 关闭入口（内置播放器设置） */
    public static final String REFIX_MUTE_ENTRY_STYLE = "refix_mute_entry_style";
    /** 无极调音时自动暂停正在播放的视频（默认开）（内置播放器设置） */
    public static final String REFIX_VOLUME_PAUSE_VIDEO = "refix_volume_pause_video";
    /** 无极调音支持按键/数值输入微调（默认开）（内置播放器设置） */
    public static final String REFIX_VOLUME_KEY_ADJUST = "refix_volume_key_adjust";
    /** 评论里的时间戳高亮并可点击跳转（默认开） */
    public static final String REFIX_REPLY_TIMESTAMP_LINK = "refix_reply_timestamp_link";
    /** 评论区：长按评论弹操作菜单并隐藏旁边的操作按钮，菜单「复制」才打开复制页（默认关，保留旧行为） */
    public static final String REPLY_LONG_CLICK_MENU = "reply_long_click_menu";
    /** 评论区：在头部展示自然翻页实际获取的主评论和子回复预览（默认关） */
    public static final String FOLDED_REPLY_HINT = "folded_reply_hint";
    /** 实验性旧版主评论分页，独立默认关闭；不影响楼中楼或定位评论。 */
    public static final String REPLY_LEGACY_PAGING = "reply_legacy_paging";
    /** 网络从断开恢复时弹提示并刷新当前页面（默认开）（偏好设置） */
    public static final String REFIX_NETWORK_RESTORE_TOAST = "refix_network_restore_toast";
    /** 消息页展示模式：0 = 14 大列表 / 1 = 22 小列表 / 2 = 41 小图标（界面设置） */
    public static final String REFIX_MSG_LAYOUT_MODE = "refix_msg_layout_mode";
    /** 弹窗点外部空白是否关闭（界面设置，默认开：保留旧行为，点外部关闭） */
    public static final String DIALOG_CANCEL_ON_TOUCH_OUTSIDE = "dialog_cancel_on_touch_outside";
    /**
     * 消息页使用 1.3.9 的旧版布局（true）。
     *
     * <p>默认 false：保持新版三模式；开启后回到 1.3.9 的四张全宽入口卡竖排
     * （含 `(n未读)` 旧文案）。只换布局与文案，加载/点击/下拉刷新逻辑不变。
     */
    public static final String MSG_UI_LEGACY = "msg_ui_legacy";
    /** 时间调到标题栏中央（界面设置，默认关：保持时间贴右） */
    public static final String TIME_CENTER_TITLE = "time_center_title";
    /** 主菜单列数：2 或 3（界面设置）；默认 2 */
    public static final String MENU_GRID_COLUMNS = "menu_grid_columns";
    /** 我的页面下方功能按钮改用圆形网格按钮（界面设置，默认关） */
    public static final String MYSPACE_ROUND_BUTTONS = "myspace_round_buttons";
    /** 列表沿用旧的布尔设置；仅当开启圆形按钮时读取此列数。 */
    public static final String MYSPACE_GRID_COLUMNS = "myspace_grid_columns";

    public static int mySpaceColumns() {
        if (!getBoolean(MYSPACE_ROUND_BUTTONS, false)) return 1;
        return getInt(MYSPACE_GRID_COLUMNS, 3) == 2 ? 2 : 3;
    }

    public static void setMySpaceColumns(int columns) {
        if (columns < 1 || columns > 3) throw new IllegalArgumentException("columns");
        SharedPreferences.Editor editor = sharedPreferences.edit()
                .putBoolean(MYSPACE_ROUND_BUTTONS, columns != 1);
        if (columns != 1) editor.putInt(MYSPACE_GRID_COLUMNS, columns);
        editor.apply();
    }

    /** 我的页面圆形按钮下方是否显示名字（界面设置，默认开） */
    public static final String MYSPACE_SHOW_LABELS = "myspace_show_labels";
    /** 有新消息时在应用内下方弹低遮挡悬浮胶囊（默认开）（通知与后台） */
    public static final String REFIX_MSG_BUBBLE = "refix_msg_bubble";
    /** 未读消息增长时发系统通知栏提醒（默认关，需要系统通知权限）（通知与后台） */
    // Prior removed feature must not silently reactivate stale historical opt-ins.
    public static final String REFIX_NOTIFY_ENABLE = "refix_notify_enable_v2";
    /** 任意前台页面都能弹出的全局未读气泡（默认关；消息页自带气泡不受此键影响） */
    public static final String GLOBAL_UNREAD_BUBBLE_ENABLE = "global_unread_bubble_enable";
    /** 自动检查 HiWear 公告并弹窗（默认开；只能由用户在设置里主动关闭，失败不会自动关闭） */
    public static final String HIWEAR_ANNOUNCEMENT_AUTO_CHECK = "hiwear_announcement_auto_check";

    // ================= 1.4.5 追加：刷新逻辑 =================
    /** 进入页面自动刷新开关（默认开：每次切页重新加载；动态、消息页不受影响）（偏好设置） */
    public static final String AUTO_REFRESH_ON_ENTER = "auto_refresh_on_enter";

    public static String cookies = "cookies";
    public static String mid = "mid";
    public static String csrf = "csrf";
    public static String access_key = "access_key";
    public static String refresh_token = "refresh_token";
    public static String setup = "setup";
    public static String last_version = "last_version";
    public static final String UPDATE_LOG_SEEN_CODE = "update_log_seen_code";
    public static String player = "player";
    public static String padding_horizontal = "padding_horizontal";
    public static String padding_vertical = "padding_vertical";
    public static String cookie_refresh = "cookie_refresh";
    public static String search_history = "search_history";
    public static String cover_play_enabled = "cover_play_enabled";
    public static String tutorial_version = "tutorial_version";

    public static SharedPreferences sharedPreferences;

    /** Keep the returned cancellation handle for the lifetime of the view (SP uses weak listeners). */
    public static Runnable observe(SharedPreferences.OnSharedPreferenceChangeListener listener) {
        SharedPreferences prefs = sharedPreferences;
        if (prefs == null) return () -> {};
        prefs.registerOnSharedPreferenceChangeListener(listener);
        return () -> prefs.unregisterOnSharedPreferenceChangeListener(listener);
    }

    /** Missing keys are deliberately distinct from explicit false/zero, including after upgrades. */
    public static boolean isSet(String key) {
        return sharedPreferences != null && sharedPreferences.contains(key);
    }

    public static SharedPreferences getSharedPreferences() {
        return sharedPreferences;
    }

    /**
     * 旧 2×2 快捷面板开关迁移：只有「旧开关显式打开 + 新开关 untouched」才继承打开，
     * 其它情况保留用户当前选择；迁移标记只写一次，避免用户后来关掉新面板又被重新打开。
     */
    public static boolean shouldEnableQuickPanelAfterMigration(boolean legacyEnabled, boolean newKeyPresent) {
        return legacyEnabled && !newKeyPresent;
    }

    /** 在 Application 初始化 SP 后调用一次。 */
    public static void migrateLegacyQuickPanel() {
        SharedPreferences prefs = getSharedPreferences();
        if (prefs == null || prefs.contains(QUICK_PANEL_MIGRATION_APPLIED)) return;
        boolean legacyEnabled = getBoolean(QUICK_SWIPE_ENABLE, false);
        boolean newKeyPresent = prefs.contains(QOOKIE_QUICK_ENABLE);
        SharedPreferences.Editor editor = prefs.edit().putBoolean(QUICK_PANEL_MIGRATION_APPLIED, true);
        if (shouldEnableQuickPanelAfterMigration(legacyEnabled, newKeyPresent)) {
            editor.putBoolean(QOOKIE_QUICK_ENABLE, true);
        }
        editor.apply();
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
     * 同步写整数：写盘完成才返回。用途同 {@link #putStringSync}——
     * 只给「写完马上杀进程」的路径用（如退出前记录待还原的系统媒体音量）。
     */
    public static void putIntSync(String key, int value) {
        if (sharedPreferences == null) return;
        //noinspection ApplySharedPref
        sharedPreferences.edit().putInt(key, value).commit();
    }

    /** 读取 SP 原始值；只在类型兜底分支调用（正常路径不触发，避免每次 get 都解析整份 XML）。 */
    private static Object rawValue(String key) {
        if (sharedPreferences == null) return null;
        try {
            return sharedPreferences.getAll().get(key);
        } catch (Throwable t) {
            return null;
        }
    }

    /*
     * 数值/布尔读取的类型兜底（测30）：
     * 设置导入导出走 org.json，JSON 数字解析回来只有 Integer/Double 两种，
     * 原来 putLong 的小值（如 0L）和 putFloat 的整数值（如 1.0f 的 dpi）会被存成 Integer。
     * 此后 getLong/getFloat 裸读直接 ClassCastException——dpi 在 Application 启动阶段
     * 就被 getFitDisplayContext() 读取，表现就是"导入设置后再也打不开软件"。
     * 与上面 getString 的兜底同思路：原地按 Number 转换保住用户值，绝不因类型错乱崩溃。
     */
    public static int getInt(String key, int def) {
        if (sharedPreferences == null) return def;
        try {
            int value = sharedPreferences.getInt(key, def);
            if (value == def) return value;
            SettingSchema.Rule rule = SettingSchema.rule(key);
            return rule == null ? value : rule.readInt(key, value, def);
        } catch (ClassCastException e) {
            Object v = rawValue(key);
            SettingSchema.Rule rule = SettingSchema.rule(key);
            if (rule != null) return rule.readInt(key, v, def);
            if (v instanceof Number) {
                int converted = ((Number) v).intValue();
                return converted;
            }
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
            Object v = rawValue(key);
            if (v instanceof Number) {
                long converted = ((Number) v).longValue();
                return converted;
            }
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
            Object v = rawValue(key);
            if (CrashReportUtil.isDeviceConsentKey(key)) return false;
            if (v instanceof Boolean) return (Boolean) v;
            // 旧播放端曾把此键解读为下标。兼容手动导入或保存的 0/1。
            if (PLAYER_MUTE_MODE.equals(key) && v instanceof Number) {
                Object mode = SettingSchema.rule(key).normalize(key, v);
                return mode instanceof Boolean ? (Boolean) mode : def;
            }
            if (v instanceof String) {
                if ("true".equalsIgnoreCase((String) v)) return true;
                if ("false".equalsIgnoreCase((String) v)) return false;
            }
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
            float value = sharedPreferences.getFloat(key, def);
            // These consumers clamp and, for audio speed, persist the nearest supported value.
            if (AUDIO_PLAYBACK_SPEED.equals(key) || "player_volume_gain".equals(key)) {
                return Float.isNaN(value) ? def : value;
            }
            if (value == def || SettingSchema.rule(key) == null) return value;
            return SettingSchema.accepts(key, value) ? value : def;
        } catch (ClassCastException e) {
            Object v = rawValue(key);
            SettingSchema.Rule rule = SettingSchema.rule(key);
            if (rule != null) {
                Object converted = rule.normalize(key, v);
                return converted instanceof Number ? ((Number) converted).floatValue() : def;
            }
            if (v instanceof Number) {
                float converted = ((Number) v).floatValue();
                return converted;
            }
            return def;
        }
    }

    public static void removeValue(String key) {
        sharedPreferences.edit().remove(key).apply();
    }

}
