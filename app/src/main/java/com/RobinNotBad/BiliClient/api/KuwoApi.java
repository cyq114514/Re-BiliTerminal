package com.RobinNotBad.BiliClient.api;

import com.RobinNotBad.BiliClient.model.KuwoAlbum;
import com.RobinNotBad.BiliClient.model.KuwoArtist;
import com.RobinNotBad.BiliClient.model.KuwoPlaylist;
import com.RobinNotBad.BiliClient.model.KuwoSong;
import com.RobinNotBad.BiliClient.model.VideoCard;
import com.RobinNotBad.BiliClient.util.NetWorkUtil;
import com.RobinNotBad.BiliClient.util.NetworkCallScope;
import com.RobinNotBad.BiliClient.util.SharedPreferencesUtil;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.net.InetAddress;
import java.net.Proxy;
import java.net.UnknownHostException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Random;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import okhttp3.Call;
import okhttp3.Dns;
import okhttp3.HttpUrl;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;

/**
 * 酷我音乐公开接口（非官方）：搜索歌曲/歌手/专辑/歌单、歌单与专辑详情、歌手作品、
 * 热搜、搜索建议、封面、取流链接（含 ekey 解密）与歌词。
 *
 * <p>实现参考公开的酷我移动端接口流程后按本项目风格重写：只用 OkHttp + org.json，
 * 不依赖第三方库、不携带账号 Cookie；所有方法在后台线程调用，异常交给调用方降级。
 *
 * <p>取流链接只在播放时按需获取（URL 有时效）；明文格式 mp3/flac/ogg/aac 可直接交给
 * 内置 ijkplayer 播放，加密格式（mflac/mgg 等）仅解密 ekey 返回，不参与本项目的播放选档。
 */
public final class KuwoApi {

    /** 歌手分隔符：与项目内其他平台的展示口径一致 */
    public static final String ARTIST_SEPARATOR = " / ";

    /** 用户在播放器「更多 → 音质」选择的品质键（如 2000.flac）；空串 = 自动（每首取最佳可用） */
    public static final String PREF_QUALITY = "kuwo_quality_preference";

    private static final String UA_SEARCH = "kwplayer_ar_9.2.2.1";
    private static final String UA_MOBI = "okhttp/4.10.0";
    private static final String UA_BROWSER = "Mozilla/5.0";
    private static final String REFERER_KUWO = "https://www.kuwo.cn/";

    private static final Pattern INFO_RE = Pattern.compile(
            "level:(\\w+),bitrate:(\\d+),format:(\\w+),size:([\\w.]+)");
    private static final Pattern SIZE_RE = Pattern.compile("(?i)^([\\d.]+)([kmg]?b)$");

    private static final Random RANDOM = new Random();
    private static volatile OkHttpClient sClient;

    private KuwoApi() {
    }

    // ==================== 数据容器 ====================

    /** 一页列表结果 */
    public static class Page<T> {
        public final List<T> items = new ArrayList<>();
        public boolean hasMore;
        public long total;
    }

    /** 歌单详情 + 当页歌曲 */
    public static class PlaylistResult {
        public KuwoPlaylist playlist = new KuwoPlaylist();
        public final Page<KuwoSong> songs = new Page<>();
    }

    /** 专辑详情 + 当页歌曲 */
    public static class AlbumResult {
        public KuwoAlbum album = new KuwoAlbum();
        public final Page<KuwoSong> songs = new Page<>();
    }

    /** 取流链接：url 为播放地址；加密格式时 ekey 为去掉 user 前缀后的真实密钥，否则为空串 */
    public static class DownloadLink {
        public String url = "";
        public String ekey = "";
    }

    // ==================== HTTP ====================

    /** 供下载器等模块复用的 HTTP 客户端（复用项目 TLS 兼容配置，不带 B 站 Cookie）。 */
    public static OkHttpClient httpClient() {
        return client();
    }

    private static OkHttpClient client() {
        OkHttpClient current = sClient;
        if (current != null) return current;
        synchronized (KuwoApi.class) {
            current = sClient;
            if (current == null) {
                // 禁用 OkHttp 自动跳转：自动 followSslRedirects 会允许 https->http 降级，
                // 也无法在跟跳前拦截跨域开放跳转与内网地址。统一由 executeSafeGet / 下载器手动逐跳校验。
                current = NetWorkUtil.setOkHttpSsl(new OkHttpClient.Builder())
                        .proxy(Proxy.NO_PROXY)
                        .dns(new PublicAddressDns())
                        .followRedirects(false)
                        .followSslRedirects(false)
                        .connectTimeout(10, TimeUnit.SECONDS)
                        .readTimeout(15, TimeUnit.SECONDS)
                        .writeTimeout(15, TimeUnit.SECONDS)
                        .build();
                sClient = current;
            }
        }
        return current;
    }

    /**
     * 下载器取消/超时用的请求控制：把正在执行的 OkHttp Call 暴露给调用方，
     * 取消时调用 {@link Call#cancel()} 能立刻打断阻塞中的连接/读取（不必等读超时）。
     */
    public interface RequestControl {
        boolean isCancelled();

        void attach(Call call);
    }

    private static String get(String url, String userAgent, String referer) throws IOException {
        return get(url, userAgent, referer, null);
    }

    private static String get(String url, String userAgent, String referer, RequestControl control)
            throws IOException {
        try (Response response = executeSafeGet(url, userAgent, referer, control)) {
            if (!response.isSuccessful() || response.body() == null) {
                throw new IOException("HTTP " + response.code());
            }
            String body = response.body().string();
            if (isCancelled(control)) throw new IOException("已取消");
            return body;
        }
    }

    /**
     * 手动安全 GET（最多 3 次跳转）：每跳只走 https + 443 + 公网域名/IP，跳转目标必须在同根域或酷我域内。
     * 返回的 Response 由调用方负责关闭（不在非重定向分支关闭它）。
     */
    private static Response executeSafeGet(String url, String userAgent, String referer,
                                           RequestControl control) throws IOException {
        HttpUrl current = safeStreamUrl(url);
        if (current == null) throw new IOException("请求地址不安全或无效");
        for (int hop = 0; hop <= 3; hop++) {
            if (isCancelled(control)) throw new IOException("已取消");
            Request.Builder builder = new Request.Builder().url(current).header("User-Agent", userAgent);
            if (referer != null) builder.header("Referer", referer);
            // 绑定当前线程 withCallScope 的 NetworkCallScope：scope 取消时立即 Call.cancel() 打断阻塞读。
            Call call = NetworkCallScope.scopedCall(client(), builder.build());
            if (control != null) control.attach(call);
            Response response = null;
            try {
                response = call.execute();
                if (isCancelled(control)) throw new IOException("已取消");
                if (response.isRedirect()) {
                    String location = response.header("Location");
                    HttpUrl next = safeStreamRedirect(current, location);
                    if (next == null) {
                        throw new IOException("拒绝不安全的请求重定向");
                    }
                    response.close();
                    response = null;
                    current = next;
                    continue;
                }
                Response done = response;
                response = null;
                return done;
            } catch (IOException | RuntimeException e) {
                if (isCancelled(control)) throw new IOException("已取消");
                throw e;
            } finally {
                if (response != null) response.close();
            }
        }
        throw new IOException("请求重定向次数过多");
    }

    private static byte[] getBytes(String url, String userAgent, String referer,
                                   RequestControl control) throws IOException {
        try (Response response = executeSafeGet(url, userAgent, referer, control)) {
            if (!response.isSuccessful() || response.body() == null) {
                throw new IOException("HTTP " + response.code());
            }
            byte[] bytes = response.body().bytes();
            if (isCancelled(control)) throw new IOException("已取消");
            return bytes;
        }
    }

    private static boolean isCancelled(RequestControl control) {
        return (control != null && control.isCancelled())
                || NetworkCallScope.cancellingScope() || Thread.currentThread().isInterrupted();
    }

    // ==================== 下载/流媒体 URL 与重定向安全策略 ====================

    /**
     * 实际连接地址守卫：OkHttp 在建立连接前调用 {@link #lookup(String)}，对解析出的每个
     * {@link InetAddress} 都要求是公网单播地址。即使域名看起来合法，只要 DNS 返回环回、
     * 私网、链路本地、CGNAT、保留段或 IPv4 映射的非公网地址，也会在连接前被拒绝。
     */
    public static final class PublicAddressDns implements Dns {
        private final Dns delegate;

        public PublicAddressDns() {
            this(Dns.SYSTEM);
        }

        PublicAddressDns(Dns delegate) {
            this.delegate = delegate;
        }

        @Override
        public List<InetAddress> lookup(String hostname) throws UnknownHostException {
            if (!isSafePublicCdnHost(hostname)) {
                throw new UnknownHostException("untrusted host");
            }
            if (delegate == null) throw new UnknownHostException("no resolver");
            List<InetAddress> addresses = delegate.lookup(hostname);
            if (addresses == null || addresses.isEmpty()) {
                throw new UnknownHostException("empty address list");
            }
            for (InetAddress address : addresses) {
                if (!isPublicAddress(address)) {
                    throw new UnknownHostException("non-public address blocked");
                }
            }
            return addresses;
        }
    }

    /** 仅允许公网单播地址；拒绝环回/私网/链路本地/CGNAT/组播/保留段/IPv4 映射内网地址。 */
    static boolean isPublicAddress(InetAddress address) {
        if (address == null) return false;
        byte[] raw = address.getAddress();
        if (raw == null || (raw.length != 4 && raw.length != 16)) return false;
        if (address.isAnyLocalAddress() || address.isLoopbackAddress()
                || address.isLinkLocalAddress() || address.isSiteLocalAddress()
                || address.isMulticastAddress()) {
            return false;
        }
        if (raw.length == 4) return isPublicIpv4(raw, 0);
        // IPv4 映射 ::ffff:a.b.c.d / IPv4 兼容 ::a.b.c.d 按内嵌 IPv4 判断
        boolean prefixZero = true;
        for (int i = 0; i < 10; i++) {
            if (raw[i] != 0) {
                prefixZero = false;
                break;
            }
        }
        if (prefixZero && ((raw[10] == (byte) 0xff && raw[11] == (byte) 0xff)
                || (raw[10] == 0 && raw[11] == 0))) {
            return isPublicIpv4(raw, 12);
        }
        int first = raw[0] & 0xff;
        int second = raw[1] & 0xff;
        if ((first & 0xfe) == 0xfc) return false; // fc00::/7 unique local
        if (first == 0x20 && second == 0x01
                && (raw[2] & 0xff) == 0x0d && (raw[3] & 0xff) == 0xb8) return false; // 2001:db8::/32
        if (first == 0x20 && second == 0x01 && raw[2] == 0 && raw[3] == 0) return false; // 2001::/32 Teredo
        if (first == 0x20 && second == 0x02) return false; // 2002::/16 6to4
        boolean discard = first == 0x01 && second == 0x00;
        if (discard) {
            for (int i = 2; i < 16; i++) {
                if (raw[i] != 0) {
                    discard = false;
                    break;
                }
            }
        }
        return !discard; // 100::/64 discard-only
    }

    private static boolean isPublicIpv4(byte[] raw, int offset) {
        int a = raw[offset] & 0xff;
        int b = raw[offset + 1] & 0xff;
        int c = raw[offset + 2] & 0xff;
        if (a == 0 || a == 10 || a == 127 || a >= 224) return false; // 0/8, 10/8, loopback, multicast/reserved
        if (a == 100 && b >= 64 && b <= 127) return false; // CGNAT 100.64/10
        if (a == 169 && b == 254) return false; // link-local
        if (a == 172 && b >= 16 && b <= 31) return false; // private 172.16/12
        if (a == 192 && b == 0 && (c == 0 || c == 2)) return false; // 192.0.0/24, TEST-NET-1
        if (a == 192 && b == 88 && c == 99) return false; // 6to4 relay anycast
        if (a == 192 && b == 168) return false; // private
        if (a == 198 && (b == 18 || b == 19)) return false; // benchmark 198.18/15
        if (a == 198 && b == 51 && c == 100) return false; // TEST-NET-2
        if (a == 203 && b == 0 && c == 113) return false; // TEST-NET-3
        return true;
    }

    /**
     * 可信初始 origin / 跳转主机策略：只接受酷我自有注册域（{@code kuwo.cn} 及其子域）的合法 DNS 名称。
     * 纯字符串判断不做 DNS 查询；拒绝 IP 字面量、数字/八进制/十六进制别名、userinfo、外域与仿冒后缀。
     */
    public static boolean isSafePublicCdnHost(String rawHost) {
        if (rawHost == null) return false;
        String host = rawHost.toLowerCase(Locale.US);
        if (host.isEmpty() || host.length() > 253) return false;
        if (host.startsWith(".") || host.endsWith(".") || host.contains("..")) return false;
        if (!isKuwoDomain(host)) return false;
        int labelStart = 0;
        for (int i = 0; i <= host.length(); i++) {
            char ch = i == host.length() ? '.' : host.charAt(i);
            if (ch == '.') {
                int len = i - labelStart;
                if (len <= 0 || len > 63) return false;
                char first = host.charAt(labelStart);
                char last = host.charAt(i - 1);
                if (!isAsciiAlnum(first) || !isAsciiAlnum(last)) return false;
                boolean allDigits = true;
                for (int j = labelStart; j < i; j++) {
                    char c = host.charAt(j);
                    if (!((c >= 'a' && c <= 'z') || (c >= '0' && c <= '9') || c == '-')) return false;
                    if (c < '0' || c > '9') allDigits = false;
                }
                if (allDigits) return false; // 纯数字标签/数字别名
                labelStart = i + 1;
            }
        }
        return true;
    }

    private static boolean isAsciiAlnum(char c) {
        return (c >= 'a' && c <= 'z') || (c >= '0' && c <= '9');
    }

    /** URL 原始文本只允许可见 ASCII，禁止反斜杠、空白与控制字符，避免解析器歧义绕过主机检查。 */
    private static boolean isCleanUrlText(String raw) {
        if (raw == null || raw.isEmpty()) return false;
        for (int i = 0; i < raw.length(); i++) {
            char c = raw.charAt(i);
            if (c <= 0x20 || c >= 0x7f || c == '\\') return false;
        }
        return true;
    }

    /** authority（scheme:// 或 // 之后、路径/查询/片段之前）不得含 userinfo、百分号编码或反斜杠。 */
    private static boolean hasSafeAuthority(String raw) {
        int start = -1;
        int scheme = raw.indexOf("://");
        if (scheme >= 0) {
            start = scheme + 3;
        } else if (raw.startsWith("//")) {
            start = 2;
        } else {
            return true; // 相对路径没有 authority
        }
        int end = raw.length();
        for (int i = start; i < raw.length(); i++) {
            char c = raw.charAt(i);
            if (c == '/' || c == '?' || c == '#') {
                end = i;
                break;
            }
        }
        if (end <= start) return false;
        for (int i = start; i < end; i++) {
            char c = raw.charAt(i);
            if (c == '@' || c == '%' || c == '\\') return false;
        }
        return true;
    }

    /** 把接口返回的 http(s) 流媒体直链规范为可信酷我域 https:443，拒绝 userinfo/别名/仿冒域/非标端口。 */
    public static HttpUrl safeStreamUrl(String raw) {
        if (raw == null) return null;
        String trimmed = raw.trim();
        if (!isCleanUrlText(trimmed)) return null;
        String lower = trimmed.toLowerCase(Locale.US);
        if (!lower.startsWith("http://") && !lower.startsWith("https://")) return null;
        if (!hasSafeAuthority(trimmed)) return null;
        HttpUrl url = HttpUrl.parse(trimmed);
        if (url == null) return null;
        if (!url.username().isEmpty() || !url.password().isEmpty()) return null;
        if ("http".equals(url.scheme())) {
            if (url.port() != 80) return null;
            url = url.newBuilder().scheme("https").port(443).build();
        }
        if (!url.isHttps() || url.port() != 443) return null;
        if (!url.username().isEmpty() || !url.password().isEmpty()) return null;
        if (!isSafePublicCdnHost(url.host())) return null;
        return url;
    }

    /**
     * 下载/播放流重定向策略：origin 必须是可信酷我域 https:443，目标必须是可信酷我域 https:443，
     * 拒绝 http 降级、非 443 端口、userinfo、IP/数字别名、外域与跨注册域跳转。
     */
    public static HttpUrl safeStreamRedirect(HttpUrl origin, String location) {
        if (origin == null || location == null) return null;
        if (!isTrustedStreamOrigin(origin)) return null;
        String loc = location.trim();
        if (!isCleanUrlText(loc)) return null;
        if (!hasSafeAuthority(loc)) return null;
        HttpUrl target = origin.resolve(loc);
        if (target == null || !target.isHttps() || target.port() != 443) return null;
        if (!target.username().isEmpty() || !target.password().isEmpty()) return null;
        if (!isSafePublicCdnHost(target.host())) return null;
        return target;
    }

    private static boolean isTrustedStreamOrigin(HttpUrl origin) {
        return origin != null && origin.isHttps() && origin.port() == 443
                && origin.username().isEmpty() && origin.password().isEmpty()
                && isSafePublicCdnHost(origin.host());
    }

    private static boolean isKuwoDomain(String host) {
        return host.equals("kuwo.cn") || host.endsWith(".kuwo.cn");
    }

    private static JSONObject getJson(String url, String userAgent, String referer)
            throws IOException, JSONException {
        return new JSONObject(get(url, userAgent, referer));
    }

    private static JSONObject getJson(String url, String userAgent, String referer,
                                      RequestControl control) throws IOException, JSONException {
        return new JSONObject(get(url, userAgent, referer, control));
    }

    // ==================== 搜索 ====================

    /**
     * 搜索歌曲。
     *
     * @param keyword 关键词
     * @param page    页码，从 1 开始
     * @param limit   每页数量
     */
    public static Page<KuwoSong> searchSongs(String keyword, int page, int limit)
            throws IOException, JSONException {
        JSONObject data = searchRequest(keyword, page, limit, "music");
        Page<KuwoSong> result = new Page<>();
        JSONArray array = data.optJSONArray("abslist");
        if (array == null) return result;
        for (int i = 0; i < array.length(); i++) {
            JSONObject item = array.optJSONObject(i);
            if (item == null) continue;
            KuwoSong song = parseSong(item, ARTIST_SEPARATOR);
            if (song != null) result.items.add(song);
        }
        result.total = optLong(data, "TOTAL", "total");
        result.hasMore = array.length() > 0
                && (long) (Math.max(1, page) - 1) * limit + array.length() < result.total;
        return result;
    }

    /** 搜索歌手。 */
    public static Page<KuwoArtist> searchArtists(String keyword, int page, int limit)
            throws IOException, JSONException {
        JSONObject data = searchRequest(keyword, page, limit, "artist");
        Page<KuwoArtist> result = new Page<>();
        JSONArray array = data.optJSONArray("abslist");
        if (array == null) return result;
        for (int i = 0; i < array.length(); i++) {
            JSONObject item = array.optJSONObject(i);
            if (item == null) continue;
            KuwoArtist artist = parseArtist(item);
            if (artist != null) result.items.add(artist);
        }
        result.total = optLong(data, "TOTAL", "total");
        result.hasMore = array.length() > 0
                && (long) (Math.max(1, page) - 1) * limit + array.length() < result.total;
        return result;
    }

    /** 搜索专辑。 */
    public static Page<KuwoAlbum> searchAlbums(String keyword, int page, int limit)
            throws IOException, JSONException {
        JSONObject data = searchRequest(keyword, page, limit, "album");
        Page<KuwoAlbum> result = new Page<>();
        JSONArray array = data.optJSONArray("albumlist");
        if (array == null) array = data.optJSONArray("abslist");
        if (array == null) return result;
        for (int i = 0; i < array.length(); i++) {
            JSONObject item = array.optJSONObject(i);
            if (item == null) continue;
            KuwoAlbum album = parseAlbum(item);
            if (album != null) result.items.add(album);
        }
        result.total = optLong(data, "total", "TOTAL");
        result.hasMore = array.length() > 0
                && (long) (Math.max(1, page) - 1) * limit + array.length() < result.total;
        return result;
    }

    /** 搜索歌单。 */
    public static Page<KuwoPlaylist> searchPlaylists(String keyword, int page, int limit)
            throws IOException, JSONException {
        JSONObject data = searchRequest(keyword, page, limit, "playlist");
        Page<KuwoPlaylist> result = new Page<>();
        JSONArray array = data.optJSONArray("abslist");
        if (array == null) return result;
        for (int i = 0; i < array.length(); i++) {
            JSONObject item = array.optJSONObject(i);
            if (item == null) continue;
            KuwoPlaylist playlist = parsePlaylist(item);
            if (playlist != null) result.items.add(playlist);
        }
        result.total = optLong(data, "TOTAL", "total");
        result.hasMore = array.length() > 0
                && (long) (Math.max(1, page) - 1) * limit + array.length() < result.total;
        return result;
    }

    private static JSONObject searchRequest(String keyword, int page, int limit, String type)
            throws IOException, JSONException {
        HttpUrl base = HttpUrl.parse("https://search.kuwo.cn/r.s");
        if (base == null) throw new IOException("搜索地址无效");
        HttpUrl url = base.newBuilder()
                .addQueryParameter("client", "kt")
                .addQueryParameter("all", keyword == null ? "" : keyword)
                .addQueryParameter("ft", type)
                .addQueryParameter("encoding", "utf8")
                .addQueryParameter("rformat", "json")
                .addQueryParameter("pcjson", "1")
                .addQueryParameter("itemset", "web_2013")
                .addQueryParameter("vipver", "1")
                .addQueryParameter("newver", "1")
                .addQueryParameter("mobi", "1")
                .addQueryParameter("pn", String.valueOf(Math.max(0, page - 1)))
                .addQueryParameter("rn", String.valueOf(Math.max(1, limit)))
                .build();
        return getJson(url.toString(), UA_SEARCH, null);
    }

    // ==================== 歌单 / 专辑 / 歌手 ====================

    /**
     * 从用户输入中提取歌单 ID：支持纯数字、{@code kuwo.cn/playlist_detail/<id>}、
     * {@code m.kuwo.cn/h5app/playlist/<id>} 等链接形式。失败返回空串。
     */
    public static String extractPlaylistId(String input) {
        if (input == null) return "";
        String trimmed = input.trim();
        if (trimmed.isEmpty()) return "";
        if (allDigits(trimmed)) return trimmed;
        HttpUrl url = HttpUrl.parse(trimmed);
        if (url == null) return "";
        List<String> segments = url.pathSegments();
        for (int i = 0; i + 1 < segments.size(); i++) {
            String segment = segments.get(i);
            if ("playlist_detail".equals(segment) || "playlist".equals(segment)) {
                String candidate = segments.get(i + 1);
                if (candidate != null && candidate.endsWith(".html")) {
                    candidate = candidate.substring(0, candidate.length() - 5);
                }
                if (candidate != null && allDigits(candidate)) return candidate;
            }
        }
        return "";
    }

    /** 获取歌单详情与当页歌曲（分页 {@code pn} 从 0 开始，这里 page 从 1 开始）。 */
    public static PlaylistResult fetchPlaylist(String playlistId, int page, int limit)
            throws IOException, JSONException {
        if (playlistId == null || !allDigits(playlistId.trim())) {
            throw new IOException("无效的歌单 ID");
        }
        String pid = playlistId.trim();
        HttpUrl base = HttpUrl.parse("https://nplserver.kuwo.cn/pl.svc");
        if (base == null) throw new IOException("歌单地址无效");
        HttpUrl url = base.newBuilder()
                .addQueryParameter("op", "getlistinfo")
                .addQueryParameter("pid", pid)
                .addQueryParameter("pn", String.valueOf(Math.max(1, page) - 1))
                .addQueryParameter("rn", String.valueOf(Math.max(1, limit)))
                .addQueryParameter("encode", "utf8")
                .addQueryParameter("keyset", "pl2012")
                .addQueryParameter("identity", "kuwo")
                .addQueryParameter("pcmp4", "1")
                .addQueryParameter("vipver", "MUSIC_9.0.5.0_W1")
                .addQueryParameter("newver", "1")
                .build();
        JSONObject data = getJson(url.toString(), UA_BROWSER, REFERER_KUWO);
        String result = data.optString("result", "");
        if (!"ok".equals(result)) throw new IOException("酷我歌单接口错误: result=" + result);

        PlaylistResult out = new PlaylistResult();
        KuwoPlaylist playlist = new KuwoPlaylist();
        playlist.id = pid;
        playlist.name = optString(data, "title");
        playlist.creator = optString(data, "uname");
        playlist.coverUrl = httpsUrl(optString(data, "pic"));
        playlist.songCount = optLong(data, "total");
        playlist.playCount = optLong(data, "playnum");
        out.playlist = playlist;

        JSONArray list = data.optJSONArray("musiclist");
        if (list != null) {
            for (int i = 0; i < list.length(); i++) {
                JSONObject item = list.optJSONObject(i);
                if (item == null) continue;
                KuwoSong song = parseSong(item, ARTIST_SEPARATOR);
                if (song != null) out.songs.items.add(song);
            }
        }
        out.songs.total = playlist.songCount;
        out.songs.hasMore = list != null && list.length() > 0
                && (long) (Math.max(1, page) - 1) * limit + list.length() < out.songs.total;
        return out;
    }

    /** 获取专辑详情与当页歌曲。 */
    public static AlbumResult fetchAlbum(String albumId, int page, int limit)
            throws IOException, JSONException {
        if (albumId == null || !allDigits(albumId.trim())) {
            throw new IOException("无效的专辑 ID");
        }
        String id = albumId.trim();
        HttpUrl base = HttpUrl.parse("https://search.kuwo.cn/r.s");
        if (base == null) throw new IOException("专辑地址无效");
        HttpUrl url = base.newBuilder()
                .addQueryParameter("pn", String.valueOf(Math.max(1, page) - 1))
                .addQueryParameter("rn", String.valueOf(Math.max(1, limit)))
                .addQueryParameter("albumid", id)
                .addQueryParameter("stype", "albuminfo")
                .addQueryParameter("sortby", "0")
                .addQueryParameter("alflac", "1")
                .addQueryParameter("show_copyright_off", "1")
                .addQueryParameter("pcmp4", "1")
                .addQueryParameter("encoding", "utf8")
                .addQueryParameter("plat", "pc")
                .addQueryParameter("vipver", "MUSIC_9.1.0")
                .addQueryParameter("newver", "1")
                .addQueryParameter("pcjson", "1")
                .build();
        JSONObject data = getJson(url.toString(), UA_BROWSER, null);

        AlbumResult out = new AlbumResult();
        KuwoAlbum album = parseAlbum(data);
        if (album == null) {
            album = new KuwoAlbum();
            album.id = id;
        }
        if (album.id.isEmpty()) album.id = id;
        out.album = album;

        JSONArray list = data.optJSONArray("musiclist");
        if (list != null) {
            for (int i = 0; i < list.length(); i++) {
                JSONObject item = list.optJSONObject(i);
                if (item == null) continue;
                KuwoSong song = parseSong(item, ARTIST_SEPARATOR);
                if (song == null) continue;
                // 专辑接口的歌曲条目不带封面，统一用专辑封面兜底
                if (song.coverUrl.isEmpty()) song.coverUrl = album.coverUrl;
                if (song.album.isEmpty()) song.album = album.name;
                out.songs.items.add(song);
            }
        }
        out.songs.total = optLong(data, "songnum", "total");
        out.songs.hasMore = list != null && list.length() > 0
                && (long) (Math.max(1, page) - 1) * limit + list.length() < out.songs.total;
        return out;
    }

    /** 分页获取歌手歌曲。 */
    public static Page<KuwoSong> fetchArtistSongs(long artistId, int page, int limit)
            throws IOException, JSONException {
        JSONObject data = artistRequest(artistId, page, limit, false);
        Page<KuwoSong> result = new Page<>();
        JSONArray list = data.optJSONArray("musiclist");
        if (list == null) return result;
        for (int i = 0; i < list.length(); i++) {
            JSONObject item = list.optJSONObject(i);
            if (item == null) continue;
            KuwoSong song = parseSong(item, ARTIST_SEPARATOR);
            if (song != null) result.items.add(song);
        }
        result.total = optLong(data, "total", "TOTAL");
        result.hasMore = list.length() > 0
                && (long) (Math.max(1, page) - 1) * limit + list.length() < result.total;
        return result;
    }

    /** 分页获取歌手专辑。 */
    public static Page<KuwoAlbum> fetchArtistAlbums(long artistId, int page, int limit)
            throws IOException, JSONException {
        JSONObject data = artistRequest(artistId, page, limit, true);
        Page<KuwoAlbum> result = new Page<>();
        JSONArray list = data.optJSONArray("albumlist");
        if (list == null) return result;
        for (int i = 0; i < list.length(); i++) {
            JSONObject item = list.optJSONObject(i);
            if (item == null) continue;
            KuwoAlbum album = parseAlbum(item);
            if (album != null) result.items.add(album);
        }
        result.total = optLong(data, "total", "TOTAL");
        result.hasMore = list.length() > 0
                && (long) (Math.max(1, page) - 1) * limit + list.length() < result.total;
        return result;
    }

    private static JSONObject artistRequest(long artistId, int page, int limit, boolean albums)
            throws IOException, JSONException {
        if (artistId <= 0) throw new IOException("无效的歌手 ID");
        HttpUrl base = HttpUrl.parse("https://search.kuwo.cn/r.s");
        if (base == null) throw new IOException("歌手地址无效");
        HttpUrl url = base.newBuilder()
                .addQueryParameter("artistid", String.valueOf(artistId))
                .addQueryParameter("pn", String.valueOf(Math.max(1, page) - 1))
                .addQueryParameter("rn", String.valueOf(Math.max(1, limit)))
                .addQueryParameter("stype", albums ? "albumlist" : "artist2music")
                .addQueryParameter("sortby", albums ? "1" : "0")
                .addQueryParameter("alflac", "1")
                .addQueryParameter("show_copyright_off", "1")
                .addQueryParameter("pcmp4", "1")
                .addQueryParameter("encoding", "utf8")
                .addQueryParameter("plat", "pc")
                .addQueryParameter("vipver", "MUSIC_9.1.0")
                .addQueryParameter("newver", "1")
                .addQueryParameter("pcjson", "1")
                .build();
        return getJson(url.toString(), UA_BROWSER, null);
    }

    // ==================== 热搜 / 建议 / 封面 ====================

    /** 获取酷我热搜关键词（最多 30 条）。 */
    public static List<String> fetchHotKeywords() throws IOException, JSONException {
        HttpUrl base = HttpUrl.parse("https://hotword.kuwo.cn/hotword.s");
        if (base == null) throw new IOException("热搜地址无效");
        HttpUrl url = base.newBuilder()
                .addQueryParameter("prod", "kwplayer_ar_9.3.0.1")
                .addQueryParameter("corp", "kuwo")
                .addQueryParameter("newver", "2")
                .addQueryParameter("vipver", "9.3.0.1")
                .addQueryParameter("source", "kwplayer_ar_9.3.0.1_40.apk")
                .addQueryParameter("p2p", "1")
                .addQueryParameter("notrace", "0")
                .addQueryParameter("uid", "0")
                .addQueryParameter("plat", "kwplayer_ar")
                .addQueryParameter("rformat", "json")
                .addQueryParameter("encoding", "utf8")
                .addQueryParameter("tabid", "1")
                .build();
        JSONObject data = getJson(url.toString(), UA_MOBI, null);
        List<String> keywords = new ArrayList<>();
        JSONArray array = data.optJSONArray("tagvalue");
        if (array != null) {
            for (int i = 0; i < array.length() && keywords.size() < 30; i++) {
                JSONObject item = array.optJSONObject(i);
                if (item == null) continue;
                String key = item.optString("key", "").trim();
                if (!key.isEmpty()) keywords.add(key);
            }
        }
        return keywords;
    }

    /** 获取搜索建议（按输入关键词）。 */
    public static List<String> fetchSuggestions(String keyword) throws IOException, JSONException {
        List<String> result = new ArrayList<>();
        if (keyword == null || keyword.trim().isEmpty()) return result;
        HttpUrl base = HttpUrl.parse("https://tips.kuwo.cn/t.s");
        if (base == null) throw new IOException("建议地址无效");
        HttpUrl url = base.newBuilder()
                .addQueryParameter("corp", "kuwo")
                .addQueryParameter("newver", "3")
                .addQueryParameter("p2p", "1")
                .addQueryParameter("notrace", "0")
                .addQueryParameter("c", "mbox")
                .addQueryParameter("w", keyword.trim())
                .addQueryParameter("encoding", "utf8")
                .addQueryParameter("rformat", "json")
                .build();
        JSONObject data = getJson(url.toString(), UA_BROWSER, REFERER_KUWO);
        String status = data.optString("STATUS", "");
        if (!"OK".equals(status)) throw new IOException("建议接口错误: STATUS=" + status);
        JSONArray items = data.optJSONArray("WORDITEMS");
        if (items == null) return result;
        Set<String> seen = new LinkedHashSet<>();
        for (int i = 0; i < items.length(); i++) {
            JSONObject item = items.optJSONObject(i);
            if (item == null) continue;
            String word = item.optString("RELWORD", "").trim();
            if (!word.isEmpty()) seen.add(word);
        }
        result.addAll(seen);
        return result;
    }

    /** 按歌曲数字 ID 取封面（接口响应体是纯文本图片 URL）。 */
    public static String fetchCoverUrl(long rid) throws IOException {
        if (rid <= 0) throw new IOException("无效的歌曲 ID");
        HttpUrl base = HttpUrl.parse("https://artistpicserver.kuwo.cn/pic.web");
        if (base == null) throw new IOException("封面地址无效");
        HttpUrl url = base.newBuilder()
                .addQueryParameter("corp", "kuwo")
                .addQueryParameter("type", "rid_pic")
                .addQueryParameter("pictype", "500")
                .addQueryParameter("size", "500")
                .addQueryParameter("rid", String.valueOf(rid))
                .build();
        String text = get(url.toString(), UA_BROWSER, REFERER_KUWO).trim();
        if (text.startsWith("http://") || text.startsWith("https://")) return text;
        throw new IOException("封面响应无效");
    }

    // ==================== 取流链接 ====================

    /**
     * 获取指定歌曲指定品质的播放/下载直链与解密密钥。
     *
     * <p>校验响应中的 bitrate / format 与请求一致；不一致（常见于接口偶发回落默认档）时
     * 换一组随机参数重试，最多 3 次。加密格式（mflac / mgg）会返回解密后的 ekey。
     */
    public static DownloadLink getDownloadLink(long rid, int bitrate, String format)
            throws IOException, JSONException {
        return getDownloadLink(rid, bitrate, format, null);
    }

    /** 同 {@link #getDownloadLink(long, int, String)}，支持取消/打断进行中的取流请求。 */
    public static DownloadLink getDownloadLink(long rid, int bitrate, String format,
                                               RequestControl control)
            throws IOException, JSONException {
        if (rid <= 0) throw new IOException("无效的歌曲 ID");
        if (format == null || format.trim().isEmpty()) throw new IOException("无效的音质格式");
        String fmt = format.trim();
        IOException lastMismatch = null;
        for (int attempt = 0; attempt < 3; attempt++) {
            if (isCancelled(control)) throw new IOException("已取消");
            long user = RANDOM.nextInt() & 0xFFFFFFFFL;
            if (user == 0) user = 1;
            String userStr = Long.toString(user);
            String androidId = String.format(Locale.US, "%016x", RANDOM.nextLong());
            HttpUrl base = HttpUrl.parse("https://mobi.kuwo.cn/mobi.s");
            if (base == null) throw new IOException("取流地址无效");
            HttpUrl url = base.newBuilder()
                    .addQueryParameter("f", "web")
                    .addQueryParameter("user", userStr)
                    .addQueryParameter("android_id", androidId)
                    .addQueryParameter("source", "kwplayer_ar_5.1.0.0_B_jiakong_vh.apk")
                    .addQueryParameter("type", "convert_url_with_sign")
                    .addQueryParameter("from", "PC")
                    .addQueryParameter("rid", String.valueOf(rid))
                    .addQueryParameter("br", bitrate + "k" + fmt)
                    .addQueryParameter("format", fmt)
                    .build();
            JSONObject root = getJson(url.toString(), UA_MOBI, REFERER_KUWO, control);
            int code = root.optInt("code", -1);
            if (code != 200) {
                throw new IOException("酷我接口错误: code=" + code + ", msg=" + root.optString("msg", ""));
            }
            JSONObject data = root.optJSONObject("data");
            if (data == null) throw new IOException("响应缺少 data 字段");
            int respBitrate = data.optInt("bitrate", 0);
            String respFormat = data.optString("format", "");
            if (respBitrate != bitrate || !respFormat.equals(fmt)) {
                lastMismatch = new IOException("音质不可用: 请求 " + bitrate + "k " + fmt
                        + "，返回 " + respBitrate + "k " + respFormat);
                continue;
            }
            String linkUrl = data.optString("url", "");
            if (linkUrl.isEmpty()) throw new IOException("下载链接为空");
            DownloadLink link = new DownloadLink();
            // 接口返回的 CDN 直链可能是 http://，统一改 https，避免 Android 9+ 明文策略拦截
            HttpUrl safeLink = safeStreamUrl(linkUrl);
            if (safeLink == null) throw new IOException("下载链接不安全或无效: host=" + url.host());
            link.url = safeLink.toString();
            if (isEncryptedFormat(fmt)) {
                String rawEkey = data.optString("ekey", "");
                if (!rawEkey.isEmpty()) {
                    try {
                        link.ekey = KuwoDes.decryptEkey(rawEkey, userStr);
                    } catch (IllegalArgumentException e) {
                        throw new IOException("ekey 解密失败: " + e.getMessage());
                    }
                }
            }
            return link;
        }
        throw lastMismatch != null ? lastMismatch : new IOException("获取播放链接失败");
    }

    /**
     * 按品质优先级依次请求直链，供内置播放器在首个地址失败时切换下一条。
     *
     * @param rid         歌曲数字 ID
     * @param qualityKeys 来自 {@link #playableQualityKeys(KuwoSong)} 的品质键（{@code bitrate.format}）
     * @return 至少一条可用 URL；全部失败抛 {@link IOException}
     */
    public static List<String> resolvePlayUrls(long rid, List<String> qualityKeys) throws IOException {
        return resolvePlayUrls(rid, qualityKeys, null);
    }

    /** 同 {@link #resolvePlayUrls(long, List)}，支持取消；取消会立即中断正在进行的取流与候选重试。 */
    public static List<String> resolvePlayUrls(long rid, List<String> qualityKeys,
                                              RequestControl control) throws IOException {
        List<String> keys = new ArrayList<>();
        if (qualityKeys != null) {
            for (String key : qualityKeys) {
                if (key != null && !key.isEmpty() && !keys.contains(key)) keys.add(key);
            }
        }
        if (keys.isEmpty()) {
            // 列表条目缺品质信息时的兜底：先 320k mp3，失败再 128k
            keys.add("320.mp3");
            keys.add("128.mp3");
        }
        List<String> urls = new ArrayList<>();
        IOException lastError = null;
        int tried = 0;
        for (String key : keys) {
            if (isCancelled(control)) throw new IOException("已取消");
            if (urls.size() >= 2 || tried >= 3) break;
            // 加密格式（mflac/mgg）返回的是加密字节流，不能直接交给播放器；
            // 由 KuwoQmc 下载解密路径处理，这里只取可直连的明文档
            if (isEncryptedQualityKey(key)) continue;
            int dot = key.lastIndexOf('.');
            if (dot <= 0 || dot == key.length() - 1) continue;
            int bitrate;
            try {
                bitrate = Integer.parseInt(key.substring(0, dot));
            } catch (NumberFormatException e) {
                continue;
            }
            String format = key.substring(dot + 1);
            tried++;
            try {
                DownloadLink link = getDownloadLink(rid, bitrate, format, control);
                if (!link.url.isEmpty() && !urls.contains(link.url)) urls.add(link.url);
            } catch (IOException e) {
                if (isCancelled(control)) throw new IOException("已取消");
                lastError = e;
            } catch (JSONException e) {
                if (isCancelled(control)) throw new IOException("已取消");
                lastError = new IOException("解析取流响应失败: " + e.getMessage());
            }
        }
        if (isCancelled(control)) throw new IOException("已取消");
        if (urls.isEmpty()) {
            throw lastError != null ? lastError : new IOException("无法获取播放链接");
        }
        return urls;
    }

    /**
     * 从歌曲品质中挑出可播放的档位并按偏好排序：
     * Hi-Res/无损 FLAC > 臻品（mflac，播放时解密到本地）> 320k mp3 > 高码率 ogg > …。
     * 未知格式（mp4 视频流、臻品全景声等无法处理的封装）不参与选档。
     * 加密格式（mflac/mgg）播放前由 {@link KuwoQmc} 解密成普通 flac/ogg，不再被丢掉。
     */
    public static List<String> playableQualityKeys(KuwoSong song) {
        List<String> keys = new ArrayList<>();
        if (song == null || song.qualities == null) return keys;
        List<KuwoSong.Quality> playable = new ArrayList<>();
        for (KuwoSong.Quality quality : song.qualities) {
            if (quality != null && qualityRank(quality) < 99) playable.add(quality);
        }
        Collections.sort(playable, new Comparator<KuwoSong.Quality>() {
            @Override
            public int compare(KuwoSong.Quality left, KuwoSong.Quality right) {
                int byRank = Integer.compare(qualityRank(left), qualityRank(right));
                if (byRank != 0) return byRank;
                return Integer.compare(right.bitrate, left.bitrate);
            }
        });
        for (KuwoSong.Quality quality : playable) {
            String key = quality.key();
            if (!keys.contains(key)) keys.add(key);
        }
        return keys;
    }

    private static int qualityRank(KuwoSong.Quality quality) {
        String format = quality.format == null ? "" : quality.format.toLowerCase(Locale.ROOT);
        if ("flac".equals(format)) {
            if (quality.bitrate >= 4000) return 0; // Hi-Res
            if (quality.bitrate >= 2000) return 1; // 无损 FLAC
            return 99;
        }
        // 加密无损：优先体积较小的 2 声道档，其次 5.1 / 母带，最后全景声 ogg；
        // 都没有明文无损时才作为默认档
        if ("mflac".equals(format)) {
            if (quality.bitrate == 20201) return 2;
            if (quality.bitrate == 20501) return 3;
            if (quality.bitrate == 20900) return 4;
            return 5;
        }
        if ("mgg".equals(format)) {
            return quality.bitrate == 24000 ? 6 : 7;
        }
        if ("mp3".equals(format)) {
            if (quality.bitrate >= 320) return 8;
            if (quality.bitrate >= 128) return 11;
            return 99;
        }
        if ("ogg".equals(format)) {
            if (quality.bitrate >= 300) return 9;
            if (quality.bitrate >= 192) return 10;
            if (quality.bitrate >= 100) return 12;
            return 99;
        }
        if ("aac".equals(format)) return 13;
        return 99;
    }

    private static boolean isEncryptedFormat(String format) {
        return "mflac".equals(format) || "mgg".equals(format);
    }

    /** 品质键是否为加密格式（需要 {@link KuwoQmc} 解密后才能播放/保存）。 */
    public static boolean isEncryptedQualityKey(String key) {
        if (key == null) return false;
        int dot = key.lastIndexOf('.');
        if (dot <= 0 || dot == key.length() - 1) return false;
        return isEncryptedFormat(key.substring(dot + 1).toLowerCase(Locale.ROOT));
    }

    /** 加密格式解密后的实际文件扩展名（mflac→flac、mgg→ogg，其它原样返回）。 */
    public static String decryptedExtension(String format) {
        if (format == null) return "";
        String fmt = format.toLowerCase(Locale.ROOT);
        if ("mflac".equals(fmt)) return "flac";
        if ("mgg".equals(fmt)) return "ogg";
        return fmt;
    }

    /**
     * 把酷我歌曲转成听歌模式队列使用的 {@link VideoCard}（type="audio"、audioSource="kuwo"）。
     * 队列标识与 B 站 au 一致走 aid（这里存酷我数字 rid），cid 保持 0 不参与分页/续播。
     */
    public static VideoCard toVideoCard(KuwoSong song) {
        VideoCard card = new VideoCard();
        card.type = "audio";
        card.audioSource = "kuwo";
        card.aid = song == null ? 0 : song.id;
        if (song == null) return card;
        card.title = song.name;
        card.upName = song.artist;
        card.cover = song.coverUrl;
        card.duration = song.durationSec;
        card.audioQualities = joinQualityKeys(playableQualityKeys(song));
        return card;
    }

    /** 品质键列表拼成逗号分隔串（VideoCard.audioQualities 的存储格式）。 */
    public static String joinQualityKeys(List<String> keys) {
        if (keys == null || keys.isEmpty()) return "";
        StringBuilder out = new StringBuilder();
        for (String key : keys) {
            if (key == null || key.isEmpty()) continue;
            if (out.length() > 0) out.append(',');
            out.append(key);
        }
        return out.toString();
    }

    /** 还原 {@link #joinQualityKeys(List)} 保存的品质键列表。 */
    public static List<String> parseQualityKeys(String stored) {
        List<String> keys = new ArrayList<>();
        if (stored == null || stored.isEmpty()) return keys;
        for (String part : stored.split(",")) {
            String key = part == null ? "" : part.trim();
            if (!key.isEmpty() && !keys.contains(key)) keys.add(key);
        }
        return keys;
    }

    // ==================== 播放音质偏好 ====================

    /** 当前偏好的音质键；未设置返回空串。 */
    public static String getPreferredQuality() {
        String pref = SharedPreferencesUtil.getString(PREF_QUALITY, "");
        return pref == null ? "" : pref.trim();
    }

    /** 保存偏好的音质键；空串表示默认 320K MP3（没有 320 档时取排序第一档）。 */
    public static void setPreferredQuality(String key) {
        if (SharedPreferencesUtil.getSharedPreferences() == null) return;
        SharedPreferencesUtil.putString(PREF_QUALITY, key == null ? "" : key.trim());
    }

    /** 把用户偏好的品质键排到候选列表最前；本曲没有该品质时保持原顺序。 */
    public static List<String> orderQualityKeys(List<String> keys, String preferred) {
        List<String> out = new ArrayList<>();
        if (keys == null) return out;
        if (preferred != null && !preferred.isEmpty() && keys.contains(preferred)) out.add(preferred);
        for (String key : keys) {
            if (key != null && !key.isEmpty() && !out.contains(key)) out.add(key);
        }
        return out;
    }

    /**
     * 当前歌曲可供切换的明文品质键列表；卡片没有品质信息时按取流兜底顺序
     * （320k mp3 → 128k mp3）给出，与 {@link #resolvePlayUrls} 的回退保持一致。
     */
    public static List<String> availableQualityKeys(String stored) {
        List<String> keys = parseQualityKeys(stored);
        if (keys.isEmpty()) {
            keys.add("320.mp3");
            keys.add("128.mp3");
        }
        return keys;
    }

    /** 当前歌曲实际生效的品质键：手动选过的品质优先，未设置时默认 320K MP3，本曲没有则回落排序第一项。 */
    public static String preferredQualityKey(String stored) {
        List<String> keys = availableQualityKeys(stored);
        String pref = getPreferredQuality();
        if (!pref.isEmpty() && keys.contains(pref)) return pref;
        if (keys.contains("320.mp3")) return "320.mp3";
        return keys.isEmpty() ? "320.mp3" : keys.get(0);
    }

    /** 品质键的展示名（如 320.mp3 → 320K MP3、2000.flac → 无损 FLAC）。 */
    public static String qualityLabel(String key) {
        if (key == null || key.isEmpty()) return "自动";
        int dot = key.lastIndexOf('.');
        int bitrate = 0;
        if (dot > 0) {
            try {
                bitrate = Integer.parseInt(key.substring(0, dot));
            } catch (NumberFormatException ignored) {
            }
        }
        String label = qualityLabel(bitrate);
        return label != null ? label : key;
    }

    /** 当前歌曲的品质展示名（用于播放器「更多」里的音质当前值）。 */
    public static String effectiveQualityLabel(String stored) {
        return qualityLabel(preferredQualityKey(stored));
    }

    /**
     * 把播放队列里的酷我卡片还原成收藏用的 {@link KuwoSong}：
     * 播放卡片只带 aid/标题/歌手/封面/时长与品质键，专辑信息与品质标签按已知码率补回。
     */
    public static KuwoSong toKuwoSong(VideoCard card) {
        if (card == null) return null;
        KuwoSong song = new KuwoSong();
        song.id = card.aid;
        song.name = card.title == null ? "" : card.title;
        song.artist = card.upName == null ? "" : card.upName;
        song.coverUrl = card.cover == null ? "" : card.cover;
        song.durationSec = card.duration;
        for (String key : parseQualityKeys(card.audioQualities)) {
            int dot = key.lastIndexOf('.');
            if (dot <= 0 || dot == key.length() - 1) continue;
            int bitrate;
            try {
                bitrate = Integer.parseInt(key.substring(0, dot));
            } catch (NumberFormatException e) {
                continue;
            }
            KuwoSong.Quality quality = new KuwoSong.Quality();
            quality.bitrate = bitrate;
            quality.format = key.substring(dot + 1);
            String label = qualityLabel(bitrate);
            quality.label = label != null ? label : key;
            song.qualities.add(quality);
        }
        return song;
    }

    // ==================== 歌词 ====================

    /**
     * 获取歌曲歌词并解码成普通 LRC 文本；没有歌词/解码失败返回空字符串。
     * 请求参数是酷我约定的 XOR + Base64 密文。
     */
    public static String fetchLyric(long rid) throws IOException {
        if (rid <= 0) return "";
        return KuwoLyricDecoder.decodeToLrc(fetchLyricBytes(rid));
    }

    /** 逐字歌词内存缓存上限（8 首，命中直接返回不联网，避免重进播放页重复拉取） */
    private static final int LYRIC_ELRC_CACHE_MAX = 8;
    private static final java.util.LinkedHashMap<Long, String> LYRIC_ELRC_CACHE =
            new java.util.LinkedHashMap<Long, String>(16, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(java.util.Map.Entry<Long, String> eldest) {
                    return size() > LYRIC_ELRC_CACHE_MAX;
                }
            };

    /** 只读内存缓存（不发起网络请求）；未命中返回 null。 */
    public static String peekLyricElrc(long rid) {
        if (rid <= 0) return null;
        synchronized (LYRIC_ELRC_CACHE) {
            return LYRIC_ELRC_CACHE.get(rid);
        }
    }

    static void rememberLyricElrc(long rid, String elrc) {
        if (rid <= 0 || elrc == null || elrc.isEmpty()) return;
        synchronized (LYRIC_ELRC_CACHE) {
            LYRIC_ELRC_CACHE.put(rid, elrc);
        }
    }

    static void clearLyricElrcCache() {
        synchronized (LYRIC_ELRC_CACHE) {
            LYRIC_ELRC_CACHE.clear();
        }
    }

    /**
     * 获取酷我增强歌词（ELRC，含 {@code <mm:ss.SSS>} 逐字标签）；无逐字时间轴的歌曲只有行级标签。
     * 命中内存 LRU（8 首）直接返回，不重复请求网络。
     */
    public static String fetchLyricElrc(long rid) throws IOException {
        if (rid <= 0) return "";
        String cached = peekLyricElrc(rid);
        if (cached != null && !cached.isEmpty()) return cached;
        String elrc = KuwoLyricDecoder.decodeToElrc(fetchLyricBytes(rid));
        rememberLyricElrc(rid, elrc);
        return elrc;
    }

    private static byte[] fetchLyricBytes(long rid) throws IOException {
        String plain = "user=12345,web,web,web&requester=localhost&req=1&rid=MUSIC_" + rid + "&lrcx=1";
        byte[] param = xorWithYeelion(plain.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        String encoded = okio.ByteString.of(param).base64();
        return getBytes("https://newlyric.kuwo.cn/newlyric.lrc?" + encoded, UA_BROWSER, null, null);
    }

    private static byte[] xorWithYeelion(byte[] data) {
        byte[] key = "yeelion".getBytes(java.nio.charset.StandardCharsets.US_ASCII);
        byte[] out = new byte[data.length];
        for (int i = 0; i < data.length; i++) {
            out[i] = (byte) (data[i] ^ key[i % key.length]);
        }
        return out;
    }

    // ==================== 解析 ====================

    /**
     * 把搜索/歌单/专辑/歌手接口里的歌曲条目归一为 {@link KuwoSong}。
     * 没有有效数字 ID 的条目返回 null（可能下架或接口异常）。
     */
    public static KuwoSong parseSong(JSONObject item, String separator) {
        if (item == null) return null;
        long id = parseSongId(item);
        if (id <= 0) return null;
        KuwoSong song = new KuwoSong();
        song.id = id;

        String name = firstNonEmpty(item, "SONGNAME", "songname", "NAME", "name",
                "FSONGNAME", "fsongname");
        song.name = trimQuotes(name);

        String rawArtist = firstNonEmpty(item, "ARTIST", "artist", "AARTIST", "aartist");
        song.artist = joinArtists(rawArtist, separator);

        song.album = firstNonEmpty(item, "ALBUM", "album", "FALBUM", "falbum");
        song.albumId = digitsOnly(firstNonEmpty(item, "ALBUMID", "albumid"));
        song.durationSec = (int) Math.max(0, optLong(item, "DURATION", "duration"));

        String cover = httpsUrl(firstNonEmpty(item, "albumpic", "musicPic"));
        if (cover.isEmpty()) cover = pictureUrl(firstNonEmpty(item, "web_albumpic_short"), "albumcover");
        if (cover.isEmpty()) cover = pictureUrl(firstNonEmpty(item, "web_artistpic_short"), "starheads");
        song.coverUrl = cover;

        String info = firstNonEmpty(item, "N_MINFO", "MINFO");
        song.qualities = parseQualities(info);
        return song;
    }

    private static long parseSongId(JSONObject item) {
        // 酷我歌单条目用 id；搜索/歌手/专辑条目用 MUSICRID（可带或不带 MUSIC_ 前缀）或 musicrid
        long id = optLong(item, "id");
        if (id <= 0) id = optLong(item, "MUSICRID", "musicrid");
        if (id <= 0) {
            String rid = firstNonEmpty(item, "MUSICRID", "musicrid");
            if (rid.startsWith("MUSIC_")) rid = rid.substring("MUSIC_".length());
            id = parseLongString(rid);
        }
        return id;
    }

    /** 解析 {@code N_MINFO}/{@code MINFO} 品质串；只保留已知码率（与接口文档保持一致的固定映射）。 */
    static List<KuwoSong.Quality> parseQualities(String info) {
        List<KuwoSong.Quality> list = new ArrayList<>();
        if (info == null || info.isEmpty()) return list;
        Matcher matcher = INFO_RE.matcher(info);
        Set<Integer> seenBitrates = new HashSet<>();
        while (matcher.find()) {
            int bitrate;
            try {
                bitrate = Integer.parseInt(matcher.group(2));
            } catch (NumberFormatException e) {
                continue;
            }
            if (!seenBitrates.add(bitrate)) continue;
            String label = qualityLabel(bitrate);
            if (label == null) continue; // 未知码率（臻品全景声特殊封装、WMA 等）不纳入列表
            KuwoSong.Quality quality = new KuwoSong.Quality();
            quality.bitrate = bitrate;
            quality.format = matcher.group(3).toLowerCase(Locale.ROOT);
            quality.sizeBytes = parseSize(matcher.group(4));
            quality.label = label;
            list.add(quality);
        }
        return list;
    }

    private static String qualityLabel(int bitrate) {
        switch (bitrate) {
            case 20900:
                return "臻品母带";
            case 24000:
                return "臻品全景声 7.1.4";
            case 20501:
                return "臻品全景声 5.1";
            case 20201:
                return "臻品全景声";
            case 4000:
                return "Hi-Res";
            case 2000:
                return "无损 FLAC";
            case 320:
                return "320K MP3";
            case 128:
                return "128K MP3";
            case 300:
                return "300K OGG";
            case 192:
                return "192K OGG";
            case 100:
                return "100K OGG";
            case 48:
                return "48K AAC";
            default:
                return null;
        }
    }

    /** 把 {@code 52.83Mb} / {@code 512Kb} 之类格式转为字节数；解析失败返回 0。 */
    static long parseSize(String sizeText) {
        if (sizeText == null) return 0;
        Matcher matcher = SIZE_RE.matcher(sizeText.trim());
        if (!matcher.find()) return 0;
        double number;
        try {
            number = Double.parseDouble(matcher.group(1));
        } catch (NumberFormatException e) {
            return 0;
        }
        String unit = matcher.group(2).toLowerCase(Locale.ROOT);
        double multiplier;
        if ("b".equals(unit)) multiplier = 1;
        else if ("kb".equals(unit)) multiplier = 1024;
        else if ("mb".equals(unit)) multiplier = 1024 * 1024;
        else if ("gb".equals(unit)) multiplier = 1024d * 1024d * 1024d;
        else multiplier = 1;
        return (long) (number * multiplier);
    }

    /** 解析歌手条目（搜索接口 {@code ft=artist}）。 */
    public static KuwoArtist parseArtist(JSONObject item) {
        if (item == null) return null;
        long id = optLong(item, "ARTISTID", "artistid");
        if (id <= 0) return null;
        KuwoArtist artist = new KuwoArtist();
        artist.id = id;
        artist.name = firstNonEmpty(item, "ARTIST", "artist");
        artist.alias = firstNonEmpty(item, "AARTIST", "aartist");
        artist.region = firstNonEmpty(item, "COUNTRY", "country");
        String cover = httpsUrl(firstNonEmpty(item, "hts_PICPATH", "hts_picpath"));
        if (cover.isEmpty()) {
            String pic = firstNonEmpty(item, "PICPATH", "picpath");
            if (!pic.isEmpty()) cover = "https://img1.kuwo.cn/star/starheads/" + pic;
        }
        artist.coverUrl = cover;
        artist.songCount = optLong(item, "SONGNUM", "songnum");
        artist.albumCount = optLong(item, "ALBUMNUM", "albumnum");
        return artist;
    }

    /** 解析专辑条目（专辑搜索或专辑详情顶层字段）。 */
    public static KuwoAlbum parseAlbum(JSONObject item) {
        if (item == null) return null;
        String id = digitsOnly(firstNonEmpty(item, "albumid", "ALBUMID", "id"));
        if (id.isEmpty()) return null;
        KuwoAlbum album = new KuwoAlbum();
        album.id = id;
        album.name = firstNonEmpty(item, "name", "NAME");
        album.artist = joinArtists(firstNonEmpty(item, "artist", "ARTIST", "AARTIST", "aartist"),
                ARTIST_SEPARATOR);
        String cover = httpsUrl(firstNonEmpty(item, "hts_img", "img"));
        if (cover.isEmpty()) {
            String pic = firstNonEmpty(item, "pic");
            if (!pic.isEmpty()) cover = "https://img3.kuwo.cn/star/albumcover/" + pic;
        }
        album.coverUrl = cover;
        album.publishDate = firstNonEmpty(item, "pub");
        album.songCount = optLong(item, "songnum", "songcnt", "musiccnt");
        return album;
    }

    /** 解析歌单条目（歌单搜索）。 */
    public static KuwoPlaylist parsePlaylist(JSONObject item) {
        if (item == null) return null;
        String id = digitsOnly(firstNonEmpty(item, "playlistid", "PL_Id", "id"));
        if (id.isEmpty()) return null;
        KuwoPlaylist playlist = new KuwoPlaylist();
        playlist.id = id;
        playlist.name = firstNonEmpty(item, "name", "title");
        playlist.creator = firstNonEmpty(item, "nickname", "uname");
        String cover = httpsUrl(firstNonEmpty(item, "hts_pic"));
        if (cover.isEmpty()) cover = httpsUrl(firstNonEmpty(item, "pic"));
        playlist.coverUrl = cover;
        playlist.songCount = optLong(item, "songnum", "total");
        playlist.playCount = optLong(item, "playcnt", "playnum");
        return playlist;
    }

    // ==================== 小工具 ====================

    /** 酷我头像/封面短路径（如 {@code 120/40/64/2063938955.jpg}）转 300×300 完整地址。 */
    static String pictureUrl(String shortPath, String directory) {
        if (shortPath == null || shortPath.isEmpty()) return "";
        int slash = shortPath.indexOf('/');
        if (slash <= 0 || slash == shortPath.length() - 1) return "";
        if (!allDigits(shortPath.substring(0, slash))) return "";
        return "https://img4.kuwo.cn/star/" + directory + "/300/" + shortPath.substring(slash + 1);
    }

    /** 多位歌手按 {@code &} 拆分后用给定分隔符重新拼接。 */
    static String joinArtists(String raw, String separator) {
        if (raw == null || raw.isEmpty()) return "";
        String sep = separator == null ? ARTIST_SEPARATOR : separator;
        StringBuilder out = new StringBuilder();
        for (String part : raw.split("&")) {
            String name = part.trim();
            if (name.isEmpty()) continue;
            if (out.length() > 0) out.append(sep);
            out.append(name);
        }
        return out.toString();
    }

    static String optString(JSONObject obj, String... keys) {
        if (obj == null) return "";
        for (String key : keys) {
            if (!obj.has(key)) continue;
            Object value = obj.opt(key);
            if (value == null || value == JSONObject.NULL) continue;
            String text = String.valueOf(value).trim();
            if (!text.isEmpty() && !"null".equals(text)) return text;
        }
        return "";
    }

    static String firstNonEmpty(JSONObject obj, String... keys) {
        return optString(obj, keys);
    }

    static long optLong(JSONObject obj, String... keys) {
        if (obj == null) return 0;
        for (String key : keys) {
            if (!obj.has(key)) continue;
            Object value = obj.opt(key);
            if (value == null || value == JSONObject.NULL) continue;
            if (value instanceof Number) return ((Number) value).longValue();
            long parsed = parseLongString(String.valueOf(value).trim());
            if (parsed > 0) return parsed;
        }
        return 0;
    }

    private static long parseLongString(String text) {
        if (text == null || text.isEmpty()) return 0;
        if (text.startsWith("MUSIC_")) text = text.substring("MUSIC_".length());
        try {
            return Long.parseLong(text.trim());
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    private static String digitsOnly(String text) {
        if (text == null) return "";
        String trimmed = text.trim();
        if (trimmed.isEmpty() || !allDigits(trimmed)) return "";
        return trimmed;
    }

    private static boolean allDigits(String text) {
        if (text == null || text.isEmpty()) return false;
        for (int i = 0; i < text.length(); i++) {
            char ch = text.charAt(i);
            if (ch < '0' || ch > '9') return false;
        }
        return true;
    }

    private static String httpsUrl(String url) {
        if (url == null) return "";
        String trimmed = url.trim();
        if (trimmed.startsWith("http://")) return "https://" + trimmed.substring("http://".length());
        return trimmed;
    }

    private static String trimQuotes(String text) {
        if (text == null) return "";
        String out = text.trim();
        if (out.length() >= 2 && out.startsWith("\"") && out.endsWith("\"")) {
            out = out.substring(1, out.length() - 1).trim();
        }
        return out;
    }
}
