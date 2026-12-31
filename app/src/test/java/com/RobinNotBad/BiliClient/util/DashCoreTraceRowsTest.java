package com.RobinNotBad.BiliClient.util;

import org.junit.Test;
import static org.junit.Assert.*;

public class DashCoreTraceRowsTest {
    @Test public void pressureRetainsIndexIdentityAndCompletionWithWholeRows() {
        DashCoreTraceRows rows = new DashCoreTraceRows();
        rows.add(1, "source", '-', 0, 1, 80, 0);
        rows.add(2, "index_timing", 'v', 4, 1000, 500, 120000);
        rows.add(3, "index_extent", 'a', 5, 19400000, 32770728, 81);
        rows.add(4, "native_completion", '-', 0, 119750, 404000, 404000);
        rows.add(5, "native_completion_state", '-', 0, 32, -1, -1);
        for (int i = 6; i < 3606; i++)
            rows.add(i, "local_end", 'v', i, 206, 32770727, 100);
        rows.add(3606, "native_completion_disposition", '-', 0, 0, 119750, 0);
        rows.add(3607, "resume_path", '-', 0, 0, -1, 119750);
        rows.add(3608, "closed", '-', 0, 0, 0, 0);
        String report = rows.snapshot();
        assertTrue(report.length() < 48_000);
        String saved = DashCoreDiagnosticsLog.merge("", "00000000-0000-0000-0000-000000000000", report);
        assertTrue(saved.contains(report));
        assertTrue(saved.length() <= 256 * 1024);
        assertTrue(report.contains("2,index_timing,v,4,1000,500,120000\n"));
        assertTrue(report.contains("3,index_extent,a,5,19400000,32770728,81\n"));
        assertTrue(report.contains("4,native_completion,-,0,119750,404000,404000\n"));
        assertTrue(report.contains("5,native_completion_state,-,0,32,-1,-1\n"));
        assertTrue(report.contains("3605,local_end,v,3605,206,32770727,100\n"));
        assertTrue(report.contains("3607,resume_path,-,0,0,-1,119750\n"));
        assertTrue(report.contains("3608,closed,-,0,0,0,0\n"));
        assertFalse(report.endsWith("dropped=0"));
        long previous = -1;
        for (String line : report.split("\n")) {
            if (line.startsWith("elapsed_ms") || line.startsWith("dropped=")) continue;
            String[] parts = line.split(",");
            assertEquals(7, parts.length);
            long elapsed = Long.parseLong(parts[0]);
            assertTrue(elapsed > previous);
            previous = elapsed;
            for (int i = 3; i < parts.length; i++) Long.parseLong(parts[i]);
        }
    }

    @Test public void preservesEarlyAndTrueEndWithoutInventingClassification() {
        DashCoreTraceRows rows = new DashCoreTraceRows();
        rows.add(1, "native_completion", '-', 0, 119750, 404000, 404000);
        rows.add(2, "native_completion_disposition", '-', 0, 0, 119750, 0);
        rows.add(3, "resume_path", '-', 0, 0, -1, 119750);
        rows.add(4, "native_completion", '-', 0, 403800, 404000, 404000);
        String report = rows.snapshot();
        assertTrue(report.contains("1,native_completion,-,0,119750,404000,404000\n"));
        assertTrue(report.contains("4,native_completion,-,0,403800,404000,404000\n"));
        assertTrue(report.endsWith("dropped=0"));
        rows.add(5, "https://fixture.invalid/token?cookie=x", 'v', 0, 0, 0, 0);
        assertFalse(rows.snapshot().contains("fixture.invalid"));
        assertTrue(rows.snapshot().endsWith("dropped=1"));
    }

    @Test public void latestTerminalGroupSurvivesRowAndCriticalPressure() {
        DashCoreTraceRows rows = new DashCoreTraceRows();
        rows.add(0, "index_timing", 'v', 1, 1000, 500, 120000);
        rows.add(1, "native_completion", '-', 0, 119750, 404000, 404000);
        rows.add(2, "native_completion_state", '-', 0, 32, -1, -1);
        rows.add(3, "native_completion_generation", '-', 0, 7, 0, 0);
        rows.add(4, "native_completion_disposition", '-', 0, 0, 119750, 0);
        // Small identical rows exercise the count cap before the character cap.
        for (int i=0; i<2000; i++) rows.add(5,"http",'v',0,0,0,0);
        assertTrue(rows.snapshot().length() < DashCoreTraceRows.MAX_CHARS);
        assertTrue(rows.snapshot().split("\n").length <= 1802);
        for (int i=6; i<4006; i++)
            rows.add(i,"resume_path",'-',0,0,-1,119750);
        String pressure=rows.snapshot();
        assertTrue(pressure.contains("0,index_timing,v,1,1000,500,120000\n"));
        assertTrue(pressure.contains("1,native_completion,-,0,119750,404000,404000\n"));
        assertTrue(pressure.contains("2,native_completion_state,-,0,32,-1,-1\n"));
        assertTrue(pressure.contains("3,native_completion_generation,-,0,7,0,0\n"));
        assertTrue(pressure.contains("4,native_completion_disposition,-,0,0,119750,0\n"));
        assertTrue(pressure.contains("4005,resume_path,-,0,0,-1,119750\n"));
        rows.add(4006,"native_completion",'-',0,403900,404000,404000);
        rows.add(4007,"native_completion_state",'-',0,32,-1,-1);
        rows.add(4008,"native_completion_generation",'-',0,8,0,0);
        rows.add(4009,"native_completion_disposition",'-',0,0,403900,0);
        for (int i=4010; i<8010; i++) rows.add(i,"resume_path",'-',0,0,-1,403900);
        String latest=rows.snapshot();
        assertTrue(latest.length() < 48_000);
        assertTrue(latest.contains("4006,native_completion,-,0,403900,404000,404000\n"));
        assertTrue(latest.contains("4007,native_completion_state,-,0,32,-1,-1\n"));
        assertTrue(latest.contains("4008,native_completion_generation,-,0,8,0,0\n"));
        assertTrue(latest.contains("4009,native_completion_disposition,-,0,0,403900,0\n"));
        assertTrue(latest.contains("8009,resume_path,-,0,0,-1,403900\n"));
    }
}
