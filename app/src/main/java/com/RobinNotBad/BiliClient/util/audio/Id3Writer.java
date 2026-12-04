package com.RobinNotBad.BiliClient.util.audio;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;

/**
 * 最小 ID3v2.3 写出器：只写导出 mp3 需要的 5 个帧。
 *
 * <p>为什么自己写：项目没有任何 ID3 依赖，而需求只要标题/作者/专辑/封面/歌词，
 * 这几个帧的结构是固定且简单的（每帧 header 10 字节 + 内容），引入一个标签库不划算。
 *
 * <p>编码口径：文本帧用 UTF-16 + BOM（encoding=1），中文不会变问号；
 * APIC 的 mime/描述必须用 ISO-8859-1（encoding=0），这是 ID3v2.3 的硬规定。
 *
 * <p>歌词用 USLT（纯文本，可带 LRC 时间轴）而不是 SYLT：目标用户是车载/本地播放器，
 * USLT 的兼容性最好，且播放器会把它当带时间轴的歌词显示。
 */
public final class Id3Writer {

    /** 单个文本帧的上限，防止异常大的歌词把标签撑到几 MB */
    private static final int MAX_TEXT_BYTES = 200 * 1024;

    private Id3Writer() {
    }

    /**
     * 生成完整 ID3v2.3 标签（含 10 字节头）。空字段会被跳过。
     *
     * @param cover 封面图片字节（PNG/JPEG 均可），可为 null
     * @param lyrics LRC 或纯文本歌词，可为 null
     */
    public static byte[] build(String title, String artist, String album, byte[] cover, String lyrics) {
        ByteArrayOutputStream frames = new ByteArrayOutputStream();
        writeTextFrame(frames, "TIT2", title);
        writeTextFrame(frames, "TPE1", artist);
        writeTextFrame(frames, "TALB", album);
        if (cover != null && cover.length > 0) writeApicFrame(frames, cover);
        if (lyrics != null && !lyrics.isEmpty()) writeUsltFrame(frames, lyrics);

        byte[] frameBytes = frames.toByteArray();
        ByteArrayOutputStream out = new ByteArrayOutputStream(frameBytes.length + 16);
        out.write(new byte[]{'I', 'D', '3', 3, 0, 0}, 0, 6);
        writeSyncSafe(out, frameBytes.length);
        out.write(frameBytes, 0, frameBytes.length);
        return out.toByteArray();
    }

    private static void writeTextFrame(ByteArrayOutputStream out, String id, String value) {
        if (value == null || value.isEmpty()) return;
        byte[] text = utf16le(value);
        if (text.length > MAX_TEXT_BYTES) {
            byte[] trimmed = new byte[MAX_TEXT_BYTES];
            System.arraycopy(text, 0, trimmed, 0, MAX_TEXT_BYTES);
            text = trimmed;
        }
        ByteArrayOutputStream body = new ByteArrayOutputStream(text.length + 1);
        body.write(1); // encoding: UTF-16 with BOM
        body.write(text, 0, text.length);
        writeFrame(out, id, body.toByteArray());
    }

    private static void writeApicFrame(ByteArrayOutputStream out, byte[] image) {
        String mime = isPng(image) ? "image/png" : "image/jpeg";
        ByteArrayOutputStream body = new ByteArrayOutputStream(image.length + 32);
        body.write(0); // encoding: ISO-8859-1（mime 与描述）
        writeAscii(body, mime);
        body.write(0); // mime 结束符
        body.write(3); // picture type: front cover
        body.write(0); // 空描述
        body.write(image, 0, image.length);
        writeFrame(out, "APIC", body.toByteArray());
    }

    private static void writeUsltFrame(ByteArrayOutputStream out, String lyrics) {
        byte[] text = utf16le(lyrics);
        if (text.length > MAX_TEXT_BYTES) {
            byte[] trimmed = new byte[MAX_TEXT_BYTES];
            System.arraycopy(text, 0, trimmed, 0, MAX_TEXT_BYTES);
            text = trimmed;
        }
        ByteArrayOutputStream body = new ByteArrayOutputStream(text.length + 8);
        body.write(1); // encoding: UTF-16 with BOM
        writeAscii(body, "chi"); // 语言
        body.write(0xFF);
        body.write(0xFE); // 内容描述：UTF-16 BOM
        body.write(0);
        body.write(0); // 描述结束（UTF-16 的 0x0000）
        body.write(text, 0, text.length);
        writeFrame(out, "USLT", body.toByteArray());
    }

    /** 帧头：4 字节 id + 4 字节 big-endian 长度（不含头）+ 2 字节 flags */
    private static void writeFrame(ByteArrayOutputStream out, String id, byte[] body) {
        out.write(id.getBytes(StandardCharsets.ISO_8859_1), 0, 4);
        out.write((body.length >>> 24) & 0xFF);
        out.write((body.length >>> 16) & 0xFF);
        out.write((body.length >>> 8) & 0xFF);
        out.write(body.length & 0xFF);
        out.write(0);
        out.write(0);
        out.write(body, 0, body.length);
    }

    /** ID3 头的长度字段是 4 个 7bit 字节（syncsafe） */
    private static void writeSyncSafe(ByteArrayOutputStream out, int size) {
        out.write((size >>> 21) & 0x7F);
        out.write((size >>> 14) & 0x7F);
        out.write((size >>> 7) & 0x7F);
        out.write(size & 0x7F);
    }

    /** UTF-16LE + BOM（FF FE），ID3 encoding=1 的标准写法 */
    private static byte[] utf16le(String value) {
        byte[] raw = value.getBytes(StandardCharsets.UTF_16LE);
        byte[] out = new byte[raw.length + 2];
        out[0] = (byte) 0xFF;
        out[1] = (byte) 0xFE;
        System.arraycopy(raw, 0, out, 2, raw.length);
        return out;
    }

    private static void writeAscii(ByteArrayOutputStream out, String value) {
        byte[] bytes = value.getBytes(StandardCharsets.ISO_8859_1);
        out.write(bytes, 0, bytes.length);
    }

    private static boolean isPng(byte[] data) {
        return data.length > 8
                && (data[0] & 0xFF) == 0x89 && data[1] == 'P' && data[2] == 'N' && data[3] == 'G';
    }
}
