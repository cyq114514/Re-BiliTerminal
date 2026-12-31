package org.rebili.fixture.dashreceiver;

import android.app.Activity;
import android.content.ClipData;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Process;
import android.util.Log;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Locale;

/**
 * Disposable synthetic-fixture chooser target, never shipped in the app.
 * Different UID, no network permission, no write attempt, no raw report output.
 */
public final class DashExportReceiver extends Activity {
    private static final String TAG = "DASH-EXPORT-RECEIPT";
    private static final String APP = "com.RobinNotBad.BiliClient.re.test";
    private static final int MAX = 256 * 1024;

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        final Intent intent = getIntent();
        try {
            new Thread(() -> {
                String stage = "fixture-hardware";
                try {
                    need("goldfish".equals(Build.HARDWARE) || "ranchu".equals(Build.HARDWARE));
                    stage = "fixture-uid";
                    need(getPackageManager().getApplicationInfo(APP, 0).uid != Process.myUid());
                    stage = "intent-action-type";
                    need(intent != null && Intent.ACTION_SEND.equals(intent.getAction())
                            && "text/plain".equals(intent.getType()));
                    stage = "intent-stream";
                    Uri uri = intent.getParcelableExtra(Intent.EXTRA_STREAM);
                    need(uri != null);
                    stage = "intent-scheme-authority";
                    need("content".equals(uri.getScheme()) && (APP + ".FileProvider").equals(uri.getAuthority()));
                    stage = "intent-snapshot-path";
                    need(uri.getPath() != null && uri.getPath().matches("/files/dash-export/snapshot-[0-9a-f-]{36}/dash-core[.]txt")
                            && uri.getQuery() == null && uri.getFragment() == null);
                    stage = "intent-clip";
                    ClipData clip = intent.getClipData();
                    need(clip != null && clip.getItemCount() == 1 && uri.equals(clip.getItemAt(0).getUri()));
                    int flags = intent.getFlags();
                    stage = "intent-read-flag";
                    need((flags & Intent.FLAG_GRANT_READ_URI_PERMISSION) != 0);
                    stage = "intent-forbidden-flags";
                    need((flags & (Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                                     | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION
                                     | Intent.FLAG_GRANT_PREFIX_URI_PERMISSION)) == 0);
                    stage = "intent-read-permission";
                    need(checkUriPermission(uri, Process.myPid(), Process.myUid(),
                            Intent.FLAG_GRANT_READ_URI_PERMISSION) == PackageManager.PERMISSION_GRANTED);
                    stage = "intent-write-permission";
                    need(checkUriPermission(uri, Process.myPid(), Process.myUid(),
                            Intent.FLAG_GRANT_WRITE_URI_PERMISSION) == PackageManager.PERMISSION_DENIED);
                    stage = "read-open";
                    byte[] data;
                    try (InputStream in = getContentResolver().openInputStream(uri);
                         ByteArrayOutputStream out = new ByteArrayOutputStream()) {
                        need(in != null);
                        stage = "read-bounds";
                        byte[] buffer = new byte[4096];
                        for (int n; (n = in.read(buffer)) != -1;) {
                            need(n > 0 && out.size() + n <= MAX);
                            out.write(buffer, 0, n);
                        }
                        data = out.toByteArray();
                    }
                    stage = "read-utf8";
                    String report = StandardCharsets.UTF_8.newDecoder()
                            .onMalformedInput(CodingErrorAction.REPORT)
                            .onUnmappableCharacter(CodingErrorAction.REPORT)
                            .decode(ByteBuffer.wrap(data)).toString();
                    stage = "read-header";
                    need(report.startsWith("Re DASH playback report v1\n"));
                    stage = "read-hash";
                    StringBuilder digest = new StringBuilder(64);
                    for (byte b : MessageDigest.getInstance("SHA-256").digest(data))
                        digest.append(String.format(Locale.US, "%02x", b & 255));
                    Log.i(TAG, "PASS bytes=" + data.length + " sha256=" + digest
                            + " readonly=true distinctUid=true");
                } catch (Throwable ignored) {
                    // No exception message, report bytes, URI, or window title in logs.
                    Log.e(TAG, "FAIL stage=" + stage);
                } finally {
                    runOnUiThread(this::finish);
                }
            }, "fixture-dash-uri-read").start();
        } catch (RuntimeException ignored) {
            Log.e(TAG, "FAIL stage=worker");
            finish();
        }
    }
    private static void need(boolean condition) {
        if (!condition) throw new AssertionError("fixture constraint");
    }
}
