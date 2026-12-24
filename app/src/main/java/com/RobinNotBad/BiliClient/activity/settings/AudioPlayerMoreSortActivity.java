package com.RobinNotBad.BiliClient.activity.settings;

import com.RobinNotBad.BiliClient.util.PlayerMoreOrder;

/** 听音频播放页（AudioPlayerActivity）「更多」菜单排序 */
public class AudioPlayerMoreSortActivity extends PlayerMoreSortActivity {
    @Override
    protected String target() {
        return PlayerMoreOrder.TARGET_AUDIO;
    }
}
