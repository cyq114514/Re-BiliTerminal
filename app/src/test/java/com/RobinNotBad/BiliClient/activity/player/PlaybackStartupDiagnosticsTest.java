package com.RobinNotBad.BiliClient.activity.player;

import com.RobinNotBad.BiliClient.activity.player.PlaybackStartupDiagnostics.Stage;
import org.junit.Test;
import static org.junit.Assert.*;

public class PlaybackStartupDiagnosticsTest {
    private static final String ROUTE =
            "event=win track=audio offset=123456 total=999999 route=1 code=206 ms=456";
    private long now = 1200;
    private final PlaybackStartupDiagnostics diag =
            new PlaybackStartupDiagnostics(() -> now, 1000, true, 80, 80);

    @Test public void onlyFixedNumericProxyEventsAreAccepted() {
        diag.route(null);
        diag.route("");
        diag.route(ROUTE + " ");
        diag.route(ROUTE + " host=cdn");
        diag.route(ROUTE + "\nCookie: private");
        diag.route(ROUTE.replace("win", "unknown"));
        diag.route(ROUTE.replace("audio", "video?token=secret"));
        diag.route(ROUTE.replace("route=1", "route="));
        diag.route(ROUTE.replace("code=206", "code=206x"));
        diag.route(ROUTE.replace("123456", "12345678901234567890"));
        assertEquals("origin=setDisplay unit=ms mode=DASH requested_qn=80 actual_qn=80\n",
                diag.nextSnapshot());
        diag.route(ROUTE);
        diag.route("event=disarm track=both offset=-1 total=-1 route=-1 code=-1 ms=-1");
        String out = diag.nextSnapshot();
        assertTrue(out.contains("200 " + ROUTE + "\n"));
        assertTrue(out.contains("200 event=disarm track=both"));
    }

    @Test public void separateAttemptsKeepDistinctClockBasesAndCheckpoints() {
        diag.stage(Stage.HISTORY_SEEK, 1_440_000);
        now += 3200;
        diag.stage(Stage.VIDEO_SEEK_FRAME, 0);
        String first = diag.nextSnapshot();
        assertTrue(first.contains("200 HISTORY_SEEK=1440000\n3400 VIDEO_SEEK_FRAME=0\n"));
        assertNull(diag.nextSnapshot());
        diag.allowRetry();
        assertEquals(first, diag.nextSnapshot());

        PlaybackStartupDiagnostics retry = new PlaybackStartupDiagnostics(() -> now, now, false, 80, 64);
        diag.route(ROUTE);
        assertNotEquals(diag.id, retry.id);
        assertEquals("origin=setDisplay unit=ms mode=MP4 requested_qn=80 actual_qn=64\n",
                retry.nextSnapshot());
    }

    @Test public void independentLimitsKeepFrameVisibleAndStopRecordingAfterWindow() {
        for (int i = 0; i < 500; i++) {
            diag.route(ROUTE);
            diag.stage(Stage.IJK_BPS, 1234);
        }
        diag.stage(Stage.VIDEO_FRAME, 0);
        String snapshot = diag.nextSnapshot();
        assertEquals(96, snapshot.split("event=win", -1).length - 1);
        assertEquals(64, snapshot.split("IJK_BPS", -1).length - 1);
        assertTrue(snapshot.contains("200 VIDEO_FRAME=0"));
        now = 1000 + PlaybackStartupDiagnostics.WINDOW_MS + 1;
        diag.route(ROUTE);
        diag.stage(Stage.MANUAL_SEEK, 1600);
        assertNull(diag.nextSnapshot());
    }
}
