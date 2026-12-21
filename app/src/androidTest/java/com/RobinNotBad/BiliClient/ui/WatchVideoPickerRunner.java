package com.RobinNotBad.BiliClient.ui;

import android.app.Activity;
import android.app.Instrumentation;
import android.content.Context;
import android.content.Intent;
import android.graphics.Rect;
import android.media.MediaScannerConnection;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.os.SystemClock;
import android.view.View;
import androidx.recyclerview.widget.RecyclerView;
import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.activity.image.BuiltinImagePickerActivity;
import com.RobinNotBad.BiliClient.activity.player.PlayerActivity;
import com.RobinNotBad.BiliClient.activity.video.local.LocalListActivity;
import java.io.File;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import tv.danmaku.ijk.media.player.IjkMediaPlayer;

/** Offline AVD: only the three external launches are simulated; the cache UI, MediaStore,
 * activity results and IJK playback of the user-selected fixture are real. */
public final class WatchVideoPickerRunner extends Instrumentation {
    private static final String FIXTURE = "RePicker-fixture.mp4";
    public static final class PickerlessCache extends LocalListActivity {
        final ArrayList<String> attempted = new ArrayList<>();
        boolean externalCancel;
        final ArrayList<String> results = new ArrayList<>();
        @Override public void onActivityResult(int request, int code, Intent data) {
            results.add((code == RESULT_OK ? "OK" : "CANCEL") + ":" + (data != null && data.getData() != null));
            super.onActivityResult(request, code, data);
        }
        @Override public void startActivityForResult(Intent intent, int request, Bundle options) {
            String action = intent.getAction();
            if (Intent.ACTION_GET_CONTENT.equals(action) || Intent.ACTION_OPEN_DOCUMENT.equals(action)
                    || Intent.ACTION_PICK.equals(action)) {
                attempted.add(action);
                if (externalCancel) {
                    new android.os.Handler(getMainLooper()).post(() -> onActivityResult(request, RESULT_CANCELED, null));
                    return;
                }
                if (Intent.ACTION_OPEN_DOCUMENT.equals(action)) throw new SecurityException("fixture: denied picker");
                // Use a real, package-scoped implicit launch with no handler so Android
                // throws *below* BaseActivity. Its global catch must not swallow this failure.
                super.startActivityForResult(new Intent(intent).setPackage(getPackageName()), request, options);
                return;
            }
            super.startActivityForResult(intent, request, options);
        }
    }
    @Override public Activity newActivity(ClassLoader cl, String name, Intent intent)
            throws InstantiationException, IllegalAccessException, ClassNotFoundException {
        if ("com.RobinNotBad.BiliClient.activity.video.local.LocalListActivity".equals(name)) {
            // The runner itself is loaded before installInstrumentation patches Dalvik's loader.
            return Class.forName(getClass().getName() + "$PickerlessCache", true,
                    getClass().getClassLoader()).asSubclass(Activity.class).newInstance();
        }
        return super.newActivity(cl, name, intent);
    }
    @Override public void onCreate(Bundle args) {
        super.onCreate(args);
        if (Build.VERSION.SDK_INT < 21) androidx.multidex.MultiDex.installInstrumentation(getContext(), getTargetContext());
        start();
    }
    @Override public void onStart() {
        Bundle result = new Bundle();
        try {
            new Scenario(this).runScenario();
            result.putString("stream", "PASS cache picker: cancel, resolver order, MediaStore, IJK clock SDK " + Build.VERSION.SDK_INT);
            finish(Activity.RESULT_OK, result);
        } catch (Throwable t) {
            result.putString("stream", "FAIL " + android.util.Log.getStackTraceString(t));
            finish(Activity.RESULT_CANCELED, result);
        }
    }
    // Keep app/AndroidX bytecode references out of the early-verified instrumentation class.
    private static final class Scenario {
        final Instrumentation runner;
        Scenario(Instrumentation runner) { this.runner = runner; }

        private static void require(boolean ok, String msg) { if (!ok) throw new AssertionError(msg); }
        private void ui(Runnable work) {
            AtomicReference<Throwable> error = new AtomicReference<>();
            runner.runOnMainSync(() -> { try { work.run(); } catch (Throwable t) { error.set(t); } });
            if (error.get() != null) throw new AssertionError("UI assertion", error.get());
        }
        private void runScenario() throws Exception {
            Context target = runner.getTargetContext();
            File fixture = new File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MOVIES), FIXTURE);
            require(fixture.isFile(), "Missing synthetic video");
            AtomicReference<Uri> row = new AtomicReference<>();
            CountDownLatch indexed = new CountDownLatch(1);
            MediaScannerConnection.scanFile(target, new String[]{fixture.getAbsolutePath()}, new String[]{"video/mp4"},
                    (path, uri) -> { row.set(uri); indexed.countDown(); });
            require(indexed.await(20,TimeUnit.SECONDS) && row.get() != null, "Missing MediaStore fixture");
            long id = android.content.ContentUris.parseId(row.get());
            require(target.getSharedPreferences("default", Context.MODE_PRIVATE).edit()
                    .putString("player","terminalPlayer").commit(), "Test player preference");
            Instrumentation.ActivityMonitor pickerMonitor = runner.addMonitor(BuiltinImagePickerActivity.class.getName(), null, false);
            Instrumentation.ActivityMonitor playerMonitor = runner.addMonitor(PlayerActivity.class.getName(), null, false);
            PickerlessCache cache = (PickerlessCache)runner.startActivitySync(
                    new Intent(target, LocalListActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            runner.waitForIdleSync();
            // Canceling an available picker must NOT open another one or start playback.
            ui(() -> { cache.externalCancel = true; tap(cache.findViewById(R.id.local_video_btn)); });
            runner.waitForIdleSync();
            require(cache.attempted.equals(Arrays.asList(Intent.ACTION_GET_CONTENT)) && pickerMonitor.getHits()==0
                    && playerMonitor.getHits()==0, "Cancellation opened another activity");
            ui(() -> { cache.externalCancel = false; cache.attempted.clear(); tap(cache.findViewById(R.id.local_video_btn)); });
            Activity picker = runner.waitForMonitorWithTimeout(pickerMonitor, 12000);
            require(picker != null && cache.attempted.equals(Arrays.asList(Intent.ACTION_GET_CONTENT,
                    Intent.ACTION_OPEN_DOCUMENT, Intent.ACTION_PICK)), "Did not fall back after three unavailable handlers");
            boolean[] selected = {false};
            long deadline = SystemClock.elapsedRealtime() + 18000;
            while (!selected[0] && SystemClock.elapsedRealtime() < deadline) {
                ui(() -> {
                    RecyclerView list = picker.findViewById(R.id.recyclerView);
                    RecyclerView.ViewHolder item = list.findViewHolderForItemId(id);
                    if (item == null) return;
                    require(FIXTURE.contentEquals(item.itemView.getContentDescription()), "Wrong row name or media type");
                    tap(item.itemView);
                    selected[0] = true;
                });
                if (!selected[0]) SystemClock.sleep(100);
            }
            require(selected[0], "Fixture was not visible in the picker");
            Activity player = runner.waitForMonitorWithTimeout(playerMonitor, 15000);
            require(player != null, "Selection did not reach the local player; result sequence=" + cache.results);
            require(FIXTURE.equals(player.getIntent().getStringExtra("title")), "Local player received another video");
            Field ijk = PlayerActivity.class.getDeclaredField("ijkPlayer");
            ijk.setAccessible(true);
            boolean[] playing = {false};
            deadline = SystemClock.elapsedRealtime() + 18000;
            while (!playing[0] && SystemClock.elapsedRealtime() < deadline) {
                ui(() -> {
                    try {
                        IjkMediaPlayer mp = (IjkMediaPlayer) ijk.get(player);
                        playing[0] = mp != null && mp.isPlaying() && mp.getCurrentPosition() > 250
                                && mp.getVideoWidth() > 0;
                    } catch (IllegalAccessException e) { throw new AssertionError(e); }
                });
                SystemClock.sleep(100);
            }
            require(playing[0], "IJK did not advance through the selected fixture");
            ui(() -> { player.finish(); cache.finish(); });
        }
        private static void tap(View view) {
            Rect visible = new Rect();
            require(view != null && view.isShown() && view.getGlobalVisibleRect(visible) && !visible.isEmpty()
                    && view.isEnabled() && view.performClick(), "Control not visible/clickable");
        }
    }
}
