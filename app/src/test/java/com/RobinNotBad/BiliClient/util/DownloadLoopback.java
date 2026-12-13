package com.RobinNotBad.BiliClient.util;

import java.io.BufferedReader;
import java.io.Closeable;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.List;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static java.nio.charset.StandardCharsets.UTF_8;

/** 测试专用。只在回环地址按顺序回复预先准备的数据，可模拟中途断开。 */
public final class DownloadLoopback implements Closeable {
    private final ServerSocket server;
    private final ConcurrentLinkedQueue<byte[]> replies = new ConcurrentLinkedQueue<>();
    final List<String> requests = new CopyOnWriteArrayList<>();
    private volatile IOException failure;
    final CountDownLatch stalled = new CountDownLatch(1);
    final CountDownLatch release = new CountDownLatch(1);
    private volatile boolean hold;

    public DownloadLoopback(ServerSocket server) throws IOException {
        this.server = server;
        server.bind(new InetSocketAddress("127.0.0.1", 0));
        Thread accept = new Thread(() -> {
            while (!server.isClosed()) {
                try (Socket peer = server.accept()) {
                    peer.setSoTimeout(5000);
                    BufferedReader in = new BufferedReader(new InputStreamReader(peer.getInputStream(), UTF_8));
                    String range = null, tag = null, line;
                    while ((line = in.readLine()) != null && !line.isEmpty()) {
                        if (line.startsWith("Range: ")) range = line.substring(7);
                        if (line.startsWith("If-Range: ")) tag = line.substring(10);
                    }
                    requests.add(range + "/" + tag);
                    byte[] data = replies.poll();
                    if (data == null) throw new IOException("意外的额外请求");
                    OutputStream out = peer.getOutputStream();
                    out.write(data);
                    out.flush();
                    if (hold) {
                        hold = false;
                        stalled.countDown();
                        try {
                            if (!release.await(15, TimeUnit.SECONDS)) throw new IOException("回环等待超时");
                        } catch (InterruptedException e) {
                            Thread.currentThread().interrupt();
                            return;
                        }
                    }
                } catch (IOException e) {
                    if (!server.isClosed()) failure = e;
                    return;
                }
            }
        }, "mp4-loopback");
        accept.setDaemon(true);
        accept.start();
    }

    void stallAfter(String contents) {
        hold = true;
        reply(contents);
    }

    public void reply(String contents) {
        replies.add(contents.getBytes(UTF_8));
    }

    public int port() {
        return server.getLocalPort();
    }

    @Override public void close() throws IOException {
        release.countDown();
        server.close();
        if (failure != null) throw failure;
    }
}
