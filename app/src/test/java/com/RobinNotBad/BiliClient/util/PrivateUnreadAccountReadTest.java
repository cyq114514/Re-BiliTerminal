package com.RobinNotBad.BiliClient.util;

import static org.junit.Assert.*;

import android.app.Application;
import android.content.Context;
import android.content.SharedPreferences;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

import java.io.IOException;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import okhttp3.HttpUrl;
import okhttp3.Interceptor;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Protocol;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;

/** Tests the real account-bound read builder and cookie-save interceptor; the terminal
 * fixture never performs network I/O, even for invalid or unexpected requests. */
@RunWith(RobolectricTestRunner.class)
@Config(manifest = Config.NONE, sdk = 33, application = Application.class)
public class PrivateUnreadAccountReadTest {
    private SharedPreferences previous, prefs;
    private AtomicReference<OkHttpClient> clients;
    private OkHttpClient priorClient;

    @Before @SuppressWarnings("unchecked") public void setUp() throws Exception {
        previous = SharedPreferencesUtil.sharedPreferences;
        prefs = RuntimeEnvironment.getApplication().getSharedPreferences("private-unread-fixture", Context.MODE_PRIVATE);
        prefs.edit().clear().commit();
        SharedPreferencesUtil.sharedPreferences = prefs;
        Field instance = NetWorkUtil.class.getDeclaredField("INSTANCE");
        instance.setAccessible(true);
        clients = (AtomicReference<OkHttpClient>) instance.get(null);
        priorClient = clients.get();
        login(101, "initial");
    }

    @After public void tearDown() {
        clients.set(priorClient);
        prefs.edit().clear().commit();
        SharedPreferencesUtil.sharedPreferences = previous;
        if (previous != null) NetWorkUtil.updateWebHeaders();
    }

    private static String pair(String name, String value) {
        return name + "=" + value;
    }

    private static void login(long mid, String label) {
        // Synthetic marker values only; all HTTP tests terminate in an in-process interceptor.
        AccountManager.importWebSession(new WebSession(0, mid,
                pair("DedeUserID", Long.toString(mid)) + "; " + pair("SESSDATA", label + "-synthetic"),
                label + "-token"));
    }

    private static Interceptor cookieSaver() throws Exception {
        Class<?> type = Class.forName(NetWorkUtil.class.getName() + "$CookieSaveInterceptor");
        Constructor<?> constructor = type.getDeclaredConstructor();
        constructor.setAccessible(true);
        return (Interceptor) constructor.newInstance();
    }

    private static Response reply(Request request, String field) {
        return new Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200)
                .message("offline").header("Set-Cookie", field + "; Domain=.bilibili.com")
                .body(ResponseBody.create(MediaType.parse("application/json"), "{\"code\":0,\"data\":{\"follow_unread\":1}}"))
                .build();
    }

    @Test public void privateScopeAcceptsOnlyExactEndpointOnEveryHop() throws Exception {
        long gen = NetWorkUtil.getAccountGeneration();
        Request privateRequest = NetWorkUtil.buildPrivateUnreadRequest(101, gen);
        assertEquals("GET", privateRequest.method());
        assertEquals(gen, privateRequest.tag(Long.class).longValue());
        assertTrue(privateRequest.header("Cookie").contains("DedeUserID=101"));
        Method require = NetWorkUtil.class.getDeclaredMethod("requireAccountReadHop", Request.class, HttpUrl.class);
        require.setAccessible(true);
        // These constructed URL objects exercise the exact scope guard, never an actual HTTP call.
        HttpUrl exact = new HttpUrl.Builder().scheme("https").host("api.vc.bilibili.com")
                .addPathSegments("session_svr/v1/session_svr/single_unread").build();
        assertEquals(exact, privateRequest.url());
        require.invoke(null, privateRequest, exact);
        for (HttpUrl target : new HttpUrl[]{
                exact.newBuilder().host("api.bilibili.com").build(),
                exact.newBuilder().scheme("http").port(80).build(),
                exact.newBuilder().port(444).build(),
                exact.newBuilder().encodedPath("/session_svr/v1/session_svr/get_sessions").build(),
                exact.newBuilder().addQueryParameter("other", "1").build(),
                exact.newBuilder().host("api.vc.bilibili.com.evil.invalid").build()}) {
            try {
                require.invoke(null, privateRequest, target);
                fail("cross-scope redirect allowed");
            } catch (InvocationTargetException e) {
                assertTrue(e.getCause() instanceof IOException);
            }
        }
        assertFalse(NetWorkUtil.isReadAccountOrigin(privateRequest.url()));
        HttpUrl feed = new HttpUrl.Builder().scheme("https").host("api.bilibili.com")
                .addPathSegments("x/msgfeed/unread").build();
        Request original = NetWorkUtil.buildReadAccountRequest(feed.toString(), 101, gen);
        try {
            require.invoke(null, original, privateRequest.url());
            fail("existing account-read scope widened");
        } catch (InvocationTargetException expected) {
            assertTrue(expected.getCause() instanceof IOException);
        }
    }

    @Test public void stalePrivateResponseCannotWriteCookieOrReturnBodyAfterABA() throws Exception {
        final long original = NetWorkUtil.getAccountGeneration();
        CountDownLatch entered = new CountDownLatch(1), release = new CountDownLatch(1);
        AtomicReference<Throwable> error = new AtomicReference<>();
        clients.set(new OkHttpClient.Builder().addInterceptor(cookieSaver()).addInterceptor(chain -> {
            Request request = chain.request();
            assertTrue(NetWorkUtil.isPrivateUnreadTarget(request.url()));
            assertEquals(original, request.tag(Long.class).longValue());
            assertTrue(request.header("Cookie").contains("DedeUserID=101"));
            entered.countDown();
            try {
                if (!release.await(5, TimeUnit.SECONDS)) throw new IOException("fixture timeout");
            } catch (InterruptedException e) { throw new IOException(e); }
            return reply(request, "stale_fixture_marker=old");
        }).build());
        Thread read = new Thread(() -> {
            try { NetWorkUtil.getPrivateUnreadForReadAccount(101, original, 1); }
            catch (Throwable e) { error.set(e); }
        });
        read.start();
        try {
            assertTrue(entered.await(5, TimeUnit.SECONDS));
            login(202, "other");
            login(101, "new-session");
        } finally {
            release.countDown();
            read.join(6000);
        }
        assertFalse(read.isAlive());
        assertTrue("old response must reject even after returning to the same uid", error.get() instanceof IOException);
        String current = AccountManager.currentWebSession().cookies;
        assertFalse(current.contains("stale_fixture_marker"));
        assertTrue(current.contains("new-session-synthetic"));
        // A stale pre-request receipt must not build any request with current cookie.
        try {
            NetWorkUtil.buildPrivateUnreadRequest(101, original);
            fail("stale request could be built");
        } catch (IOException expected) { }
    }

    @Test public void sameGenerationLegitimateCookieUpdateStillWorks() throws Exception {
        long gen = NetWorkUtil.getAccountGeneration();
        clients.set(new OkHttpClient.Builder().addInterceptor(cookieSaver()).addInterceptor(chain ->
                reply(chain.request(), "fresh_fixture_marker=ok")).build());
        assertEquals(1, NetWorkUtil.getPrivateUnreadForReadAccount(101, gen, 1)
                .getJSONObject("data").getInt("follow_unread"));
        assertTrue(AccountManager.currentWebSession().cookies.contains("fresh_fixture_marker=ok"));
    }
}
