package com.RobinNotBad.BiliClient.activity.base;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import android.content.Context;
import android.content.SharedPreferences;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;

import com.RobinNotBad.BiliClient.util.SharedPreferencesUtil;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.lang.reflect.Method;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33)
public class QookieWindowOwnershipTest {
    @Test public void togglingGlobalPreferenceNeverClearsPageOwnedKeepOn() throws Exception {
        BaseActivity activity = Robolectric.buildActivity(BaseActivity.class).get();
        Window window = activity.getWindow();
        ViewGroup decor = (ViewGroup) window.getDecorView();
        int originalChildren = decor.getChildCount();
        int keepOn = WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON;
        SharedPreferences previous = SharedPreferencesUtil.sharedPreferences;
        SharedPreferences fixture = activity.getSharedPreferences("keep-on-fixture", Context.MODE_PRIVATE);
        Method apply = BaseActivity.class.getDeclaredMethod("applyGlobalKeepScreenOn");
        apply.setAccessible(true);
        try {
            SharedPreferencesUtil.sharedPreferences = fixture;
            window.addFlags(keepOn); // e.g. onCreate of DownloadListActivity
            fixture.edit().putBoolean(SharedPreferencesUtil.SCREEN_KEEP_ON_ENABLE, true).commit();
            apply.invoke(activity);
            apply.invoke(activity);
            assertEquals(originalChildren + 1, decor.getChildCount());
            View marker = decor.getChildAt(originalChildren);
            assertTrue(marker.getKeepScreenOn());
            assertEquals(0, marker.getLayoutParams().height);
            assertEquals(0, marker.getLayoutParams().width);
            fixture.edit().putBoolean(SharedPreferencesUtil.SCREEN_KEEP_ON_ENABLE, false).commit();
            apply.invoke(activity);
            assertEquals(originalChildren, decor.getChildCount());
            assertTrue((window.getAttributes().flags & keepOn) != 0);
        } finally {
            SharedPreferencesUtil.sharedPreferences = previous;
            fixture.edit().clear().commit();
        }
    }
}
