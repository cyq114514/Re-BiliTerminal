package org.rebiliterminal.fixture.externalmp4;

import android.app.Activity;
import android.content.ComponentName;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.util.Log;

public final class DriveActivity extends Activity {
    private static final String TARGET = "com.RobinNotBad.BiliClient";
    private static final String DEFAULT_APP_ID = TARGET + ".re.test";
    private static final int READ = Intent.FLAG_GRANT_READ_URI_PERMISSION;

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        String configured = getIntent().getStringExtra("target");
        String target = configured == null ? DEFAULT_APP_ID : configured;
        if (!target.matches("[A-Za-z][A-Za-z0-9_.]*")) { finish(); return; }
        String mode = getIntent().getStringExtra("case");
        if (!"granted".equals(mode) && !"denied".equals(mode) && !"revoked".equals(mode)) {
            finish();
            return;
        }
        Uri uri = Uri.parse("content://" + FixtureProvider.AUTHORITY + "/" + mode + ".mp4");
        Intent open = new Intent(Intent.ACTION_VIEW).setDataAndType(uri, "video/mp4")
                .setComponent(new ComponentName(target, TARGET + ".activity.player.ExternalLocalVideoActivity"));
        if ("granted".equals(mode)) {
            open.addFlags(READ);
        } else {
            final int recipientUid;
            try {
                recipientUid = getPackageManager().getApplicationInfo(target, 0).uid;
            } catch (android.content.pm.PackageManager.NameNotFoundException absent) {
                throw new AssertionError("Fixture target is missing");
            }
            int granted = android.content.pm.PackageManager.PERMISSION_GRANTED;
            if ("revoked".equals(mode)) {
                grantUriPermission(target, uri, READ);
                if (checkUriPermission(uri, -1, recipientUid, READ) != granted) {
                    throw new AssertionError("Fixture grant was not established");
                }
                revokeUriPermission(uri, READ); // works on Android 4.4, no retained grant.
                Log.i("ExternalMp4Fixture", "explicit test grant revoked");
            }
            if (checkUriPermission(uri, -1, recipientUid, READ) == granted) {
                throw new AssertionError("Fixture negative case unexpectedly still granted");
            }
        }
        Log.i("ExternalMp4Fixture", "dispatch " + mode);
        startActivity(open);
        Log.i("ExternalMp4Fixture", "handoff " + mode);
        finish();
    }
}
