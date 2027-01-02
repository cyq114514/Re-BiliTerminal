package com.RobinNotBad.BiliClient.activity.player;

import android.view.MotionEvent;
import android.content.SharedPreferences;
import android.view.InputDevice;
import android.view.View;
import android.widget.RelativeLayout;

import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.util.RotaryScrollHelper;
import com.RobinNotBad.BiliClient.util.SharedPreferencesUtil;

import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import static org.junit.Assert.*;
import static org.robolectric.util.ReflectionHelpers.*;

/** Exercise the real HUD callbacks without starting IJK or requesting network data. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33)
public class QookiePlayerStateTest {
    private PlayerActivity player;
    private QookieHudView hud;

    @Before public void attachHud() {
        player = Robolectric.buildActivity(PlayerActivity.class).get();
        player.setContentView(R.layout.activity_player);
        setField(player, "layout_control", player.findViewById(R.id.control_layout));
        setField(player, "qookie_layout", true);
        callInstanceMethod(player, "initQookieHud");
        hud = getField(player, "qookieHud");
        assertNotNull(hud);
    }

    @Test public void lockedSurfaceSwallowsSwipeAndRevealsUnlockOnRelease() {
        setField(player, "layout_video", new RelativeLayout(player));
        callInstanceMethod(player, "setVideoGestures");
        setField(player, "qookieLocked", true);
        hud.setLocked(true);
        View lock = getField(hud, "btnLock");
        lock.setVisibility(View.GONE);
        View controls = player.findViewById(R.id.control_layout);
        for (int action : new int[]{MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE, MotionEvent.ACTION_UP}) {
            MotionEvent e = MotionEvent.obtain(0, 0, action, action == MotionEvent.ACTION_DOWN ? 12 : 200, 80, 0);
            try { assertTrue(controls.dispatchTouchEvent(e)); } finally { e.recycle(); }
        }
        assertEquals(View.VISIBLE, lock.getVisibility());
        assertFalse((boolean) getField(player, "seekDragActive"));
        assertFalse((boolean) getField(player, "doubleTapPending"));
    }

    @Test public void hiddenHudDoesNotScrollAndLockClosesMenu() {
        hud.setMoreOpened(true);
        hud.setVisibility(View.GONE);
        assertFalse(hud.onCrownScroll(1));
        hud.setVisibility(View.VISIBLE);
        hud.setLocked(true);
        assertFalse(hud.isMoreOpened());
        hud.setLocked(false);
        assertFalse(hud.onCrownScroll(1));
    }

    @Test public void crownMoreKeepsOriginalSmoothScrollAtGeneralSensitivity() {
        String key = RotaryScrollHelper.RotaryPage.GENERAL.prefKey();
        SharedPreferences prefs = SharedPreferencesUtil.getSharedPreferences();
        boolean had = prefs.contains(key);
        int previous = prefs.getInt(key, 100);
        prefs.edit().putInt(key, 70).commit();
        try {
            hud.setMoreOpened(true);
            // Explicitly selecting 70% scales raw pulses continuously, not rounded row steps.
            // Crown direction: axis>0 moves More forward (same convention as RoundMorePage).
            float[] expected = {0.7f, 1.4f, 1.75f};
            int pulse = 0;
            for (float axis : new float[]{1f, 1f, 0.5f}) {
                MotionEvent.PointerProperties pointer = new MotionEvent.PointerProperties();
                pointer.id = 0;
                MotionEvent.PointerCoords coords = new MotionEvent.PointerCoords();
                coords.setAxisValue(MotionEvent.AXIS_SCROLL, axis);
                MotionEvent event = MotionEvent.obtain(0, 1, MotionEvent.ACTION_SCROLL, 1,
                        new MotionEvent.PointerProperties[]{pointer}, new MotionEvent.PointerCoords[]{coords},
                        0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_ROTARY_ENCODER, 0);
                try { assertTrue(player.onGenericMotionEvent(event)); }
                finally { event.recycle(); }
                assertEquals("continuous displacement after each actual player pulse",
                        expected[pulse++], (float) getField(hud, "moreScroll"), 0.001f);
            }
            assertEquals(3, pulse);
        } finally {
            if (had) prefs.edit().putInt(key, previous).commit();
            else prefs.edit().remove(key).commit();
        }
    }

    @Test public void qualityDoesNotRequireRectangularButton() {
        setField(player, "isOnlineVideo", true);
        setField(player, "qnStrList", new String[]{"720P", "1080P"});
        setField(player, "qnValueList", new int[]{64, 80});
        setField(player, "layout_card_bg", player.findViewById(R.id.card_bg));
        View card = player.findViewById(R.id.quality_selector_card);
        setField(player, "card_quality_selector", card);
        QookieHudView.QookieActions actions = getField(hud, "actions");
        actions.qookieQuality();
        assertEquals(View.VISIBLE, card.getVisibility());
        assertEquals(View.VISIBLE, player.findViewById(R.id.card_bg).getVisibility());
    }

    @Test public void pageChangeInvalidatesSegmentRequestAndClearsMenu() {
        hud.setViewpointAvailable(true);
        int generation = getField(player, "viewPointGeneration");
        callInstanceMethod(player, "resetViewPoints");
        assertFalse((boolean) getField(hud, "viewpointAvailable"));
        assertEquals(generation + 1, (int) getField(player, "viewPointGeneration"));
    }
}
