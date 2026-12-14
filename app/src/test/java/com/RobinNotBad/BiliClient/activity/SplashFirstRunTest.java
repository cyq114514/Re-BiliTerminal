package com.RobinNotBad.BiliClient.activity;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import android.app.Application;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;

import androidx.test.core.app.ApplicationProvider;

import com.RobinNotBad.BiliClient.BiliTerminal;
import com.RobinNotBad.BiliClient.activity.settings.setup.SetupUIActivity;
import com.RobinNotBad.BiliClient.util.CenterThreadPool;
import com.RobinNotBad.BiliClient.util.SharedPreferencesUtil;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.Shadows;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.Implementation;
import org.robolectric.annotation.Implements;
import org.robolectric.android.controller.ActivityController;

@RunWith(RobolectricTestRunner.class)
@Config(application = Application.class, shadows = SplashFirstRunTest.HoldBackgroundJobs.class)
public class SplashFirstRunTest {
    @Implements(value = CenterThreadPool.class, isInAndroidSdk = false)
    public static class HoldBackgroundJobs {
        @Implementation
        protected static void run(Runnable ignored) {
            // Simulate unavailable background work. First-run setup may not wait for it.
        }
    }

    private Context previousContext;
    private SharedPreferences previousPrefs;

    @Before public void setUp() {
        previousContext = BiliTerminal.context;
        previousPrefs = SharedPreferencesUtil.sharedPreferences;
        Context app = ApplicationProvider.getApplicationContext();
        BiliTerminal.context = app;
        SharedPreferences prefs = app.getSharedPreferences("test_first_launch", Context.MODE_PRIVATE);
        prefs.edit().clear().commit();
        SharedPreferencesUtil.sharedPreferences = prefs;
    }

    @After public void tearDown() {
        BiliTerminal.context = previousContext;
        SharedPreferencesUtil.sharedPreferences = previousPrefs;
    }

    @Test public void opensLocalSetupWithoutWaitingForDeviceCookieBootstrap() {
        Intent intent = new Intent(Intent.ACTION_MAIN);
        try (ActivityController<SplashActivity> controller =
                     Robolectric.buildActivity(SplashActivity.class, intent).create()) {
            SplashActivity activity = controller.get();
            Intent next = Shadows.shadowOf(activity).getNextStartedActivity();
            assertNotNull(next);
            assertNotNull(next.getComponent());
            assertEquals(SetupUIActivity.class.getName(), next.getComponent().getClassName());
            assertTrue(activity.isFinishing());
            assertEquals("", SharedPreferencesUtil.getString("buvid3", ""));
        }
    }
}
