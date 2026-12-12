package com.RobinNotBad.BiliClient.source.play;

import java.io.ByteArrayOutputStream;
import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InterruptedIOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;

import okhttp3.ResponseBody;

/** 从读入端执行上限；不能等 body.bytes() 先把未知长度响应完整分配到内存。 */
final class HlsPayload {
    static final int MAX_PLAYLIST = 2 * 1024 * 1024;
    private static final byte[] CRLF = {13, 10};

    interface Stop { boolean requested(); }

    private HlsPayload() {}

    static InputStream bounded(ResponseBody body, long limit) throws IOException {
        return bounded(body.byteStream(), body.contentLength(), limit);
    }

    static InputStream bounded(InputStream in, long declaredLength, long limit) throws IOException {
        if (limit < 0 || declaredLength > limit) throw new IOException("HLS 响应超出大小限制");
        return new FilterInputStream(in) {
            long remaining = limit;

            @Override public int read() throws IOException {
                if (remaining == 0) return endOrOverflow();
                int result = in.read();
                if (result >= 0) remaining--;
                return result;
            }

            @Override public int read(byte[] buffer, int offset, int length) throws IOException {
                if (length == 0) return 0;
                if (remaining == 0) return endOrOverflow();
                int count = in.read(buffer, offset, (int) Math.min(remaining, length));
                if (count > 0) remaining -= count;
                return count;
            }

            private int endOrOverflow() throws IOException {
                if (in.read() >= 0) throw new IOException("HLS 响应超出大小限制");
                return -1;
            }
        };
    }

    static byte[] readSmall(InputStream input) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        copy(input, out, null, false);
        return out.toByteArray();
    }

    /**
     * 未知长度的代理响应显式以分块编码结束；超限时不写终止块，避免把截断分片当成完整媒体。
     * 下载路径则不启用 HTTP 分块，直接写入磁盘临时文件。
     */
    static long copy(InputStream input, OutputStream output, Stop stop, boolean chunked) throws IOException {
        byte[] buffer = new byte[16 * 1024];
        long total = 0;
        while (true) {
            if (stop != null && stop.requested()) throw new InterruptedIOException("HLS 请求已取消");
            int count = input.read(buffer);
            if (count < 0) break;
            if (count == 0) continue;
            if (chunked) {
                output.write(Integer.toHexString(count).getBytes(StandardCharsets.US_ASCII));
                output.write(CRLF);
            }
            output.write(buffer, 0, count);
            if (chunked) output.write(CRLF);
            total += count;
        }
        if (chunked) output.write(new byte[] {'0', 13, 10, 13, 10});
        return total;
    }
}
