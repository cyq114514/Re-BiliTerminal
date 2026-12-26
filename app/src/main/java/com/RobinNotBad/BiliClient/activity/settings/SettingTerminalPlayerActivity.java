package com.RobinNotBad.BiliClient.activity.settings;

import android.os.Build;
import android.content.Context;
import android.os.Bundle;

import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.util.DashCoreTrace;
import com.RobinNotBad.BiliClient.activity.player.AudioEffectActivity;
import com.RobinNotBad.BiliClient.activity.player.PlayerSubtitlePreference;
import com.RobinNotBad.BiliClient.adapter.SettingsAdapter;
import com.RobinNotBad.BiliClient.model.SettingSection;
import com.RobinNotBad.BiliClient.service.dash.IndexedDashCore;
import com.RobinNotBad.BiliClient.util.IjkBackend;
import com.RobinNotBad.BiliClient.util.FixedPlaybackQuality;
import com.RobinNotBad.BiliClient.util.SegmentSkipController;
import com.RobinNotBad.BiliClient.util.SegmentSkipMode;
import com.RobinNotBad.BiliClient.util.SharedPreferencesUtil;

import java.util.ArrayList;
import java.util.List;

public class SettingTerminalPlayerActivity extends GroupedSettingsActivity {

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setPageName("内置播放器设置");

        final List<SettingSection> sectionList = groupSettings(buildSections(this));

        recyclerView.setHasFixedSize(true);

        SettingsAdapter adapter = new SettingsAdapter(this, sectionList);
        setAdapter(adapter);
        scrollToSettingTitle(sectionList);

        setRefreshing(false);

    }

    /**
     * 条目清单抽成静态方法（2026-11-07 设置页重构，搜索自动索引用）。
     * 重排为「播放行为/手势/画面与音量/番剧/引擎/弹幕/字幕/播放页按钮/互动/听歌」分组；
     * 「后台/熄屏继续播放」迁出到 NotificationBackgroundSettingsActivity（key 不变）；
     * 弹幕组若干标题按实际效果改名；「强制为滚动弹幕」自此版本起真正生效。
     */
    public static List<SettingSection> buildSections(Context context) {
        final List<SettingSection> sectionList = new ArrayList<>();
        sectionList.add(new SettingSection("title", "播放行为", "", "", ""));
        sectionList.add(new SettingSection("choose", "强制画质", FixedPlaybackQuality.KEY,
                "仅限内置播放器的普通在线视频，优先于按网络设置的默认档。片源或账号没有该档、"
                        + "设备不兼容时不会自动降档，可选择仅本次用兼容画质。高画质可能更卡、"
                        + "更耗流量和电；番剧、短视频、直播和缓存不受影响。",
                "0", FixedPlaybackQuality.labels()));
        sectionList.add(new SettingSection("switch", "长按倍速", "player_longclick", "", "true"));
        sectionList.add(new SettingSection("switch", "双击快进快退", "player_doubletap_seek", "", "false"));
        sectionList.add(new SettingSection("input_int", "快进快退秒数", "player_doubletap_seek_seconds", "", "10"));
        sectionList.add(new SettingSection("switch", "显示快进快退按钮", "player_seek_buttons",
                "在播放页左侧（倍速那一列）显示 ±N 秒按钮；关掉后只保留双击/横滑调进度", "true"));
        sectionList.add(new SettingSection("switch", "横滑调进度", "player_swipe_seek",
                "在播放画面上左右滑动调整进度，松手才跳转；画面放大后单指拖动仍然是拖动画布",
                "true"));
        sectionList.add(new SettingSection("input_float", "横滑调进度灵敏度", "player_swipe_seek_scale",
                "满屏滑动对应的进度倍率，支持 0.25 / 0.5 / 1.0 / 1.5 / 2.0 / 3.0；"
                        + "手表低 DPI 手指一动跳太多时调小，想划一点就跳远时调大",
                "1.0"));
        sectionList.add(new SettingSection("switch", "单视频循环播放", "player_loop",
                "当前视频播完后自动从头再放（原「洗脑循环」）", "false"));
        sectionList.add(new SettingSection("switch", "默认开启自动续播", "player_auto_next_default",
                "进入分P视频时默认打开自动连播（播完自动跳下一P）；播放页/qookie 更多里的「自动续播」开关仍可随时切换。"
                        + "qookie 样式下该项也可绑到随心按钮或放进「更多」菜单", "false"));
        sectionList.add(new SettingSection("switch", "记住倍速", "player_speed_remember",
                "手动调整倍速后，之后的视频（含换P/换清晰度）自动应用", "false"));
        sectionList.add(new SettingSection("switch", "默认横屏", "player_autolandscape", "", "false"));
        sectionList.add(new SettingSection("switch", "从历史位置播放", "player_from_last",
                context.getString(R.string.desc_fromlast),
                "true"));
        sectionList.add(new SettingSection("switch", "本地缓存续播", "player_local_resume",
                "本地缓存视频从上次离开的位置继续播放；进度存在视频目录里，不联网。"
                        + "隐私模式下不记录",
                "true"));
        sectionList.add(new SettingSection("switch", "显示实时人数", "player_show_online",
                context.getString(R.string.desc_showonline),
                "false"));
        sectionList.add(new SettingSection("switch", "播放页顶栏显示时间", "player_show_clock",
                "在播放页顶栏右上角电量旁显示当前时间", "true"));
        sectionList.add(new SettingSection("switch", "投屏状态胶囊", "cast_capsule",
                "投屏中在页面顶部显示悬浮胶囊，点击进入遥控器；关掉只隐藏胶囊，不影响投屏本身",
                "true"));
        sectionList.add(new SettingSection("switch", "播放视频时暂停后台音乐", "player_pause_bg_music",
                "开启后，视频起播会自动暂停正在放的歌（从通知栏或顶部悬浮球手动继续）；"
                        + "关闭则保持两路同时播放", "true"));

        sectionList.add(new SettingSection("title", "手势与画面", "", "", ""));
        sectionList.add(new SettingSection("switch", "双击优先还原缩放/移动", "player_doubletap_reset_first",
                "开启后，双击会优先还原视频缩放与位置，再进行播放/暂停切换", "true"));
        sectionList.add(new SettingSection("switch", "视频可缩放", "player_scale",
                context.getString(R.string.desc_scale), "true"));
        sectionList.add(new SettingSection("input_float", "进入视频默认缩放倍率",
                SharedPreferencesUtil.PLAYER_DEFAULT_ZOOM,
                "1.0~5.0，默认 1.0=不缩放；进入视频时按此倍率放大画面，之后可手动缩放/复位，换P或重进重新生效", "1.0"));
        sectionList.add(new SettingSection("switch", "缩放到头震动提示", "player_zoom_boundary_haptic",
                "双指捏合达到放大或缩小上限时，轻震一次；遵循系统触觉反馈设置", "false"));
        sectionList.add(new SettingSection("switch", "缩放时可移动", "player_doublemove",
                context.getString(R.string.desc_doublemove),
                "true"));

        sectionList.add(new SettingSection("title", "音量与音频", "", "", ""));
        //软件音量增益：原「无极调音（0-100）」名称不直白，改名（2026-11-07 设置页重构）。
        //和播放页长按音量按钮弹出的滑条共用 player_volume_gain（0~100 的百分比）
        sectionList.add(new SettingSection("input_float", "软件音量增益（0-100）", "player_volume_gain",
                "软件增益，100 为原音量。系统音量档位很少的设备（手表/点读笔）用它可以调出 35 这种精确档位；"
                        + "与播放页长按音量按钮打开的滑条是同一个值", "100"));
        sectionList.add(new SettingSection("open", "圆屏音频「更多」排序", AudioPlayerMoreSortActivity.class.getName(),
                "仅圆屏音频播放器布局生效；不改变方屏布局，也可提前设置。", ""));
        sectionList.add(new SettingSection("open", "圆屏音乐「更多」排序", MusicPlayerMoreSortActivity.class.getName(),
                "仅圆屏音乐播放器布局生效；不改变方屏布局，也可提前设置。", ""));

        //条目21：静音播放的实现方式——软件增益置零只影响本app；系统音量置零会影响整个系统
        sectionList.add(new SettingSection("choose", "静音播放方式", SharedPreferencesUtil.PLAYER_MUTE_MODE,
                "点「静音播放」时把哪里置零：软件增益只静音本应用、可随时用调音滑条恢复；系统音量会把整机媒体音量归零（记得调回来）",
                "true", new String[]{"无极调音置零（推荐）", "系统音量置零"}));
        sectionList.add(new SettingSection("switch", "默认静音播放", SharedPreferencesUtil.REFIX_DEFAULT_MUTE,
                "每次进视频都默认静音起播；播放页仍可随时调音恢复", "false"));
        //静音播放入口样式：三选一（≥3 项按 int 下标存，默认 0 与播放并排）
        sectionList.add(new SettingSection("choose", "静音播放入口", SharedPreferencesUtil.REFIX_MUTE_ENTRY_STYLE,
                "视频详情页「静音播放」按钮的位置：默认与播放并排；自定义移到播放按钮下方单独一行；关闭则不显示入口（仍可用默认静音或播放页调音）",
                "0", new String[]{"默认（并排）", "自定义（播放下方）", "关闭入口"}));
        //条目10：调音时自动暂停视频，关闭调音面板后恢复
        sectionList.add(new SettingSection("switch", "调音时暂停视频", SharedPreferencesUtil.REFIX_VOLUME_PAUSE_VIDEO,
                "打开无极调音面板时自动暂停视频，方便听准音量；关闭面板后自动恢复", "true"));
        //条目22：调音面板的按键微调与数值输入
        sectionList.add(new SettingSection("switch", "调音支持按键/数值微调", SharedPreferencesUtil.REFIX_VOLUME_KEY_ADJUST,
                "调音面板打开时可用音量键 ±1%、点百分比直接输入数值；关闭后只能拖滑条，避免误触", "true"));
        //纯音频播放：原「听视频模式」，按实际效果改名（2026-11-07 设置页重构）
        sectionList.add(new SettingSection("switch", "纯音频播放（听视频）", "player_audio_only",
                context.getString(R.string.desc_audio_only), "false"));
        //收藏夹「听全部（纯音频）」的加载策略：预取下一首 + 音频落盘缓存，
        //切歌与拖动进度条直接命中本地；关掉后回到"每次回源"的直连方式
        sectionList.add(new SettingSection("switch", "听歌快速加载", SharedPreferencesUtil.AUDIO_FAST_LOAD,
                "预取下一首，并把听过的音频缓存到本地：切歌、拖动进度条都更快。"
                        + "最多占用 80MB 本地空间，超出后自动清理最久没听的；关掉后不占用空间，但加载变慢",
                "true"));

        sectionList.add(new SettingSection("open", "听歌音效", AudioEffectActivity.class.getName(),
                "均衡器预设/自定义五段增益、响度增强（100%/125%/150%）；只影响收藏夹听歌，"
                        + "设备不支持系统音效时自动降级为原声/100%，不影响播放", ""));
        sectionList.add(new SettingSection("switch", "网易云歌词兜底", SharedPreferencesUtil.AUDIO_LYRIC_NETEASE,
                "只在找不到 B 站字幕时把从标题提取的歌曲关键词发送给网易云音乐查询歌词。"
                        + "关闭后不再发起新的网易云查询，仍可使用已保存的歌词。",
                String.valueOf(SharedPreferencesUtil.AUDIO_LYRIC_NETEASE_DEFAULT)));
        sectionList.add(new SettingSection("switch", "逐字歌词", SharedPreferencesUtil.AUDIO_LYRIC_WORD_BY_WORD,
                "酷我歌曲有逐字时间轴时，当前歌词按每个字/词的歌唱进度逐字点亮（逐字滚动）；"
                        + "关闭后只按整行高亮。圆屏与方屏歌词页均生效。",
                String.valueOf(SharedPreferencesUtil.AUDIO_LYRIC_WORD_BY_WORD_DEFAULT)));

        sectionList.add(new SettingSection("title", "番剧", "", "", ""));
        //片头/片尾时间点由 B 站官方接口随取流一起下发（clip_info_list），不依赖第三方服务
        //默认档位取自 SegmentSkipMode.DEFAULT（当前是「手动跳过」），
        //defaultValue 与读侧共用同一个来源，避免两处漂移
        sectionList.add(new SettingSection("choose", "番剧片头/片尾跳过", SegmentSkipController.KEY_MODE,
                "只对番剧生效。总是跳过会直接跳到片段结束；跳过一次在你手动拖回去后不再跳；"
                        + "手动跳过会在片段区间内显示一个跳过按钮；仅显示只提示不跳",
                String.valueOf(SegmentSkipMode.defaultIndex()),
                SegmentSkipMode.labels()));

        sectionList.add(new SettingSection("title", "解码与渲染", "", "", ""));
        sectionList.add(new SettingSection("switch", "启用 DASH 播放", IjkBackend.DASH_KEY,
                "默认关闭。手动开启后，普通视频和番剧可使用 DASH；遇到播放异常可关闭，改用 MP4。",
                String.valueOf(IjkBackend.dashDefault())));
        sectionList.add(new SettingSection("choose_dialog", "DASH 实现", IjkBackend.DASH_ENGINE_KEY,
                "默认使用新版。仅在启用 DASH 后生效，重新打开视频后应用。",
                String.valueOf(IjkBackend.DASH_ENGINE_DEFAULT),
                new String[]{"原版 DASH", "新版 DASH（索引分段）"}));
        if (IndexedDashCore.isParallelSupported(Build.VERSION.SDK_INT)) {
            sectionList.add(new SettingSection("switch", "音视频并行请求与预读取（实验性）", DashCoreTrace.KEY_PARALLEL,
                    "仅新版 DASH 有效。起播和历史续播会同时读取一小段音视频；手动跳转沿用原有读取方式。重新打开视频生效。", "false"));
        } else {
            sectionList.add(new SettingSection("text", "音视频并行请求与预读取", "",
                    "音视频并行请求与预读取：Android 4.4 暂不支持，仍可使用新版 DASH 播放。", ""));
        }
        sectionList.add(new SettingSection("switch", "记录 DASH 诊断", DashCoreTrace.KEY_DIAGNOSTICS,
                "默认关闭。开启后，下次播放起会在本机记录请求状态、缓冲和首帧耗时，不包含播放地址或账号信息。", "false"));
        sectionList.add(new SettingSection("open", "导出 DASH 诊断", DashCoreExportActivity.class.getName(),
                "分享最近的本地记录，不自动上传。", ""));
        sectionList.add(new SettingSection("choose", "显示方式", "player_display",
                context.getString(R.string.desc_display),
                String.valueOf(Build.VERSION.SDK_INT < 26),
                new String[]{"TextureView", "SurfaceView"}));
        sectionList.add(new SettingSection("choose", "解码方式", "player_codec",
                context.getString(R.string.desc_videocodec), "true",
                new String[]{"硬件解码", "软件解码"}));
        sectionList.add(new SettingSection("choose", "音频输出", "player_audio",
                context.getString(R.string.desc_audiocodec), "false",
                new String[]{"OpenSles", "AudioTrack"}));

        sectionList.add(new SettingSection("title", "弹幕", "", "", ""));
        //弹幕屏蔽词（1.3.3 反馈：能不能加入弹幕屏蔽词）
        sectionList.add(new SettingSection("input_string", "弹幕屏蔽词", "danmaku_blocked_words",
                "逗号或空格分隔的关键词，弹幕文字包含任一关键词即整条不显示；留空不过滤。改完从下个视频生效",
                ""));
        //空降弹幕：点击带时间点的弹幕直接跳到该位置；原「空降弹幕」是B站黑话，标题补充说明
        sectionList.add(new SettingSection("switch", "点击时间戳弹幕跳转（空降）", "player_danmaku_airborne",
                "点击弹幕里带时间点的内容（如「空降05:30」）可直接跳到该位置", "true"));
        //强制滚动弹幕：把左右/底部弹幕统一转为右→左滚动（两个解析器均已实现）
        sectionList.add(new SettingSection("switch", "强制为滚动弹幕", "player_danmaku_forceR2L",
                context.getString(R.string.desc_danmaku_force_r2l), "false"));
        //弹幕防重叠：key 里存的是「允许重叠」，界面按实际效果命名
        sectionList.add(new SettingSection("switch", "允许弹幕重叠", "player_danmaku_allowoverlap", "", "true"));
        sectionList.add(new SettingSection("switch", "合并重复弹幕", "player_danmaku_mergeduplicate", "",
                "false"));
        sectionList.add(new SettingSection("switch", "显示直播弹幕发送者", "player_danmaku_showsender",
                context.getString(R.string.desc_danmaku_showsender), "true"));
        sectionList.add(new SettingSection("input_int", "弹幕最大行数", "player_danmaku_maxline", "", "15"));
        //同屏弹幕上限（2026-11-14 反馈：低性能设备弹幕滚动一卡一卡）：
        //满员后新滚动弹幕暂不上屏，直接减少每帧绘制量。默认 30；-1=引擎自动，0=不限制
        sectionList.add(new SettingSection("input_int", "同屏弹幕上限", "player_danmaku_max_visible",
                "同屏滚动弹幕达到该数量后，新弹幕暂不上屏。低性能设备调小（如 20）可减少弹幕卡顿；-1=引擎自动，0=不限制。改完从下个视频生效",
                "30"));
        sectionList.add(new SettingSection("input_float", "弹幕缩放倍率", "player_danmaku_size", "", "0.7"));
        sectionList.add(new SettingSection("input_float", "弹幕不透明度", "player_danmaku_transparency", "",
                "0.5"));
        sectionList.add(new SettingSection("input_float", "弹幕速度倍率", "player_danmaku_speed", "", "1.0"));
        //高能进度条：原「显示高能进度条」，B站黑话，标题补充说明
        sectionList.add(new SettingSection("switch", "弹幕密度曲线（高能条）", "player_high_energy",
                context.getString(R.string.desc_player_high_energy), "false"));

        sectionList.add(new SettingSection("title", "字幕", "", "", ""));
        sectionList.add(new SettingSection("choose", "开播字幕", PlayerSubtitlePreference.KEY_START_MODE,
                "手动：沿用自动弹出字幕选择。中文：优先人工中文字幕，开启允许仅 AI 字幕后可用 AI 中文。"
                        + "关闭：不自动显示字幕，仍可在播放器内手动开启。",
                String.valueOf(PlayerSubtitlePreference.DEFAULT_MANUAL),
                new String[]{"手动", "中文", "关闭"}));
        sectionList.add(new SettingSection("switch", "自动弹出字幕选择", "player_subtitle_autoshow",
                context.getString(R.string.desc_subtitle_autoshow), "true"));
        sectionList.add(new SettingSection("switch", "允许仅AI字幕", "player_subtitle_ai_allowed",
                context.getString(R.string.desc_subtitle_ai_allowed), "false"));
        sectionList.add(new SettingSection("input_float", "字幕校准（秒）", "player_subtitle_delta",
                "将字幕提前/退后一段时间，从而与视频对齐", "0.3"));
        sectionList.add(new SettingSection("input_float", "字幕字号（sp）", "player_subtitle_text_size",
                "CC 字幕文字大小，单位 sp；默认 11，重进播放页生效", "11"));
        sectionList.add(new SettingSection("input_int", "字幕竖直偏移（dp）", "player_subtitle_offset_y",
                "字幕相对默认位置的竖直偏移，单位 dp；正数上移、负数下移，重进播放页生效", "0"));

        sectionList.add(new SettingSection("title", "播放页按钮", "", "", ""));
        sectionList.add(new SettingSection("switch", "隐藏播放/暂停按钮", SharedPreferencesUtil.PLAYER_HIDE_PLAY_BUTTON,
                "只隐藏点播的播放/暂停按钮，不挪动其他按钮。双击画面中央仍可播放或暂停，播放失败时会显示重试按钮。",
                "false"));
        sectionList.add(new SettingSection("open", "播放器布局编辑器", PlayerLayoutEditorActivity.class.getName(),
                "拖动按钮、交换位置，分别保存各样式和屏幕方向的布局", ""));
        sectionList.add(new SettingSection("switch", "显示旋转按钮", "player_ui_showRotateBtn", "", "true"));
        sectionList.add(new SettingSection("switch", "显示弹幕按钮", "player_ui_showDanmakuBtn", "", "true"));
        sectionList.add(new SettingSection("switch", "显示清晰度按钮", "player_ui_showQualityBtn",
                "", "true"));
        sectionList.add(new SettingSection("switch", "显示分P按钮", "player_ui_showPageBtn",
                "", "true"));
        //控制层样式三选一：0=新版悬浮底卡、1=旧版1.3.9、2=qookie 圆形表盘 HUD。
        //由原「旧版播放器控制栏样式」开关升级而来（旧开关仅作迁移兼容，读侧以本键为准）。
        //布局在 onCreate 里三选一，所以改完要重进播放页。
        sectionList.add(new SettingSection("choose", "播放器控制栏样式", SharedPreferencesUtil.PLAYER_UI_STYLE,
                "新版=悬浮底卡+圆形图标底；旧版=1.3.9 通栏灰条+方形按钮；qookie样式（测试）=圆形表盘 HUD（顶部弧形时间胶囊、圆周按钮、右侧弓形展开更多）。切换后重进播放页生效",
                "0", new String[]{"新版", "旧版(1.3.9)", "qookie样式（测试）"}));

        //qookie 主题设置已提升为一级设置项（位于界面设置下方），内置播放器页不再保留入口。

        sectionList.add(new SettingSection("title", "互动视频", "", "", ""));
        sectionList.add(new SettingSection("input_float", "互动选项字体大小", "player_interaction_choice_size", "", "17.0"));
        sectionList.add(new SettingSection("switch", "互动选项自动竖屏", "player_interaction_portrait",
                "横屏播放互动视频时，弹出选项的瞬间自动转成竖屏，选完再转回横屏。"
                        + "低分辨率设备横屏放不下全部选项时很有用（页面本来就是竖屏则不动）", "false"));
        return sectionList;
    }
}