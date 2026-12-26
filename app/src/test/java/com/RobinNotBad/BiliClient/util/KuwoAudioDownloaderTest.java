package com.RobinNotBad.BiliClient.util;

import static org.junit.Assert.*;

import android.content.Context;

import androidx.test.core.app.ApplicationProvider;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.util.ReflectionHelpers;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

import com.RobinNotBad.BiliClient.api.KuwoApi;

import okhttp3.HttpUrl;
import okhttp3.Interceptor;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Protocol;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;

@RunWith(RobolectricTestRunner.class)
public class KuwoAudioDownloaderTest {

    @Test public void magicHeaderCheckMatchesMeasuredFlacAndOggContainers() {
        byte[] flac = {'f', 'L', 'a', 'C', 0, 0, 0, 0};
        byte[] ogg = {'O', 'g', 'g', 'S', 0, 2};
        byte[] garbage = {0x55, (byte) 0x8b, 0x12, 0x7f, 0x40};
        assertTrue(KuwoAudioDownloader.hasExpectedAudioHeader("flac", flac, 4));
        assertFalse(KuwoAudioDownloader.hasExpectedAudioHeader("flac", garbage, 4));
        assertTrue(KuwoAudioDownloader.hasExpectedAudioHeader("ogg", ogg, 4));
        assertFalse(KuwoAudioDownloader.hasExpectedAudioHeader("ogg", flac, 4));
        assertFalse(KuwoAudioDownloader.hasExpectedAudioHeader("flac", flac, 3));
        assertFalse(KuwoAudioDownloader.hasExpectedAudioHeader("flac", null, 4));
        assertTrue(KuwoAudioDownloader.hasExpectedAudioHeader("mp3", garbage, 4));
    }

    @Test public void cachedPlaybackFileRequiresValidMagicAndBadCacheIsRemoved() throws Exception {
        Context ctx = ApplicationProvider.getApplicationContext();
        File dir = new File(ctx.getCacheDir(), "kuwo_stream");
        if (!dir.isDirectory()) assertTrue(dir.mkdirs() || dir.isDirectory());
        long rid = 987654321L;
        // 1) 合法 fLaC 头的播放缓存命中：不访问网络即可返回
        File good = new File(dir, rid + "_20201_flac");
        try (FileOutputStream out = new FileOutputStream(good)) {
            out.write(new byte[]{'f', 'L', 'a', 'C', 1, 2, 3, 4});
        }
        File hit = KuwoAudioDownloader.resolvePlaybackFile(ctx, rid, "20201.mflac", null);
        assertEquals(good.getAbsolutePath(), hit.getAbsolutePath());

        // 2) 非音频坏缓存（如 ekey 错误产生的乱码）被剔除并抛错，交给播放器回落明文档
        try (FileOutputStream out = new FileOutputStream(good)) {
            out.write(new byte[]{9, 9, 9, 9, 9, 9, 9, 9});
        }
        try {
            KuwoAudioDownloader.resolvePlaybackFile(ctx, rid, "20201.mflac", null);
            fail("bad cached flac must fail instead of being returned");
        } catch (IOException expected) {
            assertTrue(expected.getMessage().contains("缓存") || expected.getMessage().contains("校验"));
        }
        assertFalse(good.exists());

        // 3) 已取消时不做下载也不返回缓存
        try (FileOutputStream out = new FileOutputStream(good)) {
            out.write(new byte[]{'f', 'L', 'a', 'C', 1, 2, 3, 4});
        }
        try {
            KuwoAudioDownloader.resolvePlaybackFile(ctx, rid, "20201.mflac",
                    new KuwoAudioDownloader.CancelCheck() {
                        @Override public boolean isCancelled() { return true; }
                        @Override public void attach(okhttp3.Call call) { }
                    });
            fail("cancelled resolve must fail");
        } catch (IOException expected) {
            assertTrue(expected.getMessage().contains("已取消"));
        }
    }

    @Test public void cancellingNetworkScopeInterruptsBlockedStreamRead() throws Exception {
        final ServerSocket server = new ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"));
        server.setSoTimeout(5000);
        final NetworkCallScope scope = new NetworkCallScope();
        ExecutorService serverExec = Executors.newSingleThreadExecutor();
        ExecutorService clientExec = Executors.newSingleThreadExecutor();
        try {
            serverExec.submit(() -> {
                try (Socket s = server.accept()) {
                    OutputStream out = s.getOutputStream();
                    out.write(("HTTP/1.1 200 OK\r\nContent-Type: application/octet-stream\r\n"
                            + "Content-Length: 10000000\r\nConnection: close\r\n\r\n")
                            .getBytes(StandardCharsets.US_ASCII));
                    out.flush();
                    byte[] chunk = new byte[1024];
                    long deadline = System.currentTimeMillis() + 4000;
                    while (System.currentTimeMillis() < deadline) {
                        out.write(chunk);
                        out.flush();
                        Thread.sleep(25);
                    }
                } catch (Exception ignored) {
                    // Expected: client cancellation closes the socket while server is writing.
                }
            });
            Future<Boolean> reader = clientExec.submit(() -> {
                try (NetworkCallScope.Binding ignored = scope.bind()) {
                    OkHttpClient client = new OkHttpClient.Builder().build();
                    Request req = new Request.Builder()
                            .url("http://127.0.0.1:" + server.getLocalPort() + "/slow.flac").build();
                    okhttp3.Call call = NetworkCallScope.scopedCall(client, req);
                    try (Response resp = call.execute()) {
                        InputStream in = resp.body().byteStream();
                        byte[] buf = new byte[512];
                        while (in.read(buf) != -1) {
                            // keep reading until server stall or cancel
                        }
                        return false;
                    } catch (IOException e) {
                        return scope.isCancelled();
                    }
                } catch (Exception e) {
                    return scope.isCancelled();
                }
            });
            // 等服务端首块数据到达、客户端进入阻塞读后再取消
            Thread.sleep(350L);
            long cancelAt = System.nanoTime();
            scope.cancel();
            Boolean interrupted = reader.get(2500L, TimeUnit.MILLISECONDS);
            long cancelToDoneMs = (System.nanoTime() - cancelAt) / 1_000_000L;
            assertTrue("scope cancel should interrupt in-flight stream read", Boolean.TRUE.equals(interrupted));
            assertTrue("read must abort quickly, took " + cancelToDoneMs + "ms", cancelToDoneMs < 2000L);
        } finally {
            scope.cancel();
            server.close();
            serverExec.shutdownNow();
            clientExec.shutdownNow();
        }
    }

    // ---------- 假 HTTP 客户端驱动的链接与重定向安全测试（全程零真实网络） ----------

    private static Response jsonResponse(Request req, String json) {
        return new Response.Builder().request(req).protocol(Protocol.HTTP_1_1)
                .code(200).message("OK")
                .body(ResponseBody.create(MediaType.parse("application/json; charset=utf-8"), json))
                .build();
    }

    private static Response redirectResponse(Request req, String location) {
        return new Response.Builder().request(req).protocol(Protocol.HTTP_1_1)
                .code(302).message("Found").header("Location", location)
                .body(ResponseBody.create((MediaType) null, new byte[0]))
                .build();
    }

    private static Response bytesResponse(Request req, byte[] body) {
        return new Response.Builder().request(req).protocol(Protocol.HTTP_1_1)
                .code(200).message("OK")
                .body(ResponseBody.create(MediaType.parse("application/octet-stream"), body))
                .build();
    }

    private static String linkJson(String url) {
        return "{\"code\":200,\"data\":{\"bitrate\":320,\"format\":\"mp3\",\"url\":\"" + url + "\"}}";
    }

    private static void withFakeKuwoClient(okhttp3.Interceptor interceptor, ThrowingBody body) throws Exception {
        OkHttpClient old = ReflectionHelpers.getStaticField(KuwoApi.class, "sClient");
        OkHttpClient fake = new OkHttpClient.Builder()
                .followRedirects(false).followSslRedirects(false)
                .connectTimeout(2, TimeUnit.SECONDS).readTimeout(2, TimeUnit.SECONDS)
                .addInterceptor(interceptor).build();
        ReflectionHelpers.setStaticField(KuwoApi.class, "sClient", fake);
        try {
            body.run(fake);
        } finally {
            ReflectionHelpers.setStaticField(KuwoApi.class, "sClient", old);
        }
    }

    private interface ThrowingBody {
        void run(OkHttpClient fake) throws Exception;
    }

    private static void assertIoFailure(ThrowingRunnable action, String messagePart) {
        try {
            action.run();
            fail("expected IOException");
        } catch (Throwable t) {
            for (Throwable c = t; c != null; c = c.getCause()) {
                if (c instanceof IOException) {
                    if (messagePart != null && (c.getMessage() == null || !c.getMessage().contains(messagePart))) {
                        fail("expected message containing " + messagePart + " but was: " + c.getMessage());
                    }
                    return;
                }
            }
            throw new AssertionError("expected IOException cause but got " + t, t);
        }
    }

    private interface ThrowingRunnable {
        void run() throws Exception;
    }

    @Test public void clientDisablesAutomaticRedirectsAndDownloaderFollowsSafeSubdomainHop() throws Exception {
        final List<String> requested = new ArrayList<>();
        final byte[] bodyBytes = new byte[]{'I', 'D', '3', 3, 1, 2, 3, 4, 5, 6};
        withFakeKuwoClient(chain -> {
            Request req = chain.request();
            String u = req.url().toString();
            requested.add(u);
            HttpUrl httpUrl = req.url();
            if ("mobi.kuwo.cn".equals(httpUrl.host())) return jsonResponse(req, linkJson("https://cdn1.kuwo.cn/start.mp3"));
            if ("cdn1.kuwo.cn".equals(httpUrl.host())) return redirectResponse(req, "https://cdn2.kuwo.cn/next.mp3");
            if ("cdn2.kuwo.cn".equals(httpUrl.host())) return bytesResponse(req, bodyBytes);
            throw new AssertionError("unexpected upstream request: " + u);
        }, fake -> {
            assertFalse(fake.followRedirects());
            assertFalse(fake.followSslRedirects());
            assertFalse(KuwoApi.httpClient().followRedirects());
            assertFalse(KuwoApi.httpClient().followSslRedirects());

            File target = new File(targetDir(), "safe-download-test.mp3");
            target.delete();
            KuwoAudioDownloader.download(555L, "320.mp3", target, null, null);
            assertTrue(target.isFile());
            assertEquals(bodyBytes.length, target.length());
            assertEquals(3, requested.size());
            assertEquals("https://cdn2.kuwo.cn/next.mp3", requested.get(2));
            target.delete();
        });
    }

    private static String targetDir() {
        return ApplicationProvider.getApplicationContext().getCacheDir().getAbsolutePath();
    }

    @Test public void unsafeDownloadRedirectsAreNeverRequestedOverNetwork() throws Exception {
        String[] badLocations = {
                "http://cdn2.kuwo.cn/downgrade.mp3",
                "https://unrelated-evil.example/x.mp3",
                "https://192.168.1.50/internal.mp3",
                "https://cdn2.kuwo.cn:8443/other-port.mp3"
        };
        for (final String bad : badLocations) {
            final List<String> requested = new ArrayList<>();
            withFakeKuwoClient(chain -> {
                Request req = chain.request();
                requested.add(req.url().toString());
                if ("mobi.kuwo.cn".equals(req.url().host())) {
                    return jsonResponse(req, linkJson("https://cdn1.kuwo.cn/start.mp3"));
                }
                if ("https://cdn1.kuwo.cn/start.mp3".equals(req.url().toString())) {
                    return redirectResponse(req, bad);
                }
                fail("unsafe redirect target must never be fetched: " + bad);
                return null;
            }, fake -> {
                File target = new File(ApplicationProvider.getApplicationContext().getCacheDir(), "bad-redirect.mp3");
                target.delete();
                assertIoFailure(() -> KuwoAudioDownloader.download(556L, "320.mp3", target, null, null), "重定向");
                assertFalse(target.exists());
                assertEquals("unsafe target must not produce extra HTTP requests for " + bad, 2, requested.size());
            });
        }
    }

    @Test public void privateDownloadLinksAndLyricRedirectsAreRejectedBeforeFetch() throws Exception {
        for (final String badUrl : new String[]{"http://127.0.0.1/private.mp3", "https://169.254.169.254/m", "ftp://cdn.kuwo.cn/a.mp3"}) {
            final List<String> requested = new ArrayList<>();
            withFakeKuwoClient(chain -> {
                Request req = chain.request();
                requested.add(req.url().toString());
                return jsonResponse(req, linkJson(badUrl));
            }, fake -> {
                assertIoFailure(() -> KuwoApi.getDownloadLink(557L, 320, "mp3", null), "下载链接");
                assertEquals(1, requested.size());
            });
        }

        final List<String> lyricRequested = new ArrayList<>();
        withFakeKuwoClient(chain -> {
            Request req = chain.request();
            lyricRequested.add(req.url().toString());
            return redirectResponse(req, "http://evil.example/lyric.bin");
        }, fake -> {
            assertIoFailure(() -> ReflectionHelpers.callStaticMethod(KuwoApi.class, "fetchLyricBytes",
                    ReflectionHelpers.ClassParameter.from(long.class, 558L)), null);
            assertEquals("unsafe lyric redirect must not fetch second hop", 1, lyricRequested.size());
        });
    }
}
