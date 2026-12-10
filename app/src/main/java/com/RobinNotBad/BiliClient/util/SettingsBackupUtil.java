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
     * JSON 内嵌的类型元数据键：记录每个键导出时的真实 SP 类型。
     * org.json 解析数字只会给出 Integer/Double，不记类型就无法把 Long/Float 正确还原。
     */
    private static final String TYPES_KEY = "_types";

    /** SP 内部键：保存最近一次备份的类型快照，供启动自愈修复已损坏的安装（不参与导出）。 */
    private static final String SNAPSHOT_KEY = "__backup_types";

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
            JSONObject types = new JSONObject();
            for (Map.Entry<String, ?> e : sp.getAll().entrySet()) {
                String key = e.getKey();
                if (SNAPSHOT_KEY.equals(key)) continue;
                if (!includeCookie && isSensitive(key)) continue;
                Object v = e.getValue();
                //记下真实类型，导入时按它恢复；否则 1.0f 的 dpi 会被还原成 Integer 并在
                //Application 启动读 getFloat 时崩溃（测30「导入设置后再也打不开」根因）。
                types.put(key, typeTag(v));
                if (v instanceof String) root.put(key, v);
                else if (v instanceof Boolean) root.put(key, v);
                else if (v instanceof Integer) root.put(key, v);
                else if (v instanceof Long) root.put(key, v);
                else if (v instanceof Float) root.put(key, v);
                else root.put(key, String.valueOf(v));
            }
            root.put(TYPES_KEY, types);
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
            JSONObject types = root.optJSONObject(TYPES_KEY);
            SharedPreferences.Editor ed = sp.edit();
            java.util.Iterator<String> keys = root.keys();
            int count = 0;
            while (keys.hasNext()) {
                String key = keys.next();
                if (TYPES_KEY.equals(key) || SNAPSHOT_KEY.equals(key)) continue;
                Object v = root.get(key);
                //优先按导出时记录的真实类型恢复；旧备份没有元数据时用内置关键键表兜底。
                String tag = types == null ? null : types.optString(key, null);
                if (tag == null) tag = knownTag(key);
                boolean typed = false;
                if (v instanceof Number) {
                    Number n = (Number) v;
                    if ("l".equals(tag)) { ed.putLong(key, n.longValue()); typed = true; }
                    else if ("f".equals(tag)) { ed.putFloat(key, n.floatValue()); typed = true; }
                    else if ("i".equals(tag)) { ed.putInt(key, n.intValue()); typed = true; }
                }
                if (!typed) {
                    if (v instanceof String) ed.putString(key, (String) v);
                    else if (v instanceof Boolean) ed.putBoolean(key, (Boolean) v);
                    else if (v instanceof Integer) ed.putInt(key, (Integer) v);
                    else if (v instanceof Long) ed.putLong(key, (Long) v);
                    else if (v instanceof Double) {
                        double d = (Double) v;
                        //无类型信息的历史文件：整数值存 int，其余存 float（SP 只支持 float）
                        if (d == Math.rint(d) && d >= Integer.MIN_VALUE && d <= Integer.MAX_VALUE)
                            ed.putInt(key, (int) d);
                        else ed.putFloat(key, (float) d);
                    }
                }
                count++;
            }
            //保存类型快照供启动自愈；旧备份没有元数据则清掉过期快照
            if (types != null) ed.putString(SNAPSHOT_KEY, types.toString());
            else ed.remove(SNAPSHOT_KEY);
            ed.apply();
            Logu.d("设置导入", "已导入 " + count + " 项（含类型元数据 "
                    + (types == null ? "无" : "有") + "）");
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

    /** SP 值 → 类型标记，与导入恢复/启动自愈共用。 */
    private static String typeTag(Object v) {
        if (v instanceof String) return "s";
        if (v instanceof Boolean) return "b";
        if (v instanceof Integer) return "i";
        if (v instanceof Long) return "l";
        if (v instanceof Float) return "f";
        return "s";
    }

    /**
     * 关键键的已知类型：给没有类型元数据的历史备份兜底，并供启动自愈使用。
     * 只列被 org.json 破坏后会直接让启动链崩溃的键；其余靠读取端的类型兜底。
     */
    private static String knownTag(String key) {
        if ("dpi".equals(key) || "player_volume_gain".equals(key) || "player_speed_value".equals(key)
                || SharedPreferencesUtil.AUDIO_PLAYBACK_SPEED.equals(key)
                || "ui_rotatory_recycler".equals(key) || "ui_rotatory_scroll".equals(key)
                || "player_swipe_seek_scale".equals(key)) return "f";
        if ("dynamic_update_baseline".equals(key) || "last_wbi_time".equals(key)
                || "current_account_mid".equals(key) || "mid".equals(key)) return "l";
        return null;
    }

    /**
     * 启动自愈：把被 org.json 破坏类型的键恢复成应有类型。
     * 由 Application 在首次读取 SP（getFitDisplayContext 读 dpi）之前调用，
     * 修复"导入设置后再也打不开软件"的已损坏安装；无快照时只用关键键表兜底。
     */
    public static void repairTypes(SharedPreferences sp) {
        if (sp == null) return;
        try {
            JSONObject types = null;
            try {
                String snapshot = sp.getString(SNAPSHOT_KEY, null);
                if (snapshot != null) types = new JSONObject(snapshot);
            } catch (Throwable ignored) {
            }
            SharedPreferences.Editor ed = null;
            for (Map.Entry<String, ?> e : sp.getAll().entrySet()) {
                String key = e.getKey();
                Object v = e.getValue();
                if (SNAPSHOT_KEY.equals(key)) continue;
                String tag = types == null ? null : types.optString(key, null);
                if (tag == null) tag = knownTag(key);
                if (tag == null || !(v instanceof Number)) continue;
                Number n = (Number) v;
                boolean bad = ("i".equals(tag) && !(v instanceof Integer))
                        || ("l".equals(tag) && !(v instanceof Long))
                        || ("f".equals(tag) && !(v instanceof Float));
                if (!bad) continue;
                if (ed == null) ed = sp.edit();
                if ("i".equals(tag)) ed.putInt(key, n.intValue());
                else if ("l".equals(tag)) ed.putLong(key, n.longValue());
                else if ("f".equals(tag)) ed.putFloat(key, n.floatValue());
                Logu.w("设置类型自愈", key + ": " + v.getClass().getSimpleName() + " -> " + tag);
            }
            if (ed != null) ed.apply();
        } catch (Throwable t) {
            Logu.e("设置类型自愈失败", String.valueOf(t));
        }
    }

    private static boolean isSensitive(String key) {
        for (String s : SENSITIVE_KEYS) if (s.equals(key)) return true;
        return false;
    }
}
