package com.RobinNotBad.BiliClient.activity.settings;

import android.app.Activity;
import android.content.ClipData;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.widget.Toast;

import androidx.core.content.FileProvider;

import com.RobinNotBad.BiliClient.BuildConfig;
import com.RobinNotBad.BiliClient.util.DashRedirectTrace;
import com.RobinNotBad.BiliClient.util.PlaybackDiagnosticsLog;

import java.io.File;

/** The only external action offered by the diagnostic journal, initiated by the tester. */
public final class DashRedirectExportActivity extends Activity {
    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        if (!BuildConfig.DASH_REDIRECT_LAB) {
            finish();
            return;
        }
        File report = new File(DashRedirectTrace.directory(this), PlaybackDiagnosticsLog.FILE_NAME);
        if (!report.isFile()) {
            Toast.makeText(this, "还没有报告，请先播放一次 DASH 视频", Toast.LENGTH_LONG).show();
        } else {
            try {
                Uri uri = FileProvider.getUriForFile(this, getPackageName() + ".FileProvider", report);
                Intent share = new Intent(Intent.ACTION_SEND).setType("text/plain")
                        .putExtra(Intent.EXTRA_STREAM, uri)
                        .setClipData(ClipData.newRawUri("DASH 诊断报告", uri))
                        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                startActivity(Intent.createChooser(share, "导出 DASH 诊断"));
            } catch (RuntimeException unavailable) {
                Toast.makeText(this, report.getAbsolutePath(), Toast.LENGTH_LONG).show();
            }
        }
        finish();
    }
}
