package com.RobinNotBad.BiliClient.util;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import android.content.Context;
import android.content.SharedPreferences;

import androidx.test.core.app.ApplicationProvider;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;

import java.util.Collections;
import java.util.List;

import okhttp3.Cookie;
import okhttp3.HttpUrl;

/** HiWear 登录 Cookie 的过滤与持久化序列化口径。 */
@RunWith(RobolectricTestRunner.class)
public class HiwearCookieJarTest {

    private SharedPreferences sp;
    private SharedPreferences previous;

    @Before
    public void setUp() {
        Context context = ApplicationProvider.getApplicationContext();
        sp = context.getSharedPreferences("hiwear_cookie_test", Context.MODE_PRIVATE);
        sp.edit().clear().commit();
        previous = SharedPreferencesUtil.sharedPreferences;
        SharedPreferencesUtil.sharedPreferences = sp;
        HiwearPrivateStore.write(null, HiwearCookieJar.FILE_NAME, "");
        HiwearCookieJar.get().clear();
        HiwearCookieJar.get().resetCacheForTests();
    }

    @After
    public void tearDown() {
        HiwearCookieJar.get().clear();
        HiwearPrivateStore.write(null, HiwearCookieJar.FILE_NAME, "");
        HiwearCookieJar.get().resetCacheForTests();
        sp.edit().clear().commit();
        SharedPreferencesUtil.sharedPreferences = previous;
    }

    @Test
    public void keepsOnlyXenforoAuthCookies() {
        assertTrue(HiwearCookieJar.isAuthCookieName("xf_user"));
        assertTrue(HiwearCookieJar.isAuthCookieName("xf_session"));
        assertTrue(HiwearCookieJar.isAuthCookieName("tfa_trust"));
        assertTrue(HiwearCookieJar.isAuthCookieName("xf_csrf"));
        assertTrue(HiwearCookieJar.isAuthCookieName("xf_tfa_trust"));
        assertFalse(HiwearCookieJar.isAuthCookieName("xf_other"));
        assertFalse(HiwearCookieJar.isAuthCookieName("acw_tc"));
        assertFalse(HiwearCookieJar.isAuthCookieName("cdn_sec_tc"));
        assertFalse(HiwearCookieJar.isAuthCookieName(""));
        assertFalse(HiwearCookieJar.isAuthCookieName(null));
    }

    @Test
    public void persistsAuthCookiesAndIgnoresGuestCookies() {
        HttpUrl url = HttpUrl.parse("https://bbs.hiwear.net/");
        assertNotNull(url);
        HiwearCookieJar jar = HiwearCookieJar.get();

        // 游客响应下发的 CDN 追踪 Cookie 不入库，避免把未登录误判成已登录
        Cookie guest = Cookie.parse(url, "acw_tc=guest; Path=/; Max-Age=3600");
        assertNotNull(guest);
        jar.saveFromResponse(url, Collections.singletonList(guest));
        assertFalse(jar.hasCookies());

        Cookie session = Cookie.parse(url, "xf_session=sess; Path=/; Max-Age=3600; HttpOnly");
        Cookie user = Cookie.parse(url, "xf_user=6339%2Ckey; Path=/; Max-Age=86400; HttpOnly");
        assertNotNull(session);
        assertNotNull(user);
        jar.saveFromResponse(url, Collections.singletonList(session));
        jar.saveFromResponse(url, Collections.singletonList(user));

        List<Cookie> sent = jar.loadForRequest(url);
        assertEquals(2, sent.size());
        assertTrue(jar.hasCookies());
        // 凭据只落 no_backup 文件，不写 SharedPreferences
        assertTrue(HiwearPrivateStore.read(null, HiwearCookieJar.FILE_NAME).contains("xf_user"));
        assertFalse(sp.contains(HiwearCookieJar.KEY_COOKIES));

        // 过期 / 被服务端删除的 Cookie 不再发送（xf_session 仍在，所以会话本身还在）
        Cookie expired = Cookie.parse(url, "xf_user=; Path=/; Max-Age=0");
        assertNotNull(expired);
        jar.saveFromResponse(url, Collections.singletonList(expired));
        List<Cookie> afterExpire = jar.loadForRequest(url);
        assertEquals(1, afterExpire.size());
        assertEquals("xf_session", afterExpire.get(0).name());

        // 退出登录清空
        jar.saveFromResponse(url, Collections.singletonList(user));
        assertTrue(jar.hasCookies());
        jar.clear();
        assertFalse(jar.hasCookies());
        assertFalse(HiwearPrivateStore.read(null, HiwearCookieJar.FILE_NAME).contains("xf_user"));
    }

    @Test
    public void roundTripsCookiesThroughJson() {
        HttpUrl url = HttpUrl.parse("https://bbs.hiwear.net/");
        assertNotNull(url);
        Cookie cookie = Cookie.parse(url, "xf_user=6339%2Cabc; Path=/; Max-Age=86400; HttpOnly; Secure");
        assertNotNull(cookie);
        String encoded = HiwearCookieJar.encodeCookies(Collections.singletonList(cookie));
        List<Cookie> decoded = HiwearCookieJar.decodeCookies(encoded);
        assertEquals(1, decoded.size());
        Cookie restored = decoded.get(0);
        assertEquals("xf_user", restored.name());
        assertEquals("6339%2Cabc", restored.value());
        assertEquals(cookie.domain(), restored.domain());
        assertEquals(cookie.path(), restored.path());
        assertEquals(cookie.expiresAt(), restored.expiresAt());
        assertTrue(restored.secure());
        assertTrue(restored.httpOnly());
        assertTrue(restored.matches(url));
    }

    @Test
    public void ignoresCorruptStoredData() {
        assertTrue(HiwearCookieJar.decodeCookies(null).isEmpty());
        assertTrue(HiwearCookieJar.decodeCookies("").isEmpty());
        assertTrue(HiwearCookieJar.decodeCookies("not json").isEmpty());
        assertTrue(HiwearCookieJar.decodeCookies("[{\"name\":\"xf_user\"}]").isEmpty());
    }

    @Test
    public void guestSessionCookieAloneIsNotLoggedIn() {
        HttpUrl url = HttpUrl.parse("https://bbs.hiwear.net/");
        Cookie session = Cookie.parse(url, "xf_session=guest; Path=/; Max-Age=3600");
        HiwearCookieJar.get().saveFromResponse(url, Collections.singletonList(session));
        assertFalse(HiwearCookieJar.get().hasCookies());
    }

    @Test
    public void thirdPartyResponsesCannotOverwriteHiwearSession() {
        HttpUrl site = HttpUrl.parse("https://bbs.hiwear.net/");
        HttpUrl evil = HttpUrl.parse("https://github.com/");
        HiwearCookieJar jar = HiwearCookieJar.get();
        Cookie login = Cookie.parse(site, "xf_user=6339%2Creal; Path=/; Max-Age=86400");
        jar.saveFromResponse(site, Collections.singletonList(login));

        // 站外下载源返回同名 Cookie：不能删掉/覆盖 HiWear 会话
        Cookie forged = Cookie.parse(evil, "xf_user=evil; Path=/; Max-Age=86400");
        jar.saveFromResponse(evil, Collections.singletonList(forged));
        List<Cookie> sent = jar.loadForRequest(site);
        assertEquals(1, sent.size());
        assertEquals("6339%2Creal", sent.get(0).value());

        // 即使请求来自 hiwear.net 子域，Domain 指向其它站点的 Cookie 也要拒绝
        HttpUrl sub = HttpUrl.parse("https://sub.hiwear.net/");
        Cookie badDomain = new Cookie.Builder()
                .name("xf_user").value("bad").domain("evil.com").path("/")
                .expiresAt(System.currentTimeMillis() + 3600_000L).build();
        jar.saveFromResponse(sub, Collections.singletonList(badDomain));
        assertEquals("6339%2Creal", jar.loadForRequest(site).get(0).value());
    }

    @Test
    public void onlySendsCookiesToHiwearHttpsOrigin() {
        HttpUrl site = HttpUrl.parse("https://bbs.hiwear.net/");
        HttpUrl github = HttpUrl.parse("https://github.com/");
        HttpUrl plain = HttpUrl.parse("http://bbs.hiwear.net/");
        HttpUrl sub = HttpUrl.parse("https://sub.hiwear.net/");
        HiwearCookieJar jar = HiwearCookieJar.get();
        Cookie user = Cookie.parse(site, "xf_user=6339%2Ckey; Path=/; Max-Age=86400; Secure; HttpOnly");
        jar.saveFromResponse(site, Collections.singletonList(user));
        assertEquals(1, jar.loadForRequest(site).size());
        // 站外、明文、子域请求一律不带 HiWear 会话 Cookie
        assertTrue(jar.loadForRequest(github).isEmpty());
        assertTrue(jar.loadForRequest(plain).isEmpty());
        assertTrue(jar.loadForRequest(sub).isEmpty());
    }

    @Test
    public void migratesLegacySharedPreferencesCookieIntoNoBackupFile() {
        HttpUrl site = HttpUrl.parse("https://bbs.hiwear.net/");
        Cookie user = Cookie.parse(site, "xf_user=6339%2Clegacy; Path=/; Max-Age=3600");
        String legacy = HiwearCookieJar.encodeCookies(Collections.singletonList(user));
        HiwearPrivateStore.write(null, HiwearCookieJar.FILE_NAME, "");
        SharedPreferencesUtil.putString(HiwearCookieJar.KEY_COOKIES, legacy);
        HiwearCookieJar.get().resetCacheForTests();

        List<Cookie> sent = HiwearCookieJar.get().loadForRequest(site);
        assertEquals(1, sent.size());
        assertEquals("6339%2Clegacy", sent.get(0).value());
        assertTrue(HiwearPrivateStore.read(null, HiwearCookieJar.FILE_NAME).contains("xf_user"));
        assertFalse("迁移成功后应删除旧 SP 键", sp.contains(HiwearCookieJar.KEY_COOKIES));
    }

    @Test
    public void capsCookieCountAndRejectsOversizeValues() throws Exception {
        HttpUrl site = HttpUrl.parse("https://bbs.hiwear.net/");
        HiwearCookieJar jar = HiwearCookieJar.get();
        long expires = System.currentTimeMillis() + 3600_000L;
        List<Cookie> many = new java.util.ArrayList<>();
        for (int i = 0; i < 20; i++) {
            many.add(new Cookie.Builder().name("xf_session").value("v" + i)
                    .hostOnlyDomain("bbs.hiwear.net").path("/p" + i).expiresAt(expires).build());
        }
        jar.saveFromResponse(site, many);
        org.json.JSONArray stored = new org.json.JSONArray(
                HiwearPrivateStore.read(null, HiwearCookieJar.FILE_NAME));
        assertEquals(16, stored.length());
        assertEquals(1, jar.loadForRequest(site.resolve("/p15")).size());

        StringBuilder huge = new StringBuilder();
        for (int i = 0; i < 5000; i++) huge.append('x');
        Cookie oversize = new Cookie.Builder().name("xf_user").value(huge.toString())
                .hostOnlyDomain("bbs.hiwear.net").path("/").expiresAt(expires).build();
        jar.clear();
        jar.saveFromResponse(site, Collections.singletonList(oversize));
        assertFalse(jar.hasCookies());
    }

}
