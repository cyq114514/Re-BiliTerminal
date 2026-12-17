package com.RobinNotBad.BiliClient;

import org.junit.Test;
import static org.junit.Assert.*;

/** Local diagnostics must not include the transport's potentially sensitive exception text. */
public final class ClassicLocalCrashTest {
    @Test public void crashAndNestedCauseNeverPersistMessagesOrSourcePaths() {
        Throwable problem = new IllegalStateException("CANARY_A", new java.io.IOException("CANARY_B"));
        problem.setStackTrace(new StackTraceElement[] {
                new StackTraceElement("com.example.Player", "load", "CANARY_FILENAME", 80)
        });
        String stack = ErrorCatch.safeStack(problem);
        assertFalse(stack.contains("CANARY"));
        assertTrue(stack.contains("com.example.Player.load:80"));
        assertTrue(stack.contains("java.io.IOException"));
    }
}
