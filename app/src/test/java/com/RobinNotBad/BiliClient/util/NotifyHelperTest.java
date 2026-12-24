package com.RobinNotBad.BiliClient.util;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import android.app.NotificationManager;
import android.content.Context;
import android.content.SharedPreferences;

import androidx.test.core.app.ApplicationProvider;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.Shadows;
import org.robolectric.annotation.Config;

/** 系统通知基线状态机：首包/账号隔离/下降回收/开关关闭不写状态。 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33)
public class NotifyHelperTest {

    private SharedPreferences prefs;
    private SharedPreferences previous;

    @Before
    public void setUp() {
        Context context = ApplicationProvider.getApplicationContext();
        prefs = context.getSharedPreferences("notify_helper_test", Context.MODE_PRIVATE);
        prefs.edit().clear().commit();
        previous = SharedPreferencesUtil.sharedPreferences;
        SharedPreferencesUtil.sharedPreferences = prefs;
        prefs.edit().putLong(SharedPreferencesUtil.mid, 4242L).commit();
    }

    @After
    public void tearDown() {
        prefs.edit().clear().commit();
        SharedPreferencesUtil.sharedPreferences = previous;
    }

    @Test
    public void disabledSwitchNeverWritesBaselines() {
        assertFalse(NotifyHelper.observeUnread(prefs, 4242L, false,
                NotifyHelper.KEY_BASELINE_MESSAGE, 5));
        assertFalse(prefs.contains(NotifyHelper.KEY_BASELINE_ACCOUNT));
        assertFalse(prefs.contains(NotifyHelper.KEY_BASELINE_MESSAGE));
        assertFalse(prefs.contains(NotifyHelper.KEY_BASELINE_PRIVATE));
    }

    @Test
    public void firstObservationOnlyEstablishesBaselineThenRiseNotifies() {
        assertFalse(NotifyHelper.observeUnread(prefs, 4242L, true,
                NotifyHelper.KEY_BASELINE_MESSAGE, 0));
        assertEquals(0, prefs.getInt(NotifyHelper.KEY_BASELINE_MESSAGE, -1));
        assertTrue(NotifyHelper.observeUnread(prefs, 4242L, true,
                NotifyHelper.KEY_BASELINE_MESSAGE, 3));
        assertEquals(3, prefs.getInt(NotifyHelper.KEY_BASELINE_MESSAGE, -1));
        // 同一计数重复观察不重复提醒
        assertFalse(NotifyHelper.observeUnread(prefs, 4242L, true,
                NotifyHelper.KEY_BASELINE_MESSAGE, 3));
        assertTrue(NotifyHelper.observeUnread(prefs, 4242L, true,
                NotifyHelper.KEY_BASELINE_MESSAGE, 7));
    }

    @Test
    public void fallingUnreadLowersBaselineSoLaterGenuineRiseNotifies() {
        assertFalse(NotifyHelper.observeUnread(prefs, 4242L, true,
                NotifyHelper.KEY_BASELINE_MESSAGE, 5));
        // 已读/清空到 2：基线必须跟着下降
        assertFalse(NotifyHelper.observeUnread(prefs, 4242L, true,
                NotifyHelper.KEY_BASELINE_MESSAGE, 2));
        assertEquals(2, prefs.getInt(NotifyHelper.KEY_BASELINE_MESSAGE, -1));
        // 之后新增 1 条（3 > 2）应提醒，而不是被旧基线 5 吞掉
        assertTrue(NotifyHelper.observeUnread(prefs, 4242L, true,
                NotifyHelper.KEY_BASELINE_MESSAGE, 3));
    }

    @Test
    public void messageAndPrivateBaselinesAreIndependent() {
        assertFalse(NotifyHelper.observeUnread(prefs, 4242L, true,
                NotifyHelper.KEY_BASELINE_MESSAGE, 3));
        // 同一账号第一次观察私信：只建私信基线不提醒
        assertFalse(NotifyHelper.observeUnread(prefs, 4242L, true,
                NotifyHelper.KEY_BASELINE_PRIVATE, 4));
        assertEquals(3, prefs.getInt(NotifyHelper.KEY_BASELINE_MESSAGE, -1));
        assertEquals(4, prefs.getInt(NotifyHelper.KEY_BASELINE_PRIVATE, -1));
        assertTrue(NotifyHelper.observeUnread(prefs, 4242L, true,
                NotifyHelper.KEY_BASELINE_PRIVATE, 6));
        // 互动未读未变仍不应提醒
        assertFalse(NotifyHelper.observeUnread(prefs, 4242L, true,
                NotifyHelper.KEY_BASELINE_MESSAGE, 3));
    }

    @Test
    public void switchingAccountResetsBothBaselinesWithoutNotifying() {
        assertFalse(NotifyHelper.observeUnread(prefs, 4242L, true,
                NotifyHelper.KEY_BASELINE_MESSAGE, 5));
        // 换号后旧账号基线不能沿用：首次只建基线
        assertFalse(NotifyHelper.observeUnread(prefs, 9999L, true,
                NotifyHelper.KEY_BASELINE_MESSAGE, 9));
        assertEquals(9999L, prefs.getLong(NotifyHelper.KEY_BASELINE_ACCOUNT, 0));
        assertEquals(9, prefs.getInt(NotifyHelper.KEY_BASELINE_MESSAGE, -1));
        assertFalse(prefs.contains(NotifyHelper.KEY_BASELINE_PRIVATE));
        assertFalse(NotifyHelper.observeUnread(prefs, 9999L, true,
                NotifyHelper.KEY_BASELINE_MESSAGE, 8));
        assertTrue(NotifyHelper.observeUnread(prefs, 9999L, true,
                NotifyHelper.KEY_BASELINE_MESSAGE, 10));
    }

    @Test
    public void defaultSettingIsOffAndSchemaKnowsIt() {
        assertEquals("false", SettingSchema.defaultText(SharedPreferencesUtil.REFIX_NOTIFY_ENABLE, "true"));
        assertFalse(SharedPreferencesUtil.getBoolean(SharedPreferencesUtil.REFIX_NOTIFY_ENABLE, false));
    }

    @Test
    public void enabledGrowthPostsSystemNotificationAndFirstBaselineDoesNot() {
        Context context = ApplicationProvider.getApplicationContext();
        NotificationManager manager =
                (NotificationManager) context.getSystemService(Context.NOTIFICATION_SERVICE);
        prefs.edit().putBoolean(SharedPreferencesUtil.REFIX_NOTIFY_ENABLE, true).commit();

        NotifyHelper.onUnreadObserved(context, NotifyHelper.Kind.MESSAGE, 1);
        assertEquals(0, Shadows.shadowOf(manager).size());
        assertEquals(1, prefs.getInt(NotifyHelper.KEY_BASELINE_MESSAGE, -1));

        NotifyHelper.onUnreadObserved(context, NotifyHelper.Kind.MESSAGE, 4);
        assertEquals(1, Shadows.shadowOf(manager).size());
        assertEquals(4, prefs.getInt(NotifyHelper.KEY_BASELINE_MESSAGE, -1));
    }
}
