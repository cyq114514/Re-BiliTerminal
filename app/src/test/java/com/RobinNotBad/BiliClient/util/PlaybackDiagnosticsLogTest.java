package com.RobinNotBad.BiliClient.util;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Locale;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import static org.junit.Assert.*;

public class PlaybackDiagnosticsLogTest {
    @Rule public TemporaryFolder temporary = new TemporaryFolder();

    private static String id(int n) {
        return String.format(Locale.ROOT, "%036x", n);
    }

    @Test public void twoModesShareOneFileAndCheckpointsReplaceTheirOwnSection() throws Exception {
        File d = temporary.newFolder();
        PlaybackDiagnosticsLog.write(d, id(1), "mode=MP4 checkpoint");
        PlaybackDiagnosticsLog.write(d, id(2), "mode=DASH 首帧");
        PlaybackDiagnosticsLog.write(d, id(1), "mode=MP4 final");
        assertArrayEquals(new String[]{PlaybackDiagnosticsLog.FILE_NAME}, d.list());
        String report = new String(Files.readAllBytes(new File(d, PlaybackDiagnosticsLog.FILE_NAME).toPath()),
                StandardCharsets.UTF_8);
        assertTrue(report.contains("mode=DASH 首帧"));
        assertTrue(report.contains("mode=MP4 final"));
        assertFalse(report.contains("checkpoint"));
        assertEquals(2, report.split("=== session ", -1).length - 1);
    }

    @Test public void olderSectionsAreDroppedWithinUtf8ByteBudget() throws Exception {
        File d = temporary.newFolder();
        String payload = new String(new char[44_000]).replace('\0', '帧');
        for (int i = 0; i < 10; i++) PlaybackDiagnosticsLog.write(d, id(i), "sample=" + i + "\n" + payload);
        File reportFile = new File(d, PlaybackDiagnosticsLog.FILE_NAME);
        assertTrue(reportFile.length() <= 256 * 1024);
        String report = new String(Files.readAllBytes(reportFile.toPath()), StandardCharsets.UTF_8);
        assertTrue(report.contains("sample=9"));
        assertFalse(report.contains("sample=0"));
        assertEquals(1, d.list().length);
    }

    @Test public void discardsOlderRunsAndDoesNotCarryForwardAnUnrelatedFile() throws Exception {
        File d = temporary.newFolder();
        File report = new File(d, PlaybackDiagnosticsLog.FILE_NAME);
        Files.write(report.toPath(), "unrelated text".getBytes(StandardCharsets.UTF_8));
        for (int i = 0; i < 12; i++) PlaybackDiagnosticsLog.write(d, id(i), "attempt=" + i);
        String text = new String(Files.readAllBytes(report.toPath()), StandardCharsets.UTF_8);
        assertEquals(8, text.split("=== session ", -1).length - 1);
        assertTrue(text.contains("attempt=11"));
        assertFalse(text.contains("attempt=3"));
        assertFalse(text.contains("unrelated text"));
    }
}
