package com.RobinNotBad.BiliClient.util;

import android.content.Context;

import com.RobinNotBad.BiliClient.api.KuwoApi;
import com.RobinNotBad.BiliClient.api.KuwoQmc;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.Arrays;
import java.util.Locale;

import okhttp3.Call;
import okhttp3.HttpUrl;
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

    private static boolean isCancelled(CancelCheck cancel) {
        return (cancel != null && cancel.isCancelled())
                || NetworkCallScope.cancellingScope() || Thread.currentThread().isInterrupted();
    }

    /** 解密/落盘后校验容器魔数（作者真网实测 mflac→fLaC、mgg→OggS），避免 ekey 不匹配或错误响应体污染缓存。 */
    static boolean hasExpectedAudioHeader(String ext, byte[] head, int len) {
        if (head == null || len < 4) return false;
        if ("flac".equals(ext)) {
            return head[0] == 'f' && head[1] == 'L' && head[2] == 'a' && head[3] == 'C';
        }
        if ("ogg".equals(ext)) {
            return head[0] == 'O' && head[1] == 'g' && head[2] == 'g' && head[3] == 'S';
        }
        // 其他格式（如 mp3）不做固定魔数拒绝，只要求非空文件头
        return len > 0;
    }

    private static boolean hasValidAudioFile(File file, String ext) {
        if (file == null || !file.isFile() || file.length() < 4) return false;
        byte[] head = new byte[4];
        try (FileInputStream in = new FileInputStream(file)) {
            int off = 0;
            while (off < 4) {
                int n = in.read(head, off, 4 - off);
                if (n < 0) break;
                off += n;
            }
            return hasExpectedAudioHeader(ext, head, off);
        } catch (Throwable t) {
            return false;
        }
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

        if (isCancelled(cancel)) throw new IOException("已取消");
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
        HttpUrl current = KuwoApi.safeStreamUrl(link.url);
        if (current == null) throw new IOException("下载链接不安全或无效");
        byte[] head = new byte[4];
        int headLen = 0;
        long offset = 0L;
        try {
            // 手动跟随重定向（客户端已关自动跳转）：逐跳校验 https/443/公网域与跳转白名单，拒绝降级和跨域跳转。
            for (int hop = 0; ; hop++) {
                Request request = new Request.Builder()
                        .url(current)
                        .header("User-Agent", "Mozilla/5.0")
                        .header("Referer", "https://www.kuwo.cn/")
                        .build();
                Call call = NetworkCallScope.scopedCall(KuwoApi.httpClient(), request);
                if (isCancelled(cancel)) {
                    call.cancel();
                    throw new IOException("已取消");
                }
                if (cancel != null) cancel.attach(call);
                Response response = call.execute();
                try {
                    if (isCancelled(cancel)) throw new IOException("已取消");
                    if (response.isRedirect()) {
                        HttpUrl next = KuwoApi.safeStreamRedirect(current, response.header("Location"));
                        if (next == null) throw new IOException("拒绝不安全的下载重定向");
                        if (hop >= 3) throw new IOException("下载重定向次数过多");
                        current = next;
                        continue;
                    }
                    if (!response.isSuccessful() || response.body() == null) {
                        throw new IOException("HTTP " + response.code());
                    }
                    long total = response.body().contentLength();
                    // 先回报一次 (0, total)，让界面在首包到达前就能显示总大小
                    if (progress != null) progress.onProgress(0L, total);
                    try (InputStream in = response.body().byteStream();
                         FileOutputStream out = new FileOutputStream(target)) {
                        byte[] buffer = new byte[64 * 1024];
                        int n;
                        while ((n = in.read(buffer)) != -1) {
                            if (isCancelled(cancel)) throw new IOException("已取消");
                            if (n == 0) continue;
                            if (cipher != null) cipher.decrypt(buffer, 0, n, offset);
                            for (int i = 0; i < n && headLen < 4; i++) head[headLen++] = buffer[i];
                            out.write(buffer, 0, n);
                            offset += n;
                            if (progress != null) progress.onProgress(offset, total);
                        }
                        // 写完落盘后再查一次取消与长度一致性，防止取消在收尾阶段漏过。
                        if (isCancelled(cancel)) throw new IOException("已取消");
                        out.getFD().sync();
                    }
                    if (isCancelled(cancel)) throw new IOException("已取消");
                    if (offset <= 0) throw new IOException("下载内容为空");
                    if (total >= 0L && offset != total) {
                        throw new IOException("下载字节数不完整: " + offset + "/" + total);
                    }
                    String outExt = KuwoApi.decryptedExtension(format);
                    if (!hasExpectedAudioHeader(outExt, head, headLen)) {
                        throw new IOException("音频容器校验失败: " + outExt);
                    }
                    return;
                } finally {
                    response.close();
                }
            }
        } catch (RuntimeException e) {
            target.delete();
            if (isCancelled(cancel)) throw new IOException("已取消");
            throw new IOException("下载失败: " + e.getMessage());
        } catch (IOException e) {
            target.delete();
            if (isCancelled(cancel)) throw new IOException("已取消");
            throw e;
        }
    }

    /**
     * 取播放用的本地文件：明文/加密都在 cacheDir/kuwo_stream 下按 rid+品质键缓存；
     * 已有完整且魔数正确的文件直接复用，否则下载（加密则解密）后原子改名。
     */
    public static File resolvePlaybackFile(Context context, long rid, String qualityKey)
            throws IOException {
        return resolvePlaybackFile(context, rid, qualityKey, null);
    }

    /** 同 {@link #resolvePlaybackFile(Context, long, String)}，支持取消控制。 */
    public static File resolvePlaybackFile(Context context, long rid, String qualityKey,
                                          CancelCheck cancel) throws IOException {
        if (context == null) throw new IOException("缺少上下文");
        if (isCancelled(cancel)) throw new IOException("已取消");
        int dot = qualityKey == null ? -1 : qualityKey.lastIndexOf('.');
        if (dot <= 0 || dot == qualityKey.length() - 1) throw new IOException("无效音质: " + qualityKey);
        String ext = KuwoApi.decryptedExtension(qualityKey.substring(dot + 1));
        File dir = new File(context.getCacheDir(), PLAYBACK_CACHE_DIR);
        if (!dir.exists() && !dir.mkdirs() && !dir.isDirectory()) {
            throw new IOException("无法创建播放缓存目录");
        }
        String keyPart = qualityKey.substring(0, dot) + "_" + ext;
        File out = new File(dir, rid + "_" + keyPart);
        if (out.isFile()) {
            if (hasValidAudioFile(out, ext)) {
                if (isCancelled(cancel)) throw new IOException("已取消");
                out.setLastModified(System.currentTimeMillis());
                return out;
            }
            // 已存在的坏缓存直接剔除并报错，交给上层回落明文档（不在同一线程重下大文件）
            out.delete();
            throw new IOException("播放缓存文件校验失败: " + out.getName());
        }
        File part = new File(dir, out.getName() + "." + Thread.currentThread().getId() + ".part");
        try {
            download(rid, qualityKey, part, null, cancel);
            if (isCancelled(cancel)) throw new IOException("已取消");
            if (!part.isFile() || !hasValidAudioFile(part, ext)) {
                throw new IOException("解密播放缓存校验失败");
            }
            // rename 在同目录下原子替换，不预先 delete(out)，避免两步之间被杀留下空窗。
            if (!part.renameTo(out)) throw new IOException("保存播放缓存失败");
        } finally {
            if (part.exists()) part.delete();
        }
        trimPlaybackCache(dir, out);
        return out;
    }

    /** 仅清理播放缓存目录（保留刚写入的 keep 文件，且不碰正在下载的 .part）。 */
    private static void trimPlaybackCache(File dir, File keep) {
        try {
            File[] files = dir.listFiles();
            if (files == null) return;
            Arrays.sort(files, (a, b) -> Long.compare(a.lastModified(), b.lastModified()));
            long total = 0L;
            for (File f : files) {
                if (f.isFile() && !f.getName().endsWith(".part")) total += f.length();
            }
            for (File f : files) {
                if (total <= PLAYBACK_CACHE_LIMIT_BYTES) break;
                if (f.equals(keep) || !f.isFile() || f.getName().endsWith(".part")) continue;
                long len = f.length();
                if (f.delete()) total -= len;
            }
        } catch (Throwable ignored) {
        }
    }
}
