package com.RobinNotBad.BiliClient.api;

import com.RobinNotBad.BiliClient.model.DashAudioStream;
import com.RobinNotBad.BiliClient.model.DashData;
import com.RobinNotBad.BiliClient.model.DashVideoStream;
import com.RobinNotBad.BiliClient.model.PlayerData;
import com.RobinNotBad.BiliClient.util.GsonUtil;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.Arrays;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@Config(manifest = Config.NONE, sdk = 33, application = android.app.Application.class)
public class DashPlaybackTracksTest {
    private static PlayerData prefetched() {
        PlayerData data = new PlayerData();
        data.aid = 1;
        data.cid = 2;
        data.requestedQn = 80;
        data.qn = data.actualQn = 64;
        data.timeStamp = 123;
        data.forceProgressMs = 4567;
        return data;
    }

    private static DashData tracks(int... ids) {
        DashData dash = new DashData();
        DashAudioStream audio = new DashAudioStream();
        audio.id = 30280;
        audio.codecs = "mp4a.40.2";
        audio.baseUrl = "https://example.org/audio.m4s";
        dash.audioStreams.add(audio);
        for (int id : ids) {
            DashVideoStream video = new DashVideoStream();
            video.id = id;
            video.codecid = 7;
            video.baseUrl = "https://example.org/" + id + ".m4s";
            dash.videoStreams.add(video);
        }
        return dash;
    }

    @Test public void mixedAliasesPreserveOnlyEligibleUrlsOfTheSelectedRepresentation() throws Exception {
        String primary = "https://upos-sz-mirror-a.bilivideo.com/media/avc.m4s?sig=a%2Bb";
        String backup = "https://upos-hz-mirror-b.bilivideo.com/media/avc.m4s?sig=c%2Fd";
        String hevc = "https://upos-sz-mirror-hevc.bilivideo.com/media/hevc.m4s";
        String audio = "https://upos-sz-mirror-a.bilivideo.com/media/audio.m4s";
        String audioBackup = "https://upos-hz-mirror-b.bilivideo.com/media/audio.m4s";
        String file = "file:///not-a-cdn";
        String plain = "http://untrusted.example.org/not-a-cdn";
        JSONObject avc = new JSONObject().put("id", 80).put("codecid", 7).put("baseUrl", primary)
                .put("backupUrl", new JSONArray().put(123).put(file))
                .put("backup_url", new JSONArray().put(backup).put(plain));
        JSONObject alternateCodec = new JSONObject().put("id", 80).put("codecid", 12)
                .put("base_url", hevc);
        JSONObject aac = new JSONObject().put("id", 30280).put("codecs", "mp4a.40.2")
                .put("baseUrl", audio).put("backupUrl", new JSONArray())
                .put("backup_url", new JSONArray().put(audioBackup));
        JSONObject payload = new JSONObject().put("video", new JSONArray().put(alternateCodec).put(avc))
                .put("audio", new JSONArray().put(aac));
        PlayerData data = new PlayerData();
        data.qn = 80;
        data.dashData = GsonUtil.fromJson(payload.toString(), DashData.class);
        // The parser leaves eligibility to PlayerApi, including malformed and plain third-party URLs.
        assertEquals(Arrays.asList("123", file, backup, plain), data.dashData.videoStreams.get(1).backupUrl);
        assertTrue(PlayerApi.selectPlaybackTracks(data));
        assertEquals(80, data.actualQn);
        assertEquals(Arrays.asList(primary, backup), data.videoUrls);
        assertEquals(Arrays.asList(audio, audioBackup), data.audioUrls);
    }

    @Test public void mp4HistoryDoesNotCapFirstDashRequestOrSelection() {
        PlayerData first = prefetched();
        assertTrue(PlayerApi.prepareVideoDash(first, true));
        assertEquals(80, first.qn);
        assertEquals(0, first.actualQn);
        assertEquals(0, first.timeStamp);
        assertEquals(4567, first.forceProgressMs);
        first.dashData = tracks(64, 80);
        assertTrue(PlayerApi.selectPlaybackTracks(first));
        assertEquals(80, first.actualQn);
        assertEquals("https://example.org/80.m4s", first.videoUrl);
    }

    @Test public void onlyReturnedTracksCountEvenIfMenuAdvertises1080() {
        PlayerData first = prefetched();
        first.qnValueList = new int[]{80, 64};
        assertTrue(PlayerApi.prepareVideoDash(first, true));
        first.dashData = tracks(64);
        assertTrue(PlayerApi.selectPlaybackTracks(first));
        assertEquals(80, first.requestedQn);
        assertEquals(64, first.actualQn);
        assertArrayEquals(new int[]{64}, first.qnValueList);
    }

    @Test public void freshManualRequestAndLegacySingleFileKeepTheirTargets() {
        PlayerData manual = prefetched();
        manual.actualQn = 0;
        manual.requestedQn = manual.qn = 64;
        assertTrue(PlayerApi.prepareVideoDash(manual, true));
        manual.dashData = tracks(80, 64);
        assertTrue(PlayerApi.selectPlaybackTracks(manual));
        assertEquals(64, manual.actualQn);

        PlayerData legacy = prefetched();
        assertFalse(PlayerApi.prepareVideoDash(legacy, false));
        assertEquals(123, legacy.timeStamp);
        assertEquals(64, legacy.qn);
        assertEquals(64, legacy.actualQn);
        assertEquals(80, legacy.requestedQn);
    }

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

    @Test public void automaticDowngradeKeepsPreferenceButExactNeverReturnsLowerTrack() throws Exception {
        PlayerData auto = prefetched();
        auto.qn = auto.requestedQn = 112;
        auto.dashData = tracks(80);
        assertTrue(PlayerApi.selectOnlineDashTracks(auto, 0));
        assertEquals(112, auto.requestedQn);
        assertEquals(80, auto.actualQn);

        PlayerData exact = prefetched();
        exact.qn = exact.requestedQn = 112;
        exact.dashData = tracks(80);
        PlayerApi.PlaybackQualityUnavailable failure = assertThrows(PlayerApi.PlaybackQualityUnavailable.class,
                () -> PlayerApi.selectOnlineDashTracks(exact, 112));
        assertTrue(failure.getMessage().contains("未获取到"));
        assertEquals(0, exact.actualQn);
        assertTrue(exact.videoUrl.isEmpty());
        assertEquals(112, exact.requestedQn);
    }

    @Test public void exactSelectsMatchingTrackWithoutPreferringHigherTrack() throws Exception {
        PlayerData exact = prefetched();
        exact.qn = exact.requestedQn = 80;
        exact.dashData = tracks(64, 80, 112);
        assertTrue(PlayerApi.selectOnlineDashTracks(exact, 80));
        assertEquals(80, exact.actualQn);
        assertEquals("https://example.org/80.m4s", exact.videoUrl);
    }

    @Test public void distinguishesMissingTrackFromRejectedDecoderWithoutWeakeningCheck() {
        PlayerData exact = prefetched();
        exact.qn = exact.requestedQn = 116;
        exact.dashData = tracks(80, 116); // 116 track invalid dimensions; guarded even in exact mode.
        PlayerApi.PlaybackQualityUnavailable failure = assertThrows(PlayerApi.PlaybackQualityUnavailable.class,
                () -> PlayerApi.selectOnlineDashTracks(exact, 116));
        assertTrue(failure.getMessage().contains("设备未通过兼容性检查"));
        assertEquals(0, exact.actualQn);
    }

    @Test public void manualConfirmationCanTryTheExactRejectedDASHTrack() throws Exception {
        PlayerData data = prefetched();
        data.qn = data.requestedQn = 116;
        data.dashData = tracks(80, 116, 120);
        PlayerApi.PlaybackQualityUnavailable rejection = assertThrows(PlayerApi.PlaybackQualityUnavailable.class,
                () -> PlayerApi.selectOnlineDashTracks(data, 116));
        assertTrue(rejection.isDecoderCheckFailed());
        assertEquals(0, data.actualQn);

        data.dashData = tracks(80, 116, 120);
        assertTrue(PlayerApi.selectOnlineDashTracks(data, 116, true));
        assertEquals(116, data.actualQn);
        assertEquals("https://example.org/116.m4s", data.videoUrl);
        assertArrayEquals(new int[]{116, 80}, data.qnValueList);
    }

    @Test public void confirmationDoesNotTrustUnsupportedCodecAbsentAudioOrUnsafeVideo() {
        for (int invalidChoice = 0; invalidChoice < 4; invalidChoice++) {
            PlayerData data = prefetched();
            data.qn = data.requestedQn = 116;
            data.dashData = tracks(80, 116);
            DashVideoStream high = data.dashData.videoStreams.get(1);
            if (invalidChoice == 0) high.codecid = 13; // AV1 is not supported by this path.
            if (invalidChoice == 1) data.dashData.audioStreams.clear();
            if (invalidChoice == 2) high.baseUrl = "http://example.org/malformed.m4s";
            if (invalidChoice == 3) data.dashData.videoStreams.remove(high);
            PlayerApi.PlaybackQualityUnavailable failure = assertThrows(PlayerApi.PlaybackQualityUnavailable.class,
                    () -> PlayerApi.selectOnlineDashTracks(data, 116, true));
            assertFalse(failure.isDecoderCheckFailed());
            assertEquals(0, data.actualQn);
            assertTrue(data.videoUrls.isEmpty());
        }
    }

    @Test public void confirmationStillPrefersAnyCheckedTrackOfTheSameQuality() throws Exception {
        PlayerData data = prefetched();
        data.qn = data.requestedQn = 80;
        data.dashData = tracks(80);
        DashVideoStream rejected = new DashVideoStream();
        rejected.id = 80;
        rejected.codecid = 12;
        rejected.baseUrl = "https://example.org/rejected.m4s";
        data.dashData.videoStreams.add(0, rejected);
        assertTrue(PlayerApi.selectOnlineDashTracks(data, 80, true));
        assertEquals("https://example.org/80.m4s", data.videoUrl);
    }
}
