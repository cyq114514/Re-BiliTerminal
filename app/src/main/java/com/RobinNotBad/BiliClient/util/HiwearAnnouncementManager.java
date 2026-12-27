package com.RobinNotBad.BiliClient.util;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.SharedPreferences;
import android.view.WindowManager;

import com.RobinNotBad.BiliClient.api.HiwearAnnouncementApi;
import com.RobinNotBad.BiliClient.model.HiwearAnnouncement;

import java.util.List;

/** Main-thread owner. Request identity covers both host changes and off/on transitions. */
public final class HiwearAnnouncementManager {
    private static final String AUTO = SharedPreferencesUtil.HIWEAR_ANNOUNCEMENT_AUTO_CHECK;
    private static final String READ = "hiwear_notice_read", MINOR = "hiwear_notice_minor";
    private static final String SUCCESS = "hiwear_notice_success", FAILURE = "hiwear_notice_failure";
    private static Activity host;
    private static HiwearAnnouncementApi.Cancellation active;
    private static HiwearAnnouncement pending;
    private static AlertDialog dialog;
    private static SharedPreferences observed;
    private static java.util.concurrent.Executor io = CenterThreadPool::run;
    private static java.util.concurrent.Executor main = CenterThreadPool::runOnUiThread;
    // Keep observing OFF while Settings covers the paused host, without retaining an Activity.
    private static final SharedPreferences.OnSharedPreferenceChangeListener listener = (p, k) -> {
        if (AUTO.equals(k) || k == null) {
            if (!enabled()) disable();
            else if (host != null) autoCheck(host);
        }
    };

    private HiwearAnnouncementManager() {}

    static boolean enabled() { return SharedPreferencesUtil.getBoolean(AUTO, true); }
    public static boolean affectsBadge(String key) {
        return READ.equals(key) || MINOR.equals(key) || AUTO.equals(key);
    }
    public static boolean hasUnreadMinorNotice() {
        return enabled() && !SharedPreferencesUtil.getString(MINOR, "").isEmpty();
    }
    private static String key(HiwearAnnouncement item) { return "," + item.postId + ","; }
    public static boolean unread(HiwearAnnouncement item) {
        return !SharedPreferencesUtil.getString(READ, "").contains(key(item));
    }
    public static void read(HiwearAnnouncement item) {
        String id = key(item);
        if (pending != null && pending.postId == item.postId) pending = null;
        String old = SharedPreferencesUtil.getString(READ, "");
        String minors = SharedPreferencesUtil.getString(MINOR, "");
        SharedPreferences.Editor editor = SharedPreferencesUtil.getSharedPreferences().edit();
        if (!old.contains(id)) {
            String next = id + old;
            // Never retain a partial post ID.
            if (next.length() > 8192) next = next.substring(0, next.lastIndexOf(",,", 8191) + 1);
            editor.putString(READ, next);
        }
        editor.putString(MINOR, minors.replace(id, "")).apply();
    }

    static boolean cooling(long now, long then, long interval) {
        return then > 0 && now >= then && now - then < interval;
    }

    public static void autoCheck(Activity page) {
        if (host != page) {
            if (host != null) pause(host);
            host = page;
            SharedPreferences prefs = SharedPreferencesUtil.getSharedPreferences();
            if (prefs != observed) {
                if (observed != null) observed.unregisterOnSharedPreferenceChangeListener(listener);
                observed = prefs;
                if (prefs != null) prefs.registerOnSharedPreferenceChangeListener(listener);
            }
        }
        if (!enabled()) { disable(); return; }
        if (active != null || dialog != null || page.isFinishing() || page.isDestroyed()) return;
        if (pending != null) { present(page); return; }
        long now = System.currentTimeMillis();
        if (cooling(now, SharedPreferencesUtil.getLong(SUCCESS, 0), 21600000L)
                || cooling(now, SharedPreferencesUtil.getLong(FAILURE, 0), 1800000L)) return;
        HiwearAnnouncementApi.Cancellation request = new HiwearAnnouncementApi.Cancellation();
        active = request;
        io.execute(() -> load(request));
    }

    private static void load(HiwearAnnouncementApi.Cancellation request) {
        try {
            HiwearAnnouncementApi.Result result = HiwearAnnouncementApi.fetch(request);
            main.execute(() -> complete(request, result, false));
        } catch (Exception e) {
            boolean busy = e instanceof HiwearAnnouncementApi.Busy;
            main.execute(() -> complete(request, null, busy));
        }
    }

    private static void complete(HiwearAnnouncementApi.Cancellation request,
                                 HiwearAnnouncementApi.Result result, boolean busy) {
        if (request != active) return;
        active = null;
        if (busy || host == null || host.isFinishing() || host.isDestroyed() || !enabled()) return;
        if (result == null) {
            SharedPreferencesUtil.putLong(FAILURE, System.currentTimeMillis());
            return;
        }
        accept(result.announcements);
        SharedPreferencesUtil.getSharedPreferences().edit().remove(FAILURE)
                .putLong(SUCCESS, System.currentTimeMillis()).apply();
        present(host);
    }

    // API orders the entire bounded tail before choosing a tier.
    static void accept(List<HiwearAnnouncement> items) {
        pending = null;
        StringBuilder minors = new StringBuilder();
        for (HiwearAnnouncement item : items) {
            if (!unread(item)) continue;
            if (item.eligible("次要公告")) minors.append(key(item));
            if (pending == null && item.eligible("重要公告")) pending = item;
        }
        SharedPreferencesUtil.putString(MINOR, minors.toString());
    }

    public static void present(Activity page) {
        if (page != host || dialog != null || pending == null || !enabled()
                || page.isFinishing() || page.isDestroyed() || !page.hasWindowFocus()) return;
        HiwearAnnouncement item = pending;
        AlertDialog popup = new AlertDialog.Builder(page).setTitle("重要公告")
                .setMessage(item.title + "\n论坛作者：" + item.authorName + "\n" + item.toDetailText())
                .setPositiveButton("已读", (d, which) -> {
                    if (dialog == d && host == page && enabled() && pending == item
                            && !page.isFinishing() && !page.isDestroyed()
                            && dialog.getWindow().getDecorView().hasWindowFocus()) read(item);
                }).setCancelable(false).create();
        dialog = popup;
        popup.setOnDismissListener(d -> { if (dialog == d) dialog = null; });
        try { popup.show(); }
        catch (WindowManager.BadTokenException gone) { dialog = null; }
    }

    private static void cancel() {
        HiwearAnnouncementApi.Cancellation old = active;
        active = null;
        if (old != null) {
            old.markCancelled();
            CenterThreadPool.run(old::cancelTransport);
        }
        AlertDialog shown = dialog;
        dialog = null;
        if (shown != null) shown.dismiss();
    }

    private static void disable() {
        pending = null;
        cancel();
    }

    public static void pause(Activity page) {
        if (host != page) return;
        host = null;
        cancel();
    }
}
