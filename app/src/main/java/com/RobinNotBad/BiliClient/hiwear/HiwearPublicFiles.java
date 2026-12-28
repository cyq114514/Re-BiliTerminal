package com.RobinNotBad.BiliClient.hiwear;

import android.graphics.BitmapFactory;
import java.io.IOException;
import java.net.InetAddress;
import java.net.Proxy;
import java.net.UnknownHostException;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import okhttp3.*;

/** No session jar, redirect, proxy or fallback resolver. The addresses checked are the
 * ones OkHttp connects to, including on a later DNS lookup. */
public final class HiwearPublicFiles {
    private static final Pattern LINK = Pattern.compile("https://[^\\s\\[\\]<>\"'，。]+");
    private static final Pattern FILE = Pattern.compile(
            "(?i).+\\.(apk|apks|xapk|zip|7z|rar|tar|gz|pdf|txt|md|epub|docx?|xlsx?|pptx?|jpg|jpeg|png|gif|webp|bmp|mp3|wav|flac|mp4|mkv|webm)");
    private static final int AVATAR_LIMIT = 256 * 1024;

    private HiwearPublicFiles() {}

    static boolean routable(InetAddress ip) {
        if (ip.isAnyLocalAddress() || ip.isLinkLocalAddress() || ip.isSiteLocalAddress()
                || ip.isLoopbackAddress() || ip.isMulticastAddress()) return false;
        byte[] raw = ip.getAddress();
        int a = raw[0] & 255, b = raw[1] & 255, c = raw[2] & 255;
        if (raw.length == 16) {
            // Only global unicast, excluding special-use/transition and documentation ranges.
            return (a & 224) == 32 && !(a == 63 && b == 255 && c < 16)
                    && !(a == 32 && (b == 2 || (b == 1 &&
                    (c < 2 || (c == 13 && (raw[3] & 255) == 184)))));
        }
        return a > 0 && a < 224 && a != 127 && a != 10
                && !(a == 100 && b >= 64 && b <= 127)
                && !(a == 192 && (b == 0 || b == 168 || b == 88))
                && !(a == 198 && (b == 18 || b == 19 || (b == 51 && c == 100)))
                && !(a == 203 && b == 0 && c == 113);
    }

    static OkHttpClient anonymous(OkHttpClient base) {
        return anonymous(base, new ConnectionPool());
    }

    private static OkHttpClient anonymous(OkHttpClient base, ConnectionPool pool) {
        return base.newBuilder().cookieJar(CookieJar.NO_COOKIES).proxy(Proxy.NO_PROXY)
                .authenticator(Authenticator.NONE).proxyAuthenticator(Authenticator.NONE)
                .followRedirects(false).followSslRedirects(false).retryOnConnectionFailure(false).cache(null)
                .connectionPool(pool).dns(publicDns(Dns.SYSTEM)).build();
    }

    static Dns publicDns(Dns resolver) {
        return host -> {
            List<InetAddress> resolved = resolver.lookup(host);
            if (resolved == null) throw new UnknownHostException();
            List<InetAddress> records = new java.util.ArrayList<>(resolved);
            if (records.isEmpty()) throw new UnknownHostException();
            for (InetAddress ip : records)
                if (ip == null || !routable(ip)) throw new UnknownHostException();
            return java.util.Collections.unmodifiableList(records);
        };
    }

    static HttpUrl validate(String raw, boolean avatar) {
        return validate(raw, avatar, false);
    }

    private static HttpUrl validate(String raw, boolean avatar, boolean share) {
        if (raw == null || raw.length() > 2048 || !raw.startsWith("https://")
                || raw.indexOf('#') >= 0 || raw.indexOf('\\') >= 0
                || raw.matches("(?i).*%(?:00|0a|0d).*")) return null;
        for (int i=0; i<raw.length(); i++)
            if (Character.isWhitespace(raw.charAt(i)) || Character.isISOControl(raw.charAt(i))) return null;
        int q = raw.indexOf('?');
        String pathAndAuthority = q < 0 ? raw : raw.substring(0, q);
        // Inspect raw path before HttpUrl normalizes dot segments. Encoded delimiters in
        // a signed query are not path separators and must not break legitimate direct links.
        if (pathAndAuthority.indexOf('@') >= 0 || pathAndAuthority.contains("/../")
                || pathAndAuthority.contains("/./") || pathAndAuthority.endsWith("/.")
                || pathAndAuthority.endsWith("/..") || pathAndAuthority.matches("(?i).*%(?:2e|2f|5c|25).*")
                || !com.RobinNotBad.BiliClient.source.net.UrlGuard.isAllowed(raw)) return null;
        HttpUrl url = HttpUrl.parse(raw);
        if (url == null || url.port() != 443 || !url.isHttps()
                || !url.host().matches("[a-z0-9.-]+\\.[a-z]{2,63}")
                || !url.username().isEmpty() || !url.password().isEmpty()) return null;
        for (String label : url.host().split("\\.", -1))
            if (label.length() > 63 || label.isEmpty() || label.startsWith("-") || label.endsWith("-")) return null;
        if (avatar) {
            return "bbs.hiwear.net".equals(url.host())
                    && url.encodedPath().matches("/data/avatars/[a-zA-Z0-9_./-]+\\.(jpg|jpeg|png|webp)") ? url : null;
        }
        if (url.host().equals("hiwear.net") || url.host().endsWith(".hiwear.net")) return null;
        if (share) {
            // Copy only. Never resolve or request a share page, even from these providers.
            switch (url.host()) {
                case "pan.baidu.com": case "www.lanzou.com": case "123pan.com": case "www.123pan.com":
                case "cloud.189.cn": case "www.aliyundrive.com": case "www.alipan.com":
                case "drive.google.com": case "mega.nz": case "objects.githubusercontent.com":
                case "github.com": case "gitee.com":
                    return url.encodedPath().length() > 1 ? url : null;
                default: return null;
            }
        }
        String leaf = leaf(url);
        return FILE.matcher(leaf).matches() && HiwearAttachmentTransfer.filename(leaf, "").equals(leaf) ? url : null;
    }

    static String leaf(HttpUrl url) { return url.pathSegments().get(url.pathSize() - 1); }

    public static void extract(String content, List<String> files, List<String> shares) {
        Matcher matcher = LINK.matcher(content);
        while (files.size() + shares.size() < 8 && matcher.find()) {
            String raw = matcher.group().replace("&amp;", "&");
            while (raw.endsWith(".") || raw.endsWith(",") || raw.endsWith(")") || raw.endsWith("）"))
                raw = raw.substring(0, raw.length()-1);
            HttpUrl url = validate(raw, false);
            if (url != null) {
                if (!files.contains(url.toString())) files.add(url.toString());
            } else {
                HttpUrl page = validate(raw, false, true);
                if (page != null && !shares.contains(page.toString())) shares.add(page.toString());
            }
        }
    }

    public static boolean previewable(String raw) {
        HttpUrl url = validate(raw, false);
        return url != null && leaf(url).matches("(?i).+\\.(jpe?g|png|webp)");
    }

    /** Single explicit inline preview. No session, disk cache, WebView or implicit link load. */
    public static final class Preview {
        private final HiwearCallSlot slot = new HiwearCallSlot();
        private final java.util.concurrent.atomic.AtomicBoolean used = new java.util.concurrent.atomic.AtomicBoolean();

        // Never share a pool with the account, downloads or other image operations.
        private final ConnectionPool pool = new ConnectionPool(0, 1, java.util.concurrent.TimeUnit.SECONDS);
        private Interceptor fixture;

        public void cancel() { slot.cancel(); }

        public android.graphics.Bitmap load(String raw) throws IOException {
            if (slot.cancelled()) return null;
            OkHttpClient.Builder builder = new OkHttpClient.Builder();
            if (com.RobinNotBad.BiliClient.BuildConfig.DEBUG && fixture != null) builder.addInterceptor(fixture);
            if (android.os.Build.VERSION.SDK_INT <= 22)
                com.RobinNotBad.BiliClient.util.NetWorkUtil.setOkHttpSsl(builder);
            return load(HiwearHttp.oneAttempt(builder, 15).build(), raw);
        }

        android.graphics.Bitmap load(OkHttpClient base, String raw) throws IOException {
            if (!used.compareAndSet(false, true) || !previewable(raw) || slot.cancelled()) return null;
            byte[] bytes;
            try {
                bytes = image(anonymous(base, pool), validate(raw, false), slot, true);
            } finally {
                pool.evictAll();
            }
            if (bytes == null || slot.cancelled()) return null;
            BitmapFactory.Options opts = new BitmapFactory.Options();
            opts.inSampleSize = 1;
            opts.inJustDecodeBounds = true;
            BitmapFactory.decodeByteArray(bytes, 0, bytes.length, opts);
            if (opts.outWidth > 512 || opts.outHeight > 512) opts.inSampleSize = 2;
            opts.inJustDecodeBounds = false;
            android.graphics.Bitmap bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.length, opts);
            if (bitmap != null && slot.cancelled()) {
                bitmap.recycle();
                return null;
            }
            return bitmap;
        }
    }

    static byte[] avatar(OkHttpClient base, String raw, HiwearCallSlot slot) throws IOException {
        return image(anonymous(base), validate(raw, true), slot, false);
    }

    private static byte[] image(OkHttpClient base, HttpUrl url, HiwearCallSlot slot,
                                boolean requireExtension) throws IOException {
        if (url == null) return null;
        Call call = base.newCall(new Request.Builder().url(url).build());
        slot.attach(call);
        try (Response response = call.execute()) {
            ResponseBody b = response.body();
            if (response.code() != 200 || b == null || b.contentType() == null ||
                    b.contentLength() > AVATAR_LIMIT || b.source().request(AVATAR_LIMIT + 1L)) return null;
            if (response.headers("Content-Type").size() != 1) return null;
            String type = HiwearAttachmentCatalog.normalizedMime(response.header("Content-Type", ""));
            if (type == null) return null;
            if (!type.matches("image/(jpeg|png|webp)")) return null;
            if (requireExtension) {
                String ext = leaf(url).toLowerCase(java.util.Locale.US);
                if (!ext.endsWith("." + type.substring(6))
                        && !("image/jpeg".equals(type) && ext.endsWith(".jpg"))) return null;
            }
            byte[] data = b.bytes();
            BitmapFactory.Options bounds = new BitmapFactory.Options();
            bounds.inJustDecodeBounds = true;
            BitmapFactory.decodeByteArray(data, 0, data.length, bounds);
            if (bounds.outWidth < 1 || bounds.outHeight < 1 || bounds.outWidth > 1024
                    || bounds.outHeight > 1024 || !type.equals(bounds.outMimeType)) return null;
            return data;
        } finally { slot.done(call); }
    }
}
