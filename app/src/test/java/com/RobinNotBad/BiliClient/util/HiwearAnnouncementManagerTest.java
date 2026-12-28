package com.RobinNotBad.BiliClient.util;

import android.app.Activity;
import android.content.SharedPreferences;

import com.RobinNotBad.BiliClient.api.HiwearAnnouncementApi;
import com.RobinNotBad.BiliClient.model.HiwearAnnouncement;

import java.lang.reflect.Field;
import java.util.Queue;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import okhttp3.*;
import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.*;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import static org.junit.Assert.*;
import static com.RobinNotBad.BiliClient.util.HiwearAnnouncementManager.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33)
public class HiwearAnnouncementManagerTest {
    private final Queue<Runnable> io = new ConcurrentLinkedQueue<>(), main = new ConcurrentLinkedQueue<>();
    private final AtomicInteger calls = new AtomicInteger();
    private Activity menu, home;
    private SharedPreferences prefs, previous;
    private Object oldClient, oldIo, oldMain;
    private static final String AUTO = SharedPreferencesUtil.HIWEAR_ANNOUNCEMENT_AUTO_CHECK;
    private static final String OK = "hiwear_notice_success", FAIL = "hiwear_notice_failure";
    private static Field field(Class<?> type, String key) throws Exception {
        Field field = type.getDeclaredField(key);
        field.setAccessible(true);
        return field;
    }
    private static Object replace(Class<?> type, String key, Object value) throws Exception {
        Field f = field(type, key);
        Object old = f.get(null);
        f.set(null, value);
        return old;
    }
    private static Object swap(String key, Object value) throws Exception {
        return replace(HiwearAnnouncementManager.class, key, value);
    }
    @Before public void setup() throws Exception {
        menu = Robolectric.buildActivity(Activity.class).create().get();
        home = Robolectric.buildActivity(Activity.class).create().get();
        previous = SharedPreferencesUtil.sharedPreferences;
        prefs = menu.getSharedPreferences("notice-fixture", 0);
        prefs.edit().clear().commit();
        SharedPreferencesUtil.sharedPreferences = prefs;
        oldIo = swap("io", (Executor) io::add);
        oldMain = swap("main", (Executor) main::add);
        oldClient = replace(HiwearAnnouncementApi.class, "client", fixture(null, null, 200));
    }
    @After public void restore() throws Exception {
        prefs.edit().putBoolean(AUTO, false).commit();
        pause(menu);
        pause(home);
        swap("io", oldIo);
        swap("main", oldMain);
        replace(HiwearAnnouncementApi.class, "client", oldClient);
        SharedPreferencesUtil.sharedPreferences = previous;
    }

    private JSONObject post(int id, String tier) throws Exception {
        return new JSONObject().put("id", id).put("position", id).put("timestamp", id)
                .put("authorName", "Qcumber100")
                .put("content", "【公告】合成测试\n【公告类型】" + tier + "\n正文\n公告编号：" + id);
    }

    private OkHttpClient fixture(CountDownLatch arrived, CountDownLatch release, int code) throws Exception {
        JSONArray posts = new JSONArray().put(post(1, "重要公告")).put(post(9, "次要公告"))
                .put(post(2, "重要公告")).put(post(8, "滚动公告")).put(post(7, "  "))
                .put(post(6, "重要公告！")).put(post(5, "重要公告\n公告类型：重要公告"))
                .put(post(4, "重要公告\n公告状态：失效")).put(post(3, "重要公告").put("authorName", "fake"));
        String payload = new JSONObject().put("result", true).put("totalPostNum", 9)
                .put("posts", posts).toString();
        return new OkHttpClient.Builder().cookieJar(CookieJar.NO_COOKIES).addInterceptor(chain -> {
            calls.incrementAndGet();
            assertEquals(HiwearAnnouncementApi.ENDPOINT, chain.request().url().toString());
            assertNull(chain.request().header("Cookie"));
            assertNull(chain.request().header("Authorization"));
            okio.Buffer out = new okio.Buffer();
            chain.request().body().writeTo(out);
            assertTrue(out.readUtf8().contains("getThread"));
            if (arrived != null) {
                arrived.countDown();
                try { assertTrue(release.await(5, TimeUnit.SECONDS)); }
                catch (InterruptedException e) { throw new java.io.IOException(e); }
            }
            return new Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                    .code(code).message("fixture").body(ResponseBody.create(MediaType.parse("application/json"), payload)).build();
        }).build();
    }
    private HiwearAnnouncement pending() throws Exception {
        return (HiwearAnnouncement) field(HiwearAnnouncementManager.class, "pending").get(null);
    }
    @Test public void blankAndInvisibleContentCannotNotify() {
        for (String blank : new String[]{"", " ", "\u3000", "\u200b", "\u00a0"}) {
            HiwearAnnouncement item = HiwearAnnouncementParser.parse(6087, "",
                    "【公告】测试\n【公告类型】重要公告\n" + blank + "\n公告编号：N", 1);
            item.postId = item.floor = 1;
            assertFalse(item.eligible("重要公告"));
        }
    }

    @Test public void defaultOnMixedOrderHostReplacementAndExplicitRead() throws Exception {
        assertFalse(prefs.contains(AUTO));
        assertTrue(enabled());
        autoCheck(menu);
        autoCheck(menu);
        assertEquals(1, io.size());
        io.remove().run();
        main.remove().run();
        assertEquals(2, calls.get());
        assertTrue(hasUnreadMinorNotice());
        assertTrue(prefs.contains(OK));
        assertEquals(2, pending().postId);
        autoCheck(home);
        pause(menu);
        assertTrue(io.isEmpty());
        assertTrue(unread(pending()));
        read(pending());
        assertNull(pending());
        autoCheck(home);
        assertTrue(io.isEmpty());
        HiwearAnnouncement minor = new HiwearAnnouncement();
        minor.postId = 9;
        minor.authorName = "Qcumber100";
        minor.number = "9";
        read(minor);
        assertFalse(hasUnreadMinorNotice());
        minor.postId = 20;
        assertFalse("same publisher and number", unread(minor));
        minor.authorName = "你滴勋宗";
        assertTrue(unread(minor));
    }
    @Test public void aliasReadMigratesBothSpellingsAndClearsOnlyMatchingBadge() {
        HiwearAnnouncement item = new HiwearAnnouncement();
        item.number = "T1";
        item.authorName = "qcumber100";
        String canonical = ",UWN1bWJlcjEwMDpUMQ==,";
        String lower = ",cWN1bWJlcjEwMDpUMQ==,";
        String other = ",UWN1bWJlcjEwMDpUMg==,";
        prefs.edit().putString("hiwear_notice_read", canonical).commit();
        assertFalse(unread(item));
        item.authorName = "Qcumber100";
        prefs.edit().putString("hiwear_notice_read", lower)
                .putString("hiwear_notice_minor", lower + canonical + other).commit();
        assertFalse(unread(item));
        read(item);
        item.authorName = "qcumber100";
        read(item);
        assertEquals(canonical, prefs.getString("hiwear_notice_read", ""));
        assertEquals(other, prefs.getString("hiwear_notice_minor", ""));
        item.number = "T2";
        assertTrue(unread(item));
        read(item);
        assertFalse(hasUnreadMinorNotice());
        assertEquals(other + canonical, prefs.getString("hiwear_notice_read", ""));
        assertEquals("qcumber100", item.authorName);
    }
    @Test public void busyHasNoCooldownButRealFailureDoes() throws Exception {
        AtomicBoolean busy = (AtomicBoolean) field(HiwearAnnouncementApi.class, "IN_FLIGHT").get(null);
        try {
            busy.set(true);
            autoCheck(menu);
            io.remove().run();
            main.remove().run();
            assertFalse(prefs.contains(OK) || prefs.contains(FAIL));
        } finally { busy.set(false); }
        replace(HiwearAnnouncementApi.class, "client", fixture(null, null, 403));
        autoCheck(menu);
        io.remove().run();
        main.remove().run();
        assertTrue(prefs.contains(FAIL));
        autoCheck(menu);
        assertTrue(io.isEmpty());
        assertTrue(enabled());
        for (long delay : new long[]{1800000, 21600000}) {
            assertTrue(cooling(10 + delay - 1, 10, delay));
            assertFalse(cooling(10 + delay, 10, delay));
            assertFalse(cooling(9, 10, delay));
        }
    }
    @Test public void offDuringTransportInvalidatesOldGenerationEvenAfterReenable() throws Exception {
        CountDownLatch arrived = new CountDownLatch(1), release = new CountDownLatch(1);
        replace(HiwearAnnouncementApi.class, "client", fixture(arrived, release, 200));
        autoCheck(menu);
        Thread worker = new Thread(io.remove());
        worker.start();
        try {
            assertTrue(arrived.await(5, TimeUnit.SECONDS));
            prefs.edit().putBoolean(AUTO, false).commit();
            assertNull(field(HiwearAnnouncementManager.class, "active").get(null));
            prefs.edit().putBoolean(AUTO, true).commit();
        } finally { release.countDown(); worker.join(6000); }
        assertFalse(worker.isAlive());
        main.remove().run();
        assertEquals(1, calls.get());
        assertFalse(prefs.contains(OK) || prefs.contains(FAIL) || hasUnreadMinorNotice());
        assertNull(pending());
        io.remove().run();
        autoCheck(home);
        main.remove().run();
        assertNull(pending());
        io.remove().run();
        main.remove().run();
        assertEquals(2, pending().postId);
        pause(home);
        prefs.edit().putBoolean(AUTO, false).commit();
        assertNull(pending());
    }

    @Test public void manualCheckWhileOffKeepsImportantBadgeWithoutArmingPopup() throws Exception {
        prefs.edit().putBoolean(AUTO, false).commit();
        HiwearAnnouncement item = HiwearAnnouncementParser.parse(6087,"",
                "【公告】离线\n【公告类型】重要公告\n正文\n公告编号：A", 1);
        item.authorName = "qcumber100";
        item.postId = item.floor = 1;
        manualResult(java.util.Collections.singletonList(item));
        assertTrue(hasUnreadNotice());
        assertFalse(hasUnreadMinorNotice());
        autoCheck(menu);
        assertNull(pending());
        assertTrue(io.isEmpty());
        assertFalse(prefs.contains(OK) || prefs.contains(FAIL));
        assertTrue(unread(item));
        item.authorName = "Qcumber100";
        read(item);
        assertFalse(hasUnreadNotice());
        assertFalse(unread(item));
    }
}
