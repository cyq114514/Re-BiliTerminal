package com.RobinNotBad.BiliClient.activity.settings;

import android.app.Activity;
import android.content.ClipData;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.ViewGroup;
import android.widget.TextView;

import androidx.core.content.FileProvider;

import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.activity.base.BaseActivity;
import com.RobinNotBad.BiliClient.ui.theme.ThemeApplier;
import com.RobinNotBad.BiliClient.util.Logu;
import com.RobinNotBad.BiliClient.util.MsgUtil;

import java.io.File;
import java.io.FileOutputStream;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * 诊断日志导出页：展示并分享 {@link Logu#ringSnapshot()}（有界内存环，已统一脱敏）。
 *
 * <p>属于既有诊断体系（Logu/logcat/app-log.txt）的导出入口，不另建日志系统；
 * 只在用户主动点击时生成临时文件并调起系统分享，不会自动上传。
 */
public class LogExportActivity extends BaseActivity {
    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        setContentView(R.layout.activity_simple_text);
        setPageName(getString(R.string.pagename_log_export));
        String snapshot = Logu.ringSnapshot();
        ((TextView) findViewById(R.id.textView)).setText(
                getString(R.string.log_export_preview) + "\n\n"
                        + (snapshot.isEmpty() ? getString(R.string.log_export_empty) : snapshot));
        ViewGroup column = findViewById(R.id.linearLayout);
        TextView share = (TextView) LayoutInflater.from(this)
                .inflate(R.layout.button_dialog_text, column, false);
        ViewGroup.LayoutParams params = share.getLayoutParams();
        params.width = ViewGroup.LayoutParams.MATCH_PARENT;
        share.setLayoutParams(params);
        share.setText(R.string.log_export_share);
        share.setOnClickListener(v -> export(snapshot));
        column.addView(share);
        ThemeApplier.apply(share);
    }

    private void export(String snapshot) {
        if (snapshot == null || snapshot.isEmpty()) {
            MsgUtil.showMsg(getString(R.string.log_export_empty));
            return;
        }
        try {
            File dir = new File(getCacheDir(), "terminal");
            if (!dir.exists() && !dir.mkdirs()) throw new IllegalStateException("cache dir unavailable");
            String name = "rebili-log-" + new SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(new Date()) + ".txt";
            File file = new File(dir, name);
            FileOutputStream out = new FileOutputStream(file);
            try {
                out.write(snapshot.getBytes("UTF-8"));
                out.flush();
            } finally {
                out.close();
            }
            Uri uri = FileProvider.getUriForFile(this, getPackageName() + ".FileProvider", file);
            Intent send = new Intent(Intent.ACTION_SEND).setType("text/plain")
                    .putExtra(Intent.EXTRA_STREAM, uri)
                    .putExtra(Intent.EXTRA_SUBJECT, getString(R.string.log_export_subject))
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            send.setClipData(ClipData.newRawUri("rebili-log", uri));
            startActivity(Intent.createChooser(send, getString(R.string.log_export_chooser)));
        } catch (Throwable t) {
            //文件 URI 不可用时退回纯文本分享（仍来自同一份已脱敏快照）
            try {
                Intent send = new Intent(Intent.ACTION_SEND).setType("text/plain")
                        .putExtra(Intent.EXTRA_TEXT, snapshot)
                        .putExtra(Intent.EXTRA_SUBJECT, getString(R.string.log_export_subject));
                startActivity(Intent.createChooser(send, getString(R.string.log_export_chooser)));
            } catch (Throwable ignored) {
                MsgUtil.showMsg(getString(R.string.log_export_failed));
            }
        }
    }
}