package com.RobinNotBad.BiliClient.activity.player;

import android.app.Activity;
import android.content.ContentResolver;
import android.content.Intent;
import android.content.pm.ProviderInfo;
import android.net.Uri;
import android.os.Bundle;
import android.os.CancellationSignal;
import android.os.Handler;
import android.os.Looper;
import android.os.Process;
import android.view.Gravity;
import android.widget.FrameLayout;
import android.widget.ProgressBar;
import android.widget.Toast;

import com.RobinNotBad.BiliClient.R;

import java.io.File;
import java.io.IOException;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.SynchronousQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/**
 * Exported chooser target, not a player. References BiliTerminal-RE ExternalVideoActivity
 * (163ebd64a9eb94416670004efb578c72aff3ca69, GPLv3), independently implemented.
 */
public final class ExternalLocalVideoActivity extends Activity {
    // No queue: one slow provider cannot enqueue more opens or private copies.
    private static final ThreadPoolExecutor IMPORTER = new ThreadPoolExecutor(0, 1, 1,
            TimeUnit.SECONDS, new SynchronousQueue<>(), r -> {
        Thread thread = new Thread(r, "incoming-video-import");
        thread.setDaemon(true);
        return thread;
    });
    private static final long IMPORT_TIMEOUT_MS = 45_000L;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final CancellationSignal signal = new CancellationSignal();
    private volatile boolean cancelled;
    private boolean workerStarted;
    private boolean resumed;

    private final Runnable timeout = () -> {
        cancelImport();
        fail(R.string.incoming_video_unreadable);
    };

    static Uri acceptedUri(Intent intent) {
        if (intent == null || !Intent.ACTION_VIEW.equals(intent.getAction())
                || (intent.getFlags() & Intent.FLAG_GRANT_READ_URI_PERMISSION) == 0
                || !"video/mp4".equalsIgnoreCase(intent.getType())) return null;
        Uri uri = intent.getData();
        if (uri == null || !ContentResolver.SCHEME_CONTENT.equals(uri.getScheme())
                || uri.getAuthority() == null || uri.getAuthority().isEmpty()
                || uri.getAuthority().indexOf('@') >= 0 || uri.getFragment() != null) return null;
        return uri;
    }

    private boolean hasExternalGrant(Uri uri) {
        try {
            if (checkUriPermission(uri, Process.myPid(), Process.myUid(),
                    Intent.FLAG_GRANT_READ_URI_PERMISSION) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
                return false;
            }
            ProviderInfo provider = getPackageManager().resolveContentProvider(uri.getAuthority(), 0);
            // Never proxy a URI backed by this app's own provider/private files. When
            // provider identity is not visible, refuse rather than infer its identity.
            return provider != null && provider.applicationInfo != null
                    && provider.applicationInfo.uid != Process.myUid();
        } catch (RuntimeException ignored) {
            return false;
        }
    }

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        Uri uri = acceptedUri(getIntent());
        if (uri == null || !hasExternalGrant(uri)) {
            fail(R.string.incoming_video_grant_required);
            return;
        }
        FrameLayout root = new FrameLayout(this);
        FrameLayout.LayoutParams centered = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.CENTER);
        root.addView(new ProgressBar(this), centered);
        setContentView(root);

        try {
            workerStarted = true;
            IMPORTER.execute(() -> {
                try {
                    File file = IncomingVideoCache.copyFrom(getApplicationContext(), uri, signal, () -> cancelled);
                    runOnUiThread(() -> openPlayer(file));
                } catch (IOException | RuntimeException ignored) {
                    // Never log sender-supplied URIs, local paths, or provider exception text.
                    runOnUiThread(() -> {
                        workerStarted = false;
                        handler.removeCallbacks(timeout);
                        if (!cancelled && !isFinishing()) fail(R.string.incoming_video_unreadable);
                    });
                }
            });
            handler.postDelayed(timeout, IMPORT_TIMEOUT_MS);
        } catch (RejectedExecutionException ignored) {
            workerStarted = false;
            fail(R.string.incoming_video_unreadable);
        }
    }

    @Override protected void onResume() {
        super.onResume();
        resumed = true;
    }

    @Override protected void onPause() {
        resumed = false;
        super.onPause();
    }

    private void openPlayer(File file) {
        handler.removeCallbacks(timeout);
        workerStarted = false;
        if (cancelled || !resumed || isFinishing() || isDestroyed()) {
            file.delete();
            finish();
            return;
        }
        // New private intent with no data/ClipData or caller extras. Do not forward URI grants.
        try {
            startActivity(new Intent(this, PlayerActivity.class)
                    .putExtra(IncomingVideoCache.EXTRA_IMPORTED_VIDEO, true)
                    .putExtra("url", file.getAbsolutePath())
                    .putExtra("title", getString(R.string.incoming_video_title)));
        } catch (RuntimeException ignored) {
            file.delete();
            fail(R.string.incoming_video_unreadable);
            return;
        }
        finish();
    }

    private void fail(int message) {
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show();
        finish();
    }

    private void cancelImport() {
        if (cancelled) return;
        cancelled = true;
        if (workerStarted) {
            // The provider's Binder cancellation may block; keep it out of the UI thread.
            Thread cancelWorker = new Thread(signal::cancel, "incoming-video-cancel");
            cancelWorker.setDaemon(true);
            cancelWorker.start();
        }
    }

    @Override protected void onDestroy() {
        handler.removeCallbacks(timeout);
        cancelImport();
        super.onDestroy();
    }
}
