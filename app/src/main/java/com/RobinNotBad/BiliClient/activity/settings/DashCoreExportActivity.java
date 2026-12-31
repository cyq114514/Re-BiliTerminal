package com.RobinNotBad.BiliClient.activity.settings;

import android.app.Activity;
import android.content.ClipData;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.widget.Toast;

import androidx.core.content.FileProvider;

import com.RobinNotBad.BiliClient.util.DashCoreTrace;
import com.RobinNotBad.BiliClient.util.DashCoreDiagnosticsLog;

import java.io.File;

/** The only external action offered by the diagnostic journal, initiated by the tester. */
public final class DashCoreExportActivity extends Activity {
    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        DashCoreDiagnosticsLog.prepareExport(DashCoreTrace.directory(this),
                (report, failed) -> runOnUiThread(() -> shareReport(report, failed)));
    }

    private void shareReport(File report, boolean failed) {
        if (isFinishing() || isDestroyed()) return;
        if (failed) {
            Toast.makeText(this, "诊断报告导出失败，请稍后重试", Toast.LENGTH_LONG).show();
        } else if (report == null || !report.isFile()) {
            Toast.makeText(this, "还没有报告。请开启「记录 DASH 诊断」再播放视频", Toast.LENGTH_LONG).show();
        } else {
            try {
                Uri uri = FileProvider.getUriForFile(this, getPackageName() + ".FileProvider", report);
                Intent share = new Intent(Intent.ACTION_SEND).setType("text/plain")
                        .putExtra(Intent.EXTRA_STREAM, uri)
                        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                share.setClipData(ClipData.newRawUri("DASH 诊断报告", uri));
                startActivity(Intent.createChooser(share, "导出 DASH 诊断"));
            } catch (RuntimeException unavailable) {
                Toast.makeText(this, report.getAbsolutePath(), Toast.LENGTH_LONG).show();
            }
        }
        finish();
    }
}
