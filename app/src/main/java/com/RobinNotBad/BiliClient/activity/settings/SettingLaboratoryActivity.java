package com.RobinNotBad.BiliClient.activity.settings;

import android.annotation.SuppressLint;
import android.content.Context;
import android.os.Bundle;

import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.adapter.SettingsAdapter;
import com.RobinNotBad.BiliClient.model.SettingSection;
import com.RobinNotBad.BiliClient.util.CrashReportUtil;
import com.RobinNotBad.BiliClient.util.FileUtil;
import com.RobinNotBad.BiliClient.util.Logu;
import com.RobinNotBad.BiliClient.util.SharedPreferencesUtil;

import java.util.ArrayList;
import java.util.List;

public class SettingLaboratoryActivity extends GroupedSettingsActivity {

    @SuppressLint({"MissingInflatedId", "SetTextI18n"})
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setPageName("实验室");

        final List<SettingSection> sectionList = groupSettings(buildSections(this));

        recyclerView.setHasFixedSize(true);

        SettingsAdapter adapter = new SettingsAdapter(this, sectionList);
        setAdapter(adapter);
        scrollToSettingTitle(sectionList);

        setRefreshing(false);
    }

    /**
     * 条目清单抽成静态方法（2026-11-07 设置页重构，搜索自动索引用）。
     * 2026-11-07 重构：缓存路径/图片路径/旧版下载器迁出到 DownloadStorageSettingsActivity；
     * 表冠适配 3 条从偏好设置迁入（key 不变）；「显示视频分段」改名「显示章节看点」。
     */
    public static List<SettingSection> buildSections(Context context) {
        final List<SettingSection> sectionList = new ArrayList<>();
        sectionList.add(new SettingSection("title", "可用性", "", "", ""));
        sectionList.add(new SettingSection("switch", "新版弹幕获取方式", "new_danmaku_api",
                context.getString(R.string.desc_new_danmaku_api), "true"));
        sectionList.add(new SettingSection("switch", "超大弹幕保护", "danmaku_auto_load_limit",
                "视频弹幕超过 5000 条时不再自动加载，避免低配机把整场弹幕一次塞进内存；点播放页的弹幕按钮可手动加载", "false"));
        sectionList.add(new SettingSection("switch", "私信未读标记", SharedPreferencesUtil.PRIVATE_MSG_UNREAD_BADGE_ENABLE,
                context.getString(R.string.desc_private_msg_unread_badge_enable), "false"));
        sectionList.add(new SettingSection("switch", "文字跑马灯", "marquee_enable", context.getString(R.string.setting_lab_marquee),
                "true"));
        //表冠滚动适配（启用开关 + 列表/页面灵敏度）已于 1.4.5 移到「设置 → 界面设置」，与圆屏适配同页。
        //表冠缩放（用户反馈 2026-11-07）：图片页与播放页分别开关，默认关——不改变原有手感
        sectionList.add(new SettingSection("switch", "表冠缩放图片", "ui_rotatory_image_zoom",
                "在看图页旋转表冠放大/缩小当前图片（1x~6.25x，与双指缩放同一个范围）", "false"));
        sectionList.add(new SettingSection("switch", "表冠缩放视频", "ui_rotatory_video_zoom",
                "在播放页旋转表冠放大/缩小画面（1x~5x，双击可复位）", "false"));
        //缩放灵敏度（用户反馈 2026-11-08）：步进原来是写死的 1.15/1.08，转一格跳太多，
        //这里放开成可调。0 = 没设过，代码里回落到原默认值，老用户手感不变
        sectionList.add(new SettingSection("input_float", "表冠缩放灵敏度（图片）", "ui_rotatory_image_zoom_step",
                "每一格表冠放大/缩小的倍数。默认 1.15；越接近 1 越细腻，越大越快。填 0 表示用默认值", "0"));
        sectionList.add(new SettingSection("input_float", "表冠缩放灵敏度（视频）", "ui_rotatory_video_zoom_step",
                "每一格表冠放大/缩小的倍数。默认 1.08；越接近 1 越细腻，越大越快。填 0 表示用默认值", "0"));

        sectionList.add(new SettingSection("title", "播放器", "", "", ""));
        sectionList.add(new SettingSection("switch", "长视频分段加载（非 DASH）",
                SharedPreferencesUtil.SINGLE_FILE_SEGMENT_LOAD,
                "针对没有使用 DASH 的单文件长视频（旧的 mp4/flv 直链）：把文件按 256KB 分段，"
                        + "经本地代理边下边播并提前并行预取后续分段，同时优先预取文件尾部，"
                        + "起播更快、拖动后也能直接命中已下载分段。"
                        + "关闭：回到原策略（播放器请求整段透传，不分段预取）。默认打开。",
                "true"));
        sectionList.add(new SettingSection("switch", "强制横屏（软件旋屏）", "dev_player_rotate_software",
                "系统旋屏在部分设备（如小米手表）上会显示不全、或某些分辨率下根本横不过来时打开："
                        + "播放器改为把画面自己旋转 90°，并自动切到 TextureView。"
                        + "配合「播放器自动横屏」开启后，进播放页会直接横屏，不必再手动点旋转按钮。", "false"));
        //章节看点：原「显示视频分段」用词与官方功能名不一致，改名（2026-11-07 设置页重构）
        sectionList.add(new SettingSection("switch", "显示章节看点", "player_show_viewpoints",
                "显示视频的章节看点信息，可快速跳转到指定章节", "false"));
        sectionList.add(new SettingSection("switch", "系统媒体控件", SharedPreferencesUtil.PLAYER_MEDIA_SESSION_ENABLE,
                context.getString(R.string.setting_lab_media_session), "false"));
        sectionList.add(new SettingSection("switch", "互动视频调试", "player_interaction_debug",
                "在互动视频播放时，在左侧倍速按钮上方显示调试按钮，可以查看和修改互动视频的变量", "false"));

        sectionList.add(new SettingSection("title", "短视频", "", "", ""));
        sectionList.add(new SettingSection("switch", "增强短视频加载策略（Fork）",
                SharedPreferencesUtil.SHORT_VIDEO_FORK_POLICY,
                "打开：使用 Fork 的短视频策略——所有设备优先经本地代理取流，并跟随官方 CDN 的 HTTPS 镜像跳转，"
                        + "复用 CDN 长连接，起播更快、弱网/老设备上显著减少卡在“正在加载”的情况。"
                        + "关闭：回到上游策略（Android 6.0 以下先 native 直连，跳转仅允许 B 站域名）。默认打开。",
                "true"));
        sectionList.add(new SettingSection("switch", "预缓冲下一条（实验）", "short_video_prebuffer",
                "在后台提前把下一条短视频 prepare 好，翻页即起播（正常情况下也会预取播放地址，"
                        + "此开关只是额外加一层缓冲）。注意：手表等低配设备同时跑两个硬解实例可能吃力，"
                        + "出现卡顿/加载失败请关闭本开关。", "false"));

        sectionList.add(new SettingSection("title", "网络请求", "", "", ""));
        //请求重试：原「接口重试间隔/次数」是开发术语，改名（2026-11-07 设置页重构）
        sectionList.add(new SettingSection("input_float", "请求重试间隔（秒）", SharedPreferencesUtil.API_RETRY_INTERVAL_SECONDS,
                context.getString(R.string.setting_lab_api_retry_interval), "0.1"));
        sectionList.add(new SettingSection("input_int", "请求重试次数", SharedPreferencesUtil.API_RETRY_MAX_TIMES,
                context.getString(R.string.setting_lab_api_retry_max_times), "5"));

        sectionList.add(new SettingSection("title", "调试", "", "", ""));
        //以下调试开关一律默认关闭，且与是否 debug 构建无关：
        //它们会改变应用行为、产生额外请求或本地落盘，普通用户误开只会带来困扰
        //排查接口问题用：把失败请求的接口名、参数、B站返回码与原始返回片段整理成可复制的详情页
        sectionList.add(new SettingSection("switch", "显示详细接口错误", SharedPreferencesUtil.API_ERROR_DETAIL,
                "打开后，接口出错时会弹出可滚动、可复制的详情页（接口名、请求参数、B站返回码、原始返回片段），"
                        + "不再只弹一句短提示。排查加载不出来、读得到数量但列表是空的问题时打开，把详情页内容发给维护者即可。",
                "false"));
        //加载阶段可视化：播放时在底部贴一张卡片，实时显示加载链路走到哪一步、每步耗时。
        //排查「一直卡在载入视频中」时打开，就能直接看到卡在解析地址/设置数据源/提交准备等环节。
        sectionList.add(new SettingSection("switch", "加载阶段可视化", SharedPreferencesUtil.PLAYER_LOAD_TRACE,
                "打开后，播放视频时会在屏幕底部显示一条加载轨迹，实时标出当前卡在哪个环节、"
                        + "以及从进入播放页到首帧每一步各花了多久。排查「一直卡在载入视频中」时打开；"
                        + "只在本机显示，不上传。默认关闭。", "false"));
        //HTTP 请求追踪：默认关闭；开启后每个请求记录一行脱敏日志（不读媒体 body，不改变请求行为）
        sectionList.add(new SettingSection("switch", "HTTP 请求追踪", Logu.KEY_HTTP_TRACE,
                "记录方法、源站、状态、耗时及可观测的重定向。不记录路径、查询参数、请求或响应正文。"
                        + "未测阶段显示 n/a。仅在主动导出时分享最近的 HTTP 追踪。",
                "false"));
        sectionList.add(new SettingSection("open", "导出诊断日志", LogExportActivity.class.getName(),
                "把最近的 HTTP 追踪（只含请求元数据）导出为文件并调起系统分享，不自动上传。"
                        + "排查加载失败、风控拦截或请求未发出时先打开「HTTP 请求追踪」复现一次，再从这里导出。",
                ""));
        //Logu 级别开关：原「允许Logu.v/d/i」是日志黑话，改名（2026-11-07 设置页重构）
        sectionList.add(new SettingSection("switch", "调试日志：详细级", "dev_logv", context.getString(R.string.setting_lab_logv),
                "false"));
        sectionList.add(new SettingSection("switch", "调试日志：调试级", "dev_logd", "", "false"));
        sectionList.add(new SettingSection("switch", "调试日志：信息级", "dev_logi", "", "false"));
        //把上面三个开关放出来的日志同时写进文件。
        //存在意义：logcat 在 Android 4.1+ 只能用电脑经 adb 取，第三方应用读不到别的应用的日志；
        //目标设备是手表/低配机，用户手上不一定有电脑。文件与番剧进度诊断同目录，取一次就够。
        //用 switch_warn：打开与关闭都要先确认（打开是"别乱开"，关闭是"会删掉本地日志"）
        sectionList.add(new SettingSection("switch_warn", "调试日志落文件", Logu.KEY_FILE_LOG,
                "日志同时写入 Download/ReBiliDiag/app-log.txt（该目录不可写时退到 "
                        + "Android/media/<包名>/app-log.txt）。超过 1MB 自动重建，只保留最近一段。"
                        + "开关切换会立即生效，无需重启应用。",
                "false",
                new String[]{
                        "这是开发者用来排查问题的调试开关，普通使用请保持关闭。\n\n"
                                + "打开后：应用的运行日志会被持续写入本地文件"
                                + "（Download/ReBiliDiag/app-log.txt），"
                                + "文件对文件管理器与其他应用可见。\n\n"
                                + "确定要打开吗？",
                        "关闭后会【立即删除】本地已写入的日志文件（app-log.txt），"
                                + "已抓到的日志无法恢复。\n\n"
                                +                         "如果还需要这份日志，请先把它复制或发送出去，再回来关闭。\n\n"
                                + "确定要关闭吗？"
                }));
        //弹幕渲染链路二选一：位置驱动（新，默认） vs 时钟驱动（旧）。
        //旧链路靠 seek 纠偏，而 seek 必然清屏，表现为"整屏弹幕消失、过一会儿又冒出来"
        //（尤其在长按加速/倍速之后，DFM 的 mSpeedOffset 无法回退）。保留开关便于一键回退对比。
        sectionList.add(new SettingSection("switch", "弹幕按播放位置驱动",
                "player_danmaku_feed_mode",
                "打开后：弹幕的「何时出现」由播放位置决定，卡顿、缓冲、倍速都不会让弹幕整屏消失。"
                        + "关闭后回退旧的时钟驱动链路（靠 seek 纠偏），仅用于对比排查。"
                        + "改完下一个视频生效。",
                "true"));
        //番剧进度诊断默认关闭：它会额外请求服务端并在设备上写诊断文件，
        //普通使用没必要承担这份开销与痕迹；排查番剧进度问题时才打开
        sectionList.add(new SettingSection("switch", "番剧进度诊断", "diag_readback",
                "打开后：播放番剧满 25 秒会回读一次服务端（观看记录/季级状态/本集进度）确认上报是否落库，"
                        + "并把番剧进度的读写细节写入诊断文件（Download/ReBiliDiag/ 或 Android/media/ 对应包名目录下）。"
                        + "排查\"续播位置不对/进度记不上\"这类问题时打开，把诊断文件发给维护者即可。", "false"));
        //主动崩溃：验证崩溃上报链路是否真的能收到数据。
        //不是普通开关——打开即触发一次真实崩溃，随后自动复位，避免重启后再次崩溃。
        //用 switch_warn 走确认弹窗：比日志开关危险等级更高的项不能没有二次确认（X-36）
        sectionList.add(new SettingSection("switch_warn", "主动触发崩溃", CrashReportUtil.KEY_DEBUG_CRASH,
                "打开后应用会立即崩溃一次，并弹出崩溃页面，用于验证崩溃上报是否生效。\n"
                        + "开关会在触发后自动复位，不会在重启后再次崩溃。\n"
                        + "需要先在 设置-偏好设置 里打开「崩溃上报」，否则这次崩溃不会被上报，只会弹崩溃页。",
                "false"));
        return sectionList;
    }
}