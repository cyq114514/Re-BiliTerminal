package com.RobinNotBad.BiliClient.ui;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.os.SystemClock;
import android.view.SurfaceView;
import android.view.TextureView;

import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import androidx.test.uiautomator.UiDevice;

import com.RobinNotBad.BiliClient.activity.player.PlayerActivity;
import com.RobinNotBad.BiliClient.util.SharedPreferencesUtil;

import org.junit.Test;
import org.junit.runner.RunWith;

import java.io.File;
import java.lang.reflect.Field;
import java.util.concurrent.atomic.AtomicReference;

@RunWith(AndroidJUnit4.class)
public final class Api21StartupSurfacePreflightTest {
    @Test public void softwareWindowPlaybackMatchesBranchExpectation() {
        assertEquals("explicit API 21 preflight", 21, Build.VERSION.SDK_INT);
        assertEquals("x86 preflight", "x86", Build.SUPPORTED_ABIS[0]);
        String lane = InstrumentationRegistry.getArguments().getString("api21_lane");
        assertTrue("expected candidate/baseline mode",
                "candidate".equals(lane) || "baseline".equals(lane));
        boolean candidate = "candidate".equals(lane);
        Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        SharedPreferences prefs = context.getSharedPreferences("default", Context.MODE_PRIVATE);
        assertTrue(prefs.edit().putBoolean("player_display", true)
                .putBoolean("player_codec", false)
                .putBoolean("dev_player_rotate_software", false)
                .putBoolean("player_background", false)
                .putBoolean("player_local_resume", false)
                .putBoolean("player_autolandscape", false).commit());
        File fixture = new File(context.getFilesDir(), "api21-startup-fixture.mp4");
        assertTrue("missing synthetic fixture", fixture.isFile() && fixture.length() > 0);
        try (ActivityScenario<PlayerActivity> scenario = ActivityScenario.launch(
                new Intent(context, PlayerActivity.class)
                        .putExtra("url", fixture.getAbsolutePath())
                        .putExtra("title", "API 21 local startup preflight"))) {
            Snapshot first = await(scenario, candidate);
            screenshot("initial");
            SystemClock.sleep(candidate ? 1200 : 3000);
            Snapshot later = snapshot(scenario);
            screenshot("settled");
            assertTrue("real foreground window required: " + later, later.runningWindow);
            assertFalse("validation manifest must disable actual window HW acceleration: " + later,
                    later.accelerated);
            if (candidate) {
                assertTrue("real fallback SurfaceView and holder required: " + later,
                        later.validSurface && !later.texturePresent);
                assertTrue("IJK rendering event and prepared playback required: " + later,
                        later.rendering && later.prepared && later.playing);
                assertTrue("playback must advance: " + first + " -> " + later,
                        later.position >= first.position + 350);
            } else {
                assertTrue("baseline reproduced wait-for-surface, not random failure: " + later,
                        later.awaiting && later.texturePresent && !later.textureAvailable);
                assertFalse("baseline must not present SurfaceView: " + later, later.validSurface);
                assertFalse("baseline unexpectedly started: " + later,
                        later.rendering || later.prepared || later.playing || later.position > 0);
            }
            assertTrue("in-memory and persisted display preference must remain TextureView",
                    SharedPreferencesUtil.getBoolean("player_display", false)
                            && prefs.getBoolean("player_display", false));
            Bundle result = new Bundle();
            result.putString("stream", "\nAPI21_STARTUP_" + lane.toUpperCase(java.util.Locale.ROOT)
                    + "_VERIFIED initial=" + first + " settled=" + later + "\n");
            InstrumentationRegistry.getInstrumentation().sendStatus(2, result);
        }
    }

    private static Snapshot await(ActivityScenario<PlayerActivity> scenario, boolean candidate) {
        long deadline = SystemClock.elapsedRealtime() + 25000;
        Snapshot latest;
        do {
            latest = snapshot(scenario);
            if (latest.runningWindow && !latest.accelerated) {
                if (candidate && latest.validSurface && !latest.texturePresent
                        && latest.rendering && latest.prepared && latest.playing && latest.position >= 300) {
                    return latest;
                }
                if (!candidate && latest.awaiting && latest.texturePresent
                        && !latest.textureAvailable && !latest.prepared) return latest;
            }
            SystemClock.sleep(100);
        } while (SystemClock.elapsedRealtime() < deadline);
        fail("API21 software startup did not reach expected state: " + latest);
        throw new AssertionError();
    }

    private static Snapshot snapshot(ActivityScenario<PlayerActivity> scenario) {
        AtomicReference<Snapshot> output = new AtomicReference<>();
        try {
            scenario.onActivity(activity -> {
                try {
                    SurfaceView surface = (SurfaceView) field("surfaceView").get(activity);
                    TextureView texture = (TextureView) field("textureView").get(activity);
                    android.view.View decor = activity.getWindow().getDecorView();
                    output.set(new Snapshot(decor.isAttachedToWindow() && decor.isShown()
                            && decor.hasWindowFocus(), decor.isHardwareAccelerated(),
                            surface != null && surface.isShown() && surface.getHolder().getSurface().isValid(),
                            texture != null, texture != null && texture.isAvailable(),
                            field("awaitingPlaybackSurface").getBoolean(activity),
                            field("hasRenderedVideo").getBoolean(activity),
                            field("isPrepared").getBoolean(activity),
                            field("isPlaying").getBoolean(activity),
                            field("video_now").getInt(activity)));
                } catch (ReflectiveOperationException e) {
                    throw new AssertionError(e);
                }
            });
        } catch (RuntimeException e) {
            throw new AssertionError("activity stopped before playback preflight completed", e);
        }
        assertNotNull("couldn't inspect running PlayerActivity", output.get());
        return output.get();
    }

    private static Field field(String name) throws ReflectiveOperationException {
        Field field = PlayerActivity.class.getDeclaredField(name);
        field.setAccessible(true);
        return field;
    }

    private static void screenshot(String stage) {
        try {
            File file = new File(Environment.getExternalStorageDirectory(), "api21-" + stage + ".png");
            UiDevice.getInstance(InstrumentationRegistry.getInstrumentation()).takeScreenshot(file);
        } catch (RuntimeException e) {
            android.util.Log.w("Api21Preflight", "Could not save optional screenshot", e);
        }
    }

    private static final class Snapshot {
        private final boolean runningWindow, accelerated, validSurface, texturePresent,
                textureAvailable, awaiting, rendering, prepared, playing;
        private final int position;

        Snapshot(boolean runningWindow, boolean accelerated, boolean validSurface,
                boolean texturePresent, boolean textureAvailable, boolean awaiting,
                boolean rendering, boolean prepared, boolean playing, int position) {
            this.runningWindow = runningWindow;
            this.accelerated = accelerated;
            this.validSurface = validSurface;
            this.texturePresent = texturePresent;
            this.textureAvailable = textureAvailable;
            this.awaiting = awaiting;
            this.rendering = rendering;
            this.prepared = prepared;
            this.playing = playing;
            this.position = position;
        }

        @Override public String toString() {
            return "focus=" + runningWindow + ", hw=" + accelerated + ", surface=" + validSurface
                    + ", texture=" + texturePresent + "/" + textureAvailable + ", awaiting=" + awaiting
                    + ", render=" + rendering + ", prepared=" + prepared + ", playing=" + playing
                    + ", posMs=" + position;
        }
    }
}
