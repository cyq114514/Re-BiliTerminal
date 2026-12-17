package com.RobinNotBad.BiliClient.classic;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.os.SystemClock;
import android.widget.TextView;
import com.RobinNotBad.BiliClient.activity.user.info.UserInfoActivity;
import com.RobinNotBad.BiliClient.classic.diag.ClassicDiag;
import com.RobinNotBad.BiliClient.model.PlayerData;
import com.RobinNotBad.BiliClient.model.SettingSection;
import com.RobinNotBad.BiliClient.util.CenterThreadPool;
import com.RobinNotBad.BiliClient.util.NetWorkUtil;
import com.RobinNotBad.BiliClient.util.PlayerSentinel;
import com.RobinNotBad.BiliClient.util.SharedPreferencesUtil;
import com.RobinNotBad.BiliClient.util.SSLSocketFactoryCompat;
import java.util.List;
import javax.net.ssl.SSLSocketFactory;
import tv.biliclassic.ClassicPlayback;
import tv.biliclassic.ClassicSession;

/** Host-only controls. No Classic URL selection, parser or decoder logic belongs here. */
public final class ClassicBridge implements ClassicSession.Host {
    private final Context context;
    private volatile SSLSocketFactory legacyTls;

    private ClassicBridge(Context app) { context = app.getApplicationContext(); }

    public static void install(Context context) {
        ClassicDiag.install(context);
        tv.biliclassic.util.SharedPreferencesUtil.init(context);
        ClassicSession.install(new ClassicBridge(context));
    }
    @Override public String cookie() {
        return SharedPreferencesUtil.getString(SharedPreferencesUtil.cookies, "");
    }
    @Override public long mid() {
        return SharedPreferencesUtil.getLong(SharedPreferencesUtil.mid, 0);
    }
    @Override public long generation() { return NetWorkUtil.getAccountGeneration(); }
    @Override public boolean dash() { return SharedPreferencesUtil.getBoolean("classic_dash", false); }
    @Override public void profile(Activity activity, long mid) {
        activity.startActivity(new Intent(activity, UserInfoActivity.class).putExtra("mid", mid));
    }
    @Override public SSLSocketFactory tls() {
        if (Build.VERSION.SDK_INT > 22) return null;
        // null selects the platform's certificate trust anchors, never a trust-all manager.
        if (legacyTls == null) legacyTls = new SSLSocketFactoryCompat(null);
        return legacyTls;
    }
    @Override public String begin(String kind) { return ClassicDiag.begin(context, kind); }
    @Override public void event(String session, String name, Object... fields) {
        ClassicDiag.event(session, name, fields);
    }
    @Override public void error(String session, String phase, Throwable failure) {
        ClassicDiag.error(session, phase, failure);
    }
    @Override public void end(String session, String reason) { ClassicDiag.end(session, reason); }

    private static void intSetting(String host, String classic) {
        if (SharedPreferencesUtil.getSharedPreferences().contains(host)) {
            tv.biliclassic.util.SharedPreferencesUtil.putInt(classic, SharedPreferencesUtil.getInt(host, 0));
        }
    }

    public static void launch(Activity screen, TextView label, PlayerData identity) {
        long start = SystemClock.elapsedRealtime();
        final String session = ClassicSession.begin(identity.isBangumi() ? "pgc" : "ugc");
        ClassicSession.bind(null);
        label.setText("哔哩经典 · 正在获取播放信息");
        label.setOnClickListener(null);
        CenterThreadPool.run(() -> {
            ClassicSession.bind(session);
            try {
                intSetting("classic_decoder", "decoder_type");
                intSetting("classic_codec", "dash_video_codec");
                intSetting("classic_renderer", "renderer_type");
                intSetting("classic_mp4_qn", "video_quality");
                intSetting("classic_dash_qn", "video_quality_dash");
                Intent launch = ClassicPlayback.prepare(screen, identity.aid, identity.bvid, identity.cid,
                        identity.epid, identity.isBangumi(),
                        SharedPreferencesUtil.getBoolean("classic_dedicated_pgc", false),
                        identity.forceProgressMs, identity.title);
                launch.putExtra(ClassicPlayback.CLICK, start);
                screen.runOnUiThread(() -> {
                    if (screen.isDestroyed() || screen.isFinishing()) {
                        ClassicSession.end(session, "cancelled");
                        return;
                    }
                    if (!ClassicSession.cacheScope().equals(launch.getStringExtra(ClassicPlayback.SCOPE))) {
                        retry(screen, label, identity, session);
                        return;
                    }
                    try {
                        screen.startActivity(launch);
                        PlayerSentinel.finish();
                        screen.finish();
                    } catch (RuntimeException problem) {
                        ClassicDiag.error(session, "activity", problem);
                        retry(screen, label, identity, session);
                    }
                });
            } catch (Exception | LinkageError problem) {
                ClassicSession.error("playurl", problem);
                screen.runOnUiThread(() -> retry(screen, label, identity, session));
            } finally {
                ClassicSession.bind(null);
            }
        });
    }
    private static void retry(Activity activity, TextView label, PlayerData data, String id) {
        ClassicSession.end(id, "error");
        PlayerSentinel.finish();
        if (activity.isDestroyed() || activity.isFinishing()) return;
        label.setText("哔哩经典 · 获取失败\n点击重试，返回退出");
        label.setOnClickListener(v -> launch(activity, label, data));
    }

    private static SettingSection choice(String name, String key, int initial, int[] values, String... labels) {
        SettingSection item = new SettingSection("choose_dialog", name, key, "", Integer.toString(initial), labels);
        item.choiceValues = values;
        return item;
    }
    public static void settings(List<SettingSection> sections) {
        sections.add(new SettingSection("title", "哔哩经典 · 在线视频与番剧", "", "", ""));
        sections.add(new SettingSection("switch", "启用 DASH（哔哩经典）", "classic_dash",
                "默认使用 MP4。开启后重新进入视频，分别请求音频和画面。高画质可能卡顿、黑屏或更耗电。", "false"));
        sections.add(choice("MP4 画质", "classic_mp4_qn", 16, new int[]{16, 32, 64, 80},
                "360P", "480P", "720P", "1080P"));
        sections.add(choice("DASH 画质", "classic_dash_qn", 32,
                new int[]{16, 32, 64, 80, 112, 116, 120, 127},
                "360P", "480P", "720P", "1080P", "1080P 高码率", "1080P 60 帧", "4K", "8K"));
        sections.add(choice("DASH 编码偏好", "classic_codec", 0, new int[]{0, 1}, "AVC", "HEVC"));
        sections.add(choice("解码方式", "classic_decoder", 1, new int[]{1, 2, 0}, "IJK 硬解", "IJK 软解", "系统播放器"));
        sections.add(choice("画面输出", "classic_renderer", 1, new int[]{1, 0}, "TextureView", "SurfaceView"));
        sections.add(new SettingSection("switch", "番剧独立接口", "classic_dedicated_pgc",
                "默认按哔哩经典剧集点击入口走稿件接口。开启可对照其独立番剧接口，后者固定请求 fnval=4048。", "false"));
    }
}
