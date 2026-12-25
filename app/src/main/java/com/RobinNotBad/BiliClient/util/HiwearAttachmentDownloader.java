package com.RobinNotBad.BiliClient.util;

import android.app.Activity;
import android.content.Context;
import android.os.Environment;
import android.os.SystemClock;

import com.RobinNotBad.BiliClient.model.HiwearAnnouncement;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.Locale;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import okhttp3.Call;
import okhttp3.HttpUrl;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;

/**
 * 下载公告附件到设备。
 *
 * <p>HiWear 附件对外只给文件名/大小/附件 id，实际地址按
 * 「接口 url → 图片缩略图 → /attachments/{id}/」的顺序解析；其中文件类附件游客访问会返回 403，
 * 登录 HiWear 后由 {@link HiwearCookieJar} 自动带上会话 Cookie 即可下载。
 * 正文里提取出的直链（apk、压缩包、网盘分享等）直接下载。
 * 文件保存到公共「下载/Re-BiliTerminal/公告附件/」，公共目录不可写时退回应用外部下载目录。
 *
 * <p>下载过程按 200ms 节流回调进度与速度（测速交给 {@link DownloadSpeedMeter}），
 * 返回的 {@link Task} 可随时 {@link Task#cancel()}：取消会中断 HTTP 请求并删掉 .part 临时文件。
 */
public final class HiwearAttachmentDownloader {
    public static final String DOWNLOAD_SUBDIR = "公告附件";
    /** 进度回调最小间隔：读循环每几十毫秒就产出一块，全部抛给主线程会把界面刷爆 */
    static final long PROGRESS_INTERVAL_MS = 200L;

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
                Call running = call;
                if (running != null) running.cancel();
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
     * 在后台线程下载附件；进度/结果回调切回 Activity 所在线程。
     * 调用前请确认 {@link #hasStoragePermission()}。
     *
     * @return 可取消的任务句柄
     */
    public static Task download(final Activity activity, final HiwearAnnouncement.Attachment attachment,
                                final Callback callback) {
        final Task task = new Task();
        if (activity == null || attachment == null) return task;
        final String url = attachment.downloadUrl();
        if (url.isEmpty()) {
            notifyFailure(activity, callback, "该附件没有可用的下载地址");
            return task;
        }
        final String fileName = sanitizeFileName(attachment.displayName());
        CenterThreadPool.run(() -> {
            try {
                File saved = downloadToFile(activity, url, fileName, task,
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
                Logu.e("announcement", "附件下载失败：" + url + "，" + e);
                String message = e.getMessage();
                if (message == null || message.isEmpty()) message = "附件下载失败，请检查网络";
                notifyFailure(activity, callback, message);
            } catch (Exception e) {
                Logu.e("announcement", "附件下载异常：" + url + "，" + e);
                notifyFailure(activity, callback, "附件下载失败，请检查网络");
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

    /** 实际发起请求并落盘，调用方在后台线程执行；task / sink 可为 null。 */
    static File downloadToFile(Context context, String url, String fileName, Task task, ProgressSink sink)
            throws IOException {
        if (task != null && task.isCancelled()) throw new CancelledException();
        HttpUrl parsed = HttpUrl.parse(url == null ? "" : url.trim());
        if (parsed == null
                || (!"http".equals(parsed.scheme()) && !"https".equals(parsed.scheme()))) {
            throw new IOException("仅支持 http/https 下载链接");
        }
        Request request = new Request.Builder()
                .url(parsed)
                .header("Accept", "*/*")
                .header("User-Agent", USER_AGENT)
                .header("Referer", "https://bbs.hiwear.net/")
                .build();
        File part = null;
        boolean saved = false;
        try (Response response = executeWithRedirects(request, task)) {
            int code = response.code();
            if (code == 401 || code == 403) {
                String hint = HiwearAuth.isLoggedIn()
                        ? "下载被拒绝（HTTP " + code + "），HiWear 登录可能已失效，请到公告页重新登录"
                        : "该附件需要登录 HiWear 才能下载，请先在公告页登录";
                throw new IOException(hint);
            }
            if (!response.isSuccessful()) {
                throw new IOException("附件下载失败（HTTP " + code + "）");
            }
            ResponseBody body = response.body();
            if (body == null) throw new IOException("附件下载失败：没有响应内容");
            File target = resolveTargetFile(context, fileName);
            // 临时文件带唯一后缀：两个并发下载同名附件时不会互相覆盖/抢同一个 .part
            part = new File(target.getParentFile(),
                    target.getName() + "." + System.nanoTime() + ".part");
            long total = body.contentLength();
            if (total <= 0) total = -1;
            try (InputStream in = body.byteStream();
                 OutputStream out = new FileOutputStream(part)) {
                copyWithProgress(in, out, total, task, sink);
                out.flush();
            } catch (IOException e) {
                //noinspection ResultOfMethodCallIgnored
                part.delete();
                if (e instanceof CancelledException || (task != null && task.isCancelled())) {
                    throw new CancelledException();
                }
                throw e;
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

    /**
     * 手动跟随重定向：OkHttp 默认跟随会允许 https 被 302 降级到明文 http，
     * 而且取消时只拿得到最初那次 Call。这里最多跳 5 次，拒绝非 http(s) 与降级，
     * 每次新请求都更新 {@link Task} 持有的 Call，取消能立刻中断当前连接。
     */
    private static Response executeWithRedirects(Request request, Task task) throws IOException {
        final int maxRedirects = 5;
        for (int redirects = 0; ; redirects++) {
            if (task != null && task.isCancelled()) throw new CancelledException();
            Call call = client().newCall(request);
            if (task != null) {
                task.attach(call);
                //attach 与 cancel() 可能擦肩而过：挂上后再看一次标志，避免漏掉刚发出的取消
                if (task.isCancelled()) {
                    call.cancel();
                    throw new CancelledException();
                }
            }
            Response response = call.execute();
            if (!response.isRedirect()) return response;
            String location = response.header("Location");
            int code = response.code();
            response.close();
            if (location == null || location.trim().isEmpty()) {
                throw new IOException("附件下载失败（HTTP " + code + "，重定向缺少地址）");
            }
            if (redirects >= maxRedirects) {
                throw new IOException("附件下载失败：重定向次数过多");
            }
            HttpUrl next = request.url().resolve(location.trim());
            if (next == null
                    || (!"http".equals(next.scheme()) && !"https".equals(next.scheme()))) {
                throw new IOException("附件下载地址无效，已拒绝跳转");
            }
            if ("https".equals(request.url().scheme()) && "http".equals(next.scheme())) {
                throw new IOException("附件下载地址被降级为明文 HTTP，已拒绝");
            }
            request = request.newBuilder().url(next).build();
        }
    }

    /**
     * 把响应流搬到文件流，顺带做节流进度回调与取消检查。
     * 取消时抛 {@link CancelledException}；调用方负责删掉未写完的 .part。
     */
    static void copyWithProgress(InputStream in, OutputStream out, long total, Task task, ProgressSink sink)
            throws IOException {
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
            out.write(buffer, 0, read);
            downloaded += read;
            long now = SystemClock.elapsedRealtime();
            double speed = meter.update(now, downloaded);
            if (sink != null && (now - lastReport >= PROGRESS_INTERVAL_MS || (total > 0 && downloaded >= total))) {
                lastReport = now;
                sink.onProgress(downloaded, total, DownloadSpeedMeter.formatSpeed(speed));
            }
        }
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
                            .dns(new NetWorkUtil.Inet4Selector())
                            .followRedirects(false)
                            .followSslRedirects(false)
                            .retryOnConnectionFailure(true)
                            .connectTimeout(10, TimeUnit.SECONDS)
                            .readTimeout(30, TimeUnit.SECONDS)
                            .build();
                }
            }
        }
        return client;
    }
}
