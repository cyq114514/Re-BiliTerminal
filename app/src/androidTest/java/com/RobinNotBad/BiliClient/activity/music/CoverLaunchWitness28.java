package com.RobinNotBad.BiliClient.activity.music;

import android.app.Activity;
import android.app.Application;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.os.Looper;

import com.RobinNotBad.BiliClient.activity.player.AudioPlayerActivity;

import java.util.concurrent.atomic.AtomicLong;

/** API 28 test process only. No UI post, idle handler, wait or diagnostic pass condition. */
final class CoverLaunchWitness28 implements Application.ActivityLifecycleCallbacks {
    private static final String KEY = "com.RobinNotBad.BiliClient.test.COVER_LAUNCH_WITNESS_28";
    private static final AtomicLong next = new AtomicLong();
    private final long token = next.incrementAndGet();
    private final Application app;
    private final Intent outgoing;
    // Callbacks run on the main thread; the existing observer reads a snapshot only.
    // A callback label marks entry into the framework lifecycle notification (often
    // during super.onCreate/onResume on API 28), not completion of the app method.
    private java.lang.ref.WeakReference<Activity> first;
    private volatile String life = "NONE";

    private CoverLaunchWitness28(Application app, Intent outgoing) {
        this.app = app;
        this.outgoing = outgoing;
    }

    static CoverLaunchWitness28 attach(Context ctx, Intent outgoing) {
        if (android.os.Build.VERSION.SDK_INT != 28 || outgoing.hasExtra(KEY)) return null;
        CoverLaunchWitness28 w = new CoverLaunchWitness28((Application) ctx.getApplicationContext(), outgoing);
        try {
            w.app.registerActivityLifecycleCallbacks(w);
            // The framework clones the Intent. Extras do not participate in filterEquals.
            outgoing.putExtra(KEY, w.token);
            return w;
        } catch (RuntimeException | LinkageError | OutOfMemoryError unavailable) {
            w.close();
            return null;
        }
    }

    void close() {
        try { app.unregisterActivityLifecycleCallbacks(this); }
        catch (RuntimeException | LinkageError | OutOfMemoryError ignored) { }
        try { outgoing.removeExtra(KEY); }
        catch (RuntimeException | LinkageError | OutOfMemoryError ignored) { }
    }

    // Keep newer queue methods in a separately loaded API-specific class.
    // isIdle only observes whether a due message is awaiting delivery. A message
    // already dispatched can still be running; YES proves neither an idle main
    // thread nor that Instrumentation's own Idler executed. Together with life
    // and stack labels these are sequential diagnostic observations, not a gate.
    private static final class Queue28 {
        static boolean idle() { return Looper.getMainLooper().getQueue().isIdle(); }
    }

    static String snapshot(CoverLaunchWitness28 w) {
        String idle = "UNAVAILABLE";
        try { if (android.os.Build.VERSION.SDK_INT == 28) idle = Queue28.idle() ? "YES" : "NO"; }
        catch (RuntimeException | LinkageError | OutOfMemoryError ignored) { }
        return " life=" + (w == null ? "UNAVAILABLE" : w.life) + " idle=" + idle;
    }

    private void note(Activity a, String stage) {
        if (a == null || a.getClass() != AudioPlayerActivity.class
                || "MULTIPLE".equals(life) || "UNAVAILABLE".equals(life)) return;
        try {
            Intent delivered = a.getIntent();
            if (delivered == null || !outgoing.filterEquals(delivered)
                    || delivered.getLongExtra(KEY, 0L) != token) return;
            if (first == null) {
                // Never promote a late/partial registration to a positive owner.
                if (!"CREATED".equals(stage)) { life = "UNAVAILABLE"; return; }
                first = new java.lang.ref.WeakReference<>(a);
            }
            life = first.get() == a ? stage : "MULTIPLE";
        } catch (RuntimeException | LinkageError | OutOfMemoryError ignored) {
            life = "UNAVAILABLE";
        }
    }

    @Override public void onActivityCreated(Activity a, Bundle b) { note(a, "CREATED"); }
    @Override public void onActivityStarted(Activity a) { note(a, "STARTED"); }
    @Override public void onActivityResumed(Activity a) { note(a, "RESUMED"); }
    @Override public void onActivityPaused(Activity a) { note(a, "PAUSED"); }
    @Override public void onActivityStopped(Activity a) { note(a, "STOPPED"); }
    @Override public void onActivityDestroyed(Activity a) { note(a, "DESTROYED"); }
    @Override public void onActivitySaveInstanceState(Activity a, Bundle b) { }
}
