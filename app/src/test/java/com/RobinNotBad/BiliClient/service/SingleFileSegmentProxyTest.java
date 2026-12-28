package com.RobinNotBad.BiliClient.service;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.Closeable;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketException;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import okhttp3.HttpUrl;

/** 非 DASH 单文件分段代理：分段 Range 转发、预取、缓存淘汰、失败换线与不支持 Range 的回退。 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33)
public class SingleFileSegmentProxyTest {

    @Rule
    public TemporaryFolder temp = new TemporaryFolder();

    private static byte[] payload(int size) {
        byte[] data = new byte[size];
        for (int i = 0; i < size; i++) data[i] = (byte) (i * 31 + 7);
        return data;
    }

    @Test
    public void streamsSingleFileInSegmentsAndCoversWholeBody() throws Exception {
        byte[] data = payload(5000);
        try (FakeOrigin origin = new FakeOrigin(data, false, false);
             SingleFileSegmentProxy proxy = new SingleFileSegmentProxy(
                     origin.url("/origin-only.mkv"), Collections.emptyList(),
                     temp.newFolder("seg"), 1024, 1024 * 1024)) {
            assertTrue("播放器只能看到本地回环地址", proxy.url().startsWith("http://127.0.0.1:"));
            assertFalse("不能把上游地址暴露给播放器", proxy.url().contains("origin-only"));

            Reply reply = get(proxy.url(), "bytes=0-");
            assertEquals(206, reply.status);
            assertEquals("bytes 0-4999/5000", reply.header("Content-Range"));
            assertEquals("bytes", reply.header("Accept-Ranges"));
            assertEquals(data.length, reply.body.length);
            assertArrayEquals(data, reply.body);

            List<String> ranges = origin.rangeRequests();
            assertTrue("应拆成多个分段请求，而不是整段开放 Range: " + ranges, ranges.size() >= 5);
            for (String range : ranges) {
                assertTrue("分段请求必须是闭区间: " + range, range.matches("bytes=\\d+-\\d+"));
                String[] parts = range.substring(6).split("-");
                long start = Long.parseLong(parts[0]);
                long end = Long.parseLong(parts[1]);
                assertTrue("单段长度不能超过分段大小: " + range, end - start + 1 <= 1024);
            }
        }
    }

    @Test
    public void servesArbitrarySubRangesAndSuffixRanges() throws Exception {
        byte[] data = payload(5000);
        try (FakeOrigin origin = new FakeOrigin(data, false, false);
             SingleFileSegmentProxy proxy = new SingleFileSegmentProxy(
                     origin.url("/origin-only.mkv"), Collections.emptyList(),
                     temp.newFolder("seg"), 1024, 1024 * 1024)) {
            Reply middle = get(proxy.url(), "bytes=1500-2600");
            assertEquals(206, middle.status);
            assertEquals("bytes 1500-2600/5000", middle.header("Content-Range"));
            assertEquals(1101, middle.body.length);
            assertArrayEquals(Arrays.copyOfRange(data, 1500, 2601), middle.body);

            Reply suffix = get(proxy.url(), "bytes=-500");
            assertEquals(206, suffix.status);
            assertEquals("bytes 4500-4999/5000", suffix.header("Content-Range"));
            assertArrayEquals(Arrays.copyOfRange(data, 4500, 5000), suffix.body);

            Reply openEnded = get(proxy.url(), "bytes=4300-");
            assertEquals(206, openEnded.status);
            assertEquals("bytes 4300-4999/5000", openEnded.header("Content-Range"));
            assertArrayEquals(Arrays.copyOfRange(data, 4300, 5000), openEnded.body);

            Reply invalid = get(proxy.url(), "bytes=9000-");
            assertEquals(416, invalid.status);
            assertEquals("bytes */5000", invalid.header("Content-Range"));
        }
    }

    @Test
    public void boundsCacheAndStillServesEvictedChunkAfterReDownload() throws Exception {
        byte[] data = payload(5000);
        try (FakeOrigin origin = new FakeOrigin(data, false, false);
             SingleFileSegmentProxy proxy = new SingleFileSegmentProxy(
                     origin.url("/origin-only.mkv"), Collections.emptyList(),
                     temp.newFolder("seg"), 1024, 2048)) {
            Reply first = get(proxy.url(), "bytes=0-");
            assertEquals(206, first.status);
            assertArrayEquals(data, first.body);

            long firstChunkRequests = origin.countRange("bytes=0-1023");
            assertTrue("首段在整段读取时至少下载过一次", firstChunkRequests >= 1);

            Reply again = get(proxy.url(), "bytes=0-1023");
            assertEquals(206, again.status);
            assertEquals("bytes 0-1023/5000", again.header("Content-Range"));
            assertArrayEquals(Arrays.copyOfRange(data, 0, 1024), again.body);
            long afterAgain = origin.countRange("bytes=0-1023");
            assertTrue("缓存只有 2 段，回看首段应重新下载而不是读坏文件 first="
                    + firstChunkRequests + " after=" + afterAgain, afterAgain > firstChunkRequests);
        }
    }

    @Test
    public void fallsBackToTransparentPassThroughWhenUpstreamIgnoresRange() throws Exception {
        byte[] data = payload(3000);
        try (FakeOrigin origin = new FakeOrigin(data, true, false);
             SingleFileSegmentProxy proxy = new SingleFileSegmentProxy(
                     origin.url("/origin-only.mkv"), Collections.emptyList(),
                     temp.newFolder("seg"), 1024, 1024 * 1024)) {
            Reply reply = get(proxy.url(), "bytes=0-");
            assertEquals("不支持 Range 的上游回退为普通 200 透传", 200, reply.status);
            assertEquals(data.length, reply.body.length);
            assertArrayEquals(data, reply.body);
        }
    }

    @Test
    public void retriesFromBackupCandidateWhenPrimaryFails() throws Exception {
        byte[] data = payload(4200);
        try (FakeOrigin origin = new FakeOrigin(data, false, true);
             SingleFileSegmentProxy proxy = new SingleFileSegmentProxy(
                     origin.url("/dead"), Collections.singletonList(origin.url("/backup")),
                     temp.newFolder("seg"), 1024, 1024 * 1024)) {
            Reply reply = get(proxy.url(), "bytes=0-");
            assertEquals(206, reply.status);
            assertEquals("bytes 0-4199/4200", reply.header("Content-Range"));
            assertArrayEquals(data, reply.body);
            assertTrue("主地址 403 后应尝试备用地址", origin.requestsTo("/dead") >= 1);
            assertTrue(origin.requestsTo("/backup") >= 4);
        }
    }

    @Test
    public void closeDeletesSessionCacheDirectory() throws Exception {
        byte[] data = payload(4096);
        java.io.File cacheRoot = temp.newFolder("seg-close");
        try (FakeOrigin origin = new FakeOrigin(data, false, false)) {
            SingleFileSegmentProxy proxy = new SingleFileSegmentProxy(
                    origin.url("/origin-only.mkv"), Collections.emptyList(), cacheRoot, 1024, 1024 * 1024);
            Reply reply = get(proxy.url(), "bytes=0-");
            assertArrayEquals(data, reply.body);
            assertTrue("下载后应产生会话临时目录", hasSessionDir(cacheRoot));
            proxy.close();
            proxy.close();
            long deadline = System.currentTimeMillis() + 3000;
            while (hasSessionDir(cacheRoot) && System.currentTimeMillis() < deadline) {
                Thread.sleep(20);
            }
            assertFalse("关闭后应删除本次会话的临时分段文件", hasSessionDir(cacheRoot));
        }
    }

    @Test
    public void concurrentRangeRequestsDoNotCorruptEachOther() throws Exception {
        byte[] data = payload(8192);
        try (FakeOrigin origin = new FakeOrigin(data, false, false);
             SingleFileSegmentProxy proxy = new SingleFileSegmentProxy(
                     origin.url("/origin-only.mkv"), Collections.emptyList(),
                     temp.newFolder("seg"), 1024, 1024 * 1024)) {
            ExecutorService pool = Executors.newFixedThreadPool(2);
            try {
                Future<Reply> head = pool.submit(() -> get(proxy.url(), "bytes=0-2047"));
                Future<Reply> tail = pool.submit(() -> get(proxy.url(), "bytes=5000-8191"));
                Reply headReply = head.get();
                Reply tailReply = tail.get();
                assertEquals(206, headReply.status);
                assertEquals(206, tailReply.status);
                assertArrayEquals(Arrays.copyOfRange(data, 0, 2048), headReply.body);
                assertArrayEquals(Arrays.copyOfRange(data, 5000, 8192), tailReply.body);
            } finally {
                pool.shutdownNow();
            }
        }
    }

    @Test
    public void parsesRangesAndRejectsUnsafeRedirects() {
        assertArrayEquals(new long[]{0, 99}, SingleFileSegmentProxy.parseRange("bytes=0-99", 100));
        assertArrayEquals(new long[]{90, 99}, SingleFileSegmentProxy.parseRange("bytes=90-", 100));
        assertArrayEquals(new long[]{50, 99}, SingleFileSegmentProxy.parseRange("bytes=-50", 100));
        assertArrayEquals(new long[]{90, 99}, SingleFileSegmentProxy.parseRange("bytes=90-999", 100));
        assertNull(SingleFileSegmentProxy.parseRange("bytes=100-", 100));
        assertNull(SingleFileSegmentProxy.parseRange("bytes=-0", 100));
        assertNull(SingleFileSegmentProxy.parseRange("bytes=0-1,5-6", 100));
        assertNull(SingleFileSegmentProxy.parseRange("items=0-1", 100));

        assertArrayEquals(new long[]{0, 255, 5000},
                SingleFileSegmentProxy.parseContentRange("bytes 0-255/5000"));
        assertArrayEquals(new long[]{0, 255, -1},
                SingleFileSegmentProxy.parseContentRange("bytes 0-255/*"));
        assertNull(SingleFileSegmentProxy.parseContentRange("bytes 0-255"));
        assertNull(SingleFileSegmentProxy.parseContentRange("bytes */5000"));

        HttpUrl origin = HttpUrl.parse("https://upos-sz-example.bilivideo.com/video.mp4");
        assertNotNull(origin);
        assertEquals(HttpUrl.parse("https://mirror.example/video.mp4"),
                SingleFileSegmentProxy.redirectTarget(origin, "https://mirror.example/video.mp4"));
        assertNull("禁止降级到 HTTP",
                SingleFileSegmentProxy.redirectTarget(origin, "http://mirror.example/video.mp4"));
    }

    private static boolean hasSessionDir(java.io.File root) {
        java.io.File[] children = root.listFiles();
        if (children == null) return false;
        for (java.io.File child : children) {
            if (child.isDirectory() && child.getName().startsWith("sfs-")) return true;
        }
        return false;
    }

    private static Reply get(String url, String range) throws Exception {
        HttpURLConnection connection = (HttpURLConnection) new URL(url).openConnection();
        connection.setConnectTimeout(8000);
        connection.setReadTimeout(8000);
        connection.setRequestProperty("Range", range);
        try {
            int status = connection.getResponseCode();
            InputStream body = status >= 400 ? connection.getErrorStream()
                    : connection.getInputStream();
            byte[] bytes = body == null ? new byte[0] : readAll(body);
            String contentRange = connection.getHeaderField("Content-Range");
            String acceptRanges = connection.getHeaderField("Accept-Ranges");
            return new Reply(status, bytes, contentRange, acceptRanges);
        } finally {
            connection.disconnect();
        }
    }

    private static byte[] readAll(InputStream in) throws IOException {
        try (InputStream input = in; ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            byte[] buffer = new byte[4096];
            int n;
            while ((n = input.read(buffer)) != -1) out.write(buffer, 0, n);
            return out.toByteArray();
        }
    }

    private static final class Reply {
        final int status;
        final byte[] body;
        final String contentRange;
        final String acceptRanges;

        Reply(int status, byte[] body, String contentRange, String acceptRanges) {
            this.status = status;
            this.body = body;
            this.contentRange = contentRange;
            this.acceptRanges = acceptRanges;
        }

        String header(String name) {
            if ("Content-Range".equalsIgnoreCase(name)) return contentRange;
            if ("Accept-Ranges".equalsIgnoreCase(name)) return acceptRanges;
            return null;
        }
    }

    /** 本地假源站：支持 Range，也可模拟忽略 Range 或按路径返回 403。 */
    private static final class FakeOrigin implements Closeable {
        final ServerSocket server;
        final byte[] data;
        final boolean ignoreRange;
        final boolean failDeadPath;
        final ExecutorService pool = Executors.newFixedThreadPool(6);
        final List<String> ranges = Collections.synchronizedList(new ArrayList<>());
        final List<String> paths = Collections.synchronizedList(new ArrayList<>());
        volatile boolean closed;

        FakeOrigin(byte[] data, boolean ignoreRange, boolean failDeadPath) throws IOException {
            this.data = data;
            this.ignoreRange = ignoreRange;
            this.failDeadPath = failDeadPath;
            server = new ServerSocket(0, 8, InetAddress.getByName("127.0.0.1"));
            Thread listener = new Thread(this::accept, "fake-segment-origin");
            listener.setDaemon(true);
            listener.start();
        }

        String url(String path) {
            return "http://127.0.0.1:" + server.getLocalPort() + path;
        }

        List<String> rangeRequests() {
            synchronized (ranges) {
                return new ArrayList<>(ranges);
            }
        }

        long countRange(String range) {
            synchronized (ranges) {
                long count = 0;
                for (String value : ranges) if (range.equals(value)) count++;
                return count;
            }
        }

        int requestsTo(String path) {
            synchronized (paths) {
                int count = 0;
                for (String value : paths) if (path.equals(value)) count++;
                return count;
            }
        }

        private void accept() {
            while (!closed) {
                try {
                    Socket socket = server.accept();
                    pool.execute(() -> handle(socket));
                } catch (IOException stopped) {
                    return;
                }
            }
        }

        private void handle(Socket socket) {
            try (Socket peer = socket) {
                peer.setSoTimeout(8000);
                InputStream in = new BufferedInputStream(peer.getInputStream());
                OutputStream out = peer.getOutputStream();
                String requestLine = readLine(in);
                String path = requestLine.split(" ")[1];
                String range = null;
                for (int i = 0; i < 64; i++) {
                    String line = readLine(in);
                    if (line.isEmpty()) break;
                    if (line.regionMatches(true, 0, "Range:", 0, 6)) {
                        range = line.substring(6).trim();
                    }
                }
                paths.add(path);
                if (failDeadPath && "/dead".equals(path)) {
                    out.write(("HTTP/1.1 403 Forbidden\r\nContent-Length: 0\r\n"
                            + "Connection: close\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
                    out.flush();
                    return;
                }
                if (ignoreRange) {
                    if (range != null) ranges.add(range);
                    out.write(("HTTP/1.1 200 OK\r\nContent-Type: video/mp4\r\nContent-Length: "
                            + data.length + "\r\nConnection: close\r\n\r\n")
                            .getBytes(StandardCharsets.US_ASCII));
                    out.write(data);
                    out.flush();
                    return;
                }
                if (range == null) {
                    out.write(("HTTP/1.1 400 Bad Request\r\nContent-Length: 0\r\n"
                            + "Connection: close\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
                    out.flush();
                    return;
                }
                ranges.add(range);
                String spec = range.substring(6).trim();
                int dash = spec.indexOf('-');
                int start = Integer.parseInt(spec.substring(0, dash));
                int end = spec.substring(dash + 1).isEmpty()
                        ? data.length - 1 : Integer.parseInt(spec.substring(dash + 1));
                end = Math.min(end, data.length - 1);
                int length = end - start + 1;
                String header = String.format(Locale.US,
                        "HTTP/1.1 206 Partial Content\r\nContent-Type: video/mp4\r\n"
                                + "Content-Range: bytes %d-%d/%d\r\nContent-Length: %d\r\n"
                                + "Accept-Ranges: bytes\r\nConnection: close\r\n\r\n",
                        start, end, data.length, length);
                out.write(header.getBytes(StandardCharsets.US_ASCII));
                out.write(data, start, length);
                out.flush();
            } catch (IOException ignored) {
            }
        }

        @Override
        public void close() throws IOException {
            closed = true;
            server.close();
            pool.shutdownNow();
        }

        private static String readLine(InputStream in) throws IOException {
            StringBuilder line = new StringBuilder();
            while (line.length() < 4096) {
                int c = in.read();
                if (c == -1) throw new IOException("eof");
                if (c == '\n') return line.toString();
                if (c != '\r') line.append((char) c);
            }
            throw new IOException("line too long");
        }
    }
}
