package com.RobinNotBad.BiliClient.ui;

import android.os.Debug;
import android.util.Log;

import java.util.concurrent.Callable;

/** Bounded, diagnostic-only timing of existing round-180 loaded polls. Never a receipt. */
final class HiwearPaintTiming {
    // Wall / executing thread CPU / optional dispatch-to-start, in microseconds.
    // '-' means absent or unfinished, -1 means thread CPU unavailable.
    static final class Span {
        private long submitted, start, cpu, cpuUs, dispatchUs = -1;
        private volatile long wallUs = -1;

        void submit() { submitted = System.nanoTime(); }
        void begin() {
            start = System.nanoTime();
            if (submitted != 0) dispatchUs = (start - submitted) / 1000;
            cpu = Debug.threadCpuTimeNanos();
        }
        void end() {
            long now = Debug.threadCpuTimeNanos();
            cpuUs = cpu < 0 || now < cpu ? -1 : (now - cpu) / 1000;
            wallUs = (System.nanoTime() - start) / 1000;
        }
        @Override public String toString() {
            long wall = wallUs;
            if (wall < 0) return "-";
            return wall + "/" + cpuUs + (dispatchUs < 0 ? "" : "/" + dispatchUs);
        }
    }

    static Runnable measured(Span span, Runnable original) {
        if (span == null) return original;
        span.submit();
        return () -> {
            span.begin();
            try { original.run(); } finally { span.end(); }
        };
    }

    static <T> Callable<T> worker(Span span, Callable<T> original) {
        if (span == null) return original;
        span.submit();
        return () -> {
            span.begin();
            try { return original.call(); } finally { span.end(); }
        };
    }

    static final class Glyph {
        final Span main = new Span(), draw = new Span(), pixels = new Span();
        final Span scan = new Span(), crop = new Span();
        int area = -1, strong = -1;
        @Override public String toString() {
            return main + " draw=" + draw + " pixels=" + pixels + " scan=" + scan
                    + " crop=" + crop + " area=" + area + " strong=" + strong;
        }
    }

    final Span poll = new Span(), ownerBefore = new Span(), ownerAfter = new Span();
    final Glyph before = new Glyph(), after = new Glyph();
    final Span capture = new Span(), metrics = new Span(), worker = new Span();
    final Span score = new Span(), sleep = new Span();
    private final int index;
    private final long start = System.nanoTime();

    HiwearPaintTiming(int index) {
        this.index = index;
        poll.begin();
    }

    // Serialize only after painted() has chosen its verdict, including on timeout.
    void report(int polls, int qualified, boolean accepted) {
        try {
            Log.i("AU-QA", "HIWEAR_PAINT_TIME_V1 round-180 loaded us=wall/cpu[/dispatch]"
                    + " poll=" + index + "/" + polls + " qualified=" + qualified + " accepted=" + accepted
                    + " untilReportUs=" + (System.nanoTime() - start) / 1000
                    + " work=" + poll + " ownerBefore=" + ownerBefore + " glyphBefore=" + before
                    + " capture=" + capture + " metrics=" + metrics + " worker=" + worker
                    + " glyphAfter=" + after + " score=" + score + " ownerAfter=" + ownerAfter
                    + " sleep=" + sleep);
        } catch (RuntimeException ignored) { /* No change to the proof or the rejection. */ }
    }
}
