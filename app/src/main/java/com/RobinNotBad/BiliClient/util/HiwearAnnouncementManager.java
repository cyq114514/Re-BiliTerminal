package com.RobinNotBad.BiliClient.util;

import android.app.Activity;
import android.app.Dialog;
import android.content.SharedPreferences;
import android.view.WindowManager;

import com.RobinNotBad.BiliClient.api.HiwearAnnouncementApi;
import com.RobinNotBad.BiliClient.model.HiwearAnnouncement;

import java.util.List;

/** Main-thread owner. Request identity covers both host changes and off/on transitions. */
public final class HiwearAnnouncementManager {
    private static final String AUTO = SharedPreferencesUtil.HIWEAR_ANNOUNCEMENT_AUTO_CHECK;
    private static final String READ = "hiwear_notice_read", MINOR = "hiwear_notice_minor";
    private static final String IMPORTANT = "hiwear_notice_important";
    private static final String SUCCESS = "hiwear_notice_success", FAILURE = "hiwear_notice_failure";
    private static Activity host;
    private static HiwearAnnouncementApi.Cancellation active;
    private static HiwearAnnouncement pending;
    private static Dialog dialog;
    private static long receivedAt;
    private static HiwearAnnouncementApi.Result snapshot;

    public static HiwearAnnouncementApi.Result snapshot(long post) {
        if (post <= 0 || !enabled() || snapshot == null || !cooling(System.currentTimeMillis(), receivedAt, 21600000L))
            return null;
        for (HiwearAnnouncement item : snapshot.announcements) if (item.postId == post) return snapshot;
        return null;
    }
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
        return READ.equals(key) || MINOR.equals(key) || IMPORTANT.equals(key) || AUTO.equals(key);
    }
    public static boolean hasUnreadMinorNotice() {
        return !SharedPreferencesUtil.getString(MINOR, "").isEmpty();
    }
    public static boolean hasUnreadNotice() {
        return hasUnreadMinorNotice() || !SharedPreferencesUtil.getString(IMPORTANT, "").isEmpty();
    }
    // A repost from the same verified account keeps its number. Different publishers
    // may use overlapping numbering schemes. Base64 cannot inject our delimiter.
    private static String key(HiwearAnnouncement item) {
        return key(item, HiwearAnnouncementApi.numberingAuthor(item.authorName));
    }
    private static String key(HiwearAnnouncement item, String author) {
        if (item.number.isEmpty()) return "," + item.postId + ",";
        byte[] bytes = (author + ":" + item.number).getBytes(java.nio.charset.StandardCharsets.UTF_8);
        return "," + android.util.Base64.encodeToString(bytes, android.util.Base64.NO_WRAP) + ",";
    }
    public static boolean unread(HiwearAnnouncement item) {
        String read = SharedPreferencesUtil.getString(READ, "");
        return !read.contains(key(item)) && (!q100(item) || !read.contains(key(item, "qcumber100")));
    }
    private static boolean q100(HiwearAnnouncement item) {
        return "Qcumber100".equals(HiwearAnnouncementApi.numberingAuthor(item.authorName));
    }
    public static void read(HiwearAnnouncement item) {
        String id = key(item);
        if (pending != null && key(pending).equals(id)) pending = null;
        String old = SharedPreferencesUtil.getString(READ, "");
        String minors = SharedPreferencesUtil.getString(MINOR, "");
        String important = SharedPreferencesUtil.getString(IMPORTANT, "");
        SharedPreferences.Editor editor = SharedPreferencesUtil.getSharedPreferences().edit();
        if (q100(item) && !item.number.isEmpty()) {
            String alias = key(item, "qcumber100");
            old = old.replace(alias, "");
            minors = minors.replace(alias, "");
            important = important.replace(alias, "");
            editor.putString(READ, old);
        }
        if (!old.contains(id)) {
            String next = id + old;
            // Never retain a partial post ID.
            if (next.length() > 131072) next = next.substring(0, next.lastIndexOf(",,", 131071) + 1);
            editor.putString(READ, next);
        }
        editor.putString(MINOR, minors.replace(id, ""))
                .putString(IMPORTANT, important.replace(id, "")).apply();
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
        expire();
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
        snapshot = result;
        accept(result.announcements);
        SharedPreferencesUtil.getSharedPreferences().edit().remove(FAILURE)
                .putLong(SUCCESS, System.currentTimeMillis()).apply();
        present(host);
    }

    // API orders the entire bounded tail before choosing a tier.
    static void accept(List<HiwearAnnouncement> items) {
        pending = null;
        receivedAt = System.currentTimeMillis();
        updateBadges(items, true);
    }

    /** Called on the main thread after a successful, current manual tail request only.
     * Does not activate, cancel, or throttle the automatic reader. */
    public static void manualResult(List<HiwearAnnouncement> items) {
        updateBadges(items, false);
    }

    private static void updateBadges(List<HiwearAnnouncement> items, boolean automatic) {
        StringBuilder important = new StringBuilder();
        StringBuilder minors = new StringBuilder();
        for (HiwearAnnouncement item : items) {
            if (!unread(item)) continue;
            if (item.eligible("次要公告")) minors.append(key(item));
            if (item.eligible("重要公告")) {
                important.append(key(item));
                if (automatic && pending == null) pending = item;
            }
        }
        SharedPreferencesUtil.getSharedPreferences().edit().putString(MINOR, minors.toString())
                .putString(IMPORTANT, important.toString()).apply();
    }

    private static void expire() {
        if (pending != null && (!cooling(System.currentTimeMillis(), receivedAt, 21600000L) || !unread(pending)))
            pending = null;
    }

    public static void present(Activity page) {
        expire();
        if (page != host || dialog != null || pending == null || !enabled()
                || page.isFinishing() || page.isDestroyed() || !page.hasWindowFocus()) return;
        HiwearAnnouncement item = pending;
        com.google.android.material.button.MaterialButton detail =
                new com.google.android.material.button.MaterialButton(page);
        detail.setText("详情与附件");
        detail.setTextSize(12);
        detail.setSingleLine(false);
        detail.setEllipsize(null);
        detail.setOnClickListener(v -> {
            if (dialog == null || !dialog.isShowing() || host != page || pending != item
                    || snapshot(item.postId) == null || !v.hasWindowFocus()) return;
            pending = null;
            dialog.dismiss();
            page.startActivity(new android.content.Intent(page,
                    com.RobinNotBad.BiliClient.activity.announcement.HiwearAnnouncementListActivity.class)
                    .putExtra("notice_post", item.postId));
        });
        Dialog popup = new AdaptiveDialog.Builder(page).setView(detail).fitWatchConfirmation().setTitle("重要公告")
                .setMessage(item.title + "\n论坛作者：" + item.authorName + "\n" + item.toDetailText())
                .setPositiveButton("已读", (d, which) -> {
                    if (dialog == d && host == page && enabled() && pending == item
                            && !page.isFinishing() && !page.isDestroyed()
                            && dialog.getWindow().getDecorView().hasWindowFocus()) read(item);
                }).setNegativeButton("稍后", null).setCancelable(true).create();
        dialog = popup;
        popup.setOnDismissListener(d -> {
            if (dialog == d) {
                dialog = null;
                // A user dismissal snoozes until the next scheduled check, without marking read.
                if (pending == item) pending = null;
            }
        });
        try {
            popup.show();
            // The custom details button is not an editor. Opt this popup into the
            // existing rotary body focus without changing AdaptiveDialog's input rules.
            android.view.View scroll = popup.findViewById(com.RobinNotBad.BiliClient.R.id.dialog_scroll);
            if (scroll != null && RotaryScrollHelper.isRotaryEnabled(page)) {
                scroll.setFocusableInTouchMode(true);
                scroll.requestFocus();
            }
        } catch (WindowManager.BadTokenException gone) { dialog = null; }
    }

    private static void cancel() {
        HiwearAnnouncementApi.Cancellation old = active;
        active = null;
        if (old != null) {
            old.markCancelled();
            CenterThreadPool.run(old::cancelTransport);
        }
        Dialog shown = dialog;
        dialog = null;
        if (shown != null) shown.dismiss();
    }

    private static void disable() {
        snapshot = null;
        pending = null;
        cancel();
    }

    public static void pause(Activity page) {
        if (host != page) return;
        host = null;
        cancel();
    }
}
