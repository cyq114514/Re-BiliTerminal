package com.RobinNotBad.BiliClient.ui;

import android.content.Context;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageButton;

import androidx.appcompat.view.ContextThemeWrapper;
import androidx.test.core.app.ApplicationProvider;

import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.activity.player.QookieHudView;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;

import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = 33)
public class VideoPollWatchLayoutTest {
    @Test
    @Config(qualifiers = "w180dp-h180dp-notround-watch-xhdpi")
    public void squareWatchInflatesBothControlLayoutsAndQookie() {
        verifyMenus(false, 360);
    }

    @Test
    @Config(qualifiers = "w192dp-h192dp-round-watch-xhdpi")
    public void roundWatchInflatesBothControlLayoutsAndQookie() {
        verifyMenus(true, 384);
    }

    private void verifyMenus(boolean round, int sizePx) {
        Context context = new ContextThemeWrapper(
                ApplicationProvider.getApplicationContext(), R.style.Theme_NoSwipe);
        assertEquals(round, context.getResources().getConfiguration().isScreenRound());
        String pollLabel = context.getString(R.string.player_video_poll);
        int spec = View.MeasureSpec.makeMeasureSpec(sizePx, View.MeasureSpec.EXACTLY);
        for (int layout : new int[]{R.layout.activity_player, R.layout.activity_player_legacy}) {
            View root = LayoutInflater.from(context).inflate(layout, null);
            View more = root.findViewById(R.id.right_second);
            ImageButton poll = root.findViewById(R.id.video_poll_btn);
            assertNotNull(poll);
            assertNotNull(poll.getDrawable());
            assertEquals(pollLabel, poll.getContentDescription());
            assertEquals(View.GONE, poll.getVisibility());
            more.setVisibility(View.VISIBLE);
            poll.setVisibility(View.VISIBLE); // emulate the existing timed state transition
            root.measure(spec, spec);
            root.layout(0, 0, sizePx, sizePx);
            // Legacy uses 34dp; modern uses 30dp. Match the existing neighbor instead of reshaping it.
            View neighbor = root.findViewById(R.id.interaction_backtrack_btn);
            assertEquals(neighbor.getLayoutParams().width, poll.getWidth());
            assertEquals(neighbor.getLayoutParams().height, poll.getHeight());
            assertTrue(poll.getWidth() >= 60);
        }

        QookieHudView hud = new QookieHudView(context);
        hud.setMoreOpened(true);
        assertNull(findByDescription(hud, pollLabel));
        hud.setVideoPollAvailable(true);
        hud.measure(spec, spec);
        hud.layout(0, 0, sizePx, sizePx);
        View action = findByDescription(hud, pollLabel);
        assertNotNull(action);
        assertTrue(action.isClickable());
        assertEquals(View.VISIBLE, action.getVisibility());
        assertTrue(action.getWidth() > 0);
        assertTrue(action.getHeight() > 0);
        assertTrue(action.getLeft() >= 0 && action.getRight() <= sizePx);
        assertTrue(action.getTop() >= 0 && action.getBottom() <= sizePx);
        hud.setVideoPollAvailable(false);
        hud.measure(spec, spec);
        hud.layout(0, 0, sizePx, sizePx);
        assertNull(findByDescription(hud, pollLabel));
    }

    private View findByDescription(View view, String description) {
        if (view.getVisibility() != View.VISIBLE) return null;
        if (description.contentEquals(view.getContentDescription() == null ? "" : view.getContentDescription())) return view;
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) {
                View found = findByDescription(group.getChildAt(i), description);
                if (found != null) return found;
            }
        }
        return null;
    }
}
