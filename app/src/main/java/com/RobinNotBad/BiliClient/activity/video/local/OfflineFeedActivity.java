package com.RobinNotBad.BiliClient.activity.video.local;

import android.os.Bundle;
import android.view.KeyEvent;

import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.activity.base.InstanceActivity;
import com.RobinNotBad.BiliClient.activity.video.shortvideo.ShortVideoFeedFragment;
import com.RobinNotBad.BiliClient.util.MsgUtil;
import com.RobinNotBad.BiliClient.util.VolumeGainPanel;
import com.RobinNotBad.BiliClient.util.VolumeKeyHelper;

/**
 * 缓存刷视频：把已缓存的本地视频做成竖屏一屏一条的信息流。
 *
 * <p>复用短视频信息流的单播放器 + TextureView + 上下滑容器，但数据只来自本地缓存目录，
 * 不请求推荐流也不取流；操作栏中的联网按钮在本地模式下隐藏。入口在缓存页列表头，
 * 沿用缓存页的存储权限与目录口径。
 */
public class OfflineFeedActivity extends InstanceActivity {
    private VolumeKeyHelper volumeKeyHelper;

    /** 播放状态与当前页都是运行时状态，冷启动恢复链不重建 */
    @Override
    public boolean isRestorablePage() {
        return false;
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_offline_feed);
        volumeKeyHelper = new VolumeKeyHelper(this, new VolumeKeyHelper.Host() {
            @Override public void showVolumePercent(int percent) { MsgUtil.showMsg("音量：" + percent + "%"); }

            @Override public void showVolumePanel() {
                VolumeGainPanel.show(OfflineFeedActivity.this, gain -> {
                    androidx.fragment.app.Fragment fragment = getSupportFragmentManager()
                            .findFragmentById(R.id.feed_container);
                    if (fragment instanceof ShortVideoFeedFragment) {
                        ((ShortVideoFeedFragment) fragment).applyVolumeGainFromPanel(gain);
                    }
                });
            }
        });
        if (savedInstanceState == null) {
            getSupportFragmentManager().beginTransaction()
                    .replace(R.id.feed_container, new ShortVideoFeedFragment())
                    .commit();
        }
    }

    @Override public boolean onKeyDown(int keyCode, KeyEvent event) {
        return (volumeKeyHelper != null && volumeKeyHelper.onKeyDown(keyCode, event))
                || super.onKeyDown(keyCode, event);
    }

    @Override public boolean onKeyUp(int keyCode, KeyEvent event) {
        return (volumeKeyHelper != null && volumeKeyHelper.onKeyUp(keyCode, event))
                || super.onKeyUp(keyCode, event);
    }

    @Override protected void onDestroy() {
        if (volumeKeyHelper != null) volumeKeyHelper.cancel();
        super.onDestroy();
    }

    /** 信息流左上角返回：回到进入前的缓存页 */
    public void exitFeed() {
        finish();
    }
}
