package com.RobinNotBad.BiliClient.service;

import androidx.test.platform.app.InstrumentationRegistry;

import com.RobinNotBad.BiliClient.BuildConfig;

import org.junit.Test;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import tv.danmaku.ijk.media.player.IjkMediaPlayer;
import tv.danmaku.ijk.media.player.misc.ITrackInfo;

import static org.junit.Assert.assertTrue;
import static org.junit.Assume.assumeTrue;

/** Opt-in device test against two synthetic, seekable fMP4 tracks. See docs/modules/player.md. */
public class DashPlaybackTest {
    @Test public void openSingleFileFallback() throws Exception {
        String base = InstrumentationRegistry.getArguments().getString("dashFixture");
        assumeTrue(BuildConfig.IJK_DASH && base != null);
        CountDownLatch prepared = new CountDownLatch(1);
        try (DashPlaybackProxy proxy = new DashPlaybackProxy(base + "v.mp4", null, 15000)) {
            IjkMediaPlayer player = new IjkMediaPlayer();
            try {
                player.setOnPreparedListener(mp -> prepared.countDown());
                player.setDataSource(proxy.url());
                player.prepareAsync();
                assertTrue("single file prepare", prepared.await(15, TimeUnit.SECONDS));
                assertTrue(player.getVideoWidth() > 0);
            } finally {
                player.release();
            }
        }
    }

    @Test public void retryFailedVideoAndAudioIndependently() throws Exception {
        String base = InstrumentationRegistry.getArguments().getString("dashFixture");
        assumeTrue(BuildConfig.IJK_DASH && base != null);
        CountDownLatch prepared = new CountDownLatch(1);
        try (DashPlaybackProxy proxy = new DashPlaybackProxy(base + "missing-video", base + "missing-audio",
                15000, java.util.Collections.singletonList(base + "v.mp4"),
                java.util.Collections.singletonList(base + "a.mp4"))) {
            IjkMediaPlayer player = new IjkMediaPlayer();
            try {
                player.setOnPreparedListener(mp -> prepared.countDown());
                player.setDataSource(proxy.url());
                player.prepareAsync();
                assertTrue("prepare using backup tracks", prepared.await(15, TimeUnit.SECONDS));
                assertTrue("both backup tracks", player.getTrackInfo().length >= 2);
            } finally {
                player.release();
            }
        }
    }

    @Test public void openBothTracksAndSeek() throws Exception {
        String base = InstrumentationRegistry.getArguments().getString("dashFixture");
        assumeTrue(BuildConfig.IJK_DASH && base != null);
        CountDownLatch prepared = new CountDownLatch(1);
        CountDownLatch sought = new CountDownLatch(1);
        try (DashPlaybackProxy proxy = new DashPlaybackProxy(base + "v.mp4", base + "a.mp4", 15000)) {
            IjkMediaPlayer player = new IjkMediaPlayer();
            try {
                player.setOnPreparedListener(mp -> prepared.countDown());
                player.setOnSeekCompleteListener(mp -> sought.countDown());
                player.setDataSource(proxy.url());
                player.prepareAsync();
                assertTrue("prepare", prepared.await(15, TimeUnit.SECONDS));
                boolean video = false, audio = false;
                for (ITrackInfo track : player.getTrackInfo()) {
                    video |= track.getTrackType() == ITrackInfo.MEDIA_TRACK_TYPE_VIDEO;
                    audio |= track.getTrackType() == ITrackInfo.MEDIA_TRACK_TYPE_AUDIO;
                }
                assertTrue("both tracks", video && audio);
                player.start();
                Thread.sleep(1500);
                assertTrue("clock running", player.getCurrentPosition() > 0);
                player.seekTo(9000);
                assertTrue("seek callback", sought.await(8, TimeUnit.SECONDS));
                Thread.sleep(1200);
                assertTrue("seek position", player.getCurrentPosition() >= 8500);
            } finally {
                player.release();
            }
        }
    }
}
