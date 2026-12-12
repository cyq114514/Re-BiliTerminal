package com.RobinNotBad.BiliClient.util;

import com.RobinNotBad.BiliClient.model.DanmakuElem;
import com.RobinNotBad.BiliClient.model.DmSegMobileReply;
import com.RobinNotBad.BiliClient.model.VideoPoll;

import org.json.JSONException;

import java.util.ArrayList;
import java.util.List;

import java.io.ByteArrayInputStream;
import java.io.IOException;

/**
 * Protobuf 解析器
 * 用于解析 Bilibili 新版弹幕接口返回的 protobuf 数据
 */
public class ProtobufParser {

    /**
     * 单个字段的长度上限（1MB）：输入来自弹幕接口与本地磁盘缓存，伪造/损坏的数据
     * 把 length 写成接近 2^31-1 时，无上界的 new byte[length] 会直接 OOM（外层只
     * catch Exception，捕不到 OutOfMemoryError）。
     */
    private static final int MAX_FIELD_LENGTH = 1024 * 1024;

    /**读取长度前缀并校验：负值（varint 截断后符号位为 1）或超过剩余字节数都按数据损坏处理。*/
    private static int readLength(ByteArrayInputStream input) throws IOException {
        int length = readVarint(input);
        if (length < 0 || length > MAX_FIELD_LENGTH || length > input.available())
            throw new IOException("Invalid field length: " + length);
        return length;
    }

    /**
     * 解析弹幕分段响应
     *
     * @param data protobuf 格式的字节数据
     * @return 弹幕分段响应对象
     */
    public static DmSegMobileReply parseDmSegMobileReply(byte[] data) throws IOException {
        DmSegMobileReply reply = new DmSegMobileReply();
        ByteArrayInputStream input = new ByteArrayInputStream(data);

        while (input.available() > 0) {
            int tag = readVarint(input);
            int fieldNumber = tag >>> 3;
            int wireType = tag & 0x07;

            if (fieldNumber == 1 && wireType == 2) { // elems 字段
                int length = readLength(input);
                byte[] elemData = new byte[length];
                input.read(elemData);
                DanmakuElem elem = parseDanmakuElem(elemData);
                reply.elems.add(elem);
            } else {
                skipField(input, wireType);
            }
        }

        return reply;
    }

    /** DmWebViewReply.commandDms (9), separate from ordinary segmented danmaku. */
    public static List<VideoPoll> parseVideoPolls(byte[] data) throws IOException {
        List<VideoPoll> polls = new ArrayList<>();
        ByteArrayInputStream input = new ByteArrayInputStream(data);
        while (input.available() > 0) {
            int tag = readVarint(input);
            if (tag == (9 << 3 | 2)) {
                byte[] bytes = new byte[readLength(input)];
                if (bytes.length == 0) continue;
                if (input.read(bytes) != bytes.length) throw new IOException("Truncated command");
                ByteArrayInputStream command = new ByteArrayInputStream(bytes);
                String type = "";
                String extra = "";
                int progressMs = 0;
                while (command.available() > 0) {
                    int field = readVarint(command);
                    switch (field) {
                        case 34: type = readString(command); break; // 4: command
                        case 48: progressMs = readVarint(command); break; // 6: progress
                        case 74: extra = readString(command); break; // 9: extra
                        default: skipField(command, field & 7);
                    }
                }
                if ("#VOTE#".equals(type) && polls.size() < 100) {
                    try {
                        VideoPoll poll = VideoPoll.fromJson(progressMs, extra);
                        if (poll != null) polls.add(poll);
                    } catch (JSONException ignored) {
                        // One stale/malformed poll should not hide valid polls in the same part.
                    }
                }
            } else {
                skipField(input, tag & 7);
            }
        }
        return polls;
    }

    /**
     * 解析弹幕元素
     *
     * @param data protobuf 格式的字节数据
     * @return 弹幕元素对象
     */
    private static DanmakuElem parseDanmakuElem(byte[] data) throws IOException {
        DanmakuElem elem = new DanmakuElem();
        ByteArrayInputStream input = new ByteArrayInputStream(data);

        while (input.available() > 0) {
            int tag = readVarint(input);
            int fieldNumber = tag >>> 3;
            int wireType = tag & 0x07;

            switch (fieldNumber) {
                case 1: // id (int64)
                    if (wireType == 0)
                        elem.id = readVarint64(input);
                    break;
                case 2: // progress (int32)
                    if (wireType == 0)
                        elem.progress = readVarint(input);
                    break;
                case 3: // mode (int32)
                    if (wireType == 0)
                        elem.mode = readVarint(input);
                    break;
                case 4: // fontsize (int32)
                    if (wireType == 0)
                        elem.fontsize = readVarint(input);
                    break;
                case 5: // color (uint32)
                    if (wireType == 0)
                        elem.color = readVarint(input);
                    break;
                case 6: // midHash (string)
                    if (wireType == 2)
                        elem.midHash = readString(input);
                    break;
                case 7: // content (string)
                    if (wireType == 2)
                        elem.content = readString(input);
                    break;
                case 8: // ctime (int64)
                    if (wireType == 0)
                        elem.ctime = readVarint64(input);
                    break;
                case 9: // weight (int32)
                    if (wireType == 0)
                        elem.weight = readVarint(input);
                    break;
                case 10: // action (string)
                    if (wireType == 2)
                        elem.action = readString(input);
                    break;
                case 11: // pool (int32)
                    if (wireType == 0)
                        elem.pool = readVarint(input);
                    break;
                case 12: // idStr (string)
                    if (wireType == 2)
                        elem.idStr = readString(input);
                    break;
                case 13: // attr (int32)
                    if (wireType == 0)
                        elem.attr = readVarint(input);
                    break;
                case 14: // animation (string)
                    if (wireType == 2)
                        elem.animation = readString(input);
                    break;
                default:
                    skipField(input, wireType);
                    break;
            }
        }

        return elem;
    }

    /**
     * 读取变长整数（varint）
     */
    private static int readVarint(ByteArrayInputStream input) throws IOException {
        int result = 0;
        int shift = 0;
        int b;

        do {
            if (shift >= 32) {
                throw new IOException("Varint too long");
            }
            b = input.read();
            if (b == -1) {
                throw new IOException("Unexpected end of stream");
            }
            result |= (b & 0x7F) << shift;
            shift += 7;
        } while ((b & 0x80) != 0);

        return result;
    }

    /**
     * 读取 64 位变长整数
     */
    private static long readVarint64(ByteArrayInputStream input) throws IOException {
        long result = 0;
        int shift = 0;
        int b;

        do {
            if (shift >= 64) {
                throw new IOException("Varint too long");
            }
            b = input.read();
            if (b == -1) {
                throw new IOException("Unexpected end of stream");
            }
            result |= (long) (b & 0x7F) << shift;
            shift += 7;
        } while ((b & 0x80) != 0);

        return result;
    }

    /**
     * 读取字符串
     */
    private static String readString(ByteArrayInputStream input) throws IOException {
        int length = readLength(input);
        byte[] bytes = new byte[length];
        int bytesRead = length == 0 ? 0 : input.read(bytes);
        if (bytesRead != length) {
            throw new IOException("Unexpected end of stream");
        }
        return new String(bytes, CompatUtil.getCharsetUTF8());
    }

    /**
     * 跳过字段
     */
    private static void skipField(ByteArrayInputStream input, int wireType) throws IOException {
        switch (wireType) {
            case 0: // Varint
                readVarint64(input);
                break;
            case 1: // 64-bit
                input.skip(8);
                break;
            case 2: // Length-delimited
                int length = readLength(input);
                input.skip(length);
                break;
            case 5: // 32-bit
                input.skip(4);
                break;
            default:
                throw new IOException("Unknown wire type: " + wireType);
        }
    }
}
