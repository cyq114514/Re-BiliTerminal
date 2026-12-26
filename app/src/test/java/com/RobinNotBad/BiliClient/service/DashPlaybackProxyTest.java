package com.RobinNotBad.BiliClient.service;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;

import java.net.HttpURLConnection;
import java.net.InetSocketAddress;
import java.net.URL;
import java.util.Collections;

import static org.junit.Assert.assertEquals;

@RunWith(RobolectricTestRunner.class)
public class DashPlaybackProxyTest {
    @Test public void shortMediaStaysAnonymousAndKeepsRangeOnSelectedBackup() throws Exception {
        try (ServerSocket cdn = new ServerSocket(0, 4, java.net.InetAddress.getByName("127.0.0.1"))) {
            cdn.setSoTimeout(5000);
            FutureTask<Void> replies = new FutureTask<>(() -> {
                respond(cdn, "/expired", -1);
                respond(cdn, "/backup", 11);
                return null;
            });
            Thread origin = new Thread(replies, "test-short-backup");
            origin.setDaemon(true);
            origin.start();
            String base = "http://127.0.0.1:" + cdn.getLocalPort();
            try (DashPlaybackProxy proxy = DashPlaybackProxy.shortMedia(base + "/expired",
                    Collections.singletonList(base + "/backup"))) {
                // Pure header construction: no external connection or account access is needed.
                for (String url : new String[]{"https://upos-example.bilivideo.com/media",
                        "https://mirror.example/media"}) {
                    java.util.Map<String, String> headers = proxy.upstreamHeaders(okhttp3.HttpUrl.parse(url));
                    org.junit.Assert.assertFalse(headers.containsKey("Cookie"));
                    org.junit.Assert.assertFalse(headers.containsKey("Authorization"));
                    assertEquals(com.RobinNotBad.BiliClient.util.NetWorkUtil.USER_AGENT_WEB, headers.get("User-Agent"));
                    String expectedRef = com.RobinNotBad.BiliClient.api.PlayerApi.anonymousMediaHeaders().get("Referer");
                    org.junit.Assert.assertNotNull(expectedRef);
                    assertEquals(expectedRef, headers.get("Referer"));
                }
                assertTrack(proxy.url(), 11);
                replies.get(5, TimeUnit.SECONDS);
            }
        }
    }

    @Test public void redirectsRemainRestrictedToTrustedHttps() {
        okhttp3.HttpUrl origin = okhttp3.HttpUrl.parse("https://upos-example.bilivideo.com/media");
        assertEquals(origin.resolve("/other"), DashPlaybackProxy.trustedRedirect(origin, "/other"));
        org.junit.Assert.assertNull(DashPlaybackProxy.trustedRedirect(origin, "https://unlisted.example/media"));
        org.junit.Assert.assertNull(DashPlaybackProxy.trustedRedirect(origin, "http://upos-example.bilivideo.com/media"));
    }

    @Test public void kuwoProxyReusesSharedGuardedClient() throws Exception {
        okhttp3.OkHttpClient previous = org.robolectric.util.ReflectionHelpers.getStaticField(
                com.RobinNotBad.BiliClient.api.KuwoApi.class, "sClient");
        try {
            org.robolectric.util.ReflectionHelpers.setStaticField(
                    com.RobinNotBad.BiliClient.api.KuwoApi.class, "sClient", null);
            try (DashPlaybackProxy proxy = DashPlaybackProxy.kuwoSingleFile("https://cdn1.kuwo.cn/a.mp3")) {
                java.lang.reflect.Field f = DashPlaybackProxy.class.getDeclaredField("client");
                f.setAccessible(true);
                org.junit.Assert.assertSame("Kuwo playback proxy must share the guarded Kuwo client",
                        com.RobinNotBad.BiliClient.api.KuwoApi.httpClient(), f.get(proxy));
            }
        } finally {
            org.robolectric.util.ReflectionHelpers.setStaticField(
                    com.RobinNotBad.BiliClient.api.KuwoApi.class, "sClient", previous);
        }
    }

    @Test public void kuwoProxyUsesKuwoHeadersAndScopedSameDomainHttpsRedirects() throws Exception {
        try (DashPlaybackProxy proxy = DashPlaybackProxy.kuwoSingleFile("https://cdn1.kuwo.cn/test.mp3")) {
            okhttp3.HttpUrl origin = okhttp3.HttpUrl.parse("https://cdn1.kuwo.cn/test.mp3");
            java.util.Map<String, String> headers = proxy.upstreamHeaders(origin);
            org.junit.Assert.assertFalse(headers.containsKey("Cookie"));
            org.junit.Assert.assertFalse(headers.containsKey("Authorization"));
            org.junit.Assert.assertFalse(headers.containsKey("Origin"));
            assertEquals("https://www.kuwo.cn/", headers.get("Referer"));
            org.junit.Assert.assertNotNull(headers.get("User-Agent"));
        }
        okhttp3.HttpUrl origin = okhttp3.HttpUrl.parse("https://cdn1.kuwo.cn/a/song.mp3");
        assertEquals("https://cdn2.kuwo.cn/a/next.mp3",
                DashPlaybackProxy.kuwoTrustedRedirect(origin, "https://cdn2.kuwo.cn/a/next.mp3").toString());
        assertEquals("https://kuwo.cn/b", DashPlaybackProxy.kuwoTrustedRedirect(origin, "https://kuwo.cn/b").toString());
        assertEquals("https://cdn1.kuwo.cn/rel.mp3",
                DashPlaybackProxy.kuwoTrustedRedirect(origin, "/rel.mp3").toString());
        org.junit.Assert.assertNull(DashPlaybackProxy.kuwoTrustedRedirect(origin, "http://cdn1.kuwo.cn/a.mp3"));
        org.junit.Assert.assertNull(DashPlaybackProxy.kuwoTrustedRedirect(origin, "https://unlisted.example/media"));
        org.junit.Assert.assertNull(DashPlaybackProxy.kuwoTrustedRedirect(origin, "https://evilkuwo.cn/x"));
        org.junit.Assert.assertNull(DashPlaybackProxy.kuwoTrustedRedirect(origin, "https://127.0.0.1/x"));
        org.junit.Assert.assertNull(DashPlaybackProxy.kuwoTrustedRedirect(origin, "https://192.168.1.2/x"));
        org.junit.Assert.assertNull(DashPlaybackProxy.kuwoTrustedRedirect(origin, "https://cdn2.kuwo.cn:8443/x"));
    }

    @Test public void bothTracksUseBackupAndKeepRangeWhenPrimaryFails() throws Exception {
        try (ServerSocket cdn = new ServerSocket()) {
            cdn.bind(new InetSocketAddress("127.0.0.1", 0));
            cdn.setSoTimeout(5000);
            FutureTask<Void> replies = new FutureTask<>(() -> {
                respond(cdn, "/expired", -1);
                respond(cdn, "/video", 7);
                respond(cdn, "/expired", -1);
                respond(cdn, "/audio", 9);
                return null;
            });
            new Thread(replies, "test-cdn").start();
            String base = "http://127.0.0.1:" + cdn.getLocalPort();
            try (DashPlaybackProxy proxy = new DashPlaybackProxy(base + "/expired", base + "/expired",
                    10000, Collections.singletonList(base + "/video"),
                    Collections.singletonList(base + "/audio"))) {
                assertTrack(proxy.url().replace("manifest.mpd", "video.mp4"), 7);
                assertTrack(proxy.url().replace("manifest.mpd", "audio.m4a"), 9);
                replies.get(5, TimeUnit.SECONDS);
            }
        }
    }

    @Test public void singleFileSkipsEmptyAndTruncatedResponsesBeforeSendingHeaders() throws Exception {
        try (ServerSocket cdn = new ServerSocket(0, 4, java.net.InetAddress.getByName("127.0.0.1"))) {
            cdn.setSoTimeout(5000);
            FutureTask<Void> replies = new FutureTask<>(() -> {
                respond(cdn, "/empty", "200 OK\r\nContent-Length: 0", -1);
                respond(cdn, "/truncated",
                        "206 Partial Content\r\nContent-Range: bytes 2-2/3\r\nContent-Length: 1", -1);
                respond(cdn, "/video", 7);
                return null;
            });
            new Thread(replies, "test-cdn").start();
            String base = "http://127.0.0.1:" + cdn.getLocalPort();
            try (DashPlaybackProxy proxy = new DashPlaybackProxy(base + "/empty", null, 10000,
                    java.util.Arrays.asList(base + "/truncated", base + "/video"), null)) {
                assertTrack(proxy.url(), 7);
                replies.get(5, TimeUnit.SECONDS);
            }
        }
    }

    @Test public void dashReturnsBadGatewayWhenNoTrackBytesArrive() throws Exception {
        try (ServerSocket cdn = new ServerSocket(0, 4, java.net.InetAddress.getByName("127.0.0.1"))) {
            cdn.setSoTimeout(5000);
            FutureTask<Void> replies = new FutureTask<>(() -> {
                respond(cdn, "/audio", "200 OK", -1);
                return null;
            });
            new Thread(replies, "test-cdn").start();
            String base = "http://127.0.0.1:" + cdn.getLocalPort();
            try (DashPlaybackProxy proxy = new DashPlaybackProxy(base + "/video", base + "/audio", 10000)) {
                HttpURLConnection connection = (HttpURLConnection) new URL(
                        proxy.url().replace("manifest.mpd", "audio.m4a")).openConnection();
                connection.setConnectTimeout(5000);
                connection.setReadTimeout(5000);
                connection.setRequestProperty("Range", "bytes=2-2");
                try {
                    assertEquals(502, connection.getResponseCode());
                } finally {
                    connection.disconnect();
                }
                replies.get(5, TimeUnit.SECONDS);
            }
        }
    }

    @Test public void closeInterruptsBodyReadAfterDispatcherHasFinishedExecute() throws Exception {
        try (ServerSocket cdn = new ServerSocket(0, 2, java.net.InetAddress.getByName("127.0.0.1"))) {
            cdn.setSoTimeout(5000);
            FutureTask<Void> origin = new FutureTask<>(() -> {
                try (Socket peer = cdn.accept()) {
                    peer.setSoTimeout(4000); // fail before OkHttp's normal read timeout
                    BufferedReader request = new BufferedReader(new InputStreamReader(
                            peer.getInputStream(), StandardCharsets.US_ASCII));
                    assertEquals("GET /slow HTTP/1.1", request.readLine());
                    String line;
                    do { line = request.readLine(); } while (line != null && !line.isEmpty());
                    peer.getOutputStream().write(("HTTP/1.1 200 OK\r\nContent-Length: 5000\r\n\r\nx")
                            .getBytes(StandardCharsets.US_ASCII));
                    try {
                        assertEquals("release must disconnect a stalled body", -1, peer.getInputStream().read());
                    } catch (java.net.SocketException disconnected) { /* a reset is also closed */ }
                }
                return null;
            });
            Thread sender = new Thread(origin, "test-stalled-origin");
            sender.setDaemon(true);
            sender.start();
            try (DashPlaybackProxy proxy = new DashPlaybackProxy(
                    "http://127.0.0.1:" + cdn.getLocalPort() + "/slow", null, 0)) {
                HttpURLConnection loop = (HttpURLConnection) new URL(proxy.url()).openConnection();
                loop.setReadTimeout(5000);
                try {
                    assertEquals(200, loop.getResponseCode());
                    assertEquals('x', loop.getInputStream().read());
                    proxy.close();
                    proxy.close();
                    origin.get(5, TimeUnit.SECONDS);
                } finally { loop.disconnect(); }
            }
        }
    }

    private static void respond(ServerSocket server, String path, int value) throws Exception {
        String status = value < 0 ? "403 Forbidden\r\nContent-Length: 0"
                : "206 Partial Content\r\nContent-Range: bytes 2-2/3\r\nContent-Length: 1";
        respond(server, path, status, value);
    }

    private static void respond(ServerSocket server, String path, String status, int value) throws Exception {
        try (Socket socket = server.accept()) {
            socket.setSoTimeout(5000);
            BufferedReader input = new BufferedReader(new InputStreamReader(
                    socket.getInputStream(), StandardCharsets.US_ASCII));
            assertEquals("GET " + path + " HTTP/1.1", input.readLine());
            String range = null;
            for (String line; (line = input.readLine()) != null && !line.isEmpty();) {
                if (line.startsWith("Range: ")) range = line.substring(7);
            }
            assertEquals("bytes=2-2", range);
            socket.getOutputStream().write(("HTTP/1.1 " + status + "\r\nConnection: close\r\n\r\n")
                    .getBytes(StandardCharsets.US_ASCII));
            if (value >= 0) socket.getOutputStream().write(value);
        }
    }

    private static void assertTrack(String url, int expected) throws Exception {
        HttpURLConnection connection = (HttpURLConnection) new URL(url).openConnection();
        connection.setConnectTimeout(5000);
        connection.setReadTimeout(5000);
        connection.setRequestProperty("Range", "bytes=2-2");
        try {
            assertEquals(206, connection.getResponseCode());
            assertEquals("bytes 2-2/3", connection.getHeaderField("Content-Range"));
            assertEquals(expected, connection.getInputStream().read());
        } finally {
            connection.disconnect();
        }
    }
}
