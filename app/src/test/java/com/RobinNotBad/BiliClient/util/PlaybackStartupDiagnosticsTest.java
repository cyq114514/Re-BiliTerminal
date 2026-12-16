package com.RobinNotBad.BiliClient.util;

import org.junit.Test;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class PlaybackStartupDiagnosticsTest {
    @Test public void snapshotsDistinguishReadAndWriteAndKeepOnlySafeHost() {
        long[] now = {100};
        PlaybackStartupDiagnostics trace = new PlaybackStartupDiagnostics(
                () -> now[0], true, 80, 80, 30280, 7, true, 28);
        PlaybackStartupDiagnostics.Track audio = PlaybackStartupDiagnostics.Track.AUDIO;
        int req = trace.request(audio, "bytes=0-", 2);
        now[0] += 60;
        trace.response(req, 0, 0, "https://example/?Cookie=private", 206, 2, 20, 59);
        trace.response(req, 1, 0, "upos-sz.bilivideo.com", 206, 2, 30, 50);
        trace.upstream(audio, 1000, 20);
        trace.loopback(audio, 800, 4);
        trace.sample(700, 0);
        trace.stage(PlaybackStartupDiagnostics.Stage.FIRST_FRAME, 0);
        String report = trace.snapshot();
        assertTrue(report.contains("audio_id=30280 codecid=7"));
        assertTrue(report.contains("host=other"));
        assertTrue(report.contains("host=upos-sz.bilivideo.com"));
        assertTrue(report.contains("range=bytes=0-"));
        assertTrue(report.contains("ijk_read_Bps=700"));
        assertTrue(report.contains("AUDIO[in_B,out_B,read_ms,write_ms]=1000,800,20,4"));
        assertTrue(report.contains("t=60ms FIRST_FRAME"));
        assertFalse(report.contains("private"));
        assertFalse(report.contains("https://"));
    }

    @Test public void traceHasBoundedCaptureAndRing() {
        long[] now = {1};
        PlaybackStartupDiagnostics trace = new PlaybackStartupDiagnostics(
                () -> now[0], false, 80, 64, 0, 0, false, 19);
        for (int i = 0; i < 100; i++) {
            trace.stage(PlaybackStartupDiagnostics.Stage.SEEK, i);
            trace.sample(i, i);
        }
        now[0] += 35001;
        trace.stage(PlaybackStartupDiagnostics.Stage.ERROR, -10000);
        assertFalse(trace.active());
        String report = trace.snapshot();
        assertTrue(report.contains("mode=MP4 requested_qn=80 actual_qn=64"));
        assertTrue(report.contains("SEEK value=99"));
        assertFalse(report.contains("SEEK value=0"));
        assertFalse(report.contains("ERROR"));
    }
}
