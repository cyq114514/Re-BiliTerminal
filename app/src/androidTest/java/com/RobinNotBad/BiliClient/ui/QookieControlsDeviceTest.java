package com.RobinNotBad.BiliClient.ui;

import android.app.Instrumentation;
import android.content.Context;
import android.graphics.Rect;
import android.os.SystemClock;
import android.view.MotionEvent;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.ImageButton;

import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;

import com.RobinNotBad.BiliClient.activity.player.QookieHudView;
import com.RobinNotBad.BiliClient.activity.settings.PlayerLayoutEditorActivity;

import org.junit.Test;
import org.junit.runner.RunWith;

import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import static org.junit.Assert.*;

@RunWith(AndroidJUnit4.class)
public class QookieControlsDeviceTest {
    private static final String[] DEFAULT_ACTIONS = {
            "qookieShowInfo", "qookieSendDanmaku", "qookieToggleSubtitle", "qookieToggleLoop",
            "qookieSleepTimer", "qookieJumpTime", "qookiePageSelector", "qookieAutoNext",
            "qookieViewPoint", "qookieToggleDanmaku", "qookieRotate", "qookieQuality", "qookieCast"
    };

    @Test public void menuTargetsStaySeparateWhileScrolling() {
        Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> {
            QookieHudView hud = new QookieHudView(context);
            for (int side : new int[]{320, 384, 454, 480}) {
                int spec = View.MeasureSpec.makeMeasureSpec(side, View.MeasureSpec.EXACTLY);
                hud.setMoreOpened(true);
                for (int step = 0; step <= 8 * (DEFAULT_ACTIONS.length - 1); step++) {
                    hud.measure(spec, spec);
                    hud.layout(0, 0, side, side);
                    List<Target> targets = targets(hud);
                    if (step == 0) assertOpeningTargets(targets);
                    assertFalse("The menu may not lose every touch target during scroll", targets.isEmpty());
                    assertTrue(hud.onCrownScroll(-0.125f));
                }
                hud.setLocked(true);
                assertFalse(hud.isMoreOpened());
                assertFalse(hud.onCrownScroll(-1));
                assertTrue(targets(hud).isEmpty());
                hud.setLocked(false);
            }
        });
    }

    @Test(timeout = 45000)
    public void menuCenterTapsInvokeOnlyTheIntendedActionAndLockPreventsTaps() {
        Instrumentation instrumentation = InstrumentationRegistry.getInstrumentation();
        List<String> callbacks = Collections.synchronizedList(new ArrayList<>());
        QookieHudView[] hud = new QookieHudView[1];
        try (ActivityScenario<PlayerLayoutEditorActivity> scenario =
                     ActivityScenario.launch(PlayerLayoutEditorActivity.class)) {
            scenario.onActivity(activity -> {
                FrameLayout host = new FrameLayout(activity);
                hud[0] = new QookieHudView(activity);
                hud[0].setActions((QookieHudView.QookieActions) Proxy.newProxyInstance(
                        QookieHudView.QookieActions.class.getClassLoader(),
                        new Class<?>[]{QookieHudView.QookieActions.class}, (proxy, method, args) -> {
                            if (!"qookieScrollActive".equals(method.getName())) callbacks.add(method.getName());
                            return null;
                        }));
                host.addView(hud[0], new FrameLayout.LayoutParams(-1, -1));
                activity.setContentView(host);
                hud[0].setMoreOpened(true);
            });
            instrumentation.waitForIdleSync();
            boolean[] tested = new boolean[DEFAULT_ACTIONS.length];
            Target last = null;
            boolean edgeTapped = false;
            for (int step = 0; step <= 2 * (DEFAULT_ACTIONS.length - 1); step++) {
                List<Target> visible = new ArrayList<>();
                scenario.onActivity(activity -> {
                    QookieHudView view = hud[0];
                    assertTrue("HUD must be attached and have real dimensions",
                            view.isAttachedToWindow() && view.getWidth() > 0 && view.getHeight() > 0);
                    // Lay out synchronously after changing crown offset, rather than racing the next VSYNC.
                    int w = view.getWidth(), h = view.getHeight();
                    view.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY),
                            View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY));
                    view.layout(view.getLeft(), view.getTop(), view.getLeft() + w, view.getTop() + h);
                    visible.addAll(targets(view));
                });
                if (step == 0) assertOpeningTargets(visible);
                for (Target target : visible) {
                    if (tested[target.index] && (!target.edge || edgeTapped)) continue;
                    callbacks.clear();
                    scenario.onActivity(activity -> tap(hud[0], target));
                    instrumentation.waitForIdleSync();
                    assertEquals("Tap at a visible target must dispatch exactly its own action",
                            Collections.singletonList(DEFAULT_ACTIONS[target.index]), new ArrayList<>(callbacks));
                    tested[target.index] = true;
                    edgeTapped |= target.edge;
                    last = target;
                }
                scenario.onActivity(activity -> assertTrue(hud[0].onCrownScroll(-0.5f)));
            }
            for (int i = 0; i < tested.length; i++) {
                assertTrue("Scroll never exposed action " + DEFAULT_ACTIONS[i], tested[i]);
            }
            assertTrue("Must dispatch a real tap at an edge target with partial overlap", edgeTapped);
            assertNotNull(last);
            Target lockedTap = last;
            callbacks.clear();
            scenario.onActivity(activity -> {
                hud[0].setLocked(true);
                assertFalse(hud[0].isMoreOpened());
                assertTrue(targets(hud[0]).isEmpty());
                assertFalse(hud[0].onCrownScroll(-1));
                tap(hud[0], lockedTap);
            });
            instrumentation.waitForIdleSync();
            assertTrue("Tapping the former menu position while locked must not run an action", callbacks.isEmpty());
        }
    }

    private static void assertOpeningTargets(List<Target> targets) {
        // At offset 0, ±10.5° are live; ±31.5° are at/past the 31° fade end.
        assertEquals(2, targets.size());
        assertEquals(0, targets.get(0).index);
        assertEquals(1, targets.get(1).index);
    }

    private static List<Target> targets(QookieHudView hud) {
        List<Target> targets = new ArrayList<>();
        for (int i = 0; i < hud.getChildCount(); i++) {
            View slot = hud.getChildAt(i);
            if (!(slot instanceof ImageButton) || !(slot.getTag() instanceof Integer)
                    || slot.getVisibility() != View.VISIBLE) continue;
            assertTrue(slot.isClickable());
            Rect a = new Rect();
            slot.getHitRect(a);
            assertTrue(a.width() > slot.getPaddingLeft() + slot.getPaddingRight());
            assertTrue("Menu action center must lie on the round screen",
                    Math.hypot(a.centerX() - hud.getWidth() / 2f, a.centerY() - hud.getHeight() / 2f)
                            < Math.min(hud.getWidth(), hud.getHeight()) / 2f);
            boolean edge = false;
            for (int j = 0; j < hud.getChildCount(); j++) {
                View button = hud.getChildAt(j);
                if (!(button instanceof ImageButton) || button == slot || button.getVisibility() != View.VISIBLE) continue;
                Rect b = new Rect();
                button.getHitRect(b);
                // Backdrops may overlap as they fade, but no other visible hit box may own this tap point.
                assertFalse("Another control covers the menu action center: " + a + " / " + b,
                        b.contains(a.centerX(), a.centerY()));
                edge |= Rect.intersects(a, b);
            }
            targets.add(new Target((Integer) slot.getTag(), a.centerX(), a.centerY(), edge));
        }
        return targets;
    }

    private static void tap(QookieHudView hud, Target target) {
        long now = SystemClock.uptimeMillis();
        MotionEvent down = MotionEvent.obtain(now, now, MotionEvent.ACTION_DOWN, target.x, target.y, 0);
        MotionEvent up = MotionEvent.obtain(now, now + 10, MotionEvent.ACTION_UP, target.x, target.y, 0);
        try {
            hud.dispatchTouchEvent(down);
            hud.dispatchTouchEvent(up);
        } finally {
            down.recycle();
            up.recycle();
        }
    }

    private static final class Target {
        final int index, x, y;
        final boolean edge;

        Target(int index, int x, int y, boolean edge) {
            this.index = index;
            this.x = x;
            this.y = y;
            this.edge = edge;
        }
    }
}
