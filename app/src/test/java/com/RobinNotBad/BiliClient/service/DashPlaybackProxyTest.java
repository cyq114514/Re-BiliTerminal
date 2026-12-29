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
                    org.junit.Assert.assertTrue(proxy.demand().interrupted(5000, 10000, 10000));
                } finally {
                    connection.disconnect();
                }
                replies.get(5, TimeUnit.SECONDS);
            }
        }
    }

    @Test public void bodyTruncationRecordsOnlyTheUnreceivedTrackByte() throws Exception {
        try (ServerSocket cdn = new ServerSocket(0, 2, java.net.InetAddress.getByName("127.0.0.1"))) {
            cdn.setSoTimeout(5000);
            FutureTask<Void> origin = new FutureTask<>(() -> {
                respond(cdn, "/audio", "206 Partial Content\r\nContent-Range: bytes 2-3/4\r\nContent-Length: 2", 7, "bytes=2-");
                return null;
            });
            new Thread(origin, "test-cut").start();
            String base = "http://127.0.0.1:" + cdn.getLocalPort();
            try (DashPlaybackProxy proxy = new DashPlaybackProxy(base + "/video", base + "/audio", 10000);
                 Socket peer = new Socket("127.0.0.1", new URL(proxy.url()).getPort())) {
                String path = new URL(proxy.url()).getPath().replace("manifest.mpd", "audio.m4a");
                peer.setSoTimeout(5000);
                peer.getOutputStream().write(("GET " + path + " HTTP/1.1\r\nRange: bytes=2-\r\n\r\n")
                        .getBytes(StandardCharsets.US_ASCII));
                BufferedReader in = new BufferedReader(new InputStreamReader(peer.getInputStream(), StandardCharsets.US_ASCII));
                org.junit.Assert.assertTrue(in.readLine().startsWith("HTTP/1.1 206"));
                while (!in.readLine().isEmpty()) { }
                assertEquals(7, in.read());
                assertEquals(-1, in.read());
                origin.get(5, TimeUnit.SECONDS);
                long ticket = proxy.demand().generation();
                proxy.demand().delivered(ticket, false, 2, 2);
                org.junit.Assert.assertTrue(proxy.demand().interrupted(6128, 10000, 10000));
                proxy.demand().delivered(ticket, false, 3, 3);
                org.junit.Assert.assertFalse(proxy.demand().interrupted(6128, 10000, 10000));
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
                    org.junit.Assert.assertFalse(proxy.demand().interrupted(5000, 10000, 10000));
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
        respond(server, path, status, value, "bytes=2-2");
    }

    private static void respond(ServerSocket server, String path, String status, int value, String expectedRange) throws Exception {
        try (Socket socket = server.accept()) {
            socket.setSoTimeout(5000);
            BufferedReader input = new BufferedReader(new InputStreamReader(
                    socket.getInputStream(), StandardCharsets.US_ASCII));
            assertEquals("GET " + path + " HTTP/1.1", input.readLine());
            String range = null;
            for (String line; (line = input.readLine()) != null && !line.isEmpty();) {
                if (line.startsWith("Range: ")) range = line.substring(7);
            }
            assertEquals(expectedRange, range);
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

    @Test public void enhancedOriginsRejectForeignCredentialsDowngradeAndInvalidPorts() {
        okhttp3.HttpUrl origin = okhttp3.HttpUrl.parse("https://a.bilivideo.com/video");
        for (String bad : new String[]{"http://a.bilivideo.com/new", "//a.bilivideo.com/video",
                "https://a.bilivideo.com:444/video", "https://u:p@a.bilivideo.com/video",
                "https://@a.bilivideo.com/video", "https://a.bilivideo.com.evil.example/video",
                "https://other.akamaized.net/file", "https://synthetic-non-media.bilibili.com/fixture",
                "https://example.org/", "https://127.0.0.1/media", "/x%0a", "/x#f"})
            org.junit.Assert.assertNull(bad, ShortMediaOrigin.redirect(origin, bad));
        assertEquals(origin.resolve("/path"), ShortMediaOrigin.redirect(origin, "/path"));
        assertEquals(2, ShortMediaOrigin.candidates("http://a.bilivideo.com/video",
                java.util.Arrays.asList("https://other.example/a", origin.toString(),
                        "https://a.mcdn.bilivideo.cn:8082/media")).size());
        org.junit.Assert.assertTrue(ShortMediaOrigin.candidates("https://arbitrary.example/media", null).isEmpty());
    }

    @Test public void enhancedProxyRefusesLoopAndForeignHopThenUsesAnonymousBackup() throws Exception {
        java.util.List<String> paths = new java.util.concurrent.CopyOnWriteArrayList<>();
        okhttp3.Interceptor fixture = chain -> {
            okhttp3.Request request = chain.request();
            assertEquals("bytes=2-2", request.header("Range"));
            assertEquals(null, request.header("Cookie"));
            assertEquals(null, request.header("Authorization"));
            String path = request.url().encodedPath();
            paths.add(path);
            okhttp3.Response.Builder response = new okhttp3.Response.Builder().request(request)
                    .protocol(okhttp3.Protocol.HTTP_1_1).message("fixture");
            if (path.equals("/final")) return response.code(206).header("Content-Range","bytes 2-2/3")
                    .header("Content-Length","1").body(okhttp3.ResponseBody.create(null, new byte[]{17})).build();
            String target = path.equals("/loop") ? "/loop" : path.equals("/bad") ? "https://unlisted.example/no"
                    : "https://upos-sz-mirrorakam.akamaized.net/final";
            return response.code(302).header("Location",target).header("Set-Cookie","ignored=fixture; Path=/")
                    .body(okhttp3.ResponseBody.create(null, new byte[0])).build();
        };
        String base = "https://a.bilivideo.com";
        try (DashPlaybackProxy proxy = DashPlaybackProxy.checkedShortMedia(base + "/loop",
                java.util.Arrays.asList(base + "/bad",base + "/backup"), fixture)) {
            assertTrack(proxy.url(),17);
        }
        assertEquals(java.util.Arrays.asList("/loop","/bad","/backup","/final"),paths);
    }
}
