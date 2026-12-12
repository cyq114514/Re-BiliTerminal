package com.RobinNotBad.BiliClient.adapter.favorite;

import static org.junit.Assert.*;

import android.app.Activity;
import android.content.SharedPreferences;

import com.RobinNotBad.BiliClient.event.SnackEvent;
import com.RobinNotBad.BiliClient.event.VideoFavoriteEvent;
import com.RobinNotBad.BiliClient.util.SharedPreferencesUtil;

import org.greenrobot.eventbus.EventBus;
import org.greenrobot.eventbus.Subscribe;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.Shadows;

import java.util.ArrayList;
import java.util.Arrays;

@RunWith(RobolectricTestRunner.class)
public class FolderChooseResultTest {
    private Activity activity;
    private SharedPreferences previous;
    private FolderChooseAdapter adapter;
    private final ArrayList<VideoFavoriteEvent> events = new ArrayList<>();

    @Before
    public void setUp() {
        activity = Robolectric.buildActivity(Activity.class).setup().get();
        previous = SharedPreferencesUtil.sharedPreferences;
        SharedPreferencesUtil.sharedPreferences = activity.getSharedPreferences("favorite_result_test", 0);
        SharedPreferencesUtil.sharedPreferences.edit().clear().putLong(SharedPreferencesUtil.mid, 42L)
                .putBoolean("fav_notice", false).commit();
        adapter = new FolderChooseAdapter(activity, new ArrayList<>(Arrays.asList("A", "B")),
                new ArrayList<>(Arrays.asList(11L, 22L)), new ArrayList<>(Arrays.asList(false, false)), 123L);
        EventBus.getDefault().register(this);
    }

    @After
    public void tearDown() {
        EventBus.getDefault().unregister(this);
        Shadows.shadowOf(activity.getMainLooper()).idle();
        EventBus.getDefault().removeStickyEvent(SnackEvent.class);
        SharedPreferencesUtil.sharedPreferences.edit().clear().commit();
        SharedPreferencesUtil.sharedPreferences = previous;
    }

    @Subscribe
    public void onFavorite(VideoFavoriteEvent event) {
        events.add(event);
    }

    @Test
    public void successAfterBackStillConfirmsOriginalVideoExactlyOnce() {
        assertTrue(adapter.beginChange(0));
        assertFalse(adapter.beginChange(1));
        assertTrue(events.get(0).pending);
        assertTrue(events.get(0).favoured);
        assertEquals(0, events.get(0).countDelta);
        activity.finish();
        adapter.completeChange(null);
        adapter.completeChange(null);
        assertEquals(2, events.size());
        VideoFavoriteEvent result = events.get(1);
        assertTrue(result.matches(42L, 123L));
        assertFalse(result.matches(42L, 999L));
        assertFalse(result.matches(43L, 123L));
        assertFalse(result.pending);
        assertTrue(result.favoured);
        assertEquals(1, result.countDelta);
    }

    @Test
    public void failedAddAndFailedRemovalRollBackEvenAfterBack() {
        adapter.beginChange(0);
        adapter.completeChange("添加失败");
        assertFalse(adapter.chooseState.get(0));
        assertFalse(events.get(1).favoured);
        assertEquals(0, events.get(1).countDelta);
        adapter.beginChange(0);
        adapter.completeChange(null);
        adapter.beginChange(0);
        assertFalse(events.get(4).favoured);
        activity.finish();
        adapter.completeChange("删除失败");
        assertTrue(adapter.chooseState.get(0));
        assertTrue(events.get(5).favoured);
        assertEquals(0, events.get(5).countDelta);
    }

    @Test
    public void onlyFirstAddAndLastRemovalChangeCount() {
        for (int index : new int[]{0, 1, 0, 1}) {
            assertTrue(adapter.beginChange(index));
            adapter.completeChange(null);
        }
        assertEquals(1, events.get(1).countDelta);
        assertEquals(0, events.get(3).countDelta);
        assertTrue(events.get(5).favoured);
        assertEquals(0, events.get(5).countDelta);
        assertFalse(events.get(7).favoured);
        assertEquals(-1, events.get(7).countDelta);
    }

    @Test
    public void accountSwitchDiscardsLateResult() {
        adapter.beginChange(0);
        SharedPreferencesUtil.sharedPreferences.edit().putLong(SharedPreferencesUtil.mid, 43L).commit();
        adapter.completeChange(null);
        assertEquals(1, events.size());
        assertTrue(activity.isFinishing());
    }
}
