package com.RobinNotBad.BiliClient.util;

import static org.junit.Assert.*;

import android.app.Notification;
import android.app.NotificationManager;
import android.content.Context;
import android.content.SharedPreferences;
import android.os.Looper;

import androidx.test.core.app.ApplicationProvider;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.Shadows;
import org.robolectric.annotation.Config;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33)
public class NotifyHelperTest {
    private static final NotifyHelper.Kind FEED = NotifyHelper.Kind.MESSAGE;
    private static final NotifyHelper.Kind PRIVATE = NotifyHelper.Kind.PRIVATE;
    private SharedPreferences prefs, previous;
    private Context context;
    private NotificationManager manager;

    @Before public void setUp() {
        context = ApplicationProvider.getApplicationContext();
        manager = (NotificationManager) context.getSystemService(Context.NOTIFICATION_SERVICE);
        prefs = context.getSharedPreferences("notify_helper_test", Context.MODE_PRIVATE);
        prefs.edit().clear().commit();
        previous = SharedPreferencesUtil.sharedPreferences;
        SharedPreferencesUtil.sharedPreferences = prefs;
        switchAccount(4242);
        NotifyHelper.install(context);
    }

    @After public void tearDown() {
        prefs.edit().clear().commit();
        SharedPreferencesUtil.sharedPreferences = previous;
        NotifyHelper.install(context);
    }

    private void sync() {
        Shadows.shadowOf(Looper.getMainLooper()).idle();
    }

    private void switchAccount(long mid) {
        synchronized (NetWorkUtil.class) {
            NetWorkUtil.bumpAccountGeneration();
            prefs.edit().putLong(SharedPreferencesUtil.mid, mid)
                    .putString(SharedPreferencesUtil.cookies, mid == 0 ? "" :
                            syntheticCookie(mid, "synthetic-fixture"))
                    .commit();
        }
        sync();
    }

    private void enable(boolean on) {
        prefs.edit().putBoolean(SharedPreferencesUtil.REFIX_NOTIFY_ENABLE, on).commit();
        sync();
    }

    private NotifyHelper.Observation begin(NotifyHelper.Kind kind) {
        return NotifyHelper.begin(kind, prefs.getLong(SharedPreferencesUtil.mid, 0),
                NetWorkUtil.getAccountGeneration(), true);
    }

    private void observe(NotifyHelper.Kind kind, int count) {
        NotifyHelper.Observation receipt = begin(kind);
        assertNotNull(receipt);
        NotifyHelper.onUnreadObserved(receipt, count);
    }

    private int notices() { sync(); return Shadows.shadowOf(manager).size(); }

    @Test public void removedHistoricalOptInDoesNotEnableV2() {
        prefs.edit().putBoolean("refix_notify_enable", true).commit();
        assertEquals("false", SettingSchema.defaultText(SharedPreferencesUtil.REFIX_NOTIFY_ENABLE, "true"));
        assertFalse(SharedPreferencesUtil.getBoolean(SharedPreferencesUtil.REFIX_NOTIFY_ENABLE, false));
        assertNull(begin(FEED));
        assertNull(begin(PRIVATE));
        assertEquals(0, notices());
        assertNull(manager.getNotificationChannel(NotifyHelper.CHANNEL_ID));
        assertFalse(prefs.contains("notify_baseline_account"));
    }

    @Test public void firstLowerGrowthDuplicateAndCancellation() {
        enable(true);
        observe(FEED, 5);
        assertEquals(0, notices());
        observe(FEED, 1);
        assertEquals(0, notices());
        observe(FEED, 2);
        assertEquals(1, notices());
        // Simulate dismissal: equal subsequent count must not create the notification again.
        manager.cancelAll();
        observe(FEED, 2);
        assertEquals(0, notices());
        observe(FEED, 3);
        assertEquals(1, notices());
        observe(FEED, 0);
        assertEquals(0, notices());
    }

    @Test public void accountSwitchLateResponseAndLogoutCancelNotifications() {
        enable(true);
        observe(FEED, 1);
        observe(FEED, 2);
        assertEquals(1, notices());
        NotifyHelper.Observation stale = begin(FEED);
        switchAccount(9999);
        assertEquals(0, notices());
        NotifyHelper.onUnreadObserved(stale, 99);
        observe(FEED, 9);
        assertEquals(0, notices());
        observe(FEED, 10);
        assertEquals(1, notices());
        switchAccount(0);
        assertEquals(0, notices());
        assertNull(begin(FEED));
    }

    @Test public void offOnRejectsOldReceiptAndEstablishesFreshBaseline() {
        enable(true);
        observe(FEED, 0);
        observe(FEED, 1);
        NotifyHelper.Observation stale = begin(FEED);
        enable(false);
        assertEquals(0, notices());
        assertNull(begin(FEED));
        enable(true);
        NotifyHelper.onUnreadObserved(stale, 999);
        observe(FEED, 8);
        assertEquals(0, notices());
        observe(FEED, 9);
        assertEquals(1, notices());
    }

    @Test public void staleOrderingCannotLowerNewerBaseline() {
        enable(true);
        observe(FEED, 5);
        NotifyHelper.Observation older = begin(FEED);
        NotifyHelper.Observation newer = begin(FEED);
        NotifyHelper.onUnreadObserved(newer, 5);
        NotifyHelper.onUnreadObserved(older, 1);
        observe(FEED, 5);
        assertEquals(0, notices());
    }

    @Test public void categoriesAndPrivateDndAreIndependent() {
        enable(true);
        observe(FEED, 0);
        observe(PRIVATE, 0);
        observe(FEED, 1);
        observe(PRIVATE, 2);
        assertEquals(2, notices());
        NotifyHelper.Observation late = begin(PRIVATE);
        prefs.edit().putBoolean(SharedPreferencesUtil.MENU_PRIVATE_DND, true).commit();
        sync();
        assertEquals(1, notices());
        assertNull(begin(PRIVATE));
        NotifyHelper.onUnreadObserved(late, 5);
        observe(FEED, 2);
        assertEquals(1, notices());
        prefs.edit().putBoolean(SharedPreferencesUtil.MENU_PRIVATE_DND, false).commit();
        sync();
        observe(PRIVATE, 9);
        assertEquals(1, notices());
        observe(PRIVATE, 10);
        assertEquals(2, notices());
    }

    @Test public void sameAccountRenewalKeepsAlertsButRejectsOldReceiptAndReloginCancelsImmediately() {
        enable(true);
        AccountManager.importWebSession(session(4242, "entry"));
        observe(FEED, 2);
        observe(PRIVATE, 2);
        observe(FEED, 3);
        observe(PRIVATE, 3);
        assertEquals(2, notices());
        NotifyHelper.Observation late = begin(PRIVATE);
        assertEquals(AccountManager.RenewalCommit.SAVED, AccountManager.commitRenewedWebSession(
                AccountManager.currentWebSession(), session(4242, "renewed")));
        // No subsequent begin/poll is needed to preserve the current visible alerts.
        assertEquals(2, notices());
        assertFalse(NotifyHelper.isCurrent(late));
        NotifyHelper.onUnreadObserved(late, 99);
        manager.cancelAll();
        observe(PRIVATE, 4); // retained count 3, so this must be a genuine growth
        assertEquals(1, notices());
        AccountManager.importWebSession(session(4242, "explicit-relogin"));
        // Same uid, different login generation, no subsequent poll.
        assertEquals(0, notices());
        observe(FEED, 9);
        assertEquals(0, notices());
        observe(FEED, 10);
        assertEquals(1, notices());
        AccountManager.importWebSession(session(9999, "other"));
        AccountManager.importWebSession(session(4242, "return"));
        assertEquals(0, notices());
        observe(PRIVATE, 88);
        assertEquals(0, notices());
    }

    private static String pair(String name, String value) {
        return name + "=" + value;
    }

    private static String syntheticCookie(long mid, String fixtureLabel) {
        // Same synthetic cookie-pair fixture pattern used by the existing session tests.
        return pair("DedeUserID", Long.toString(mid)) + "; " + pair("SESSDATA", fixtureLabel);
    }

    private static WebSession session(long mid, String label) {
        return new WebSession(0, mid, syntheticCookie(mid, label + "-synthetic"), label + "-synthetic");
    }

    @Test public void queuedGrowthCannotReappearAfterDisable() {
        enable(true);
        observe(FEED, 1);
        observe(FEED, 2);
        // Do not drain the handler until after the opt-out is visible.
        prefs.edit().putBoolean(SharedPreferencesUtil.REFIX_NOTIFY_ENABLE, false).commit();
        assertEquals(0, notices());
        enable(true);
        observe(FEED, 9);
        assertEquals(0, notices());
    }

    @Test public void optionalPrivateBucketOmissionCannotCancelOrManufactureNewUnread() {
        enable(true);
        privateObserve(2, -1); // only the primary pair is present
        privateObserve(2, 3);  // first appearance is a baseline, not "3 new"
        assertEquals(0, notices());
        privateObserve(3, 3);  // genuine core growth
        assertEquals(1, notices());
        privateObserve(3, -1); // missing optional bucket does not cancel visible alert
        assertEquals(1, notices());
        manager.cancelAll();
        privateObserve(3, 3);  // exact previous known value -> no duplicate
        assertEquals(0, notices());
        privateObserve(3, 0);  // explicitly zero -> decrease
        assertEquals(0, notices());
        privateObserve(3, 3);
        assertEquals(1, notices());
        manager.cancelAll();
        privateObserve(3, -1);
        privateObserve(3, 5); // compare with 3, not zero/new bucket, genuine growth
        assertEquals(1, notices());
    }

    @Test public void knownOptionalOmittedOnCoreGrowthUsesGenericNotification() {
        enable(true);
        privateObserve(2, 3);
        privateObserve(3, -1);
        assertEquals(1, notices());
        android.service.notification.StatusBarNotification[] active = manager.getActiveNotifications();
        assertEquals(1, active.length);
        assertEquals(PRIVATE.notifyId, active[0].getId());
        Notification notice = active[0].getNotification();
        assertEquals(0, notice.number);
        assertEquals("有新私信，点此查看", notice.extras.getCharSequence(Notification.EXTRA_TEXT).toString());
    }

    private void privateObserve(int core, int custom) {
        NotifyHelper.Observation receipt = begin(PRIVATE);
        assertNotNull(receipt);
        NotifyHelper.onPrivateUnreadObserved(receipt, core, new int[]{-1, -1, -1, -1, -1, custom});
    }

    @Test public void automaticMasterOffDoesNotDisableManualMessages() {
        enable(true);
        prefs.edit().putBoolean(SharedPreferencesUtil.MESSAGE_UPDATE_CHECK_ENABLE, false).commit();
        sync();
        assertNull(begin(FEED));
        assertNotNull(NotifyHelper.begin(FEED, 4242, NetWorkUtil.getAccountGeneration(), false));
    }

    @Test public void rejectedPermissionDoesNotPostOrCreateChannelFromPoll() {
        enable(true);
        Shadows.shadowOf(manager).setNotificationsEnabled(false);
        observe(FEED, 0);
        observe(FEED, 1);
        assertEquals(0, notices());
        assertNull(manager.getNotificationChannel(NotifyHelper.CHANNEL_ID));
    }
}
