package com.RobinNotBad.BiliClient.util;

import android.app.Activity;
import android.content.Context;
import android.os.Environment;
import android.os.SystemClock;

import com.RobinNotBad.BiliClient.model.HiwearAnnouncement;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.FilterOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import okhttp3.Authenticator;
import okhttp3.Call;
import okhttp3.CookieJar;
import okhttp3.HttpUrl;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;

/**
 * 下载公告附件到设备。
 *
 * <p>安全边界（吸收自上游实现）：
 * <ul>
 *   <li><b>附件白名单</b>：HiWear 楼层附件只认
 *       {@code https://bbs.hiwear.net:443/attachments/<id>}（可带 XenForo 文件名 slug），
 *       拒绝缩略图兜底、站外地址、userinfo / fragment；重定向最多 4 次且只能留在同一附件路径。
 *       正文提取出的宽链接（网盘、GitHub/Gitee 等）保持支持，但只用不带任何 Cookie 的匿名连接。</li>
 *   <li><b>体量与类型</b>：单文件上限 128MiB，校验 Content-Length / 预期大小 / 魔数（APK、PDF、常见图片），
 *       拒绝 text/html、multipart 等伪装成附件的响应。</li>
 *   <li><b>不重试</b>：每条连接只发一次；503/408 在网络拦截器直接失败，不跟随 OkHttp 自动重试。</li>
 *   <li><b>单飞行</b>：同一时间只允许一个附件下载任务，取消放到专门的工作线程，避免在 UI 线程关 TLS。</li>
 * </ul>
 *
 * <p>下载过程按 200ms 节流回调进度与速度（测速交给 {@link DownloadSpeedMeter}），
 * 返回的 {@link Task} 可随时 {@link Task#cancel()}：取消会中断 HTTP 请求并删掉 .part 临时文件。
 * 文件保存到公共「下载/Re-BiliTerminal/公告附件/」，公共目录不可写时退回应用外部下载目录。
 */
public final class HiwearAttachmentDownloader {
    public static final String DOWNLOAD_SUBDIR = "公告附件";
    /** 单个附件大小上限（与上游一致）。 */
    public static final long MAX_BYTES = 128L * 1024 * 1024;
    /** 进度回调最小间隔：读循环每几十毫秒就产出一块，全部抛给主线程会把界面刷爆 */
    static final long PROGRESS_INTERVAL_MS = 200L;
    private static final int REDIRECT_LIMIT = 4;
    private static final String HOST = "bbs.hiwear.net";
    private static final Executor CANCEL_IO = new ThreadPoolExecutor(
            0, 1, 20, TimeUnit.SECONDS, new ArrayBlockingQueue<>(4));
    private static final AtomicBoolean DOWNLOAD_IN_FLIGHT = new AtomicBoolean(false);

    public interface Callback {
        /**
         * 下载进度回调（切回主线程）。
         *
         * @param downloaded 已下载字节数
         * @param total      总字节数；服务端没给 Content-Length 时为 -1
         * @param speedText  估算速度文案，如「1.2 MB/s」；刚起步或停滞时为「--」
         */
        void onProgress(long downloaded, long total, String speedText);

        void onSuccess(File file);

        void onFailure(String message);

        /** 用户主动取消：不提示失败，也不保留半截文件。 */
        void onCancelled();
    }

    /** 一次下载任务的句柄，可随时取消。 */
    public static final class Task {
        private final AtomicBoolean cancelled = new AtomicBoolean(false);
        private volatile Call call;

        void attach(Call call) {
            this.call = call;
        }

        public void cancel() {
            if (cancelled.compareAndSet(false, true)) {
                final Call running = call;
                if (running != null) {
                    // 关闭底层 TLS/socket 可能阻塞：交给单线程取消队列，不占用调用方（通常是 UI）线程
                    try {
                        CANCEL_IO.execute(running::cancel);
                    } catch (RejectedExecutionException ignored) {
                        // 取消标记已经置位，读循环也会尽快退出
                    }
                }
            }
        }

        public boolean isCancelled() {
            return cancelled.get();
        }
    }

    /** 取消下载时抛出，用来和真实网络错误区分：前者只回「已取消」，不弹失败提示。 */
    static final class CancelledException extends IOException {
        CancelledException() {
            super("已取消");
        }
    }

    /** 进度回调出口，由 {@link #download} 包一层切主线程；为 null 表示不需要进度。 */
    interface ProgressSink {
        void onProgress(long downloaded, long total, String speedText);
    }

    private static final String USER_AGENT = "Mozilla/5.0 (Linux; Android 12) BiliTerminal";
    private static volatile OkHttpClient client;

    private HiwearAttachmentDownloader() {
    }

    /** 是否已具备写入公共下载目录所需的存储权限。 */
    public static boolean hasStoragePermission() {
        return FileUtil.checkStoragePermission();
    }

    /**
     * 判断 URL 是否为某条 HiWear 楼层附件的规范地址：
     * {@code https://bbs.hiwear.net:443/attachments/<id>} 或带 XenForo 文件名的
     * {@code /attachments/<name>.<id>}；拒绝编码分隔符、userinfo、fragment 与非 443 端口。
     */
    public static boolean permittedAttachmentUrl(HttpUrl url, String id) {
        if (url == null || id == null || !id.matches("[1-9][0-9]{0,18}")) return false;
        if (!url.isHttps() || url.port() != 443 || !HOST.equals(url.host())
                || !url.username().isEmpty() || !url.password().isEmpty() || url.fragment() != null) {
            return false;
        }
        List<String> path = url.pathSegments();
        boolean shape = path.size() == 2 || (path.size() == 3 && path.get(2).isEmpty());
        if (!shape || !"attachments".equals(path.get(0))) return false;
        String leaf = path.get(1);
        if (id.equals(leaf)) return true;
        // 支持 XenForo 的「中文文件名.附件id」形式；不允许再出现路径分隔符或额外身份
        return leaf.endsWith("." + id) && leaf.length() <= 240
                && leaf.matches("[\\p{L}\\p{N}._~-]+");
    }

    /** 解析附件实际下载地址并按类型做白名单校验；不合法时抛出带说明的 IOException。 */
    static String resolveDownloadUrl(HiwearAnnouncement.Attachment attachment) throws IOException {
        if (attachment == null) throw new IOException("附件信息无效");
        if (attachment.isLink) {
            String raw = attachment.url == null ? "" : attachment.url.trim();
            if (raw.isEmpty()) throw new IOException("该链接没有可用的下载地址");
            HttpUrl parsed = HttpUrl.parse(raw);
            if (parsed == null || !(parsed.isHttps() || "http".equals(parsed.scheme()))) {
                throw new IOException("仅支持 http/https 下载链接");
            }
            if (!parsed.username().isEmpty() || !parsed.password().isEmpty()) {
                throw new IOException("下载链接包含不安全的用户信息，已拒绝");
            }
            if (!HiwearAnnouncementParser.looksDownloadable(raw)) {
                throw new IOException("不支持此下载来源");
            }
            return raw;
        }
        String id = attachment.id == null ? "" : attachment.id.trim();
        if (!id.matches("[1-9][0-9]{0,18}")) throw new IOException("附件信息无效");
        if (attachment.size < 0 || attachment.size > MAX_BYTES) {
            throw new IOException("附件超过大小上限（128 MB），已拒绝下载");
        }
        String raw = attachment.url == null ? "" : attachment.url.trim();
        if (!raw.isEmpty()) {
            HttpUrl parsed = HttpUrl.parse(raw);
            if (permittedAttachmentUrl(parsed, id)) return raw;
        }
        // 接口没给地址或地址不合规时，退回按 id 拼出的唯一规范地址
        String canonical = "https://bbs.hiwear.net/attachments/" + id + "/";
        if (!permittedAttachmentUrl(HttpUrl.parse(canonical), id)) {
            throw new IOException("不支持的附件地址");
        }
        return canonical;
    }

    /**
     * 在后台线程下载附件；进度/结果回调切回 Activity 所在线程。
     * 调用前请确认 {@link #hasStoragePermission()}。
     *
     * @return 可取消的任务句柄
     */
    public static Task download(final Activity activity, final HiwearAnnouncement.Attachment attachment,
                                final Callback callback) {
        final Task task = new Task();
        if (activity == null || attachment == null) return task;
        final String url;
        try {
            url = resolveDownloadUrl(attachment);
        } catch (IOException e) {
            notifyFailure(activity, callback, e.getMessage() == null ? "该附件没有可用的下载地址" : e.getMessage());
            return task;
        }
        if (!DOWNLOAD_IN_FLIGHT.compareAndSet(false, true)) {
            notifyFailure(activity, callback, "已有附件正在下载，请先取消或等待完成");
            return task;
        }
        final boolean publicLink = attachment.isLink;
        final long expectedBytes = publicLink ? 0L : Math.max(0L, attachment.size);
        final String expectedMime = publicLink ? "" : (attachment.mimeType == null ? "" : attachment.mimeType);
        String rawName = attachment.displayName();
        final String fileName = normalizeFileName(sanitizeFileName(rawName));
        CenterThreadPool.run(() -> {
            try {
                File saved = downloadToFileInternal(activity, url, fileName, expectedBytes, expectedMime,
                        publicLink, task,
                        (downloaded, total, speedText) ->
                                notifyProgress(activity, callback, downloaded, total, speedText));
                if (task.isCancelled()) {
                    //取消刚好落在重命名成功之后：别把用户已经放弃的文件当成功交付
                    //noinspection ResultOfMethodCallIgnored
                    saved.delete();
                    notifyCancelled(activity, callback);
                    return;
                }
                notifySuccess(activity, callback, saved);
            } catch (CancelledException e) {
                notifyCancelled(activity, callback);
            } catch (IOException e) {
                Logu.e("announcement", "附件下载失败：" + e);
                String message = e.getMessage();
                if (message == null || message.isEmpty()) message = "附件下载失败，请检查网络";
                notifyFailure(activity, callback, message);
            } catch (Exception e) {
                Logu.e("announcement", "附件下载异常：" + e);
                notifyFailure(activity, callback, "附件下载失败，请检查网络");
            } finally {
                DOWNLOAD_IN_FLIGHT.set(false);
            }
        });
        return task;
    }

    private static void notifyProgress(final Activity activity, final Callback callback,
                                       final long downloaded, final long total, final String speedText) {
        activity.runOnUiThread(() -> {
            if (activity.isFinishing() || activity.isDestroyed()) return;
            if (callback != null) callback.onProgress(downloaded, total, speedText);
        });
    }

    private static void notifySuccess(final Activity activity, final Callback callback, final File file) {
        activity.runOnUiThread(() -> {
            if (activity.isFinishing() || activity.isDestroyed()) return;
            if (callback != null) callback.onSuccess(file);
        });
    }

    private static void notifyFailure(final Activity activity, final Callback callback, final String message) {
        activity.runOnUiThread(() -> {
            if (activity.isFinishing() || activity.isDestroyed()) return;
            if (callback != null) callback.onFailure(message);
        });
    }

    private static void notifyCancelled(final Activity activity, final Callback callback) {
        activity.runOnUiThread(() -> {
            if (activity.isFinishing() || activity.isDestroyed()) return;
            if (callback != null) callback.onCancelled();
        });
    }

    /** 测试 / 旧调用入口：按匿名公开链接规则下载指定地址。 */
    static File downloadToFile(Context context, String url, String fileName, Task task, ProgressSink sink)
            throws IOException {
        return downloadToFileInternal(context, url, normalizeFileName(sanitizeFileName(fileName)),
                0L, "", true, task, sink);
    }

    /**
     * 实际发起请求并落盘，调用方在后台线程执行；task / sink 可为 null。
     *
     * @param expectedBytes 附件接口声明的大小，0 表示未知（公开链接）
     * @param expectedMime  附件接口声明的 MIME，空表示未知
     * @param publicLink    true 表示正文宽链接：匿名连接，不做论坛附件路径白名单，但仍受大小/类型/重定向约束
     */
    static File downloadToFileInternal(Context context, String url, String fileName,
                                       long expectedBytes, String expectedMime, boolean publicLink,
                                       Task task, ProgressSink sink) throws IOException {
        if (task != null && task.isCancelled()) throw new CancelledException();
        HttpUrl parsed = HttpUrl.parse(url == null ? "" : url.trim());
        if (parsed == null
                || (!"http".equals(parsed.scheme()) && !"https".equals(parsed.scheme()))) {
            throw new IOException("仅支持 http/https 下载链接");
        }
        if (expectedBytes < 0 || expectedBytes > MAX_BYTES) {
            throw new IOException("附件超过大小上限（128 MB），已拒绝下载");
        }
        String attachmentId = "";
        if (!publicLink) {
            attachmentId = parseAttachmentId(parsed);
            if (!permittedAttachmentUrl(parsed, attachmentId)) {
                throw new IOException("不支持的附件地址");
            }
            if (!"https".equals(parsed.scheme())) throw new IOException("不支持的附件地址");
        } else {
            if (!HiwearAnnouncementParser.looksDownloadable(parsed.toString())) {
                throw new IOException("不支持此下载来源");
            }
            if (!parsed.username().isEmpty() || !parsed.password().isEmpty()) {
                throw new IOException("下载链接包含不安全的用户信息，已拒绝");
            }
        }

        Request request = new Request.Builder()
                .url(parsed)
                .header("Accept", "*/*")
                .header("Accept-Encoding", "identity")
                .header("User-Agent", USER_AGENT)
                .header("Referer", "https://bbs.hiwear.net/")
                .build();
        File part = null;
        boolean saved = false;
        try (Response response = executeWithRedirects(request, attachmentId, publicLink, task)) {
            int code = response.code();
            if (code == 401 || code == 403) {
                if (publicLink) throw new IOException("下载被拒绝（HTTP " + code + "）");
                String hint = HiwearAuth.isLoggedIn()
                        ? "下载被拒绝（HTTP " + code + "），HiWear 登录可能已失效，请到公告页重新登录"
                        : "该附件需要登录 HiWear 才能下载，请先在公告页登录";
                throw new IOException(hint);
            }
            if (code != 200) {
                throw new IOException("附件下载失败（HTTP " + code + "）");
            }
            String encoding = response.header("Content-Encoding", "identity");
            if (encoding != null && !encoding.trim().isEmpty()
                    && !"identity".equalsIgnoreCase(encoding.trim())) {
                throw new IOException("附件响应使用了不支持的压缩编码");
            }
            ResponseBody body = response.body();
            if (body == null) throw new IOException("附件下载失败：没有响应内容");
            long declared = body.contentLength();
            if (declared == 0) throw new IOException("附件内容为空");
            if (declared > MAX_BYTES) throw new IOException("附件超过大小上限（128 MB），已拒绝下载");
            if (!publicLink && declared > 0 && expectedBytes > 0 && declared != expectedBytes) {
                throw new IOException("附件大小与公告声明不符");
            }
            String contentType = response.header("Content-Type", "");
            String disposition = response.header("Content-Disposition", "");
            checkMime(contentType, disposition, fileName, expectedBytes, publicLink);
            checkExpectedMime(contentType, expectedMime, fileName);

            File target = resolveTargetFile(context, fileName);
            // 临时文件带唯一后缀：两个并发下载同名附件时不会互相覆盖/抢同一个 .part
            part = new File(target.getParentFile(),
                    target.getName() + "." + System.nanoTime() + ".part");
            long total = declared > 0 ? declared : (expectedBytes > 0 ? expectedBytes : -1);
            ByteArrayOutputStream prefix = new ByteArrayOutputStream(4096);
            try (InputStream in = body.byteStream();
                 OutputStream out = new CapturingOutputStream(new FileOutputStream(part), prefix)) {
                copyWithProgress(in, out, total, expectedBytes, MAX_BYTES, task, sink);
                out.flush();
            } catch (IOException e) {
                //noinspection ResultOfMethodCallIgnored
                part.delete();
                if (e instanceof CancelledException || (task != null && task.isCancelled())) {
                    throw new CancelledException();
                }
                throw e;
            }
            byte[] head = prefix.toByteArray();
            checkPrefix(head, head.length, contentType, fileName);
            checkMediaSignature(head, head.length, contentType, expectedMime);
            if (fileName.toLowerCase(Locale.ROOT).endsWith(".apk")
                    && !(head.length >= 4 && head[0] == 'P' && head[1] == 'K'
                    && head[2] == 3 && head[3] == 4)) {
                throw new IOException("附件格式不符（APK 文件头无效）");
            }
            synchronized (HiwearAttachmentDownloader.class) {
                File destination = target.exists()
                        ? uniqueFile(target.getParentFile(), target.getName()) : target;
                if (!part.renameTo(destination)) {
                    throw new IOException("附件保存失败");
                }
                target = destination;
            }
            saved = true;
            return target;
        } catch (IOException e) {
            if (e instanceof CancelledException) throw e;
            if (task != null && task.isCancelled()) throw new CancelledException();
            throw e;
        } finally {
            if (!saved && part != null && part.exists()) {
                //noinspection ResultOfMethodCallIgnored
                part.delete();
            }
        }
    }

    private static String parseAttachmentId(HttpUrl url) {
        if (url == null) return "";
        List<String> path = url.pathSegments();
        if (path.size() < 2 || !"attachments".equals(path.get(0))) return "";
        String leaf = path.get(1);
        if (leaf.matches("[1-9][0-9]{0,18}")) return leaf;
        int dot = leaf.lastIndexOf('.');
        if (dot <= 0) return "";
        String tail = leaf.substring(dot + 1);
        return tail.matches("[1-9][0-9]{0,18}") ? tail : "";
    }

    /** 捕获流：把前 4KB 留给文件头 / 魔数校验，同时原样写入文件。 */
    private static final class CapturingOutputStream extends FilterOutputStream {
        private final ByteArrayOutputStream prefix;

        CapturingOutputStream(OutputStream out, ByteArrayOutputStream prefix) {
            super(out);
            this.prefix = prefix;
        }

        @Override
        public void write(int b) throws IOException {
            if (prefix.size() < 4096) prefix.write(b);
            out.write(b);
        }

        @Override
        public void write(byte[] b, int off, int len) throws IOException {
            if (prefix.size() < 4096) {
                prefix.write(b, off, Math.min(len, 4096 - prefix.size()));
            }
            out.write(b, off, len);
        }
    }

    /**
     * 手动跟随重定向：最多 4 次、检测循环重定向；
     * 论坛附件只能跳到同一附件规范路径，正文宽链接禁止 https→http 降级与 userinfo/fragment。
     * 每次新请求都更新 {@link Task} 持有的 Call，取消能立刻中断当前连接。
     */
    private static Response executeWithRedirects(Request request, String attachmentId,
                                                 boolean publicLink, Task task) throws IOException {
        OkHttpClient transport = publicLink
                ? client().newBuilder().cookieJar(CookieJar.NO_COOKIES).build()
                : client();
        Set<String> seen = new HashSet<>();
        HttpUrl origin = request.url();
        for (int redirects = 0; ; redirects++) {
            if (task != null && task.isCancelled()) throw new CancelledException();
            if (!seen.add(request.url().toString())) throw new IOException("附件重定向失败");
            Call call = transport.newCall(request);
            if (task != null) {
                task.attach(call);
                //attach 与 cancel() 可能擦肩而过：挂上后再看一次标志，避免漏掉刚发出的取消
                if (task.isCancelled()) {
                    call.cancel();
                    throw new CancelledException();
                }
            }
            Response response = call.execute();
            int code = response.code();
            if (!(code == 301 || code == 302 || code == 303 || code == 307 || code == 308)) {
                return response;
            }
            String location = response.header("Location");
            response.close();
            if (location == null || location.trim().isEmpty()) {
                throw new IOException("附件下载失败（HTTP " + code + "，重定向缺少地址）");
            }
            if (redirects >= REDIRECT_LIMIT) {
                throw new IOException("附件下载失败：重定向次数过多");
            }
            HttpUrl next = request.url().resolve(location.trim());
            if (next == null
                    || (!"http".equals(next.scheme()) && !"https".equals(next.scheme()))
                    || !next.username().isEmpty() || !next.password().isEmpty()
                    || next.fragment() != null) {
                throw new IOException("附件下载地址无效，已拒绝跳转");
            }
            if (publicLink) {
                if ("https".equals(request.url().scheme()) && "http".equals(next.scheme())) {
                    throw new IOException("附件下载地址被降级为明文 HTTP，已拒绝");
                }
            } else {
                if (!permittedAttachmentUrl(next, attachmentId)) {
                    throw new IOException("附件重定向到非附件地址，已拒绝");
                }
            }
            request = request.newBuilder().url(next).build();
        }
    }

    /**
     * 把响应流搬到文件流，顺带做节流进度回调、大小上限与取消检查。
     * 取消时抛 {@link CancelledException}；调用方负责删掉未写完的 .part。
     */
    static void copyWithProgress(InputStream in, OutputStream out, long total, Task task, ProgressSink sink)
            throws IOException {
        copyWithProgress(in, out, total, 0L, MAX_BYTES, task, sink);
    }

    static void copyWithProgress(InputStream in, OutputStream out, long total, long expectedBytes,
                                 long maxBytes, Task task, ProgressSink sink) throws IOException {
        DownloadSpeedMeter meter = new DownloadSpeedMeter();
        long start = SystemClock.elapsedRealtime();
        meter.reset(start, 0);
        long lastReport = start;
        long downloaded = 0;
        if (sink != null) sink.onProgress(0, total, DownloadSpeedMeter.formatSpeed(0));
        byte[] buffer = new byte[8192];
        int read;
        while ((read = in.read(buffer)) != -1) {
            if (task != null && task.isCancelled()) throw new CancelledException();
            downloaded += read;
            if (downloaded > maxBytes || (expectedBytes > 0 && downloaded > expectedBytes)) {
                throw new IOException("附件超出预期大小");
            }
            out.write(buffer, 0, read);
            long now = SystemClock.elapsedRealtime();
            double speed = meter.update(now, downloaded);
            if (sink != null && (now - lastReport >= PROGRESS_INTERVAL_MS || (total > 0 && downloaded >= total))) {
                lastReport = now;
                sink.onProgress(downloaded, total, DownloadSpeedMeter.formatSpeed(speed));
            }
        }
        if (downloaded <= 0) throw new IOException("附件内容为空");
        if ((total > 0 && downloaded != total)
                || (expectedBytes > 0 && downloaded != expectedBytes)) {
            throw new IOException("附件大小不符");
        }
    }

    static void checkMime(String type, String disposition, String name,
                                  long expectedBytes, boolean publicLink) throws IOException {
        String t = stripMime(type);
        String disp = disposition == null ? "" : disposition.split(";", 2)[0].trim().toLowerCase(Locale.ROOT);
        String lowerName = name == null ? "" : name.toLowerCase(Locale.ROOT);
        boolean generic = t.isEmpty() || "application/octet-stream".equals(t);
        if (!disp.isEmpty() && !("attachment".equals(disp) || "inline".equals(disp))) {
            throw new IOException("附件响应头不足");
        }
        if (!publicLink && generic && expectedBytes == 0 && !"attachment".equals(disp)) {
            throw new IOException("附件响应头不足");
        }
        if (t.equals("text/html") || t.equals("application/xhtml+xml") || t.startsWith("multipart/")
                || (t.equals("application/json") && !lowerName.endsWith(".json"))) {
            throw new IOException("返回内容不是请求的附件");
        }
        if (lowerName.endsWith(".apk") && !t.isEmpty() && !t.equals("application/octet-stream")
                && !t.equals("application/zip") && !t.equals("application/vnd.android.package-archive")) {
            throw new IOException("返回内容不是请求的附件");
        }
    }

    private static void checkExpectedMime(String type, String expected, String name) throws IOException {
        if (expected == null || expected.trim().isEmpty()) return;
        String want = stripMime(expected);
        String actual = stripMime(type);
        if (want.isEmpty() || want.equals("application/octet-stream")
                || actual.isEmpty() || actual.equals("application/octet-stream") || want.equals(actual)) {
            return;
        }
        boolean apk = name != null && name.toLowerCase(Locale.ROOT).endsWith(".apk");
        if (apk && ((want.equals("application/vnd.android.package-archive") && actual.equals("application/zip"))
                || (actual.equals("application/vnd.android.package-archive") && want.equals("application/zip")))) {
            return;
        }
        throw new IOException("附件媒体类型不符");
    }

    private static String stripMime(String type) {
        return type == null ? "" : type.split(";", 2)[0].trim().toLowerCase(Locale.ROOT);
    }

    /** 文件头初步检查：拒绝把 HTML/JSON 错误页当附件保存（除非扩展名确实匹配）。 */
    static void checkPrefix(byte[] b, int n, String type, String name) throws IOException {
        int off = 0;
        if (n >= 3 && (b[0] & 0xff) == 0xef && (b[1] & 0xff) == 0xbb && (b[2] & 0xff) == 0xbf) {
            off = 3;
        } else if (n >= 2 && ((b[0] & 0xff) == 0xff && (b[1] & 0xff) == 0xfe
                || (b[0] & 0xff) == 0xfe && (b[1] & 0xff) == 0xff)) {
            off = 2;
        }
        String text = new String(b, off, n - off, StandardCharsets.UTF_8).toLowerCase(Locale.ROOT);
        int i = 0;
        while (i < text.length() && (Character.isWhitespace(text.charAt(i))
                || Character.isSpaceChar(text.charAt(i)) || text.charAt(i) == 0xfeff)) {
            i++;
        }
        if (i == text.length()) throw new IOException("附件前缀无法确认");
        String head = text.substring(i);
        String mime = stripMime(type);
        String leaf = name == null ? "" : name.toLowerCase(Locale.ROOT);
        boolean xml = (mime.equals("application/xml") || mime.equals("text/xml")) && leaf.endsWith(".xml");
        boolean svg = mime.equals("image/svg+xml") && leaf.endsWith(".svg");
        if (head.startsWith("<") && (!(xml || svg) || head.contains("<html") || head.contains("<body")
                || head.contains("<!doctype html") || head.contains("<head"))) {
            throw new IOException("返回内容不是请求的附件");
        }
        if ((head.startsWith("{") || head.startsWith("[")) && !leaf.endsWith(".json")
                && (mime.isEmpty() || mime.equals("application/octet-stream"))) {
            throw new IOException("返回内容不是请求的附件");
        }
    }

    /** 常见类型魔数校验（仅作格式 sanity，不证明内容安全）。 */
    private static void checkMediaSignature(byte[] b, int n, String type, String expected) throws IOException {
        String mime = stripMime(type);
        if ((mime.isEmpty() || mime.equals("application/octet-stream")) && expected != null) {
            mime = stripMime(expected);
        }
        boolean ok = true;
        if ("image/png".equals(mime)) {
            ok = prefix(b, n, 0, new byte[]{(byte) 0x89, 80, 78, 71, 13, 10, 26, 10});
        } else if ("image/jpeg".equals(mime)) {
            ok = prefix(b, n, 0, new byte[]{(byte) 0xff, (byte) 0xd8, (byte) 0xff});
        } else if ("image/gif".equals(mime)) {
            ok = prefix(b, n, 0, new byte[]{71, 73, 70, 56});
        } else if ("image/webp".equals(mime)) {
            ok = prefix(b, n, 0, new byte[]{82, 73, 70, 70})
                    && prefix(b, n, 8, new byte[]{87, 69, 66, 80});
        } else if ("application/pdf".equals(mime)) {
            ok = prefix(b, n, 0, new byte[]{37, 80, 68, 70, 45});
        }
        //论坛附件的 Content-Type 偶尔与真实内容不一致（例如 .webp.jpg 标 image/jpeg）：
        //只要是任一已知图片格式就接受，避免误拒；HTML/JSON 等伪装仍由 checkPrefix 拦住
        if (!ok && mime.startsWith("image/")) ok = knownImageSignature(b, n);
        if (!ok) throw new IOException("附件媒体格式不符");
    }

    private static boolean knownImageSignature(byte[] b, int n) {
        return prefix(b, n, 0, new byte[]{(byte) 0x89, 80, 78, 71, 13, 10, 26, 10})
                || prefix(b, n, 0, new byte[]{(byte) 0xff, (byte) 0xd8, (byte) 0xff})
                || prefix(b, n, 0, new byte[]{71, 73, 70, 56})
                || (prefix(b, n, 0, new byte[]{82, 73, 70, 70})
                && prefix(b, n, 8, new byte[]{87, 69, 66, 80}));
    }

    private static boolean prefix(byte[] b, int n, int off, byte[] expected) {
        if (n - off < expected.length) return false;
        for (int i = 0; i < expected.length; i++) {
            if (b[off + i] != expected[i]) return false;
        }
        return true;
    }

    /** 保留已有名字时避开历史过滤器视为未完成的 .part 后缀。 */
    static String normalizeFileName(String name) {
        String n = name == null || name.isEmpty() ? "attachment" : name;
        if (n.toLowerCase(Locale.ROOT).endsWith(".part")) {
            String next = n + ".download";
            return next.length() <= 80 ? next : "attachment";
        }
        return n;
    }

    private static File resolveTargetFile(Context context, String fileName) throws IOException {
        File dir = new File(new File(FileUtil.getDownloadPath(), "Re-BiliTerminal"), DOWNLOAD_SUBDIR);
        if (!ensureWritableDir(dir)) {
            // 公共目录不可写（未授权/分区限制）时退回应用外部下载目录，至少保证能拿到文件
            File base = context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS);
            if (base == null) base = context.getFilesDir();
            dir = new File(base, DOWNLOAD_SUBDIR);
            if (!ensureWritableDir(dir)) throw new IOException("无法创建附件保存目录");
        }
        return uniqueFile(dir, fileName);
    }

    private static boolean ensureWritableDir(File dir) {
        if (dir == null) return false;
        if (!dir.isDirectory() && !dir.mkdirs()) return false;
        return dir.canWrite();
    }

    private static File uniqueFile(File dir, String fileName) {
        File candidate = new File(dir, fileName);
        if (!candidate.exists()) return candidate;
        String name = fileName;
        String ext = "";
        int dot = fileName.lastIndexOf('.');
        if (dot > 0) {
            name = fileName.substring(0, dot);
            ext = fileName.substring(dot);
        }
        for (int i = 1; i < 1000; i++) {
            candidate = new File(dir, name + "(" + i + ")" + ext);
            if (!candidate.exists()) return candidate;
        }
        return new File(dir, System.currentTimeMillis() + "_" + fileName);
    }

    /** 把展示名清洗成安全的文件名：去掉路径分隔符与非法字符，限制长度并保留后缀。 */
    static String sanitizeFileName(String name) {
        if (name == null) return "attachment";
        String cleaned = name.trim().replaceAll("[\\\\/:*?\"<>|\\r\\n\\t]", "_");
        while (cleaned.startsWith(".")) cleaned = cleaned.substring(1);
        if (cleaned.isEmpty()) return "attachment";
        if (cleaned.length() > 80) {
            String ext = "";
            int dot = cleaned.lastIndexOf('.');
            if (dot > 0 && cleaned.length() - dot <= 10) ext = cleaned.substring(dot);
            cleaned = cleaned.substring(0, 80 - ext.length()) + ext;
        }
        return cleaned;
    }

    /** 给界面展示用的保存位置说明。 */
    public static String describeSavedPath(File file) {
        if (file == null) return "";
        String path = file.getAbsolutePath();
        int idx = path.toLowerCase(Locale.ROOT).indexOf("/download/");
        if (idx >= 0) return "下载" + path.substring(idx + "/download".length());
        return path;
    }

    private static OkHttpClient client() {
        if (client == null) {
            synchronized (HiwearAttachmentDownloader.class) {
                if (client == null) {
                    client = NetWorkUtil.applyExtraRoots(new OkHttpClient.Builder())
                            .cookieJar(HiwearCookieJar.get())
                            .authenticator(Authenticator.NONE)
                            .proxyAuthenticator(Authenticator.NONE)
                            .dns(new NetWorkUtil.Inet4Selector())
                            .followRedirects(false)
                            .followSslRedirects(false)
                            .retryOnConnectionFailure(false)
                            .addNetworkInterceptor(chain -> {
                                Response response = chain.proceed(chain.request());
                                int code = response.code();
                                if (code == 503 || code == 408) {
                                    response.close();
                                    throw new IOException("附件服务器暂不可用（HTTP " + code + "）");
                                }
                                return response;
                            })
                            .connectTimeout(10, TimeUnit.SECONDS)
                            .readTimeout(30, TimeUnit.SECONDS)
                            .build();
                }
            }
        }
        return client;
    }
}
