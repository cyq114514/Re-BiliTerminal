package com.RobinNotBad.BiliClient.source.play;

import com.RobinNotBad.BiliClient.source.model.SourceMedia;
import com.RobinNotBad.BiliClient.source.net.UrlGuard;
import com.RobinNotBad.BiliClient.util.Logu;
import com.RobinNotBad.BiliClient.util.MediaMerger;
import com.RobinNotBad.BiliClient.util.HttpTrace;
import com.RobinNotBad.BiliClient.util.HttpTraceInterceptor;
import com.RobinNotBad.BiliClient.util.NetWorkUtil;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import javax.crypto.Cipher;
import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.SecretKeySpec;

import okhttp3.CookieJar;
import okhttp3.HttpUrl;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;

/**
 * 第三方 HLS（m3u8）离线下载器（缓存功能阶段二）。
 *
 * <p><b>做什么</b>：拉 master 播放列表 → 递归到 media 播放列表 → 并发下载分片（带源站请求头）
 * → 按顺序拼接成一个文件。AES-128 分片在这里本地解密；fMP4 的 {@code EXT-X-MAP} init 段
 * 拼在最前面。
 *
 * <p><b>为什么自己写而不复用播放链路</b>：{@link LocalHlsProxy} 是 loopback 流式转发（不落盘），且会话上限 8 条、超限淘汰会中途断流，不能当下载器用。
 * 可以复用的是它背后的 {@link HlsPlaylist#rewrite}（把相对地址绝对化、识别 KEY/MAP）。
 *
 * <p><b>产物容器</b>：普通 TS 分片拼出来的是 MPEG-TS 流；{@code ijkplayer} 按内容探测能正常播，
 * 但系统播放器/相册可能不认。带 {@code EXT-X-MAP} 的 fMP4 拼出来才是真 MP4。
 *
 * <p><b>明确不支持</b>：{@code SAMPLE-AES}（需要设备解密模块）、{@code EXT-X-BYTERANGE}
 * （单文件字节区间）。遇到这些直接返回 {@link #RESULT_UNSUPPORTED}，不做"看似成功"的坏文件。
 */
public final class HlsDownloader {

    public static final int RESULT_OK = 0;
    public static final int RESULT_NETWORK = -1;
    public static final int RESULT_FILE = -2;
    public static final int RESULT_CANCEL = -3;
    public static final int RESULT_UNSUPPORTED = -4;

    /** 进度回调：done/total 为分片数（含 init 段时 total 已计入） */
    public interface Progress {
        void onProgress(int done, int total);
    }

    /** 取消检查：由 DownloadService 的 started 决定，用户点取消/服务停止时退出 */
    public interface Canceller {
        boolean cancelled();
    }

    /**
     * 最近一次失败原因（人话，供 DownloadService 直接上屏）。
     *
     * <p>下载失败现在只有「网络错误/文件错误」两种笼统文案，用户和排查者都看不出是
     * 防盗链 403、返回了 HTML、还是分片全挂。下载是单 worker 串行，用静态字段记录即可。
     */
    private static volatile String lastError = "";

    public static String lastError() {
        return lastError;
    }

    private static void markError(String message) {
        lastError = message == null ? "" : message;
        Logu.w(DOWNLOAD_TAG, lastError);
    }

    private static String hostOf(String url) {
        try {
            HttpUrl parsed = HttpUrl.parse(url);
            return parsed == null ? "?" : parsed.host();
        } catch (Throwable t) {
            return "?";
        }
    }

    /** 4 路并发：源站一般能扛住，再高容易被限速；3 路下一集 200+ 片要几分钟 */
    private static final int PARALLEL = 4;
    private static final int MAX_PLAYLIST_DEPTH = 3;
    private static final int MAX_SEGMENTS = 5000;
    private static final long MAX_SEGMENT_BYTES = 32L * 1024 * 1024;
    private static final int SEGMENT_RETRY = 2;

    /**
     * 懒加载：解析逻辑（{@link #parse}）要在 JVM 单测里能跑，类初始化阶段不能碰 OkHttp/Android 栈。
     */
    private static volatile OkHttpClient client;

    private static OkHttpClient client() {
        if (client == null) {
            synchronized (HlsDownloader.class) {
                if (client == null) {
                    client = NetWorkUtil.setOkHttpSsl(new OkHttpClient.Builder())
                            .cookieJar(CookieJar.NO_COOKIES)
                            .followRedirects(true)
                            .followSslRedirects(true)
                            .retryOnConnectionFailure(true)
                            .connectTimeout(10, TimeUnit.SECONDS)
                            .readTimeout(15, TimeUnit.SECONDS)   //单片刻录 15s 足够；卡住的分片快速失败重试，别拖住整集
                            .dns(new NetWorkUtil.Inet4Selector())
                            .addInterceptor(new HttpTraceInterceptor(HttpTrace.TYPE_THIRD_PARTY))
                            .build();
                }
            }
        }
        return client;
    }

    private HlsDownloader() {
    }

    /**
     * 下载整集。
     *
     * @param media     解析结果（mediaUrl 必须是 m3u8，headers 为源站白名单头）
     * @param target    目标文件（如 video.mp4）
     * @param workDir   分片工作目录（放 seg_*.bin，成功后由调用方删除）
     * @param progress  进度回调，可在任意线程被调用
     * @param canceller 取消检查，可为 null
     */
    public static int download(SourceMedia media, File target, File workDir,
                               Progress progress, Canceller canceller) {
        if (media == null || media.mediaUrl == null || media.mediaUrl.trim().isEmpty()) return RESULT_NETWORK;
        Map<String, String> headers = media.headers;
        Canceller cancel = canceller == null ? () -> false : canceller;

        Playlist playlist = null;
        String url = media.mediaUrl.trim();
        String lastBody = "";
        try {
            // 多级播放列表：master → variant（最多 3 层，够覆盖常见 CDN）
            for (int depth = 0; depth < MAX_PLAYLIST_DEPTH; depth++) {
                String body = fetchText(url, headers);
                lastBody = body == null ? "" : body;
                Playlist parsed = parsePlaylist(body, url);
                if (parsed.unsupported) {
                    markError("该流不支持下载：" + parsed.reason);
                    return RESULT_UNSUPPORTED;
                }
                if (parsed.variantUrl == null) {
                    playlist = parsed;
                    break;
                }
                url = parsed.variantUrl;
            }
        } catch (IOException e) {
            //防盗链最常见的表现就是 403，或 200 + 一张 HTML/JSON 错误页，必须把原因留下来
            markError("拉取播放列表失败：" + e.getMessage() + "（host=" + hostOf(url) + "）");
            return RESULT_NETWORK;
        }
        if (playlist == null || playlist.segments.isEmpty()) {
            //最容易被误判成"网络错误"的一类：源站回了 200，但内容不是 m3u8（防盗链页/错误 JSON）
            String head = lastBody.replace('\n', ' ').replace('\r', ' ');
            if (head.length() > 120) head = head.substring(0, 120) + "…";
            markError((lastBody.contains("#EXTM3U")
                    ? "播放列表里没有可用分片（可能是加密/字节区间格式）"
                    : "返回内容不是 m3u8，疑似被防盗链拦截") + "：" + head);
            return RESULT_NETWORK;
        }
        if (playlist.segments.size() > MAX_SEGMENTS) {
            markError("分片过多：" + playlist.segments.size());
            return RESULT_UNSUPPORTED;
        }
        if (cancel.cancelled()) return RESULT_CANCEL;

        if (!workDir.exists() && !workDir.mkdirs()) return RESULT_FILE;

        String audioUrl = playlist.variantAudioGroup == null ? null
                : playlist.audioGroups.get(playlist.variantAudioGroup);
        Logu.w(DOWNLOAD_TAG, "选定流 bw=" + playlist.variantBandwidth
                + " codecs=" + playlist.variantCodecs
                + " 音频=" + (audioUrl == null ? "内嵌" : "外部播放列表"));

        // 音视频分离：变体只有画面，声音在另一条播放列表里，必须一起下再合并
        if (audioUrl != null) {
            return downloadWithSeparateAudio(playlist, audioUrl, workDir, target, headers, cancel, progress);
        }

        int total = playlist.segments.size() + (playlist.initUrl == null ? 0 : 1);
        AtomicInteger done = new AtomicInteger();
        int initResult = prepareInit(playlist, workDir, headers, cancel, done, total, progress);
        if (initResult != RESULT_OK) return initResult;

        int segResult = downloadSegments(playlist, workDir, headers, cancel, done, total, progress);
        if (segResult != RESULT_OK) return segResult;
        if (cancel.cancelled()) return RESULT_CANCEL;

        int concatResult = concat(playlist, workDir, target, cancel);
        if (concatResult == RESULT_OK) remuxToMp4(target, cancel);
        return concatResult;
    }

    /**
     * 把拼接出来的 MPEG-TS 重新封装成标准 MP4（只换容器，不重编码）。
     *
     * <p>HLS 分片拼出来的是 TS 流，但产物名必须是 {@code video.mp4}（本地列表只认这个名字）。
     * 「TS 装进 .mp4」在部分播放器上音频轨处理不一致（真机反馈：有画面没声音，而文件本身
     * 的 PMT 里 AAC 轨确实存在），所以下载完成后统一 remux 一次，名实相符。
     *
     * <p>fMP4（带 EXT-X-MAP）拼出来本来就是 MP4，检测到不是 TS 直接跳过。失败也保留原文件，
     * 不影响「已经下好了」这个事实。
     */
    private static void remuxToMp4(File file, Canceller cancel) {
        if (!isMpegTs(file)) return;
        File tmp = new File(file.getParentFile(), "remux_tmp.mp4");
        int result;
        try {
            result = MediaMerger.remuxSingle(file, tmp, cancel::cancelled);
        } catch (Throwable t) {
            Logu.w(DOWNLOAD_TAG, "TS→MP4 remux 异常：" + t.getClass().getSimpleName());
            tmp.delete();
            return;
        }
        if (result == MediaMerger.RESULT_OK && tmp.exists() && tmp.length() > 0) {
            if (file.delete() && !tmp.renameTo(file)) {
                Logu.w(DOWNLOAD_TAG, "remux 产物改名失败，保留临时文件：" + tmp.getAbsolutePath());
            }
            Logu.w(DOWNLOAD_TAG, "TS→MP4 remux 完成：" + file.length() + " 字节");
        } else {
            tmp.delete();
            Logu.w(DOWNLOAD_TAG, "TS→MP4 remux 失败（码 " + result + "），保留原 TS 文件");
        }
    }

    /** 是否 MPEG-TS（188 字节同步）：用来判断要不要 remux */
    static boolean isMpegTs(File file) {
        if (file == null || !file.exists() || file.length() < 189) return false;
        try (java.io.FileInputStream in = new java.io.FileInputStream(file)) {
            byte[] head = new byte[189];
            int read = in.read(head);
            return read == 189 && head[0] == 0x47 && head[188] == 0x47;
        } catch (IOException e) {
            return false;
        }
    }

    /** fMP4 的 init 段先落盘（命名 seg_init.bin，与分片一起按序拼接）；已存在则跳过 */
    private static int prepareInit(Playlist playlist, File dir, Map<String, String> headers,
                                   Canceller cancel, AtomicInteger done, int total, Progress progress) {
        if (playlist.initUrl == null) return RESULT_OK;
        if (!dir.exists() && !dir.mkdirs()) return RESULT_FILE;
        File initFile = new File(dir, "seg_init.bin");
        if (initFile.exists() && initFile.length() > 0) {
            if (progress != null) progress.onProgress(done.incrementAndGet(), total);
            return RESULT_OK;
        }
        int result = fetchSegment(playlist.initUrl, playlist.initKey, 0, initFile, headers, cancel);
        if (result == RESULT_OK && progress != null) progress.onProgress(done.incrementAndGet(), total);
        return result;
    }

    /**
     * 音视频分离的 HLS：变体只出画面，声音在独立的音频播放列表里。
     *
     * <p>两条轨各自下分片、各自拼成临时 TS，再用 {@link MediaMerger} remux 成一个 MP4。
     * 合并失败时保留无声视频并提示——整集失败对用户更糟。
     *
     * <p>视频分片仍落在 {@code workDir} 根下（与只下视频时同名），所以换到这条路径也能续传。
     */
    private static int downloadWithSeparateAudio(Playlist video, String audioUrl, File workDir,
                                                 File target, Map<String, String> headers,
                                                 Canceller cancel, Progress progress) {
        Playlist audio;
        try {
            audio = parsePlaylist(fetchText(audioUrl, headers), audioUrl);
        } catch (IOException e) {
            markError("拉取音频播放列表失败：" + e.getMessage());
            return RESULT_NETWORK;
        }
        if (audio.segments.isEmpty()) {
            markError("音频播放列表里没有分片");
            return RESULT_NETWORK;
        }

        File audioDir = new File(workDir, "audio");
        int total = video.segments.size() + (video.initUrl == null ? 0 : 1)
                + audio.segments.size() + (audio.initUrl == null ? 0 : 1);
        AtomicInteger done = new AtomicInteger();

        int result = prepareInit(video, workDir, headers, cancel, done, total, progress);
        if (result != RESULT_OK) return result;
        result = downloadSegments(video, workDir, headers, cancel, done, total, progress);
        if (result != RESULT_OK) return result;
        result = prepareInit(audio, audioDir, headers, cancel, done, total, progress);
        if (result != RESULT_OK) return result;
        result = downloadSegments(audio, audioDir, headers, cancel, done, total, progress);
        if (result != RESULT_OK) return result;
        if (cancel.cancelled()) return RESULT_CANCEL;

        File videoTs = new File(workDir, "video_tmp.ts");
        File audioTs = new File(workDir, "audio_tmp.ts");
        result = concat(video, workDir, videoTs, cancel);
        if (result != RESULT_OK) return result;
        result = concat(audio, audioDir, audioTs, cancel);
        if (result != RESULT_OK) return result;

        int merged = MediaMerger.mergeAv(videoTs, audioTs, target, null, cancel::cancelled);
        if (merged == MediaMerger.RESULT_OK) {
            videoTs.delete();
            audioTs.delete();
            Logu.w(DOWNLOAD_TAG, "音视频已合并：" + target.length() + " 字节");
            remuxToMp4(target, cancel);
            return RESULT_OK;
        }
        //合并失败：保留画面（无声），至少能看；音频临时文件删掉
        markError("音频合并失败（码 " + merged + "），已保存无声视频");
        if (target.exists()) target.delete();
        boolean renamed = videoTs.renameTo(target);
        audioTs.delete();
        return renamed ? RESULT_OK : RESULT_FILE;
    }

    /** 并发下载分片；已存在的分片直接跳过（断点续传粒度 = 分片） */
    private static int downloadSegments(Playlist playlist, File workDir, Map<String, String> headers,
                                        Canceller cancel, AtomicInteger done, int total, Progress progress) {
        AtomicInteger cursor = new AtomicInteger();
        AtomicInteger failure = new AtomicInteger(RESULT_OK);
        int threads = Math.min(PARALLEL, Math.max(1, playlist.segments.size()));
        // 加密路径保留现有填充兼容性，限制为一个缓冲解密作业；明文仍可并行流式下载。
        for (Key key : playlist.keys) {
            if (key != null && key.aes128) {
                threads = 1;
                break;
            }
        }
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        try {
            for (int i = 0; i < threads; i++) {
                pool.execute(() -> {
                    while (!cancel.cancelled() && failure.get() == RESULT_OK) {
                        int index = cursor.getAndIncrement();
                        if (index >= playlist.segments.size()) return;
                        File file = segmentFile(workDir, index);
                        if (file.exists() && file.length() > 0) {
                            if (progress != null) progress.onProgress(done.incrementAndGet(), total);
                            continue;
                        }
                        int result = fetchSegment(playlist.segments.get(index),
                                playlist.keys.get(index), index, file, headers, cancel);
                        if (result != RESULT_OK) {
                            failure.compareAndSet(RESULT_OK, result);
                            return;
                        }
                        if (progress != null) progress.onProgress(done.incrementAndGet(), total);
                    }
                });
            }
        } finally {
            pool.shutdown();
            try {
                //必须等所有分片线程真正结束再返回：原来固定 await 60s，超时后线程还在下载，
                //调用方已经开始拼接 → 缺片 → 报「下载失败，文件错误」（2026-11-29 真机反复出现，
                //重发一次又能续传下完，正是这个时序造成的假失败）。
                while (!pool.awaitTermination(2, TimeUnit.SECONDS)) {
                    if (cancel.cancelled()) {
                        pool.shutdownNow();
                        break;
                    }
                }
            } catch (InterruptedException e) {
                pool.shutdownNow();
                Thread.currentThread().interrupt();
            }
        }
        if (cancel.cancelled()) return RESULT_CANCEL;
        return failure.get();
    }

    /** 顺序拼接：init（若有）+ 所有分片 → target；先写 target.part 再改名，避免半成品被本地列表当成品 */
    private static int concat(Playlist playlist, File workDir, File target, Canceller cancel) {
        File part = new File(target.getParentFile(), target.getName() + ".part");
        FileOutputStream out = null;
        try {
            if (target.exists() && !target.delete()) return RESULT_FILE;
            out = new FileOutputStream(part, false);
            if (playlist.initUrl != null) {
                File init = new File(workDir, "seg_init.bin");
                if (init.exists() && !copy(init, out, cancel)) return RESULT_CANCEL;
            }
            for (int i = 0; i < playlist.segments.size(); i++) {
                if (cancel.cancelled()) return RESULT_CANCEL;
                File file = segmentFile(workDir, i);
                if (!file.exists() || !copy(file, out, cancel)) {
                    //缺片属于「没下完」，不是磁盘错误：报网络错误让用户重试，重试只会补缺的那几片
                    markError("分片未下载完（第 " + (i + 1) + "/" + playlist.segments.size()
                            + " 片缺失），重试可续传");
                    return RESULT_NETWORK;
                }
            }
            out.flush();
            out.close();
            out = null;
            return part.renameTo(target) ? RESULT_OK : RESULT_FILE;
        } catch (IOException e) {
            Logu.e(DOWNLOAD_TAG, "拼接失败：" + e.getMessage());
            return RESULT_FILE;
        } finally {
            if (out != null) {
                try {
                    out.close();
                } catch (IOException ignored) {
                }
            }
        }
    }

    private static boolean copy(File source, FileOutputStream out, Canceller cancel) throws IOException {
        try (java.io.FileInputStream in = new java.io.FileInputStream(source)) {
            byte[] buffer = new byte[64 * 1024];
            int len;
            while ((len = in.read(buffer)) != -1) {
                if (cancel.cancelled()) return false;
                out.write(buffer, 0, len);
            }
        }
        return true;
    }

    private static File segmentFile(File workDir, int index) {
        return new File(workDir, String.format(Locale.US, "seg_%05d.bin", index));
    }

    /** 拉一片（含解密）并校验长度；失败按 {@link #SEGMENT_RETRY} 重试 */
    private static int fetchSegment(String url, Key key, int seq, File target,
                                    Map<String, String> headers, Canceller cancel) {
        int last = RESULT_NETWORK;
        for (int attempt = 0; attempt <= SEGMENT_RETRY; attempt++) {
            if (cancel.cancelled()) return RESULT_CANCEL;
            File partial = new File(target.getParentFile(), target.getName() + ".part");
            try {
                if (key != null && key.aes128) {
                    byte[] data = fetchBytes(url, headers, MAX_SEGMENT_BYTES);
                    if (data.length == 0) continue;
                    if (cancel.cancelled()) return RESULT_CANCEL;
                    data = decrypt(data, key, seq, headers);
                    if (data == null) return RESULT_UNSUPPORTED;
                    try (FileOutputStream out = new FileOutputStream(partial, false)) {
                        out.write(data);
                    }
                } else {
                    try (Response response = openResponse(url, headers);
                         FileOutputStream out = new FileOutputStream(partial, false)) {
                        long transferred = HlsPayload.copy(HlsPayload.bounded(response.body(),
                                MAX_SEGMENT_BYTES), out, cancel::cancelled, false);
                        if (transferred == 0) continue;
                    }
                }
                if (cancel.cancelled()) return RESULT_CANCEL;
                return partial.renameTo(target) ? RESULT_OK : RESULT_FILE;
            } catch (IOException e) {
                if (cancel.cancelled()) return RESULT_CANCEL;
                last = RESULT_NETWORK;
                if (attempt == SEGMENT_RETRY) {
                    markError("分片下载失败：host=" + hostOf(url) + " " + e.getMessage());
                }
            } catch (Throwable t) {
                // 解密/写盘异常不该无限重试
                Logu.e(DOWNLOAD_TAG, "分片处理失败：" + t.getClass().getSimpleName());
                markError("分片处理失败：" + t.getClass().getSimpleName());
                return RESULT_UNSUPPORTED;
            } finally {
                partial.delete();
            }
        }
        return last;
    }

    private static byte[] decrypt(byte[] data, Key key, int seq, Map<String, String> headers) {
        byte[] keyBytes = fetchKey(key.uri, headers);
        if (keyBytes == null || keyBytes.length != 16) return null;
        byte[] iv = key.iv != null ? key.iv : sequenceIv(seq);
        return decryptWithKey(data, keyBytes, iv);
    }

    /**
     * 纯解密逻辑（包可见，供 JVM 单测直接断言）。
     *
     * <p>先按标准 PKCS7（对 AES 而言等价于 PKCS5）解；部分源用零填充/非标准填充，
     * 失败再按 {@code NoPadding} 手动去填充——这条兜底是「文件大小对但播不出来」的最后一道防线。
     */
    static byte[] decryptWithKey(byte[] data, byte[] keyBytes, byte[] iv) {
        if (data == null || keyBytes == null || keyBytes.length != 16 || iv == null || iv.length != 16)
            return null;
        try {
            Cipher cipher = Cipher.getInstance("AES/CBC/PKCS5Padding");
            cipher.init(Cipher.DECRYPT_MODE, new SecretKeySpec(keyBytes, "AES"), new IvParameterSpec(iv));
            return cipher.doFinal(data);
        } catch (Throwable ignored) {
        }
        try {
            Cipher cipher = Cipher.getInstance("AES/CBC/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, new SecretKeySpec(keyBytes, "AES"), new IvParameterSpec(iv));
            byte[] plain = cipher.doFinal(data);
            int end = plain.length;
            if (end == 0) return plain;
            int pad = plain[end - 1] & 0xFF;
            if (pad > 0 && pad <= 16 && end >= pad) end -= pad;
            byte[] trimmed = new byte[end];
            System.arraycopy(plain, 0, trimmed, 0, end);
            return trimmed;
        } catch (Throwable t) {
            Logu.e(DOWNLOAD_TAG, "AES 解密失败：" + t.getClass().getSimpleName());
            return null;
        }
    }

    /** HLS 规范：EXT-X-KEY 未给 IV 时，用媒体序列号（分片序号）作为 16 字节大端 IV */
    static byte[] sequenceIv(int seq) {
        byte[] iv = new byte[16];
        long value = seq;
        for (int i = 15; i >= 8; i--) {
            iv[i] = (byte) (value & 0xFF);
            value >>= 8;
        }
        return iv;
    }

    private static final Map<String, byte[]> KEY_CACHE = new HashMap<>();

    private static byte[] fetchKey(String uri, Map<String, String> headers) {
        if (uri == null || uri.isEmpty()) return null;
        synchronized (KEY_CACHE) {
            byte[] cached = KEY_CACHE.get(uri);
            if (cached != null) return cached;
        }
        try {
            byte[] key = fetchBytes(uri, headers, 16);
            if (key.length != 16) return null;
            synchronized (KEY_CACHE) {
                KEY_CACHE.put(uri, key);
            }
            return key;
        } catch (IOException e) {
            Logu.w(DOWNLOAD_TAG, "拉取 AES key 失败：" + e.getMessage());
            return null;
        }
    }

    private static String fetchText(String url, Map<String, String> headers) throws IOException {
        return new String(fetchBytes(url, headers, HlsPayload.MAX_PLAYLIST), StandardCharsets.UTF_8);
    }

    private static byte[] fetchBytes(String url, Map<String, String> headers, long limit) throws IOException {
        try (Response response = openResponse(url, headers)) {
            return HlsPayload.readSmall(HlsPayload.bounded(response.body(), limit));
        }
    }

    private static Response openResponse(String url, Map<String, String> headers) throws IOException {
        String reject = UrlGuard.check(url);
        if (reject != null) throw new IOException("地址被安全检查拒绝：" + reject);
        Request.Builder builder;
        try {
            builder = new Request.Builder().url(url);
        } catch (Throwable t) {
            //URL 里带未编码字符等：OkHttp 抛的是 IllegalArgumentException，不转成 IOException 会一路冒到 worker
            throw new IOException("地址无法解析：" + t.getClass().getSimpleName());
        }
        if (headers != null) {
            for (Map.Entry<String, String> entry : headers.entrySet()) {
                if (entry.getKey() != null && entry.getValue() != null)
                    builder.header(entry.getKey(), entry.getValue());
            }
        }
        Response response = null;
        try {
            response = client().newCall(builder.build()).execute();
            ResponseBody body = response.body();
            if (!response.isSuccessful()) {
                //403/404 的响应体往往就是"哪里不对"的唯一线索（防盗链页/JSON 错误）
                String snippet = "";
                try {
                    if (body != null) {
                        byte[] prefix = new byte[80];
                        int count = body.byteStream().read(prefix);
                        if (count > 0) snippet = new String(prefix, 0, count, StandardCharsets.UTF_8);
                    }
                } catch (Throwable ignored) {
                }
                if (snippet.length() > 80) snippet = snippet.substring(0, 80) + "…";
                snippet = snippet.replace('\n', ' ').replace('\r', ' ');
                throw new IOException("HTTP " + response.code()
                        + (snippet.isEmpty() ? "" : " body=" + snippet));
            }
            if (body == null) throw new IOException("空响应体");
            Response ready = response;
            response = null; // 交由调用方的 try-with-resources 关闭。
            return ready;
        } catch (IOException e) {
            throw e;
        } catch (Throwable t) {
            throw new IOException(t.getClass().getSimpleName()
                    + (t.getMessage() == null ? "" : "：" + t.getMessage()));
        } finally {
            if (response != null) response.close();
        }
    }

    // ==================== 播放列表解析（纯逻辑，单测覆盖） ====================

    private static final String DOWNLOAD_TAG = "hls-download";

    static final class Key {
        String uri;
        byte[] iv;
        boolean aes128;
    }

    static final class Playlist {
        /** 非空表示这是 master 播放列表，需要再拉这一层 */
        String variantUrl;
        /** 所选变体的 CODECS（判断音频是否内嵌） */
        String variantCodecs;
        /** 所选变体依赖的外部音频组 ID（AUDIO="..."），null 表示音频内嵌在分片里 */
        String variantAudioGroup;
        /** 音频组 GROUP-ID → 播放列表地址（EXT-X-MEDIA TYPE=AUDIO 的 URI，已绝对化） */
        final Map<String, String> audioGroups = new java.util.LinkedHashMap<>();
        /** 所选变体的带宽，仅用于日志 */
        long variantBandwidth;
        final List<String> segments = new ArrayList<>();
        /** 与 segments 一一对应的 key（无加密为 null） */
        final List<Key> keys = new ArrayList<>();
        Key initKey;
        String initUrl;
        boolean unsupported;
        String reason;
    }

    /**
     * 先绝对化再解析。
     *
     * <p>m3u8 里的分片普遍是相对路径（{@code 0000000.ts}），直接当 URL 会被 {@link UrlGuard}
     * 判非法而整条丢掉，表现出来就是「播放列表里没有可用分片」——2026-11-29 真机日志踩过这个坑。
     * {@link HlsPlaylist#rewrite} 会把分片行与 {@code URI="..."}（KEY/MAP）都按播放列表地址补全，
     * sink 原样返回即可（不换成本地代理地址）。
     */
    static Playlist parsePlaylist(String body, String baseUrl) {
        if (body == null) return parse(null);
        String absolute = body;
        try {
            String rewritten = HlsPlaylist.rewrite(body, baseUrl, url -> url);
            if (rewritten != null) absolute = rewritten;
        } catch (Throwable t) {
            Logu.w(DOWNLOAD_TAG, "播放列表地址补全失败，按原文解析：" + t.getClass().getSimpleName());
        }
        return parse(absolute);
    }

    /**
     * 解析 m3u8 文本（分片地址须已是绝对地址，见 {@link #parsePlaylist}）。
     *
     * <p>拿不到绝对地址（被 {@link UrlGuard} 判非法）的行会被忽略，避免把非法地址当真去下。
     */
    static Playlist parse(String body) {
        Playlist playlist = new Playlist();
        if (body == null) return playlist;
        Key current = null;
        long bestScore = -1;
        long bestBandwidth = -1;
        long pendingBandwidth = -1;
        String pendingCodecs = null;
        String pendingAudioGroup = null;
        boolean pendingVariant = false;

        for (String raw : body.split("\n", -1)) {
            String line = raw.endsWith("\r") ? raw.substring(0, raw.length() - 1) : raw;
            String trimmed = line.trim();
            if (trimmed.isEmpty()) continue;

            if (trimmed.startsWith("#EXT-X-MEDIA")) {
                //HLS 允许音视频分离：变体只出画面，声音在独立的音频播放列表里。
                //只下变体会「有画面没声音」，所以先把音频组登记下来（URI 已被 rewrite 绝对化）。
                String type = attr(trimmed, "TYPE");
                String groupId = attr(trimmed, "GROUP-ID");
                String uri = attr(trimmed, "URI");
                if ("AUDIO".equalsIgnoreCase(type) && groupId != null && uri != null
                        && UrlGuard.check(uri) == null) {
                    boolean isDefault = "YES".equalsIgnoreCase(attr(trimmed, "DEFAULT"));
                    if (isDefault || !playlist.audioGroups.containsKey(groupId))
                        playlist.audioGroups.put(groupId, uri);
                }
                continue;
            }
            if (trimmed.startsWith("#EXT-X-STREAM-INF")) {
                pendingVariant = true;
                pendingBandwidth = attrLong(trimmed, "BANDWIDTH", -1);
                pendingCodecs = attr(trimmed, "CODECS");
                pendingAudioGroup = attr(trimmed, "AUDIO");
                continue;
            }
            if (trimmed.startsWith("#EXT-X-KEY")) {
                String method = attr(trimmed, "METHOD");
                if (method == null || "NONE".equalsIgnoreCase(method)) {
                    current = null;
                } else if ("SAMPLE-AES".equalsIgnoreCase(method)
                        || "SAMPLE-AES-CTR".equalsIgnoreCase(method)) {
                    playlist.unsupported = true;
                    playlist.reason = "SAMPLE-AES";
                    return playlist;
                } else {
                    Key key = new Key();
                    key.uri = attr(trimmed, "URI");
                    key.iv = parseIv(attr(trimmed, "IV"));
                    key.aes128 = "AES-128".equalsIgnoreCase(method);
                    if (!key.aes128) {
                        //非 AES-128 的已知方法只有 NONE/SAMPLE-AES，其余按不支持处理
                        playlist.unsupported = true;
                        playlist.reason = "METHOD=" + method;
                        return playlist;
                    }
                    current = key;
                }
                continue;
            }
            if (trimmed.startsWith("#EXT-X-MAP")) {
                playlist.initUrl = attr(trimmed, "URI");
                playlist.initKey = current;
                continue;
            }
            if (trimmed.startsWith("#EXT-X-BYTERANGE")) {
                playlist.unsupported = true;
                playlist.reason = "EXT-X-BYTERANGE";
                return playlist;
            }
            if (trimmed.startsWith("#")) continue;   // 其它标签（EXTINF/ENDLIST…）与本下载器无关

            if (pendingVariant) {
                //选流优先级：自带音频（CODECS 含音频编码）> 能配到独立音频组 > 码率高。
                //只按带宽挑会在「高码率纯视频 + 独立音频组」的站上得到无声视频。
                boolean selfAudio = hasAudioCodec(pendingCodecs);
                boolean hasGroup = pendingAudioGroup != null
                        && playlist.audioGroups.containsKey(pendingAudioGroup);
                long score = (selfAudio ? 2 : 0) + (hasGroup ? 1 : 0);
                if (score > bestScore || (score == bestScore && pendingBandwidth > bestBandwidth)) {
                    bestScore = score;
                    bestBandwidth = pendingBandwidth;
                    playlist.variantUrl = trimmed;
                    playlist.variantCodecs = pendingCodecs;
                    playlist.variantAudioGroup = hasGroup ? pendingAudioGroup : null;
                    playlist.variantBandwidth = pendingBandwidth;
                }
                pendingVariant = false;
                continue;
            }
            if (UrlGuard.check(trimmed) != null) continue;
            playlist.segments.add(trimmed);
            playlist.keys.add(current);
        }
        //EXT-X-MAP 常写在第一个 EXT-X-KEY 之前（fMP4 的 init 段与首个分片同时加密）：
        //这种情况下 init 用首个分片的 key 解密，否则密文 init + 明文分片拼出来的文件播不了
        if (playlist.initUrl != null && playlist.initKey == null && !playlist.keys.isEmpty()) {
            playlist.initKey = playlist.keys.get(0);
        }
        return playlist;
    }

    private static String attr(String line, String name) {
        int index = line.toUpperCase(Locale.ROOT).indexOf(name.toUpperCase(Locale.ROOT) + "=");
        if (index < 0) return null;
        int start = index + name.length() + 1;
        if (start >= line.length()) return null;
        if (line.charAt(start) == '"') {
            int end = line.indexOf('"', start + 1);
            return end <= start ? null : line.substring(start + 1, end);
        }
        int end = line.indexOf(',', start);
        if (end < 0) end = line.length();
        return line.substring(start, end).trim();
    }

    /** CODECS 里是否带音频编码（mp4a/ac-3/ec-3/opus/flac/mp3）：带了说明音频内嵌在分片里 */
    private static boolean hasAudioCodec(String codecs) {
        if (codecs == null || codecs.isEmpty()) return false;
        String lower = codecs.toLowerCase(Locale.ROOT);
        return lower.contains("mp4a") || lower.contains("ac-3") || lower.contains("ec-3")
                || lower.contains("opus") || lower.contains("flac") || lower.contains("mp3");
    }

    private static long attrLong(String line, String name, long fallback) {
        String value = attr(line, name);
        if (value == null) return fallback;
        try {
            return Long.parseLong(value.trim());
        } catch (NumberFormatException e) {
            return fallback;
        }
    }

    private static byte[] parseIv(String raw) {
        if (raw == null) return null;
        String value = raw.trim();
        if (value.toLowerCase(Locale.ROOT).startsWith("0x")) value = value.substring(2);
        if (value.isEmpty() || value.length() > 32) return null;
        byte[] iv = new byte[16];
        int offset = 16 - value.length() / 2;
        for (int i = 0; i < value.length(); i += 2) {
            int high = Character.digit(value.charAt(i), 16);
            int low = Character.digit(value.charAt(i + 1), 16);
            if (high < 0 || low < 0) return null;
            iv[offset + i / 2] = (byte) ((high << 4) | low);
        }
        return iv;
    }
}
