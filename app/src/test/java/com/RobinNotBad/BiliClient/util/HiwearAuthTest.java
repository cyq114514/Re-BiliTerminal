package com.RobinNotBad.BiliClient.util;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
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

import okhttp3.Cookie;
import okhttp3.HttpUrl;

/** HiWear 登录态判定、资料缓存与退出登录清空口径。 */
@RunWith(RobolectricTestRunner.class)
public class HiwearAuthTest {

    private static final HttpUrl SITE = HttpUrl.parse("https://bbs.hiwear.net/");

    private SharedPreferences sp;
    private SharedPreferences previous;

    @Before
    public void setUp() {
        Context context = ApplicationProvider.getApplicationContext();
        sp = context.getSharedPreferences("hiwear_auth_test", Context.MODE_PRIVATE);
        sp.edit().clear().commit();
        previous = SharedPreferencesUtil.sharedPreferences;
        SharedPreferencesUtil.sharedPreferences = sp;
        HiwearPrivateStore.write(null, HiwearCookieJar.FILE_NAME, "");
        HiwearPrivateStore.write(null, HiwearAuth.FILE_NAME, "");
        HiwearCookieJar.get().resetCacheForTests();
        HiwearAuth.resetCacheForTests();
        HiwearAuth.clearSession();
    }

    @After
    public void tearDown() {
        HiwearAuth.clearSession();
        HiwearPrivateStore.write(null, HiwearCookieJar.FILE_NAME, "");
        HiwearPrivateStore.write(null, HiwearAuth.FILE_NAME, "");
        HiwearCookieJar.get().resetCacheForTests();
        HiwearAuth.resetCacheForTests();
        sp.edit().clear().commit();
        SharedPreferencesUtil.sharedPreferences = previous;
    }

    @Test
    public void loggedInNeedsBothSessionCookieAndUsername() {
        assertFalse(HiwearAuth.isLoggedIn());

        // 只有用户名、没有会话 Cookie 不算登录（例如两步验证还没完成）
        HiwearAuth.saveSession("qcumber100", "6339");
        assertFalse(HiwearAuth.isLoggedIn());

        saveSessionCookie();
        assertTrue(HiwearAuth.isLoggedIn());
        assertEquals("qcumber100", HiwearAuth.username());
        assertEquals("6339", HiwearAuth.userId());
    }

    @Test
    public void profileCacheSurvivesAndClearsWithSession() {
        HiwearAuth.saveSession("qcumber100", "6339");
        saveSessionCookie();
        HiwearAuth.saveProfile("https://bbs.hiwear.net/data/avatars/m/6/6339.jpg", "Lv2", 7,
                1797217672000L, 3);
        HiwearLikeStore.record(34807L, true, 2);

        assertEquals("https://bbs.hiwear.net/data/avatars/m/6/6339.jpg", HiwearAuth.iconUrl());
        assertEquals("Lv2", HiwearAuth.displayText());
        assertEquals(7, HiwearAuth.postCount());
        assertEquals(1797217672000L, HiwearAuth.registrationTime());
        assertEquals(3, HiwearAuth.trophyPoints());

        HiwearAuth.clearSession();
        assertFalse(HiwearAuth.isLoggedIn());
        assertEquals("", HiwearAuth.username());
        assertEquals("", HiwearAuth.userId());
        assertEquals("", HiwearAuth.iconUrl());
        assertEquals("", HiwearAuth.displayText());
        assertEquals(0, HiwearAuth.postCount());
        assertEquals(0L, HiwearAuth.registrationTime());
        assertEquals(0, HiwearAuth.trophyPoints());
        // 点赞属于账号态，退出后不能残留
        assertFalse(HiwearLikeStore.isLiked(34807L, false));
    }

    @Test
    public void firstVisitLoginPromptShowsOnceOnly() {
        // 未登录且从未询问过 -> 首次进入公告页要问
        assertTrue(HiwearAuth.shouldPromptLoginOnFirstVisit());
        HiwearAuth.markLoginPromptShown();
        assertFalse(HiwearAuth.shouldPromptLoginOnFirstVisit());

        // 已登录时无论是否问过都不弹
        SharedPreferencesUtil.putBoolean(HiwearAuth.KEY_LOGIN_PROMPT_SHOWN, false);
        assertTrue(HiwearAuth.shouldPromptLoginOnFirstVisit());
        HiwearAuth.saveSession("qcumber100", "6339");
        saveSessionCookie();
        assertFalse(HiwearAuth.shouldPromptLoginOnFirstVisit());

        // 退出登录也不会重置「已经问过」
        HiwearAuth.clearSession();
        SharedPreferencesUtil.putBoolean(HiwearAuth.KEY_LOGIN_PROMPT_SHOWN, true);
        assertFalse(HiwearAuth.shouldPromptLoginOnFirstVisit());
    }

    private void saveSessionCookie() {
        Cookie cookie = new Cookie.Builder()
                .name("xf_user")
                .value("6339,abc")
                .hostOnlyDomain("bbs.hiwear.net")
                .path("/")
                .expiresAt(System.currentTimeMillis() + 3600_000L)
                .build();
        HiwearCookieJar.get().saveFromResponse(SITE, Collections.singletonList(cookie));
    }

    @Test
    public void identityStoredInNoBackupNotSharedPreferences() {
        HiwearAuth.saveSession("qcumber100", "6339");
        assertFalse(sp.contains(HiwearAuth.KEY_USERNAME));
        assertFalse(sp.contains(HiwearAuth.KEY_USER_ID));
        String raw = HiwearPrivateStore.read(null, HiwearAuth.FILE_NAME);
        assertTrue(raw.contains("qcumber100"));
        assertTrue(raw.contains("6339"));

        // 模拟重启后从文件恢复
        HiwearAuth.resetCacheForTests();
        assertEquals("qcumber100", HiwearAuth.username());
        assertEquals("6339", HiwearAuth.userId());

        HiwearAuth.clearSession();
        assertFalse(HiwearPrivateStore.read(null, HiwearAuth.FILE_NAME).contains("qcumber100"));
    }

    @Test
    public void migratesLegacyIdentityFromSharedPreferencesIntoNoBackup() {
        SharedPreferencesUtil.putString(HiwearAuth.KEY_USERNAME, "olduser");
        SharedPreferencesUtil.putString(HiwearAuth.KEY_USER_ID, "42");
        HiwearAuth.resetCacheForTests();

        assertEquals("olduser", HiwearAuth.username());
        assertEquals("42", HiwearAuth.userId());
        assertTrue(HiwearPrivateStore.read(null, HiwearAuth.FILE_NAME).contains("olduser"));
        assertFalse(sp.contains(HiwearAuth.KEY_USERNAME));
        assertFalse(sp.contains(HiwearAuth.KEY_USER_ID));
    }

}
