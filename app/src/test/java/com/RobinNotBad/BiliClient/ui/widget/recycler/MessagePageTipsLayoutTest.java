package com.RobinNotBad.BiliClient.ui.widget.recycler;

import android.app.Activity;
import android.app.Application;
import android.content.Context;
import android.content.SharedPreferences;

import androidx.recyclerview.widget.RecyclerView;

import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.util.SharedPreferencesUtil;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33, application = Application.class)
public class MessagePageTipsLayoutTest {
    @Test
    public void optInAddsTopSpaceAndTurningOffRestoresOriginalLayout() {
        Activity activity = Robolectric.buildActivity(Activity.class).get();
        SharedPreferences previous = SharedPreferencesUtil.sharedPreferences;
        SharedPreferences prefs = activity.getSharedPreferences("message-page-tips-test", Context.MODE_PRIVATE);
        SharedPreferencesUtil.sharedPreferences = prefs;
        try {
            prefs.edit().clear().putBoolean(SharedPreferencesUtil.SCREEN_CENTER_SCROLL_ENABLE, true).commit();
            RecyclerView list = new RecyclerView(activity);
            list.setPadding(2, 3, 4, 5);
            list.setClipToPadding(true);
            ScreenCenterScroll.applyMessageTips(list);
            assertEquals(3, list.getPaddingTop());
            assertEquals(0, list.getItemDecorationCount());
            assertTrue(list.getClipToPadding());

            prefs.edit().putBoolean(SharedPreferencesUtil.PAGE_ECHO_TIPS, true).commit();
            ScreenCenterScroll.applyMessageTips(list);
            ScreenCenterScroll.applyMessageTips(list);
            assertEquals(3 + ScreenCenterScroll.gapPixels(list.getResources()), list.getPaddingTop());
            assertEquals(5, list.getPaddingBottom());
            assertEquals(1, list.getItemDecorationCount());
            assertNotNull(list.getTag(R.id.screen_center_tips_decoration));
            assertFalse(list.getClipToPadding());
            assertEquals(2, list.getPaddingLeft());
            assertEquals(4, list.getPaddingRight());

            prefs.edit().putBoolean(SharedPreferencesUtil.PAGE_ECHO_TIPS, false).commit();
            ScreenCenterScroll.applyMessageTips(list);
            assertEquals(2, list.getPaddingLeft());
            assertEquals(3, list.getPaddingTop());
            assertEquals(4, list.getPaddingRight());
            assertEquals(5, list.getPaddingBottom());
            assertEquals(0, list.getItemDecorationCount());
            assertNull(list.getTag(R.id.screen_center_tips_decoration));
            assertTrue(list.getClipToPadding());
        } finally {
            SharedPreferencesUtil.sharedPreferences = previous;
        }
    }
}
