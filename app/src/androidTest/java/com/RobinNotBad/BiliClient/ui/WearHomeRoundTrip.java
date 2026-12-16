package com.RobinNotBad.BiliClient.ui;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import android.app.Activity;
import android.app.ActivityManager;
import android.app.Instrumentation;
import android.content.Context;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.SystemClock;
import android.util.Log;

import androidx.lifecycle.Lifecycle;
import androidx.test.core.app.ActivityScenario;
import androidx.test.platform.app.InstrumentationRegistry;
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry;
import androidx.test.runner.lifecycle.Stage;
import androidx.test.uiautomator.UiDevice;

import java.util.concurrent.atomic.AtomicReference;

/** API 28 Wear leaves ActivityScenario's covering activity at PAUSED; HOME really hides the task. */
final class WearHomeRoundTrip {
    private static final long TIMEOUT_MS = 9000L;
    private static final String TAG = "WearHomeRoundTrip";

    private WearHomeRoundTrip() {}

    interface StoppedAction<A extends Activity> {
        void run(A activity);
    }

    static <A extends Activity> void run(ActivityScenario<A> scenario, StoppedAction<A> stopped) {
        Instrumentation instrumentation = InstrumentationRegistry.getInstrumentation();
        Context context = instrumentation.getTargetContext();
        if (Build.VERSION.SDK_INT != 28
                || !context.getPackageManager().hasSystemFeature(PackageManager.FEATURE_WATCH)) {
            scenario.moveToState(Lifecycle.State.CREATED);
            try {
                if (stopped != null) scenario.onActivity(stopped::run);
            } finally {
                scenario.moveToState(Lifecycle.State.RESUMED);
            }
            return;
        }

        AtomicReference<A> original = new AtomicReference<>();
        AtomicReference<ActivityManager.AppTask> task = new AtomicReference<>();
        scenario.onActivity(activity -> {
            original.set(activity);
            int id = activity.getTaskId();
            ActivityManager manager = (ActivityManager) activity.getSystemService(Context.ACTIVITY_SERVICE);
            if (manager != null) {
                for (ActivityManager.AppTask candidate : manager.getAppTasks()) {
                    ActivityManager.RecentTaskInfo info = candidate.getTaskInfo();
                    if (info != null && info.id == id) {
                        task.set(candidate);
                        break;
                    }
                }
            }
        });
        A activity = original.get();
        assertNotNull("Scenario did not provide the original Activity", activity);
        assertNotNull("Could not find the original Activity's application task", task.get());
        UiDevice device = UiDevice.getInstance(instrumentation);
        boolean restore = false;
        Throwable primary = null;
        try {
            restore = true;
            // UiDevice's return value reflects an accessibility window event, which Wear can
            // omit even when Home actually stopped the page. The lifecycle is the assertion.
            if (!device.pressHome()) {
                Log.i(TAG, "Home accessibility event absent; verifying actual STOPPED state");
            }
            awaitStage(instrumentation, activity, Stage.STOPPED);
            onMain(instrumentation, () -> {
                assertEquals("Expected the original Activity still STOPPED during assertion",
                        Stage.STOPPED, stageOf(activity));
                if (stopped != null) stopped.run(activity);
            });
        } catch (RuntimeException | Error failure) {
            primary = failure;
            throw failure;
        } finally {
            if (restore) {
                try {
                    // Move the same Android task back; do not relaunch the launcher alias or a new Activity.
                    task.get().moveToFront();
                    awaitStage(instrumentation, activity, Stage.RESUMED);
                    scenario.onActivity(resumed -> assertTrue(
                            "Foreground return recreated the Activity instead of resuming it", resumed == activity));
                } catch (RuntimeException | Error failure) {
                    if (primary == null) throw failure;
                    primary.addSuppressed(failure);
                }
            }
        }
    }

    private static void awaitStage(Instrumentation instrumentation, Activity activity, Stage expected) {
        AtomicReference<Stage> observed = new AtomicReference<>();
        long deadline = SystemClock.elapsedRealtime() + TIMEOUT_MS;
        do {
            onMain(instrumentation, () -> observed.set(stageOf(activity)));
            if (observed.get() == expected) {
                Log.i(TAG, activity.getClass().getSimpleName() + " task=" + activity.getTaskId()
                        + " actualStage=" + expected);
                return;
            }
            if (observed.get() == Stage.DESTROYED) break;
            SystemClock.sleep(50L);
        } while (SystemClock.elapsedRealtime() < deadline);
        assertEquals("Original Activity did not reach " + expected + " via system task navigation",
                expected, observed.get());
    }

    private static Stage stageOf(Activity activity) {
        return ActivityLifecycleMonitorRegistry.getInstance().getLifecycleStageOf(activity);
    }

    private static void onMain(Instrumentation instrumentation, Runnable action) {
        AtomicReference<Throwable> failure = new AtomicReference<>();
        instrumentation.runOnMainSync(() -> {
            try {
                action.run();
            } catch (RuntimeException | Error e) {
                failure.set(e);
            }
        });
        Throwable problem = failure.get();
        if (problem instanceof Error) throw (Error) problem;
        if (problem instanceof RuntimeException) throw (RuntimeException) problem;
    }
}
