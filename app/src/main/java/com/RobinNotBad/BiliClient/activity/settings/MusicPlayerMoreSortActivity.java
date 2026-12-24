package com.RobinNotBad.BiliClient.activity.settings;

import com.RobinNotBad.BiliClient.util.PlayerMoreOrder;

/** 音乐播放页（MusicPlayerActivity）「更多」菜单排序 */
public class MusicPlayerMoreSortActivity extends PlayerMoreSortActivity {
    @Override
    protected String target() {
        return PlayerMoreOrder.TARGET_MUSIC;
    }
}
