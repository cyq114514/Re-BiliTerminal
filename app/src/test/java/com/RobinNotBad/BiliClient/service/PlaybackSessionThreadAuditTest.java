package com.RobinNotBad.BiliClient.service;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;

import org.junit.Assume;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;

/**
 * 诊断/复现测试（UI 卡死与 ANR 专项审计，2026-12-20）：逐个 DASH 会话创建并关闭
 * {@link DashPlaybackProxy} 后，统计关闭后仍然存活的线程。
 *
 * <p>背景：每个 DASH 会话都会新建一个 {@code DashPlaybackProxy}，它持有自己的
 * {@code OkHttpClient}（独立 ConnectionPool）。{@code close()} 关闭监听端口、
 * 取消在途调用并 shutdown 4 个 worker，但 ConnectionPool 的空闲连接和其
 * 「OkHttp ConnectionPool」清理线程不会随 close 释放，要等 OkHttp 的 5 分钟
 * keep-alive 超时才回收。该测试用于量化「连续切换清晰度/分P/反复进入播放页时
 * 短时累积的线程与连接数」。
 */
@RunWith(RobolectricTestRunner.class)
public class PlaybackSessionThreadAuditTest {

    @Test
    public void dashProxyCloseLeavesClosedSessionConnectionPoolsAlive() throws Exception {
        try (ServerSocket cdn = new ServerSocket(0, 8, InetAddress.getByName("127.0.0.1"))) {
            cdn.setSoTimeout(5000);
            Thread cdnThread = new Thread(() -> serveLoop(cdn), "audit-cdn");
            cdnThread.setDaemon(true);
            cdnThread.start();
            String base = "http://127.0.0.1:" + cdn.getLocalPort();

            Set<Thread> baseline = Thread.getAllStackTraces().keySet();
            final int sessions = 4;
            for (int i = 0; i < sessions; i++) {
                DashPlaybackProxy proxy = new DashPlaybackProxy(base + "/video", base + "/audio", 10000);
                fetch(proxy.url());
                fetch(proxy.url().replace("manifest.mpd", "video.mp4"));
                proxy.close();
            }
            // accept 线程随 ServerSocket.close 退出；worker 被 shutdownNow；给它们退出时间。
            Thread.sleep(1500);

            Map<String, Integer> retained = retainedThreads(baseline);
            System.out.println("DIAG dash-proxy retained threads after close: " + retained);
            assertEquals("close 后 ijk-dash accept 线程必须退出", 0, count(retained, "ijk-dash"));
            assertTrue("每个已关闭会话的 OkHttp ConnectionPool 清理线程/连接池仍存活（5 分钟 keep-alive）："
                            + retained,
                    count(retained, "OkHttp ConnectionPool") >= sessions - 1);
        }
    }

    /**
     * 仅本地手动开启（{@code -DplayerAudit.longWait=true}）：等待超过 OkHttp 5 分钟 keep-alive，
     * 验证残留的 ConnectionPool 线程最终会自行退出。不计入 CI 时长。
     */
    @Test
    public void dashProxyRetainedPoolsEventuallyDecayAfterKeepAlive() throws Exception {
        Assume.assumeTrue("set -DplayerAudit.longWait=true to run the 5+ minute decay check",
                Boolean.getBoolean("playerAudit.longWait"));
        try (ServerSocket cdn = new ServerSocket(0, 8, InetAddress.getByName("127.0.0.1"))) {
            cdn.setSoTimeout(5000);
            Thread cdnThread = new Thread(() -> serveLoop(cdn), "audit-cdn");
            cdnThread.setDaemon(true);
            cdnThread.start();
            String base = "http://127.0.0.1:" + cdn.getLocalPort();
            Set<Thread> baseline = Thread.getAllStackTraces().keySet();
            DashPlaybackProxy proxy = new DashPlaybackProxy(base + "/video", base + "/audio", 10000);
            fetch(proxy.url());
            fetch(proxy.url().replace("manifest.mpd", "video.mp4"));
            proxy.close();
            Thread.sleep(320_000);
            Map<String, Integer> retained = retainedThreads(baseline);
            System.out.println("DIAG dash-proxy retained threads after keep-alive: " + retained);
            assertEquals("5 分钟 keep-alive 后连接池清理线程应退出", 0, count(retained, "OkHttp ConnectionPool"));
        }
    }

    private static void fetch(String url) throws IOException {
        HttpURLConnection connection = (HttpURLConnection) new URL(url).openConnection();
        connection.setConnectTimeout(5000);
        connection.setReadTimeout(5000);
        try {
            connection.getResponseCode();
            byte[] buf = new byte[1024];
            while (connection.getInputStream().read(buf) != -1) {
                // drain
            }
        } finally {
            connection.disconnect();
        }
    }

    /** HTTP/1.1 keep-alive 上游（真实 CDN 的连接会被客户端 OkHttp 连接池保留空闲复用）。 */
    private static void serveLoop(ServerSocket cdn) {
        while (!cdn.isClosed()) {
            try {
                Socket s = cdn.accept();
                s.setSoTimeout(5000);
                Thread conn = new Thread(() -> serveConnection(s), "audit-cdn-conn");
                conn.setDaemon(true);
                conn.start();
            } catch (IOException e) {
                if (cdn.isClosed()) return;
            }
        }
    }

    private static void serveConnection(Socket s) {
        try (Socket socket = s) {
            BufferedReader in = new BufferedReader(
                    new InputStreamReader(socket.getInputStream(), StandardCharsets.US_ASCII));
            OutputStream out = socket.getOutputStream();
            String line;
            while ((line = in.readLine()) != null) {
                while (line != null && !line.isEmpty()) line = in.readLine();
                if (line == null) return;
                out.write(("HTTP/1.1 200 OK\r\nContent-Length: 4\r\n\r\nabcd")
                        .getBytes(StandardCharsets.US_ASCII));
                out.flush();
            }
        } catch (IOException ignored) {
            // client closed
        }
    }

    private static Map<String, Integer> retainedThreads(Set<Thread> baseline) {
        Map<String, Integer> result = new HashMap<>();
        for (Thread t : Thread.getAllStackTraces().keySet()) {
            if (baseline.contains(t) || !t.isAlive()) continue;
            String name = t.getName();
            if ("audit-cdn".equals(name) || "audit-cdn-conn".equals(name)) continue;
            String key = name.replaceAll("#\\d+", "#N").replaceAll("pool-\\d+-", "pool-N-");
            result.merge(key, 1, Integer::sum);
        }
        return result;
    }

    private static int count(Map<String, Integer> counts, String needle) {
        int total = 0;
        for (Map.Entry<String, Integer> e : counts.entrySet()) {
            if (e.getKey().contains(needle)) total += e.getValue();
        }
        return total;
    }
}