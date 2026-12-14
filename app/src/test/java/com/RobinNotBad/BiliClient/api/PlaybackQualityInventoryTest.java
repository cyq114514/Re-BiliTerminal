package com.RobinNotBad.BiliClient.api;

import com.RobinNotBad.BiliClient.model.PlayerData;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.net.URI;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static com.RobinNotBad.BiliClient.api.PlaybackQualityInventory.State.ADVERTISED_ONLY;
import static com.RobinNotBad.BiliClient.api.PlaybackQualityInventory.State.INCOMPATIBLE;
import static com.RobinNotBad.BiliClient.api.PlaybackQualityInventory.State.PLAYABLE;
import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@Config(manifest = Config.NONE, sdk = 33, application = android.app.Application.class)
public class PlaybackQualityInventoryTest {
    private static JSONObject track(int qn, int codec) throws JSONException {
        return new JSONObject().put("id", qn).put("codecid", codec)
                .put("baseUrl", "https://example.org/video.m4s");
    }

    private static JSONObject dash() throws JSONException {
        return new JSONObject().put("audio", new JSONArray().put(new JSONObject()
                .put("id", 30280).put("codecs", "mp4a.40.2")
                .put("baseUrl", "https://example.org/audio.m4s")))
                .put("video", new JSONArray().put(track(80, 13)).put(track(80, 7))
                        .put(track(116, 13)).put(track(127, 7)).put(JSONObject.NULL));
    }

    @Test public void inventoryUnionsActualStreamsAndAdvertisedTiersInServerQualityOrder() throws Exception {
        JSONObject stream = new JSONObject().put("dash", dash())
                .put("accept_quality", new JSONArray().put(64).put(112).put(80))
                .put("accept_description", new JSONArray().put("720P").put("高码率").put("高清"))
                .put("support_formats", new JSONArray()
                        .put(new JSONObject().put("quality", 127).put("new_description", "测试\n档\u202e"))
                        .put(new JSONObject().put("quality", 129).put("display_desc", "新档")));
        List<PlaybackQualityInventory.Option> actual = PlaybackQualityInventory.readOptions(stream, true);
        assertEquals(6, actual.size());
        assertOption(actual.get(0), 129, "新档", ADVERTISED_ONLY);
        assertOption(actual.get(1), 127, "测试档", INCOMPATIBLE);
        assertOption(actual.get(2), 116, "1080P 60帧", INCOMPATIBLE);
        assertOption(actual.get(3), 112, "1080P 高码率", ADVERTISED_ONLY);
        assertOption(actual.get(4), 80, "1080P", PLAYABLE);
        assertOption(actual.get(5), 64, "720P", ADVERTISED_ONLY);
        assertThrows(UnsupportedOperationException.class, () -> actual.clear());
    }

    @Test public void legacyResponseOnlyVerifiesItsActualMuxedFile() throws Exception {
        JSONObject stream = new JSONObject().put("quality", 64).put("dash", dash())
                .put("durl", new JSONArray().put(new JSONObject().put("url", "https://example.org/720.mp4")))
                .put("accept_quality", new JSONArray().put(112).put(80).put(64));
        List<PlaybackQualityInventory.Option> actual = PlaybackQualityInventory.readOptions(stream, false);
        assertOption(actual.get(3), 80, "1080P", INCOMPATIBLE);
        assertOption(actual.get(4), 64, "720P", PLAYABLE);
    }

    @Test public void missingAudioOrUnsafeVideoCannotBeMarkedPlayable() throws Exception {
        JSONObject video = track(80, 7);
        JSONObject stream = new JSONObject().put("dash", new JSONObject()
                .put("video", new JSONArray().put(video)));
        assertOption(PlaybackQualityInventory.readOptions(stream, true).get(0), 80, "1080P", INCOMPATIBLE);
        JSONObject tracks = dash();
        video.put("baseUrl", "http://example.org/video.m4s");
        tracks.put("video", new JSONArray().put(video));
        assertOption(PlaybackQualityInventory.readOptions(new JSONObject().put("dash", tracks), true).get(0),
                80, "1080P", INCOMPATIBLE);
    }

    @Test public void ugcProbeUsesOneReadOnlyWbiRequestWithoutMutatingIdentity() throws Exception {
        PlayerData identity = new PlayerData();
        identity.aid = 1;
        identity.cid = 2;
        identity.qn = identity.requestedQn = 112;
        identity.actualQn = 80;
        identity.videoUrl = "original";
        AtomicInteger calls = new AtomicInteger();
        List<PlaybackQualityInventory.Option> result = PlaybackQualityInventory.probe(identity, true, (url, wbi) -> {
            calls.incrementAndGet();
            assertTrue(wbi);
            URI endpoint = URI.create(url);
            assertEquals("https", endpoint.getScheme());
            assertEquals("/x/player/wbi/playurl", endpoint.getPath());
            assertTrue(endpoint.getRawQuery().startsWith("avid=1&cid=2&"));
            assertTrue(url.contains("qn=129&fnval=4048"));
            return new JSONObject().put("code", 0).put("data",
                    new JSONObject().put("accept_quality", new JSONArray().put(112)));
        });
        assertOption(result.get(0), 112, "1080P 高码率", ADVERTISED_ONLY);
        assertEquals(1, calls.get());
        assertEquals(112, identity.qn);
        assertEquals(112, identity.requestedQn);
        assertEquals(80, identity.actualQn);
        assertEquals("original", identity.videoUrl);
    }

    @Test public void pgcProbeIsOneRequestAndRejectsAResponseForAnotherEpisode() {
        PlayerData identity = new PlayerData();
        identity.type = PlayerData.TYPE_BANGUMI;
        identity.aid = 1;
        identity.cid = 2;
        identity.epid = 3;
        identity.seasonType = 4;
        AtomicInteger calls = new AtomicInteger();
        assertThrows(JSONException.class, () -> PlaybackQualityInventory.probe(identity, false, (url, wbi) -> {
            calls.incrementAndGet();
            assertFalse(wbi);
            URI endpoint = URI.create(url);
            assertEquals("https", endpoint.getScheme());
            assertEquals("/pgc/player/web/v2/playurl", endpoint.getPath());
            assertTrue(url.contains("ep_id=3&season_type=4"));
            assertTrue(url.contains("qn=80&fnval=1"));
            return new JSONObject().put("code", 0).put("result", new JSONObject()
                    .put("video_info", new JSONObject())
                    .put("play_view_business_info", new JSONObject()
                            .put("episode_info", new JSONObject().put("cid", 2).put("ep_id", 9))));
        }));
        assertEquals(1, calls.get());
    }

    private static void assertOption(PlaybackQualityInventory.Option option, int qn, String label,
                                     PlaybackQualityInventory.State state) {
        assertEquals(qn, option.quality);
        assertEquals(label, option.label);
        assertEquals(state, option.state);
    }

    @Test public void onlyViableStreamsRejectedByTheDecoderCanBeOfferedForConfirmation() throws Exception {
        JSONObject tracks = dash().put("video", new JSONArray().put(track(116, 7)).put(track(80, 13)));
        JSONObject stream = new JSONObject().put("dash", tracks);
        List<PlaybackQualityInventory.Option> result = PlaybackQualityInventory.readOptions(stream, true);
        assertOption(result.get(0), 116, "1080P 60帧", PlaybackQualityInventory.State.DECODER_UNVERIFIED);
        assertOption(result.get(1), 80, "1080P", INCOMPATIBLE);
        tracks.remove("audio");
        assertOption(PlaybackQualityInventory.readOptions(stream, true).get(0),
                116, "1080P 60帧", INCOMPATIBLE);
    }
}
