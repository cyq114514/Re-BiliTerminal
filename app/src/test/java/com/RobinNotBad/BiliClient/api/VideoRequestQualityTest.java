package com.RobinNotBad.BiliClient.api;

import android.content.Context;
import android.content.SharedPreferences;

import androidx.test.core.app.ApplicationProvider;

import com.RobinNotBad.BiliClient.model.PlayerData;
import com.RobinNotBad.BiliClient.util.DownloadLoopback;
import com.RobinNotBad.BiliClient.util.IjkBackend;
import com.RobinNotBad.BiliClient.util.SharedPreferencesUtil;

import org.json.JSONObject;
import org.json.JSONException;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.util.ArrayList;

import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@Config(manifest = Config.NONE, sdk = 33, application = android.app.Application.class)
public class VideoRequestQualityTest {
    private static PlayerData data(int preferred) {
        PlayerData data = new PlayerData();
        data.aid = 101;
        data.cid = 202;
        data.qn = data.requestedQn = preferred;
        return data;
    }

    private static JSONObject mp4(int actual) throws JSONException {
        return new JSONObject("{code:0,data:{quality:" + actual + ",timelength:90000,"
                + "durl:[{url:'https://example.org/file.mp4'}]}}");
    }

    private static JSONObject dash(String videos) throws JSONException {
        return new JSONObject("{code:0,data:{accept_quality:[120,80,64],"
                + "accept_description:['4K','1080P','720P'],dash:{video:[" + videos
                + "],audio:[{id:30280,codecs:'mp4a.40.2',baseUrl:'https://example.org/audio.m4s'}]}}}");
    }

    private static JSONObject trialDash() throws JSONException {
        JSONObject value = dash("{id:64,codecid:7,codecs:'avc1.640028',baseUrl:'https://example.org/trial.m4s'}");
        value.getJSONObject("data").put("accept_description", new org.json.JSONArray().put("试看"));
        return value;
    }

    @Test public void legacyAutoTrialUsesOrdinarySingleFileRequest() throws Exception {
        for (int sdk : new int[]{19, 21, 22}) {
            PlayerData data = data(80);
            java.util.List<String> calls = new ArrayList<>();
            PlayerApi.fetchOnlineUgc(data, 0, false, true, sdk, url -> {
                calls.add(url);
                return url.contains("&fnval=4048") ? trialDash() : mp4(64);
            });
            assertEquals(2, calls.size());
            assertTrue(calls.get(0).contains("&fnval=4048"));
            assertTrue(calls.get(1).contains("&fnval=1&"));
            assertEquals("https://example.org/file.mp4", data.videoUrl);
            assertNull(data.dashData);
            assertNull(data.indexedDash);
            assertTrue(data.audioUrls.isEmpty());
        }
    }

    @Test public void legacyPlaybackWithDashDisabledOnlyMakesTheExistingSingleFileRequest() throws Exception {
        PlayerData data = data(80);
        ArrayList<String> calls = new ArrayList<>();
        PlayerApi.fetchOnlineUgc(data, 0, false, false, 19, url -> {
            calls.add(url);
            return mp4(64);
        });
        assertEquals(1, calls.size());
        assertTrue(calls.get(0).contains("&fnval=1&"));
        assertEquals("https://example.org/file.mp4", data.videoUrl);
        assertNull(data.dashData);
    }

    @Test public void previewRuleDoesNotChangeModernExactOrUnmarkedPlayback() {
        PlayerApi.PlayUrlData response = new PlayerApi.PlayUrlData();
        response.accept_description = java.util.Arrays.asList(null, "1080P", "试看说明");
        assertFalse(PlayerApi.preferSingleFileForLegacyPreview(response, 0, 21));
        response.accept_description = java.util.Collections.singletonList("试看");
        assertFalse(PlayerApi.preferSingleFileForLegacyPreview(response, 0, 23));
        assertFalse(PlayerApi.preferSingleFileForLegacyPreview(response, 80, 21));
    }

    @Test public void legacyTrialStillRejectsAnOfficialDeniedSingleFileResponse() throws Exception {
        PlayerData data = data(80);
        final int[] calls = {0};
        assertThrows(JSONException.class, () -> PlayerApi.fetchOnlineUgc(data, 0, false, true, 21, url -> {
            calls[0]++;
            return url.contains("&fnval=4048") ? trialDash() : new JSONObject("{code:-403}");
        }));
        assertEquals(2, calls[0]);
        assertNull(data.dashData);
        assertNull(data.indexedDash);
        assertTrue(data.audioUrls.isEmpty());
    }

    @Test public void mp4ResumeRequiresOneOriginalSegmentAndConfirmedQuality() throws Exception {
        PlayerData d = data(80);
        JSONObject response = mp4(80);
        JSONObject raw = response.getJSONObject("data");
        raw.put("format", "mp4720");
        JSONObject first = raw.getJSONArray("durl").getJSONObject(0);
        first.put("size", 600L);
        first.put("backup_url", new org.json.JSONArray().put("https://backup.invalid/file.mp4"));
        assertEquals(600L, PlayerApi.getMp4ForDownload(d, url -> response));
        assertEquals(2, d.videoUrls.size());
        for (int qn : new int[]{64, 0}) {
            raw.put("quality", qn);
            assertEquals(0, PlayerApi.getMp4ForDownload(d, url -> response));
            assertEquals(qn, d.actualQn);
        }
        raw.put("quality", 80);
        first.remove("backup_url");
        raw.getJSONArray("durl").put(new JSONObject().put("url", "https://example.org/second.mp4"));
        try (DownloadLoopback server = new DownloadLoopback(new java.net.ServerSocket())) {
            String json = response.toString();
            server.reply("HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: "
                    + json.getBytes(java.nio.charset.StandardCharsets.UTF_8).length + "\r\n\r\n" + json);
            PlayerApi.getMp4ForDownload(d, ignored -> {
                java.net.URL local = new java.net.URL("http://127.0.0.1:" + server.port() + "/playurl");
                try (java.io.InputStream in = local.openConnection(java.net.Proxy.NO_PROXY).getInputStream()) {
                    return new JSONObject(new String(in.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8));
                }
            });
            fail("两个真实分段不能只发布第一段");
        } catch (PlayerApi.SegmentedDownload expected) {
            assertTrue(d.videoUrls.isEmpty());
            assertEquals("", d.videoUrl);
        }
    }

    @Test public void disablingResumeCannotPublishJustOneDurlSegment() throws Exception {
        JSONObject segmented = mp4(80);
        segmented.getJSONObject("data").getJSONArray("durl")
                .put(new JSONObject().put("url", "https://example.org/second.mp4"));
        PlayerData ordinary = data(80);
        assertThrows(PlayerApi.SegmentedDownload.class, () -> PlayerApi.getVideo(ordinary, true, url -> segmented));
        assertTrue(ordinary.videoUrls.isEmpty());

        PlayerData fallback = data(80);
        assertThrows(PlayerApi.SegmentedDownload.class, () -> PlayerApi.getVideoDashForDownload(fallback,
                url -> url.contains("&fnval=4048") ? dash("{id:64}") : segmented));
        assertTrue(fallback.videoUrls.isEmpty());
        assertTrue(fallback.audioUrls.isEmpty());

        PlayerData playback = data(80);
        PlayerApi.getVideo(playback, false, url -> segmented);
        assertEquals("https://example.org/file.mp4", playback.videoUrl);
    }

    @Test public void reusesFreshPrefetchButRefetchesAtPreferredQuality() throws Exception {
        PlayerData data = data(80);
        data.forceProgressMs = 4567;
        PlayerApi.getVideo(data, false, url -> {
            assertTrue(url.contains("&qn=80&fnval=1"));
            return mp4(64);
        });
        assertEquals(64, data.actualQn);
        PlayerApi.getVideo(data, false, url -> {
            fail("a fresh prefetch must not make another request");
            return null;
        });
        assertEquals(64, data.actualQn);
        data.timeStamp = System.currentTimeMillis() - 600_001;
        PlayerApi.getVideo(data, false, url -> {
            assertTrue(url.contains("&qn=80&fnval=1"));
            return mp4(80);
        });
        assertEquals(80, data.actualQn);
        assertEquals(4567, data.progress);
    }

    @Test public void dashOptInDefaultRefetchUsesEffectiveSingleFileQuality() throws Exception {
        SharedPreferences previous = SharedPreferencesUtil.sharedPreferences;
        Context context = ApplicationProvider.getApplicationContext();
        SharedPreferences preferences = context.getSharedPreferences("quality-test", Context.MODE_PRIVATE);
        assertTrue(preferences.edit().remove(IjkBackend.DASH_KEY).commit());
        SharedPreferencesUtil.sharedPreferences = preferences;
        try {
            assertFalse(IjkBackend.dashEnabled());
            PlayerData data = data(120);
            data.qn = data.actualQn = 64;
            PlayerApi.getVideo(data, false, url -> {
                assertTrue(url.contains("&qn=80&fnval=1"));
                return mp4(64);
            });
            assertEquals(120, data.requestedQn);
            assertEquals(64, data.actualQn);
        } finally {
            SharedPreferencesUtil.sharedPreferences = previous;
        }
    }

    @Test public void freshForcedRequestAndDownloadAreUnchanged() {
        PlayerData explicit = data(120);
        explicit.qn = 64; // explicitly requested fallback
        assertTrue(PlayerApi.prepareSingleFileRequest(explicit, false, 1));
        assertEquals(64, explicit.qn);
        PlayerData download = data(120);
        download.qn = download.actualQn = 80;
        assertTrue(PlayerApi.prepareSingleFileRequest(download, true, 1));
        assertEquals(80, download.qn);
    }

    @Test public void selectsTheExactDashQualityWithAUsableCandidate() throws Exception {
        PlayerData data = data(120);
        PlayerApi.getVideoDashForDownload(data, url -> {
            assertTrue(url.contains("&qn=120&fnval=4048"));
            return dash("{id:64,baseUrl:'https://example.org/720.m4s'},"
                    + "{id:120,baseUrl:'http://example.org/insecure.m4s'},"
                    + "{id:120,baseUrl:'https://example.org/4k.m4s'}");
        });
        assertEquals(120, data.actualQn);
        assertEquals("https://example.org/4k.m4s", data.videoUrl);
        assertEquals("https://example.org/audio.m4s", data.audioUrl);
    }

    @Test public void refusesToQueueOrDownloadALowerActualQuality() throws Exception {
        PlayerData data = data(120);
        ArrayList<String> requests = new ArrayList<>();
        try {
            PlayerApi.getVideoDashForDownload(data, url -> {
                requests.add(url);
                return url.contains("&fnval=4048")
                        ? dash("{id:64,baseUrl:'https://example.org/720.m4s'},"
                          + "{id:80,baseUrl:'https://example.org/1080.m4s'}")
                        : mp4(80);
            });
            fail("no track with the requested quality was returned");
        } catch (PlayerApi.DownloadQualityUnavailable expected) {
            assertEquals(2, requests.size());
            assertTrue(requests.get(0).contains("&qn=120&fnval=4048"));
            assertTrue(requests.get(1).contains("&qn=120&fnval=1"));
            assertFalse(PlayerApi.isExactDownloadVideo(data));
        }
    }

    @Test public void missingDashAudioCannotPublishVideoOnly() throws Exception {
        PlayerData data = data(80);
        try {
            PlayerApi.getVideoDashForDownload(data, url -> url.contains("&fnval=4048")
                    ? new JSONObject("{code:0,data:{dash:{video:[{id:80,"
                        + "baseUrl:'https://example.org/video.m4s'}],audio:[]}}}")
                    : mp4(64));
            fail("a video-only DASH or lower-quality MP4 cannot satisfy the download");
        } catch (PlayerApi.DownloadQualityUnavailable expected) {
            assertTrue(data.audioUrls.isEmpty());
            assertFalse(PlayerApi.isExactDownloadVideo(data));
        }
    }

    @Test public void matchingSingleFileFallbackIsAllowedWithoutStaleDashAudio() throws Exception {
        PlayerData data = data(80);
        data.audioUrl = "https://example.org/old-audio.m4s";
        data.audioUrls.add(data.audioUrl);
        PlayerApi.getVideoDashForDownload(data, url ->
                url.contains("&fnval=4048") ? dash("{id:64}") : mp4(80));
        assertNull(data.dashData);
        assertEquals("", data.audioUrl);
        assertTrue(data.audioUrls.isEmpty());
        assertEquals("https://example.org/file.mp4", data.videoUrl);
        assertEquals(80, data.actualQn);
    }
}
