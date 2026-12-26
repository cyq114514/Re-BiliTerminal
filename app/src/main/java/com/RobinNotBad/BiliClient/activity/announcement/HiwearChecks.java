package com.RobinNotBad.BiliClient.activity.announcement;

import android.app.Activity;
import android.content.Context;
import android.content.SharedPreferences;
import android.text.TextUtils;
import com.RobinNotBad.BiliClient.api.HiwearAnnouncementApi;
import com.RobinNotBad.BiliClient.model.HiwearAnnouncement;
import com.RobinNotBad.BiliClient.util.CenterThreadPool;
import com.RobinNotBad.BiliClient.util.SharedPreferencesUtil;
import java.util.LinkedHashSet;

/** Main-thread coordinator shared by the two home screens. No legacy automatic consent. */
public final class HiwearChecks {
    private static final String READ = "hiwear_announcement_read_keys", OLD = "hiwear_announcement_read_key";
    private static HiwearChecks running;
    private HiwearAnnouncementApi.Cancellation request;
    private NoticeDialog dialog;
    private boolean resumed;

    static SharedPreferences local(Context c) {
        return c.getSharedPreferences("hiwear_notice_local_v1", Context.MODE_PRIVATE);
    }

    static LinkedHashSet<String> read() {
        return NoticePolicy.keys(SharedPreferencesUtil.getString(READ, ""), SharedPreferencesUtil.getString(OLD, ""));
    }

    static void mark(HiwearAnnouncement item) {
        LinkedHashSet<String> keys = read();
        String key = NoticePolicy.key(item);
        if (keys.add(key)) SharedPreferencesUtil.getSharedPreferences().edit()
                .putString(READ, TextUtils.join("\n", keys)).putString(OLD, key).apply();
    }

    static void toggle(Context c) {
        SharedPreferences p = local(c);
        boolean enabled = !p.getBoolean("enabled", false);
        p.edit().putBoolean("enabled", enabled).putInt("failures", 0).apply();
        if (!enabled && running != null) running.cancel();
    }

    public void resume(Activity host) {
        resumed = true;
        focus(host, host.hasWindowFocus());
    }

    public void pause() {
        resumed = false;
        cancel();
        if (dialog != null) { dialog.dismiss(); dialog = null; }
    }

    private void cancel() {
        if (request == null) return;
        HiwearAnnouncementApi.Cancellation old = request;
        request = null;
        running = null;
        old.markCancelled();
        CenterThreadPool.run(old::cancelTransport);
    }

    public void focus(Activity host, boolean focused) {
        if (!focused) { cancel(); return; }
        if (!resumed || host.isFinishing() || host.isDestroyed() || !host.hasWindowFocus()) return;
        SharedPreferences p = local(host);
        long now = System.currentTimeMillis();
        if (!NoticePolicy.due(p.getBoolean("enabled", false), running != null, now,
                p.getLong("success", 0), p.getLong("attempt", 0))) return;
        p.edit().putLong("attempt", now).apply();
        running = this;
        HiwearAnnouncementApi.Cancellation token = request = new HiwearAnnouncementApi.Cancellation();
        CenterThreadPool.run(() -> {
            HiwearAnnouncementApi.Result result = null;
            try { result = HiwearAnnouncementApi.fetch(token); } catch (Exception ignored) {}
            HiwearAnnouncementApi.Result ready = result;
            CenterThreadPool.runOnUiThread(() -> {
                if (request != token) return;
                running = null;
                request = null;
                if (!resumed || !p.getBoolean("enabled", false) || !host.hasWindowFocus()
                        || host.isFinishing() || host.isDestroyed()) return;
                if (ready == null) {
                    int failures = p.getInt("failures", 0) + 1;
                    p.edit().putInt("failures", failures).putBoolean("enabled", failures < NoticePolicy.LIMIT)
                            .putLong("attempt", System.currentTimeMillis()).apply();
                    return;
                }
                success(host);
                if (ready.announcements.isEmpty()) return;
                HiwearAnnouncement item = ready.announcements.get(0);
                if (NoticePolicy.prompt(item) && !read().contains(NoticePolicy.key(item))) {
                    dialog = new NoticeDialog(host, item, true);
                    dialog.show();
                }
            });
        });
    }

    static void success(Activity host) {
        local(host).edit().putLong("success", System.currentTimeMillis()).putInt("failures", 0).apply();
    }
}
