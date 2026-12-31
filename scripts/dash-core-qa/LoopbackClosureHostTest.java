package com.RobinNotBad.BiliClient.service.dashqa;

import java.io.IOException;
import java.net.ConnectException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketAddress;
import java.net.SocketException;
import java.net.SocketTimeoutException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

/** Host controls exercise the exact test-APK helper; no Android/device PASS. */
public final class LoopbackClosureHostTest {
    private static final int PORT = 12345;

    private static void check(boolean ok, String reason) {
        if (!ok) throw new AssertionError(reason);
    }

    interface Action { void run() throws Exception; }

    private static Throwable fails(Class<? extends Throwable> type, Action action) throws Exception {
        try {
            action.run();
        } catch (Throwable failure) {
            if (type.isInstance(failure)) return failure;
            throw new AssertionError("unexpected failure", failure);
        }
        throw new AssertionError("unexpected pass");
    }

    private static void unproved(Action action) throws Exception {
        check("indexedListenerStillAcceptingAfterClose".equals(
                fails(AssertionError.class, action).getMessage()), "closure error changed");
    }

    private static final class Plan {
        final IOException connectFailure;
        final long connectMs;
        long createMs, closeMs;
        IOException createFailure, closeFailure;
        boolean interrupt;
        Plan(IOException failure, long millis) {
            connectFailure = failure;
            connectMs = millis;
        }
    }

    private static final class Script implements LoopbackClosureCheck.Clock,
            LoopbackClosureCheck.Sleeper, LoopbackClosureCheck.SocketFactory {
        final List<Plan> plans = new ArrayList<>();
        final Plan fallback;
        final List<Integer> timeouts = new ArrayList<>();
        long time;
        int opened, closed, sleeps;
        boolean interruptSleep;
        Script(Plan fallback, Plan... initial) {
            this.fallback = fallback;
            plans.addAll(Arrays.asList(initial));
        }
        @Override public long now() { return time; }
        @Override public void sleep(long millis) throws InterruptedException {
            check(millis > 0 && millis <= 30 && time + millis <= 2000, "sleep outside shared budget");
            sleeps++;
            if (interruptSleep) throw new InterruptedException("scripted cancellation");
            time += millis;
        }
        @Override public Socket create() throws IOException {
            final Plan step = opened < plans.size() ? plans.get(opened) : fallback;
            opened++;
            time += step.createMs;
            if (step.createFailure != null) throw step.createFailure;
            return new Socket() {
                @Override public void connect(SocketAddress endpoint, int millis) throws IOException {
                    InetSocketAddress a = (InetSocketAddress) endpoint;
                    check(a.getPort() == PORT && "127.0.0.1".equals(a.getAddress().getHostAddress()),
                            "not exact loopback endpoint");
                    check(millis > 0 && millis <= 100 && time + millis <= 2000,
                            "connect outside shared budget");
                    timeouts.add(millis);
                    time += step.connectMs < 0 ? millis : step.connectMs;
                    if (step.interrupt) Thread.currentThread().interrupt();
                    if (step.connectFailure != null) throw step.connectFailure;
                }
                @Override public synchronized void close() throws IOException {
                    closed++;
                    time += step.closeMs;
                    super.close();
                    if (step.closeFailure != null) throw step.closeFailure;
                }
            };
        }
        void run() throws Exception { run(21); }
        void run(int sdk) throws Exception {
            LoopbackClosureCheck.requireClosed(PORT, sdk, this, this, this);
        }
    }

    private static Plan timeout() { return new Plan(new SocketTimeoutException("ambiguous"), -1); }
    private static Plan refusal() {
        return new Plan(errno(21, "isConnected failed: ECONNREFUSED (Connection refused)"), 0);
    }

    private static ConnectException withCause(String outer, Throwable cause) {
        ConnectException e = new ConnectException(outer);
        e.initCause(cause);
        return e;
    }

    // The two model classes exist only in the host compiler's temporary fixture.
    private static Throwable modeledCause(int sdk, String message) {
        return sdk == 19 ? new libcore.io.ErrnoException(message)
                : new android.system.ErrnoException(message);
    }

    private static ConnectException errno(int sdk, String message) {
        return withCause("outer text is not proof", modeledCause(sdk, message));
    }
    private static Plan accepted() { return new Plan(null, 0); }

    /** Previous fixture's exact catch/poll logic, only clock/socket injection. */
    private static void old(Script s) throws Exception {
        long end = s.now() + 2000;
        do {
            try (Socket socket = s.create()) {
                socket.connect(new InetSocketAddress("127.0.0.1", PORT), 100);
            } catch (ConnectException closed) {
                return;
            }
            s.sleep(30);
        } while (s.now() < end);
        throw new AssertionError("indexedListenerStillAcceptingAfterClose");
    }

    private static void timeoutThenRefusal() throws Exception {
        Script negative = new Script(refusal(), timeout());
        fails(SocketTimeoutException.class, () -> old(negative));
        check(negative.opened == 1 && negative.closed == 1 && negative.sleeps == 0, "old negative");
        Script newer = new Script(refusal(), timeout());
        newer.run();
        check(newer.opened == 2 && newer.closed == 2 && newer.sleeps == 1
                && newer.time == 130 && newer.timeouts.equals(Arrays.asList(100, 100)), "new refusal proof");
        Script mixed = new Script(refusal(), accepted(), timeout());
        mixed.run();
        check(mixed.opened == 3 && mixed.closed == 3 && mixed.sleeps == 2, "accepted/timeout not proof");
    }

    private static void noProof() throws Exception {
        Script onlyTimeout = new Script(timeout());
        unproved(onlyTimeout::run);
        check(onlyTimeout.time == 2000 && onlyTimeout.opened == onlyTimeout.closed
                && onlyTimeout.timeouts.size() > 1 && onlyTimeout.timeouts.get(onlyTimeout.timeouts.size()-1) < 100,
                "timeouts must exhaust, not extend, shared deadline");
        Script stubborn = new Script(accepted());
        unproved(stubborn::run);
        check(stubborn.time == 2000 && stubborn.opened == stubborn.closed && stubborn.opened > 1,
                "accepting listener cannot pass");
    }

    private static void exactDeadline() throws Exception {
        Plan late = refusal(); late.createMs = 1900; late.closeMs = 100;
        Script atDeadline = new Script(late);
        unproved(atDeadline::run);
        check(atDeadline.time == 2000 && atDeadline.timeouts.equals(Arrays.asList(100))
                && atDeadline.closed == 1 && atDeadline.sleeps == 0, "refusal at deadline not proof");
        Plan past = refusal(); past.createMs = 1950; past.closeMs = 51;
        Script afterDeadline = new Script(past);
        unproved(afterDeadline::run);
        check(afterDeadline.time == 2001 && afterDeadline.timeouts.equals(Arrays.asList(50))
                && afterDeadline.closed == 1, "post-close late refusal");
        Plan expired = refusal(); expired.createMs = 2000;
        Script notStarted = new Script(expired);
        unproved(notStarted::run);
        check(notStarted.timeouts.isEmpty() && notStarted.closed == 1, "no connect when construction consumes budget");
        Plan justBefore = refusal(); justBefore.createMs = 1950; justBefore.closeMs = 49;
        Script timely = new Script(justBefore);
        timely.run();
        check(timely.time == 1999 && timely.timeouts.equals(Arrays.asList(50)), "timely refusal within original budget");
    }

    private static void errorsStayRed() throws Exception {
        IOException unexpected = new SocketException("unrelated connect error");
        Script fatal = new Script(refusal(), new Plan(unexpected, 0));
        check(fails(SocketException.class, fatal::run) == unexpected && fatal.opened == 1
                && fatal.closed == 1, "ordinary I/O unchanged");
        Plan failedClose = refusal(); failedClose.closeFailure = new SocketTimeoutException("close failure");
        Script noClose = new Script(failedClose);
        check(fails(SocketTimeoutException.class, noClose::run) == failedClose.closeFailure
                && noClose.opened == 1 && noClose.closed == 1, "close timeout not connect outcome");
        Plan closeRefusal = accepted(); closeRefusal.closeFailure = new ConnectException("close failure");
        Script noFalseRefusal = new Script(closeRefusal);
        check(fails(ConnectException.class, noFalseRefusal::run) == closeRefusal.closeFailure,
                "close exception cannot attest connect refusal");
        Plan failedCreate = refusal(); failedCreate.createFailure = new ConnectException("create failure");
        Script noCreate = new Script(failedCreate);
        check(fails(ConnectException.class, noCreate::run) == failedCreate.createFailure
                && noCreate.timeouts.isEmpty(), "constructor exception cannot attest connect refusal");
    }

    private static void interruptsStayRed() throws Exception {
        Script cancelled = new Script(refusal());
        Thread.currentThread().interrupt();
        try {
            fails(InterruptedException.class, cancelled::run);
            check(Thread.currentThread().isInterrupted() && cancelled.opened == 0, "pre-cancel");
        } finally { Thread.interrupted(); }
        Script sleepCancelled = new Script(refusal(), timeout());
        sleepCancelled.interruptSleep = true;
        try {
            fails(InterruptedException.class, sleepCancelled::run);
            check(Thread.currentThread().isInterrupted() && sleepCancelled.opened == 1
                    && sleepCancelled.closed == 1, "sleep cancel");
        } finally { Thread.interrupted(); }
        Plan stopped = refusal(); stopped.interrupt = true;
        Script interruptedRefusal = new Script(stopped);
        try {
            fails(InterruptedException.class, interruptedRefusal::run);
            check(Thread.currentThread().isInterrupted() && interruptedRefusal.closed == 1,
                    "interrupted refusal must not pass");
        } finally { Thread.interrupted(); }
    }

    private static void wrongRefusal(int sdk, ConnectException evidence) throws Exception {
        Script immediate = new Script(refusal(), new Plan(evidence, 0));
        check(fails(ConnectException.class, () -> immediate.run(sdk)) == evidence
                && immediate.opened == 1 && immediate.closed == 1 && immediate.sleeps == 0,
                "non-refusal connect error must be original and terminal");
        Script delayed = new Script(refusal(), timeout(), new Plan(evidence, 0));
        check(fails(ConnectException.class, () -> delayed.run(sdk)) == evidence
                && delayed.opened == 2 && delayed.closed == 2 && delayed.sleeps == 1,
                "timeout followed by non-refusal must be original and terminal");
    }

    private static void strictAndroidErrno() throws Exception {
        for (int sdk : new int[]{19, 21, 28}) {
            for (String function : new String[]{"connect", "isConnected"}) {
                // Locale/prose cannot be the acceptance key.
                ConnectException valid = errno(sdk, function + " failed: ECONNREFUSED (拒绝 (本地))");
                Script early = new Script(new Plan(valid, 0));
                early.run(sdk);
                check(early.closed == 1 && early.sleeps == 0, "actual modeled refusal");
                Script afterTimeout = new Script(new Plan(valid, 0), timeout());
                afterTimeout.run(sdk);
                check(afterTimeout.closed == 2 && afterTimeout.sleeps == 1, "timely refusal after timeout");
            }

            for (String wrong : new String[]{"ENETUNREACH", "EADDRNOTAVAIL", "EACCES", "ETIMEDOUT"}) {
                for (String function : new String[]{"connect", "isConnected"}) {
                    wrongRefusal(sdk, errno(sdk, function + " failed: " + wrong + " (not a refusal)"));
                }
            }
            String good = "isConnected failed: ECONNREFUSED (Connection refused)";
            wrongRefusal(sdk, new ConnectException(good));
            wrongRefusal(sdk, withCause(good, new IOException(good)));
            wrongRefusal(sdk, withCause(good, modeledCause(sdk == 19 ? 21 : 19, good)));
            wrongRefusal(sdk, withCause(good, new IOException(good, modeledCause(sdk, good))));
            for (String malformed : new String[]{
                    null, "prefix " + good, "read failed: ECONNREFUSED (x)",
                    "connect failed: EACCES (ECONNREFUSED)",
                    "connect failed: ECONNREFUSED_SUFFIX (x)",
                    "connect failed: ECONNREFUSED_EXTRA (x)",
                    "connect failed: ECONNREFUSED (x) appended",
                    "connect failed: ECONNREFUSED (x) appended)",
                    "connect failed: ECONNREFUSED (x\n)",
                    "connect failed: ECONNREFUSED ()",
                    "connect failed: ECONNREFUSED (x",
                    "connect failed: ECONNREFUSED (x(y)",
                    "connect failed: 111 (Connection refused)"}) {
                wrongRefusal(sdk, errno(sdk, malformed));
            }
        }

        // Old exact fixture aborts the timeout; R1's broad ConnectException
        // classification then incorrectly passes an unrelated errno. R2 must
        // rethrow that same error, not turn it into closure proof.
        ConnectException unreachable = errno(21, "isConnected failed: ENETUNREACH (Network unreachable)");
        Script original = new Script(refusal(), timeout(), new Plan(unreachable, 0));
        fails(SocketTimeoutException.class, () -> old(original));
        Script broadR1 = new Script(refusal(), timeout(), new Plan(unreachable, 0));
        LoopbackClosureCheck.requireClosed(PORT, broadR1, broadR1, broadR1, failure -> true);
        check(broadR1.closed == 2, "R1 negative control did not reproduce");
        wrongRefusal(21, unreachable);
    }

    /** Real Linux/JVM localhost control only; never used by the test APK's Android policy. */
    private static boolean hostRefusal(ConnectException failure) {
        return failure.getClass() == ConnectException.class && failure.getCause() == null
                && ("Connection refused".equals(failure.getMessage())
                    || "Connection refused (connect failed)".equals(failure.getMessage()));
    }

    private static void realSockets() throws Exception {
        ServerSocket listener = new ServerSocket(0, 8, InetAddress.getByName("127.0.0.1"));
        int port = listener.getLocalPort();
        AtomicInteger acceptedCount = new AtomicInteger();
        AtomicReference<IOException> acceptFailure = new AtomicReference<>();
        Thread accept = new Thread(() -> {
            while (!listener.isClosed()) {
                try (Socket peer = listener.accept()) {
                    // Close each real accepted probe so a backlog never fakes refusal.
                    acceptedCount.incrementAndGet();
                } catch (IOException ended) {
                    if (!listener.isClosed()) acceptFailure.set(ended);
                    return;
                }
            }
        }, "host-loopback-control");
        accept.setDaemon(true);
        accept.start();
        LoopbackClosureCheck.Clock clock = () -> System.nanoTime() / 1000000L;
        try {
            unproved(() -> LoopbackClosureCheck.requireClosed(port, clock, Thread::sleep, Socket::new,
                    LoopbackClosureHostTest::hostRefusal));
        } finally {
            listener.close();
            accept.join(1000);
        }
        check(!accept.isAlive() && acceptedCount.get() > 0 && acceptFailure.get() == null,
                "real open listener was not exercised or acceptor failed");
        LoopbackClosureCheck.requireClosed(port, clock, Thread::sleep, Socket::new,
                    LoopbackClosureHostTest::hostRefusal);
    }

    public static void main(String[] args) throws Exception {
        switch (args[0]) {
            case "timeout-then-refusal": timeoutThenRefusal(); break;
            case "no-proof": noProof(); break;
            case "deadline": exactDeadline(); break;
            case "errors": errorsStayRed(); break;
            case "interrupt": interruptsStayRed(); break;
            case "real-sockets": realSockets(); break;
            case "android-errno": strictAndroidErrno(); break;
            default: throw new AssertionError("unexpected scenario");
        }
    }
}
