package tv.biliclassic;

/**
 * Upstream debug text includes signed media URLs, query parameters, exception
 * messages and occasionally response data. Never forward a raw message, even
 * on Debug. Only structured fields from ClassicSession enter diagnostics.
 */
public final class SafeLog {
    private SafeLog() {}
    public static int d(String tag, String message, Throwable... ignored) { return 0; }
    public static int v(String tag, String message, Throwable... ignored) { return 0; }
    public static int i(String tag, String message, Throwable... ignored) { return 0; }
    public static int e(String tag, String message, Throwable... ignored) { return 0; }
    public static int w(String tag, String message, Throwable... ignored) { return 0; }
    public static int w(String tag, Throwable ignored) { return 0; }
    public static boolean isLoggable(String tag, int level) { return false; }
    public static String getStackTraceString(Throwable ignored) { return ""; }
    public static final int DEBUG = 3, VERBOSE = 2, INFO = 4, WARN = 5, ERROR = 6;
}
