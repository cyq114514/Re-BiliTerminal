package com.RobinNotBad.BiliClient.activity.settings;

import com.RobinNotBad.BiliClient.util.PlayerMoreOrder;

public class AudioPlayerMoreSortActivity extends PlayerMoreSortActivity {
    @Override protected PlayerMoreOrder.Target target() { return PlayerMoreOrder.Target.AUDIO; }
}
