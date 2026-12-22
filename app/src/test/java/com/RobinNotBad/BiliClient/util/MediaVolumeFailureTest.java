package com.RobinNotBad.BiliClient.util;

import android.app.Application;
import android.content.Context;
import android.content.ContextWrapper;
import android.content.SharedPreferences;
import android.media.AudioManager;
import android.os.Looper;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.widget.RelativeLayout;
import android.widget.SeekBar;
import android.widget.TextView;

import androidx.test.core.app.ApplicationProvider;

import com.RobinNotBad.BiliClient.BiliTerminal;
import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.activity.player.AudioPlayerActivity;
import com.RobinNotBad.BiliClient.activity.player.PlayerActivity;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.Implementation;
import org.robolectric.annotation.Implements;
import org.robolectric.util.ReflectionHelpers;

import java.util.concurrent.TimeUnit;

import static org.junit.Assert.*;
import static org.robolectric.Shadows.shadowOf;

@RunWith(RobolectricTestRunner.class)
@Config(application = Application.class, shadows = MediaVolumeFailureTest.FaultyService.class)
public class MediaVolumeFailureTest {
    enum Fault { NONE, MAX, GET, SET, IGNORED, LOSE_SERVICE_AFTER_SET }

    /** Simulate the exception at the Android Binder client boundary, not a defective player. */
    @Implements(AudioManager.class)
    public static class FaultyService {
        static Fault fault;
        static int level, sets;

        @Implementation protected int getStreamMaxVolume(int stream) {
            assertEquals(AudioManager.STREAM_MUSIC, stream);
            if (fault == Fault.MAX) throw new IllegalStateException("service restarting");
            return 15;
        }
        @Implementation protected int getStreamVolume(int stream) {
            assertEquals(AudioManager.STREAM_MUSIC, stream);
            if (fault == Fault.GET) throw new NullPointerException("remote Iterable.iterator()");
            return level;
        }
        @Implementation protected void setStreamVolume(int stream, int next, int flags) {
            assertEquals(AudioManager.STREAM_MUSIC, stream);
            assertEquals(0, flags);
            sets++;
            if (fault == Fault.SET) throw new SecurityException("audio service rejected write");
            if (fault != Fault.IGNORED) level = next;
            if (fault == Fault.LOSE_SERVICE_AFTER_SET) fault = Fault.GET;
        }
    }

    private Context context, previousContext;
    private SharedPreferences previousPrefs;

    @Before public void setup() {
        previousContext = BiliTerminal.context;
        previousPrefs = SharedPreferencesUtil.sharedPreferences;
        context = ApplicationProvider.getApplicationContext();
        BiliTerminal.context = context;
        SharedPreferencesUtil.sharedPreferences = context.getSharedPreferences("volume-test", Context.MODE_PRIVATE);
        SharedPreferencesUtil.sharedPreferences.edit().clear().commit();
        FaultyService.fault = Fault.NONE;
        FaultyService.level = 12;
        FaultyService.sets = 0;
    }

    @After public void restore() {
        BiliTerminal.context = previousContext;
        SharedPreferencesUtil.sharedPreferences = previousPrefs;
    }

    @Test public void realAudioKeysAndButtonsSurviveRemoteFailureThenRecover() {
        // Bind the production controls, without starting playback, telemetry or a network request.
        AudioPlayerActivity activity = Robolectric.buildActivity(AudioPlayerActivity.class).get();
        activity.setContentView(R.layout.activity_audio_player);
        ReflectionHelpers.callInstanceMethod(activity, "bindVolumeControls");
        TextView label = activity.findViewById(R.id.volPercent);
        assertEquals("80%", label.getText().toString());
        int key = KeyEvent.KEYCODE_VOLUME_UP;
        for (Fault fault : new Fault[]{Fault.MAX, Fault.GET, Fault.SET, Fault.IGNORED}) {
            FaultyService.fault = fault;
            FaultyService.sets = 0;
            assertTrue(activity.onKeyDown(key, new KeyEvent(KeyEvent.ACTION_DOWN, key)));
            assertTrue(activity.onKeyUp(key, new KeyEvent(KeyEvent.ACTION_UP, key)));
            assertTrue(activity.findViewById(R.id.volDown).performClick());
            assertEquals(12, FaultyService.level);
            assertEquals(fault == Fault.SET || fault == Fault.IGNORED ? 2 : 0, FaultyService.sets);
            assertEquals("80%", label.getText().toString());
        }
        FaultyService.fault = Fault.NONE;
        assertTrue(activity.findViewById(R.id.volUp).performClick());
        assertEquals(13, FaultyService.level);
        assertEquals("87%", label.getText().toString());
        key = KeyEvent.KEYCODE_DPAD_DOWN;
        assertTrue(activity.onKeyDown(key, new KeyEvent(KeyEvent.ACTION_DOWN, key)));
        assertTrue(activity.onKeyUp(key, new KeyEvent(KeyEvent.ACTION_UP, key)));
        assertEquals(12, FaultyService.level);
    }

    @Test public void draggingRetainsConfirmedThumbUntilServiceCanReadAgain() {
        AudioPlayerActivity activity = Robolectric.buildActivity(AudioPlayerActivity.class).get();
        activity.setContentView(R.layout.activity_audio_player);
        ReflectionHelpers.callInstanceMethod(activity, "bindVolumeControls");
        SeekBar bar = activity.findViewById(R.id.volumeBar);
        TextView label = activity.findViewById(R.id.volPercent);
        bar.setPadding(0, 0, 0, 0);
        bar.setLayoutDirection(android.view.View.LAYOUT_DIRECTION_LTR);
        bar.layout(0, 0, 400, 60);
        assertEquals(12, bar.getProgress());

        // A real touch first changes the widget, then AudioService fails both reads.
        FaultyService.fault = Fault.GET;
        dragToLeft(bar);
        assertEquals(0, FaultyService.sets);
        assertEquals(12, bar.getProgress());
        assertFalse(bar.isEnabled());
        assertEquals("—", label.getText().toString());

        FaultyService.fault = Fault.NONE;
        ReflectionHelpers.callInstanceMethod(activity, "syncVolumeUi");
        assertTrue(bar.isEnabled());
        // A write can also reach the service but fail on readback: don't claim success or retry.
        FaultyService.fault = Fault.LOSE_SERVICE_AFTER_SET;
        dragToLeft(bar);
        assertEquals(1, FaultyService.sets);
        assertEquals(0, FaultyService.level);
        assertEquals(12, bar.getProgress());
        assertFalse(bar.isEnabled());
        assertEquals("—", label.getText().toString());

        FaultyService.fault = Fault.NONE;
        ReflectionHelpers.callInstanceMethod(activity, "syncVolumeUi");
        assertTrue(bar.isEnabled());
        assertEquals(0, bar.getProgress());
        assertEquals("0%", label.getText().toString());
        assertEquals(1, FaultyService.sets);
    }

    private static void dragToLeft(SeekBar bar) {
        // SeekBar inside a scroll container starts tracking after touch slop.
        float from = bar.getWidth() * 0.8f;
        float[] xs = {from, 0, 0};
        int[] actions = {MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE, MotionEvent.ACTION_UP};
        long time = android.os.SystemClock.uptimeMillis();
        for (int i = 0; i < actions.length; i++) {
            MotionEvent event = MotionEvent.obtain(time, time + i * 10, actions[i], xs[i], 30, 0);
            try {
                bar.dispatchTouchEvent(event);
            } finally {
                event.recycle();
            }
        }
    }

    @Test public void keysReportOnlyConfirmedChangesAndKeepLongPressSeparate() {
        int[] shown = {-1}, panels = {0};
        VolumeKeyHelper helper = new VolumeKeyHelper(context, new VolumeKeyHelper.Host() {
            public void showVolumePercent(int percent) { shown[0] = percent; }
            public void showVolumePanel() { panels[0]++; }
        });
        int key = KeyEvent.KEYCODE_DPAD_UP;
        for (Fault fault : new Fault[]{Fault.MAX, Fault.GET, Fault.SET, Fault.IGNORED}) {
            FaultyService.fault = fault;
            assertTrue(helper.onKeyDown(key, new KeyEvent(KeyEvent.ACTION_DOWN, key)));
            assertTrue(helper.onKeyUp(key, new KeyEvent(KeyEvent.ACTION_UP, key)));
            assertEquals(-1, shown[0]);
        }
        shadowOf(Looper.getMainLooper()).idleFor(601, TimeUnit.MILLISECONDS);
        assertEquals(0, panels[0]);
        FaultyService.fault = Fault.GET;
        assertTrue(helper.onKeyDown(key, new KeyEvent(KeyEvent.ACTION_DOWN, key)));
        shadowOf(Looper.getMainLooper()).idleFor(599, TimeUnit.MILLISECONDS);
        assertEquals(0, panels[0]);
        shadowOf(Looper.getMainLooper()).idleFor(1, TimeUnit.MILLISECONDS);
        assertEquals(1, panels[0]);
        FaultyService.fault = Fault.NONE;
        assertTrue(helper.onKeyDown(key, new KeyEvent(0, 650, KeyEvent.ACTION_DOWN, key, 1)));
        assertEquals(12, FaultyService.level);
        assertEquals(-1, shown[0]);
        assertTrue(helper.onKeyUp(key, new KeyEvent(KeyEvent.ACTION_UP, key)));
        assertTrue(helper.onKeyDown(key, new KeyEvent(KeyEvent.ACTION_DOWN, key)));
        assertEquals(87, shown[0]);
        helper.cancel();
        shadowOf(Looper.getMainLooper()).idleFor(601, TimeUnit.MILLISECONDS);
        assertEquals(1, panels[0]);
        assertFalse(helper.onKeyDown(KeyEvent.KEYCODE_SPACE, new KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_SPACE)));
    }

    @Test public void ordinaryAndQookieButtonTargetKeepPendingRestoreOnFailure() {
        PlayerActivity activity = Robolectric.buildActivity(PlayerActivity.class).get();
        ReflectionHelpers.setField(activity, "layout_control", new RelativeLayout(activity));
        ReflectionHelpers.setField(activity, "savedMediaVolumeForMute", 9);
        MediaVolumeRestorer.remember(9);
        for (Fault fault : new Fault[]{Fault.MAX, Fault.GET, Fault.SET, Fault.IGNORED}) {
            FaultyService.fault = fault;
            activity.changeVolume(true);
            assertEquals(9, ((Integer) ReflectionHelpers.getField(activity, "savedMediaVolumeForMute")).intValue());
            assertEquals(9, SharedPreferencesUtil.getInt("player_mute_pending_volume", -1));
        }
        FaultyService.fault = Fault.NONE;
        activity.changeVolume(false);
        assertEquals(11, FaultyService.level);
        assertEquals(-1, ((Integer) ReflectionHelpers.getField(activity, "savedMediaVolumeForMute")).intValue());
        assertEquals(-1, SharedPreferencesUtil.getInt("player_mute_pending_volume", -1));
    }

    @Test public void crownNeverUsesFabricatedBaselineAndRealMuteIsDistinctFromUnavailable() {
        for (Fault fault : new Fault[]{Fault.MAX, Fault.GET, Fault.SET, Fault.IGNORED}) {
            FaultyService.fault = fault;
            FaultyService.sets = 0;
            assertEquals(-1, RoundSystemVolume.stepLevels(+1));
            assertEquals(-1, RoundSystemVolume.stepLevels(-1));
            assertEquals(12, FaultyService.level);
            assertEquals(fault == Fault.SET || fault == Fault.IGNORED ? 2 : 0, FaultyService.sets);
        }
        FaultyService.fault = Fault.NONE;
        assertEquals(87, RoundSystemVolume.stepLevels(+1));
        assertEquals(13, FaultyService.level);
        assertEquals(100, RoundSystemVolume.stepLevels(Integer.MAX_VALUE));
        assertEquals(0, RoundSystemVolume.stepLevels(Integer.MIN_VALUE));
        assertEquals(0, RoundSystemVolume.currentPercent());
        Context noAudio = new ContextWrapper(context) {
            @Override public Object getSystemService(String name) {
                return AUDIO_SERVICE.equals(name) ? null : super.getSystemService(name);
            }
        };
        BiliTerminal.context = noAudio;
        assertEquals(-1, RoundSystemVolume.currentPercent());
        assertEquals(-1, VolumeKeyHelper.stepSystemVolume(noAudio, +1));
    }
}
