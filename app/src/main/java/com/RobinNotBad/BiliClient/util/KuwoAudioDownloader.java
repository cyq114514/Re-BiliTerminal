package com.RobinNotBad.BiliClient.util;

import android.content.Context;

import com.RobinNotBad.BiliClient.api.KuwoApi;
import com.RobinNotBad.BiliClient.api.KuwoQmc;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.Arrays;
import java.util.Locale;

import okhttp3.Call;
import okhttp3.Request;
import okhttp3.Response;

/**
 * 酷我音频下载器：按品质键取流，加密格式（mflac/mgg）边下边解密成普通 flac/ogg。
 *
 * <p>明文格式直接落盘；加密格式先用 {@link KuwoQmc} 按绝对偏移解密再写入。
 * 播放加密档位时落到应用 cacheDir 的临时文件（{@link #resolvePlaybackFile}），
 * 缓存/下载则落到用户可见或应用私有目录（{@link #download}）。
 */
public final class KuwoAudioDownloader {

    /** 播放器解密缓存上限：约 3-5 首无损，超出按最近最少使用清理 */
    private static final long PLAYBACK_CACHE_LIMIT_BYTES = 300L * 1024 * 1024;
    private static final String PLAYBACK_CACHE_DIR = "kuwo_stream";

    /** 下载进度回调（后台线程） */
    public interface Progress {
        void onProgress(long bytes, long total);
    }

    /**
     * 下载取消/中断控制（后台线程每次写盘前检查；并把当前 OkHttp Call 交给调用方，
     * 取消时 {@link Call#cancel()} 可立即打断阻塞中的连接/读）。
     */
    public interface CancelCheck extends KuwoApi.RequestControl {
    }

    private KuwoAudioDownloader() {
    }

    /**
     * 下载指定品质到 {@code target}（调用方负责临时文件与改名）；
     * 加密格式会解密后写入。
     *
     * @throws IOException 网络/写盘/解密准备失败
     */
    public static void download(long rid, String qualityKey, File target, Progress progress)
            throws IOException {
        download(rid, qualityKey, target, progress, null);
    }

    /**
     * 同 {@link #download(long, String, File, Progress)}，额外支持协作式取消：
     * {@code cancel} 返回 true 时中止读取并抛出 {@code IOException("已取消")}，由调用方清理临时文件。
     */
    public static void download(long rid, String qualityKey, File target, Progress progress,
                                CancelCheck cancel) throws IOException {
        if (target == null) throw new IOException("目标文件为空");
        int dot = qualityKey == null ? -1 : qualityKey.lastIndexOf('.');
        if (dot <= 0 || dot == qualityKey.length() - 1) throw new IOException("无效音质: " + qualityKey);
        int bitrate;
        try {
            bitrate = Integer.parseInt(qualityKey.substring(0, dot));
        } catch (NumberFormatException e) {
            throw new IOException("无效码率: " + qualityKey);
        }
        String format = qualityKey.substring(dot + 1).toLowerCase(Locale.ROOT);

        if (cancel != null && cancel.isCancelled()) throw new IOException("已取消");
        KuwoApi.DownloadLink link;
        try {
            link = KuwoApi.getDownloadLink(rid, bitrate, format, cancel);
        } catch (org.json.JSONException e) {
            throw new IOException("解析取流响应失败: " + e.getMessage());
        }
        KuwoQmc.Cipher cipher = null;
        if (KuwoApi.isEncryptedQualityKey(qualityKey)) {
            if (link.ekey == null || link.ekey.isEmpty()) throw new IOException("加密音质缺少 ekey");
            try {
                cipher = KuwoQmc.fromEkey(link.ekey);
            } catch (RuntimeException e) {
                throw new IOException("解密密钥无效: " + e.getMessage());
            }
        }

        File parent = target.getParentFile();
        if (parent != null && !parent.exists() && !parent.mkdirs()) {
            throw new IOException("无法创建目录: " + parent);
        }
        Request request = new Request.Builder()
                .url(link.url)
                .header("User-Agent", "Mozilla/5.0")
                .header("Referer", "https://www.kuwo.cn/")
                .build();
        Call call = KuwoApi.httpClient().newCall(request);
        if (cancel != null) {
            if (cancel.isCancelled()) {
                call.cancel();
                throw new IOException("已取消");
            }
            cancel.attach(call);
        }
        try (Response response = call.execute()) {
            if (!response.isSuccessful() || response.body() == null) {
                throw new IOException("HTTP " + response.code());
            }
            long total = response.body().contentLength();
            // 先回报一次 (0, total)，让界面在首包到达前就能显示总大小
            if (progress != null) progress.onProgress(0L, total);
            long offset = 0L;
            try (InputStream in = response.body().byteStream();
                 FileOutputStream out = new FileOutputStream(target)) {
                byte[] buffer = new byte[64 * 1024];
                int n;
                while ((n = in.read(buffer)) != -1) {
                    if (cancel != null && cancel.isCancelled()) throw new IOException("已取消");
                    if (n == 0) continue;
                    if (cipher != null) cipher.decrypt(buffer, 0, n, offset);
                    out.write(buffer, 0, n);
                    offset += n;
                    if (progress != null) progress.onProgress(offset, total);
                }
                out.getFD().sync();
            }
            if (offset <= 0) throw new IOException("下载内容为空");
        } catch (RuntimeException e) {
            if (cancel != null && cancel.isCancelled()) throw new IOException("已取消");
            throw new IOException("下载失败: " + e.getMessage());
        } catch (IOException e) {
            if (cancel != null && cancel.isCancelled()) throw new IOException("已取消");
            throw e;
        }
    }

    /**
     * 取播放用的本地文件：明文/加密都在 cacheDir/kuwo_stream 下按 rid+品质键缓存；
     * 已有完整文件直接复用，否则下载（加密则解密）后原子改名。
     */
    public static File resolvePlaybackFile(Context context, long rid, String qualityKey)
            throws IOException {
        if (context == null) throw new IOException("缺少上下文");
        int dot = qualityKey == null ? -1 : qualityKey.lastIndexOf('.');
        if (dot <= 0 || dot == qualityKey.length() - 1) throw new IOException("无效音质: " + qualityKey);
        String ext = KuwoApi.decryptedExtension(qualityKey.substring(dot + 1));
        File dir = new File(context.getCacheDir(), PLAYBACK_CACHE_DIR);
        if (!dir.exists() && !dir.mkdirs() && !dir.isDirectory()) {
            throw new IOException("无法创建播放缓存目录");
        }
        String keyPart = qualityKey.substring(0, dot) + "_" + ext;
        File out = new File(dir, rid + "_" + keyPart);
        if (out.isFile() && out.length() > 0) {
            out.setLastModified(System.currentTimeMillis());
            return out;
        }
        File part = new File(dir, out.getName() + ".part");
        try {
            download(rid, qualityKey, part, null);
            if (out.exists() && !out.delete()) throw new IOException("无法覆盖播放缓存");
            if (!part.renameTo(out)) throw new IOException("保存播放缓存失败");
        } finally {
            if (part.exists() && part.length() >= 0) {
                // 失败时清理半截文件；成功改名后 part 已不存在
                if (!out.isFile()) part.delete();
            }
        }
        trimPlaybackCache(dir, out);
        return out;
    }

    /** 仅清理播放缓存目录（保留刚写入的 keep 文件）。 */
    private static void trimPlaybackCache(File dir, File keep) {
        try {
            File[] files = dir.listFiles();
            if (files == null) return;
            Arrays.sort(files, (a, b) -> Long.compare(a.lastModified(), b.lastModified()));
            long total = 0L;
            for (File f : files) {
                if (f.isFile()) total += f.length();
            }
            for (File f : files) {
                if (total <= PLAYBACK_CACHE_LIMIT_BYTES) break;
                if (f.equals(keep) || !f.isFile()) continue;
                long len = f.length();
                if (f.delete()) total -= len;
            }
        } catch (Throwable ignored) {
        }
    }
}
