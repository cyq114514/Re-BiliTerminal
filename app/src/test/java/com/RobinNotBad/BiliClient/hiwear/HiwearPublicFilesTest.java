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
                "192.168.0.1","100.64.0.1","::1","fd00::1","fe80::1","2001:db8::1","2002:7f00:1::"})
            assertFalse(address, HiwearPublicFiles.routable(InetAddress.getByName(address)));
        assertNotNull(HiwearPublicFiles.validate(IMAGE,true));
        assertNull(HiwearPublicFiles.validate(IMAGE.replace("bbs.hiwear.net","example.org"),true));
        assertNull(HiwearPublicFiles.validate(IMAGE.replace("avatars","other"),true));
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
        byte[] zip = {80,75,3,4,5,6};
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
}
