package com.RobinNotBad.BiliClient.api;

import com.RobinNotBad.BiliClient.model.AudioMenu;
import com.RobinNotBad.BiliClient.model.AudioSong;
import com.RobinNotBad.BiliClient.model.AudioStream;

import org.json.JSONException;
import org.json.JSONObject;
import org.json.JSONArray;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;

import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

@RunWith(RobolectricTestRunner.class)
public class AudioApiTest {

    @Test public void signedAudioUrlsAreBoundedTrustedAndDeduplicated() throws Exception {
        JSONArray rows = new JSONArray().put("file:///private/track").put("https://untrusted.invalid/a")
                .put("https://user:pass@a.bilivideo.com/f").put("https://a.bilivideo.com/clip#fragment")
                .put("http://a.bilivideo.com/clip?fixture=1").put("https://a.bilivideo.com/clip?fixture=1");
        for (int i=0; i<20; i++) rows.put("https://a.bilivideo.com/next"+i);
        AudioStream stream=AudioApi.parseStream(new JSONObject().put("cdns",rows));
        assertEquals(8,stream.cdns.size());
        assertEquals("https://a.bilivideo.com/clip?fixture=1",stream.firstUrl());
    }

    @Test
    public void classicSongInfoParsed() throws JSONException {
        JSONObject data = new JSONObject("{\"id\":12023,\"uid\":11073,\"uname\":\"hanser\",\"author\":\"hanser\","
                + "\"title\":\"威風堂々\",\"cover\":\"http://i0.hdslb.com/bfs/music/a.jpg\",\"intro\":\"intro\","
                + "\"lyric\":\"http://i0.hdslb.com/bfs/music/a.lrc\",\"crtype\":1,\"duration\":203,"
                + "\"passtime\":1501467355,\"curtime\":1797741648,\"aid\":6466399,\"bvid\":\"BV1Ps411b7EF\","
                + "\"cid\":10516871,\"attr\":0,\"ctime\":1501226026000,\"coin_num\":4347,"
                + "\"statistic\":{\"sid\":12023,\"play\":293307,\"collect\":16617,\"comment\":688,\"share\":1096}}");
        AudioSong song = AudioApi.parseSong(data);
        assertEquals(12023L, song.sid);
        assertEquals(11073L, song.uid);
        assertEquals("hanser", song.uname);
        assertEquals("威風堂々", song.title);
        assertEquals("http://i0.hdslb.com/bfs/music/a.lrc", song.lyricUrl);
        assertEquals(203, song.duration);
        assertEquals(1501467355L, song.publishTime);
        assertEquals(1501226026L, song.ctime);
        assertEquals(6466399L, song.aid);
        assertEquals("BV1Ps411b7EF", song.bvid);
        assertEquals(10516871L, song.cid);
        assertEquals(293307L, song.playCount);
        assertEquals(16617L, song.collectCount);
        assertEquals(688L, song.commentCount);
        assertEquals(1096L, song.shareCount);
        assertEquals(4347L, song.coinCount);
        assertEquals("https://" + "www.bilibili.com/audio/au12023", song.webUrl());
    }

    @Test
    public void h5MenuDetailParsesMenuAndSongsList() throws JSONException {
        JSONObject data = new JSONObject("{\"menusRespones\":{\"menuId\":10624,\"title\":\"新曲推荐\","
                + "\"coverUrl\":\"http://i0.hdslb.com/bfs/music/cover.jpg\",\"intro\":\"每天11:00更新\","
                + "\"type\":2,\"ctime\":1501209433000,\"playNum\":2383680,\"collectNum\":20314,"
                + "\"commentNum\":1191,\"songNum\":2,\"uid\":32708543,\"uname\":\"大家的音乐机\","
                + "\"isDefault\":0,\"off\":0},"
                + "\"songsList\":[{\"id\":2478206,\"title\":\"Nechusho No!No!\",\"mid\":5669526,\"duration\":112,"
                + "\"ctime\":1628595842000,\"intro\":\"intro\",\"cid\":0,\"cr_type\":1,"
                + "\"cover_url\":\"http://i0.hdslb.com/bfs/music/s1.jpg\",\"lyric_url\":null,"
                + "\"is_pgc\":0,\"is_pay\":0,\"pass_time\":1630341668000,\"comment_num\":97,\"play_num\":275207,"
                + "\"coin_num\":12,\"collection_num\":34,\"author\":\"Mitchie M\",\"avid\":\"\",\"bvid\":\"\"},"
                + "{\"id\":2445151,\"title\":\"双星伴生\",\"mid\":12345,\"duration\":197,\"play_num\":100}]}");
        AudioMenu menu = AudioApi.parseMenuDetail(data);
        assertEquals(10624L, menu.menuId);
        assertEquals("新曲推荐", menu.title);
        assertEquals("http://i0.hdslb.com/bfs/music/cover.jpg", menu.cover);
        assertEquals(1501209433L, menu.ctime);
        assertEquals(2, menu.songCount);
        assertEquals(2383680L, menu.playCount);
        assertEquals("大家的音乐机", menu.uname);
        assertEquals(2, menu.songs.size());

        AudioSong first = menu.songs.get(0);
        assertEquals(2478206L, first.sid);
        assertEquals(5669526L, first.uid);
        assertEquals("Mitchie M", first.author);
        assertEquals("http://i0.hdslb.com/bfs/music/s1.jpg", first.cover);
        assertEquals("", first.lyricUrl);
        assertEquals(112, first.duration);
        assertEquals(1630341668L, first.publishTime);
        assertEquals(275207L, first.playCount);
        assertEquals(34L, first.collectCount);
        assertEquals(97L, first.commentCount);
        assertEquals(12L, first.coinCount);
    }

    @Test
    public void upperSongPageParsedAndDurationKept() throws JSONException {
        JSONObject data = new JSONObject("{\"curPage\":1,\"pageCount\":27,\"totalSize\":53,\"pageSize\":2,"
                + "\"data\":[{\"id\":4229802,\"uid\":11073,\"uname\":\"hanser\",\"author\":\"\",\"title\":\"猫リセット\","
                + "\"cover\":\"http://i0.hdslb.com/bfs/music/c.jpg\",\"duration\":0,\"passtime\":1704618141,"
                + "\"statistic\":{\"sid\":4229802,\"play\":10,\"collect\":2,\"comment\":1,\"share\":0}},"
                + "{\"id\":11673,\"uid\":11073,\"uname\":\"hanser\",\"title\":\"恋爱循环\",\"duration\":239,"
                + "\"passtime\":1501209539,\"statistic\":{\"play\":1675513,\"collect\":48873,\"comment\":1200,\"share\":732}}]}");
        AudioApi.Page<AudioSong> page = AudioApi.parseSongPage(data);
        assertTrue(page.hasMore());
        assertEquals(53, page.totalSize);
        assertEquals(2, page.items.size());
        assertEquals(4229802L, page.items.get(0).sid);
        assertEquals(1704618141L, page.items.get(0).publishTime);
        assertEquals(239, page.items.get(1).duration);
        assertEquals(1675513L, page.items.get(1).playCount);
    }

    @Test
    public void rankMenuPageParsedWithStatsAndAudiosIgnored() throws JSONException {
        JSONObject data = new JSONObject("{\"curPage\":1,\"pageCount\":12,\"totalSize\":12,\"pageSize\":1,\"data\":["
                + "{\"menuId\":10624,\"uid\":32708543,\"uname\":\"大家的音乐机\",\"title\":\"新曲推荐\","
                + "\"cover\":\"http://i0.hdslb.com/bfs/music/a.jpg\",\"intro\":\"每天11:00更新\",\"type\":2,"
                + "\"snum\":0,\"isDefault\":0,\"off\":0,\"ctime\":1501209433,"
                + "\"statistic\":{\"sid\":10624,\"play\":2383680,\"collect\":20314,\"comment\":1191,\"share\":653},"
                + "\"audios\":[{\"id\":2478206,\"title\":\"x\",\"duration\":112}]}]}");
        AudioApi.Page<AudioMenu> page = AudioApi.parseMenuPage(data);
        assertEquals(1, page.items.size());
        AudioMenu menu = page.items.get(0);
        assertEquals(10624L, menu.menuId);
        assertEquals(0L, menu.relationId);
        assertEquals("新曲推荐", menu.title);
        assertEquals(2383680L, menu.playCount);
        assertEquals(20314L, menu.collectCount);
        assertEquals(1191L, menu.commentCount);
        assertEquals(653L, menu.shareCount);
        assertFalse(menu.isDefault);
        assertEquals(0, menu.off);
    }

    @Test
    public void collectionMenuDistinguishesRelationIdAndMenuId() throws JSONException {
        JSONObject item = new JSONObject("{\"id\":15967839,\"uid\":293793435,\"uname\":\"社会易姐QwQ\","
                + "\"title\":\"默认歌单\",\"type\":1,\"published\":1,\"cover\":\"c.jpg\",\"ctime\":1519295502,"
                + "\"song\":2,\"desc\":\"\",\"sids\":[11673,15664],\"menuId\":15958713,"
                + "\"statistic\":{\"sid\":15958713,\"play\":0,\"collect\":0,\"comment\":null,\"share\":0}}");
        AudioMenu menu = AudioApi.parseMenu(item);
        assertEquals(15958713L, menu.menuId);
        assertEquals(15967839L, menu.relationId);
        assertEquals("默认歌单", menu.title);
        assertTrue(menu.isDefault);
        assertEquals(0, menu.off);
        assertEquals(2, menu.songCount);
        assertEquals(2, menu.sids.size());
        assertEquals(11673L, (long) menu.sids.get(0));
    }

    @Test
    public void streamParsedWithQualities() throws JSONException {
        JSONObject data = new JSONObject("{\"sid\":12023,\"type\":1,\"info\":\"\",\"timeout\":10800,"
                + "\"size\":4912550,\"title\":\"威風堂々\",\"cover\":\"http://i0.hdslb.com/bfs/music/a.jpg\","
                + "\"cdns\":[\"https://a.bilivideo.com/1.m4a\",\"https://b.bilivideo.com/2.m4a\"],"
                + "\"qualities\":[{\"type\":2,\"desc\":\"高品质\",\"size\":10788682,\"bps\":\"320kbit/s\","
                + "\"tag\":\"HQ\",\"require\":0,\"requiredesc\":\"\"},"
                + "{\"type\":1,\"desc\":\"标准\",\"size\":4912550,\"bps\":\"192kbit/s\",\"tag\":\"\","
                + "\"require\":0,\"requiredesc\":\"\"}]}");
        AudioStream stream = AudioApi.parseStream(data);
        assertEquals(12023L, stream.sid);
        assertEquals(AudioStream.TYPE_192K, stream.type);
        assertEquals(10800L, stream.timeout);
        assertEquals(2, stream.cdns.size());
        assertEquals("https://a.bilivideo.com/1.m4a", stream.firstUrl());
        assertEquals(2, stream.qualities.size());
        assertEquals(2, stream.qualities.get(0).type);
        assertEquals("HQ", stream.qualities.get(0).tag);
        assertEquals("无损 FLAC", AudioStream.qualityName(AudioStream.TYPE_FLAC));
    }

    @Test
    public void nonZeroCodeBecomesJsonExceptionWithMessage() throws JSONException {
        AudioApi.ensureOk(new JSONObject("{\"code\":0,\"msg\":\"success\",\"data\":true}"));
        try {
            AudioApi.ensureOk(new JSONObject("{\"code\":7201006,\"msg\":\"音频不存在或已下架\",\"data\":null}"));
            throw new AssertionError("expected JSONException");
        } catch (JSONException expected) {
            assertEquals("音频不存在或已下架", expected.getMessage());
        }
        try {
            AudioApi.ensureOk(new JSONObject("{\"code\":4511003,\"message\":\"用户未登录\",\"msg\":\"用户未登录\"}"));
            throw new AssertionError("expected JSONException");
        } catch (JSONException expected) {
            assertEquals("用户未登录", expected.getMessage());
        }
    }

    @Test
    public void relatedListUsesSharedSongParser() throws JSONException {
        JSONObject item = new JSONObject("{\"id\":11589,\"intro\":\"intro\",\"mid\":11073,\"title\":\"干物妹\","
                + "\"cover_url\":\"http://i0.hdslb.com/bfs/music/r.jpg\",\"comment_num\":10,\"play_num\":200,"
                + "\"author\":\"hanser\",\"is_pgc\":0}");
        AudioSong song = AudioApi.parseSong(item);
        assertEquals(11589L, song.sid);
        assertEquals(11073L, song.uid);
        assertEquals("干物妹", song.title);
        assertEquals(200L, song.playCount);
        assertEquals(10L, song.commentCount);
        List<AudioSong> ignored = new java.util.ArrayList<>();
        assertTrue(ignored.isEmpty());
    }

    @Test
    public void lyricResponseHandlesNullEmptyAndStringData() throws JSONException {
        //未登录时歌词接口 data=null，不能当成字符串读，也不能崩
        assertEquals("", AudioApi.lyricFromResponse(new JSONObject("{\"code\":0,\"data\":null}")));
        assertEquals("", AudioApi.lyricFromResponse(new JSONObject("{\"code\":0,\"data\":\"\"}")));
        assertEquals("", AudioApi.lyricFromResponse(new JSONObject("{\"code\":0,\"data\":{}}")));
        assertEquals("", AudioApi.lyricFromResponse(null));
        //正常 LRC 文本原样返回
        String lrc = "[00:01.75]牵丝戏\n[00:03.89]作曲：银临\n";
        assertEquals(lrc, AudioApi.lyricFromResponse(new JSONObject().put("data", lrc)));
    }
    @Test public void primaryLyricsDoNotFetchDetailOrCdn() throws Exception {
        assertEquals("[00:01]original", AudioApi.getLyric(42, null, url -> {
            assertTrue(url.endsWith("/web/song/lyric?sid=42"));
            return new JSONObject().put("code", 0).put("data", "[00:01]original");
        }, url -> { throw new AssertionError("unexpected CDN read"); }));
    }

    @Test public void primaryFailuresStillFetchLyricsForTheSameSong() throws Exception {
        String fixture = "https://i0.hdslb.com/bfs/music/42.lrc";
        for (int scenario = 0; scenario < 5; scenario++) {
            int which = scenario;
            int[] count = {0, 0, 0};
            String actual = AudioApi.getLyric(42, null, url -> {
                if (url.endsWith("/web/song/lyric?sid=42")) {
                    count[0]++;
                    switch (which) {
                        case 0: return new JSONObject().put("code", 0).put("data", JSONObject.NULL);
                        case 1: return new JSONObject().put("code", 4511003);
                        case 2: throw new java.net.SocketTimeoutException("fixture");
                        case 3: throw new JSONException("invalid fixture response");
                        default: return new JSONObject().put("code", 0).put("data", "  ");
                    }
                }
                count[1]++;
                assertTrue(url.endsWith("/web/song/info?sid=42"));
                return new JSONObject().put("code", 0).put("data", new JSONObject().put("lyric", fixture));
            }, url -> { count[2]++; assertEquals(fixture, url); return "[00:02]fallback"; });
            assertEquals("[00:02]fallback", actual);
            org.junit.Assert.assertArrayEquals(new int[]{1, 1, 1}, count);
        }
    }

    @Test public void callerSuppliedSongUrlAvoidsDetailReadAndCdnFailureIsOptional() throws Exception {
        String fixture = "https://i0.hdslb.com/bfs/music/known.lrc";
        int[] calls = {0};
        assertEquals("", AudioApi.getLyric(7, fixture, url -> {
            assertTrue(url.endsWith("/web/song/lyric?sid=7"));
            throw new java.io.IOException("offline fixture");
        }, url -> { calls[0]++; assertEquals(fixture, url); throw new java.io.IOException("offline fixture"); }));
        assertEquals(1, calls[0]);
    }

    @Test public void interruptionNeverStartsFallback() throws Exception {
        try {
            AudioApi.getLyric(7, null, url -> { throw new java.io.InterruptedIOException("cancelled"); },
                    url -> { throw new AssertionError("cancelled"); });
            org.junit.Assert.fail("should propagate interruption");
        } catch (java.io.InterruptedIOException expected) {
            assertEquals("cancelled", expected.getMessage());
        }
        Thread.currentThread().interrupt();
        try {
            AudioApi.getLyric(7, null, url -> { throw new AssertionError("cancelled"); },
                    url -> { throw new AssertionError("cancelled"); });
            org.junit.Assert.fail("should stop before any request");
        } catch (java.io.InterruptedIOException expected) {
            assertTrue(Thread.currentThread().isInterrupted());
        } finally {
            Thread.interrupted();
        }
    }
}
