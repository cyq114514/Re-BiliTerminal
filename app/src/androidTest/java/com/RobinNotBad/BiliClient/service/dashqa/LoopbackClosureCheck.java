package com.RobinNotBad.BiliClient.service.dashqa;

import java.io.IOException;
import java.net.ConnectException;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.SocketTimeoutException;

/** Test APK only: establish listener refusal, not merely a failed/ambiguous probe. */
final class LoopbackClosureCheck {
    private static final long BUDGET_MS = 2000;
    private static final int CONNECT_MS = 100;
    private static final int POLL_MS = 30;

    interface Clock { long now(); }
    interface Sleeper { void sleep(long millis) throws InterruptedException; }
    interface SocketFactory { Socket create() throws IOException; }
    interface RefusalPolicy { boolean confirmed(ConnectException failure); }

    private enum Observation { ACCEPTED, REFUSED, TIMEOUT, EXPIRED }

    static void requireClosed(int port, int sdk, Clock clock, Sleeper sleeper)
            throws IOException, InterruptedException {
        requireClosed(port, sdk, clock, sleeper, Socket::new);
    }

    static void requireClosed(int port, int sdk, Clock clock, Sleeper sleeper, SocketFactory sockets)
            throws IOException, InterruptedException {
        requireClosed(port, clock, sleeper, sockets, failure -> confirmedAndroidRefusal(sdk, failure));
    }

    /** The injectable policy also permits actual, explicitly host-only socket controls. */
    static void requireClosed(int port, Clock clock, Sleeper sleeper, SocketFactory sockets,
                              RefusalPolicy refusal)
            throws IOException, InterruptedException {
        final long start = clock.now();
        final InetSocketAddress address = new InetSocketAddress("127.0.0.1", port);
        while (true) {
            checkInterrupted();
            if (remaining(clock, start) <= 0) break;
            Observation observed = observe(address, clock, start, sockets, refusal);
            // Include socket cleanup and scheduling in the original shared budget.
            checkInterrupted();
            long left = remaining(clock, start);
            if (left <= 0) break;
            if (observed == Observation.REFUSED) {
                checkInterrupted();
                return;
            }
            // A timeout is inconclusive (e.g. a still-open listener's full backlog).
            // Only an actual refusal inside this same deadline may pass.
            try {
                sleeper.sleep(Math.min(POLL_MS, left));
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                throw interrupted;
            }
        }
        throw new AssertionError("indexedListenerStillAcceptingAfterClose");
    }

    private static Observation observe(InetSocketAddress address, Clock clock, long start,
                                       SocketFactory sockets, RefusalPolicy refusal)
            throws IOException, InterruptedException {
        try (Socket socket = sockets.create()) {
            checkInterrupted();
            long left = remaining(clock, start);
            if (left <= 0) return Observation.EXPIRED;
            // Catch only the actual connect outcome, never construction/close failures.
            try {
                socket.connect(address, (int) Math.min(CONNECT_MS, left));
                return Observation.ACCEPTED;
            } catch (ConnectException error) {
                if (!refusal.confirmed(error)) throw error;
                return Observation.REFUSED;
            } catch (SocketTimeoutException ambiguous) {
                return Observation.TIMEOUT;
            }
        }
    }

    /**
     * AOSP KitKat and later IoBridge wrap more than ECONNREFUSED in ConnectException.
     * The direct ErrnoException cause carries the stable symbolic name before the
     * localized strerror. Do not access the hidden pre-21 class or errno fields,
     * and do not use the outer exception's prose or a host fallback.
     */
    private static boolean confirmedAndroidRefusal(int sdk, ConnectException failure) {
        final Throwable cause = failure.getCause();
        final String expectedClass = sdk == 19 ? "libcore.io.ErrnoException"
                : sdk >= 21 ? "android.system.ErrnoException" : null;
        if (cause == null || expectedClass == null
                || !expectedClass.equals(cause.getClass().getName())) return false;
        final String message = cause.getMessage();
        return exactErrnoMessage(message, "connect failed: ECONNREFUSED (")
                || exactErrnoMessage(message, "isConnected failed: ECONNREFUSED (");
    }

    private static boolean exactErrnoMessage(String message, String prefix) {
        if (message == null || !message.startsWith(prefix) || !message.endsWith(")")
                || message.length() <= prefix.length() + 1) return false;
        // No dependence on the language/content of strerror. Require the complete
        // outer message boundary (no appended text, controls or unbalanced suffix).
        int depth = 0;
        for (int i = prefix.length(); i < message.length() - 1; i++) {
            char c = message.charAt(i);
            if (Character.isISOControl(c)) return false;
            if (c == '(') depth++;
            else if (c == ')' && --depth < 0) return false;
        }
        return depth == 0;
    }

    private static long remaining(Clock clock, long start) {
        long elapsed = clock.now() - start;
        return elapsed < 0 || elapsed >= BUDGET_MS ? 0 : BUDGET_MS - elapsed;
    }

    private static void checkInterrupted() throws InterruptedException {
        if (Thread.currentThread().isInterrupted()) {
            throw new InterruptedException("indexedListenerCloseProbeInterrupted");
        }
    }

    private LoopbackClosureCheck() {}
}
