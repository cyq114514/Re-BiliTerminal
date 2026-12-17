package tv.biliclassic;

import android.app.Activity;
import android.os.SystemClock;
import java.io.IOException;
import java.net.HttpURLConnection;
import java.net.URL;
import javax.net.ssl.HttpsURLConnection;
import javax.net.ssl.SSLSocketFactory;

/** The only bridge from Classic to the host: session, TLS, metrics and navigation. */
public final class ClassicSession {
    public interface Host {
        String cookie();
        long mid();
        long generation();
        boolean dash();
        void profile(Activity activity, long mid);
        SSLSocketFactory tls();
        String begin(String kind);
        void event(String session, String name, Object... fields);
        void error(String session, String phase, Throwable failure);
        void end(String session, String reason);
    }

    private static volatile Host host;
    private static volatile int fixturePort;
    private static volatile long fixtureGeneration;
    private static final InheritableThreadLocal<String> context = new InheritableThreadLocal<>();

    private ClassicSession() {}
    public static void install(Host value) { host = value; }

    // Not an exported endpoint, preference, Intent or deep link. Accessible only
    // by in-process instrumentation signed with the application's certificate.
    public static synchronized void loopbackFixture(android.app.Instrumentation test, int port) {
        if (test == null || test.getContext() == null || test.getTargetContext() == null)
            throw new SecurityException("Instrumentation required");
        String target = test.getTargetContext().getPackageName();
        String harness = test.getContext().getPackageName();
        if (!harness.equals(target + ".test") || !target.startsWith("com.RobinNotBad.BiliClient.re.classiclab")
                || test.getTargetContext().getPackageManager().checkSignatures(target, harness)
                   != android.content.pm.PackageManager.SIGNATURE_MATCH) {
            throw new SecurityException("Only signed Classic instrumentation may install a fixture");
        }
        if (port < 0 || port > 65535) throw new IllegalArgumentException();
        fixturePort = port;
        fixtureGeneration++;
    }
    public static String cookie() {
        Host h = host;
        return fixturePort != 0 || h == null ? "" : h.cookie();
    }
    public static long mid() {
        Host h = host;
        return fixturePort != 0 || h == null ? 0 : h.mid();
    }
    public static boolean readOnly() { return true; }
    public static boolean dash() { return host != null && host.dash(); }
    public static String cacheScope() {
        return fixtureGeneration + ":" + (host == null ? 0 : host.generation())
                + ":" + SettingsActivity.getDashCodec();
    }
    public static void profile(Activity activity, long mid) {
        if (host != null && fixturePort == 0) host.profile(activity, mid);
    }
    public static SSLSocketFactory tls() {
        SSLSocketFactory custom = host == null ? null : host.tls();
        return custom != null ? custom : HttpsURLConnection.getDefaultSSLSocketFactory();
    }
    public static String begin(String kind) {
        String id = host == null ? "" : host.begin(kind);
        bind(id);
        return id;
    }
    public static String id() { return context.get(); }
    public static void bind(String id) { if (id == null) context.remove(); else context.set(id); }
    public static void note(String name, Object... fields) { noteFor(id(), name, fields); }
    public static void noteFor(String id, String name, Object... fields) {
        if (id == null || id.isEmpty() || host == null) return;
        try { host.event(id, name, fields); } catch (RuntimeException ignored) {}
    }
    public static void error(String phase, Throwable failure) {
        String id = id();
        if (id == null || id.isEmpty() || host == null) return;
        try { host.error(id, phase, failure); } catch (RuntimeException ignored) {}
    }
    public static void end(String id, String reason) {
        if (id == null || id.isEmpty() || host == null) return;
        try { host.end(id, reason); } catch (RuntimeException ignored) {}
        if (id.equals(id())) context.remove();
    }

    public static boolean trusted(URL url) {
        return fixturePort == 0 && ClassicOrigins.credential(url);
    }
    public static HttpURLConnection api(String target) throws IOException {
        URL url = new URL(target);
        int port = fixturePort;
        if (port != 0) {
            url = new URL("http", "127.0.0.1", port, url.getFile());
        } else if (!ClassicOrigins.api(url)) {
            throw new IOException("Insecure Classic API endpoint");
        }
        return open(url);
    }
    public static HttpURLConnection media(String target) throws IOException {
        URL url = new URL(target);
        if (!validMedia(url)) throw new IOException("Unexpected media origin");
        return open(url);
    }
    public static boolean validMedia(URL url) {
        if (url.getUserInfo() != null) return false;
        int port = fixturePort;
        if (port != 0) return "http".equals(url.getProtocol())
                && "127.0.0.1".equals(url.getHost()) && port == url.getPort();
        return ClassicOrigins.media(url);
    }
    private static HttpURLConnection open(URL url) throws IOException {
        HttpURLConnection conn = (HttpURLConnection) url.openConnection();
        if (conn instanceof HttpsURLConnection) ((HttpsURLConnection) conn).setSSLSocketFactory(tls());
        conn.setInstanceFollowRedirects(false);
        return conn;
    }
    public static HttpURLConnection connectMedia(HttpURLConnection conn, String range) throws IOException {
        return connectMedia(conn, range, null);
    }
    public static HttpURLConnection connectMedia(HttpURLConnection conn, String range,
            ClassicNetworkTrace.Transfer transfer) throws IOException {
        for (int redirect = 0; ; redirect++) {
            long start = SystemClock.elapsedRealtime();
            String hostName = conn.getURL().getHost();
            try {
                int timeout = conn.getReadTimeout(), connect = conn.getConnectTimeout();
                String ref = conn.getRequestProperty("Referer");
                String agent = conn.getRequestProperty("User-Agent");
                String accept = conn.getRequestProperty("Accept");
                conn.connect();
                long opened = SystemClock.elapsedRealtime();
                int status = conn.getResponseCode();
                note("http", "host", hostName, "phase", "media", "status", status,
                        "attempt", redirect + 1, "connect_ms", opened - start,
                        "header_ms", SystemClock.elapsedRealtime() - start,
                        "track", transfer == null ? null : transfer.track,
                        "request_id", transfer == null ? null : transfer.serial);
                if (status != 301 && status != 302 && status != 303 && status != 307 && status != 308) return conn;
                if (redirect >= 5) throw new IOException("Media redirect limit");
                String location = conn.getHeaderField("Location");
                if (location == null) throw new IOException("Media redirect missing target");
                URL next = new URL(conn.getURL(), location);
                conn.disconnect();
                conn = media(next.toString());
                conn.setConnectTimeout(connect);
                conn.setReadTimeout(timeout);
                if (ref != null) conn.setRequestProperty("Referer", ref);
                if (agent != null) conn.setRequestProperty("User-Agent", agent);
                if (accept != null) conn.setRequestProperty("Accept", accept);
                if (range != null) conn.setRequestProperty("Range", range);
            } catch (IOException failure) {
                conn.disconnect();
                error("media", failure);
                throw failure;
            }
        }
    }
}
