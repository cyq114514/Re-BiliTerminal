package com.RobinNotBad.BiliClient.activity.base;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import android.app.Application;
import android.content.Context;
import android.view.LayoutInflater;
import android.view.View;

import androidx.appcompat.view.ContextThemeWrapper;
import androidx.test.core.app.ApplicationProvider;

import com.RobinNotBad.BiliClient.R;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.util.concurrent.atomic.AtomicInteger;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33, application = Application.class)
public class RefreshMainActionsTest {
    private static View inflateRow() {
        Context context = new ContextThemeWrapper(
                ApplicationProvider.getApplicationContext(), R.style.Theme_BiliClient);
        return LayoutInflater.from(context).inflate(R.layout.activity_simple_main_refresh, null);
    }

    @Test public void roundHidesButtonAndLongPressDoesNotReplaceMenuTap() {
        View row = inflateRow();
        View button = row.findViewById(R.id.btn_refresh);
        View top = row.findViewById(R.id.top);
        View clock = row.findViewById(R.id.timeText);
        AtomicInteger refreshed = new AtomicInteger(), menu = new AtomicInteger();
        top.setOnClickListener(v -> menu.incrementAndGet());

        assertFalse(RefreshMainActivity.bindRefreshActions(button, top, clock, true, true, refreshed::incrementAndGet));
        assertEquals(View.GONE, button.getVisibility());
        assertTrue(top.performClick());
        assertEquals(1, menu.get());
        assertEquals(0, refreshed.get());
        assertTrue(top.performLongClick());
        assertTrue(clock.performLongClick());
        assertEquals(2, refreshed.get());
        assertEquals(1, menu.get());
    }

    @Test public void clockTapFollowsCurrentTitleActionAndLongPressOnlyRefreshes() {
        View row = inflateRow();
        View top = row.findViewById(R.id.top);
        View clock = row.findViewById(R.id.timeText);
        AtomicInteger exits = new AtomicInteger(), refreshes = new AtomicInteger();
        RefreshMainActivity.bindRefreshActions(row.findViewById(R.id.btn_refresh), top, clock,
                true, true, refreshes::incrementAndGet);
        top.setOnClickListener(v -> exits.incrementAndGet());
        assertTrue(clock.performClick());
        assertTrue(clock.performLongClick());
        assertEquals(1, exits.get());
        assertEquals(1, refreshes.get());
    }

    @Test public void squareKeepsButtonPreferenceAndClockShortcut() {
        View row = inflateRow();
        View button = row.findViewById(R.id.btn_refresh);
        View top = row.findViewById(R.id.top);
        View clock = row.findViewById(R.id.timeText);
        AtomicInteger refreshed = new AtomicInteger();

        assertTrue(RefreshMainActivity.bindRefreshActions(button, top, clock, false, true, refreshed::incrementAndGet));
        assertEquals(View.VISIBLE, button.getVisibility());
        assertTrue(button.performClick());
        assertEquals(1, refreshed.get());
        assertFalse(top.isLongClickable());

        assertFalse(RefreshMainActivity.bindRefreshActions(button, top, clock, false, false, refreshed::incrementAndGet));
        assertEquals(View.GONE, button.getVisibility());
        assertTrue(clock.performLongClick());
        assertEquals(2, refreshed.get());
    }

    @Test public void unregisteredPageNeverShowsADeadButton() {
        View row = inflateRow();
        View button = row.findViewById(R.id.btn_refresh);
        View top = row.findViewById(R.id.top);
        View clock = row.findViewById(R.id.timeText);
        assertFalse(RefreshMainActivity.bindRefreshActions(button, top, clock, true, true, null));
        assertEquals(View.GONE, button.getVisibility());
        assertFalse(top.isLongClickable());
        assertFalse(clock.isLongClickable());
    }
}
