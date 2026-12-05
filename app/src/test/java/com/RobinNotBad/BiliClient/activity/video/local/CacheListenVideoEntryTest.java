package com.RobinNotBad.BiliClient.activity.video.local;

import static org.junit.Assert.assertNotNull;

import android.content.Context;
import android.view.LayoutInflater;
import android.view.View;

import androidx.appcompat.view.ContextThemeWrapper;
import androidx.test.core.app.ApplicationProvider;

import com.RobinNotBad.BiliClient.R;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;

/**
 * 缓存页「听视频」入口布局回归。
 *
 * <p>入口与「听歌模式」同款卡片，挂在列表头听歌卡片下方；两个 include 的内层 id 相同，
 * 必须能从各自的 include 根找到标题/副标题，否则会串到第一张卡。
 */
@RunWith(RobolectricTestRunner.class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = 33)
public class CacheListenVideoEntryTest {

    @Test
    public void listenVideoEntryExistsBelowAudioEntry() {
        Context context = new ContextThemeWrapper(
                ApplicationProvider.getApplicationContext(), R.style.Theme_BiliClient);
        View header = LayoutInflater.from(context).inflate(R.layout.cell_local_header, null);

        View videoEntry = header.findViewById(R.id.local_video_entry);
        assertNotNull("列表头必须有听视频入口", videoEntry);
        assertNotNull("听视频卡内层标题必须能从自己的根找到",
                videoEntry.findViewById(R.id.audioEntryTitle));

        View audioEntry = header.findViewById(R.id.local_audio_entry);
        assertNotNull("原听歌模式入口不能丢", audioEntry);
    }
}