package com.RobinNotBad.BiliClient.activity.player;

import android.os.Bundle;
import android.os.SystemClock;
import tv.danmaku.ijk.media.player.IjkMediaPlayer;

/** Per IJK instance, only until prepared. Never read native URL, IP, FD or request headers.
 * Native callbacks update counters only; na means the binary did not report the event. */
final class LiveOpenEvidence implements IjkMediaPlayer.OnNativeInvokeListener {
    private final long startMs = SystemClock.elapsedRealtime();
    private int tcpCount, tcpError, httpCount, httpCode, httpError;

    long elapsedMs() { return SystemClock.elapsedRealtime() - startMs; }

    @Override public boolean onNativeInvoke(int event, Bundle args) {
        if (args == null) return false;
        if (event == CTRL_DID_TCP_OPEN || event == EVENT_DID_HTTP_OPEN) {
            synchronized (this) {
                int error = args.getInt(ARG_ERROR);
                if (event == CTRL_DID_TCP_OPEN) { tcpCount++; tcpError = error; }
                else { httpCount++; httpCode = args.getInt(ARG_HTTP_CODE); httpError = error; }
            }
        }
        return false; // Observe only. Do not intercept normal IJK handling.
    }

    synchronized boolean sawIoBeforeStatus() {
        return httpCount > 0 && httpCode == 0 && httpError == -5;
    }

    synchronized String summary() {
        return "elapsedMs=" + elapsedMs()
                + " tcpEvents=" + tcpCount + " lastTcpErr=" + (tcpCount == 0 ? "na" : tcpError)
                + " httpEvents=" + httpCount + " lastHttp=" + (httpCount == 0 ? "na" : httpCode)
                + " lastHttpErr=" + (httpCount == 0 ? "na" : httpError);
    }
}
