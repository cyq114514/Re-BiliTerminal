package com.RobinNotBad.BiliClient.ui;

import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;

import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;

import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.activity.player.QookieHudView;
import com.RobinNotBad.BiliClient.activity.video.local.DownloadListActivity;
import com.RobinNotBad.BiliClient.util.SharedPreferencesUtil;

import org.junit.Test;
import org.junit.runner.RunWith;

import static org.junit.Assert.*;
import static org.junit.Assume.assumeTrue;

@RunWith(AndroidJUnit4.class)
public class InteractionBacktrackMenuDeviceTest {
    @Test
    public void entryFitsOnWatchInAllPlayerStyles() {
        String expected = InstrumentationRegistry.getArguments().getString("interaction_watch_shape");
        assumeTrue("round".equals(expected) || "square".equals(expected));
        SharedPreferencesUtil.getSharedPreferences().edit()
                .putBoolean("setup", true).putBoolean("crash_report_notice_v2", true)
                .putBoolean("crash_report_enabled_v2", false).putBoolean("crash_report_notice_121", true)
                .putBoolean("usage_stats_enabled_v2", false).commit();
        try (ActivityScenario<DownloadListActivity> screen = ActivityScenario.launch(DownloadListActivity.class)) {
            screen.onActivity(activity -> {
                assertEquals("round".equals(expected), activity.getResources().getConfiguration().isScreenRound());
                int width = activity.getResources().getDisplayMetrics().widthPixels;
                int height = activity.getResources().getDisplayMetrics().heightPixels;
                FrameLayout stage = new FrameLayout(activity);
                activity.setContentView(stage);
                for (int layout : new int[]{R.layout.activity_player, R.layout.activity_player_legacy}) {
                    View page = activity.getLayoutInflater().inflate(layout, stage, false);
                    stage.removeAllViews();
                    stage.addView(page);
                    View back = page.findViewById(R.id.interaction_backtrack_btn);
                    assertEquals(View.GONE, back.getVisibility());
                    back.setVisibility(View.VISIBLE);
                    page.findViewById(R.id.right_second).setVisibility(View.VISIBLE);
                    layoutAt(stage, width, height);
                    assertTrue(back.isShown());
                    assertTrue(back.getWidth() > 0 && back.getHeight() > 0);
                }
                stage.removeAllViews();
                QookieHudView hud = new QookieHudView(activity);
                stage.addView(hud, new FrameLayout.LayoutParams(-1, -1));
                hud.setMoreOpened(true);
                assertNull(findVisibleAction(hud));
                hud.setInteractionBacktrackAvailable(true);
                layoutAt(stage, width, height);
                View action = findVisibleAction(hud);
                assertNotNull(action);
                assertTrue(action.getLeft() >= 0 && action.getRight() <= hud.getWidth());
                assertTrue(action.getTop() >= 0 && action.getBottom() <= hud.getHeight());
                hud.setInteractionBacktrackAvailable(false);
                assertNull(findVisibleAction(hud));
            });
        }
    }

    private static void layoutAt(View view, int width, int height) {
        view.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY));
        view.layout(0, 0, width, height);
    }

    private static View findVisibleAction(View view) {
        if (view.getVisibility() != View.VISIBLE) return null;
        if ("回到上一次选择".contentEquals(String.valueOf(view.getContentDescription()))) return view;
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) {
                View found = findVisibleAction(group.getChildAt(i));
                if (found != null) return found;
            }
        }
        return null;
    }
}
