package com.RobinNotBad.BiliClient.ui;

import android.content.Context;
import android.graphics.Rect;
import android.view.View;
import android.widget.ImageButton;

import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;

import com.RobinNotBad.BiliClient.activity.player.QookieHudView;

import org.junit.Test;
import org.junit.runner.RunWith;

import static org.junit.Assert.*;

@RunWith(AndroidJUnit4.class)
public class QookieControlsDeviceTest {
    @Test public void menuTargetsStaySeparateWhileScrolling() {
        Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> {
            QookieHudView hud = new QookieHudView(context);
            for (int side : new int[]{320, 384, 454, 480}) {
                int spec = View.MeasureSpec.makeMeasureSpec(side, View.MeasureSpec.EXACTLY);
                hud.setMoreOpened(true);
                for (int step = 0; step <= 40; step++) {
                    hud.measure(spec, spec);
                    hud.layout(0, 0, side, side);
                    int visible = 0;
                    for (int i = 0; i < hud.getChildCount(); i++) {
                        View slot = hud.getChildAt(i);
                        if (!(slot instanceof ImageButton) || !(slot.getTag() instanceof Integer)
                                || slot.getVisibility() != View.VISIBLE) continue;
                        visible++;
                        Rect a = new Rect();
                        slot.getHitRect(a);
                        assertTrue(a.width() > slot.getPaddingLeft() + slot.getPaddingRight());
                        for (int j = 0; j < hud.getChildCount(); j++) {
                            View button = hud.getChildAt(j);
                            if (!(button instanceof ImageButton) || button == slot
                                    || button.getVisibility() != View.VISIBLE) continue;
                            Rect b = new Rect();
                            button.getHitRect(b);
                            assertFalse(side + " step=" + step + ": " + a + " / " + b, Rect.intersects(a, b));
                        }
                    }
                    if (step == 0) assertEquals(3, visible);
                    assertTrue(visible > 0);
                    assertTrue(hud.onCrownScroll(-0.125f));
                }
                hud.setLocked(true);
                assertFalse(hud.isMoreOpened());
                assertFalse(hud.onCrownScroll(-1));
                hud.setLocked(false);
            }
        });
    }
}
