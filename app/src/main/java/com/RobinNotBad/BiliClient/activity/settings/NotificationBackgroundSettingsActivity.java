package com.RobinNotBad.BiliClient.activity.settings;

import android.content.Context;

import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.activity.base.RefreshListActivity;
import com.RobinNotBad.BiliClient.adapter.SettingsAdapter;
import com.RobinNotBad.BiliClient.model.SettingSection;
import com.RobinNotBad.BiliClient.service.DownloadFailureSummary;
import com.RobinNotBad.BiliClient.util.SharedPreferencesUtil;

import java.util.ArrayList;
import java.util.List;

import android.os.Bundle;

public class NotificationBackgroundSettingsActivity extends RefreshListActivity {

    /**条目清单抽成静态方法：设置搜索的索引从这里自动生成，新增条目自动可搜*/
    public static List<SettingSection> buildSections(Context context) {
        final List<SettingSection> sectionList = new ArrayList<>() {
            {
                add(new SettingSection("switch", "新动态数量检查", SharedPreferencesUtil.DYNAMIC_UPDATE_CHECK_ENABLE,
                        context.getString(R.string.desc_dynamic_update_check_enable), "true"));
                add(new SettingSection("switch", "消息数量检查", SharedPreferencesUtil.MESSAGE_UPDATE_CHECK_ENABLE,
                        context.getString(R.string.desc_message_update_check_enable), "true"));
                add(new SettingSection("switch", "主菜单私信免打扰", SharedPreferencesUtil.MENU_PRIVATE_DND,
                        "本机主菜单不显示私信未读数，并暂停私信自动检查及系统通知。互动消息提醒、私信列表和其他设备不受影响。", "false"));
                add(new SettingSection("switch", "记住退出页面", SharedPreferencesUtil.RESUME_PAGE_ENABLE,
                        context.getString(R.string.desc_resume_page), "false"));
                add(new SettingSection("switch", "公告弹窗提醒", SharedPreferencesUtil.HIWEAR_ANNOUNCEMENT_AUTO_CHECK,
                        "默认开启。回到推荐页或主菜单时匿名检查 HiWear 公告，成功后 6 小时内不重复检查。重要公告弹窗，点「稍后」仍未读。关闭后停止自动查询和弹窗，手动查看仍显示重要及次要公告的未读红点。", "true"));
                add(new SettingSection("switch", "下载失败合并提醒", DownloadFailureSummary.PREF_KEY,
                        "批量下载遇到多个链接错误时，只在队列结束后汇报一次；不影响进度和成功通知", "false"));
                add(new SettingSection("switch", "后台/熄屏继续播放", "player_background",
                        "退到后台或熄屏时继续播放，并挂出通知栏遥控", "false"));
                //1.4.5 #7：新消息低遮挡悬浮胶囊，点一下直达对应页面
                add(new SettingSection("switch", "新消息悬浮气泡", SharedPreferencesUtil.REFIX_MSG_BUBBLE,
                        "有新消息时在页面下方弹低遮挡胶囊，点一下直达对应页面", "true"));
                //新消息通知栏提醒（默认关）：只在未读比上次观察增长时发，需系统通知权限
                add(new SettingSection("switch", "系统通知提醒", SharedPreferencesUtil.REFIX_NOTIFY_ENABLE,
                        "检查未读数增长时在通知栏提醒（仅启动、前台及手动刷新，不在后台定时唤醒）；需要系统通知权限，默认关闭。关闭消息数量检查时仅消息页刷新时检查", "false"));
                //上游复核：全局气泡单独默认关，且只在前台轮询；消息页自带气泡不受影响
                add(new SettingSection("switch", "全局新消息气泡", SharedPreferencesUtil.GLOBAL_UNREAD_BUBBLE_ENABLE,
                        "关闭时仅消息页自身提示；开启后其它前台页面有未读增长也会提示，后台不轮询", "false"));
            }
        };
        return sectionList;
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setPageName("通知与后台");

        recyclerView.setHasFixedSize(true);

        List<SettingSection> sections = buildSections(this);
        SettingsAdapter adapter = new SettingsAdapter(this, sections);
        setAdapter(adapter);
        scrollToSettingTitle(sections);
        setRefreshing(false);
    }

}
