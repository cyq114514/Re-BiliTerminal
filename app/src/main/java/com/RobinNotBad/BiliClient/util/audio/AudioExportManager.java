package com.RobinNotBad.BiliClient.util.audio;

import android.os.Environment;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.util.Locale;

/**
 * 把下载缓存里的音频导出成带标签的 mp3。
 *
 * <p>输入是缓存目录里已有的三件套（{@code audio.m4a} + {@code cover.png} + {@code lyrics.json}），
 * 输出到公共下载目录 {@code Download/Re-BiliTerminal/Music/<标题>/<标题>.mp3}：
 * 写公共目录的做法沿用 {@code UpdateManager} 导 APK 的先例（targetSdk 26 走 legacy 存储视图，
 * 旧 File API 在手表系统上可直接写，不需要 SAF）。
 *
 * <p>标签：标题 / UP 主 / 专辑 / 封面 / 歌词（LRC 时间轴）。
 * 缓存目录里没有 UP 主字段（{@code download.db} 不存），所以 TPE1 由调用方从列表卡片带进来，拿不到就留空。
 */
public final class AudioExportManager {

    /** 公共下载目录下的子路径 */
    public static final String MUSIC_SUB_DIR = "Re-BiliTerminal/Music";
    private static final String AUDIO_FILE = "audio.m4a";
    private static final String COVER_FILE = "cover.png";
    private static final String LYRIC_FILE = "lyrics.json";

    private AudioExportManager() {
    }

    public static class Result {
        public boolean ok;
        public boolean cancelled;
        public String message = "";
        public File output;

        static Result ok(File file) {
            Result r = new Result();
            r.ok = true;
            r.output = file;
            r.message = "已导出到 " + file.getAbsolutePath();
            return r;
        }

        static Result fail(String message) {
            Result r = new Result();
            r.message = message;
            return r;
        }

        static Result cancelled() {
            Result r = new Result();
            r.cancelled = true;
            r.message = "已取消导出";
            return r;
        }
    }

    /** 当前设备是否能导出 mp3（so 是否加载成功） */
    public static boolean isAvailable() {
        return Mp3Encoder.isAvailable();
    }

    /**
     * 同步导出（调用方放在后台线程）。返回结果里带错误原因，不抛异常。
     *
     * @param sourceDir 下载缓存目录（含 audio.m4a 等）
     * @param title     标题（同时用作文件名与 TIT2）
     * @param upName    UP 主名（可空）
     * @param listener  进度与取消回调，可为 null
     */
    public static Result export(File sourceDir, String title, String upName,
                                Mp3Transcoder.Listener listener) {
        if (!Mp3Encoder.isAvailable()) {
            return Result.fail("当前设备没有 mp3 编码库，无法导出");
        }
        if (sourceDir == null || !sourceDir.isDirectory()) {
            return Result.fail("缓存目录不存在");
        }
        File audio = new File(sourceDir, AUDIO_FILE);
        if (!audio.exists() || audio.length() <= 0) {
            return Result.fail("该条目没有音频文件（可能只缓存了视频）");
        }
        if (title == null || title.trim().isEmpty()) title = "未命名";

        String safe = safeName(title);
        File musicRoot = new File(
                Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
                MUSIC_SUB_DIR);
        File dir = new File(musicRoot, safe);
        if (!dir.exists() && !dir.mkdirs()) {
            return Result.fail("无法创建导出目录：" + dir.getAbsolutePath());
        }
        File target = new File(dir, safe + ".mp3");
        File part = new File(dir, safe + ".mp3.part");

        byte[] cover = readBytes(new File(sourceDir, COVER_FILE));
        String lyrics = lyricsToLrc(new File(sourceDir, LYRIC_FILE));
        byte[] tag = Id3Writer.build(title, upName, "Re：哔哩终端", cover, lyrics);

        FileOutputStream fos = null;
        try {
            fos = new FileOutputStream(part);
            fos.write(tag);
            Mp3Transcoder.Result result = Mp3Transcoder.transcode(audio, fos, listener);
            fos.close();
            fos = null;

            if (result.cancelled) {
                part.delete();
                return Result.cancelled();
            }
            if (!result.ok) {
                part.delete();
                return Result.fail(result.message);
            }
            if (!part.renameTo(target)) {
                part.delete();
                return Result.fail("写入最终文件失败（同名文件被占用？）");
            }
            return Result.ok(target);
        } catch (IOException e) {
            return Result.fail("写出失败：" + e.getMessage());
        } catch (Throwable t) {
            return Result.fail("导出失败：" + t.getClass().getSimpleName());
        } finally {
            if (fos != null) {
                try {
                    fos.close();
                } catch (IOException ignored) {
                }
            }
            //失败/取消时不留半成品
            if (part.exists() && (!target.exists() || target.lastModified() < part.lastModified())) {
                if (part.length() == 0) part.delete();
            }
        }
    }

    /**
     * {@code lyrics.json} → LRC 文本。结构是 {@code {"source":..,"lines":[{"t":毫秒,"x":文本}]}}，
     * 天然带时间轴，转 LRC 只是格式映射。
     */
    private static String lyricsToLrc(File jsonFile) {
        if (jsonFile == null || !jsonFile.exists()) return "";
        try {
            String raw = new String(readBytes(jsonFile), "UTF-8");
            JSONObject root = new JSONObject(raw);
            JSONArray lines = root.optJSONArray("lines");
            if (lines == null || lines.length() == 0) return "";
            StringBuilder sb = new StringBuilder(lines.length() * 32);
            for (int i = 0; i < lines.length(); i++) {
                JSONObject line = lines.optJSONObject(i);
                if (line == null) continue;
                long ms = line.optLong("t", 0);
                String text = line.optString("x", "");
                int min = (int) (ms / 60000);
                int sec = (int) ((ms % 60000) / 1000);
                int centi = (int) ((ms % 1000) / 10);
                sb.append(String.format(Locale.US, "[%02d:%02d.%02d]%s\n", min, sec, centi, text));
            }
            return sb.toString();
        } catch (Throwable t) {
            //歌词坏了不影响音频导出
            return "";
        }
    }

    private static byte[] readBytes(File file) {
        if (file == null || !file.exists() || file.length() <= 0) return null;
        FileInputStream in = null;
        try {
            in = new FileInputStream(file);
            ByteArrayOutputStream out = new ByteArrayOutputStream((int) Math.min(file.length(), 4 * 1024 * 1024));
            byte[] buf = new byte[8192];
            int len;
            while ((len = in.read(buf)) > 0) out.write(buf, 0, len);
            return out.toByteArray();
        } catch (IOException e) {
            return null;
        } finally {
            if (in != null) {
                try {
                    in.close();
                } catch (IOException ignored) {
                }
            }
        }
    }

    /** 文件名安全化：与 {@code FileUtil.stringToFile} 同口径（非法字符替换 + 85 字截断） */
    private static String safeName(String title) {
        String safe = title.replaceAll("[\\\\/:*?\"<>|\\r\\n\\t]", "_").trim();
        if (safe.length() > 85) safe = safe.substring(0, 85);
        if (safe.isEmpty()) safe = "未命名";
        return safe;
    }
}
