package tv.biliclassic;

import java.net.URL;
import java.util.Locale;

/** Validate initial URL and every redirect before opening a connection. */
final class ClassicOrigins {
    private ClassicOrigins() {}
    private static boolean secure(URL url) {
        return "https".equalsIgnoreCase(url.getProtocol()) && url.getUserInfo() == null
                && url.getHost() != null && url.getHost().length() <= 253
                && url.getHost().matches("[A-Za-z0-9.-]+") && !url.getHost().contains("..")
                && !url.getHost().startsWith(".") && !url.getHost().endsWith(".")
                && (url.getPort() == -1 || (url.getPort() > 0 && url.getPort() <= 65535));
    }
    static boolean credential(URL url) {
        return secure(url) && (url.getPort() == -1 || url.getPort() == 443)
                && ("api.bilibili.com".equalsIgnoreCase(url.getHost()) ||
                    "api.live.bilibili.com".equalsIgnoreCase(url.getHost()));
    }
    static boolean media(URL url) {
        if (!secure(url)) return false;
        String host = url.getHost().toLowerCase(Locale.ROOT);
        return host.endsWith(".bilivideo.com") || host.endsWith(".bilivideo.cn")
                || host.endsWith(".bilivideo.net") || host.endsWith(".mountaintoys.cn")
                || host.endsWith(".akamaized.net") || host.endsWith(".biliapi.net");
    }
    static boolean api(URL url) {
        if (credential(url) || media(url)) return true;
        if (!secure(url) || (url.getPort() != -1 && url.getPort() != 443)) return false;
        String host = url.getHost().toLowerCase(Locale.ROOT);
        return host.equals("www.bilibili.com") || host.equals("comment.bilibili.com")
                || host.endsWith(".hdslb.com") || host.endsWith(".bilivideo.com")
                || host.endsWith(".bilibili.tv");
    }
}
