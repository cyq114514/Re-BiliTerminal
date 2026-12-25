package com.RobinNotBad.BiliClient.api;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import com.RobinNotBad.BiliClient.model.KuwoAlbum;
import com.RobinNotBad.BiliClient.model.KuwoArtist;
import com.RobinNotBad.BiliClient.model.KuwoPlaylist;
import com.RobinNotBad.BiliClient.model.KuwoSong;
import com.RobinNotBad.BiliClient.model.VideoCard;

import org.json.JSONObject;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;

import java.util.Arrays;
import java.util.List;

/** 酷我接口字段解析单测（离线 fixture，结构取自真实接口返回）。 */
@RunWith(RobolectricTestRunner.class)
public class KuwoApiTest {

    @Test
    public void parsesSearchSongWithArtistsCoverAndQualities() throws Exception {
        JSONObject raw = new JSONObject("{\"MUSICRID\":\"MUSIC_228908\",\"SONGNAME\":\"晴天\",\"NAME\":\"晴天\","
                + "\"ARTIST\":\"周杰伦\",\"ARTISTID\":\"336\",\"allartistid\":\"336\","
                + "\"ALBUM\":\"叶惠美\",\"ALBUMID\":\"1293\",\"DURATION\":\"269\","
                + "\"web_albumpic_short\":\"120/55/84/1457166092.jpg\","
                + "\"web_artistpic_short\":\"120/40/64/2063938955.jpg\","
                + "\"N_MINFO\":\"level:bcms,bitrate:22000,format:mgg,size:22.11Mb;"
                + "level:ff,bitrate:2000,format:flac,size:52.83Mb;"
                + "level:p,bitrate:192,format:ogg,size:5.59Mb;"
                + "level:p,bitrate:300,format:ogg,size:9.85Mb;"
                + "level:h,bitrate:100,format:ogg,size:2.79Mb;"
                + "level:p,bitrate:320,format:mp3,size:10.29Mb;"
                + "level:s,bitrate:48,format:aac,size:1.57Mb;"
                + "level:h,bitrate:128,format:mp3,size:4.12Mb;"
                + "level:zply,bitrate:20900,format:mflac,size:178.32Mb;"
                + "level:zpga501,bitrate:20501,format:mflac,size:76.71Mb;"
                + "level:zpga201,bitrate:20201,format:mflac,size:29.72Mb;"
                + "level:zpga714,bitrate:24000,format:mgg,size:34.94Mb;"
                + "level:zp,bitrate:20000,format:zp,size:zpMb\"}");
        KuwoSong song = KuwoApi.parseSong(raw, " / ");
        assertNotNull(song);
        assertEquals(228908L, song.id);
        assertEquals("晴天", song.name);
        assertEquals("周杰伦", song.artist);
        assertEquals("叶惠美", song.album);
        assertEquals("1293", song.albumId);
        assertEquals(269, song.durationSec);
        assertEquals("https://img4.kuwo.cn/star/albumcover/300/55/84/1457166092.jpg", song.coverUrl);
        //未知码率 22000/20000 被忽略，剩 11 项（7 明文 + 4 加密可解密档）
        assertEquals(11, song.qualities.size());

        //播放选档：明文无损/320k/ogg/aac + 可解密的 mflac/mgg 档位，按音质与体积偏好排序
        assertEquals(Arrays.asList("2000.flac", "20201.mflac", "20501.mflac", "20900.mflac",
                "24000.mgg", "320.mp3", "300.ogg", "192.ogg", "128.mp3", "100.ogg", "48.aac"),
                KuwoApi.playableQualityKeys(song));

        KuwoSong.Quality flac = song.qualities.get(0);
        assertEquals(2000, flac.bitrate);
        assertEquals("flac", flac.format);
        assertEquals("无损 FLAC", flac.label);
        assertEquals((long) (52.83 * 1024 * 1024), flac.sizeBytes);
    }

    @Test
    public void parsesLowercaseDetailSongAndLyricFallbacks() throws Exception {
        JSONObject raw = new JSONObject("{\"musicrid\":\"228908\",\"name\":\"晴天\",\"artist\":\"周杰伦\","
                + "\"album\":\"叶惠美\",\"albumid\":1293,\"duration\":\"269\","
                + "\"albuminfo\":\"\",\"albumpic\":\"\",\"web_albumpic_short\":\"\","
                + "\"web_artistpic_short\":\"120/40/64/2063938955.jpg\","
                + "\"MINFO\":\"level:p,bitrate:320,format:mp3,size:10.29Mb\"}");
        KuwoSong song = KuwoApi.parseSong(raw, " / ");
        assertNotNull(song);
        assertEquals(228908L, song.id);
        assertEquals(269, song.durationSec);
        //专辑封面缺省时退回歌手头像
        assertEquals("https://img4.kuwo.cn/star/starheads/300/40/64/2063938955.jpg", song.coverUrl);
        assertEquals(Arrays.asList("320.mp3"), KuwoApi.playableQualityKeys(song));
    }

    @Test
    public void joinsMultipleArtistsAndDropsInvalidSongs() {
        JSONObject raw = new JSONObject();
        try {
            raw.put("MUSICRID", "MUSIC_1");
            raw.put("SONGNAME", "\"合唱曲\"");
            raw.put("ARTIST", "甲&乙");
            raw.put("FSONGNAME", "");
        } catch (Exception ignored) {
        }
        KuwoSong song = KuwoApi.parseSong(raw, " / ");
        assertNotNull(song);
        assertEquals("甲 / 乙", song.artist);
        assertEquals("合唱曲", song.name); //兼容个别字段带引号包裹的返回
        assertNull(KuwoApi.parseSong(new JSONObject(), " / "));
    }

    @Test
    public void parsesArtistAlbumAndPlaylistItems() throws Exception {
        KuwoArtist artist = KuwoApi.parseArtist(new JSONObject("{\"ARTISTID\":\"336\",\"ARTIST\":\"周杰伦\","
                + "\"AARTIST\":\"Jay Chou\",\"COUNTRY\":\"中国台湾\","
                + "\"PICPATH\":\"240/s4s56/58/291211030.jpg\",\"SONGNUM\":\"1705\",\"ALBUMNUM\":\"45\"}"));
        assertNotNull(artist);
        assertEquals(336L, artist.id);
        assertEquals("周杰伦", artist.name);
        assertEquals("Jay Chou", artist.alias);
        assertEquals("中国台湾", artist.region);
        assertEquals("https://img1.kuwo.cn/star/starheads/240/s4s56/58/291211030.jpg", artist.coverUrl);
        assertEquals(1705L, artist.songCount);
        assertEquals(45L, artist.albumCount);

        KuwoAlbum album = KuwoApi.parseAlbum(new JSONObject("{\"albumid\":\"1287\",\"id\":\"1287\","
                + "\"name\":\"范特西\",\"artist\":\"周杰伦\","
                + "\"hts_img\":\"https://img4.kuwo.cn/star/albumcover/240/s4s36/70/1529234453.jpg\","
                + "\"pub\":\"2001-09-14\",\"songnum\":\"10\"}"));
        assertNotNull(album);
        assertEquals("1287", album.id);
        assertEquals("范特西", album.name);
        assertEquals("2001-09-14", album.publishDate);
        assertEquals(10L, album.songCount);
        assertEquals("https://img4.kuwo.cn/star/albumcover/240/s4s36/70/1529234453.jpg", album.coverUrl);

        KuwoPlaylist playlist = KuwoApi.parsePlaylist(new JSONObject("{\"playlistid\":\"2867496601\","
                + "\"name\":\"周杰伦歌单\",\"nickname\":\"第一天\","
                + "\"pic\":\"http://img1.kwcdn.kuwo.cn/star/userpl2015/81/23/a_240.jpg\","
                + "\"songnum\":\"177\",\"playcnt\":\"5685507\"}"));
        assertNotNull(playlist);
        assertEquals("2867496601", playlist.id);
        assertEquals("周杰伦歌单", playlist.name);
        assertEquals("第一天", playlist.creator);
        assertEquals("https://img1.kwcdn.kuwo.cn/star/userpl2015/81/23/a_240.jpg", playlist.coverUrl);
        assertEquals(177L, playlist.songCount);
        assertEquals(5685507L, playlist.playCount);
    }

    @Test
    public void extractsPlaylistIdFromNumbersAndLinks() {
        assertEquals("3689581612", KuwoApi.extractPlaylistId("3689581612"));
        assertEquals("3689581612",
                KuwoApi.extractPlaylistId("https://www.kuwo.cn/playlist_detail/3689581612"));
        assertEquals("2736267853",
                KuwoApi.extractPlaylistId("https://m.kuwo.cn/h5app/playlist/2736267853?t=qqfriend"));
        assertEquals("", KuwoApi.extractPlaylistId("https://www.kuwo.cn/"));
        assertEquals("", KuwoApi.extractPlaylistId("不是链接"));
        assertEquals("", KuwoApi.extractPlaylistId(null));
    }

    @Test
    public void pictureAndSizeHelpersMatchUpstreamRules() {
        assertEquals("https://img4.kuwo.cn/star/albumcover/300/55/84/1457166092.jpg",
                KuwoApi.pictureUrl("120/55/84/1457166092.jpg", "albumcover"));
        assertEquals("", KuwoApi.pictureUrl("invalid", "starheads"));
        assertEquals("", KuwoApi.pictureUrl("", "starheads"));
        assertEquals((long) (21.93 * 1024 * 1024), KuwoApi.parseSize("21.93Mb"));
        assertEquals(512 * 1024L, KuwoApi.parseSize("512kb"));
        assertEquals(0L, KuwoApi.parseSize("nope"));
    }

    @Test
    public void convertsSongToAudioQueueCardForExistingListeningMode() {
        KuwoSong song = new KuwoSong();
        song.id = 228908L;
        song.name = "晴天";
        song.artist = "周杰伦";
        song.coverUrl = "https://img4.kuwo.cn/star/albumcover/300/a.jpg";
        song.durationSec = 269;
        KuwoSong.Quality q = new KuwoSong.Quality();
        q.bitrate = 320;
        q.format = "mp3";
        q.label = "320K MP3";
        song.qualities.add(q);
        VideoCard card = KuwoApi.toVideoCard(song);
        //复用现有听歌模式队列：type=audio 走 AudioPlayerService 音频分支，audioSource 标明酷我
        assertEquals("audio", card.type);
        assertEquals("kuwo", card.audioSource);
        assertEquals(228908L, card.aid);
        assertEquals(0L, card.cid);
        assertEquals("晴天", card.title);
        assertEquals("周杰伦", card.upName);
        assertEquals("https://img4.kuwo.cn/star/albumcover/300/a.jpg", card.cover);
        assertEquals(269, card.duration);
        assertEquals("320.mp3", card.audioQualities);
        assertEquals(Arrays.asList("320.mp3"), KuwoApi.parseQualityKeys(card.audioQualities));
    }

    @Test
    public void qualityKeysRoundTripAndEmptyFallsBackAtResolveTime() {
        List<String> keys = Arrays.asList("2000.flac", "320.mp3", "300.ogg");
        assertEquals("2000.flac,320.mp3,300.ogg", KuwoApi.joinQualityKeys(keys));
        assertEquals(keys, KuwoApi.parseQualityKeys(" 2000.flac , 320.mp3 ,, 300.ogg ,320.mp3 "));
        assertTrue(KuwoApi.parseQualityKeys(null).isEmpty());
        assertTrue(KuwoApi.parseQualityKeys("").isEmpty());

        KuwoSong bare = new KuwoSong();
        bare.id = 1;
        assertTrue(KuwoApi.playableQualityKeys(bare).isEmpty());
        VideoCard card = KuwoApi.toVideoCard(bare);
        assertEquals("", card.audioQualities); //空品质表 → 取流层运行时回落 320k/128k mp3
        assertEquals(1L, card.aid);
        assertEquals("kuwo", card.audioSource);
    }

    @Test
    public void qualityPreferenceReorderLabelsAndCardRoundTrip() {
        List<String> keys = Arrays.asList("2000.flac", "320.mp3", "128.mp3");
        assertEquals(keys, KuwoApi.orderQualityKeys(keys, ""));
        assertEquals(Arrays.asList("320.mp3", "2000.flac", "128.mp3"),
                KuwoApi.orderQualityKeys(keys, "320.mp3"));
        // 本曲没有的偏好音质不会插入，也不会丢失任何可用档
        assertEquals(keys, KuwoApi.orderQualityKeys(keys, "300.ogg"));
        assertEquals(keys, KuwoApi.availableQualityKeys("2000.flac,320.mp3,128.mp3"));
        assertEquals(Arrays.asList("320.mp3", "128.mp3"), KuwoApi.availableQualityKeys(""));
        assertEquals("320K MP3", KuwoApi.qualityLabel("320.mp3"));
        assertEquals("无损 FLAC", KuwoApi.qualityLabel("2000.flac"));
        assertEquals("100K OGG", KuwoApi.qualityLabel("100.ogg"));
        assertEquals("臻品全景声", KuwoApi.qualityLabel("20201.mflac"));
        assertEquals("自动", KuwoApi.qualityLabel(""));
        assertEquals("unknown", KuwoApi.qualityLabel("unknown"));
        assertTrue(KuwoApi.isEncryptedQualityKey("20201.mflac"));
        assertTrue(KuwoApi.isEncryptedQualityKey("24000.mgg"));
        assertFalse(KuwoApi.isEncryptedQualityKey("2000.flac"));
        assertFalse(KuwoApi.isEncryptedQualityKey(""));
        assertEquals("flac", KuwoApi.decryptedExtension("mflac"));
        assertEquals("ogg", KuwoApi.decryptedExtension("mgg"));
        assertEquals("mp3", KuwoApi.decryptedExtension("mp3"));

        VideoCard card = new VideoCard();
        card.aid = 228908L;
        card.type = "audio";
        card.audioSource = "kuwo";
        card.title = "晴天";
        card.upName = "周杰伦";
        card.cover = "https://img4.kuwo.cn/star/albumcover/300/a.jpg";
        card.duration = 269;
        card.audioQualities = "2000.flac,320.mp3";
        KuwoSong restored = KuwoApi.toKuwoSong(card);
        assertNotNull(restored);
        assertEquals(228908L, restored.id);
        assertEquals("晴天", restored.name);
        assertEquals("周杰伦", restored.artist);
        assertEquals(269, restored.durationSec);
        assertEquals("https://img4.kuwo.cn/star/albumcover/300/a.jpg", restored.coverUrl);
        assertEquals(2, restored.qualities.size());
        assertEquals(2000, restored.qualities.get(0).bitrate);
        assertEquals("flac", restored.qualities.get(0).format);
        assertEquals("无损 FLAC", restored.qualities.get(0).label);
        assertEquals("320.mp3", restored.qualities.get(1).key());
    }

    @Test
    public void preferredQualityDefaultsTo320AndRespectsManualChoice() {
        android.content.Context context =
                androidx.test.core.app.ApplicationProvider.getApplicationContext();
        android.content.SharedPreferences prefs = context.getSharedPreferences(
                "kuwo_quality_test", android.content.Context.MODE_PRIVATE);
        prefs.edit().clear().commit();
        android.content.SharedPreferences previous =
                com.RobinNotBad.BiliClient.util.SharedPreferencesUtil.sharedPreferences;
        com.RobinNotBad.BiliClient.util.SharedPreferencesUtil.sharedPreferences = prefs;
        try {
            String all = "2000.flac,320.mp3,128.mp3";
            // 未手动选择时默认 320K MP3（即使列表里有无损 FLAC）
            assertEquals("", KuwoApi.getPreferredQuality());
            assertEquals("320.mp3", KuwoApi.preferredQualityKey(all));
            assertEquals("320K MP3", KuwoApi.effectiveQualityLabel(all));
            assertEquals(Arrays.asList("320.mp3", "2000.flac", "128.mp3"),
                    KuwoApi.orderQualityKeys(KuwoApi.availableQualityKeys(all),
                            KuwoApi.preferredQualityKey(all)));

            // 手动选择后优先按所选档，本曲没有所选档时才回落
            KuwoApi.setPreferredQuality("128.mp3");
            assertEquals("128.mp3", KuwoApi.getPreferredQuality());
            assertEquals("128.mp3", KuwoApi.preferredQualityKey(all));
            assertEquals("128K MP3", KuwoApi.effectiveQualityLabel(all));
            assertEquals("2000.flac", KuwoApi.preferredQualityKey("2000.flac"));
            assertEquals("128.mp3", KuwoApi.preferredQualityKey(""));

            // 清掉手动选择恢复默认 320K；没有 320 档时取排序第一
            KuwoApi.setPreferredQuality("");
            assertEquals("320.mp3", KuwoApi.preferredQualityKey(all));
            assertEquals("2000.flac", KuwoApi.preferredQualityKey("2000.flac,128.mp3"));
        } finally {
            KuwoApi.setPreferredQuality("");
            com.RobinNotBad.BiliClient.util.SharedPreferencesUtil.sharedPreferences = previous;
        }
    }

    @Test
    public void lyricElrcCacheKeepsRecentEightAndRejectsEmpty() {
        KuwoApi.clearLyricElrcCache();
        assertEquals(null, KuwoApi.peekLyricElrc(1L));
        KuwoApi.rememberLyricElrc(1L, "");
        assertEquals(null, KuwoApi.peekLyricElrc(1L)); // 空结果不缓存

        for (long rid = 1; rid <= 10; rid++) KuwoApi.rememberLyricElrc(rid, "lrc-" + rid);
        // 8 条上限：最老的 1、2 被淘汰，3~10 命中
        assertEquals(null, KuwoApi.peekLyricElrc(1L));
        assertEquals(null, KuwoApi.peekLyricElrc(2L));
        assertEquals("lrc-3", KuwoApi.peekLyricElrc(3L));
        assertEquals("lrc-10", KuwoApi.peekLyricElrc(10L));
        // 访问 3 后更新其新近度，再插第 11 个时淘汰的是 4
        KuwoApi.rememberLyricElrc(11L, "lrc-11");
        assertEquals("lrc-3", KuwoApi.peekLyricElrc(3L));
        KuwoApi.clearLyricElrcCache();
        assertEquals(null, KuwoApi.peekLyricElrc(10L));
    }
}
