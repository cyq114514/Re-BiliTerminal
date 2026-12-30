package com.RobinNotBad.BiliClient.activity.player;

import android.app.Instrumentation;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.os.Bundle;
import android.os.SystemClock;
import android.view.TextureView;

import com.RobinNotBad.BiliClient.api.PlayerApi;
import com.RobinNotBad.BiliClient.model.PlayerData;

import java.io.PrintWriter;
import java.lang.reflect.Field;
import java.util.concurrent.atomic.AtomicReference;

import tv.danmaku.ijk.media.player.IjkMediaPlayer;

/** Disposable offline guest only. Texture pixels versus playback position, not speaker time. */
public final class LiveSyncProbe {
    private static Field field(String name) throws Exception {
        Field f = PlayerActivity.class.getDeclaredField(name);
        f.setAccessible(true);
        return f;
    }

    public static String run(Instrumentation inst, Bundle args) throws Exception {
        String lane = args.getString("liveSync");
        if (!lane.matches("early|late|base|hardware")) throw new AssertionError("lane");
        Context ctx = inst.getTargetContext();
        if (!ctx.getSharedPreferences("default", Context.MODE_PRIVATE).edit()
                .putBoolean("player_display", true).putBoolean("privacy_mode", true)
                .putBoolean("player_autolandscape", false)
                .putBoolean("player_codec", lane.equals("hardware")).commit()) {
            throw new AssertionError("preferences");
        }
        PlayerData data = new PlayerData(PlayerData.TYPE_LIVE);
        data.title = "Offline sync";
        data.videoUrl = "http://10.0.2.2:18726/" + (lane.equals("hardware") ? "base" : lane) + ".flv";
        data.videoUrls.add(data.videoUrl);
        Field active = field("ijkPlayer"), texture = field("textureView"), serial = field("textureFrameSerial");
        Field prepared = field("isPrepared"), buffering = field("isBuffering"), error = field("playerError");
        Field live = field("isLiveMode");
        Intent intent = PlayerApi.jumpToPlayer(data, true).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        try (PrintWriter out = new PrintWriter(ctx.openFileOutput("sync-" + lane, Context.MODE_PRIVATE), true)) {
            PlayerActivity page = (PlayerActivity) inst.startActivitySync(intent);
            long start = SystemClock.elapsedRealtime();
            AtomicReference<Throwable> failure = new AtomicReference<>();
            long[] last = {-1, -1};
            try {
                while (SystemClock.elapsedRealtime() - start < 43000 && last[1] < 22700) {
                    inst.runOnMainSync(() -> {
                        try {
                            if (!live.getBoolean(page) || error.getBoolean(page) || page.isFinishing())
                                throw new AssertionError("live playback unavailable");
                            IjkMediaPlayer p = (IjkMediaPlayer) active.get(page);
                            TextureView view = (TextureView) texture.get(page);
                            if (p == null || !prepared.getBoolean(page) || view == null || !view.isAvailable()) return;
                            long before = SystemClock.elapsedRealtime();
                            long position = p.getCurrentPosition();
                            long count = serial.getLong(page);
                            if (count == last[0] && position == last[1]) return;
                            int frame = -1, flash = -1;
                            if (count != last[0]) {
                                Bitmap bitmap = view.getBitmap(100, 60);
                                if (bitmap == null) throw new AssertionError("texture readback");
                                frame = 0;
                                for (int bit = 0; bit < 10; bit++) {
                                    if (Color.red(bitmap.getPixel(5 + bit * 10, 15)) > 128) frame |= 1 << bit;
                                }
                                flash = Color.red(bitmap.getPixel(50, 45)) > 128 ? 1 : 0;
                                bitmap.recycle();
                            }
                            last[0] = count;
                            last[1] = position;
                            out.println((before - start) + " " + position + " " + count + " " + frame + " "
                                    + flash + " " + p.getAudioCachedDuration() + " " + p.getVideoCachedDuration()
                                    + " " + p.getVideoDecoder() + " " + (buffering.getBoolean(page) ? 1 : 0)
                                    + " " + (SystemClock.elapsedRealtime() - before));
                        } catch (Throwable t) {
                            failure.set(t);
                        }
                    });
                    if (failure.get() != null) throw new AssertionError(failure.get());
                    SystemClock.sleep(65);
                }
                if (last[1] < 22700 || out.checkError()) throw new AssertionError("clock or output incomplete");
            } finally {
                inst.runOnMainSync(page::finish);
                inst.waitForIdleSync();
            }
        }
        return "LIVE_SYNC_CAPTURE " + lane;
    }
}
