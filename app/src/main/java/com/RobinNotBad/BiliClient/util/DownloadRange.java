package com.RobinNotBad.BiliClient.util;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

import okhttp3.HttpUrl;
import okhttp3.Response;

/** Only a single, identity-encoded extent of the verified HTTPS representation can be appended. */
public final class DownloadRange {
    // Bounded printable strong entity tags; never store control characters or weak tags.
    private static final Pattern TAG = Pattern.compile("\"[\\x21\\x23-\\x7e]{1,128}\"");
    private static final Pattern RANGE = Pattern.compile("bytes (\\d{1,19})-(\\d{1,19})/(\\d{1,19})");

    private DownloadRange() {}

    public static boolean strong(String tag) {
        return tag != null && tag.length() <= 130 && TAG.matcher(tag).matches();
    }

    public static String tag(Response response) {
        String tag = response.header("ETag");
        return response.headers("ETag").size() == 1 && strong(tag) ? tag : null;
    }

    public static boolean origin(HttpUrl url) {
        return url != null && url.isHttps() && url.username().isEmpty() && url.password().isEmpty()
                && url.fragment() == null;
    }

    public static boolean identity(Response r) {
        return r.body() != null && r.headers("Content-Encoding").size() <= 1
                && "identity".equalsIgnoreCase(r.header("Content-Encoding", "identity"));
    }

    public static boolean exactLength(Response r, long length) {
        return r.body() != null && length > 0 && r.header("Transfer-Encoding") == null
                && r.headers("Content-Length").size() == 1
                && Long.toString(length).equals(r.header("Content-Length"))
                && r.body().contentLength() == length;
    }

    /** Return the inclusive end, or -1 before any body bytes reach disk. */
    public static long end(Response r, HttpUrl url, String tag, long offset, long total) {
        if (r.code() != 206 || !origin(url) || !url.equals(r.request().url()) || !identity(r)
                || !strong(tag) || !tag.equals(tag(r)) || offset <= 0 || offset >= total
                || r.headers("Content-Range").size() != 1) return -1;
        String range = r.header("Content-Range");
        if (range == null || range.length() > 65) return -1;
        Matcher m = RANGE.matcher(range);
        if (!m.matches()) return -1;
        try {
            long start = Long.parseLong(m.group(1));
            long end = Long.parseLong(m.group(2));
            if (start != offset || end < start || end >= total || Long.parseLong(m.group(3)) != total) return -1;
            return exactLength(r, end - start + 1) ? end : -1;
        } catch (NumberFormatException invalid) {
            return -1;
        }
    }
}
