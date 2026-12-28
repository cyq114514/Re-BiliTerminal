package com.RobinNotBad.BiliClient.api;

import com.RobinNotBad.BiliClient.model.HiwearAnnouncement;
import com.RobinNotBad.BiliClient.util.HiwearAnnouncementParser;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import okhttp3.Call;
import okhttp3.CookieJar;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;
import okhttp3.ResponseBody;

/**
 * Bounded, anonymous, read-only subset of Q100's HiWear announcement proposal (#264).
 * No shared Bilibili client, credentials, cookie storage or trust override.
 */
public final class HiwearAnnouncementApi {
    public static final String ENDPOINT = "https://bbs.hiwear.net/forumcopilot.php";
    public static final long ANNOUNCEMENT_TOPIC_ID = 6087L;
    private static final String[] ANNOUNCEMENT_AUTHORS = {
            "Qcumber100", "你滴勋宗", "紫色空灵_伊莲", "zisekongling", "一只毛子球", "跃迁信绪"
    };

    // One metadata request plus at most three bounded tail pages. This is expressly not a full archive.
    static final int PAGE_SIZE = 20;
    static final int MAX_PAGES = 3;
    static final int MAX_BYTES_PER_RESPONSE = 128 * 1024;
    static final int MAX_POST_CHARS = 8192;
    static final int MAX_RESULTS = PAGE_SIZE * MAX_PAGES;
    private static final MediaType JSON = MediaType.parse("application/json; charset=utf-8");
    private static final AtomicBoolean IN_FLIGHT = new AtomicBoolean(false);
    private static volatile OkHttpClient client;

    private HiwearAnnouncementApi() {}

    public static final class Cancellation {
        private volatile boolean cancelled;
        private volatile Call call;

        /** Only marks state: safe on UI thread. */
        public void markCancelled() { cancelled = true; }

        /** Call only off the UI thread: socket/TLS cancellation can block. */
        public void cancelTransport() {
            Call running = call;
            if (running != null) {
                try { running.cancel(); } catch (RuntimeException ignored) {
                    // The cancellation flag still prevents any result or next page; call timeout bounds cleanup.
                }
            }
        }

        void check() throws IOException {
            if (cancelled || Thread.currentThread().isInterrupted()) throw new IOException("cancelled");
        }

        void attach(Call running) throws IOException {
            call = running;
            if (cancelled) {
                running.cancel();
                check();
            }
        }

        void detach() { call = null; }
    }

    /** Exact bounded range anchor. A manual back-navigation never widens the old scan. */
    public static final class Cursor {
        private final int end, remaining;
        private Cursor(int end, int remaining) { this.end = end; this.remaining = remaining; }
    }

    public static final class Result {
        public final List<HiwearAnnouncement> announcements;
        public final boolean limited;

        public final int olderEnd;
        private final int remaining;
        public final Cursor cursor;

        Result(List<HiwearAnnouncement> announcements, boolean limited, int olderEnd, int remaining,
               Cursor cursor) {
            this.cursor = cursor;
            this.olderEnd = olderEnd;
            this.remaining = remaining;
            this.announcements = Collections.unmodifiableList(announcements);
            this.limited = limited;
        }
    }

    /** Maintainer-confirmed spelling pair, for same-topic numbering only.
     * Keep the raw service spelling for account and attachment verification. */
    public static String numberingAuthor(String author) {
        return "qcumber100".equals(author) ? "Qcumber100" : author;
    }

    public static boolean isAllowedAuthor(String author) {
        if (author == null) return false;
        for (String allowed : ANNOUNCEMENT_AUTHORS)
            if (allowed.equals(numberingAuthor(author))) return true;
        return false;
    }

    public static final class Busy extends IOException {}
    public static Result fetch(Cancellation stop) throws IOException, JSONException {
        stop.check();
        if (!IN_FLIGHT.compareAndSet(false, true)) throw new Busy();
        try {
            return fetch(client(), stop);
        } finally {
            IN_FLIGHT.set(false);
        }
    }

    /** Only an explicit history tap may follow a cursor. Never widen the automatic scan. */
    public static Result older(Result previous, Cancellation stop) throws IOException, JSONException {
        stop.check();
        if (previous.olderEnd <= 0 || previous.remaining <= 0) throw new IOException("end");
        if (!IN_FLIGHT.compareAndSet(false, true)) throw new Busy();
        try { return scan(client(), stop, null, previous.olderEnd, previous.remaining); }
        finally { IN_FLIGHT.set(false); }
    }

    /** Explicit return to an already visited range, not a new background scan. */
    public static Result revisit(Cursor cursor, Cancellation stop) throws IOException, JSONException {
        stop.check();
        if (cursor == null || cursor.end <= 0 || cursor.remaining <= 0) throw new IOException("end");
        if (!IN_FLIGHT.compareAndSet(false, true)) throw new Busy();
        try { return scan(client(), stop, null, cursor.end, cursor.remaining); }
        finally { IN_FLIGHT.set(false); }
    }

    // optLong/optInt truncate floats and overflow on malformed identity fields.
    private static long positive(Object raw) {
        if (raw instanceof Long || raw instanceof Integer) return Math.max(0L, ((Number) raw).longValue());
        if (!(raw instanceof String) || !((String) raw).matches("[1-9][0-9]{0,18}")) return 0;
        try { return Long.parseLong((String) raw); }
        catch (NumberFormatException bad) { return 0; }
    }

    static Result fetch(OkHttpClient transport, Cancellation stop) throws IOException, JSONException {
        JSONObject first = request(transport, stop, 1, 1);
        long total = positive(first.opt("totalPostNum"));
        // Invalid protocol must not become an empty successful page or unbounded arithmetic.
        if (total < 1 || total > 10000000) throw new IOException("invalid page bounds");
        return scan(transport, stop, total == 1 ? first : null, (int) total, 40 * 50);
    }

    static Result scan(OkHttpClient transport, Cancellation stop, JSONObject single, int end, int remaining)
            throws IOException, JSONException {
        Cursor cursor = new Cursor(end, remaining);
        List<HiwearAnnouncement> result = new ArrayList<>();
        Set<Long> seen = new HashSet<>();
        boolean limited = false;
        for (int page = 0; page < MAX_PAGES && end > 0 && remaining > 0; page++) {
            stop.check();
            int start = Math.max(1, end - Math.min(PAGE_SIZE, remaining) + 1);
            JSONObject data = single != null ? single : request(transport, stop, start, end);
            JSONArray posts = data.getJSONArray("posts");
            if (posts.length() > end - start + 1 || posts.length() == 0) throw new IOException("invalid page");
            for (int i = 0; i < posts.length(); i++) {
                stop.check();
                JSONObject post = posts.optJSONObject(i);
                if (post == null || !(post.opt("content") instanceof String)
                        || (post.has("isDeleted") && !Boolean.FALSE.equals(post.opt("isDeleted")))) continue;
                String author = post.optString("authorName", "");
                if (!isAllowedAuthor(author)) continue;
                long id = positive(post.opt("id"));
                if (id <= 0 || !seen.add(id)) continue;
                String content = post.optString("content", "");
                if (content.length() > MAX_POST_CHARS) {
                    limited = true;
                    continue;
                }
                HiwearAnnouncement item = HiwearAnnouncementParser.parse(
                        ANNOUNCEMENT_TOPIC_ID, "", content, positive(post.opt("timestamp")));
                if (!item.formatValid || !item.hasContent()
                        || !com.RobinNotBad.BiliClient.util.HiwearAnnouncementScope.matchesInstalledVersion(item)) continue;
                item.postId = id;
                item.authorName = author;
                long floor = positive(post.opt("position"));
                item.floor = floor <= 10000000 ? (int) floor : 0;
                item.likes = Math.max(0, post.optInt("likeCount", 0));
                JSONArray files = post.optJSONArray("attachments");
                item.attachmentCount = files == null ? 0 : files.length();
                com.RobinNotBad.BiliClient.hiwear.HiwearPublicFiles.extract(content, item.files, item.shares);
                result.add(item);
            }
            remaining -= end - start + 1;
            end = start - 1;
        }
        Collections.sort(result, (a, b) -> {
            int time = Long.compare(b.timestamp, a.timestamp);
            if (time != 0) return time;
            int floor = Integer.compare(b.floor, a.floor);
            return floor != 0 ? floor : Long.compare(b.postId, a.postId);
        });
        Set<String> numbers = new HashSet<>();
        for (java.util.Iterator<HiwearAnnouncement> it = result.iterator(); it.hasNext(); ) {
            HiwearAnnouncement item = it.next();
            if (!numbers.add(numberingAuthor(item.authorName) + ":" + item.number)) it.remove();
        }
        limited |= end > 0 || result.size() > MAX_RESULTS;
        if (result.size() > MAX_RESULTS) result = new ArrayList<>(result.subList(0, MAX_RESULTS));
        stop.check();
        return new Result(result, limited, remaining > 0 ? end : 0, remaining, cursor);
    }

    private static JSONObject request(OkHttpClient transport, Cancellation stop, int start, int end)
            throws IOException, JSONException {
        stop.check();
        JSONObject parameters = new JSONObject();
        parameters.put("topicId", ANNOUNCEMENT_TOPIC_ID);
        parameters.put("startNum", start);
        parameters.put("lastNum", end);
        JSONObject body = new JSONObject();
        body.put("method", "getThread");
        body.put("params", parameters);
        Request query = new Request.Builder().url(ENDPOINT)
                .post(RequestBody.create(JSON, body.toString()))
                .header("Accept", "application/json")
                .header("User-Agent", "Re-BiliTerminal (anonymous announcement)")
                .build();
        Call call = transport.newCall(query);
        try {
            stop.attach(call);
            try (Response response = call.execute()) {
                // Refusals, redirects, malformed payloads: fail once; never try a different interface.
                if (!response.isSuccessful()) throw new IOException("HTTP " + response.code());
                ResponseBody responseBody = response.body();
                if (responseBody == null || responseBody.contentLength() > MAX_BYTES_PER_RESPONSE)
                    throw new IOException("oversize or empty response");
                byte[] buffer = new byte[4096];
                ByteArrayOutputStream out = new ByteArrayOutputStream(4096);
                try (InputStream in = responseBody.byteStream()) {
                    int count;
                    while ((count = in.read(buffer)) != -1) {
                        stop.check();
                        if (count > MAX_BYTES_PER_RESPONSE - out.size()) throw new IOException("oversize response");
                        out.write(buffer, 0, count);
                    }
                }
                stop.check();
                JSONObject json = new JSONObject(new String(out.toByteArray(), StandardCharsets.UTF_8));
                if (!Boolean.TRUE.equals(json.opt("result"))) throw new IOException("request refused");
                return json;
            }
        } finally {
            stop.detach();
        }
    }

    static OkHttpClient.Builder anonymousClientBuilder() {
        return new OkHttpClient.Builder()
                .cookieJar(CookieJar.NO_COOKIES)
                .followRedirects(false).followSslRedirects(false)
                .retryOnConnectionFailure(false)
                // The pinned OkHttp 3.12 still follows HTTP 503 Retry-After: 0 even when
                // connection retry is disabled. Stop refusals below RetryAndFollowUp.
                .addNetworkInterceptor(chain -> {
                    Response response = chain.proceed(chain.request());
                    if (!response.isSuccessful()) {
                        int code = response.code();
                        response.close();
                        throw new IOException("HTTP " + code);
                    }
                    return response;
                })
                .connectTimeout(5, TimeUnit.SECONDS).readTimeout(5, TimeUnit.SECONDS)
                .writeTimeout(5, TimeUnit.SECONDS).callTimeout(6, TimeUnit.SECONDS);
    }

    private static OkHttpClient client() {
        if (client == null) {
            synchronized (HiwearAnnouncementApi.class) {
                if (client == null) {
                    OkHttpClient.Builder builder = anonymousClientBuilder();
                    if (android.os.Build.VERSION.SDK_INT <= 22)
                        com.RobinNotBad.BiliClient.util.NetWorkUtil.setOkHttpSsl(builder);
                    client = builder.build();
                }
            }
        }
        return client;
    }
}
