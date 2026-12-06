package com.RobinNotBad.BiliClient.activity.settings;

import android.annotation.SuppressLint;
import android.content.Context;
import android.os.Bundle;
import android.util.Log;

import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.activity.base.RefreshListActivity;
import com.RobinNotBad.BiliClient.adapter.SettingsAdapter;
import com.RobinNotBad.BiliClient.api.RecommendApi;
import com.RobinNotBad.BiliClient.model.SettingSection;
import com.RobinNotBad.BiliClient.util.AppBuvid;
import com.RobinNotBad.BiliClient.util.SharedPreferencesUtil;

import java.util.ArrayList;
import java.util.List;

public class SettingPrefActivity extends RefreshListActivity {

    @SuppressLint({"MissingInflatedId", "SetTextI18n", "InflateParams"})
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setPageName("偏好设置");
        Log.e("debug", "进入偏好设置");

final List<SettingSection> sectionList = new ArrayList<>(buildSections(this));

        recyclerView.setHasFixedSize(true);

        SettingsAdapter adapter = new SettingsAdapter(this, sectionList);
        setAdapter(adapter);
        scrollToSettingTitle(sectionList);

        setRefreshing(false);

    }

    /**
     * 条目清单抽成静态方法（2026-11-07 设置页重构）：设置搜索的索引自动从这里生成，
     * 新增条目自动可搜。2026-11-07 重构迁出（key 全部不变）：
     * 推荐与搜索 10 条 → RecommendSearchSettingsActivity；
     * 隐私模式 + 隐私与伪装 → PrivacySecuritySettingsActivity；
     * 禁止视频进相册 → DownloadStorageSettingsActivity；
     * 新动态/消息数量检查 + 记住退出页面 → NotificationBackgroundSettingsActivity；
     * 表冠适配 3 条 → SettingLaboratoryActivity。
     */
    public static List<SettingSection> buildSections(Context context) {
        final List<SettingSection> sectionList = new ArrayList<>();
        {
            sectionList.add(new SettingSection("title", "功能", "", "", ""));
            //崩溃上报：与首启授权写同一个键，切换后由 CrashReportUtil 的偏好监听立即生效
            //默认值必须与 CrashReportUtil.isEnabled()（默认 true）一致，
            //否则设置页显示"关"、实际在传，用户会据此误判上报链路不通
            sectionList.add(new SettingSection("switch", "崩溃上报", SharedPreferencesUtil.CRASH_REPORT_ENABLE,
                    context.getString(R.string.desc_crash_report), "true"));
            sectionList.add(new SettingSection("switch", "活跃设备统计", SharedPreferencesUtil.USAGE_STATS_ENABLE,
                    "每天最多上报一次匿名安装标识、应用版本与机型，用于统计日活/月活设备数；不含账号信息",
                    "true"));
            sectionList.add(new SettingSection("switch", "长按复制", "copy_enable", context.getString(R.string.desc_copy_enable), "true"));
            sectionList.add(new SettingSection("switch", "显示主页刷新按钮", SharedPreferencesUtil.TOPBAR_REFRESH_ENABLE,
                    "关闭后主页顶栏不再显示刷新按钮；长按顶栏右上角的时间仍可刷新", "true"));
            //长按标题栏呼出菜单（非圆屏）：隐藏视频详情页的回首页小房子，改为长按标题栏弹菜单；
            //圆屏下小房子本就收进底部「⋮」，不受影响。
            sectionList.add(new SettingSection("switch", "长按标题栏呼出菜单", SharedPreferencesUtil.HOME_LONG_PRESS_MENU,
                    "开启后：非圆屏视频详情页隐藏回首页小房子，改为长按标题栏弹出「回到首页」菜单；圆屏不受影响", "false"));
            sectionList.add(new SettingSection("switch", "显示视频摘要/笔记入口", SharedPreferencesUtil.VIDEO_SUMMARY_NOTE_ENABLE,
                    "关闭后视频详情页不再显示「视频摘要」和「笔记」两个按钮", "true"));
            sectionList.add(new SettingSection("switch", "创作中心", "creative_enable", context.getString(R.string.desc_creative_enable),
                    "true"));
            sectionList.add(new SettingSection("switch", "识别链接", "link_enable", context.getString(R.string.desc_link_enable), "true"));
            sectionList.add(new SettingSection("switch", "最近更新的UP主", SharedPreferencesUtil.RECENT_UP_DISPLAY_ENABLE,
                    context.getString(R.string.desc_recent_up_display_enable), "true"));
            sectionList.add(new SettingSection("switch", "私信自动已读", SharedPreferencesUtil.PRIVATE_MSG_AUTO_READ_ENABLE,
                    context.getString(R.string.desc_private_msg_auto_read_enable), "true"));
            sectionList.add(new SettingSection("switch", "私信拦截提示", SharedPreferencesUtil.PRIVATE_MSG_WARN_ENABLE,
                    "进入私信页时提示「私信有可能被拦截」。关掉后不再弹出（弹窗里点「不再提醒」也会关闭这一项）", "true"));
            //私信输入布局：默认新版（表情/图片/换行同一行，无收起按钮，点➕即可收起）；
            //开启后恢复旧版 2×2（含收起按钮）。仅影响私信输入区，不改全局。
            sectionList.add(new SettingSection("switch", "旧版私信输入布局", SharedPreferencesUtil.PRIVATE_MSG_LEGACY_LAYOUT,
                    "开启后私信输入区恢复旧版 2×2 布局（图片/表情一行、换行/收起一行）；默认新版把图片/表情/换行放在同一行并去掉冗余的收起按钮（点➕仍可收起）", "false"));
            //启动首页（用户反馈 2026-11-07）：选项与菜单入口同源，序号 0 = 跟随菜单排序
            //末尾追加「主菜单」（1.4.6 需求）：直接停在菜单九宫格本身，而不是某个具体页面。
            //**必须追加在最后**——选项按下标存取，插在中间会让所有老用户已保存的序号整体错位。
            java.util.ArrayList<String> launchLabels = new java.util.ArrayList<>();
            launchLabels.add("跟随菜单排序");
            for (java.util.Map.Entry<String, android.util.Pair<String, Class<? extends com.RobinNotBad.BiliClient.activity.base.InstanceActivity>>> e
                    : com.RobinNotBad.BiliClient.activity.MenuActivity.btnNames.entrySet()) {
                launchLabels.add(e.getValue().first);
            }
            launchLabels.add("主菜单");
            sectionList.add(new SettingSection("choose", "启动首页", SharedPreferencesUtil.LAUNCH_PAGE,
                    "开屏后直接进入的页面；「跟随菜单排序」保持原行为（进菜单里排第一的入口），"
                            + "选「主菜单」则停在菜单九宫格。选定后即使没网也会进这个页面",
                    "0", launchLabels.toArray(new String[0])));
            sectionList.add(new SettingSection("switch", "我的关注列表分组", SharedPreferencesUtil.FOLLOW_GROUP_MODE,
                    context.getString(R.string.desc_follow_group_mode), "false"));
            sectionList.add(new SettingSection("switch", "深夜使用提醒", SharedPreferencesUtil.NIGHT_REMINDER_ENABLE,
                    context.getString(R.string.desc_night_reminder), "true"));
            sectionList.add(new SettingSection("switch", "禁用返回键", "back_disable", context.getString(R.string.desc_back_disable),
                    "false"));
            //低电量提醒（用户反馈 2026-11-07）：开关 + 阈值档位，值走通知而非弹窗，锁屏也看得到
            sectionList.add(new SettingSection("switch", "低电量提醒", "battery_low_alert_enable",
                    "电量低于阈值时发一条通知提醒充电；插上电或回到阈值以上后才会再次提醒", "true"));
            sectionList.add(new SettingSection("choose", "低电量阈值", "battery_low_threshold",
                    "电量掉到这个值以下才提醒", "3", new String[]{"5%", "10%", "15%", "20%", "30%"}));
            sectionList.add(new SettingSection("switch", "启动时检查更新", SharedPreferencesUtil.UPDATE_CHECK_ON_START,
                    "启动或回到前台时从 GitHub（直连失败会依次尝试内置镜像）检查新版本，最短间隔 6 小时；"
                            + "网络失败会自动重试，发现更新时弹窗提示。默认开启，不想联网可以关掉",
                    "true"));

            sectionList.add(new SettingSection("title", "视觉与动画", "", "", ""));
            sectionList.add(new SettingSection("switch", "请求JPG格式图片", "image_request_jpg",
                    context.getString(R.string.desc_img_request_jpg), "false"));
            sectionList.add(new SettingSection("switch", "加载渐入渐出动画", SharedPreferencesUtil.LOAD_TRANSITION,
                    context.getString(R.string.desc_load_transition), "true"));
            sectionList.add(new SettingSection("switch", "关闭界面过渡动画", SharedPreferencesUtil.DISABLE_ANIMATION,
                    "关闭页面转场与渐入渐出动画，切换更干脆；默认不启用（动画照常）", "false"));
            sectionList.add(new SettingSection("switch", "翻动时不加载图片", "image_no_load_onscroll",
                    context.getString(R.string.desc_img_no_load_onscroll), "false"));
            sectionList.add(new SettingSection("switch", "页面异步加载（提升打开速度）", SharedPreferencesUtil.ASYNC_INFLATE_ENABLE,
                    context.getString(R.string.desc_async_inflate_enable), "true"));
            sectionList.add(new SettingSection("switch", "提示样式（气泡/横条）", SharedPreferencesUtil.SNACKBAR_ENABLE,
                    "打开此选项，会启用新提示信息显示方式", "true"));
            //开屏文字从 1.0.2 起就有（SplashActivity 一直读 ui_splashtext），2026-11-07 设置页
            //重构时条目丢失；现在放回「视觉与动画」，与两个开屏开关相邻，输入即落库、下次冷启动生效
            sectionList.add(new SettingSection("input_string", "开屏文字", SharedPreferencesUtil.SPLASH_TEXT,
                    context.getString(R.string.setting_lab_splashtext), SharedPreferencesUtil.SPLASH_TEXT_DEFAULT));
            sectionList.add(new SettingSection("switch", "新版开屏动画", SharedPreferencesUtil.SPLASH_NEW_UI,
                    "新版开屏为「图标+粉色短线+氛围光晕」，觉得图标不协调可关闭，回到纯黑+文字的旧开屏；"
                            + "仅在打开「启动时等待请求完成」时完整播放", "true"));
            sectionList.add(new SettingSection("switch", "启动时等待请求完成", "splash_wait_requests",
                    "打开后启动会先等 Cookie 续期/刷新与终端接口返回、并等开屏打字动画播完再进首页，"
                            + "开屏动画能完整看到；弱网最多多等 6 秒。默认关闭（直接沿用系统首帧图标，开屏立刻进入）", "false"));

            //1.4.5 新增功能项（日志要求放「偏好设置」）
            sectionList.add(new SettingSection("title", "1.4.5 新增", "", "", ""));
            //15 联动按键：自定义按键映射需弹窗交互，点此打开专门的子页面
            sectionList.add(new SettingSection("open", "联动按键", KeyBindingSettingsActivity.class.getName(),
                    "识别实体按键并绑定返回、主菜单、搜索、刷新等动作，并拦截按键原本的作用（仅软件前台生效）", ""));
            //16 图片页禁用右滑退出
            sectionList.add(new SettingSection("switch", "图片页禁用右滑退出", SharedPreferencesUtil.REFIX_IMAGE_DISABLE_SWIPE,
                    "看图时右滑退出（默认允许，保持旧行为）；开启后只能用返回键或左上角返回", "false"));
            //18 断网恢复提示
            sectionList.add(new SettingSection("switch", "断网恢复提示", SharedPreferencesUtil.REFIX_NETWORK_RESTORE_TOAST,
                    "网络断开后重连时弹提示，并自动刷新当前列表页", "true"));
            //23 评论时间戳可跳转
            sectionList.add(new SettingSection("switch", "评论时间戳可跳转", SharedPreferencesUtil.REFIX_REPLY_TIMESTAMP_LINK,
                    "评论里的 12:34 这类时间戳高亮显示，点一下进入视频并跳到对应位置", "true"));
            //刷新逻辑：默认开=每次从菜单切页都重新加载；动态、消息页不受影响
            sectionList.add(new SettingSection("switch", "进入页面自动刷新", SharedPreferencesUtil.AUTO_REFRESH_ON_ENTER,
                    "开启时（默认）每次从菜单切页都重新加载列表；关闭则从菜单切回浏览页会保留原来的列表和滚动位置，"
                            + "只有下拉或点刷新按钮才重新加载；动态页、消息页始终自动刷新", "true"));
        }
        return sectionList;
    }
}