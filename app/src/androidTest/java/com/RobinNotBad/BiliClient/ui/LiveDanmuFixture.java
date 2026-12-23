package com.RobinNotBad.BiliClient.ui;

import android.os.Handler;
import android.os.HandlerThread;
import android.os.SystemClock;

import com.RobinNotBad.BiliClient.util.NetWorkUtil;

import org.json.JSONObject;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.lang.reflect.Field;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.zip.DeflaterOutputStream;
import okhttp3.*;
import okio.ByteString;

/** Test transport only: all HTTP ends at an interceptor; no DNS, socket, login or real room. */
final class LiveDanmuFixture implements AutoCloseable {
    final AtomicInteger metadata = new AtomicInteger(), connects = new AtomicInteger(), beats = new AtomicInteger();
    final AtomicReference<FixtureSocket> current = new AtomicReference<>();
    private final AtomicReference<OkHttpClient> installed;
    private final OkHttpClient old, fixture;
    private final HandlerThread reader = new HandlerThread("fixture-ws-reader");
    private final Handler callbacks;
    final java.util.concurrent.CountDownLatch blocked = new java.util.concurrent.CountDownLatch(1),
            cancelled = new java.util.concurrent.CountDownLatch(1);
    final java.util.concurrent.atomic.AtomicBoolean holdNext = new java.util.concurrent.atomic.AtomicBoolean();
    volatile boolean closing;
    private static final String HOST = "broadcastlv.chat.bilibili.com";
    private static final String RESPONSE = "{\"data\":{\"host_list\":[{\"host\":\"" + HOST +
            "\",\"wss_port\":443}],\"token\":\"local-fixture\"}}";

    LiveDanmuFixture() throws ReflectiveOperationException {
        Field f = NetWorkUtil.class.getDeclaredField("INSTANCE");
        f.setAccessible(true);
        @SuppressWarnings("unchecked") AtomicReference<OkHttpClient> ref = (AtomicReference<OkHttpClient>) f.get(null);
        installed = ref;
        reader.start();
        callbacks = new Handler(reader.getLooper());
        OkHttpClient http = new OkHttpClient.Builder().addInterceptor(chain -> {
            Request r = chain.request();
            boolean info = r.url().host().equals("api.live.bilibili.com")
                    && r.url().encodedPath().endsWith("/getDanmuInfo") && "771".equals(r.url().queryParameter("id"));
            if (info) {
                metadata.incrementAndGet();
                if (holdNext.compareAndSet(true, false)) {
                    blocked.countDown();
                    long timeout = SystemClock.elapsedRealtime() + 12000;
                    while (!chain.call().isCanceled() && !closing && SystemClock.elapsedRealtime() < timeout)
                        SystemClock.sleep(20);
                    if (chain.call().isCanceled()) cancelled.countDown();
                    throw new IOException("fixture metadata stopped");
                }
            }
            return new Response.Builder().request(r).protocol(Protocol.HTTP_1_1).code(200).message("fixture")
                    .body(ResponseBody.create(MediaType.parse("application/json"), info ? RESPONSE : "{\"code\":-404}")).build();
        }).build();
        fixture = new OkHttpClient() {
            @Override public Call newCall(Request r) { return http.newCall(r); }
            @Override public WebSocket newWebSocket(Request request, WebSocketListener listener) {
                if (!HOST.equals(request.url().host())) throw new AssertionError("unexpected WS host");
                FixtureSocket socket = new FixtureSocket(listener);
                current.set(socket); connects.incrementAndGet();
                callbacks.post(() -> listener.onOpen(socket, new Response.Builder().request(socket.request())
                        .protocol(Protocol.HTTP_1_1).code(101).message("local fixture").build()));
                return socket;
            }
        };
        old = installed.getAndSet(fixture);
    }

    @Override public void close() {
        closing = true;
        callbacks.removeCallbacksAndMessages(null);
        reader.quitSafely();
        installed.compareAndSet(fixture, old);
    }

    static byte[] packet(int v, int op, byte[] data) {
        return ByteBuffer.allocate(16 + data.length).putInt(16 + data.length).putShort((short)16)
                .putShort((short)v).putInt(op).putInt(1).put(data).array();
    }
    private static byte[] json(int op, String text) { return packet(1, op, text.getBytes(StandardCharsets.UTF_8)); }
    final class FixtureSocket implements WebSocket {
        final WebSocketListener listener;
        final java.util.concurrent.CountDownLatch retired = new java.util.concurrent.CountDownLatch(1);
        volatile boolean cancelled;
        FixtureSocket(WebSocketListener listener) { this.listener = listener; }
        @Override public Request request() { return new Request.Builder().url("http://127.0.0.1/fixture").build(); }
        @Override public long queueSize() { return 0; }
        @Override public boolean send(String value) { throw new AssertionError("unexpected text frame"); }
        @Override public boolean send(ByteString data) {
            if (cancelled) return false;
            int op = data.getByte(11);
            if (op == 7) {
                try {
                    JSONObject auth = new JSONObject(data.substring(16).utf8());
                    if (auth.getInt("protover") != 2 || auth.getLong("roomid") != 771
                            || !"local-fixture".equals(auth.getString("key"))) throw new AssertionError("bad auth");
                } catch (org.json.JSONException bad) { throw new AssertionError(bad); }
                deliver(json(8, "{\"code\":0}"));
            } else if (op == 2) {
                beats.incrementAndGet();
                deliver(packet(1, 3, new byte[4]));
            } else throw new AssertionError("unexpected opcode " + op);
            return true;
        }
        @Override public boolean close(int code, String reason) { return true; }
        @Override public void cancel() { cancelled = true; retired.countDown(); }
        void disconnect() { callbacks.post(() -> listener.onFailure(this, new IOException("fixture disconnect"), null)); }
        private void deliver(byte[] payload) { callbacks.post(() -> listener.onMessage(this, ByteString.of(payload))); }
        void sendBatch(String text) throws IOException {
            ByteArrayOutputStream compressed = new ByteArrayOutputStream();
            try (DeflaterOutputStream deflate = new DeflaterOutputStream(compressed)) {
                deflate.write(json(5, "{\"cmd\":\"WATCHED_CHANGE\",\"data\":{\"text_large\":\"12\"}}"));
                deflate.write(json(5, "{\"cmd\":\"DANMU_MSG:4\",\"info\":[[],"+JSONObject.quote(text)+"]}"));
            }
            deliver(packet(2, 5, compressed.toByteArray()));
        }
    }
}
