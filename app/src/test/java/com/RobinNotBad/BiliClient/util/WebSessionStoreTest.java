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

@RunWith(RobolectricTestRunner.class)
@Config(manifest = Config.NONE, sdk = 33, application = Application.class)
public class WebSessionStoreTest {
    private SharedPreferences previous;

    @Before public void setup() {
        previous = SharedPreferencesUtil.sharedPreferences;
        SharedPreferencesUtil.sharedPreferences = RuntimeEnvironment.getApplication()
                .getSharedPreferences("fake-session-store", Context.MODE_PRIVATE);
    }

    @After public void restore() {
        SharedPreferencesUtil.sharedPreferences = previous;
        NetWorkUtil.updateWebHeaders();
    }

    @Test public void staleScanCannotReplaceSameAccountThatAlreadyLoggedInAgain() {
        AccountManager.importWebSession(session(7, "before"));
        long scanGeneration = AccountManager.currentWebSession().generation;
        AccountManager.importWebSession(session(7, "replacement"));
        assertFalse(AccountManager.completeQrLogin(scanGeneration, session(7, "late")));
        assertEquals("replacement-token", AccountManager.currentWebSession().token);
    }

    @Test public void renewalUpdatesSnapshotAndStaleRevocationCannotLogOutAnotherAccount() {
        AccountManager.importWebSession(session(5, "second"));
        AccountManager.importWebSession(session(7, "before"));
        WebSession started = AccountManager.currentWebSession();
        AccountManager.AccountInfo staleUiSnapshot = AccountManager.getAccountByMid(7);
        assertEquals(AccountManager.RenewalCommit.SAVED,
                AccountManager.commitRenewedWebSession(started, session(7, "after")));
        AccountManager.switchToAccount(AccountManager.getAccountByMid(5));
        assertFalse(AccountManager.clearWebSession(started));
        assertEquals(5, AccountManager.currentWebSession().mid);
        AccountManager.switchToAccount(staleUiSnapshot);
        WebSession resumed = AccountManager.currentWebSession();
        assertEquals("after-token", resumed.token);
        assertEquals("after-csrf", resumed.csrf);
        assertTrue(resumed.cookies.contains(pair("SESSDATA", "after-fixture")));
    }

    private static String pair(String name, String fakeValue) {
        return name + "=" + fakeValue;
    }

    private static WebSession session(long mid, String name) {
        return new WebSession(0, mid,
                pair("SESSDATA", name + "-fixture") + "; " + pair("bili_jct", name + "-csrf")
                        + "; DedeUserID=" + mid,
                name + "-token");
    }
}
