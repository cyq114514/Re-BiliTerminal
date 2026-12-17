package com.RobinNotBad.BiliClient;

import android.content.Context;
import android.content.Intent;
import com.RobinNotBad.BiliClient.activity.CatchActivity;
import com.RobinNotBad.BiliClient.util.CrashStats;
import com.RobinNotBad.BiliClient.util.ResumePageUtil;
import java.io.OutputStreamWriter;
import java.nio.charset.StandardCharsets;

/** Classic lab: a single private, bounded local crash snapshot. No queue or transport. */
public final class ErrorCatch implements Thread.UncaughtExceptionHandler {
    private static final ErrorCatch INSTANCE = new ErrorCatch();
    private Context context;

    public static ErrorCatch getInstance() { return INSTANCE; }
    public void init(Context value) {
        context = value.getApplicationContext();
        Thread.setDefaultUncaughtExceptionHandler(this);
    }

    public static void initEarly(Context value) { installLocalOnly(value); }
    public static void initCrashProcess(Context value) { installLocalOnly(value); }
    private static void installLocalOnly(Context value) {
        Thread.setDefaultUncaughtExceptionHandler((thread, error) -> {
            try { save(value, safeStack(error)); } catch (Throwable ignored) {}
            android.os.Process.killProcess(android.os.Process.myPid());
        });
    }

    // No exception messages, thread names, URLs, request headers or absolute paths.
    static String safeStack(Throwable error) {
        StringBuilder text = new StringBuilder();
        for (int depth = 0; error != null && depth < 4; depth++, error = error.getCause()) {
            if (depth > 0) text.append("Caused by: ");
            text.append(error.getClass().getName()).append('\n');
            StackTraceElement[] frames = error.getStackTrace();
            for (int i = 0; i < Math.min(60, frames.length); ++i) {
                StackTraceElement item = frames[i];
                String owner = item.getClassName();
                String method = item.getMethodName();
                if (!owner.matches("[A-Za-z0-9_.$]{1,220}") || !method.matches("[A-Za-z0-9_$<>-]{1,120}")) continue;
                text.append("  at ").append(owner).append('.').append(method)
                        .append(':').append(item.getLineNumber()).append('\n');
            }
        }
        return text.toString();
    }

    private static void save(Context value, String stack) {
        try (OutputStreamWriter writer = new OutputStreamWriter(
                value.openFileOutput("classic-last-crash.txt", Context.MODE_PRIVATE), StandardCharsets.UTF_8)) {
            writer.write(stack);
        } catch (Throwable ignored) {}
    }

    @Override public void uncaughtException(Thread thread, Throwable error) {
        try { ResumePageUtil.clear(); } catch (Throwable ignored) {}
        try { CrashStats.record("java"); } catch (Throwable ignored) {}
        try {
            String stack = safeStack(error);
            save(context, stack);
            context.startActivity(new Intent(context, CatchActivity.class)
                    .putExtra("stack", stack).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        } catch (Throwable ignored) {}
        android.os.Process.killProcess(android.os.Process.myPid());
    }
}
