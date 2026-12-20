package com.RobinNotBad.BiliClient.util;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import android.app.Application;
import android.content.Context;
import android.content.SharedPreferences;

import androidx.test.core.app.ApplicationProvider;

import org.json.JSONException;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.io.IOException;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Protocol;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;

@RunWith(RobolectricTestRunner.class)
@Config(application = Application.class)
public class NetWorkUtilRetryBudgetTest {
    private static final String URL = "https://example.invalid/fixture";
    private static final String HTML = "<!DOCTYPE html><html>fixture</html>";
    private static final String JSON = "{\"ok\": true}";
    private final AtomicInteger calls = new AtomicInteger();
    private AtomicReference<OkHttpClient> instance;
    private OkHttpClient previousClient;
    private SharedPreferences previousPreferences;
    private ArrayList<String> previousHeaders;
    private SharedPreferences preferences;

    @Before
    @SuppressWarnings("unchecked")
    public void setup() throws Exception {
        Field field = NetWorkUtil.class.getDeclaredField("INSTANCE");
        field.setAccessible(true);
        instance = (AtomicReference<OkHttpClient>) field.get(null);
        previousClient = instance.get();
        previousPreferences = SharedPreferencesUtil.sharedPreferences;
        previousHeaders = NetWorkUtil.webHeaders;
        Context context = ApplicationProvider.getApplicationContext();
        preferences = context.getSharedPreferences("retry-budget-test", Context.MODE_PRIVATE);
        preferences.edit().clear().putFloat(SharedPreferencesUtil.API_RETRY_INTERVAL_SECONDS, 0).apply();
        SharedPreferencesUtil.sharedPreferences = preferences;
        NetWorkUtil.webHeaders = headers("Cookie", "fixture=only", "User-Agent", "test");
    }

    @After
    public void restore() {
        if (instance != null) instance.set(previousClient);
        SharedPreferencesUtil.sharedPreferences = previousPreferences;
        if (previousHeaders != null) NetWorkUtil.webHeaders = previousHeaders;
    }

    @Test
    public void scopedFavoriteReadRejectsStaleSnapshotAndAbortsRetry() {
        long generation = NetWorkUtil.getAccountGeneration();
        String cookie = "test-account=offline-fixture";
        Request fixture = new Request.Builder().url(URL).get()
                .header("Cookie", cookie).tag(Long.class, generation).build();
        use((request, call) -> {
            assertEquals("GET", request.method());
            assertEquals(cookie, request.header("Cookie"));
            assertEquals(Long.valueOf(generation), request.tag(Long.class));
            NetWorkUtil.bumpAccountGeneration();
            return response(request, 200, "text/html", HTML);
        });
        assertThrows(IOException.class, () -> NetWorkUtil.readJsonForAccount(fixture, generation, 2));
        assertEquals(1, calls.get());
        assertThrows(IOException.class, () -> NetWorkUtil.readJsonForAccount(fixture, generation, 2));
        assertEquals(1, calls.get());
    }

    @Test
    public void scopedFavoriteOriginRequiresExactHostStandardPortAndHttps() {
        okhttp3.HttpUrl accepted = new okhttp3.HttpUrl.Builder().scheme("https")
                .host(NetWorkUtil.ACCOUNT_READ_API_HOST).addPathSegment("fixture").build();
        assertTrue(NetWorkUtil.isReadAccountOrigin(accepted));
        assertTrue(!NetWorkUtil.isReadAccountOrigin(accepted.newBuilder().scheme("http").port(80).build()));
        assertTrue(!NetWorkUtil.isReadAccountOrigin(accepted.newBuilder().port(444).build()));
        assertTrue(!NetWorkUtil.isReadAccountOrigin(accepted.newBuilder().host("example.invalid").build()));
        assertTrue(!NetWorkUtil.isReadAccountOrigin(accepted.newBuilder()
                .host(NetWorkUtil.ACCOUNT_READ_API_HOST + ".example.invalid").build()));
        assertTrue(!NetWorkUtil.isReadAccountOrigin(null));
        // The valid origin is checked as a value only; an anonymous request is never built or sent.
        assertThrows(IOException.class, () -> NetWorkUtil.buildReadAccountRequest(accepted.toString(), 11,
                NetWorkUtil.getAccountGeneration()));
    }

    @Test
    public void accountReadRedirectCannotTransferCookieOffOriginOrWrongPort() {
        okhttp3.HttpUrl origin = accountReadFixtureOrigin();
        String allowedSibling = NetWorkUtil.ACCOUNT_READ_API_HOST.replaceFirst("^api", "www");
        verifyAccountRedirect(origin.newBuilder().host(allowedSibling).build().toString(), false);
        verifyAccountRedirect(origin.newBuilder().port(444).build().toString(), false);
        verifyAccountRedirect(origin.newBuilder().scheme("http").port(80).build().toString(), false);
    }

    @Test
    public void accountReadRedirectAllowsSameOriginButNotAfterAccountSwitch() throws Exception {
        long generation = NetWorkUtil.getAccountGeneration();
        useActualRedirects((request, call) -> {
            assertEquals("test-account=offline", request.header("Cookie"));
            if (call == 1) return redirect(request, "/offline-next");
            assertEquals("/offline-next", request.url().encodedPath());
            return response(request, 200, "application/json", JSON);
        });
        assertTrue(NetWorkUtil.readJsonForAccount(accountRedirectRequest(generation), generation, 2)
                .getBoolean("ok"));
        assertEquals(2, calls.get());

        verifyAccountRedirect("/offline-next", true);
    }

    private void verifyAccountRedirect(String location, boolean switchAccount) {
        long generation = NetWorkUtil.getAccountGeneration();
        calls.set(0);
        useActualRedirects((request, call) -> {
            assertEquals("No second request may reach the fixture", 1, call);
            if (switchAccount) NetWorkUtil.bumpAccountGeneration();
            return redirect(request, location);
        });
        assertThrows(IOException.class,
                () -> NetWorkUtil.readJsonForAccount(accountRedirectRequest(generation), generation, 2));
        assertEquals(1, calls.get());
    }

    private static okhttp3.HttpUrl accountReadFixtureOrigin() {
        // Construct first-party origin only as a URL value: the terminal interceptor returns every response.
        return new okhttp3.HttpUrl.Builder().scheme("https").host(NetWorkUtil.ACCOUNT_READ_API_HOST)
                .addPathSegment("offline-origin").build();
    }

    private static Request accountRedirectRequest(long generation) {
        return NetWorkUtil.markReadAccount(new Request.Builder().url(accountReadFixtureOrigin()).get()
                .header("Cookie", "test-account=offline"), generation).build();
    }

    private void useActualRedirects(Fixture fixture) {
        instance.set(null);
        instance.set(NetWorkUtil.getOkHttpInstance().newBuilder()
                .addInterceptor(chain -> fixture.handle(chain.request(), calls.incrementAndGet()))
                .build());
    }

    private static Response redirect(Request request, String location) {
        return response(request, 302, "text/plain", "").newBuilder().header("Location", location).build();
    }

    @Test
    public void defaultBudgetCountsEachHtmlResponseOnlyOnce() {
        use((request, call) -> response(request, 200, "text/html", HTML));
        assertThrows(JSONException.class, () -> NetWorkUtil.getJson(URL));
        assertEquals(5, calls.get());
    }

    @Test
    public void explicitBudgetOverridesConfigurationAndPreservesRequest() throws Exception {
        preferences.edit().putInt(SharedPreferencesUtil.API_RETRY_MAX_TIMES, 7).apply();
        use((request, call) -> {
            assertEquals("GET", request.method());
            assertEquals("fixture=session", request.header("Cookie"));
            assertEquals("tracking-value", request.header("X-Test"));
            assertNotNull(request.tag(Long.class));
            return response(request, 200, call == 1 ? "text/html" : "application/json",
                    call == 1 ? HTML : JSON);
        });
        assertTrue(NetWorkUtil.getJson(URL, headers("Cookie", "fixture=session", "X-Test", "tracking-value"), 2)
                .getBoolean("ok"));
        assertEquals(2, calls.get());
    }

    @Test
    public void explicitBudgetCanStopBeforeARecoverableResponse() {
        preferences.edit().putInt(SharedPreferencesUtil.API_RETRY_MAX_TIMES, 7).apply();
        use((request, call) -> response(request, 200, "text/html", HTML));
        assertThrows(JSONException.class, () -> NetWorkUtil.getJson(URL, headers(), 2));
        assertEquals(2, calls.get());
    }

    @Test
    public void noCookieEntryPointUsesConfiguredBudgetAndNeverAddsCookie() {
        preferences.edit().putInt(SharedPreferencesUtil.API_RETRY_MAX_TIMES, 3).apply();
        use((request, call) -> {
            assertNull(request.header("Cookie"));
            assertEquals("test", request.header("User-Agent"));
            return response(request, 200, "text/html", HTML);
        });
        assertThrows(JSONException.class, () -> NetWorkUtil.getJsonNoCookie(URL));
        assertEquals(3, calls.get());
    }

    @Test
    public void privacyEntryPointPreservesOnlyGeneratedDeviceCookie() throws Exception {
        preferences.edit().putBoolean(SharedPreferencesUtil.PRIVACY_MODE, true)
                .putString(SharedPreferencesUtil.cookies, "fixture=login")
                .putString("buvid3", "fixture-device").apply();
        use((request, call) -> {
            assertEquals("buvid3=fixture-device", request.header("Cookie"));
            // 即使 doctype 超出原始 GET 的 128 字节探测范围，JSON 仍能识别并重试。
            return response(request, 200, call == 1 ? "text/html" : "application/json",
                    call == 1 ? String.format("%160s", "") + HTML : JSON);
        });
        assertTrue(NetWorkUtil.getJsonPrivacy(URL).getBoolean("ok"));
        assertEquals(2, calls.get());
    }

    @Test
    public void connectionFailuresAndHtmlShareBudgetAndFinalIOExceptionPropagates() {
        IOException last = new IOException("last fixture failure");
        use((request, call) -> {
            if (call == 1) throw new IOException("first fixture failure");
            if (call == 2) return response(request, 200, "text/html", HTML);
            throw last;
        });
        assertSame(last, assertThrows(IOException.class, () -> NetWorkUtil.getJson(URL, headers(), 3)));
        assertEquals(3, calls.get());
    }

    @Test
    public void rawRangeMediaReturnsInOneAttemptAndKeepsItsBytes() throws Exception {
        use((request, call) -> {
            assertEquals("bytes=0-12", request.header("Range"));
            return response(request, 206, "application/octet-stream", "media fixture");
        });
        try (Response response = NetWorkUtil.get(URL, headers("Range", "bytes=0-12"))) {
            assertEquals(206, response.code());
            assertEquals("media fixture", response.body().string());
        }
        assertEquals(1, calls.get());
    }

    @Test
    public void rawHtmlRemainsAvailableAtEndOfExistingRawBudget() throws Exception {
        preferences.edit().putInt(SharedPreferencesUtil.API_RETRY_MAX_TIMES, 2).apply();
        use((request, call) -> response(request, 200, "text/html", HTML));
        try (Response response = NetWorkUtil.get(URL, headers())) {
            assertEquals(HTML, response.body().string());
        }
        assertEquals(2, calls.get());
    }

    @Test
    public void postNeverRepeatsAnActionOnHtml() throws Exception {
        use((request, call) -> {
            assertEquals("POST", request.method());
            return response(request, 200, "text/html", HTML);
        });
        try (Response response = NetWorkUtil.post(URL, "action=fixture", headers())) {
            assertEquals(HTML, response.body().string());
        }
        assertEquals(1, calls.get());
    }

    @Test public void cancelMp4StopsBothPlayUrlAndMediaRetriesWithoutPoisoningWorker() throws Exception {
        preferences.edit().putFloat(SharedPreferencesUtil.API_RETRY_INTERVAL_SECONDS, 30f).apply();
        Context context = ApplicationProvider.getApplicationContext();
        for (boolean playUrl : new boolean[]{true, false}) {
            calls.set(0);
            Mp4Resume task = new Mp4Resume(context.getCacheDir(), 18, () -> true);
            CountDownLatch first = new CountDownLatch(1);
            use((request, call) -> {
                first.countDown();
                return response(request, 200, "text/html", HTML);
            });
            FutureTask<Boolean> worker = new FutureTask<>(() -> {
                try (NetworkCallScope.Binding binding = task.bind()) {
                    if (playUrl) NetWorkUtil.getJson(URL);
                    else NetWorkUtil.get(URL).close();
                    return false;
                } catch (IOException expected) {
                    return !NetworkCallScope.cancellingScope();
                }
            });
            new Thread(worker).start();
            assertTrue(first.await(5, TimeUnit.SECONDS));
            task.cancel(18);
            assertTrue(worker.get(2, TimeUnit.SECONDS));
            assertEquals(1, calls.get());
        }
    }

    private static ArrayList<String> headers(String... entries) {
        return new ArrayList<>(Arrays.asList(entries));
    }

    private interface Fixture {
        Response handle(Request request, int call) throws IOException;
    }

    /** JVM 内拦截请求，不访问外网；走真实的公开 GET/POST 入口与 OkHttp Response 体。 */
    private void use(Fixture fixture) {
        instance.set(new OkHttpClient.Builder()
                .retryOnConnectionFailure(false)
                .addInterceptor(chain -> fixture.handle(chain.request(), calls.incrementAndGet()))
                .build());
    }

    private static Response response(Request request, int status, String type, String body) {
        return new Response.Builder().request(request).protocol(Protocol.HTTP_1_1)
                .code(status).message("fixture")
                .body(ResponseBody.create(MediaType.parse(type), body)).build();
    }
}
