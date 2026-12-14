package com.RobinNotBad.BiliClient.service;

import android.os.SystemClock;

import androidx.test.platform.app.InstrumentationRegistry;

import com.RobinNotBad.BiliClient.util.IjkBackend;

import org.junit.Test;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import tv.danmaku.ijk.media.player.IjkMediaPlayer;
import tv.danmaku.ijk.media.player.IMediaPlayer;
import tv.danmaku.ijk.media.player.misc.ITrackInfo;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;
import static org.junit.Assume.assumeTrue;

/** Opt-in device test against two synthetic, seekable fMP4 tracks. See docs/modules/player.md. */
public class DashPlaybackTest {
    @Test public void openSingleFileFallback() throws Exception {
        String base = InstrumentationRegistry.getArguments().getString("dashFixture");
        assumeTrue(IjkBackend.supportsDash() && base != null);
        CountDownLatch prepared = new CountDownLatch(1);
        try (DashPlaybackProxy proxy = new DashPlaybackProxy(base + "v.mp4", null, 15000)) {
            IjkMediaPlayer player = IjkBackend.createPlayer();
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
        assumeTrue(IjkBackend.supportsDash() && base != null);
        CountDownLatch prepared = new CountDownLatch(1);
        try (DashPlaybackProxy proxy = new DashPlaybackProxy(base + "missing-video", base + "missing-audio",
                15000, java.util.Collections.singletonList(base + "v.mp4"),
                java.util.Collections.singletonList(base + "a.mp4"))) {
            IjkMediaPlayer player = IjkBackend.createPlayer();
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

    @Test public void decodeVp9WebmInSoftware() throws Exception {
        String fixture = InstrumentationRegistry.getArguments().getString("vp9Fixture");
        assumeTrue(IjkBackend.supportsDash() && fixture != null);
        CountDownLatch prepared = new CountDownLatch(1);
        IjkMediaPlayer player = IjkBackend.createPlayer();
        try {
            player.setOption(IjkMediaPlayer.OPT_CATEGORY_PLAYER, "mediacodec", 0);
            player.setOption(IjkMediaPlayer.OPT_CATEGORY_PLAYER, "mediacodec-all-videos", 0);
            player.setOnPreparedListener(mp -> prepared.countDown());
            player.setDataSource(fixture);
            player.prepareAsync();
            assertTrue("VP9 WebM prepare", prepared.await(15, TimeUnit.SECONDS));
            assertEquals(IjkMediaPlayer.FFP_PROPV_DECODER_AVCODEC, player.getVideoDecoder());
            String videoDecoder = player.getMediaInfo().mVideoDecoderImpl;
            String audioDecoder = player.getMediaInfo().mAudioDecoderImpl;
            assertEquals("VP9 video decoder; vp9Fixture must contain a VP9 video track",
                    "vp9", videoDecoder == null ? null : videoDecoder.trim());
            assertEquals("Opus audio decoder; vp9Fixture must contain an Opus audio track",
                    "opus", audioDecoder == null ? null : audioDecoder.trim());
            player.start();
            long deadline = SystemClock.elapsedRealtime() + 5000;
            while (player.getVideoDecodeFramesPerSecond() <= 0 && SystemClock.elapsedRealtime() < deadline) {
                Thread.sleep(100);
            }
            assertTrue("VP9 video frames were actually decoded", player.getVideoDecodeFramesPerSecond() > 0);
        } finally {
            player.release();
        }
    }

    @Test public void openBothTracksAndSeek() throws Exception {
        String base = InstrumentationRegistry.getArguments().getString("dashFixture");
        assumeTrue(IjkBackend.supportsDash() && base != null);
        CountDownLatch prepared = new CountDownLatch(1);
        CountDownLatch sought = new CountDownLatch(1);
        CountDownLatch decodedSeek = new CountDownLatch(1);
        AtomicInteger decodedPts = new AtomicInteger(-1);
        try (DashPlaybackProxy proxy = new DashPlaybackProxy(base + "v.mp4", base + "a.mp4", 15000)) {
            IjkMediaPlayer player = IjkBackend.createPlayer();
            try {
                IjkBackend.configureVideoSeek(player);
                player.setOnInfoListener((mp, what, extra) -> {
                    if (what == IMediaPlayer.MEDIA_INFO_MEDIA_ACCURATE_SEEK_COMPLETE) {
                        decodedPts.set(extra);
                        decodedSeek.countDown();
                    }
                    return false;
                });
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
                // Choose a target between one-second fixture keyframes.
                player.seekTo(9350);
                assertTrue("demux seek callback", sought.await(8, TimeUnit.SECONDS));
                assertTrue("decoded seek callback", decodedSeek.await(8, TimeUnit.SECONDS));
                assertTrue("decoded timestamp at target: " + decodedPts.get(),
                        decodedPts.get() >= 9250 && decodedPts.get() <= 9650);
                long deadline = SystemClock.elapsedRealtime() + 5000;
                while (player.getCurrentPosition() < 9700 && SystemClock.elapsedRealtime() < deadline) {
                    Thread.sleep(50);
                }
                assertTrue("seek position keeps advancing", player.getCurrentPosition() >= 9700);
            } finally {
                player.release();
            }
        }
    }
}
