package com.RobinNotBad.BiliClient.activity.settings;

import android.content.Context;

import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.util.SharedPreferencesUtil;
import com.RobinNotBad.BiliClient.activity.base.RefreshListActivity;
import com.RobinNotBad.BiliClient.adapter.SettingsAdapter;
import com.RobinNotBad.BiliClient.model.SettingSection;
import com.RobinNotBad.BiliClient.activity.video.QuickCacheQuality;

import java.util.ArrayList;
import java.util.List;

import android.os.Bundle;

public class DownloadStorageSettingsActivity extends RefreshListActivity {

    /**条目清单抽成静态方法：设置搜索的索引从这里自动生成，新增条目自动可搜*/
    public static List<SettingSection> buildSections(Context context) {
        final List<SettingSection> sectionList = new ArrayList<>() {
            {
                add(new SettingSection("input_string", "视频缓存路径", "save_path_video",
                        context.getString(R.string.setting_lab_path_video), com.RobinNotBad.BiliClient.util.FileUtil.getVideoDownloadPath().toString()));
                add(new SettingSection("input_string", "图片下载路径", "save_path_pictures",
                        context.getString(R.string.setting_lab_path_pictures), com.RobinNotBad.BiliClient.util.FileUtil.getPicturePath().toString()));
                add(new SettingSection("open", "存储空间占用", StorageUsageActivity.class.getName(),
                        "只统计视频缓存、图片、应用缓存与安装包的占用，不删除任何文件", ""));
                add(new SettingSection("choose_dialog", "图片缓存上限", SharedPreferencesUtil.CACHE_IMAGE_LIMIT,
                        "默认 64MB；自动档按设备内存、可用空间取 16MB 或 32MB。完整重启后生效，"
                                + "已有缓存由图片 LRU 按需淘汰，不保证立刻释放空间。不影响已下载图片、音频缓存。",
                        String.valueOf(com.RobinNotBad.BiliClient.util.ImageCacheBudget.DEFAULT_INDEX),
                        com.RobinNotBad.BiliClient.util.ImageCacheBudget.labels()));
                add(new SettingSection("choose", "快速缓存清晰度", QuickCacheQuality.PREF_KEY,
                        "仅用于普通视频列表的长按菜单。清晰度列表未提供该档时仍手动选择",
                        "0", QuickCacheQuality.labels()));
                add(new SettingSection("choose_dialog", "音频缓存上限", SharedPreferencesUtil.CACHE_AUDIO_LIMIT,
                        "用于听歌快速加载，默认80MB；自动档按设备内存与可用空间选16/32MB。"
                                + "下次安全缓存维护时生效，不立即清理；正在播放、读取或预取的缓存可能暂时超出上限。",
                        String.valueOf(com.RobinNotBad.BiliClient.util.AudioCacheBudget.DEFAULT_INDEX),
                        com.RobinNotBad.BiliClient.util.AudioCacheBudget.labels()));
                add(new SettingSection("switch", "自动清理过期缓存", SharedPreferencesUtil.CACHE_AUTO_CLEAN,
                        "默认关闭。开启后每次启动在后台尝试回收超过 7 天的网络歌词缓存；"
                                + "不清理使用中的文件、离线歌词、弹幕、音频及任何 .tmp/.part 文件，也不动视频、图片、更新包、日志、账号、设置与下载内容", "false"));
                add(new SettingSection("switch", "普通 MP4 断点续传", SharedPreferencesUtil.DOWNLOAD_MP4_RESUME,
                        "普通单文件视频（含分 P）。中断后点击任务重试；不能核验文件时会重下。删除任务会清理暂存，默认开启。", "true"));
                add(new SettingSection("switch", "禁止视频在相册中显示", "save_ban_gallery",
                        context.getString(R.string.desc_ban_gallery), "true"));
                add(new SettingSection("switch", "兼容模式取流（下载失败时尝试）", "dev_download_old",
                        "走旧版取流链路；新版取流失败、下载一直没反应时再打开", "false"));
            }
        };
        return sectionList;
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setPageName("下载与存储");

        recyclerView.setHasFixedSize(true);

        List<SettingSection> sections = buildSections(this);
        SettingsAdapter adapter = new SettingsAdapter(this, sections);
        setAdapter(adapter);
        scrollToSettingTitle(sections);
        setRefreshing(false);
    }

}
