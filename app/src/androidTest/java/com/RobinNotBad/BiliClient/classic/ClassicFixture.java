package com.RobinNotBad.BiliClient.classic;

import android.content.res.AssetManager;
import android.net.Uri;
import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.Closeable;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Hermetic command-free fixture. No browser, account, remote media, or CI secret. */
final class ClassicFixture implements Closeable {
    private final ServerSocket server;
    private final ExecutorService workers = Executors.newFixedThreadPool(6);
    private final byte[] combined, video, audio;
    private volatile boolean stopped;
    volatile boolean unexpectedAuth;
    final AtomicInteger views = new AtomicInteger(), seasons = new AtomicInteger(), mp4 = new AtomicInteger(),
            dashboards = new AtomicInteger(), pgc = new AtomicInteger(), signed = new AtomicInteger(),
            readsCombined = new AtomicInteger(), readsVideo = new AtomicInteger(), readsAudio = new AtomicInteger(),
            ranged = new AtomicInteger();
    static final String CANARY = "SIGNED_MEDIA_CANARY_43cc8a";
    static final long AID = 710100L, CID = 710102L, EID = 710103L;
    static final String NAV = "{\"code\":-101,\"data\":{\"isLogin\":false,\"vipStatus\":0,\"wbi_img\":{"
            + "\"img_url\":\"https://i0.hdslb.com/bfs/wbi/1234567890abcdef1234567890abcdef.png\","
            + "\"sub_url\":\"https://i0.hdslb.com/bfs/wbi/abcdef1234567890abcdef1234567890.png\"}}}";
    private static final String VIEW = "{\"code\":0,\"data\":{\"aid\":" + AID + ",\"title\":\"Lab\","
            + "\"desc\":\"fixture\",\"pic\":\"\",\"duration\":84,\"pubdate\":1,\"is_upower_exclusive\":false,"
            + "\"stat\":{\"view\":1,\"like\":0,\"coin\":0,\"reply\":0,\"danmaku\":0},"
            + "\"owner\":{\"mid\":1,\"name\":\"Lab\",\"face\":\"\"},"
            + "\"pages\":[{\"cid\":710101,\"page\":1,\"part\":\"A\"},{\"cid\":" + CID + ",\"page\":2,\"part\":\"B\"}]}}";
    private static final String SEASON = "{\"code\":0,\"result\":{\"season_id\":71,\"title\":\"Lab\","
            + "\"episodes\":[{\"id\":" + EID + ",\"aid\":" + AID + ",\"cid\":" + CID + ",\"title\":\"EP1\"}]}}";
    private static final Pattern RANGE = Pattern.compile("(?i)^range:\\s*bytes=([0-9]+)-([0-9]*)$");
    ClassicFixture(AssetManager assets) throws IOException {
        combined = read(assets, "combined.mp4");
        audio = read(assets, "audio.m4s");
        video = read(assets, "video.m4s");
        server = new ServerSocket(0, 16, InetAddress.getByName("127.0.0.1"));
        Thread thread = new Thread(() -> {
            while (!stopped) {
                try {
                    Socket socket = server.accept();
                    workers.execute(() -> serve(socket));
                } catch (IOException | RuntimeException ignored) { break; }
            }
        }, "classic-control");
        thread.setDaemon(true);
        thread.start();
    }
    int port() { return server.getLocalPort(); }
    private static byte[] read(AssetManager assets, String name) throws IOException {
        try (InputStream in = assets.open("classic-fixture/" + name)) {
            ByteArrayOutputStream result = new ByteArrayOutputStream();
            byte[] buf = new byte[16384];
            for (int n; (n = in.read(buf)) != -1; ) result.write(buf, 0, n);
            return result.toByteArray();
        }
    }
    private String playurl(boolean useDash, boolean episode) {
        String base = "http://127.0.0.1:" + port();
        String head = "{\"code\":0,\"" + (episode ? "result" : "data")
                + "\":{\"quality\":80,\"timelength\":84000,\"last_play_cid\":" + CID + ",\"last_play_time\":64800,"
                + "\"accept_quality\":[80,64],\"accept_description\":[\"1080P\",\"720P\"],";
        if (!useDash) return head + "\"durl\":[{\"length\":84000,\"size\":" + combined.length
                + ",\"url\":\"" + base + "/combined.mp4?test=" + CANARY + "\"}]}}";
        return head + "\"dash\":{\"duration\":84,\"video\":[{\"id\":80,\"width\":1920,\"height\":1080,"
                + "\"frameRate\":\"10/1\",\"bandwidth\":" + video.length * 8 / 84 + ",\"codecid\":7,"
                + "\"codecs\":\"avc1.42c028\",\"baseUrl\":\"" + base + "/video.m4s?test=" + CANARY + "\"}],"
                + "\"audio\":[{\"id\":30232,\"bandwidth\":" + audio.length * 8 / 84 + ",\"codecs\":\"mp4a.40.2\","
                + "\"baseUrl\":\"" + base + "/audio.m4s?test=" + CANARY + "\"}]}}}";
    }
    private void serve(Socket socket) {
        try (Socket active = socket) {
            active.setSoTimeout(8000);
            BufferedReader reader = new BufferedReader(new InputStreamReader(active.getInputStream(), StandardCharsets.US_ASCII));
            String line = reader.readLine();
            if (line == null || !line.contains(" ")) return;
            Uri uri = Uri.parse(line.split(" ")[1]);
            String path = uri.getPath();
            boolean range = false;
            int low = 0, high = Integer.MAX_VALUE;
            for (String h; (h = reader.readLine()) != null && !h.isEmpty();) {
                String header = h.toLowerCase(java.util.Locale.ROOT);
                if (header.startsWith("cookie:") || header.startsWith("authorization:")) unexpectedAuth = true;
                Matcher m = RANGE.matcher(h);
                if (m.matches()) {
                    range = true;
                    low = Integer.parseInt(m.group(1));
                    if (!m.group(2).isEmpty()) high = Integer.parseInt(m.group(2));
                }
            }
            byte[] payload = null;
            if ("/combined.mp4".equals(path)) { readsCombined.incrementAndGet(); payload = combined; }
            if ("/video.m4s".equals(path)) { readsVideo.incrementAndGet(); payload = video; }
            if ("/audio.m4s".equals(path)) { readsAudio.incrementAndGet(); payload = audio; }
            String type;
            if (payload == null) {
                String body = "{\"code\":0,\"data\":{}}";
                if ("/x/web-interface/nav".equals(path)) body = NAV;
                if ("/x/web-interface/view".equals(path)) { views.incrementAndGet(); body = VIEW; }
                if ("/pgc/view/web/season".equals(path)) { seasons.incrementAndGet(); body = SEASON; }
                boolean episode = "/pgc/player/web/playurl".equals(path);
                if (episode || "/x/player/wbi/playurl".equals(path)) {
                    boolean valid = "80".equals(uri.getQueryParameter("qn"))
                            && "710102".equals(uri.getQueryParameter("cid")) && "pc".equals(uri.getQueryParameter("platform"))
                            && "1".equals(uri.getQueryParameter("fourk"));
                    boolean dash = "4048".equals(uri.getQueryParameter("fnval"));
                    if (valid && episode && dash) pgc.incrementAndGet();
                    if (valid && !episode) {
                        if (uri.getQueryParameter("w_rid") != null && uri.getQueryParameter("wts") != null) signed.incrementAndGet();
                        if (dash) dashboards.incrementAndGet();
                        if ("1".equals(uri.getQueryParameter("fnval"))) mp4.incrementAndGet();
                    }
                    body = valid ? playurl(dash, episode) : "{\"code\":-400,\"message\":\"test input\"}";
                }
                if (path != null && path.endsWith(".xml")) body = "<i/>";
                payload = body.getBytes(StandardCharsets.UTF_8);
                type = "application/json; charset=utf-8";
                range = false;
            } else type = "/audio.m4s".equals(path) ? "audio/mp4" : "video/mp4";
            if (range) ranged.incrementAndGet();
            high = Math.min(high, payload.length - 1);
            OutputStream out = active.getOutputStream();
            if (low > high) {
                out.write(("HTTP/1.1 416 Range Not Satisfiable\r\nContent-Range: bytes */" + payload.length
                        + "\r\nContent-Length: 0\r\nConnection: close\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
                return;
            }
            String response = "HTTP/1.1 " + (range ? "206 Partial Content" : "200 OK")
                    + "\r\nContent-Type: " + type + "\r\nContent-Length: " + (high - low + 1)
                    + "\r\nAccept-Ranges: bytes\r\nConnection: close\r\n"
                    + (range ? "Content-Range: bytes " + low + "-" + high + "/" + payload.length + "\r\n" : "") + "\r\n";
            out.write(response.getBytes(StandardCharsets.US_ASCII));
            if (!line.startsWith("HEAD ")) out.write(payload, low, high - low + 1);
            out.flush();
        } catch (IOException | RuntimeException ignored) {
            // The player routinely closes an in-flight socket when seeking.
        }
    }
    @Override public void close() throws IOException {
        stopped = true;
        server.close();
        workers.shutdownNow();
    }
}
