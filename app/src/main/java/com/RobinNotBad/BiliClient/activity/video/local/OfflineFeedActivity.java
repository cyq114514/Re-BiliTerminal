package com.RobinNotBad.BiliClient.activity.video.local;

import android.os.Bundle;

import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.activity.base.InstanceActivity;
import com.RobinNotBad.BiliClient.activity.video.shortvideo.ShortVideoFeedFragment;

/**
 * 缓存刷视频：把已缓存的本地视频做成竖屏一屏一条的信息流。
 *
 * <p>复用短视频信息流的单播放器 + TextureView + 上下滑容器，但数据只来自本地缓存目录，
 * 不请求推荐流也不取流；操作栏中的联网按钮在本地模式下隐藏。入口在缓存页列表头，
 * 沿用缓存页的存储权限与目录口径。
 */
public class OfflineFeedActivity extends InstanceActivity {

    /** 播放状态与当前页都是运行时状态，冷启动恢复链不重建 */
    @Override
    public boolean isRestorablePage() {
        return false;
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_offline_feed);
        if (savedInstanceState == null) {
            getSupportFragmentManager().beginTransaction()
                    .replace(R.id.feed_container, new ShortVideoFeedFragment())
                    .commit();
        }
    }

    /** 信息流左上角返回：回到进入前的缓存页 */
    public void exitFeed() {
        finish();
    }
}
