package com.RobinNotBad.BiliClient.ui;

/** Shared by the device fixture and deterministic host tests. Times are elapsedRealtime milliseconds. */
final class CoverMotionEvidence {
    static final long WINDOW_MS = 5000;
    /** Two observations of the same attached row after the scroll command.
     * Waiting for the entire main queue can outlast a finite marquee. */
    static final class RowReady {
        private Object row, window;
        private int x,y,width,height;
        private long since;

        boolean sample(long now,long deadline,Object next,Object token,boolean laidOut,
                       int left,int top,int w,int h) {
            if(now>=deadline || next==null || token==null || !laidOut || w<=0 || h<=0){
                row=null;
                return false;
            }
            if(next!=row || token!=window || left!=x || top!=y || width!=w || height!=h || now<since){
                row=next;window=token;x=left;y=top;width=w;height=h;since=now;
                return false;
            }
            return now-since>=250;
        }
    }

    final long start;
    final boolean[] moved = new boolean[2];
    int samples;
    long acquired, completed;
    boolean expired;

    CoverMotionEvidence(long start) {
        this.start = start;
        completed = start;
    }

    // Commit neither label until the entire pair and final owner checks have completed.
    void record(long capturedAt, long checkedAt, boolean[] changes) {
        expired |= capturedAt < completed || checkedAt < capturedAt
                || capturedAt - start >= WINDOW_MS || checkedAt - start >= WINDOW_MS;
        acquired = capturedAt;
        completed = checkedAt;
        if (expired) return;
        if (samples > 0) {
            for (int n = 0; n < moved.length; n++) moved[n] |= changes[n];
        }
        samples++;
    }

    private static int green(int pixel) {
        return (pixel >>> 8) & 255;
    }

    private static int whiteInk(int pixel) {
        return green(pixel) * (pixel >>> 24) / 255;
    }

    // Failure attribution only: independent local draw/compositor polarity and
    // the existing joint-polarity prerequisite. Never grants movement.
    static final class Observation {
        int compared, localPairs, screenPairs, jointPairs;
        int maxLocalBright, maxLocalDark, maxScreenBright, maxScreenDark;
        int maxJointBright, maxJointDark;

        void record(int lb, int ld, int sb, int sd, int jb, int jd) {
            compared++;
            if (lb >= 4 && ld >= 4) localPairs++;
            if (sb >= 4 && sd >= 4) screenPairs++;
            if (jb >= 4 && jd >= 4) jointPairs++;
            maxLocalBright = Math.max(maxLocalBright, lb);
            maxLocalDark = Math.max(maxLocalDark, ld);
            maxScreenBright = Math.max(maxScreenBright, sb);
            maxScreenDark = Math.max(maxScreenDark, sd);
            maxJointBright = Math.max(maxJointBright, jb);
            maxJointDark = Math.max(maxJointDark, jd);
        }

        String summary() {
            return "compared=" + compared + " localPairs=" + localPairs
                    + " screenPairs=" + screenPairs + " jointPairs=" + jointPairs
                    + " localMax=" + maxLocalBright + "," + maxLocalDark
                    + " screenMax=" + maxScreenBright + "," + maxScreenDark
                    + " jointMax=" + maxJointBright + "," + maxJointDark;
        }
    }

    static boolean visibleMotion(int left, int top, int width, boolean round,
                                 int[] priorInk, int[] ink, int[] priorScreen, int[] screen) {
        return visibleMotion(left, top, width, round, priorInk, ink, priorScreen, screen, null);
    }

    static boolean visibleMotion(int left, int top, int width, boolean round,
                                 int[] priorInk, int[] ink, int[] priorScreen, int[] screen,
                                 Observation diagnostics) {
        int brighter = 0, darker = 0;
        int lb = 0, ld = 0, sb = 0, sd = 0;
        // Compare support independently of brightness. Negative marks pixels outside the glass.
        int[] before = new int[screen.length], after = new int[screen.length];
        for (int p = 0; p < screen.length; p++) {
            int dx = left + p % width - 120, dy = top + p / width - 120;
            if (round && dx * dx + dy * dy > 116 * 116) {
                before[p] = after[p] = -1;
                continue;
            }
            int old = whiteInk(priorInk[p]), now = whiteInk(ink[p]);
            before[p] = old > 0 ? 1 : 0;
            after[p] = now > 0 ? 1 : 0;
            int local = now - old;
            int shown = green(screen[p]) - green(priorScreen[p]);
            if (local >= 32 && shown >= 12) brighter++;
            if (local <= -32 && shown <= -12) darker++;
            if (diagnostics != null) {
                if (local >= 32) lb++;
                if (local <= -32) ld++;
                if (shown >= 12) sb++;
                if (shown <= -12) sd++;
            }
        }
        if (diagnostics != null) diagnostics.record(lb, ld, sb, sd, brighter, darker);
        if (brighter < 4 || darker < 4) return false;

        // Score each shift against zero on exactly the same row overlap. Both
        // the ink mask and real screen must improve for the same displacement.
        int limit = Math.min(40, width / 3);
        for (int distance = 1; distance <= limit; distance++) {
            for (int shift = -distance; shift <= distance; shift += 2 * distance) {
                int fixed = 0, shifted = 0, fixedScreen = 0, shiftedScreen = 0, matched = 0;
                for (int row = 0; row < screen.length; row += width) {
                    int end = row + width - Math.max(0, shift);
                    for (int p = row + Math.max(0, -shift); p < end; p++) {
                        int q = p + shift;
                        if (before[p] < 0 || before[q] < 0) continue;
                        if ((before[p] | before[q] | after[p]) == 0) continue;
                        if (after[p] != before[p]) fixed++;
                        if (after[p] != before[q]) shifted++;
                        if (after[p] == 1 && before[q] == 1) matched++;
                        fixedScreen += Math.abs(green(screen[p]) - green(priorScreen[p]));
                        shiftedScreen += Math.abs(green(screen[p]) - green(priorScreen[q]));
                    }
                }
                if (matched >= 4 && fixed >= 4 && shifted * 5 < fixed * 4
                        && shiftedScreen * 5 < fixedScreen * 4) return true;
            }
        }
        return false;
    }
}
