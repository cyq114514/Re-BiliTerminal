package com.RobinNotBad.BiliClient.service;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.lang.reflect.Field;
import java.net.HttpURLConnection;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import okhttp3.OkHttpClient;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;

/**
 * 诊断/回归测试（UI 卡死与 ANR 专项审计 2026-12-20）：逐个 DASH 会话创建并关闭
 * {@link DashPlaybackProxy} 后，验证会话间共享上游 OkHttpClient 连接池（keep-alive
 * 连接跨会话复用，不再为每个会话重复 TLS 握手）、accept/worker 线程退出。
 *
 * <p>背景：早期每个 DASH 会话都会新建独立的 {@code OkHttpClient} 与 ConnectionPool，
 * 视频/音轨分段频繁切换时反复重建连接；现在改用进程级共享连接池（8 连接、keep-alive
 * 5 分钟），close() 只关闭本地监听端口并停止 worker，不再驱逐共享池里的空闲上游连接。
 */
@RunWith(RobolectricTestRunner.class)
public class PlaybackSessionThreadAuditTest {

    @Test
    public void dashProxySharesUpstreamPoolAndCloseStopsWorkers() throws Exception {
        try (ServerSocket cdn = new ServerSocket(0, 8, InetAddress.getByName("127.0.0.1"))) {
            cdn.setSoTimeout(5000);
            AtomicInteger upstreamConnections = new AtomicInteger();
            Thread cdnThread = new Thread(() -> serveLoop(cdn, upstreamConnections), "audit-cdn");
            cdnThread.setDaemon(true);
            cdnThread.start();
            String base = "http://127.0.0.1:" + cdn.getLocalPort();

            OkHttpClient shared = sharedClient();
            Set<Thread> baseline = Thread.getAllStackTraces().keySet();
            final int sessions = 4;
            List<DashPlaybackProxy> closed = new ArrayList<>();
            for (int i = 0; i < sessions; i++) {
                DashPlaybackProxy proxy = new DashPlaybackProxy(base + "/video", base + "/audio", 10000);
                fetch(proxy.url());
                fetch(proxy.url().replace("manifest.mpd", "video.mp4"));
                awaitIdleConnection(shared);
                assertTrue("keep-alive 上游应在关闭前保留空闲连接（否则用例失去意义）",
                        shared.connectionPool().idleConnectionCount() >= 1);
                proxy.close();
                // close() now signals the listener rather than running TLS teardown inline.
                // The kernel may finish an already racing TCP handshake as accept wakes.
                // A client must never get an HTTP response once close() has returned.
                URL retired = new URL(proxy.url());
                try (Socket late = new Socket()) {
                    late.connect(new java.net.InetSocketAddress("127.0.0.1", retired.getPort()), 500);
                    late.setSoTimeout(1000);
                    late.getOutputStream().write(("GET " + retired.getPath() + " HTTP/1.1\r\n\r\n")
                            .getBytes(StandardCharsets.US_ASCII));
                    assertEquals("retired proxy served a late client", -1, late.getInputStream().read());
                } catch (java.net.SocketException refusedOrReset) {
                    // ECONNREFUSED / ECONNRESET are OK. A SocketTimeoutException is not.
                }
                Field wf = DashPlaybackProxy.class.getDeclaredField("workers");
                wf.setAccessible(true);
                assertTrue("proxy workers did not terminate", ((ExecutorService) wf.get(proxy))
                        .awaitTermination(2, TimeUnit.SECONDS));
                closed.add(proxy);
            }
            assertEquals(sessions, closed.size());
            // 会话关闭不驱逐共享连接池：空闲连接留待下一个短视频/音频会话复用。
            assertTrue("close 后共享连接池应保留空闲连接供后续会话复用",
                    shared.connectionPool().idleConnectionCount() >= 1);
            assertTrue("共享连接池的连接数应受池上限约束（8 个/地址）",
                    shared.connectionPool().connectionCount() <= 8);
            // 每次会话发起 2 次上游取流（共 8 次），跨会话复用 keep-alive 后新开连接应显著更少。
            assertTrue("共享连接池未实现跨会话复用：上游新建连接 " + upstreamConnections.get()
                    + " 次（" + (sessions * 2) + " 次取流）", upstreamConnections.get() <= sessions);
            // accept 线程随 ServerSocket.close 退出；worker 被 shutdownNow；给它们退出时间。
            Thread.sleep(1500);

            Map<String, Integer> retained = retainedThreads(baseline);
            System.out.println("DIAG dash-proxy retained threads after close: " + retained);
            assertEquals("close 后 ijk-dash accept 线程必须退出", 0, count(retained, "ijk-dash"));
            // 注：OkHttp 3.12 的 ConnectionPool 清理线程共用静态线程池（60s 空闲超时），
            // 不计入这里对会话级残留的断言。
        }
    }

    private static OkHttpClient sharedClient() throws Exception {
        Field field = DashPlaybackProxy.class.getDeclaredField("SHARED_CLIENT");
        field.setAccessible(true);
        return (OkHttpClient) field.get(null);
    }

    private static void awaitIdleConnection(OkHttpClient client) throws InterruptedException {
        for (int i = 0; i < 50 && client.connectionPool().idleConnectionCount() == 0; i++) {
            Thread.sleep(20);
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
    private static void serveLoop(ServerSocket cdn, AtomicInteger accepted) {
        while (!cdn.isClosed()) {
            try {
                Socket s = cdn.accept();
                accepted.incrementAndGet();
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
