package com.RobinNotBad.BiliClient.hiwear;

import android.graphics.Bitmap;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.net.InetAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import okhttp3.*;
import org.json.JSONObject;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import static org.junit.Assert.*;

@org.junit.runner.RunWith(org.robolectric.RobolectricTestRunner.class)
@org.robolectric.annotation.Config(sdk = 33)
@org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)
public class HiwearPublicFilesTest {
    @Rule public TemporaryFolder temp = new TemporaryFolder();
    private static final String IMAGE = "https://bbs.hiwear.net/data/avatars/m/0/1.png";
    private static final String FILE = "https://files.example.org/release.zip";

    @Test public void parserAndResolverRejectAmbiguousAndNonPublicTargets() throws Exception {
        List<String> files = new ArrayList<>();
        List<String> shares = new ArrayList<>();
        HiwearPublicFiles.extract("[url=" + FILE + "]合成包[/url] " + FILE + " https://127.0.0.1/a.zip https://pan.baidu.com/s/test https://pan.baidu.com.evil.org/s/test", files, shares);
        assertEquals(java.util.Collections.singletonList("https://pan.baidu.com/s/test"),shares);
        assertEquals(java.util.Collections.singletonList(FILE), files);
        for (String url : new String[]{"http://files.example.org/a.zip","https://user@files.example.org/a.zip",
                "https://files.example.org:444/a.zip",FILE+"#fragment","https://bbs.hiwear.net/a.zip",
                "https://127.0.0.1/a.zip","https://[::1]/a.zip","https://example.org/a%2fb.zip",
                "https://files.example.org/a.html"}) assertNull(url, HiwearPublicFiles.validate(url,false));
        for (String address : new String[]{"0.0.0.0","127.0.0.1","10.1.2.3","169.254.169.254",
                "192.168.0.1","100.64.0.1","::1","fd00::1","fe80::1","2001:db8::1","2002:7f00:1::","3fff::1"})
            assertFalse(address, HiwearPublicFiles.routable(InetAddress.getByName(address)));
        assertNotNull(HiwearPublicFiles.validate(FILE+"?signature=a%2Fb%2Ec",false));
        assertNull(HiwearPublicFiles.validate(FILE+"?signature=a%0Ab",false));
        assertNotNull(HiwearPublicFiles.validate(IMAGE,true));
        assertNull(HiwearPublicFiles.validate(IMAGE.replace("bbs.hiwear.net","example.org"),true));
        assertNull(HiwearPublicFiles.validate(IMAGE.replace("avatars","other"),true));
    }

    @Test public void publicResolverRejectsAllMixedRecordSetsRatherThanFiltering() throws Exception {
        InetAddress v4 = InetAddress.getByAddress(new byte[]{8,8,8,8});
        InetAddress v6 = InetAddress.getByName("2606:4700:4700::1111");
        InetAddress private4 = InetAddress.getByAddress(new byte[]{10,0,0,1});
        InetAddress special6 = InetAddress.getByName("3fff::1");
        java.util.List<InetAddress> allowed=java.util.Arrays.asList(v4,v6);
        assertEquals(allowed,HiwearPublicFiles.publicDns(host -> allowed).lookup("test.invalid"));
        for (java.util.List<InetAddress> records : java.util.Arrays.asList(
                java.util.Arrays.asList(v4,special6),java.util.Arrays.asList(private4,v6),
                java.util.Arrays.asList(v6,private4),java.util.Collections.<InetAddress>emptyList())) {
            try {
                HiwearPublicFiles.publicDns(host -> records).lookup("test.invalid");
                fail("mixed or empty DNS response must not connect");
            } catch (java.net.UnknownHostException expected) {}
        }
    }

    private static byte[] archive(String... names) throws Exception {
        ByteArrayOutputStream out=new ByteArrayOutputStream();
        try(java.util.zip.ZipOutputStream zip = new java.util.zip.ZipOutputStream(out)){
            for(String name:names){
                zip.putNextEntry(new java.util.zip.ZipEntry(name));
                zip.write(new byte[]{1,2,3});
                zip.closeEntry();
            }
        }
        return out.toByteArray();
    }

    @Test public void externalFormatAndMimeMismatchesNeverCreateHistory() throws Exception {
        HiwearSessions.Handle handle=signed();
        String[][] cases={
                {"not-audio.mp3","text/plain"}, {"not-audio.mp3","audio/mpeg"},
                {"not-audio.flac","audio/flac"}, {"not-audio.wav","audio/wav"},
                {"not-video.mp4","video/mp4"}, {"not-video.mkv","video/x-matroska"},
                {"not-video.webm","video/webm"}, {"not-archive.rar","application/vnd.rar"},
                {"not-archive.7z","application/x-7z-compressed"}, {"not-archive.tar","application/x-tar"},
                {"not-archive.gz","application/gzip"}, {"not-archive.apk","application/zip"},
                {"not-archive.xapk","application/zip"}, {"not-archive.apks","application/zip"},
                {"not-archive.zip","application/zip"}, {"not-doc.docx","application/zip"},
                {"not-book.epub","application/epub+zip"}, {"not-image.bmp","image/bmp"}
        };
        for(String[] item:cases){
            byte[] bytes="ordinary text, certainly not a file of this declared format".getBytes(StandardCharsets.UTF_8);
            OkHttpClient fixture=new OkHttpClient.Builder().addInterceptor(chain ->
                    HiwearTransferTest.res(chain.request(),200,item[1],bytes,null)).build();
            try {
                new HiwearAttachmentTransfer(fixture).savePublic(new HiwearAttachmentTransfer.Job(),handle,
                        "https://files.example.org/"+item[0],temp.getRoot(),null);
                fail(item[0]);
            } catch(IOException expected){}
            assertTrue(item[0],HiwearDownloadFiles.history(temp.getRoot()).isEmpty());
        }

        byte[] valid=archive("fixture.txt");
        byte[] packageBytes=archive("AndroidManifest.xml");
        // A valid ZIP structure is not automatically an Android package by its suffix.
        File local=temp.newFile("fixture.bin");
        Files.write(local.toPath(),valid);
        HiwearPublicFileFormat.verify(local,"application/zip","fixture.zip",() -> {});
        try {
            HiwearPublicFileFormat.verify(local,"application/zip","fixture.apk",() -> {});
            fail("absent manifest");
        } catch(IOException expected){}
        Files.write(local.toPath(),packageBytes);
        HiwearPublicFileFormat.verify(local,"application/zip","fixture.apk",() -> {});
        try {
            HiwearPublicFileFormat.verify(local,"text/plain","fixture.apk",() -> {});
            fail("wrong declared type");
        } catch(IOException expected){}
        Files.write(local.toPath(),new byte[]{(byte)0xc3,0x28});
        try {
            HiwearPublicFileFormat.verify(local,"text/plain","fixture.txt",() -> {});
            fail("malformed UTF-8");
        } catch(IOException expected){}
    }

    private HiwearSessions.Handle signed() {
        HiwearSessions s = new HiwearSessions(new HiwearSessionsTest.Mem());
        HiwearSessions.Handle h = s.begin("alpha", false, false);
        h.saveFromResponse(HiwearSessions.ORIGIN, HiwearSessionsTest.jar(false));
        assertTrue(h.stageConfirmation("alpha"));
        assertTrue(h.acceptConfirmation());
        return h;
    }

    @Test public void explicitDownloadUsesPrivateHistoryAndNeverFollowsRedirect() throws Exception {
        HiwearSessions.Handle h = signed();
        AtomicInteger calls = new AtomicInteger();
        byte[] zip = archive("test.txt");
        OkHttpClient base = new OkHttpClient.Builder().cookieJar(h).addInterceptor(chain -> {
            assertNull(chain.request().header("Cookie"));
            assertNull(chain.request().header("Authorization"));
            int attempt = calls.incrementAndGet();
            return HiwearTransferTest.res(chain.request(), attempt == 1 ? 302 : 200, "application/zip",
                    attempt == 2 ? new byte[]{1,2} : zip, attempt == 1 ? "https://127.0.0.1/x.zip" : null);
        }).build();
        assertSame(CookieJar.NO_COOKIES, HiwearPublicFiles.anonymous(base).cookieJar());
        HiwearAttachmentTransfer transfer = new HiwearAttachmentTransfer(base);
        for (int i=1; i<=2; i++) {
            try { transfer.savePublic(new HiwearAttachmentTransfer.Job(),h,FILE,temp.getRoot(),null); fail(); }
            catch (IOException denied) { assertEquals(i,calls.get()); }
            assertTrue(HiwearDownloadFiles.history(temp.getRoot()).isEmpty());
        }
        List<Long> progress = new ArrayList<>();
        File saved = transfer.savePublic(new HiwearAttachmentTransfer.Job(), h, FILE, temp.getRoot(),
                (n,total) -> progress.add(n));
        assertArrayEquals(zip, Files.readAllBytes(saved.toPath()));
        assertEquals(Long.valueOf(zip.length),progress.get(progress.size()-1));
        assertTrue(HiwearDownloadFiles.history(temp.getRoot()).contains(saved));
        assertEquals("image/png", HiwearAttachmentCatalog.normalizedMime("image/png; charset=utf-8"));
        assertNull(HiwearAttachmentCatalog.normalizedMime("image/png; text/html"));
        assertNull(HiwearAttachmentCatalog.normalizedMime("text/plain; charset=\"invalid"));
    }

    @Test public void profileUsesVerifiedIdentityAndBoundedAnonymousAvatar() throws Exception {
        HiwearSessions.Handle h = signed();
        ByteArrayOutputStream image = new ByteArrayOutputStream();
        Bitmap.createBitmap(4,4,Bitmap.Config.ARGB_8888).compress(Bitmap.CompressFormat.PNG,100,image);
        String json = new JSONObject().put("result",true).put("username","alpha").put("id",1)
                .put("iconUrl",IMAGE).put("displayText","合成头衔").put("postCount",7).put("trophyPoints",8)
                .put("registrationTime",1000L).put("lastActivityTime",2000L).put("isOnline",true).toString();
        AtomicInteger images = new AtomicInteger();
        OkHttpClient fake = new OkHttpClient.Builder().addInterceptor(chain -> {
            Request request = chain.request();
            if ("POST".equals(request.method()))
                return HiwearTransferTest.res(request,200,"application/json",json.getBytes(StandardCharsets.UTF_8),null);
            assertEquals(IMAGE,request.url().toString());
            assertNull(request.header("Cookie"));
            assertNull(request.header("Authorization"));
            int attempt = images.incrementAndGet();
            return HiwearTransferTest.res(request,200,attempt == 2 ? "text/html" : "image/png",
                    attempt == 3 ? new byte[262145] : image.toByteArray(),null);
        }).build();
        HiwearAccountClient.Receipt receipt = new HiwearAccountClient(fake).interact(h,null,
                HiwearAccountClient.Action.PROFILE,new HiwearCallSlot());
        assertArrayEquals(image.toByteArray(),receipt.avatar);
        for(String text : new String[]{"alpha","ID 1","合成头衔","发帖 7","奖杯 8","注册于","最后活跃","在线"})
            assertTrue(text,receipt.message.contains(text));
        assertNull(HiwearPublicFiles.avatar(fake,IMAGE,new HiwearCallSlot()));
        assertNull(HiwearPublicFiles.avatar(fake,IMAGE,new HiwearCallSlot()));
    }

    @Test public void inlineImageIsExplicitAnonymousSingleUseBoundedAndCancellable() throws Exception {
        String url = "https://files.example.org/photo.png";
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        Bitmap.createBitmap(800, 400, Bitmap.Config.ARGB_8888).compress(Bitmap.CompressFormat.PNG, 100, bytes);
        AtomicInteger calls = new AtomicInteger();
        OkHttpClient fake = new OkHttpClient.Builder().addInterceptor(chain -> {
            assertNull(chain.request().header("Cookie"));
            assertNull(chain.request().header("Authorization"));
            int n = calls.incrementAndGet();
            return HiwearTransferTest.res(chain.request(), n == 2 ? 302 : 200,
                    n == 3 ? "image/jpeg" : "image/png", n == 4 ? new byte[262145] : bytes.toByteArray(),
                    n == 2 ? "https://other.example.org/photo.png" : null);
        }).build();
        assertTrue(HiwearPublicFiles.previewable(url));
        for (String rejected : new String[]{FILE, IMAGE, "https://127.0.0.1/t.png", "http://files.example.org/t.jpg"})
            assertNull(new HiwearPublicFiles.Preview().load(fake, rejected));
        HiwearPublicFiles.Preview retired = new HiwearPublicFiles.Preview();
        retired.cancel();
        assertNull(retired.load(fake, url));
        assertEquals(0, calls.get());
        HiwearPublicFiles.Preview active = new HiwearPublicFiles.Preview();
        Bitmap bitmap = active.load(fake, url);
        assertEquals(400, bitmap.getWidth());
        assertEquals(200, bitmap.getHeight());
        assertNull(active.load(fake, url));
        assertEquals(1, calls.get());
        for (int i = 0; i < 3; i++) assertNull(new HiwearPublicFiles.Preview().load(fake, url));
        assertNull(new HiwearPublicFiles.Preview().load(fake, url.replace(".png", ".jpg")));
        assertEquals(5, calls.get());
    }

    @Test public void repeatedPreviewPoolsReleaseKeepAliveSocketsOnBodyClose() throws Exception {
        java.lang.reflect.Field field = HiwearPublicFiles.Preview.class.getDeclaredField("pool");
        field.setAccessible(true);
        try (java.net.ServerSocket server = new java.net.ServerSocket(0, 2, InetAddress.getByName("127.0.0.1"))) {
            server.setSoTimeout(5000);
            java.util.concurrent.FutureTask<Void> replies = new java.util.concurrent.FutureTask<>(() -> {
                for (int i = 0; i < 3; i++) {
                    try (java.net.Socket peer = server.accept()) {
                        peer.setSoTimeout(5000);
                        java.io.BufferedReader input = new java.io.BufferedReader(
                                new java.io.InputStreamReader(peer.getInputStream(), StandardCharsets.US_ASCII));
                        String line;
                        while ((line = input.readLine()) != null && !line.isEmpty()) { /* headers */ }
                        peer.getOutputStream().write(("HTTP/1.1 200 OK\r\nContent-Length: 1\r\n"
                                + "Connection: keep-alive\r\n\r\nx").getBytes(StandardCharsets.US_ASCII));
                        assertEquals("socket must retire without the server closing first", -1, input.read());
                    }
                }
                return null;
            });
            Thread responder = new Thread(replies, "preview-local-fixture");
            responder.setDaemon(true);
            responder.start();
            // Exercise the actual pool separately. The production URL guard must never admit loopback.
            for (int i = 0; i < 3; i++) {
                ConnectionPool pool = (ConnectionPool) field.get(new HiwearPublicFiles.Preview());
                OkHttpClient local = new OkHttpClient.Builder().proxy(java.net.Proxy.NO_PROXY).connectionPool(pool).build();
                try (Response r = local.newCall(new Request.Builder()
                        .url("http://127.0.0.1:" + server.getLocalPort() + "/test").build()).execute()) {
                    assertEquals("x", r.body().string());
                }
                assertEquals(0, pool.idleConnectionCount());
                assertEquals(0, pool.connectionCount());
            }
            replies.get(6, java.util.concurrent.TimeUnit.SECONDS);
        }
    }
}
