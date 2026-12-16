package com.RobinNotBad.BiliClient.activity.video.local;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;

import com.RobinNotBad.BiliClient.activity.player.PlayerActivity;
import com.RobinNotBad.BiliClient.activity.settings.SettingPlayerChooseActivity;
import com.RobinNotBad.BiliClient.api.PlayerApi;
import com.RobinNotBad.BiliClient.model.PlayerData;
import com.RobinNotBad.BiliClient.util.MsgUtil;

import java.io.File;

public final class LocalCachePlayback {
    private LocalCachePlayback() {}

    public static void open(Context context, PlayerData data) {
        String path = data.videoUrl;
        if (path == null || path.isEmpty() || !isAvailable(new File(path))) {
            MsgUtil.showMsg("缓存文件不可读或已被移动，请刷新缓存列表");
            return;
        }
        boolean audio = path.endsWith("audio.m4a");
        // Keep the chosen player when it can be opened. Missing/unconfigured receivers
        // and invalid URI deliveries fall back to our own local player without changing settings.
        try {
            Intent preferred = PlayerApi.jumpToPlayer(data);
            if (preferred.getComponent() != null) {
                String component = preferred.getComponent().getClassName();
                if (PlayerActivity.class.getName().equals(component)
                        || (!SettingPlayerChooseActivity.class.getName().equals(component)
                        && !(Intent.ACTION_VIEW.equals(preferred.getAction())
                        && preferred.getData() == null && !preferred.hasExtra("url")))) {
                    start(context, preferred, audio);
                    return;
                }
            }
        } catch (ActivityNotFoundException | SecurityException e) {
            // Disabled, missing, or inaccessible external player.
        }
        try {
            start(context, PlayerApi.jumpToPlayer(data, true), audio);
        } catch (ActivityNotFoundException | SecurityException e) {
            MsgUtil.showMsg("无法打开本地播放器");
        }
    }

    private static void start(Context context, Intent intent, boolean audio) {
        if (audio) intent.putExtra("audio_only", true);
        if (!(context instanceof Activity)) intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        context.startActivity(intent);
    }

    static boolean isAvailable(File file) {
        try {
            return file != null && file.isFile() && file.canRead() && file.length() > 0;
        } catch (SecurityException denied) {
            return false;
        }
    }
}
