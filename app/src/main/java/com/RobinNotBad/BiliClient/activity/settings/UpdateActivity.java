package com.RobinNotBad.BiliClient.activity.settings;

import android.annotation.SuppressLint;
import android.os.Bundle;
import android.os.SystemClock;
import android.view.View;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ProgressBar;
import android.widget.TextView;

import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.activity.base.BaseActivity;
import com.RobinNotBad.BiliClient.model.UpdateInfo;
import com.RobinNotBad.BiliClient.util.AdaptiveDialog;
import com.RobinNotBad.BiliClient.util.CenterThreadPool;
import com.RobinNotBad.BiliClient.util.DownloadSpeedMeter;
import com.RobinNotBad.BiliClient.util.FileUtil;
import com.RobinNotBad.BiliClient.util.LinkUrlUtil;
import com.RobinNotBad.BiliClient.util.MsgUtil;
import com.RobinNotBad.BiliClient.util.UpdateManager;

import java.io.File;
import java.util.Locale;

/**
 * 检查更新页面：进入即自动检查（也承担设置页/更新弹窗的手动入口）。
 * 有更新时展示日志并提供"下载→校验→安装"的完整链路；已是最新或缺少版本元数据时给出明确说明。
 */
public class UpdateActivity extends BaseActivity {

    private TextView statusView, notesView, progressText;
    private ProgressBar progressBar;
    private Button downloadButton, cancelButton, installButton;
    private View releaseLink;

    private UpdateInfo info;
    private File downloadedApk = null;
    private boolean downloading = false;
    /** 下载期间的速度计：只在 startDownload 建立基线，回调里按 200ms 喂样本 */
    private final DownloadSpeedMeter speedMeter = new DownloadSpeedMeter();
    /** 是否已给窗口加过 KEEP_SCREEN_ON，避免重复 add/clear 与漏清 */
    private boolean keepScreenOn = false;

    @SuppressLint("SetTextI18n")
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_update);
        setPageName("检查更新");

        statusView = findViewById(R.id.update_status);
        //表冠滚动（适配审计 P2-8）：说明区换 Rotary 容器后在此聚焦
        findViewById(R.id.update_notes_scroll).requestFocus();
        notesView = findViewById(R.id.update_notes);
        progressText = findViewById(R.id.update_progress_text);
        progressBar = findViewById(R.id.update_progress);
        downloadButton = findViewById(R.id.btn_download);
        cancelButton = findViewById(R.id.btn_cancel);
        installButton = findViewById(R.id.btn_install);
        releaseLink = findViewById(R.id.update_release_link);

        downloadButton.setOnClickListener(v -> {
            if (info != null && info.isUsable()) startDownload();
            else startCheck(true);   //没有可用更新信息时，下载按钮兼做"重新检查"
        });
        cancelButton.setOnClickListener(v -> UpdateManager.cancelDownload());
        installButton.setOnClickListener(v -> {
            if (downloadedApk != null) UpdateManager.installApk(this, downloadedApk);
        });
        releaseLink.setOnClickListener(v -> {
            if (info != null && !info.releaseUrl.isEmpty())
                LinkUrlUtil.handleWebURL(this, info.releaseUrl);
        });
        findViewById(R.id.update_mirror).setOnClickListener(v -> showMirrorChooser());

        //初始标签：恢复上次选择的更新源
        ((TextView) findViewById(R.id.update_mirror)).setText(sourceLabel());

        startCheck(false);
    }

    /**
     * 更新源选择：官网 / 直连 / 内置镜像 / 自定义前缀。
     *
     * <p>「官网」与镜像前缀是两个正交设置：官网只决定**元数据**从哪取（内容仍由 GitHub
     * Release 产出），镜像前缀同时决定下载地址与探测哪几个镜像。选「官网」会清空镜像
     * 前缀——下载前缀由 {@code UpdateManager.officialDownloadPrefix()} 取内置镜像第一项。
     * 选「直连」或某个镜像则关掉官网优先，回到原来的探测顺序。
     */
    private void showMirrorChooser() {
        final String[] presets = UpdateManager.MIRROR_PRESETS;   //[0] 是空串（代表直连），不能当镜像列出来
        final java.util.List<String> mirrors = new java.util.ArrayList<>();
        for (String preset : presets) if (!preset.isEmpty()) mirrors.add(preset);

        //列表：0 官网，1 直连，2.. 内置镜像，最后一项自定义
        final int customIndex = mirrors.size() + 2;
        String[] labels = new String[customIndex + 1];
        labels[0] = "官网（推荐）";
        labels[1] = "直连（GitHub 原始地址）";
        for (int i = 0; i < mirrors.size(); i++) labels[i + 2] = "镜像：" + hostOf(mirrors.get(i));
        labels[customIndex] = "自定义镜像前缀…";

        int checked;
        if (UpdateManager.isOfficialFirstEnabled()) {
            checked = 0;
        } else {
            String current = UpdateManager.getMirrorPrefix();
            checked = current.isEmpty() ? 1 : customIndex;
            for (int i = 0; i < mirrors.size(); i++) {
                if (mirrors.get(i).equals(current)) {
                    checked = i + 2;
                    break;
                }
            }
        }

        new AdaptiveDialog.Builder(this)
                .setTitle("选择更新源")
                .setSingleChoiceItems(labels, checked, (dialog, which) -> {
                    dialog.dismiss();
                    if (which == customIndex) {
                        showCustomMirrorInput();
                        return;
                    }
                    UpdateManager.setOfficialFirstEnabled(which == 0);
                    //「官网」「直连」都清空镜像前缀：前者由 officialDownloadPrefix 兜底，
                    //后者就是直连（空串）；镜像项则写入该前缀
                    UpdateManager.setMirrorPrefix(which <= 1 ? "" : mirrors.get(which - 2));
                    onSourceChanged();
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void showCustomMirrorInput() {
        android.widget.LinearLayout container = new android.widget.LinearLayout(this);
        container.setPadding(48, 24, 48, 0);
        final EditText input = new EditText(this);
        input.setSingleLine(true);
        input.setHint("https://你的镜像域名/");
        input.setText(UpdateManager.getMirrorPrefix());
        container.addView(input);

        new AdaptiveDialog.Builder(this)
                .setTitle("自定义镜像前缀")
                .setMessage("将拼接在 github.com 链接之前，例如：\nhttps://mirror.example.com/\n留空表示直连")
                .setView(container)
                .setPositiveButton("确定", (dialog, which) -> {
                    String value = input.getText().toString().trim();
                    if (!value.isEmpty() && !value.startsWith("https://")) {
                        //http 明文前缀会把更新流量暴露给中间人，无 scheme 会直接拼出非法 URL
                        MsgUtil.showMsg("镜像前缀必须是 https:// 开头");
                        return;
                    }
                    //自定义前缀就是「不要官网优先」：否则元数据仍走官网，这个选择毫无效果
                    UpdateManager.setOfficialFirstEnabled(false);
                    UpdateManager.setMirrorPrefix(value);
                    onSourceChanged();
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private static String hostOf(String prefix) {
        String host = prefix.replaceFirst("^https?://", "");
        int slash = host.indexOf('/');
        return slash == -1 ? host : host.substring(0, slash);
    }

    /** 更新源标签：官网 / 直连 / 镜像 host 三态，点一下可切换 */
    private static String sourceLabel() {
        if (UpdateManager.isOfficialFirstEnabled()) return "更新源：官网（点击切换）";
        String prefix = UpdateManager.getMirrorPrefix();
        return prefix.isEmpty() ? "更新源：直连（点击切换）" : "更新源：" + hostOf(prefix) + "（点击切换）";
    }

    @SuppressLint("SetTextI18n")
    private void onSourceChanged() {
        ((TextView) findViewById(R.id.update_mirror)).setText(sourceLabel());
        //切换更新源后重查一次，立即验证新源是否可用
        UpdateManager.deleteOldApkFile();
        downloadedApk = null;
        startCheck(true);
    }

    private void startCheck(boolean forceRefresh) {
        statusView.setText("正在检查更新……");
        notesView.setText("");
        releaseLink.setVisibility(View.GONE);
        downloadButton.setVisibility(View.GONE);
        installButton.setVisibility(View.GONE);
        progressBar.setVisibility(View.GONE);
        progressText.setVisibility(View.GONE);

        //进入页面时如果自动检查刚拿到过结果就直接用，避免重复请求
        //（镜像切换后的强制重查会传 forceRefresh=true 跳过缓存）
        UpdateInfo cached = forceRefresh ? null : UpdateManager.getCachedInfo();
        if (cached != null && UpdateManager.isNewer(cached)) {
            displayInfo(cached);
            return;
        }

        CenterThreadPool.run(() -> {
            try {
                //逐源回调刷到界面上：串行探测直连/镜像期间不再是一行死文案，
                //用户能看出在尝试哪个源、是慢还是死
                UpdateInfo latest = UpdateManager.fetchLatest(source -> runOnUiThread(() -> {
                    if (isDestroyed() || isFinishing()) return;
                    statusView.setText("正在检查更新……（" + source + "）");
                }));
                runOnUiThread(() -> {
                    if (isDestroyed() || isFinishing()) return;
                    if (UpdateManager.isNewer(latest)) displayInfo(latest);
                    else if (latest.isUsable()) {
                        statusView.setText("已是最新版本（当前 " + UpdateManager.getInstalledVersionName() + "）");
                        downloadButton.setVisibility(View.VISIBLE);
                        downloadButton.setText("重新检查");
                    } else {
                        //该 release 缺少版本名/安装包（如纯未签名包）：无法自动更新，展示日志与链接
                        statusView.setText("无法自动更新：该发布版缺少版本信息或未提供签名的安装包。\n可查看发布页确认是否有新版本。");
                        displayNotes(latest);
                    }
                });
            } catch (Throwable e) {
                //必须兜到 Throwable：只 catch Exception 时 Error 会击穿到线程池的兜底
                //（只弹 toast 不回调本页），状态栏就永远停在"正在检查更新……"
                String message = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
                runOnUiThread(() -> {
                    if (isDestroyed() || isFinishing()) return;
                    statusView.setText("检查更新失败：" + message + "\n请检查网络后点击\"重新检查\"");
                    downloadButton.setVisibility(View.VISIBLE);
                    downloadButton.setText("重新检查");
                });
            }
        });
    }

    @SuppressLint("SetTextI18n")
    private void displayInfo(UpdateInfo updateInfo) {
        this.info = updateInfo;
        statusView.setText("发现新版本 " + updateInfo.versionName
                + "\n当前版本：" + UpdateManager.getInstalledVersionName()
                + "，最新版本：" + updateInfo.versionName);

        displayNotes(updateInfo);

        //本版本的安装包若已存在（下载完成后退出页面、网络差时重进等场景），不能只凭
        //exists() 就当"下载完成"——那可能是损坏分片甚至旧版本残留包。先在后台做
        //完整性 + 签名校验，通过才进入安装态；不通过则删包走重新下载。
        File apk = UpdateManager.getApkFile(this, updateInfo);
        if (apk.exists() && apk.length() > 0) {
            statusView.setText(statusView.getText() + "\n\n正在校验已下载的安装包……");
            CenterThreadPool.run(() -> {
                try {
                    UpdateManager.verifyApkIntegrity(this, updateInfo, apk);
                    runOnUiThread(() -> {
                        if (isDestroyed() || isFinishing()) return;
                        downloadedApk = apk;
                        showInstallState();
                    });
                } catch (Exception e) {
                    runOnUiThread(() -> {
                        if (isDestroyed() || isFinishing()) return;
                        MsgUtil.err(e);
                        downloadButton.setVisibility(View.VISIBLE);
                        downloadButton.setText("重新下载");
                    });
                }
            });
        } else {
            downloadButton.setVisibility(View.VISIBLE);
            downloadButton.setText("下载更新包");
        }
    }

    @SuppressLint("SetTextI18n")
    private void displayNotes(UpdateInfo updateInfo) {
        String notes = updateInfo.notes == null ? "" : updateInfo.notes;
        int metaStart = notes.indexOf("<!--ReBiliTerminal-update");
        if (metaStart != -1) notes = notes.substring(0, metaStart).trim();   //元数据注释不展示给用户
        notesView.setText(notes.isEmpty() ? "（本版本没有更新说明）" : notes);
        releaseLink.setVisibility(View.VISIBLE);
    }

    private void startDownload() {
        downloading = true;
        //下载完成后会把校验通过的安装包导出到公共 Download 目录（供 Wear OS 等
        //只能调试安装的设备取源文件），先把存储权限要了；不给也不影响安装
        if (!FileUtil.checkStoragePermission()) FileUtil.requestStoragePermission(this);
        //下载期间保持屏幕常亮：更新包动辄几十 MB，手表/手机息屏后容易断流或
        //被系统收紧网络，用户盯着进度条时也不该因超时自动锁屏
        setKeepScreenOn(true);
        //本次下载的速度基线：作废上一次的记录，让下载回调的第一包重新建基线
        //（续传的既有分片由 UpdateManager 第一包带进来，不能拿它跟 0 做差，否则是几十 MB/s 的假峰值）
        speedMeter.invalidate();
        downloadButton.setVisibility(View.GONE);
        installButton.setVisibility(View.GONE);
        cancelButton.setVisibility(View.VISIBLE);
        progressBar.setVisibility(View.VISIBLE);
        progressBar.setIndeterminate(true);
        progressText.setVisibility(View.VISIBLE);
        progressText.setText("准备下载……");

        final UpdateInfo updateInfo = info;
        CenterThreadPool.run(() -> {
            try {
                File apk = UpdateManager.downloadApk(this, updateInfo, (downloaded, total) -> {
                    //速度在后台线程算（只碰基本类型），界面文案交给主线程
                    double bytesPerSecond = speedMeter.update(SystemClock.elapsedRealtime(), downloaded);
                    runOnUiThread(() -> {
                        if (isDestroyed() || isFinishing() || !downloading) return;
                        String speed = DownloadSpeedMeter.formatSpeed(bytesPerSecond);
                        if (total > 0) {
                            progressBar.setIndeterminate(false);
                            progressBar.setProgress((int) (downloaded * 100 / total));
                            progressText.setText(String.format(Locale.ROOT, "%.1f MB / %.1f MB · %s",
                                    downloaded / 1048576f, total / 1048576f, speed));
                        } else {
                            progressText.setText(String.format(Locale.ROOT, "已下载 %.1f MB · %s",
                                    downloaded / 1048576f, speed));
                        }
                    });
                });
                downloadedApk = apk;
                runOnUiThread(() -> {
                    if (isDestroyed() || isFinishing()) return;
                    downloading = false;
                    //下载结束即撤掉常亮：安装阶段用户可能长时间挂在系统安装器上，
                    //不该继续占着屏幕
                    setKeepScreenOn(false);
                    showInstallState();
                });
            } catch (Exception e) {
                runOnUiThread(() -> {
                    if (isDestroyed() || isFinishing()) return;
                    downloading = false;
                    setKeepScreenOn(false);
                    progressBar.setVisibility(View.GONE);
                    progressText.setVisibility(View.GONE);
                    cancelButton.setVisibility(View.GONE);
                    boolean canceled = e.getMessage() != null && e.getMessage().contains("已取消");
                    if (canceled) MsgUtil.showMsg("已取消下载");
                    else MsgUtil.err(e);
                    if (!canceled) {
                        statusView.setText("下载失败：" + e.getMessage());
                        downloadButton.setVisibility(View.VISIBLE);
                        downloadButton.setText("重新下载");
                    } else {
                        downloadButton.setVisibility(View.VISIBLE);
                        downloadButton.setText("重新下载");
                    }
                });
            }
        });
    }

    private void showInstallState() {
        progressBar.setVisibility(View.GONE);
        progressText.setVisibility(View.GONE);
        cancelButton.setVisibility(View.GONE);
        downloadButton.setVisibility(View.GONE);
        installButton.setVisibility(View.VISIBLE);
        statusView.setText(statusView.getText() + "\n\n下载完成，点击\"安装\"进行更新。");
        //公共 Download 目录里若已有本次安装包（刚导出或上次下载的成品），把路径亮出来：
        //Wear OS 等拉不起系统安装器的设备要用 adb/文件管理器装这个源文件
        try {
            File exported = UpdateManager.exportedApkFile(this, info);
            if (exported.exists())
                statusView.append("\n安装包已保存到：" + exported.getAbsolutePath());
        } catch (Exception ignored) {
        }
    }

    /**
     * 下载期间的屏幕常亮开关。用窗口 flag 而不是 WakeLock：flag 跟随窗口生命周期，
     * 页面销毁/退到后台时由系统自动撤销，不需要额外权限，也不会像 WakeLock 那样
     * 因忘记 release 而在后台长期耗电。
     */
    private void setKeepScreenOn(boolean on) {
        if (on == keepScreenOn) return;
        keepScreenOn = on;
        try {
            if (on) getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
            else getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        } catch (Throwable ignored) {
            //窗口已销毁等极端情况：flag 本就无效，忽略即可
        }
    }

    @Override
    protected void onDestroy() {
        if (downloading) UpdateManager.cancelDownload();
        setKeepScreenOn(false);
        super.onDestroy();
    }
}
