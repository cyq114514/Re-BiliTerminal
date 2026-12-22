package com.RobinNotBad.BiliClient.activity.music;

import android.app.Activity;
import android.app.Dialog;
import android.app.Instrumentation;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Rect;
import android.media.AudioManager;
import android.os.SystemClock;
import android.view.InputDevice;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.SeekBar;

import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.activity.player.AudioPlayerActivity;
import com.RobinNotBad.BiliClient.model.AudioSong;
import com.RobinNotBad.BiliClient.model.MusicQueue;
import com.RobinNotBad.BiliClient.model.VideoCard;
import com.RobinNotBad.BiliClient.service.AudioPlayerService;
import com.RobinNotBad.BiliClient.util.VolumeGainPanel;

import java.io.File;
import java.lang.reflect.Field;
import java.util.Arrays;
import java.util.Collections;
import tv.danmaku.ijk.media.player.IjkMediaPlayer;

/** Runs in the offline AU instrumentation after the initial 403 -> backup -> real audio clock assertion. */
final class AudioGainDeviceChecks {
    private static void require(boolean pass, String reason) {
        if (!pass) throw new AssertionError(reason);
    }

    private interface Check { void run() throws Exception; }
    private static void ui(Instrumentation inst, Check check) throws Exception {
        Throwable[] failed = new Throwable[1];
        inst.runOnMainSync(() -> {
            try { check.run(); } catch (Throwable t) { failed[0] = t; }
        });
        if (failed[0] != null) throw new AssertionError("audio gain UI: " + failed[0], failed[0]);
    }

    private static SeekBar findBar(View v) {
        if (v instanceof SeekBar) return (SeekBar)v;
        if (v instanceof ViewGroup) {
            ViewGroup group = (ViewGroup)v;
            for (int i = 0; i < group.getChildCount(); i++) {
                SeekBar bar = findBar(group.getChildAt(i));
                if (bar != null) return bar;
            }
        }
        return null;
    }

    private static void turn(Dialog dialog, float axis) {
        long now = SystemClock.uptimeMillis();
        MotionEvent.PointerProperties props = new MotionEvent.PointerProperties();
        props.id = 0;
        MotionEvent.PointerCoords coords = new MotionEvent.PointerCoords();
        coords.setAxisValue(MotionEvent.AXIS_SCROLL, axis);
        MotionEvent ev = MotionEvent.obtain(now, now, MotionEvent.ACTION_SCROLL, 1,
                new MotionEvent.PointerProperties[]{props}, new MotionEvent.PointerCoords[]{coords},
                0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_ROTARY_ENCODER, 0);
        try { require(dialog.dispatchGenericMotionEvent(ev), "crown event not consumed by dialog"); }
        finally { ev.recycle(); }
    }

    private static void touch(SeekBar bar, int action, long down, float x) {
        MotionEvent ev = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, x, bar.getHeight()/2f, 0);
        try { require(bar.dispatchTouchEvent(ev), "slider did not consume touch " + action); }
        finally { ev.recycle(); }
    }

    private static void panel(Instrumentation inst, Activity a, Class<?> owner, int button,
                              boolean longPress, AudioManager am, int systemLevel,
                              SharedPreferences prefs) throws Exception {
        final Dialog[] dlg = {null};
        ui(inst, () -> {
            View entry = a.findViewById(button);
            require(entry != null && entry.isShown() && entry.isEnabled(), "gain entry hidden/disabled");
            require(longPress ? entry.performLongClick() : entry.performClick(), "gain entry has no real listener");
            Field f = owner.getDeclaredField("fineGainDialog");
            f.setAccessible(true);
            dlg[0] = (Dialog) f.get(a);
            require(dlg[0] != null && dlg[0].isShowing(), "wrong gain dialog");
        });
        inst.waitForIdleSync();
        ui(inst, () -> {
            Dialog d = dlg[0];
            SeekBar bar = findBar(d.getWindow().getDecorView());
            require(bar != null && bar.getMax() == 100 && bar.getProgress() == 41, "not 41% software gain");
            Rect visible = new Rect();
            // Reveal the control in the adaptive scroll container on the smallest displays.
            bar.requestRectangleOnScreen(new Rect(0, 0, bar.getWidth(), bar.getHeight()), true);
            require(bar.getGlobalVisibleRect(visible) && visible.width() > 0 && visible.height() > 0, "gain bar is unreachable");
            turn(d, +1f);
            require(bar.getProgress() == 42 && Math.round(prefs.getFloat(VolumeGainPanel.KEY, -1)) == 42,
                    "one detent must persist 41 -> 42");
            if (a instanceof MusicDeviceAcceptance.FixturePage)
                require(((MusicDeviceAcceptance.FixturePage)a).appliedPercent == 42, "no live native gain callback");
            long down = SystemClock.uptimeMillis();
            float x = bar.getPaddingLeft() + (bar.getWidth() - bar.getPaddingLeft() - bar.getPaddingRight()) * .25f;
            touch(bar, MotionEvent.ACTION_DOWN, down, x);
            touch(bar, MotionEvent.ACTION_UP, down, x);
            int touched = bar.getProgress();
            require(touched >= 20 && touched <= 30 && Math.round(prefs.getFloat(VolumeGainPanel.KEY, -1)) == touched,
                    "touch gain not applied/persisted: " + touched);
            turn(d, 42 - touched);
            require(bar.getProgress() == 42, "crown restore");
            require(am.getStreamVolume(AudioManager.STREAM_MUSIC) == systemLevel, "fine adjustment changed system volume");
            d.dismiss();
        });
        inst.waitForIdleSync();
    }

    static void run(Instrumentation inst, boolean round, SharedPreferences prefs, Context ctx) throws Exception {
        MusicDeviceAcceptance.FixturePage au = MusicDeviceAcceptance.opened;
        AudioManager am = (AudioManager)ctx.getSystemService(Context.AUDIO_SERVICE);
        int level = am.getStreamVolume(AudioManager.STREAM_MUSIC);
        require(au.gainTarget != null && au.appliedPercent == 41, "backup player did not receive saved gain");
        IjkMediaPlayer first = au.gainTarget;
        panel(inst, au, MusicPlayerActivity.class, round ? R.id.btnVolume : R.id.btnFineGain, round, am, level, prefs);
        ui(inst, () -> {
            AudioSong song = MusicQueue.get().current(), next = new AudioSong();
            require(song != null, "missing first song");
            next.sid = song.sid + 1; next.title = "second fixture song";
            MusicQueue.get().setQueue(Arrays.asList(song, next), 0);
            require(au.findViewById(R.id.btnNext).performClick(), "next button");
        });
        long until = SystemClock.elapsedRealtime() + 20000;
        boolean[] restarted = {false};
        while (SystemClock.elapsedRealtime() < until && !restarted[0]) {
            ui(inst, () -> {
                IjkMediaPlayer mp = au.gainTarget;
                restarted[0] = mp != null && mp != first && au.appliedPercent == 42 && mp.isPlaying()
                        && mp.getCurrentPosition() >= 300;
            });
            if (!restarted[0]) SystemClock.sleep(80);
        }
        require(restarted[0], "switch/retry did not restore 42% on new playing IJK");
        ui(inst, au::finish);
        inst.waitForIdleSync();
        require(prefs.edit().putFloat(VolumeGainPanel.KEY, 41f).commit(), "seed cache gain");
        VideoCard c = new VideoCard();
        c.title = "cached audio fixture";
        c.localPath = new File(ctx.getFilesDir(), "au-qa.m4a").getAbsolutePath();
        AudioPlayerActivity cached = null;
        try {
            AudioPlayerService.startQueue(ctx, Collections.singletonList(c), 0, "local", "fixture");
            until = SystemClock.elapsedRealtime() + 15000;
            while (SystemClock.elapsedRealtime() < until && AudioPlayerService.getPositionMs() < 300) SystemClock.sleep(100);
            require(AudioPlayerService.isPlaying() && AudioPlayerService.getPositionMs() >= 300, "cached fixture did not play");
            cached = (AudioPlayerActivity)inst.startActivitySync(new Intent(ctx, AudioPlayerActivity.class)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            panel(inst, cached, AudioPlayerActivity.class, round ? R.id.btnVolume : R.id.volUp, true, am, level, prefs);
            require(Math.round(prefs.getFloat(VolumeGainPanel.KEY, -1)) == 42
                    && am.getStreamVolume(AudioManager.STREAM_MUSIC) == level, "cached gain/OS level after close");
        } finally {
            if (cached != null) ui(inst, cached::finish);
            AudioPlayerService.stopService(ctx);
        }
    }
}
