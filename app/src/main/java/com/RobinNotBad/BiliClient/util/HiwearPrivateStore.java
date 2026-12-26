package com.RobinNotBad.BiliClient.util;

import android.content.Context;
import android.os.Build;

import com.RobinNotBad.BiliClient.BiliTerminal;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;

/**
 * HiWear 凭据与设备本地身份的应用私有存储（{@code no_backup}）。
 *
 * <p>登录会话 Cookie、HiWear 用户名 / 用户 id 不再写进 SharedPreferences：
 * {@code no_backup} 目录不参与 Android 系统备份与设备迁移，文件也不会被
 * {@link SettingsBackupUtil} 的设置导出带出去。目录布局与上游保持一致：
 * API 21+ 用 {@link Context#getNoBackupFilesDir()}，更老的设备退回
 * {@code <dataDir>/no_backup}；文件写在 {@code hiwear/} 子目录下。
 *
 * <p>写入口径：单文件上限 128KB，先写 {@code .pending} 并同步落盘再原子改名覆盖，
 * 坏文件 / 超长文件读取时按空内容处理，避免把损坏数据当成已登录状态。
 */
final class HiwearPrivateStore {
    /** 单文件上限：Cookie 与身份信息都很小，128KB 足够且防止异常膨胀。 */
    static final int MAX_BYTES = 128 * 1024;
    private static final String SUB_DIR = "hiwear";

    private HiwearPrivateStore() {
    }

    /** 应用私有 no_backup 根目录；无法取得时返回 null。 */
    static File privateRoot(Context context) {
        Context app = context;
        if (app == null) app = BiliTerminal.context;
        if (app == null) return null;
        Context application = app.getApplicationContext();
        if (application != null) app = application;
        try {
            if (Build.VERSION.SDK_INT >= 21) return app.getNoBackupFilesDir();
            File dataDir = app.getApplicationInfo().dataDir == null
                    ? null : new File(app.getApplicationInfo().dataDir, "no_backup");
            if (dataDir != null && !dataDir.isDirectory() && !dataDir.mkdirs() && !dataDir.isDirectory()) {
                return null;
            }
            return dataDir;
        } catch (RuntimeException e) {
            return null;
        }
    }

    /** 凭据目录 {@code no_backup/hiwear}，不存在时创建；失败返回 null。 */
    static File privateDir(Context context) {
        File root = privateRoot(context);
        if (root == null) return null;
        File dir = new File(root, SUB_DIR);
        if (!dir.isDirectory() && !dir.mkdirs() && !dir.isDirectory()) return null;
        return dir;
    }

    static File file(Context context, String name) {
        if (name == null || name.isEmpty()) return null;
        File dir = privateDir(context);
        if (dir == null) return null;
        return new File(dir, name);
    }

    /** 读取文本；文件不存在、读取失败或超过上限都返回空串。 */
    static String read(Context context, String name) {
        synchronized (HiwearPrivateStore.class) {
            File target = file(context, name);
            if (target == null) return "";
            File pending = new File(target.getParentFile(), name + ".pending");
            if (pending.exists()) {
                //noinspection ResultOfMethodCallIgnored
                pending.delete();
            }
            if (!target.isFile()) return "";
            if (target.length() > MAX_BYTES) {
                //noinspection ResultOfMethodCallIgnored
                target.delete();
                return "";
            }
            try (FileInputStream in = new FileInputStream(target);
                 ByteArrayOutputStream out = new ByteArrayOutputStream()) {
                byte[] block = new byte[4096];
                int count;
                while ((count = in.read(block)) != -1) {
                    if (out.size() + count > MAX_BYTES) return "";
                    out.write(block, 0, count);
                }
                return new String(out.toByteArray(), StandardCharsets.UTF_8);
            } catch (IOException e) {
                return "";
            }
        }
    }

    /**
     * 原子写入文本：先写 {@code .pending} 并 flush/sync，再改名覆盖目标文件。
     * 内容为空表示清除文件。返回是否成功。
     */
    static boolean write(Context context, String name, String content) {
        synchronized (HiwearPrivateStore.class) {
            File target = file(context, name);
            if (target == null) return false;
            File pending = new File(target.getParentFile(), name + ".pending");
            if (content == null || content.isEmpty()) {
                boolean ok = (!target.exists() || target.delete())
                        && (!pending.exists() || pending.delete());
                return ok;
            }
            byte[] bytes = content.getBytes(StandardCharsets.UTF_8);
            if (bytes.length > MAX_BYTES) return false;
            try {
                try (FileOutputStream out = new FileOutputStream(pending)) {
                    out.write(bytes);
                    out.flush();
                    out.getFD().sync();
                }
                if (!pending.renameTo(target)) {
                    //部分文件系统不支持替换式 rename：删掉旧文件后再试一次
                    //noinspection ResultOfMethodCallIgnored
                    target.delete();
                    if (!pending.renameTo(target)) return false;
                }
                return true;
            } catch (IOException e) {
                return false;
            } finally {
                if (pending.exists()) {
                    //noinspection ResultOfMethodCallIgnored
                    pending.delete();
                }
            }
        }
    }
}
