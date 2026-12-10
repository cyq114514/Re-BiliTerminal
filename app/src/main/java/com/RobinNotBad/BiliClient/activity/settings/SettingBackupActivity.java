package com.RobinNotBad.BiliClient.activity.settings;

import android.app.AlertDialog;
import android.net.Uri;
import android.os.Bundle;
import android.view.View;
import android.widget.TextView;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;

import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.activity.base.BaseActivity;
import com.RobinNotBad.BiliClient.util.CenterThreadPool;
import com.RobinNotBad.BiliClient.util.MsgUtil;
import com.RobinNotBad.BiliClient.util.PickImageUtil;
import com.RobinNotBad.BiliClient.util.SettingsBackupUtil;

import java.io.File;

/**
 * 设置导入/导出页。
 *
 * <p>导出：把默认 SharedPreferences 写成一个 JSON 文件到应用私有目录，路径显示在页面上；
 * 可选「附带 Cookie」（需先确认强烈不建议的警告）。导入：沿用「发送图片」的文件选择器安全入口
 * （{@link PickImageUtil}），恢复设置后询问是否删除源文件。
 */
public class SettingBackupActivity extends BaseActivity {

    private TextView info;
    private Uri pendingImportUri;

    //沿用发图的选择方式（GetContent），仅 mime 用 */*；无选择器时 PickImageUtil 会安全提示。
    private final ActivityResultLauncher<String> pickFileLauncher =
            registerForActivityResult(new ActivityResultContracts.GetContent(), uri -> {
                if (uri != null) confirmImport(uri);
            });

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_setting_backup);
        setPageName("设置导入导出");
        info = findViewById(R.id.info);
        refreshInfo();

        findViewById(R.id.export_btn).setOnClickListener(v -> doExport(false));
        findViewById(R.id.export_cookie_btn).setOnClickListener(v ->
                new AlertDialog.Builder(this)
                        .setTitle("⚠ 强烈不建议")
                        .setMessage("导出的文件将包含你的登录 Cookie / Token。\n任何拿到此文件的人都能以你的身份登录账号，请勿分享或上传到任何地方。\n确定仍要导出吗？")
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
        File f = new File(getFilesDir(), "backup/" + SettingsBackupUtil.EXPORT_FILE_NAME);
        if (f.exists())
            info.setText("已存在备份文件：\n" + f.getAbsolutePath() + "\n大小：" + f.length() + " 字节");
        else
            info.setText("尚无备份文件。导出后将保存在应用私有目录。");
    }

    private void doExport(boolean includeCookie) {
        CenterThreadPool.run(() -> {
            File f = SettingsBackupUtil.exportToFile(this, includeCookie);
            runOnUiThread(() -> {
                if (f == null) {
                    MsgUtil.showMsg("导出失败");
                } else {
                    MsgUtil.showMsg("已导出到：\n" + f.getAbsolutePath());
                    refreshInfo();
                }
            });
        });
    }

    private void confirmImport(Uri uri) {
        pendingImportUri = uri;
        new AlertDialog.Builder(this)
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
            final int count = json == null ? -1 : SettingsBackupUtil.importFromJson(json);
            runOnUiThread(() -> {
                if (count < 0) {
                    MsgUtil.showMsg("导入失败：文件格式不正确");
                    return;
                }
                MsgUtil.showMsg("已导入 " + count + " 项设置，重启应用后完全生效");
                askDeleteSource(uri);
            });
        });
    }

    private void askDeleteSource(Uri uri) {
        new AlertDialog.Builder(this)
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
