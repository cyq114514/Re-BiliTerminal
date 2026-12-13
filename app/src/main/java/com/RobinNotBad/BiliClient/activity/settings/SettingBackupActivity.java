package com.RobinNotBad.BiliClient.activity.settings;

import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Bundle;
import android.view.View;
import android.widget.TextView;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;

import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.activity.base.BaseActivity;
import com.RobinNotBad.BiliClient.ui.theme.ThemeManager;
import com.RobinNotBad.BiliClient.util.AdaptiveDialog;
import com.RobinNotBad.BiliClient.util.CenterThreadPool;
import com.RobinNotBad.BiliClient.util.FileUtil;
import com.RobinNotBad.BiliClient.util.MsgUtil;
import com.RobinNotBad.BiliClient.util.PickImageUtil;
import com.RobinNotBad.BiliClient.util.SettingsBackupUtil;

import java.io.File;

/**
 * 设置导入/导出页。
 *
 * <p>导出：把默认 SharedPreferences 写成一个 JSON 文件到公开目录 {@code 0/bilibili/备份}，
 * 路径显示在页面上（测29：旧版写应用私有目录，用户"点了导出却找不到文件"）；首次导出会申请
 * 存储权限，授权后自动续做。可选「附带 Cookie」（需先确认强烈不建议的警告）。
 * 导入：沿用「发送图片」的文件选择器安全入口（{@link PickImageUtil}），恢复设置后询问是否删除源文件。
 */
public class SettingBackupActivity extends BaseActivity {

    /** 导出所需的存储权限请求码，与 FileUtil.requestStoragePermission 一致。 */
    private static final int REQ_STORAGE = 100;

    private TextView info;
    private Uri pendingImportUri;
    /** 等待存储权限结果的导出意图；null 表示不是因权限中断的导出。 */
    private Boolean pendingExportCookie;

    //沿用发图的选择方式（GetContent），仅 mime 用 */*；无选择器时 PickImageUtil 会安全提示。
    private final ActivityResultLauncher<String> pickFileLauncher =
            registerForActivityResult(new ActivityResultContracts.GetContent(), uri -> {
                if (uri != null) confirmImport(uri);
            });

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_setting_backup);
        setPageName(getString(R.string.pagename_setting_backup));
        info = findViewById(R.id.info);
        refreshInfo();

        findViewById(R.id.export_btn).setOnClickListener(v -> doExport(false));
        TextView exportCookie = findViewById(R.id.export_cookie_btn);
        exportCookie.setTextColor(ThemeManager.getWarning());
        exportCookie.setOnClickListener(v ->
                new AdaptiveDialog.Builder(this)
                        .setTitle("⚠ 强烈不建议")
                        .setMessage("导出的文件包含登录 Cookie、令牌和已保存的 API 密钥。\n任何拿到此文件的人都可能使用这些凭据，请勿分享或上传。\n确定仍要导出吗？")
                        .setPositiveButton("仍然导出", (d, w) -> doExport(true))
                        .setNegativeButton("取消", null)
                        .show());
        findViewById(R.id.import_btn).setOnClickListener(v -> {
            if (!PickImageUtil.launchSafe(pickFileLauncher, "*/*")) {
                MsgUtil.showMsg("无法选择文件，请在系统文件管理器中操作");
            }
        });
    }

    private void refreshInfo() {
        File f = SettingsBackupUtil.getExportFile();
        if (f.exists())
            info.setText("已存在备份文件：\n" + f.getAbsolutePath() + "\n大小：" + f.length() + " 字节");
        else
            info.setText("尚无备份文件。导出后将保存在：\n" + SettingsBackupUtil.getExportDir().getAbsolutePath());
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode != REQ_STORAGE) return;
        //同时申请了 WRITE/READ 两项，必须全部授予才继续，否则 doExport 会再次弹权限框形成循环
        boolean granted = grantResults.length > 0;
        for (int result : grantResults) {
            if (result != PackageManager.PERMISSION_GRANTED) {
                granted = false;
                break;
            }
        }
        if (pendingExportCookie == null) return;
        boolean includeCookie = pendingExportCookie;
        pendingExportCookie = null;
        if (granted) doExport(includeCookie);
        else MsgUtil.showMsg("需要存储权限才能导出到 0/bilibili/备份");
    }

    private void doExport(boolean includeCookie) {
        //公开外部存储需要 WRITE/READ_EXTERNAL_STORAGE（targetSdk 26，含运行时权限）。
        //没有权限就先申请，把意图存下来，授权回调里续做，避免"点了没反应"。
        if (!FileUtil.checkStoragePermission()) {
            pendingExportCookie = includeCookie;
            FileUtil.requestStoragePermission(this);
            return;
        }
        CenterThreadPool.run(() -> {
            File f = SettingsBackupUtil.exportToFile(this, includeCookie);
            runOnUiThread(() -> {
                if (f == null) {
                    MsgUtil.showMsg("导出失败，请检查存储权限或空间");
                } else {
                    MsgUtil.showMsg("已导出到：\n" + f.getAbsolutePath());
                    refreshInfo();
                }
            });
        });
    }

    private void confirmImport(Uri uri) {
        pendingImportUri = uri;
        new AdaptiveDialog.Builder(this)
                .setTitle("导入设置")
                .setMessage("从所选文件恢复设置？这会覆盖同名配置项。")
                .setPositiveButton("导入", (d, w) -> doImport())
                .setNegativeButton("取消", null)
                .show();
    }

    private void doImport() {
        final Uri uri = pendingImportUri;
        if (uri == null) return;
        CenterThreadPool.run(() -> {
            String json = SettingsBackupUtil.readUri(this, uri);
            final int[] skipped = new int[1];
            final int count = json == null ? -1 : SettingsBackupUtil.importFromJson(json, skipped);
            runOnUiThread(() -> {
                if (count < 0) {
                    MsgUtil.showMsg("导入失败：文件格式不正确");
                    return;
                }
                //测31：无对应项的键（旧版废弃/陌生键）已跳过，明确告知用户
                String tip = "已导入 " + count + " 项设置";
                if (skipped[0] > 0) tip += "，跳过 " + skipped[0] + " 项无对应设置";
                tip += "，重启应用后完全生效";
                MsgUtil.showMsg(tip);
                askDeleteSource(uri);
            });
        });
    }

    private void askDeleteSource(Uri uri) {
        new AdaptiveDialog.Builder(this)
                .setTitle("删除备份文件")
                .setMessage("是否删除刚刚导入的备份文件？")
                .setPositiveButton("删除", (d, w) -> {
                    boolean ok = SettingsBackupUtil.deleteUri(this, uri);
                    MsgUtil.showMsg(ok ? "已删除备份文件" : "无法删除（可能没有权限）");
                })
                .setNegativeButton("保留", null)
                .show();
    }
}
