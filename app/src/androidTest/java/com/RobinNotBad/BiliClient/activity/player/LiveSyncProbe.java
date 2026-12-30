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
import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.Socket;
import android.media.AudioManager;
import android.media.AudioTrack;
import android.media.AudioFormat;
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

    // Map the guest monotonic clock to the host that timestamps the virtual sink.
    private static void calibrate(PrintWriter out) throws Exception {
        for (int i = 0; i < 8; i++) {
            try (Socket socket = new Socket("10.0.2.2", 18726)) {
                socket.setSoTimeout(2000);
                BufferedReader in = new BufferedReader(new InputStreamReader(socket.getInputStream(), "US-ASCII"));
                long sent = SystemClock.elapsedRealtime();
                socket.getOutputStream().write("GET /clock HTTP/1.0\r\n\r\n".getBytes("US-ASCII"));
                while (!in.readLine().isEmpty()) { /* headers */ }
                long host = Long.parseLong(in.readLine());
                out.println("clock " + sent + " " + host + " " + SystemClock.elapsedRealtime());
            }
        }
    }

    public static String run(Instrumentation inst, Bundle args) throws Exception {
        String lane = args.getString("liveSync");
        if (!lane.matches("early|late|base|opensles")) throw new AssertionError("lane");
        Context ctx = inst.getTargetContext();
        if (!ctx.getSharedPreferences("default", Context.MODE_PRIVATE).edit()
                .putBoolean("player_display", true).putBoolean("privacy_mode", true)
                .putBoolean("player_autolandscape", false)
                .putBoolean("player_codec", false).putBoolean("player_audio", lane.equals("opensles")).commit()) {
            throw new AssertionError("preferences");
        }
        PlayerData data = new PlayerData(PlayerData.TYPE_LIVE);
        data.title = "Offline sync";
        data.videoUrl = "http://10.0.2.2:18726/" + (lane.equals("opensles") ? "base" : lane) + ".flv";
        data.videoUrls.add(data.videoUrl);
        Field active = field("ijkPlayer"), texture = field("textureView"), serial = field("textureFrameSerial");
        Field prepared = field("isPrepared"), buffering = field("isBuffering"), error = field("playerError");
        Field live = field("isLiveMode");
        Intent intent = PlayerApi.jumpToPlayer(data, true).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        try (PrintWriter out = new PrintWriter(ctx.openFileOutput("sync-" + lane, Context.MODE_PRIVATE), true)) {
            AudioManager audio = (AudioManager) ctx.getSystemService(Context.AUDIO_SERVICE);
            audio.setStreamVolume(AudioManager.STREAM_MUSIC,
                    audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC) * 2 / 3, 0);
            out.println("min " + AudioTrack.getMinBufferSize(48000, AudioFormat.CHANNEL_OUT_MONO,
                    AudioFormat.ENCODING_PCM_16BIT));
            calibrate(out);
            PlayerActivity page = (PlayerActivity) inst.startActivitySync(intent);
            long start = SystemClock.elapsedRealtime();
            out.println("start " + start);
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
                            if (last[0] == -1) out.println("session " + (p.getAudioSessionId() > 0 ? 1 : 0));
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
                    SystemClock.sleep(32);
                }
                calibrate(out);
                if (last[1] < 22700 || out.checkError()) throw new AssertionError("clock or output incomplete");
            } finally {
                inst.runOnMainSync(page::finish);
                inst.waitForIdleSync();
            }
        }
        return "LIVE_SYNC_CAPTURE " + lane;
    }
}
