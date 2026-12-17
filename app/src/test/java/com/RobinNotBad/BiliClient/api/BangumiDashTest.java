package com.RobinNotBad.BiliClient.api;

import com.RobinNotBad.BiliClient.model.PlayerData;

import org.json.JSONObject;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.io.IOException;
import java.util.ArrayList;

import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@Config(manifest = Config.NONE, sdk = 33, application = android.app.Application.class)
public class BangumiDashTest {
    private static final String FILE = "{quality:64,durl:[{url:'https://example.org/video.mp4'}]}";
    private static final String TRACKS = "{timelength:120000,accept_quality:[120],accept_description:['4K'],"
            + "clip_info_list:[{start:2,end:12}],dash:{"
            + "video:[{id:80,codecid:7,base_url:'https://example.org/v.m4s'}],"
            + "audio:[{id:30280,codecs:'mp4a.40.2',baseUrl:'https://example.org/a.m4s',"
            + "backup_url:['https://example.org/other.m4s']}]}}";

    private static JSONObject v2(String info) throws org.json.JSONException {
        return new JSONObject("{result:{video_info:" + info + ",play_view_business_info:{"
                + "episode_info:{ep_id:11,cid:22},user_status:{watch_progress:{current_watch_progress:23000}}}}}");
    }

    private static PlayerData episode() {
        PlayerData data = new PlayerData(PlayerData.TYPE_BANGUMI);
        data.aid = 33;
        data.cid = 22;
        data.epid = 11;
        data.seasonId = 44;
        data.seasonType = 4;
        data.qn = 80;
        return data;
    }

    private static final String SEGMENTED_FILE =
            "{quality:80,timelength:2000000,durl:[{url:'https://example.org/first.mp4'},"
                    + "{url:'https://example.org/second.mp4'}]}";

    @Test public void pgcCacheAcceptsOnlyCompleteRequestedSingleFileWithoutHistoryLookup() throws Exception {
        PlayerData data = episode();
        data.progress = 3456;
        PlayerApi.getBangumiForDownload(data, url -> {
            assertTrue(url.contains("/v2/playurl?"));
            assertTrue(url.contains("fnval=1"));
            assertTrue(url.contains("qn=80"));
            assertTrue(url.contains("ep_id=11"));
            return v2(FILE.replace("quality:64", "quality:80"));
        });
        assertEquals(80, data.actualQn);
        assertEquals(80, data.qn);
        assertFalse(data.videoUrls.isEmpty());
        assertEquals(3456, data.progress);
    }

    @Test public void pgcCacheRejectsSegmentedV2AndV1BeforePublishingAnyCandidate() throws Exception {
        PlayerData data = episode();
        data.videoUrls.add("https://example.org/stale.mp4");
        data.videoUrl = data.videoUrls.get(0);
        assertThrows(PlayerApi.SegmentedDownload.class,
                () -> PlayerApi.getBangumiForDownload(data, url -> {
                    assertTrue(url.contains("/v2/playurl?"));
                    return v2(SEGMENTED_FILE);
                }));
        assertEquals("", data.videoUrl);
        assertTrue(data.videoUrls.isEmpty());
        assertEquals(80, data.qn);
        assertThrows(PlayerApi.SegmentedDownload.class,
                () -> PlayerApi.getBangumiForDownload(data, url -> url.contains("/v2/")
                        ? v2("{}") : new JSONObject("{result:" + SEGMENTED_FILE + "}")));
        assertTrue(data.videoUrls.isEmpty());

        // Non-cache callers keep their existing playback path.
        PlayerApi.getBangumi(data, false, false, url -> v2(SEGMENTED_FILE));
        assertEquals("https://example.org/first.mp4", data.videoUrl);
    }

    @Test public void pgcCacheRejectsDowngradeAndDifferentEpisodeButAcceptsValidV1() throws Exception {
        PlayerData data = episode();
        String exact = FILE.replace("quality:64", "quality:80");
        assertThrows(PlayerApi.DownloadQualityUnavailable.class,
                () -> PlayerApi.getBangumiForDownload(data, url -> v2(FILE)));
        assertThrows(PlayerApi.DownloadQualityUnavailable.class,
                () -> PlayerApi.getBangumiForDownload(data, url ->
                        new JSONObject(v2(exact).toString().replace("\"ep_id\":11", "\"ep_id\":99"))));
        assertTrue(data.videoUrls.isEmpty());
        assertEquals(80, data.qn);
        PlayerApi.getBangumiForDownload(data, url -> url.contains("/v2/")
                ? v2("{}") : new JSONObject("{result:" + exact + "}"));
        assertEquals(80, data.actualQn);
        assertFalse(data.videoUrls.isEmpty());
    }

    @Test public void selectsOnlyPlayableQualitiesAndKeepsEpisodeMetadata() throws Exception {
        PlayerData data = episode();
        PlayerApi.getBangumi(data, true, true, url -> {
            for (String param : new String[]{"/v2/playurl?", "ep_id=11", "cid=22", "season_id=44",
                    "season_type=4", "fnval=4048", "fourk=1", "qn=80"}) assertTrue(url.contains(param));
            return v2(TRACKS);
        });
        assertEquals("https://example.org/v.m4s", data.videoUrl);
        assertEquals("https://example.org/a.m4s", data.audioUrl);
        assertEquals(2, data.audioUrls.size());
        assertEquals(80, data.actualQn);
        assertArrayEquals(new int[]{80}, data.qnValueList);
        assertEquals(23000, data.progress);
        assertEquals(120000, data.durationMs);
        assertEquals(1, data.clipInfoList.size());

        PlayerApi.getBangumi(data, false, false, url -> {
            assertTrue(url.contains("fnval=1"));
            assertFalse(url.contains("fourk"));
            return v2(FILE);
        });
        assertNull(data.dashData);
        assertTrue(data.audioUrls.isEmpty());
        assertEquals("", data.audioUrl);
        assertEquals(64, data.qn);
        assertEquals(64, data.actualQn);
        assertArrayEquals(new int[]{64}, data.qnValueList);
        assertArrayEquals(new String[]{"720P"}, data.qnStrList);
        assertEquals(23000, data.progress);
    }

    @Test public void playbackFallbackKeepsRequestedAndActualLevelsSeparate() throws Exception {
        PlayerData data = episode();
        data.qn = data.requestedQn = 32;
        PlayerApi.getBangumi(data, true, false, url -> {
            assertTrue(url.contains("qn=32"));
            return v2(url.contains("fnval=4048")
                    ? TRACKS.replace("id:80", "id:16") : FILE);
        });
        assertEquals(32, data.requestedQn);
        assertEquals(16, data.actualQn);
        assertEquals(16, data.qn);
    }

    @Test public void fileQualityRequiresMatchingLabelsAndValues() throws Exception {
        PlayerData data = episode();
        PlayerApi.getBangumi(data, false, false, url ->
                v2(FILE.replace("quality:64", "quality:64,accept_quality:[80,64],accept_description:['高清']")));
        assertArrayEquals(new int[]{64}, data.qnValueList);
        assertArrayEquals(new String[]{"720P"}, data.qnStrList);

        PlayerApi.getBangumi(data, false, false, url ->
                v2(FILE.replace("quality:64", "quality:64,accept_quality:[64,16],accept_description:['高清','流畅']")));
        assertArrayEquals(new int[]{64, 16}, data.qnValueList);
        assertArrayEquals(new String[]{"高清", "流畅"}, data.qnStrList);
    }

    @Test public void missingAudioRetriesV2WithSingleFileAndKeepsProgress() throws Exception {
        PlayerData data = episode();
        data.epid = 0;
        ArrayList<String> requests = new ArrayList<>();
        PlayerApi.getBangumi(data, true, true, url -> {
            requests.add(url);
            assertTrue(url.contains("/v2/playurl?"));
            return v2(requests.size() == 1 ? TRACKS.replace("audio:", "missing:") : FILE);
        });
        assertEquals(2, requests.size());
        assertTrue(requests.get(1).contains("fnval=1"));
        assertFalse(requests.get(1).contains("fourk"));
        assertNull(data.dashData);
        assertEquals(11, data.epid);
        assertEquals(23000, data.progress);
        assertEquals("https://example.org/video.mp4", data.videoUrl);
    }

    @Test public void reusesInlineFileAndHonorsTimestamp() throws Exception {
        PlayerData data = episode();
        data.forceProgressMs = 42000;
        PlayerApi.getBangumi(data, true, true, url -> {
            assertTrue(url.contains("fnval=4048"));
            return v2(FILE);
        });
        assertEquals(42000, data.progress);
        assertNull(data.dashData);
    }

    @Test public void failedV2SingleFileUsesV1WithoutDashParameters() throws Exception {
        PlayerData data = episode();
        ArrayList<String> requests = new ArrayList<>();
        PlayerApi.getBangumi(data, true, false, url -> {
            requests.add(url);
            if (url.contains("/v2/")) return new JSONObject();
            assertTrue(url.contains("/web/playurl?"));
            assertTrue(url.contains("fnval=1"));
            assertFalse(url.contains("fourk"));
            return new JSONObject("{result:" + FILE + "}");
        });
        assertEquals(3, requests.size());
        assertEquals("https://example.org/video.mp4", data.videoUrl);
    }

    @Test public void networkFailureDoesNotRepeatExhaustedRetries() {
        ArrayList<String> requests = new ArrayList<>();
        assertThrows(IOException.class, () -> PlayerApi.getBangumi(episode(), true, true, url -> {
            requests.add(url);
            throw new IOException("offline");
        }));
        assertEquals(1, requests.size());
    }

    @Test public void manualPgcDecodeOverrideKeepsExactQualityAndActualStream() throws Exception {
        String high = TRACKS.replace("id:80,codecid:7", "id:116,codecid:7");
        PlayerData before = episode();
        before.qn = 116;
        PlayerApi.PlaybackQualityUnavailable bad = assertThrows(PlayerApi.PlaybackQualityUnavailable.class,
                () -> PlayerApi.getBangumi(before, true, false, url -> v2(high), 116, false));
        assertTrue(bad.isDecoderCheckFailed());
        assertEquals(0, before.actualQn);

        PlayerData after = episode();
        after.qn = 116;
        PlayerApi.getBangumi(after, true, false, url -> {
            assertTrue(url.contains("qn=116"));
            assertTrue(url.contains("fnval=4048"));
            return v2(high);
        }, 116, true);
        assertEquals(116, after.actualQn);
        assertEquals("https://example.org/v.m4s", after.videoUrl);
        assertEquals("https://example.org/a.m4s", after.audioUrl);
    }
}
