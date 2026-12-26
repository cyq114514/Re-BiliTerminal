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
        return new JSONObject("{code:0,result:{video_info:" + info + ",play_view_business_info:{"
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
                        ? v2("{}") : new JSONObject("{code:0,result:" + SEGMENTED_FILE + "}")));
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
                ? v2("{}") : new JSONObject("{code:0,result:" + exact + "}"));
        assertEquals(80, data.actualQn);
        assertFalse(data.videoUrls.isEmpty());
    }

    // The real cache entry point gets fresh URLs per task. No CDN request or account is used.
    @Test public void cacheUsesSingleSegmentBackupWithoutAskingForAnotherRepresentation() throws Exception {
        String backup = "https://cdn.example.org/episode.mp4";
        for (String primary : new String[]{"", "url:'',", "url:null,"}) {
            String file = "{quality:80,durl:[{" + primary
                    + "backup_url:['file:///bad','http://other.example/bad','" + backup + "','" + backup + "']}]}";
            PlayerData data = episode();
            int[] calls = {0};
            PlayerApi.getBangumiForDownload(data, url -> {
                assertTrue("v2 already supplied the episode", url.contains("/v2/"));
                calls[0]++;
                return v2(file);
            });
            assertEquals(1, calls[0]);
            assertEquals(80, data.actualQn);
            assertEquals(java.util.Collections.singletonList(backup), data.videoUrls);
            assertEquals(backup, data.videoUrl);
        }
    }

    @Test public void cacheAlsoAcceptsBackupOnlyAfterGenuineV2FormatMiss() throws Exception {
        PlayerData data = episode();
        int[] calls = {0};
        String backup = "https://cdn.example.org/legacy.mp4";
        PlayerApi.getBangumiForDownload(data, url -> {
            assertEquals(calls[0]++ == 0, url.contains("/v2/"));
            return url.contains("/v2/") ? v2("{}") : new JSONObject(
                    "{code:0,result:{quality:80,durl:[{backup_url:['" + backup + "']}]}}");
        });
        assertEquals(2, calls[0]);
        assertEquals(backup, data.videoUrl);
    }

    @Test public void rejectedOrIncompleteCacheResponseCannotLeakBackupOrFallThrough() throws Exception {
        String item = "{backup_url:['https://cdn.example.org/same.mp4']}";
        String one = "{quality:80,durl:[" + item + "]}";
        for (JSONObject response : new JSONObject[]{
                v2(one).put("code", -10403), v2(one).put("code", -101), v2(one).put("code", 412),
                v2(one).put("code", "bad"), v2(one).put("code", JSONObject.NULL),
                v2("{quality:80,is_preview:1,durl:[" + item + "]}"),
                v2("{quality:80,is_drm:true,durl:[" + item + "]}"),
                v2("{quality:80,allow_download:false,durl:[" + item + "]}"),
                v2("{quality:80,durl:'malformed'}"),
                new JSONObject(v2("{}").toString().replace("\"ep_id\":11", "\"ep_id\":99")),
                v2("{quality:80,durl:[{}, " + item + "]}"), v2("{quality:64,durl:[" + item + "]}"),
                v2("{quality:80,durl:[null]}"), v2("{quality:80,durl:[{backup_url:['','file:///bad']}]}")}) {
            PlayerData data = episode();
            data.videoUrl = "https://example.org/stale.mp4";
            data.videoUrls.add(data.videoUrl);
            int[] calls = {0};
            assertThrows(org.json.JSONException.class, () -> PlayerApi.getBangumiForDownload(data, url -> {
                assertTrue("no fallback past refusal, wrong episode or unusable segments", url.contains("/v2/"));
                calls[0]++;
                return response;
            }));
            assertEquals(1, calls[0]);
            assertTrue(data.videoUrls.isEmpty());
            assertEquals("", data.videoUrl);
            assertEquals(80, data.qn);
        }

        PlayerData data = episode();
        assertThrows(org.json.JSONException.class, () -> PlayerApi.getBangumiForDownload(data, url ->
                url.contains("/v2/") ? v2("{}") : new JSONObject("{code:-10403,result:" + one + "}")));
        assertTrue(data.videoUrls.isEmpty());
    }

    @Test public void fullEpisodeCheckPrecedesBothBackupSelectionAndLegacyFallback() throws Exception {
        String backup = "https://cdn.example.org/same.mp4";
        String file = "{quality:80,durl:[{backup_url:['" + backup + "']}]}";
        // The second shape would have contacted v1 absent the explicit refusal gate.
        for (String shape : new String[]{file, "{}"}) {
            for (Object check : new Object[]{
                    new JSONObject("{can_play:false}"), new JSONObject("{can_play:'true'}"),
                    new JSONObject("{can_play:null}"), new JSONObject("{play_detail:'PLAY_PREVIEW'}"),
                    new JSONObject("{play_detail:'PLAY_NONE'}"), new JSONObject("{play_detail:'UNKNOWN'}"),
                    new JSONObject("{can_play:true,play_detail:'PLAY_WHOLE',limit_play_reason:'AREA_LIMIT'}"),
                    new JSONObject("{limit_play_reason:123}"), false, JSONObject.NULL}) {
                JSONObject response = v2(shape);
                response.getJSONObject("result").put("play_check", check);
                assertCacheRejectedWithoutFallback(response);
            }
            for (Object code : new Object[]{-10403, "bad", JSONObject.NULL}) {
                JSONObject response = v2(shape);
                response.getJSONObject("result").getJSONObject("video_info").put("code", code);
                assertCacheRejectedWithoutFallback(response);
            }
        }
        // Presence alone is not a denial; either positive field can be omitted.
        for (String gate : new String[]{"{}", "{can_play:true}", "{play_detail:'PLAY_WHOLE'}",
                "{can_play:true,play_detail:'PLAY_WHOLE',limit_play_reason:''}"}) {
            JSONObject good = v2(file);
            good.getJSONObject("result").put("play_check", new JSONObject(gate))
                    .getJSONObject("video_info").put("code", 0);
            PlayerData data = episode();
            PlayerApi.getBangumiForDownload(data, url -> {
                assertTrue(url.contains("/v2/"));
                return good;
            });
            assertEquals(backup, data.videoUrl);
            assertEquals(80, data.actualQn);
        }
    }

    private static void assertCacheRejectedWithoutFallback(JSONObject response) {
        PlayerData data = episode();
        data.videoUrl = "https://example.org/stale.mp4";
        data.videoUrls.add(data.videoUrl);
        int[] count = {0};
        assertThrows(org.json.JSONException.class, () -> PlayerApi.getBangumiForDownload(data, url -> {
            assertTrue("a v2 refusal must not request v1", url.contains("/v2/"));
            count[0]++;
            return response;
        }));
        assertEquals(1, count[0]);
        assertTrue(data.videoUrls.isEmpty());
        assertEquals("", data.videoUrl);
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
