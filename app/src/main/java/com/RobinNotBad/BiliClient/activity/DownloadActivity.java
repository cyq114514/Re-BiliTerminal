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
import com.RobinNotBad.BiliClient.util.MsgUtil;
import com.RobinNotBad.BiliClient.util.NetWorkUtil;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.Objects;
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

    boolean finish = false;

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
                String title = FileUtil.stringToFile(intent.getStringExtra("title"));

                rootPath = FileUtil.getVideoDownloadPath();

                if (type == 1) {
                    downPath = new File(rootPath, title);
                    rootPath = downPath;
                }
                if (type == 2) {
                    rootPath = new File(rootPath, FileUtil.stringToFile(intent.getStringExtra("parent_title")));
                    downPath = new File(rootPath, title);
                }

                if (!downPath.exists()) downPath.mkdirs();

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

    @SuppressLint("SetTextI18n")
    private void download(String url, File file, String desc, boolean exitOnFinish) {
        dldText = desc;
        InputStream inputStream = null;
        FileOutputStream fileOutputStream = null;
        try (Response response = NetWorkUtil.get(url,
                no_bili_headers ? AppInfoApi.customHeaders : NetWorkUtil.webHeaders)) {
            if (!file.exists()) file.createNewFile();
            inputStream = Objects.requireNonNull(response.body()).byteStream();
            fileOutputStream = new FileOutputStream(file);
            int len;
            byte[] bytes = new byte[1024 * 10];
            long TotalFileSize = Objects.requireNonNull(response.body()).contentLength();
            while ((len = inputStream.read(bytes)) != -1 && !canceled) {
                fileOutputStream.write(bytes, 0, len);
                long CompleteFileSize = file.length();
                dldPercent = TotalFileSize > 0 ? 1.0f * CompleteFileSize / TotalFileSize : 0;
            }
            if (canceled) {
                //页面已离开，静默收尾；文件由 onDestroy 统一清理
                return;
            }
            if (exitOnFinish) {
                //公共目录直写的文件媒体库不会自动收录，相册要等重启全盘扫描才可见：
                //下载完成后显式触发一次媒体扫描（mime 传 null 由系统嗅探，兜住 CDN 带参数的扩展名）
                //视频下载（exitOnFinish=true）同样走到这里：默认目录有 .nomedia 挡扫描，无副作用；
                //用户关闭「不进相册」时视频也能立即进相册。仅封面下载（exitOnFinish=false）不触发
                runOnUiThread(() -> MediaScannerConnection.scanFile(
                        getApplicationContext(), new String[]{file.getAbsolutePath()}, null, null));
                runOnUiThread(() -> MsgUtil.showMsg("下载完成"));
                Timer timer = new Timer();
                timer.schedule(new TimerTask() {
                    @Override
                    public void run() {
                        finish = true;
                        finish();
                    }
                }, 200);
            }
        } catch (IOException e) {
            e.printStackTrace();
            //取消场景静默；其余情况切主线程并判活，不再从后台线程直接 finish()
            runOnUiThread(() -> {
                if (canceled || isFinishing() || isDestroyed()) return;
                MsgUtil.showMsg("下载失败");
                finish();
            });
        } finally {
            //中断/异常路径原来不关流，文件句柄和响应连接都泄漏
            try {
                if (inputStream != null) inputStream.close();
            } catch (IOException ignored) {
            }
            try {
                if (fileOutputStream != null) fileOutputStream.close();
            } catch (IOException ignored) {
            }
        }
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
        //先置取消位再删文件：后台读循环会立刻退出，不会出现"用户以为取消、其实还在下整包流量"
        canceled = true;
        timer.cancel();
        if (!finish) {
            if (type != 0 && downPath != null) FileUtil.deleteFolder(downPath);
            else if (downFile != null) downFile.delete();
        }
        super.onDestroy();
    }

    @Override
    public void onBackPressed() {
        finish();
    }
}
