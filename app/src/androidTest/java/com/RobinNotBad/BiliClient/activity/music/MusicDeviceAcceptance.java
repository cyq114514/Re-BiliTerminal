package com.RobinNotBad.BiliClient.activity.music;

import android.app.Activity;
import android.app.Instrumentation;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Build;
import android.os.Bundle;
import android.os.SystemClock;
import android.view.View;

import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.activity.player.AudioPlayerActivity;
import com.RobinNotBad.BiliClient.model.VideoCard;
import com.RobinNotBad.BiliClient.service.AudioPlayerService;
import com.RobinNotBad.BiliClient.util.CrashReportUtil;
import com.RobinNotBad.BiliClient.util.ScreenProfile;
import com.RobinNotBad.BiliClient.util.SharedPreferencesUtil;
import com.RobinNotBad.BiliClient.util.VolumeGainPanel;

import java.io.File;
import java.util.Arrays;
import java.util.Locale;

/** Test APK only: offline service-backed AU page UI, gain dialog, paging and animation checks. */
public final class MusicDeviceAcceptance {
    static volatile AudioPlayerActivity opened;

    private static void check(boolean ok, String message) { if (!ok) throw new AssertionError(message); }

    public static String run(Instrumentation inst, Bundle args) throws Exception {
        int api = Build.VERSION.SDK_INT;
        String shape = args.getString("auPageFixture");
        check(api == Integer.parseInt(args.getString("expectedSdk")), "wrong API");
        final boolean round = "round".equals(shape);
        Context ctx = inst.getTargetContext();
        File media = new File(ctx.getFilesDir(), "au-qa.m4a");
        check(media.length() > 0 && media.length() < 4 * 1024 * 1024
                && media.length() == Long.parseLong(args.getString("fixtureBytes")),
                "invalid or truncated fixture, bytes=" + media.length());
        SharedPreferences prefs = ctx.getSharedPreferences("default", Context.MODE_PRIVATE);
        java.util.Map<String, ?> prior = prefs.getAll();
        opened = null;
        try {
            final boolean animations = "1".equals(args.getString("musicAnimations"));
            if (animations) check(prefs.edit()
                    .putBoolean(SharedPreferencesUtil.DISABLE_ANIMATION, false)
                    .putInt(SharedPreferencesUtil.UI_ANIM_SCALE, 300).commit(), "enable app animation fixture");
            check(prefs.getBoolean("crash_report_notice_v2", false)
                    && !CrashReportUtil.isEnabled()
                    && !prefs.getBoolean(SharedPreferencesUtil.USAGE_STATS_ENABLE, true),
                    "expected pre-launch offline fixture opt-out, not a first-run permission dialog");
            check(prefs.edit().putFloat(VolumeGainPanel.KEY, 41f)
                    .putInt("ui_rotatory_sensitivity", 100).putBoolean("ui_rotatory_enable", true)
                    .putFloat("dpi", 1.8f)
                    .putBoolean(SharedPreferencesUtil.AUDIO_FAST_LOAD_ASKED, true)
                    .putBoolean(ScreenProfile.KEY_ROUND_ENABLED, round)
                    .putString(ScreenProfile.KEY_MODE, round ? "round" : "square").commit(), "save shape");
            if (animations) {
                check(round, "animation fixture must use the round watch viewport");
                AudioGainDeviceChecks.runAnimated(inst, prefs, ctx);
                return "PASS AU-ANIMATION api=" + api + " shape=round viewport=240x240 density=288"
                        + " horizontal+vertical-lock=true transition=true fastSwipe=true staleTapRejected=true gain=41:42";
            }
            //AudioQueue 按本地路径去重：第二首必须指向另一个文件，否则会被去重丢掉，
            //点「下一首」时队列只剩一首，切歌永远不发生时设备验收会误报。
            File secondMedia = new File(ctx.getFilesDir(), "au-qa-next.m4a");
            try (java.io.FileInputStream in = new java.io.FileInputStream(media);
                 java.io.FileOutputStream out = new java.io.FileOutputStream(secondMedia)) {
                byte[] buf = new byte[8192];
                int n;
                while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            }
            VideoCard first = new VideoCard();
            first.title = "Fixture AU";
            first.localPath = media.getAbsolutePath();
            VideoCard second = new VideoCard();
            second.title = "second fixture song";
            second.localPath = secondMedia.getAbsolutePath();
            AudioPlayerService.startQueue(ctx, Arrays.asList(first, second), -1, "", "fixture");
            long clock = 0;
            long until = SystemClock.elapsedRealtime() + 20000;
            while (SystemClock.elapsedRealtime() < until && clock < 300L) {
                clock = AudioPlayerService.getPositionMs();
                if (clock < 300L) SystemClock.sleep(80);
            }
            check(clock >= 300, "real audio clock did not advance: api=" + api + " shape=" + shape + " clockMs=" + clock);
            opened = (AudioPlayerActivity) inst.startActivitySync(
                    new Intent(ctx, AudioPlayerActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            inst.runOnMainSync(() -> {
                AudioPlayerActivity a = opened;
                check(a != null && !a.isFinishing(), "audio page not reached");
                if (round) {
                    View lyrics = a.findViewById(R.id.tabLyric), more = a.findViewById(R.id.btnMore);
                    check(lyrics != null && lyrics.performClick() && a.findViewById(R.id.pageLyric).isShown(), "round lyrics");
                    check(a.findViewById(R.id.tabPlay).performClick(), "go back to play");
                    check(more.performClick() && a.findViewById(R.id.pageMore).isShown(), "round more");
                    a.onBackPressed();
                    check(a.findViewById(R.id.pagePlay).isShown() && !a.isFinishing(), "more -> play");
                } else {
                    check(a.findViewById(R.id.btnPlay) != null && a.findViewById(R.id.lyricLine) != null,
                            "square audio controls");
                }
            });
            AudioGainDeviceChecks.run(inst, round, prefs, ctx, opened);
            return String.format(Locale.ROOT,
                    "PASS AU api=%d shape=%s service=true clockMs=%d credentials=0 gain=41:42 cache=true next=true",
                    api, shape, clock);
        } finally {
            new File(ctx.getFilesDir(), "au-qa-next.m4a").delete();
            if (opened != null) {
                Activity page = opened;
                inst.runOnMainSync(() -> { if (!page.isFinishing()) page.finish(); });
            }
            inst.waitForIdleSync();
            AudioPlayerService.stopService(ctx);
            SharedPreferences.Editor e = prefs.edit();
            for (String key : new String[]{ScreenProfile.KEY_ROUND_ENABLED, ScreenProfile.KEY_MODE,
                    "player_volume_gain", "ui_rotatory_enable", "ui_rotatory_sensitivity", "dpi",
                    SharedPreferencesUtil.AUDIO_FAST_LOAD_ASKED, SharedPreferencesUtil.DISABLE_ANIMATION,
                    SharedPreferencesUtil.UI_ANIM_SCALE}) {
                Object v = prior.get(key);
                if (v instanceof Boolean) e.putBoolean(key, (Boolean) v);
                else if (v instanceof Integer) e.putInt(key, (Integer) v);
                else if (v instanceof Float) e.putFloat(key, (Float) v);
                else if (v instanceof String) e.putString(key, (String) v); else e.remove(key);
            }
            e.commit();
        }
    }
}
