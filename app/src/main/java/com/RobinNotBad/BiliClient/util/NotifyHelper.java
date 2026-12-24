package com.RobinNotBad.BiliClient.util;

import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;

import androidx.core.app.NotificationCompat;
import androidx.core.app.NotificationManagerCompat;

import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.activity.message.MessageActivity;

/**
 * Opt-in system notifications, using the existing unread checks only. A request receipt
 * belongs to its login session, opt-in epoch and category; late/older responses are ignored.
 * Baselines are process-local: the first successful observation after starting, enabling
 * or changing accounts is never treated as a new message. No unread history is persisted.
 */
public final class NotifyHelper {
    public static final String CHANNEL_ID = "refix_msg";
    private static final String CHANNEL_NAME = "消息提醒";
    public enum Kind {
        MESSAGE(0x52464D58, "B 站有新消息", " 条未读互动消息，点此查看"),
        PRIVATE(0x52464D50, "B 站有新私信", " 条未读私信，点此查看");
        final int notifyId;
        final String title, bodySuffix;
        Kind(int notifyId, String title, String suffix) {
            this.notifyId = notifyId;
            this.title = title;
            this.bodySuffix = suffix;
        }
    }

    private static final class Baseline {
        int count = -1, privateCore = -1;
        boolean complete = true;
        final int[] privateOptional = {-1, -1, -1, -1, -1, -1};
        long epoch, issued, observed, alertSequence;
        void reset() {
            epoch++;
            count = privateCore = -1;
            complete = true;
            java.util.Arrays.fill(privateOptional, -1);
            issued = observed = alertSequence = 0;
        }
    }

    /** Opaque receipt issued before the request, not reconstructed from the current account. */
    public static final class Observation {
        private final Kind kind;
        private final long account, generation, epoch, sequence;
        private final boolean automatic;
        private Observation(Kind kind, long account, long generation, long epoch, long sequence, boolean automatic) {
            this.kind = kind;
            this.account = account;
            this.generation = generation;
            this.epoch = epoch;
            this.sequence = sequence;
            this.automatic = automatic;
        }
        public long account() { return account; }
        public long generation() { return generation; }
    }

    private static final Baseline MESSAGE = new Baseline(), PRIVATE = new Baseline();
    private static Context app;
    private static Handler effects;
    private static SharedPreferences observedPrefs;
    private static long owner, generation = -1;
    private static boolean enabled, privateQuiet, automaticEnabled;
    private static final SharedPreferences.OnSharedPreferenceChangeListener PREFS = (prefs, key) -> {
        if (key == null || SharedPreferencesUtil.mid.equals(key)
                || SharedPreferencesUtil.REFIX_NOTIFY_ENABLE.equals(key)
                || SharedPreferencesUtil.MENU_PRIVATE_DND.equals(key)
                || SharedPreferencesUtil.MESSAGE_UPDATE_CHECK_ENABLE.equals(key)) {
            synchronized (NetWorkUtil.class) {
                refreshLocked();
                // A queued preference callback may arrive after off/on or switch-away/back.
                // Invalidate even if the final value equals the earlier snapshot.
                if (key == null || SharedPreferencesUtil.REFIX_NOTIFY_ENABLE.equals(key)
                        || SharedPreferencesUtil.MESSAGE_UPDATE_CHECK_ENABLE.equals(key)) {
                    reset(Kind.MESSAGE);
                    reset(Kind.PRIVATE);
                } else if (SharedPreferencesUtil.MENU_PRIVATE_DND.equals(key)) {
                    reset(Kind.PRIVATE);
                }
            }
        }
    };
    private NotifyHelper() {}

    /** Main application only. No channel creation, network, thread or permission prompt here. */
    public static void install(Context context) {
        if (context == null) return;
        synchronized (NetWorkUtil.class) {
            SharedPreferences prefs = SharedPreferencesUtil.getSharedPreferences();
            app = context.getApplicationContext();
            if (effects == null) effects = new Handler(Looper.getMainLooper());
            if (prefs != observedPrefs) {
                if (observedPrefs != null) observedPrefs.unregisterOnSharedPreferenceChangeListener(PREFS);
                observedPrefs = prefs;
                if (prefs != null) prefs.registerOnSharedPreferenceChangeListener(PREFS);
                reset(Kind.MESSAGE);
                reset(Kind.PRIVATE);
                owner = 0;
                generation = -1;
            }
            refreshLocked();
        }
    }

    private static Baseline baseline(Kind kind) {
        return kind == Kind.MESSAGE ? MESSAGE : PRIVATE;
    }

    /** Enqueue while holding the session monitor; run system IPC on the main Looper outside it. */
    private static void cancel(Kind kind) {
        Context target = app;
        if (target == null || effects == null) return;
        effects.post(() -> {
            try {
                NotificationManagerCompat.from(target).cancel(kind.notifyId);
            } catch (RuntimeException ignored) {
                // Notifications must not interrupt reading messages.
            }
        });
    }

    private static void queuePost(Observation receipt, int unread, boolean complete) {
        Context target = app;
        if (target == null || effects == null) return;
        effects.post(() -> {
            final boolean displayTotal;
            synchronized (NetWorkUtil.class) {
                refreshLocked();
                Baseline state = baseline(receipt.kind);
                // Same-account Cookie renewal updates the generation but does not erase
                // a previously accepted alert. A real session change resets its epoch.
                if (!eligible(receipt.kind, receipt.account, generation, receipt.automatic)
                        || state.epoch != receipt.epoch
                        || state.alertSequence != receipt.sequence) return;
                displayTotal = complete && state.complete && state.count == unread;
                state.alertSequence = 0;
            }
            try {
                postNotification(target, receipt.kind, unread, displayTotal);
            } catch (RuntimeException ignored) {
                // The OS may reject a notification even after a permission check.
            }
            // A concurrent switch/disable queues its cancel behind this effect; no
            // old-system-post can run after that cancellation.
        });
    }

    private static void reset(Kind kind) {
        baseline(kind).reset();
        cancel(kind);
    }

    /**
     * Called from AccountManager after the new session is visible, while it still
     * holds NetWorkUtil.class. Same-owner Cookie renewal rejects old HTTP receipts
     * by generation, but preserves the observed counts and already-visible alerts.
     */
    static void onSessionChanged(boolean renewal) {
        synchronized (NetWorkUtil.class) {
            if (observedPrefs == null || observedPrefs != SharedPreferencesUtil.getSharedPreferences()) return;
            long next = SharedPreferencesUtil.getLong(SharedPreferencesUtil.mid, 0);
            if (renewal && owner == next && next > 0) {
                generation = NetWorkUtil.getAccountGeneration();
                refreshLocked();
            } else {
                reset(Kind.MESSAGE);
                reset(Kind.PRIVATE);
                owner = next;
                generation = NetWorkUtil.getAccountGeneration();
                refreshLocked();
            }
        }
    }

    /** Account/opt-in state and effect enqueue are ordered under the session monitor. */
    private static void refreshLocked() {
        if (observedPrefs == null) return;
        long current = SharedPreferencesUtil.getLong(SharedPreferencesUtil.mid, 0);
        long gen = NetWorkUtil.getAccountGeneration();
        boolean on = SharedPreferencesUtil.getBoolean(SharedPreferencesUtil.REFIX_NOTIFY_ENABLE, false);
        boolean quiet = SharedPreferencesUtil.getBoolean(SharedPreferencesUtil.MENU_PRIVATE_DND, false);
        boolean auto = SharedPreferencesUtil.getBoolean(SharedPreferencesUtil.MESSAGE_UPDATE_CHECK_ENABLE, true);
        // A new session (including re-login to the same account) invalidates old in-flight data.
        if (owner != current || generation != gen || enabled != on || automaticEnabled != auto) {
            reset(Kind.MESSAGE);
            reset(Kind.PRIVATE);
        } else if (privateQuiet != quiet) {
            reset(Kind.PRIVATE);
        }
        owner = current;
        generation = gen;
        enabled = on;
        privateQuiet = quiet;
        automaticEnabled = auto;
    }

    public static Observation begin(Kind kind, long account, long generation, boolean automatic) {
        synchronized (NetWorkUtil.class) {
            refreshLocked();
            if (kind == null || !eligible(kind, account, generation, automatic)) return null;
            Baseline state = baseline(kind);
            return new Observation(kind, account, generation, state.epoch, ++state.issued, automatic);
        }
    }

    private static boolean eligible(Kind kind, long account, long gen, boolean automatic) {
        return app != null && enabled && account > 0 && account == owner && gen == generation
                && (!automatic || automaticEnabled) && (kind != Kind.PRIVATE || !privateQuiet)
                && NetWorkUtil.isCurrentReadAccount(account, gen);
    }

    public static boolean isCurrent(Observation receipt) {
        if (receipt == null) return false;
        synchronized (NetWorkUtil.class) {
            refreshLocked();
            Baseline state = baseline(receipt.kind);
            return eligible(receipt.kind, receipt.account, receipt.generation, receipt.automatic)
                    && receipt.epoch == state.epoch && receipt.sequence > state.observed;
        }
    }

    /** Every valid interaction observation (including first and falling counts) advances its baseline. */
    public static void onUnreadObserved(Observation receipt, int unread) {
        if (receipt == null || unread < 0) return;
        // Private callers without optional counters are treated as core-only.
        if (receipt.kind == Kind.PRIVATE) {
            onPrivateUnreadObserved(receipt, unread, new int[]{-1, -1, -1, -1, -1, -1});
            return;
        }
        synchronized (NetWorkUtil.class) {
            if (!isCurrent(receipt)) return;
            Baseline state = baseline(receipt.kind);
            state.observed = receipt.sequence;
            int previous = state.count;
            state.count = unread;
            applyChange(receipt, state, previous, unread, true);
        }
    }

    /** Private inbox: missing optional bucket is unknown, not zero. A first appearance
     * seeds just that bucket; a later omission keeps its last known count until it
     * explicitly reappears. Other known buckets retain their genuine growth semantics. */
    public static void onPrivateUnreadObserved(Observation receipt, int core, int[] optional) {
        if (receipt == null || receipt.kind != Kind.PRIVATE || core < 0
                || optional == null || optional.length != 6) return;
        synchronized (NetWorkUtil.class) {
            if (!isCurrent(receipt)) return;
            Baseline state = PRIVATE;
            long previous = state.privateCore < 0 ? core : state.privateCore;
            long next = core;
            boolean complete = true;
            for (int i = 0; i < optional.length; i++) {
                int before = state.privateOptional[i], value = optional[i];
                if (value < -1) return;
                if (value == -1) {
                    if (before >= 0) {
                        previous += before;
                        next += before;
                        complete = false;
                    }
                } else {
                    // A previously unseen bucket cannot be treated as new unread.
                    previous += before < 0 ? value : before;
                    next += value;
                }
            }
            if (previous > Integer.MAX_VALUE || next > Integer.MAX_VALUE) return;
            int old = state.privateCore < 0 ? -1 : (int) previous;
            state.privateCore = core;
            for (int i = 0; i < optional.length; i++)
                if (optional[i] >= 0) state.privateOptional[i] = optional[i];
            state.observed = receipt.sequence;
            state.count = (int) next;
            state.complete = complete;
            applyChange(receipt, state, old, state.count, complete);
        }
    }

    private static void applyChange(Observation receipt, Baseline state, int previous, int unread, boolean complete) {
        if (previous >= 0 && unread < previous) {
            state.alertSequence = 0;
            cancel(receipt.kind);
        }
        if (previous >= 0 && unread > previous) {
            state.alertSequence = receipt.sequence;
            queuePost(receipt, unread, complete);
        }
    }

    /** Called only by the user-facing switch, never on boot, account change or import. */
    public static void setEnabledFromUi(Context context, boolean on) {
        synchronized (NetWorkUtil.class) {
            SharedPreferencesUtil.putBoolean(SharedPreferencesUtil.REFIX_NOTIFY_ENABLE, on);
            refreshLocked();
        }
        if (on) onUserEnabled(context);
    }

    private static void onUserEnabled(Context context) {
        if (!SharedPreferencesUtil.getBoolean(SharedPreferencesUtil.REFIX_NOTIFY_ENABLE, false)) return;
        install(context);
        boolean firstAppChannel = Build.VERSION.SDK_INT >= 33 && !hasAnyChannel(context);
        ensureChannel(context);
        // For target <=32 the system owns the first notification-permission prompt.
        // If another channel existed and permission was denied, give a useful settings
        // fallback immediately rather than silently requiring a second toggle.
        if (firstAppChannel && hasAnyChannel(context)) return;
        NotificationManagerCompat compat = NotificationManagerCompat.from(context);
        boolean allowed = compat.areNotificationsEnabled();
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationManager manager = (NotificationManager) context.getSystemService(Context.NOTIFICATION_SERVICE);
            NotificationChannel channel = manager == null ? null : manager.getNotificationChannel(CHANNEL_ID);
            if (channel == null || channel.getImportance() == NotificationManager.IMPORTANCE_NONE) allowed = false;
        }
        if (!allowed) {
            new AdaptiveDialog.Builder(context)
                    .setTitle("系统通知权限")
                    .setMessage("系统通知已关闭。可在系统设置允许本应用的消息提醒。")
                    .setPositiveButton("系统设置", (dialog, which) -> openSystemSettings(context))
                    .setNegativeButton("稍后", null).show();
        }
    }

    private static boolean hasAnyChannel(Context context) {
        if (Build.VERSION.SDK_INT < 26) return false;
        try {
            NotificationManager manager = (NotificationManager) context.getSystemService(Context.NOTIFICATION_SERVICE);
            return manager != null && !manager.getNotificationChannels().isEmpty();
        } catch (RuntimeException ignored) { return false; }
    }

    private static void openSystemSettings(Context context) {
        Intent fallback = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                Uri.parse("package:" + context.getPackageName()));
        try {
            if (Build.VERSION.SDK_INT >= 26) {
                context.startActivity(new Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                        .putExtra(Settings.EXTRA_APP_PACKAGE, context.getPackageName()));
            } else {
                context.startActivity(fallback);
            }
        } catch (RuntimeException ignored) {
            try { context.startActivity(fallback); }
            catch (RuntimeException unavailable) { MsgUtil.showMsg("请在系统设置中允许本应用通知"); }
        }
    }

    private static void postNotification(Context context, Kind kind, int unread, boolean complete) {
        NotificationManagerCompat manager = NotificationManagerCompat.from(context);
        if (!manager.areNotificationsEnabled()) return;
        ensureChannel(context);
        Intent intent = new Intent(context, MessageActivity.class)
                .setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        int flags = PendingIntent.FLAG_UPDATE_CURRENT;
        if (Build.VERSION.SDK_INT >= 23) flags |= PendingIntent.FLAG_IMMUTABLE;
        PendingIntent contentIntent = PendingIntent.getActivity(context, kind.notifyId, intent, flags);
        NotificationCompat.Builder builder = new NotificationCompat.Builder(context, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_stat_notify)
                .setContentTitle(kind.title)
                .setContentText(complete ? unread + kind.bodySuffix
                        : kind == Kind.PRIVATE ? "有新私信，点此查看" : "有新互动消息，点此查看")
                .setNumber(complete ? unread : 0)
                .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
                .setAutoCancel(true)
                .setContentIntent(contentIntent)
                .setPriority(NotificationCompat.PRIORITY_DEFAULT)
                .setWhen(System.currentTimeMillis())
                .setShowWhen(true);
        manager.notify(kind.notifyId, builder.build());
    }

    /** No calls to platform API 26 on older OS. */
    private static void ensureChannel(Context context) {
        if (context == null || Build.VERSION.SDK_INT < 26) return;
        try {
            NotificationManager manager =
                    (NotificationManager) context.getSystemService(Context.NOTIFICATION_SERVICE);
            if (manager == null || manager.getNotificationChannel(CHANNEL_ID) != null) return;
            NotificationChannel channel = new NotificationChannel(
                    CHANNEL_ID, CHANNEL_NAME, NotificationManager.IMPORTANCE_DEFAULT);
            channel.setLockscreenVisibility(NotificationCompat.VISIBILITY_PRIVATE);
            manager.createNotificationChannel(channel);
        } catch (RuntimeException ignored) {
        }
    }
}
