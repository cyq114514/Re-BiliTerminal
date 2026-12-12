package com.RobinNotBad.BiliClient.activity;

import android.annotation.SuppressLint;
import android.content.Intent;
import android.media.MediaScannerConnection;
import android.os.Bundle;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.activity.base.BaseActivity;
import com.RobinNotBad.BiliClient.api.AppInfoApi;
import com.RobinNotBad.BiliClient.util.LegacyDanmakuXml;
import com.RobinNotBad.BiliClient.util.Logu;
import com.RobinNotBad.BiliClient.util.CenterThreadPool;
import com.RobinNotBad.BiliClient.util.FileUtil;
import com.RobinNotBad.BiliClient.util.CompletedDownload;
import com.RobinNotBad.BiliClient.util.DownloadDestination;
import com.RobinNotBad.BiliClient.util.MsgUtil;
import com.RobinNotBad.BiliClient.util.NetWorkUtil;

import java.io.File;
import java.io.IOException;
import java.util.Timer;
import java.util.TimerTask;

import okhttp3.Response;

public class DownloadActivity extends BaseActivity {

    View progressView;
    TextView progressText;

    File rootPath, downPath, downFile;
    String link;
    int scrHeight;

    //下载线程写、100ms 的 UI 计时器读，volatile 保证可见性
    volatile String dldText = "";
    volatile float dldPercent = 0;

    int type;

    //用户按返回后置位：读循环逐块检查它，做到"点了取消就真的停"
    volatile boolean canceled = false;

    boolean no_bili_headers = false;

    final Timer timer = new Timer();
    final TimerTask showText = new TimerTask() {
        @SuppressLint("SetTextI18n")
        @Override
        public void run() {
            int viewHeight = (int) (dldPercent * scrHeight);
            runOnUiThread(() -> {
                progressText.setText(dldText + "\n" + (dldPercent * 100) + "%");
                ViewGroup.LayoutParams params = progressView.getLayoutParams();
                params.height = viewHeight;
                progressView.setLayoutParams(params);
            });
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_download);

        Intent intent = getIntent();

        type = intent.getIntExtra("type", 0);  //0=单个文件，1=视频，2=分页视频
        link = intent.getStringExtra("link");
        no_bili_headers = intent.getBooleanExtra("terminal", false);

        progressText = findViewById(R.id.progressText);
        progressView = findViewById(R.id.progressView);

        scrHeight = window_height;

        if (!FileUtil.checkStoragePermission()) FileUtil.requestStoragePermission(this);

        timer.schedule(showText, 100, 100);
        CenterThreadPool.run(() -> {
            if (type == 0) {
                rootPath = new File(intent.getStringExtra("path"));
                if (!rootPath.exists()) rootPath.mkdirs();
                downFile = new File(rootPath, FileUtil.getFileNameFromLink(link));
                download(link, downFile, "下载文件中", true);
            } else {
                String title = intent.getStringExtra("title");
                String parent = type == 2 ? intent.getStringExtra("parent_title") : title;
                long aid = intent.getLongExtra("aid", 0);
                long cid = intent.getLongExtra("cid", 0);
                downPath = DownloadDestination.media(FileUtil.getVideoDownloadPath(), parent,
                        type == 2 ? title : null, aid, cid, 0, false, aid > 0 && cid > 0 ? "" : link);
                rootPath = type == 2 ? downPath.getParentFile() : downPath;
                if (!downPath.isDirectory() && !downPath.mkdirs()) {
                    downloadFailed();
                    return;
                }

                DownloadDestination.mark(rootPath);
                if (!rootPath.equals(downPath)) DownloadDestination.mark(downPath);
                String danmaku = intent.getStringExtra("danmaku");
                String cover = intent.getStringExtra("cover");
                File dmFile = new File(downPath, "danmaku.xml");
                File coverFile = new File(rootPath, "cover.png");
                File videoFile = new File(downPath, "video.mp4");
                downdanmu(danmaku, dmFile);
                if (!coverFile.exists()) download(cover, coverFile, "下载封面", false);
                download(link, videoFile, "下载视频", true);
            }
        });

    }

    private void download(String url, File file, String desc, boolean exitOnFinish) {
        if (canceled) return;
        dldText = desc;
        CompletedDownload.Result result;
        try (Response response = NetWorkUtil.get(url,
                no_bili_headers ? AppInfoApi.customHeaders : NetWorkUtil.webHeaders)) {
            result = CompletedDownload.save(response, file, true, () -> !canceled,
                    (done, total) -> dldPercent = total > 0 ? 1f * done / total : 0);
        } catch (IOException | RuntimeException e) {
            result = CompletedDownload.Result.FILE_ERROR;
        }
        if (!exitOnFinish || canceled) return;
        if (result != CompletedDownload.Result.OK) {
            downloadFailed();
            return;
        }
        runOnUiThread(() -> {
            if (canceled || isFinishing() || isDestroyed()) return;
            MediaScannerConnection.scanFile(getApplicationContext(),
                    new String[]{file.getAbsolutePath()}, null, null);
            MsgUtil.showMsg("下载完成");
            finish();
        });
    }

    private void downloadFailed() {
        runOnUiThread(() -> {
            if (canceled || isFinishing() || isDestroyed()) return;
            MsgUtil.showMsg("下载失败");
            finish();
        });
    }

    private void downdanmu(String danmaku, File danmakuFile) {
        if (danmaku == null || danmaku.isEmpty() || canceled) return;
        // 可选弹幕失败不能关闭下载页面或丢弃已经下载的主媒体。
        try (Response response = NetWorkUtil.get(danmaku,
                no_bili_headers ? AppInfoApi.customHeaders : NetWorkUtil.webHeaders)) {
            if (!response.isSuccessful() || response.body() == null) return;
            LegacyDanmakuXml.write(response.body().byteStream(), response.body().contentLength(),
                    danmakuFile, () -> !canceled);
        } catch (IOException | RuntimeException e) {
            Logu.w("下载弹幕", "跳过不可用的弹幕：" + e.getClass().getSimpleName());
        }
    }

    @Override
    protected void onDestroy() {
        canceled = true;
        timer.cancel();
        // The transfer owns only its staging file, never the cache folder or old destination.
        super.onDestroy();
    }

    @Override
    public void onBackPressed() {
        finish();
    }
}
