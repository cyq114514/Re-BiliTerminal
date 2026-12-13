package com.RobinNotBad.BiliClient.util;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class SupportSnapshotTest {
    @Test public void describesOnlyTheFiveAllowedFields() {
        assertEquals("Re：哔哩终端诊断摘要\n应用版本：1.5.2（20261214）"
                + "\nAndroid API：19\n屏幕：圆形，小于 240 dp\n设备首选架构：ARM 32 位",
                SupportSnapshot.format("1.5.2", 20261214, 19, 173, true, "armeabi-v7a"));
    }

    @Test public void privateOrUnexpectedRawStringsAreNotInterpolated() {
        String sensitive = "UID=999; https://example.com/?Cookie=secret";
        String text = SupportSnapshot.format(sensitive, 0, 0, 0, false, sensitive);
        assertEquals("Re：哔哩终端诊断摘要\n应用版本：未知（未知）"
                + "\nAndroid API：未知\n屏幕：非圆形，宽度未知\n设备首选架构：未知", text);
        assertFalse(text.contains("secret"));
    }

    @Test public void widthUsesBandsNotExactMeasurements() {
        assertEquals(snapshot(240), snapshot(359));
        assertEquals(snapshot(360), snapshot(599));
        assertTrue(snapshot(600).contains("600 dp 及以上"));
        assertTrue(snapshot(239).contains("小于 240 dp"));
    }

    @Test public void expectedPrereleaseAndCpuFamiliesAreReadable() {
        String text = SupportSnapshot.format("1.5.3-beta.1", 20261215, 36, 400, false, "x86_64");
        assertTrue(text.contains("1.5.3-beta.1"));
        assertTrue(text.contains("x86 64 位"));
    }

    private static String snapshot(int width) {
        return SupportSnapshot.format("1.5.2", 1, 19, width, false, null);
    }
}
