package com.RobinNotBad.BiliClient.util;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import okhttp3.Response;
import okhttp3.ResponseBody;

/** Publishes one complete HTTP object; bytes from different candidates never mix. */
public final class CompletedDownload {
    private static final Pattern FULL_RANGE = Pattern.compile("bytes 0-([0-9]+)/([0-9]+)");

    public enum Result { OK, RESPONSE_ERROR, FILE_ERROR, CANCELED }
    public interface Active {
        boolean get();
        default void onPublished() {}
    }
    public interface Progress { void update(long done, long total); }

    private CompletedDownload() {}

    public static Result save(Response response, File target, boolean binaryMedia,
                              Active active, Progress progress) {
        if (!active.get()) return Result.CANCELED;
        ResponseBody body = response.body();
        if (body == null) return Result.RESPONSE_ERROR;
        long expected = expectedLength(response.code(), response.header("Content-Range"), body.contentLength());
        String type = body.contentType() == null ? "" : body.contentType().toString();
        if (expected == 0 || (binaryMedia && (type.startsWith("text/")
                || type.startsWith("application/json") || type.startsWith("application/xml")))) {
            return Result.RESPONSE_ERROR;
        }

        return publish(body.byteStream(), target, expected, active, progress);
    }

    static Result publish(InputStream in, File target, long expected, Active active, Progress progress) {
        File part = null;
        try {
            part = File.createTempFile(".download-", ".part", target.getAbsoluteFile().getParentFile());
            long count = 0;
            byte[] buffer = new byte[32 * 1024];
            try (FileOutputStream out = new FileOutputStream(part)) {
                while (active.get()) {
                    final int read;
                    try {
                        read = in.read(buffer);
                    } catch (IOException invalidResponse) {
                        return active.get() ? Result.RESPONSE_ERROR : Result.CANCELED;
                    }
                    if (read == -1) break;
                    if (expected >= 0 && read > expected - count) return Result.RESPONSE_ERROR;
                    out.write(buffer, 0, read);
                    count += read;
                    if (progress != null) progress.update(count, expected);
                }
                if (!active.get()) return Result.CANCELED;
                if (count == 0 || (expected >= 0 && count != expected)) return Result.RESPONSE_ERROR;
            }
            // 与按任务取消共用锁，最后一次检查和原子替换之间不能插入取消。
            synchronized (active) {
                if (!active.get()) return Result.CANCELED;
                if (!FileUtil.replaceFile(part, target)) return Result.FILE_ERROR;
                active.onPublished();
                return Result.OK;
            }
        } catch (IOException | SecurityException failure) {
            return active.get() ? Result.FILE_ERROR : Result.CANCELED;
        } finally {
            if (part != null) part.delete();
        }
    }

    /** -1 means a full chunked response; 0 means rejected. No unvalidated resume/416. */
    static long expectedLength(int status, String range, long declared) {
        if (status == 200 && range == null) return declared;
        if (status != 206 || range == null) return 0;
        Matcher match = FULL_RANGE.matcher(range);
        if (!match.matches()) return 0;
        try {
            long last = Long.parseLong(match.group(1));
            long total = Long.parseLong(match.group(2));
            return total > 0 && last == total - 1 && (declared < 0 || declared == total) ? total : 0;
        } catch (NumberFormatException ignored) {
            return 0;
        }
    }
}
