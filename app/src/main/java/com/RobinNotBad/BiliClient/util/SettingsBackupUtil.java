package com.RobinNotBad.BiliClient.util;

import android.content.Context;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Environment;

import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.util.Map;

/**
 * 设置导入/导出工具。
 *
 * <p>把应用默认 SharedPreferences（"default"）序列化为一个 JSON 文件，导出到公开外部存储
 * {@code 0/bilibili/备份}（用户能在任何文件管理器里直接找到，测29：原来写应用私有目录导致
 * "点了导出却找不到文件"）；导入从用户选择的 Uri 读取，恢复后可选择删除源文件。
 * 出于安全，Cookie 相关键默认排除，只有显式 includeCookie=true 才写入（调用方须先弹强烈警告）。
 */
public final class SettingsBackupUtil {

    private SettingsBackupUtil() { }

    /** 导出文件名。 */
    public static final String EXPORT_FILE_NAME = "settings_backup.json";

    /**
     * 导出目录（相对外部存储根）：{@code 0/bilibili/备份}。
     * 用户反馈"导出没反应"的根因是旧版写进 {@code getFilesDir()/backup}，文件管理器看不到。
     */
    public static final String EXPORT_SUB_DIR = "bilibili/备份";

    /** 导出目录：外部存储根/bilibili/备份。调用前由 Activity 申请存储权限。 */
    public static File getExportDir() {
        return new File(Environment.getExternalStorageDirectory(), EXPORT_SUB_DIR);
    }

    /** 导出文件。 */
    public static File getExportFile() {
        return new File(getExportDir(), EXPORT_FILE_NAME);
    }

    /** 敏感键：默认导出时排除，includeCookie=true 才包含。 */
    private static final String[] SENSITIVE_KEYS = {
            "cookies", "mid", "csrf", "access_key", "refresh_token", "cookie_refresh"
    };

    /** 导出到应用私有目录，返回文件；失败返回 null。 */
    public static File exportToFile(Context context, boolean includeCookie) {
        try {
            SharedPreferences sp = SharedPreferencesUtil.getSharedPreferences();
            if (sp == null) return null;
            JSONObject root = new JSONObject();
            for (Map.Entry<String, ?> e : sp.getAll().entrySet()) {
                String key = e.getKey();
                if (!includeCookie && isSensitive(key)) continue;
                Object v = e.getValue();
                if (v instanceof String) root.put(key, v);
                else if (v instanceof Boolean) root.put(key, v);
                else if (v instanceof Integer) root.put(key, v);
                else if (v instanceof Long) root.put(key, v);
                else if (v instanceof Float) root.put(key, v);
                else root.put(key, String.valueOf(v));
            }
            File dir = getExportDir();
            if (!dir.exists() && !dir.mkdirs()) {
                Logu.e("设置导出失败", "无法创建目录 " + dir.getAbsolutePath());
                return null;
            }
            if (!dir.isDirectory() || !dir.canWrite()) {
                Logu.e("设置导出失败", "目录不可写 " + dir.getAbsolutePath());
                return null;
            }
            File out = new File(dir, EXPORT_FILE_NAME);
            Writer w = new OutputStreamWriter(new FileOutputStream(out), StandardCharsets.UTF_8);
            try {
                w.write(root.toString(2));
            } finally {
                w.close();
            }
            Logu.d("设置导出", "已导出 " + root.length() + " 项到 " + out.getAbsolutePath());
            return out;
        } catch (Throwable t) {
            Logu.e("设置导出失败", String.valueOf(t));
            return null;
        }
    }

    /** 读取 Uri 指向的备份文件文本。 */
    public static String readUri(Context context, Uri uri) {
        if (uri == null) return null;
        StringBuilder sb = new StringBuilder();
        try (InputStream in = context.getContentResolver().openInputStream(uri)) {
            if (in == null) return null;
            BufferedReader br = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8));
            String line;
            while ((line = br.readLine()) != null) sb.append(line).append('\n');
            return sb.toString();
        } catch (Throwable t) {
            Logu.e("读取设置文件失败", String.valueOf(t));
            return null;
        }
    }

    /**
     * 从 JSON 文本导入设置。返回导入的项数，-1 表示格式错误。
     */
    public static int importFromJson(String json) {
        try {
            JSONObject root = new JSONObject(json);
            SharedPreferences sp = SharedPreferencesUtil.getSharedPreferences();
            if (sp == null) return -1;
            SharedPreferences.Editor ed = sp.edit();
            java.util.Iterator<String> keys = root.keys();
            int count = 0;
            while (keys.hasNext()) {
                String key = keys.next();
                Object v = root.get(key);
                if (v instanceof String) ed.putString(key, (String) v);
                else if (v instanceof Boolean) ed.putBoolean(key, (Boolean) v);
                else if (v instanceof Integer) ed.putInt(key, (Integer) v);
                else if (v instanceof Long) ed.putLong(key, (Long) v);
                else if (v instanceof Double) {
                    double d = (Double) v;
                    //JSON 数字统一按 double 解析：整数值存 int，其余存 float（SP 只支持 float）
                    if (d == Math.rint(d) && d >= Integer.MIN_VALUE && d <= Integer.MAX_VALUE)
                        ed.putInt(key, (int) d);
                    else
                        ed.putFloat(key, (float) d);
                }
                count++;
            }
            ed.apply();
            Logu.d("设置导入", "已导入 " + count + " 项");
            return count;
        } catch (Throwable t) {
            Logu.e("导入设置失败", String.valueOf(t));
            return -1;
        }
    }

    /** 删除用户选择的备份文件（导入后可选）。 */
    public static boolean deleteUri(Context context, Uri uri) {
        if (uri == null) return false;
        try {
            int n = context.getContentResolver().delete(uri, null, null);
            return n > 0;
        } catch (Throwable t) {
            Logu.e("删除备份文件失败", String.valueOf(t));
            return false;
        }
    }

    private static boolean isSensitive(String key) {
        for (String s : SENSITIVE_KEYS) if (s.equals(key)) return true;
        return false;
    }
}
