package com.RobinNotBad.BiliClient.util;

import android.util.Xml;

import org.xmlpull.v1.XmlPullParser;
import org.xmlpull.v1.XmlPullParserException;

import java.io.BufferedInputStream;
import java.io.EOFException;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.zip.DataFormatException;
import java.util.zip.GZIPInputStream;
import java.util.zip.Inflater;

/** 有界流式解码旧弹幕 XML，仅在完整验证后提交同目录临时文件。 */
public final class LegacyDanmakuXml {
    private static final long MAX_WIRE_BYTES = 8L * 1024 * 1024;
    private static final long MAX_XML_BYTES = 16L * 1024 * 1024;
    private static final int BUFFER = 8 * 1024;
    private static final int HEADER = 4096;

    public interface Current { boolean stillCurrent(); }

    private LegacyDanmakuXml() {}

    public static boolean write(InputStream body, long declaredLength, File target, Current current)
            throws IOException {
        return write(body, declaredLength, target, current, MAX_WIRE_BYTES, MAX_XML_BYTES);
    }

    public static boolean writeOutsideAudioCache(InputStream body, long declaredLength, File target,
                                                  Current current, AudioCacheWriteBoundary boundary)
            throws IOException {
        return writeOutsideAudioCache(body, declaredLength,
                boundary == null ? null : boundary.bind(target), current);
    }

    public static boolean writeOutsideAudioCache(InputStream body, long declaredLength,
                                                  AudioCacheWriteBoundary.BoundFile bound,
                                                  Current current) throws IOException {
        return bound != null && bound.current() && write(body, declaredLength,
                bound.target(), current, MAX_WIRE_BYTES, MAX_XML_BYTES, bound);
    }

    static boolean write(InputStream body, long declaredLength, File target, Current current,
                         long wireLimit, long xmlLimit) throws IOException {
        return write(body, declaredLength, target, current, wireLimit, xmlLimit, null);
    }

    private static boolean write(InputStream body, long declaredLength, File target, Current current,
                                 long wireLimit, long xmlLimit, AudioCacheWriteBoundary.BoundFile bound)
            throws IOException {
        if (!current.stillCurrent()) return false;
        if (declaredLength > wireLimit) throw new IOException("弹幕响应超过限制");
        if (bound != null && !bound.current()) return false;
        File temporary = bound == null
                ? File.createTempFile("danmaku-", ".part", target.getAbsoluteFile().getParentFile())
                : bound.createStage("danmaku-");
        try {
            BufferedInputStream input = new BufferedInputStream(new WireLimit(body, wireLimit), BUFFER);
            input.mark(HEADER);
            int first = input.read();
            int second = input.read();
            input.reset();
            if (bound != null && !bound.mayUseStage(temporary)) return false;
            try (OutputStream output = new FileOutputStream(temporary)) {
                if (first == 0x1f && second == 0x8b) {
                    try (InputStream decompressed = new GZIPInputStream(input, BUFFER)) {
                        copy(decompressed, output, xmlLimit, current);
                    }
                } else if (isPlainXml(input, first, second)) {
                    copy(input, output, xmlLimit, current);
                } else {
                    boolean zlib = first >= 0 && second >= 0 && (first & 15) == 8
                            && (first >>> 4) <= 7 && ((first << 8) + second) % 31 == 0;
                    inflate(input, output, xmlLimit, !zlib, current);
                }
            }
            if (!current.stillCurrent()) return false;
            if (bound != null && !bound.mayUseStage(temporary)) return false;
            validateXml(temporary, current);
            if (!current.stillCurrent()) return false;
            // Android 同目录 rename 原子替换；不提前删除旧文件。
            if (bound != null) {
                if (!bound.mayUseStage(temporary)) return false;
                if (!current.stillCurrent()) return false;
            }
            if (!temporary.renameTo(bound == null ? target : bound.target())) throw new IOException("无法提交旧弹幕文件");
            if (bound != null) temporary = null; // no cleanup by name after a successful rename
            return true;
        } catch (StaleGeneration e) {
            return false;
        } finally {
            if (temporary != null && (bound == null || bound.mayUseStage(temporary))) temporary.delete();
        }
    }

    private static boolean isPlainXml(BufferedInputStream input, int first, int second) throws IOException {
        if ((first == 0xfe && second == 0xff) || (first == 0xff && second == 0xfe)) return true;
        input.mark(HEADER);
        try {
            int next = input.read();
            if (next == 0xef && input.read() == 0xbb && input.read() == 0xbf) next = input.read();
            for (int i = 0; i < HEADER - 8; i++) {
                if (next == '<') {
                    int marker = input.read();
                    if (marker == 'i') {
                        int afterRoot = input.read();
                        return afterRoot == '>' || afterRoot == '/' || afterRoot == ' '
                                || afterRoot == '\r' || afterRoot == '\n' || afterRoot == '\t';
                    }
                    if (marker == '?') return input.read() == 'x' && input.read() == 'm' && input.read() == 'l';
                    if (marker == '!') return input.read() == '-' && input.read() == '-';
                    return false;
                }
                if (next != ' ' && next != '\t' && next != '\r' && next != '\n') return false;
                next = input.read();
            }
            return false;
        } finally {
            input.reset();
        }
    }

    private static void copy(InputStream input, OutputStream output, long limit, Current current)
            throws IOException {
        byte[] bytes = new byte[BUFFER];
        long total = 0;
        while (true) {
            checkCurrent(current);
            int count = input.read(bytes);
            if (count < 0) return;
            total = writeBounded(output, bytes, count, total, limit);
        }
    }

    private static void inflate(InputStream input, OutputStream output, long limit, boolean raw,
                                Current current) throws IOException {
        Inflater inflater = new Inflater(raw);
        byte[] compressed = new byte[BUFFER];
        byte[] decoded = new byte[BUFFER];
        long total = 0;
        try {
            while (!inflater.finished()) {
                checkCurrent(current);
                if (inflater.needsInput()) {
                    int count = input.read(compressed);
                    if (count < 0) throw new EOFException("弹幕压缩流截断");
                    inflater.setInput(compressed, 0, count);
                }
                int count = inflater.inflate(decoded);
                total = writeBounded(output, decoded, count, total, limit);
                if (count == 0 && !inflater.finished() && !inflater.needsInput()) {
                    throw new IOException("无法解压旧弹幕");
                }
            }
            if (inflater.getRemaining() != 0 || input.read() != -1) {
                throw new IOException("弹幕压缩流有多余数据");
            }
        } catch (DataFormatException e) {
            throw new IOException("弹幕压缩流无效", e);
        } finally {
            inflater.end();
        }
    }

    private static long writeBounded(OutputStream output, byte[] bytes, int count, long total, long limit)
            throws IOException {
        if (count > limit - total) throw new IOException("解压后的弹幕超过限制");
        output.write(bytes, 0, count);
        return total + count;
    }

    private static void validateXml(File temporary, Current current) throws IOException {
        try (InputStream input = new FileInputStream(temporary)) {
            XmlPullParser parser = Xml.newPullParser();
            parser.setInput(input, null);
            boolean rootSeen = false;
            for (int token; (token = parser.nextToken()) != XmlPullParser.END_DOCUMENT;) {
                checkCurrent(current);
                if (token == XmlPullParser.DOCDECL) throw new IOException("弹幕不允许文档类型声明");
                if (token == XmlPullParser.START_TAG && parser.getDepth() == 1) {
                    if (rootSeen || !"i".equals(parser.getName())) throw new IOException("无效弹幕 XML");
                    rootSeen = true;
                }
            }
            if (!rootSeen) throw new IOException("空弹幕 XML");
        } catch (XmlPullParserException e) {
            throw new IOException("弹幕 XML 不完整", e);
        }
    }

    private static void checkCurrent(Current current) throws IOException {
        if (!current.stillCurrent()) throw new StaleGeneration();
    }

    private static final class StaleGeneration extends IOException {}

    private static final class WireLimit extends FilterInputStream {
        private long remaining;
        WireLimit(InputStream stream, long limit) {
            super(stream);
            remaining = limit;
        }

        @Override public int read() throws IOException {
            if (remaining == 0) return endOrThrow();
            int b = in.read();
            if (b >= 0) remaining--;
            return b;
        }

        @Override public int read(byte[] bytes, int offset, int count) throws IOException {
            if (count == 0) return 0;
            if (remaining == 0) return endOrThrow();
            int read = in.read(bytes, offset, (int) Math.min(count, remaining));
            if (read > 0) remaining -= read;
            return read;
        }

        private int endOrThrow() throws IOException {
            if (in.read() >= 0) throw new IOException("弹幕响应超过限制");
            return -1;
        }
    }
}
