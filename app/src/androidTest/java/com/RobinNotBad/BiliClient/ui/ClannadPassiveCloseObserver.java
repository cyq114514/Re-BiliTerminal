package com.RobinNotBad.BiliClient.ui;

import android.app.Activity;
import android.app.Application;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.View;
import android.view.ViewTreeObserver;

import androidx.test.platform.app.InstrumentationRegistry;
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry;
import androidx.test.runner.lifecycle.Stage;

import com.RobinNotBad.BiliClient.R;

import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * Scoped test observation, not a lifecycle controller: callbacks request only
 * coalesced main snapshots. No idle forcing, periodic polling or second Back.
 */
final class ClannadPassiveCloseObserver implements AutoCloseable,
        Application.ActivityLifecycleCallbacks, View.OnAttachStateChangeListener,
        ViewTreeObserver.OnWindowFocusChangeListener {
    private final Activity page, about;
    private final View root, family;
    private final Application application;
    private final ClannadCloseGate gate;
    private final Handler main = new Handler(Looper.getMainLooper());
    private View originalDecor;
    private ViewTreeObserver focusObserver;
    private boolean lifecycleRegistered, rootRegistered, familyRegistered, focusRegistered;
    // Captured in the same main-thread read. No additional view query on timeout.
    private volatile String lastOwner = "unobserved";
    private final Runnable sample = this::sampleOnMain;

    ClannadPassiveCloseObserver(Activity page, Activity about, View root, View family) {
        this.page = page;
        this.about = about;
        this.root = root;
        this.family = family;
        application = page.getApplication();
        gate = new ClannadCloseGate(page, about, root, family);
    }

    void register() {
        FutureTask<Void> task = new FutureTask<>(() -> {
            if (page == about || page.isDestroyed() || page.isFinishing()
                    || root == null || family == null || !page.hasWindowFocus()
                    || !root.isAttachedToWindow() || !family.isAttachedToWindow()
                    || page.findViewById(R.id.codename_root) != root
                    || page.findViewById(R.id.codename_dango_family) != family)
                throw new AssertionError("close observation requires actual focused Clannad owner");
            originalDecor = root.getRootView();
            application.registerActivityLifecycleCallbacks(this);
            lifecycleRegistered = true;
            root.addOnAttachStateChangeListener(this);
            rootRegistered = true;
            family.addOnAttachStateChangeListener(this);
            familyRegistered = true;
            focusObserver = root.getViewTreeObserver();
            focusObserver.addOnWindowFocusChangeListener(this);
            focusRegistered = true;
            return null;
        });
        InstrumentationRegistry.getInstrumentation().runOnMainSync(task);
        try {
            task.get();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new AssertionError(e);
        } catch (ExecutionException e) {
            throw new AssertionError(e.getCause());
        }
    }

    void beforeBack() { gate.beforeBack(SystemClock.elapsedRealtime()); }

    String awaitClosed(long beganAt) {
        gate.begin(beganAt);
        signal("initial-after-about-resumed");
        synchronized (gate) {
            try {
                for (;;) {
                    long now = SystemClock.elapsedRealtime();
                    if (gate.complete(now)) return null;
                    if (gate.remaining(now) <= 0) return gate.failure(now);
                    // Normal relevant events remain the primary trigger. If the
                    // state is silent, take one final exact in-budget observation.
                    postRequested(gate.requestFinalSample(now));
                    long left = gate.waitBudget(now);
                    if (left <= 0) return gate.failure(now);
                    // No periodic main polling and no deadline extension.
                    gate.wait(left);
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                gate.cancel();
                throw new AssertionError(e);
            }
        }
    }

    String diagnostics() { return gate.diagnostics() + " owner=" + lastOwner; }

    private void postRequested(boolean requested) {
        if (requested && !main.post(sample)) gate.postRejected();
    }

    private void signal(String cause) {
        synchronized (gate) {
            postRequested(gate.signal(cause, SystemClock.elapsedRealtime()));
        }
    }

    private void sampleOnMain() {
        long started = SystemClock.elapsedRealtime();
        if (!gate.startSample(started)) return;
        try {
            Activity resumed = null;
            for (Activity activity : ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED))
                resumed = activity;
            // Preserve the original views even when Activity content has been detached.
            View currentRoot = page.findViewById(R.id.codename_root);
            View currentFamily = page.findViewById(R.id.codename_dango_family);
            // BaseActivity.isDestroyed also returns true for a merely finishing page.
            // The monitor tracks the exact Activity, independent of this override.
            Stage stage = ActivityLifecycleMonitorRegistry.getInstance().getLifecycleStageOf(page);
            boolean reported = page.isDestroyed(), finishing = page.isFinishing();
            boolean attached = root.isAttachedToWindow(), focused = page.hasWindowFocus();
            boolean motion = family.hasTransientState();
            lastOwner = "stage=" + stage + " reported=" + reported + " finishing=" + finishing
                    + " rootAttached=" + attached + " focused=" + focused
                    + " rootToken=" + (root.getWindowToken() != null)
                    + " decorAttached=" + originalDecor.isAttachedToWindow()
                    + " decorToken=" + (originalDecor.getWindowToken() != null)
                    + " motion=" + motion + " aboutResumed=" + (resumed == about);
            gate.observe(page, resumed, currentRoot == null ? root : currentRoot,
                    currentFamily == null ? family : currentFamily, resumed == about,
                    reported && stage == Stage.DESTROYED, finishing, attached, focused, motion,
                    started, SystemClock.elapsedRealtime());
        } catch (RuntimeException | AssertionError e) {
            System.out.println("CLANNAD_CLOSE_SAMPLE_ERROR " + e.getClass().getSimpleName());
            gate.sampleFailed();
        }
    }

    private void lifecycle(Activity activity, String cause) {
        if (activity == page || activity == about) signal(cause);
    }

    @Override public void onActivityCreated(Activity a, Bundle b) { lifecycle(a, "created"); }
    @Override public void onActivityStarted(Activity a) { lifecycle(a, "started"); }
    // A different resumed owner also invalidates the prior snapshot.
    @Override public void onActivityResumed(Activity a) { signal(a == about ? "about-resumed" : "other-resumed"); }
    @Override public void onActivityPaused(Activity a) { lifecycle(a, "paused"); }
    @Override public void onActivityStopped(Activity a) { lifecycle(a, "stopped"); }
    @Override public void onActivitySaveInstanceState(Activity a, Bundle b) {}
    @Override public void onActivityDestroyed(Activity a) { lifecycle(a, "destroyed"); }
    @Override public void onViewAttachedToWindow(View v) { signal("attached"); }
    @Override public void onViewDetachedFromWindow(View v) { signal("detached"); }
    @Override public void onWindowFocusChanged(boolean focused) { signal("focus"); }

    @Override public void close() {
        // Cancel first: even when main is unavailable the callbacks cannot
        // accept a new observation. Let a queued cleanup run when main recovers.
        gate.cancel();
        main.removeCallbacks(sample);
        FutureTask<Void> cleanup = new FutureTask<>(() -> {
            unregisterOnMain();
            return null;
        });
        if (!main.post(cleanup)) throw new AssertionError("无法提交退出观察清理");
        try {
            cleanup.get(1000, TimeUnit.MILLISECONDS);
        } catch (TimeoutException e) {
            // Do not cancel the pending unregister task. try-with-resources
            // preserves the original device assertion as the primary failure.
            throw new AssertionError("退出观察清理超时", e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new AssertionError("退出观察清理中断", e);
        } catch (ExecutionException e) {
            throw new AssertionError("退出观察清理失败", e.getCause());
        }
    }

    private static Throwable accumulate(Throwable first, Throwable next) {
        if (first == null) return next;
        if (first != next) first.addSuppressed(next);
        return first;
    }

    private void unregisterOnMain() {
        // Independently attempt every registered listener; one failing removal
        // cannot prevent all later removals. A failure is always reported.
        Throwable failure = null;
        try {
            if (lifecycleRegistered) {
                application.unregisterActivityLifecycleCallbacks(this);
                lifecycleRegistered = false;
            }
        } catch (RuntimeException | AssertionError e) { failure = accumulate(failure, e); }
        try {
            if (rootRegistered) {
                root.removeOnAttachStateChangeListener(this);
                rootRegistered = false;
            }
        } catch (RuntimeException | AssertionError e) { failure = accumulate(failure, e); }
        try {
            if (familyRegistered) {
                family.removeOnAttachStateChangeListener(this);
                familyRegistered = false;
            }
        } catch (RuntimeException | AssertionError e) { failure = accumulate(failure, e); }
        if (focusRegistered) {
            try {
                if (focusObserver.isAlive()) focusObserver.removeOnWindowFocusChangeListener(this);
            } catch (RuntimeException | AssertionError e) { failure = accumulate(failure, e); }
            try {
                ViewTreeObserver current = root.getViewTreeObserver();
                if (current != focusObserver && current.isAlive())
                    current.removeOnWindowFocusChangeListener(this);
            } catch (RuntimeException | AssertionError e) { failure = accumulate(failure, e); }
            focusRegistered = false;
        }
        if (failure != null) throw new AssertionError("退出观察监听清理失败", failure);
    }
}
