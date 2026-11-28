package com.RobinNotBad.BiliClient.source.play;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/**
 * HLS 播放列表解析的 JVM 断言（纯逻辑，不联网）。
 *
 * <p>下载器最容易出错的地方全在解析：把 master 的 variant 当成分片下、漏掉
 * {@code EXT-X-KEY} 导致"文件大小对但播不出来"、把 fMP4 的 init 段丢了、
 * 或者对 SAMPLE-AES/字节区间分片假装支持。这里逐条钉住。
 */
public class HlsDownloaderTest {

    private static final String BASE = "https://cdn.example.com/v/";

    @Test
    public void parsesSimplePlaylist() {
        String body = "#EXTM3U\n"
                + "#EXT-X-VERSION:3\n"
                + "#EXT-X-TARGETDURATION:6\n"
                + "#EXTINF:6.0,\n" + BASE + "seg0.ts\n"
                + "#EXTINF:6.0,\n" + BASE + "seg1.ts\n"
                + "#EXTINF:3.2,\n" + BASE + "seg2.ts\n"
                + "#EXT-X-ENDLIST\n";
        HlsDownloader.Playlist playlist = HlsDownloader.parse(body);
        assertNull("media 播放列表不该有 variant", playlist.variantUrl);
        assertEquals(3, playlist.segments.size());
        assertEquals(BASE + "seg0.ts", playlist.segments.get(0));
        assertEquals(BASE + "seg2.ts", playlist.segments.get(2));
        assertEquals(3, playlist.keys.size());
        assertNull("未加密时每个分片的 key 都应为空", playlist.keys.get(0));
        assertFalse(playlist.unsupported);
    }

    @Test
    public void masterPlaylistPicksHighestBandwidth() {
        String body = "#EXTM3U\n"
                + "#EXT-X-STREAM-INF:BANDWIDTH=800000,RESOLUTION=640x360\n" + BASE + "low/index.m3u8\n"
                + "#EXT-X-STREAM-INF:BANDWIDTH=2400000,RESOLUTION=1280x720\n" + BASE + "high/index.m3u8\n";
        HlsDownloader.Playlist playlist = HlsDownloader.parse(body);
        assertEquals("媒体地址不能进分片列表", 0, playlist.segments.size());
        assertEquals(BASE + "high/index.m3u8", playlist.variantUrl);
    }

    @Test
    public void aes128KeyAndIvAreBoundToSegments() {
        String body = "#EXTM3U\n"
                + "#EXT-X-KEY:METHOD=AES-128,URI=\"" + BASE + "key.bin\",IV=0x0123456789ABCDEF0123456789ABCDEF\n"
                + "#EXTINF:6.0,\n" + BASE + "s0.ts\n"
                + "#EXTINF:6.0,\n" + BASE + "s1.ts\n"
                + "#EXT-X-KEY:METHOD=NONE\n"
                + "#EXTINF:6.0,\n" + BASE + "s2.ts\n";
        HlsDownloader.Playlist playlist = HlsDownloader.parse(body);
        assertEquals(3, playlist.segments.size());

        HlsDownloader.Key key = playlist.keys.get(0);
        assertNotNull(key);
        assertTrue(key.aes128);
        assertEquals(BASE + "key.bin", key.uri);
        assertEquals(16, key.iv.length);
        assertEquals(0x01, key.iv[0] & 0xFF);
        assertEquals(0xEF, key.iv[15] & 0xFF);
        assertNotNull("第二条分片仍属于同一个 key", playlist.keys.get(1));
        assertNull("METHOD=NONE 之后的第三个分片必须回到明文", playlist.keys.get(2));
    }

    @Test
    public void fmp4InitSegmentIsCaptured() {
        String body = "#EXTM3U\n"
                + "#EXT-X-MAP:URI=\"" + BASE + "init.mp4\"\n"
                + "#EXT-X-KEY:METHOD=AES-128,URI=\"" + BASE + "k.bin\"\n"
                + "#EXTINF:4.0,\n" + BASE + "p0.m4s\n";
        HlsDownloader.Playlist playlist = HlsDownloader.parse(body);
        assertEquals(BASE + "init.mp4", playlist.initUrl);
        assertNotNull("init 段同样要按当前 key 解密", playlist.initKey);
        assertEquals(1, playlist.segments.size());
    }

    @Test
    public void sampleAesIsRejectedInsteadOfFakingSuccess() {
        String body = "#EXTM3U\n"
                + "#EXT-X-KEY:METHOD=SAMPLE-AES,URI=\"" + BASE + "k.bin\"\n"
                + "#EXTINF:6.0,\n" + BASE + "s0.ts\n";
        HlsDownloader.Playlist playlist = HlsDownloader.parse(body);
        assertTrue(playlist.unsupported);
        assertEquals("SAMPLE-AES", playlist.reason);
    }

    @Test
    public void byteRangeIsRejected() {
        String body = "#EXTM3U\n"
                + "#EXTINF:6.0,\n"
                + "#EXT-X-BYTERANGE:1000@0\n" + BASE + "single.ts\n";
        HlsDownloader.Playlist playlist = HlsDownloader.parse(body);
        assertTrue(playlist.unsupported);
        assertEquals("EXT-X-BYTERANGE", playlist.reason);
    }

    @Test
    public void aes128DecryptRestoresPlainSegment() throws Exception {
        byte[] key = new byte[16];
        java.util.Arrays.fill(key, (byte) 7);
        byte[] iv = new byte[16];
        java.util.Arrays.fill(iv, (byte) 9);
        byte[] plain = "hls-segment-payload-0123456789".getBytes("UTF-8");

        javax.crypto.Cipher cipher = javax.crypto.Cipher.getInstance("AES/CBC/PKCS5Padding");
        cipher.init(javax.crypto.Cipher.ENCRYPT_MODE,
                new javax.crypto.spec.SecretKeySpec(key, "AES"),
                new javax.crypto.spec.IvParameterSpec(iv));
        byte[] encrypted = cipher.doFinal(plain);

        byte[] restored = HlsDownloader.decryptWithKey(encrypted, key, iv);
        org.junit.Assert.assertArrayEquals("解密必须还原原始分片（否则文件大小对但播不出来）",
                plain, restored);
    }

    @Test
    public void sequenceIvIsBigEndian() {
        byte[] iv = HlsDownloader.sequenceIv(258);
        assertEquals(16, iv.length);
        assertEquals(1, iv[14] & 0xFF);
        assertEquals(2, iv[15] & 0xFF);
        assertEquals(0, iv[0] & 0xFF);
    }

    @Test
    public void relativeSegmentsAreResolvedAgainstPlaylistUrl() {
        //真机踩过的坑：分片写成相对路径 0000000.ts，直接当 URL 会被 UrlGuard 丢掉，
        //表现为「播放列表里没有可用分片」（2026-11-29 00:10 日志）
        String body = "#EXTM3U\n"
                + "#EXT-X-VERSION:3\n"
                + "#EXT-X-KEY:METHOD=AES-128,URI=\"key.bin\"\n"
                + "#EXTINF:3.68,\n0000000.ts\n"
                + "#EXTINF:3.68,\n0000001.ts\n";
        HlsDownloader.Playlist playlist = HlsDownloader.parsePlaylist(body,
                "https://cdn.example.com/v/index.m3u8");
        assertEquals(2, playlist.segments.size());
        assertEquals("https://cdn.example.com/v/0000000.ts", playlist.segments.get(0));
        assertEquals("https://cdn.example.com/v/0000001.ts", playlist.segments.get(1));
        assertEquals("https://cdn.example.com/v/key.bin", playlist.keys.get(0).uri);
    }

    @Test
    public void variantWithEmbeddedAudioIsPreferred() {
        //高码率纯视频 + 低码率带音频：必须选带音频那条，否则下出来就是「有画面没声音」
        String body = "#EXTM3U\n"
                + "#EXT-X-STREAM-INF:BANDWIDTH=4000000,CODECS=\"avc1.640028\"\n" + BASE + "video-only.m3u8\n"
                + "#EXT-X-STREAM-INF:BANDWIDTH=1200000,CODECS=\"avc1.4d401f,mp4a.40.2\"\n" + BASE + "av.m3u8\n";
        HlsDownloader.Playlist playlist = HlsDownloader.parsePlaylist(body, BASE + "master.m3u8");
        assertEquals(BASE + "av.m3u8", playlist.variantUrl);
        assertNull("自带音频的变体不该再挂外部音频组", playlist.variantAudioGroup);
    }

    @Test
    public void separateAudioGroupIsCaptured() {
        String body = "#EXTM3U\n"
                + "#EXT-X-MEDIA:TYPE=AUDIO,GROUP-ID=\"aud\",NAME=\"中文\",DEFAULT=YES,URI=\"audio/main.m3u8\"\n"
                + "#EXT-X-STREAM-INF:BANDWIDTH=3000000,CODECS=\"avc1.640028\",AUDIO=\"aud\"\n" + BASE + "video.m3u8\n";
        HlsDownloader.Playlist playlist = HlsDownloader.parsePlaylist(body, BASE + "master.m3u8");
        assertEquals(BASE + "video.m3u8", playlist.variantUrl);
        assertEquals("aud", playlist.variantAudioGroup);
        assertEquals(BASE + "audio/main.m3u8", playlist.audioGroups.get("aud"));
    }

    @Test
    public void masterVariantRelativePathIsResolved() {
        String body = "#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=1000000\nhigh/index.m3u8\n";
        HlsDownloader.Playlist playlist = HlsDownloader.parsePlaylist(body,
                "https://cdn.example.com/v/master.m3u8");
        assertEquals("https://cdn.example.com/v/high/index.m3u8", playlist.variantUrl);
    }

    @Test
    public void detectsMpegTsContainer() throws Exception {
        //拼接产物是不是 TS 决定要不要 remux；只有 188 字节对齐的 0x47 才算
        java.io.File ts = java.io.File.createTempFile("hls", ".ts");
        byte[] buf = new byte[376];
        buf[0] = 0x47;
        buf[188] = 0x47;
        try (java.io.FileOutputStream out = new java.io.FileOutputStream(ts)) {
            out.write(buf);
        }
        assertTrue(HlsDownloader.isMpegTs(ts));
        ts.delete();

        java.io.File mp4 = java.io.File.createTempFile("hls", ".mp4");
        try (java.io.FileOutputStream out = new java.io.FileOutputStream(mp4)) {
            out.write(new byte[]{0, 0, 0, 0x18, 'f', 't', 'y', 'p'});
        }
        assertFalse(HlsDownloader.isMpegTs(mp4));
        mp4.delete();
    }

    @Test
    public void unsafeSegmentsAreDropped() {
        String body = "#EXTM3U\n"
                + "#EXTINF:6.0,\nhttp://127.0.0.1/seg0.ts\n"
                + "#EXTINF:6.0,\n" + BASE + "seg1.ts\n";
        HlsDownloader.Playlist playlist = HlsDownloader.parse(body);
        assertEquals("本机/内网地址必须被丢掉，不能下载", 1, playlist.segments.size());
        assertEquals(BASE + "seg1.ts", playlist.segments.get(0));
    }
}
