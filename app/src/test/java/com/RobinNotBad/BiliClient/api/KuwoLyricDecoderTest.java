package com.RobinNotBad.BiliClient.api;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.io.ByteArrayOutputStream;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.zip.Deflater;

import okio.ByteString;

/** 酷我歌词响应体解码单测：zlib + Base64 + XOR + GB18030 + 逐字/译文对齐。 */
public class KuwoLyricDecoderTest {

    private static final Charset GB18030 = Charset.forName("GB18030");
    private static final byte[] XOR_KEY = "yeelion".getBytes(StandardCharsets.US_ASCII);

    /** 构造与 newlyric.kuwo.cn 相同结构的响应体。 */
    private static byte[] buildResponse(String lyricText, boolean lrcx) {
        byte[] payload;
        if (lrcx) {
            byte[] text = lyricText.getBytes(GB18030);
            byte[] xored = new byte[text.length];
            for (int i = 0; i < text.length; i++) {
                xored[i] = (byte) (text[i] ^ XOR_KEY[i % XOR_KEY.length]);
            }
            payload = ByteString.of(xored).base64().getBytes(StandardCharsets.US_ASCII);
        } else {
            payload = lyricText.getBytes(GB18030);
        }
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try {
            String header = "tp=content\r\npath=3263312376\r\nscore=5\r\nprovider=a\r\n"
                    + "lrc_length=" + payload.length + "\r\n" + (lrcx ? "lrcx=1\r\n" : "") + "\r\n";
            out.write(header.getBytes(StandardCharsets.US_ASCII));
            Deflater deflater = new Deflater();
            deflater.setInput(payload);
            deflater.finish();
            byte[] buf = new byte[1024];
            while (!deflater.finished()) {
                int n = deflater.deflate(buf);
                out.write(buf, 0, n);
            }
            deflater.end();
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
        return out.toByteArray();
    }

    @Test
    public void decodesEnhancedLyricAndAlignsShiftedTranslation() {
        String raw = "[kuwo:127]\n"
                + "[ver:v1.0]\n"
                + "[ti:Test]\n"
                + "[00:00.000]<500,-500>First <1000,0>line\n"
                + "[00:01.000]<0,0>第一行\n"
                + "[00:01.000]<500,-500>Second <1000,0>line\n"
                + "[00:02.000]<0,0>第二行\n"
                + "[00:02.000]";
        String lrc = KuwoLyricDecoder.decodeToLrc(buildResponse(raw, true));
        assertEquals("[ver:v1.0]\n[ti:Test]\n"
                + "[00:00.000]First line\n"
                + "[00:00.000]第一行\n"
                + "[00:01.000]Second line\n"
                + "[00:01.000]第二行\n"
                + "[00:02.000]", lrc);
    }

    @Test
    public void decodesPlainLyricAndNormalizesShortMillis() {
        String raw = "[ti:Plain]\n[00:00.00]Hello\n[00:01.50]World";
        String lrc = KuwoLyricDecoder.decodeToLrc(buildResponse(raw, false));
        assertEquals("[ti:Plain]\n[00:00.000]Hello\n[00:01.500]World", lrc);
    }

    @Test
    public void rejectsNonLyricBodies() {
        assertEquals("", KuwoLyricDecoder.decodeToLrc(null));
        assertEquals("", KuwoLyricDecoder.decodeToLrc("{\"code\":200}".getBytes(StandardCharsets.UTF_8)));
        assertEquals("", KuwoLyricDecoder.decodeToLrc("tp=content\r\n\r\nnot-zlib".getBytes(StandardCharsets.US_ASCII)));
    }

    @Test
    public void timeToSecondsHandlesMinutesSecondsAndMillis() {
        assertEquals(0.0, KuwoLyricDecoder.timeToSeconds("nope"), 0.0001);
        assertEquals(65.5, KuwoLyricDecoder.timeToSeconds("01:05.500"), 0.0001);
        assertEquals(12.34, KuwoLyricDecoder.timeToSeconds("00:12.34"), 0.0001);
        assertTrue(KuwoLyricDecoder.timeToSeconds("10:00") == 600.0);
    }

    @Test
    public void decodesElrcWithWordTimingsAndAlignedTranslations() {
        String raw = "[ti:Test]\n"
                + "[00:00.000]<500,-500>First <1000,0>line\n"
                + "[00:01.000]<0,0>第一行\n"
                + "[00:01.000]<500,-500>Second <1000,0>line\n"
                + "[00:02.000]<0,0>第二行\n"
                + "[00:02.000]";
        String elrc = KuwoLyricDecoder.decodeToElrc(buildResponse(raw, true));
        assertEquals("[ti:Test]\n"
                + "[00:00.000]<00:00.000>First <00:00.500>line<00:01.000>\n"
                + "[00:00.000]第一行\n"
                + "[00:01.000]<00:01.000>Second <00:01.500>line<00:02.000>\n"
                + "[00:01.000]第二行\n"
                + "[00:02.000]", elrc);

        // ELRC 交给 LrcParser.parseElrc 能还原行文本与逐字区间
        java.util.List<com.RobinNotBad.BiliClient.util.music.LrcParser.WordLine> lines =
                com.RobinNotBad.BiliClient.util.music.LrcParser.parseElrc(elrc);
        // 末尾空行时间标记不进入播放器歌词行（与 LrcParser.parse 一致）
        assertEquals(4, lines.size());
        assertEquals(1000L, lines.get(3).timeMs);
        assertEquals("第二行", lines.get(3).text);
        assertTrue(lines.get(0).hasWordTiming);
        assertEquals("First line", lines.get(0).text);
        assertEquals(2, lines.get(0).words.size());
        assertEquals(0L, lines.get(0).words.get(0).startMs);
        assertEquals(500L, lines.get(0).words.get(0).endMs);
        assertEquals("First ", lines.get(0).words.get(0).text);
        assertEquals(500L, lines.get(0).words.get(1).startMs);
        assertEquals(1000L, lines.get(0).words.get(1).endMs);
        assertEquals("line", lines.get(0).words.get(1).text);
        assertEquals(0L, lines.get(1).timeMs); // 译文对齐到上一句原文时间
        assertEquals("第一行", lines.get(1).text);
        assertEquals(false, lines.get(1).hasWordTiming);
    }

    @Test
    public void elrcKeepsPlainRowsWithoutFakeWordTagsAndRejectsBadBody() {
        String raw = "[00:00.00]Hello\n[00:01.000]<500,-500,0>He <1000,0,0>llo";
        String elrc = KuwoLyricDecoder.decodeToElrc(buildResponse(raw, true));
        assertEquals("[00:00.000]Hello\n[00:01.000]<00:01.000>He <00:01.500>llo<00:02.000>", elrc);
        assertEquals("", KuwoLyricDecoder.decodeToElrc(null));
        assertEquals("", KuwoLyricDecoder.decodeToElrc("not lyric".getBytes(StandardCharsets.UTF_8)));
    }
}
