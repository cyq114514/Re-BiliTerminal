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
 * Anonymous, read-only portion of Q100's HiWear announcement proposal (#264).
 * No shared Bilibili client, credentials, cookie storage, account actions or trust override.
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
    static final int MAX_RESULTS = 6;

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

    public static final class Result {
        public final List<HiwearAnnouncement> announcements;
        public final boolean limited;
        public final int earlierThrough;

        Result(List<HiwearAnnouncement> announcements, boolean limited, int earlierThrough) {
            this.earlierThrough = earlierThrough;
            this.announcements = Collections.unmodifiableList(announcements);
            this.limited = limited;
        }
    }

    public static boolean isAllowedAuthor(String author) {
        if (author == null) return false;
        for (String allowed : ANNOUNCEMENT_AUTHORS)
            if (allowed.equals(author)) return true;
        return false;
    }

    /** Anonymous worker shared with opt-in home checks. */
    public static Result fetch(Cancellation stop) throws IOException, JSONException {
        stop.check();
        if (!IN_FLIGHT.compareAndSet(false, true)) throw new IOException("busy");
        try { return fetch(client(),stop); }
        finally { IN_FLIGHT.set(false); }
    }

    public static Result history(Cancellation stop, int through) throws IOException, JSONException {
        stop.check();
        if (!IN_FLIGHT.compareAndSet(false, true)) throw new IOException("busy");
        try {
            return fetch(client(), stop, through);
        } finally {
            IN_FLIGHT.set(false);
        }
    }

    static Result fetch(OkHttpClient transport, Cancellation stop) throws IOException, JSONException {
        Result all = fetch(transport, stop, 0);
        if (all.announcements.size() <= MAX_RESULTS) return all;
        return new Result(new ArrayList<>(all.announcements.subList(0, MAX_RESULTS)), true, all.earlierThrough);
    }

    static Result fetch(OkHttpClient transport, Cancellation stop, int through) throws IOException, JSONException {
        JSONObject first = through == 0 ? request(transport, stop, 1, 1) : null;
        int total = first == null ? through : first.getInt("totalPostNum");
        // Invalid protocol must not become an empty successful page or unbounded arithmetic.
        if (total < 1 || total > 10000000) throw new IOException("invalid page bounds");
        List<HiwearAnnouncement> result = new ArrayList<>();
        Set<Long> seen = new HashSet<>();
        boolean limited = false;
        int end = total;
        for (int page = 0; page < MAX_PAGES && end > 0; page++) {
            stop.check();
            int start = Math.max(1, end - PAGE_SIZE + 1);
            JSONObject data = total == 1 && first != null ? first : request(transport, stop, start, end);
            JSONArray posts = data.getJSONArray("posts");
            if (posts.length() > PAGE_SIZE || posts.length() == 0) throw new IOException("invalid page");
            for (int i = 0; i < posts.length(); i++) {
                stop.check();
                JSONObject post = posts.getJSONObject(i);
                if (post.optBoolean("isDeleted", false)) continue;
                String author = post.optString("authorName", "");
                if (!isAllowedAuthor(author)) continue;
                long id = post.optLong("id", 0L);
                if (id <= 0 || !seen.add(id)) continue;
                String content = post.optString("content", "");
                if (content.length() > MAX_POST_CHARS) {
                    limited = true;
                    continue;
                }
                HiwearAnnouncement item = HiwearAnnouncementParser.parse(
                        ANNOUNCEMENT_TOPIC_ID, "", content, post.optLong("timestamp", 0L));
                if (!item.formatValid || !item.hasContent()) continue;
                item.postId = id;
                item.authorName = author;
                item.likeCount = Math.max(0, post.optInt("likeCount", 0));
                item.downloadLinks = com.RobinNotBad.BiliClient.hiwear.NoticeLinks.extract(content);
                item.floor = post.optInt("position", 0);
                result.add(item);
            }
            end = start - 1;
        }
        Collections.sort(result, (a, b) -> {
            int time = Long.compare(b.timestamp, a.timestamp);
            if (time != 0) return time;
            int floor = Integer.compare(b.floor, a.floor);
            return floor != 0 ? floor : Long.compare(b.postId, a.postId);
        });
        limited |= end > 0;

        stop.check();
        return new Result(result, limited, end);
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
                .header("User-Agent", "Re-BiliTerminal (manual announcement)")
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
                if (client == null) client = anonymousClientBuilder().build();
            }
        }
        return client;
    }
}
