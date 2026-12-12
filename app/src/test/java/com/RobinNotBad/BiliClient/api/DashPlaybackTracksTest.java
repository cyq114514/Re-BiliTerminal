package com.RobinNotBad.BiliClient.api;

import com.RobinNotBad.BiliClient.model.DashAudioStream;
import com.RobinNotBad.BiliClient.model.DashData;
import com.RobinNotBad.BiliClient.model.DashVideoStream;
import com.RobinNotBad.BiliClient.model.PlayerData;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@Config(manifest = Config.NONE, sdk = 33, application = android.app.Application.class)
public class DashPlaybackTracksTest {
    @Test public void requiresExactAvcAndAacInsteadOfFirstOrPremiumTrack() {
        PlayerData data = new PlayerData();
        data.dashData = new DashData();
        data.qn = 80;
        DashVideoStream video = new DashVideoStream();
        video.id = 120;
        video.codecid = 7;
        video.baseUrl = "https://example.org/avc.m4s";
        data.dashData.videoStreams.add(video);
        DashAudioStream audio = new DashAudioStream();
        audio.id = 30280;
        audio.codecs = "mp4a.40.2";
        audio.baseUrl = "https://example.org/aac.m4s";
        data.dashData.audioStreams.add(audio);
        assertFalse(PlayerApi.selectPlaybackTracks(data));
        video.id = 80;
        video.codecid = 12;
        assertFalse(PlayerApi.selectPlaybackTracks(data));
        video.codecid = 7;
        audio.codecs = "flac";
        assertFalse(PlayerApi.selectPlaybackTracks(data));
        audio.codecs = "mp4a.40.2";
        assertTrue(PlayerApi.selectPlaybackTracks(data));
        assertEquals(video.baseUrl, data.videoUrl);
        assertEquals(audio.baseUrl, data.audioUrl);
        DashVideoStream premium = new DashVideoStream();
        premium.id = 112;
        premium.codecid = 7;
        premium.baseUrl = "https://example.org/high.m4s";
        data.dashData.videoStreams.add(premium);
        data.dashData.videoStreams.add(video);
        data.qn = 120;
        assertTrue(PlayerApi.selectPlaybackTracks(data));
        assertEquals(112, data.qn);
        assertEquals(premium.baseUrl, data.videoUrl);
        assertArrayEquals(new int[]{112, 80}, data.qnValueList);
        assertArrayEquals(new String[]{"1080P 高码率", "1080P"}, data.qnStrList);
        data.dashData.audioStreams.clear();
        assertFalse(PlayerApi.selectPlaybackTracks(data));
    }
}
