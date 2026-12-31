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
import com.RobinNotBad.BiliClient.util.AudioCacheWriteBoundary;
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
            String dataDir = getApplicationInfo().dataDir;
            AudioCacheWriteBoundary boundary = new AudioCacheWriteBoundary(
                    dataDir == null ? null : new File(dataDir));
            if (type == 0) {
                String captured = intent.getStringExtra("path");
                rootPath = captured == null ? null : boundary.prepareDirectory(new File(captured));
                if (rootPath == null) {
                    downloadPathRefused();
                    return;
                }
                downFile = new File(rootPath, FileUtil.getFileNameFromLink(link));
                download(link, downFile, "下载文件中", true, boundary);
            } else {
                String title = intent.getStringExtra("title");
                String parent = type == 2 ? intent.getStringExtra("parent_title") : title;
                long aid = intent.getLongExtra("aid", 0);
                long cid = intent.getLongExtra("cid", 0);
                File configured = FileUtil.configuredVideoPath(getApplicationContext());
                File checkedRoot = boundary.directory(configured);
                if (checkedRoot == null) {
                    downloadPathRefused();
                    return;
                }
                // Preserve the existing .nomedia behavior, but never touch a reserved path.
                FileUtil.prepareVideoDownloadPath(checkedRoot, boundary);
                File requestedDownPath = DownloadDestination.media(checkedRoot, parent,
                        type == 2 ? title : null, aid, cid, 0, false, aid > 0 && cid > 0 ? "" : link);
                File requestedRootPath = type == 2 ? requestedDownPath.getParentFile() : requestedDownPath;
                if (boundary.directory(requestedRootPath) == null) {
                    downloadPathRefused();
                    return;
                }
                downPath = boundary.prepareDirectory(requestedDownPath);
                rootPath = boundary.directory(requestedRootPath);
                if (downPath == null || rootPath == null || !rootPath.isDirectory()) {
                    downloadPathRefused();
                    return;
                }

                DownloadDestination.mark(requestedRootPath, boundary);
                if (!requestedRootPath.equals(requestedDownPath)) DownloadDestination.mark(requestedDownPath, boundary);
                String danmaku = intent.getStringExtra("danmaku");
                String cover = intent.getStringExtra("cover");
                File dmFile = new File(downPath, "danmaku.xml");
                File coverFile = new File(rootPath, "cover.png");
                File videoFile = new File(downPath, "video.mp4");
                downdanmu(danmaku, dmFile, boundary);
                if (!coverFile.exists()) download(cover, coverFile, "下载封面", false, boundary);
                download(link, videoFile, "下载视频", true, boundary);
            }
        });

    }

    private void download(String url, File file, String desc, boolean exitOnFinish,
                          AudioCacheWriteBoundary boundary) {
        if (canceled) return;
        AudioCacheWriteBoundary.BoundFile bound = boundary.bind(file);
        if (bound == null) {
            if (exitOnFinish) downloadPathRefused();
            return;
        }
        dldText = desc;
        CompletedDownload.Result result;
        try (Response response = NetWorkUtil.get(url,
                no_bili_headers ? AppInfoApi.customHeaders : NetWorkUtil.webHeaders)) {
            result = CompletedDownload.saveOutsideAudioCache(response, bound, true, () -> !canceled,
                    (done, total) -> dldPercent = total > 0 ? 1f * done / total : 0);
        } catch (IOException | RuntimeException e) {
            result = CompletedDownload.Result.FILE_ERROR;
        }
        if (!exitOnFinish || canceled) return;
        if (result == CompletedDownload.Result.PATH_REFUSED) {
            downloadPathRefused();
            return;
        }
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
        downloadFailed("下载失败");
    }

    private void downloadPathRefused() {
        downloadFailed("下载路径与音频缓存冲突或无法确认，请修改下载路径");
    }

    private void downloadFailed(String message) {
        runOnUiThread(() -> {
            if (canceled || isFinishing() || isDestroyed()) return;
            MsgUtil.showMsg(message);
            finish();
        });
    }

    private void downdanmu(String danmaku, File danmakuFile, AudioCacheWriteBoundary boundary) {
        if (danmaku == null || danmaku.isEmpty() || canceled) return;
        AudioCacheWriteBoundary.BoundFile bound = boundary.bind(danmakuFile);
        if (bound == null) return;
        // 可选弹幕失败不能关闭下载页面或丢弃已经下载的主媒体。
        try (Response response = NetWorkUtil.get(danmaku,
                no_bili_headers ? AppInfoApi.customHeaders : NetWorkUtil.webHeaders)) {
            if (!response.isSuccessful() || response.body() == null) return;
            LegacyDanmakuXml.writeOutsideAudioCache(response.body().byteStream(),
                    response.body().contentLength(), bound, () -> !canceled);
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
