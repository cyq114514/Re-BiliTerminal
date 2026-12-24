package com.RobinNotBad.BiliClient.util;

import android.app.Activity;
import android.content.Context;
import android.os.Environment;

import com.RobinNotBad.BiliClient.model.HiwearAnnouncement;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.Locale;
import java.util.concurrent.TimeUnit;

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
 */
public final class HiwearAttachmentDownloader {
    public static final String DOWNLOAD_SUBDIR = "公告附件";

    public interface Callback {
        void onSuccess(File file);

        void onFailure(String message);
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
     * 在后台线程下载附件；回调切回 Activity 所在线程。调用前请确认 {@link #hasStoragePermission()}。
     */
    public static void download(final Activity activity, final HiwearAnnouncement.Attachment attachment,
                                final Callback callback) {
        if (activity == null || attachment == null) return;
        final String url = attachment.downloadUrl();
        if (url.isEmpty()) {
            notifyFailure(activity, callback, "该附件没有可用的下载地址");
            return;
        }
        final String fileName = sanitizeFileName(attachment.displayName());
        CenterThreadPool.run(() -> {
            try {
                File saved = downloadToFile(activity, url, fileName);
                notifySuccess(activity, callback, saved);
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

    /** 实际发起请求并落盘，调用方在后台线程执行。 */
    static File downloadToFile(Context context, String url, String fileName) throws IOException {
        Request request = new Request.Builder()
                .url(url)
                .header("Accept", "*/*")
                .header("User-Agent", USER_AGENT)
                .header("Referer", "https://bbs.hiwear.net/")
                .build();
        try (Response response = client().newCall(request).execute()) {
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
            File part = new File(target.getParentFile(), target.getName() + ".part");
            try (InputStream in = body.byteStream();
                 OutputStream out = new FileOutputStream(part)) {
                byte[] buffer = new byte[8192];
                int read;
                while ((read = in.read(buffer)) != -1) {
                    out.write(buffer, 0, read);
                }
                out.flush();
            } catch (IOException e) {
                //noinspection ResultOfMethodCallIgnored
                part.delete();
                throw e;
            }
            if (target.exists() && !target.delete()) {
                //覆盖旧附件失败时换一个不冲突的名字，避免把 .part 留在原地
                target = uniqueFile(target.getParentFile(), target.getName());
                part.renameTo(target);
            } else {
                part.renameTo(target);
            }
            if (!target.exists()) throw new IOException("附件保存失败");
            return target;
        }
    }

    private static File resolveTargetFile(Context context, String fileName) throws IOException {
        File dir = new File(new File(FileUtil.getDownloadPath(), "Re-BiliTerminal"), DOWNLOAD_SUBDIR);
        if (!dir.exists() && !dir.mkdirs()) {
            // 公共目录不可写（未授权/分区限制）时退回应用外部下载目录，至少保证能拿到文件
            File base = context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS);
            if (base == null) base = context.getFilesDir();
            dir = new File(base, DOWNLOAD_SUBDIR);
            if (!dir.exists() && !dir.mkdirs()) throw new IOException("无法创建附件保存目录");
        }
        return uniqueFile(dir, fileName);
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
                    client = NetWorkUtil.setOkHttpSsl(new OkHttpClient.Builder())
                            .cookieJar(HiwearCookieJar.get())
                            .dns(new NetWorkUtil.Inet4Selector())
                            .retryOnConnectionFailure(true)
                            .connectTimeout(10, TimeUnit.SECONDS)
                            .readTimeout(30, TimeUnit.SECONDS)
                            .callTimeout(120, TimeUnit.SECONDS)
                            .build();
                }
            }
        }
        return client;
    }
}
