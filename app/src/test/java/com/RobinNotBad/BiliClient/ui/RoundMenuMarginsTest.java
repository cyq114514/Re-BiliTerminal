package com.RobinNotBad.BiliClient.ui;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import android.app.Application;
import android.content.Context;
import android.content.SharedPreferences;
import android.view.View;
import android.view.ViewGroup;

import androidx.recyclerview.widget.RecyclerView;

import com.RobinNotBad.BiliClient.BiliTerminal;
import com.RobinNotBad.BiliClient.BuildConfig;
import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.activity.MenuActivity;
import com.RobinNotBad.BiliClient.ui.widget.recycler.RoundRecyclerInset;
import com.RobinNotBad.BiliClient.util.ScreenProfile;
import com.RobinNotBad.BiliClient.util.SharedPreferencesUtil;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33, application = Application.class, qualifiers = "w192dp-h192dp-round-xhdpi")
public class RoundMenuMarginsTest {
    private Context previousContext;
    private SharedPreferences previousPreferences;
    private SharedPreferences prefs;

    @Before public void setup() {
        previousContext = BiliTerminal.context;
        previousPreferences = SharedPreferencesUtil.sharedPreferences;
        Application app = RuntimeEnvironment.getApplication();
        BiliTerminal.context = app;
        prefs = app.getSharedPreferences("menu-margins", Context.MODE_PRIVATE);
        SharedPreferencesUtil.sharedPreferences = prefs;
        prefs.edit().putBoolean(ScreenProfile.KEY_ROUND_ENABLED, true)
                .putString(ScreenProfile.KEY_MODE, ScreenProfile.MODE_NAME_ROUND)
                .putString(SharedPreferencesUtil.last_version, BuildConfig.VERSION_NAME).commit();
    }

    @After public void restore() {
        SharedPreferencesUtil.sharedPreferences = previousPreferences;
        BiliTerminal.context = previousContext;
    }

    @Test public void classicMenuUsesUserMargins() {
        verifyMenu(false, 0, 0);
        verifyMenu(false, 5, 5);
    }

    @Test public void gridUsesIndependentHorizontalAndVerticalMargins() {
        verifyMenu(true, 0, 5);
        verifyMenu(true, 5, 0);
        verifyMenu(true, 15, 15);
    }

    private void verifyMenu(boolean grid, int horizontal, int vertical) {
        prefs.edit().putBoolean(SharedPreferencesUtil.NEW_UI_DESIGN, grid)
                .putInt("paddingH_percent", horizontal).putInt("paddingV_percent", vertical).commit();
        try (var controller = Robolectric.buildActivity(MenuActivity.class).create().visible()) {
            MenuActivity activity = controller.get();
            activity.setRound();
            View content = activity.findViewById(android.R.id.content);
            int size = View.MeasureSpec.makeMeasureSpec(384, View.MeasureSpec.EXACTLY);
            content.measure(size, size);
            content.layout(0, 0, 384, 384);
            ViewGroup list = activity.findViewById(grid ? R.id.menu_grid : R.id.menu_scroll);
            assertEquals(384 - 2 * (384 * horizontal / 100), list.getWidth());
            assertEquals(384 * vertical / 100, content.getPaddingTop());
            assertEquals(content.getPaddingTop(), content.getPaddingBottom());
            assertFalse(list.getClipToPadding());
            int[] pos = new int[2];
            list.getLocationInWindow(pos);
            int band = activity.getScreenProfile().bandHeight;
            assertEquals(Math.max(0, 192 - band / 2 - pos[1]), list.getPaddingTop());
            assertEquals(Math.max(0, pos[1] + list.getHeight() - 192 - band / 2), list.getPaddingBottom());
            assertTrue(list.getPaddingBottom() > 0);
        }
    }

    @Test public void squareScreenKeepsOriginalPaddingAndClipping() {
        ScreenProfile.Profile square = ScreenProfile.of(384, 384, 2f, true, ScreenProfile.MODE_SQUARE, true);
        ViewGroup list = new RecyclerView(BiliTerminal.context);
        list.setPadding(6, 3, 7, 4);
        RoundRecyclerInset.bindScrollEnds(list, square);
        list.layout(0, 0, 384, 384);
        assertEquals(3, list.getPaddingTop());
        assertEquals(4, list.getPaddingBottom());
        assertTrue(list.getClipToPadding());
    }
}
