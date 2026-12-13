package com.RobinNotBad.BiliClient.ui;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.SystemClock;
import android.view.View;
import androidx.lifecycle.Lifecycle;
import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.activity.player.PlayerActivity;
import java.io.File;
import java.lang.reflect.Field;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

@RunWith(AndroidJUnit4.class)
public class PlayerResumeDeviceTest {
    private static final String[] KEYS = {
            "player_display", "player_codec", "player_background", "player_local_resume",
            "player_autolandscape", "ui_landscape", "dev_player_rotate_software"
    };
    private Context context;
    private SharedPreferences prefs;
    private java.util.Map<String, ?> previous;

    @Before public void setUp() {
        context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        prefs = context.getSharedPreferences("default", Context.MODE_PRIVATE);
        previous = prefs.getAll();
        assertTrue(prefs.edit().putBoolean("player_display", true)
                .putBoolean("player_codec", false).putBoolean("player_background", true)
                .putBoolean("player_local_resume", false).putBoolean("player_autolandscape", false)
                .putBoolean("ui_landscape", false).putBoolean("dev_player_rotate_software", false)
                .commit());
    }

    @After public void restorePreferences() {
        SharedPreferences.Editor editor = prefs.edit();
        for (String key : KEYS) {
            Object value = previous.get(key);
            if (value instanceof Boolean) editor.putBoolean(key, (Boolean) value);
            else editor.remove(key);
        }
        editor.commit();
    }

    @Test public void textureDrawsNewFramesAfterBackgroundAndManualPauseStaysPaused() {
        try (ActivityScenario<PlayerActivity> player = ActivityScenario.launch(intent())) {
            State started = awaitFrames(player, 0, 0);
            player.moveToState(Lifecycle.State.CREATED);
            player.moveToState(Lifecycle.State.RESUMED);
            awaitFrames(player, started.frames, started.position);

            player.onActivity(activity -> {
                View playPause = activity.findViewById(R.id.button_video);
                assertTrue("暂停按钮未响应", playPause.performClick());
            });
            assertFalse(state(player).playing);
            player.moveToState(Lifecycle.State.CREATED);
            player.moveToState(Lifecycle.State.RESUMED);
            SystemClock.sleep(1800);
            assertFalse("返回前台不应擅自播放已手动暂停的视频", state(player).playing);
        }
    }

    @Test public void finishingThenReopeningDrawsFramesOnTheNewPlayer() {
        try (ActivityScenario<PlayerActivity> first = ActivityScenario.launch(intent())) {
            awaitFrames(first, 0, 0);
            first.onActivity(PlayerActivity::finish);
            try (ActivityScenario<PlayerActivity> reopened = ActivityScenario.launch(intent())) {
                awaitFrames(reopened, 0, 0);
            }
        }
    }

    private Intent intent() {
        File fixture = new File(context.getFilesDir(), "player-resume-fixture.mp4");
        assertTrue("设备没有离线播放器测试素材", fixture.isFile() && fixture.length() > 0);
        return new Intent(context, PlayerActivity.class)
                .putExtra("url", fixture.getAbsolutePath()).putExtra("title", "离线画面恢复回归");
    }

    private static State awaitFrames(ActivityScenario<PlayerActivity> scenario, long afterFrame, int afterPosition) {
        long deadline = SystemClock.elapsedRealtime() + 20000;
        State current;
        do {
            current = state(scenario);
            if (current.playing && current.frames > afterFrame + 1
                    && current.position >= afterPosition + 300) return current;
            SystemClock.sleep(100);
        } while (SystemClock.elapsedRealtime() < deadline);
        fail("没有看到播放进度与新画面同时推进：frames=" + current.frames
                + ", position=" + current.position + ", playing=" + current.playing);
        throw new AssertionError();
    }

    private static State state(ActivityScenario<PlayerActivity> scenario) {
        AtomicReference<State> result = new AtomicReference<>();
        scenario.onActivity(activity -> {
            try {
                result.set(new State(field("textureFrameSerial").getLong(activity),
                        field("video_now").getInt(activity), field("isPlaying").getBoolean(activity)));
            } catch (ReflectiveOperationException error) {
                throw new AssertionError(error);
            }
        });
        return result.get();
    }

    private static Field field(String name) throws ReflectiveOperationException {
        Field value = PlayerActivity.class.getDeclaredField(name);
        value.setAccessible(true);
        return value;
    }

    private static final class State {
        final long frames;
        final int position;
        final boolean playing;

        State(long frames, int position, boolean playing) {
            this.frames = frames;
            this.position = position;
            this.playing = playing;
        }
    }
}
