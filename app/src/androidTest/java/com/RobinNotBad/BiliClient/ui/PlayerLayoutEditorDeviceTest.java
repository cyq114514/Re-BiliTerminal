package com.RobinNotBad.BiliClient.ui;

import android.content.SharedPreferences;
import android.graphics.Rect;
import android.content.res.Configuration;
import android.os.SystemClock;
import android.view.LayoutInflater;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.RelativeLayout;
import android.widget.TextView;

import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;

import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.activity.player.QookieHudView;
import com.RobinNotBad.BiliClient.activity.settings.PlayerLayoutEditorActivity;
import com.RobinNotBad.BiliClient.activity.settings.QookieLayoutEditorActivity;
import com.RobinNotBad.BiliClient.ui.player.ButtonBoard;
import com.RobinNotBad.BiliClient.ui.player.PlayerButtonLayer;
import com.RobinNotBad.BiliClient.ui.player.PlayerLayout;
import com.RobinNotBad.BiliClient.ui.player.PlayerSideButtonSizing;
import com.RobinNotBad.BiliClient.util.SharedPreferencesUtil;
import com.RobinNotBad.BiliClient.util.ScreenProfile;

import org.junit.Test;
import org.junit.runner.RunWith;

import static org.junit.Assert.*;

@RunWith(AndroidJUnit4.class)
public class PlayerLayoutEditorDeviceTest {
    private static View find(View view, String label) {
        if (label == null && view instanceof ButtonBoard) return view;
        if (view instanceof TextView && ((TextView) view).getText().equals(label)) return view;
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) {
                View match = find(group.getChildAt(i), label);
                if (match != null) return match;
            }
        }
        return null;
    }

    private static void drag(View board) {
        int side = Math.min(board.getWidth(), board.getHeight());
        assertTrue(side > 60);
        long now = SystemClock.uptimeMillis();
        for (int action : new int[]{MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE, MotionEvent.ACTION_UP}) {
            double angle = Math.toRadians(QookieHudView.slotAngle(action == MotionEvent.ACTION_DOWN ? 0 : 4));
            float orbit = QookieHudView.orbitRadius(QookieHudView.DORBIT, side);
            MotionEvent e = MotionEvent.obtain(now, SystemClock.uptimeMillis(), action,
                    board.getWidth() / 2f + (float) Math.cos(angle) * orbit,
                    board.getHeight() / 2f + (float) Math.sin(angle) * orbit, 0);
            assertTrue(board.dispatchTouchEvent(e));
            e.recycle();
        }
    }

    @Test public void dialSwapUndoRecreateSave() {
        SharedPreferences prefs = SharedPreferencesUtil.sharedPreferences;
        String key = SharedPreferencesUtil.PLAYER_QOOKIE_BUTTON_ORDER;
        String old = prefs.getString(key, null);
        prefs.edit().remove(key).apply();
        try (ActivityScenario<QookieLayoutEditorActivity> scenario = ActivityScenario.launch(QookieLayoutEditorActivity.class)) {
            scenario.onActivity(activity -> {
                View root = activity.findViewById(android.R.id.content);
                drag(find(root, null));
                assertTrue(find(root, "撤销").isEnabled());
                find(root, "撤销").performClick();
                assertFalse(find(root, "撤销").isEnabled());
                drag(find(root, null));
                assertFalse(prefs.contains(key));
            });
            scenario.recreate();
            scenario.onActivity(activity -> find(activity.findViewById(android.R.id.content), "保存").performClick());
            assertEquals("play,plusTop,menu,volAdd,back,volCut,plusBottom,lock", prefs.getString(key, ""));
        } finally {
            prefs.edit().putString(key, old).apply();
        }
    }

    @Test public void freeMoveSaveThenReset() {
        SharedPreferences prefs = SharedPreferencesUtil.sharedPreferences;
        String key = SharedPreferencesUtil.PLAYER_LAYOUTS;
        String style = SharedPreferencesUtil.PLAYER_UI_STYLE;
        String old = prefs.getString(key, null);
        boolean hadStyle = prefs.contains(style);
        int oldStyle = prefs.getInt(style, 0);
        prefs.edit().remove(key).putInt(style, 0).apply();
        String[] profile = new String[1];
        try {
            try (ActivityScenario<PlayerLayoutEditorActivity> scenario = ActivityScenario.launch(PlayerLayoutEditorActivity.class)) {
                scenario.onActivity(activity -> {
                    profile[0] = PlayerLayout.profile(false, ScreenProfile.isRoundLayoutEnabled(activity),
                            activity.getResources().getConfiguration().orientation == Configuration.ORIENTATION_LANDSCAPE);
                    View root = activity.findViewById(android.R.id.content);
                    activity.drop(8, -1, .51f, .43f);
                    assertFalse(prefs.contains(key));
                    find(root, "保存").performClick();
                });
            }
            assertEquals(.43f, PlayerLayout.read(profile[0]).y[8], .001f);
            try (ActivityScenario<PlayerLayoutEditorActivity> scenario = ActivityScenario.launch(PlayerLayoutEditorActivity.class)) {
                scenario.onActivity(activity -> {
                    View root = activity.findViewById(android.R.id.content);
                    find(root, "重置").performClick();
                    assertNotNull(PlayerLayout.read(profile[0]));
                    find(root, "保存").performClick();
                });
            }
            assertNull(PlayerLayout.read(profile[0]));
        } finally {
            SharedPreferences.Editor edit = prefs.edit().putString(key, old);
            if (hadStyle) edit.putInt(style, oldStyle);
            else edit.remove(style);
            edit.apply();
        }
    }

    @Test public void sizeOnlyLeavesTheActualProgressBarAndOtherButtonsInPlace() {
        try (ActivityScenario<PlayerLayoutEditorActivity> scenario = ActivityScenario.launch(PlayerLayoutEditorActivity.class)) {
            scenario.onActivity(activity -> {
                for (int layout : new int[]{R.layout.activity_player, R.layout.activity_player_legacy}) {
                    View root = LayoutInflater.from(activity).inflate(layout, null);
                    View progress = root.findViewById(R.id.videoprogress);
                    View footer = root.findViewById(R.id.bottom_control);
                    View target = root.findViewById(R.id.button_seek_back);
                    View neighbor = root.findViewById(R.id.button_seek_forward);
                    int width = activity.getResources().getDisplayMetrics().widthPixels;
                    int height = activity.getResources().getDisplayMetrics().heightPixels;
                    root.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                            View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY));
                    root.layout(0, 0, width, height);
                    Rect before = new Rect();
                    footer.getHitRect(before);
                    int progressTop = progress.getTop();
                    int neighborTop = neighbor.getTop();
                    Object targetParent = target.getParent();
                    PlayerLayout sizingOnly = new PlayerLayout();
                    sizingOnly.sideSize[0] = 16;
                    assertFalse(sizingOnly.needsCustomLayer());
                    PlayerSideButtonSizing sizing = new PlayerSideButtonSizing(root, sizingOnly, false);
                    root.requestLayout();
                    root.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                            View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY));
                    root.layout(0, 0, width, height);
                    assertTrue(target.getScaleX() < 1f);
                    assertEquals(1f, neighbor.getScaleX(), 0f);
                    assertSame(targetParent, target.getParent());
                    assertEquals(progressTop, progress.getTop());
                    assertEquals(neighborTop, neighbor.getTop());
                    Rect after = new Rect();
                    footer.getHitRect(after);
                    assertEquals(before, after);
                    sizing.restore();
                    assertEquals(1f, target.getScaleX(), 0f);
                }
            });
        }
    }

    @Test public void actualPlayerTreesRestoreButtons() {
        try (ActivityScenario<PlayerLayoutEditorActivity> scenario = ActivityScenario.launch(PlayerLayoutEditorActivity.class)) {
            scenario.onActivity(activity -> {
                for (boolean legacy : new boolean[]{true, false}) {
                    View root = LayoutInflater.from(activity).inflate(legacy ?
                            R.layout.activity_player_legacy : R.layout.activity_player, null);
                    RelativeLayout host = root.findViewById(R.id.control_layout);
                    View play = root.findViewById(R.id.button_video);
                    ViewGroup parent = (ViewGroup) play.getParent();
                    int index = parent.indexOfChild(play);
                    int[] clicks = {0};
                    play.setOnClickListener(v -> clicks[0]++);
                    play.setOnLongClickListener(v -> { clicks[0]++; return true; });
                    for (int[] size : new int[][]{{384,384}, {480,800}, {800,480}, {1080,2160}, {2160,1080}}) {
                        PlayerLayout layout = new PlayerLayout();
                        layout.swap(8, 0);
                        layout.swap(5, 3);
                        View popup = root.findViewById(R.id.right_second);
                        popup.setVisibility(View.VISIBLE);
                        PlayerButtonLayer layer = new PlayerButtonLayer(host, layout, legacy, size[0] == size[1]);
                        root.measure(View.MeasureSpec.makeMeasureSpec(size[0], View.MeasureSpec.EXACTLY),
                                View.MeasureSpec.makeMeasureSpec(size[1], View.MeasureSpec.EXACTLY));
                        root.layout(0, 0, size[0], size[1]);
                        assertTrue("layer height " + layer.getHeight(), layer.getHeight() > 0);
                        for (int i = 0; i < layer.getChildCount(); i++) {
                            Rect a = new Rect();
                            layer.getChildAt(i).getHitRect(a);
                            assertTrue(a.toString(), a.width() > 1 && new Rect(0, 0, layer.getWidth(), layer.getHeight()).contains(a));
                            for (int j = 0; j < i; j++) {
                                Rect b = new Rect();
                                layer.getChildAt(j).getHitRect(b);
                                assertFalse(Rect.intersects(a, b));
                            }
                        }
                        Rect toggle = new Rect(), menu = new Rect();
                        View button = root.findViewById(R.id.menu_btn);
                        button.getDrawingRect(toggle);
                        popup.getDrawingRect(menu);
                        host.offsetDescendantRectToMyCoords(button, toggle);
                        host.offsetDescendantRectToMyCoords(popup, menu);
                        assertFalse(toggle + " / " + menu, Rect.intersects(toggle, menu));
                        assertSame(play, root.findViewById(R.id.button_video));
                        assertTrue(play.performClick());
                        layer.restore();
                        assertSame(play, parent.getChildAt(index));
                        assertTrue(play.performLongClick());
                    }
                    assertEquals(10, clicks[0]);
                }
            });
        }
    }
}
