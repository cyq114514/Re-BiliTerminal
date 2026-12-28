package com.RobinNotBad.BiliClient.ui;

import android.app.Instrumentation;
import android.net.LocalServerSocket;
import android.net.LocalSocket;
import android.os.Bundle;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.nio.charset.Charset;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicReference;

/** Transfer-only API19 test instrumentation. Never launches UI or reads an arbitrary path. */
final class LegacyQookieSocketSession {
    private static final int MAX_BYTES = 4 * 1024 * 1024;
    private static final Charset ASCII = Charset.forName("US-ASCII");
    private static final byte[] REQUEST = "RBQREQ01".getBytes(ASCII);
    private static final byte[] DATA = "RBQDATA1".getBytes(ASCII);
    private static final byte[] DONE = "RBQEND01".getBytes(ASCII);
    private static final byte[] ACK = "RBQACK01".getBytes(ASCII);
    private LegacyQookieSocketSession() {}

    private static byte[] token(String value) throws IOException {
        if (value == null || !value.matches("[a-f0-9]{64}")) throw new IOException("socket capability");
        byte[] bytes = new byte[32];
        for (int i = 0; i < bytes.length; i++) {
            bytes[i] = (byte) Integer.parseInt(value.substring(i * 2, i * 2 + 2), 16);
        }
        return bytes;
    }

    private static void match(DataInputStream in, byte[] expected) throws IOException {
        byte[] actual = new byte[expected.length];
        in.readFully(actual);
        if (!MessageDigest.isEqual(expected, actual)) throw new IOException("socket frame");
    }

    static void serve(Instrumentation runner, Bundle args, final String mode, final File directory,
                      final List<String> files) throws Exception {
        final boolean preflight = "preflight".equals(mode);
        if (!(preflight || "capture".equals(mode)) || files.size() != (preflight ? 6 : 69))
            throw new IOException("socket inventory");
        String socketName = args.getString("qookieSocket");
        if (socketName == null || !socketName.matches("rebili-qookie-[a-f0-9]{24}"))
            throw new IOException("socket name");
        final byte[] capability = token(args.getString("qookieToken"));
        final int uid = android.os.Process.myUid();
        final int sessionPid = android.os.Process.myPid();
        if (uid < 10000 || uid > 19999 || uid != runner.getTargetContext().getApplicationInfo().uid)
            throw new IOException("socket app owner");
        // Bind an abstract Unix listener only inside this isolated test process.
        // No INTERNET permission, external interface, filesystem stage or root data reader.
        final LocalServerSocket listener;
        try { listener = new LocalServerSocket(socketName); }
        catch (IOException ex) { throw new IOException("socket listener create"); }
        final AtomicReference<LocalSocket> accepted = new AtomicReference<>();
        ExecutorService worker = null;
        Future<Void> task = null;
        Exception failure = null;
        try {
            worker = Executors.newSingleThreadExecutor();
            task = worker.submit(new Callable<Void>() {
                @Override public Void call() throws Exception {
                    LocalSocket connection = listener.accept(); // at most one peer, no accept loop
                    accepted.set(connection);
                    try {
                        connection.setSoTimeout(12000); // KitKat JNI sets both recv/send timeouts.
                        exchange(connection, capability, preflight, directory, files);
                    } finally {
                        try { connection.close(); }
                        finally { accepted.compareAndSet(connection, null); }
                    }
                    return null;
                }
            });
            Bundle ready = new Bundle();
            ready.putString("stream", "REBILI_QOOKIE_CHANNEL_READY " + mode);
            runner.sendStatus(0, ready);
            task.get(75, TimeUnit.SECONDS);
        } catch (TimeoutException ex) {
            failure = new IOException("socket session deadline");
        } catch (ExecutionException ex) {
            // Never publish raw socket error strings, app paths, arguments or tokens.
            failure = new IOException("socket session rejected");
        } catch (Exception ex) {
            failure = new IOException("socket session failed");
        } finally {
            // Release listener even if the host never connects, and close an
            // accepted socket to unblock IO. Never keep a background fixture.
            try { listener.close(); } catch (IOException ex) {
                if (failure == null) failure = new IOException("socket listener cleanup");
            }
            LocalSocket current = accepted.getAndSet(null);
            if (current != null) try { current.close(); } catch (IOException ex) {
                if (failure == null) failure = new IOException("socket peer cleanup");
            }
            if (task != null && !task.isDone()) task.cancel(true);
            boolean stopped = worker == null;
            if (worker != null) {
                worker.shutdownNow();
                try { stopped = worker.awaitTermination(5, TimeUnit.SECONDS); }
                catch (InterruptedException ex) { Thread.currentThread().interrupt(); }
            }
            if (!stopped) {
                // Last-resort fail closed: never resolve another process or
                // package. Only this exact synthetic receiver's own PID may
                // terminate, with no PASS or stranded socket worker.
                Arrays.fill(capability, (byte) 0);
                if (android.os.Process.myPid() == sessionPid && android.os.Process.myUid() == uid
                        && uid == runner.getTargetContext().getApplicationInfo().uid
                        && "com.RobinNotBad.BiliClient.re.test".equals(runner.getTargetContext().getPackageName()))
                    android.os.Process.killProcess(sessionPid);
                throw new IOException("socket worker did not stop");
            }
            // Accept may have won the race against the first cleanup.
            current = accepted.getAndSet(null);
            if (current != null) try { current.close(); } catch (IOException ex) {
                if (failure == null) failure = new IOException("socket peer cleanup");
            }
            Arrays.fill(capability, (byte) 0);
        }
        if (failure != null) throw failure;
    }

    private static void exchange(LocalSocket connection, byte[] capability, boolean preflight,
                                 File directory, List<String> files) throws Exception {
        DataInputStream in = new DataInputStream(new BufferedInputStream(connection.getInputStream()));
        DataOutputStream out = new DataOutputStream(new BufferedOutputStream(connection.getOutputStream()));
        match(in, REQUEST);
        match(in, capability); // the random one-use capability is authority, not any peer UID.
        if (in.readUnsignedByte() != (preflight ? 0 : 1) || in.readInt() != files.size())
            throw new IOException("socket inventory");
        int[] lengths = new int[files.size()];
        byte[][] hashes = new byte[files.size()][32];
        long total = 0;
        for (int i = 0; i < files.size(); i++) {
            int length = in.readInt();
            if (length <= 0 || length > MAX_BYTES) throw new IOException("socket source size");
            lengths[i] = length;
            total += length;
            in.readFully(hashes[i]);
            File file = LegacyQookieSources.regular(directory, files.get(i), false);
            if (file.length() != length) throw new IOException("socket source length");
        }
        if (total > 69L * MAX_BYTES) throw new IOException("socket inventory size");
        out.write(DATA);
        out.writeInt(files.size());
        byte[] buffer = new byte[8192];
        for (int i = 0; i < files.size(); i++) {
            String name = files.get(i); // fixed inventory only; no path supplied by the peer.
            File source = LegacyQookieSources.regular(directory, name, false);
            if (source.length() != lengths[i]) throw new IOException("socket source length");
            out.writeInt(i);
            out.writeInt(lengths[i]);
            MessageDigest sha = MessageDigest.getInstance("SHA-256");
            try (FileInputStream stream = new FileInputStream(source)) {
                LegacyQookieSources.regular(directory, name, false);
                int remaining = lengths[i];
                while (remaining > 0) {
                    int n = stream.read(buffer, 0, Math.min(remaining, buffer.length));
                    if (n <= 0) throw new IOException("socket source truncated");
                    remaining -= n;
                    sha.update(buffer, 0, n);
                    out.write(buffer, 0, n);
                }
                if (stream.read() != -1) throw new IOException("socket source grew");
            }
            LegacyQookieSources.regular(directory, name, false);
            if (source.length() != lengths[i] || !MessageDigest.isEqual(sha.digest(), hashes[i]))
                throw new IOException("socket source changed");
        }
        out.write(DONE);
        out.flush();
        match(in, ACK);
        if (in.read() != -1) throw new IOException("socket request trailer");
        connection.shutdownOutput();
    }
}
