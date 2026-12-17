package com.RobinNotBad.BiliClient.classic.diag;

import android.content.Context;
import android.os.Process;
import android.os.SystemClock;

import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;

import org.junit.Test;
import org.junit.runner.RunWith;

import static org.junit.Assert.*;

/**
 * Invoke #seed and #recover as two separate instrumentation commands, with am force-stop
 * on the target between them. Explicitly a process interruption, not a simulated crash report.
 */
@RunWith(AndroidJUnit4.class)
public final class ClassicInterruptedDeviceTest {
    private Context app() {
        Context context=InstrumentationRegistry.getInstrumentation().getTargetContext();
        assertTrue(context.getPackageName().contains(".classiclab"));
        ClassicDiag.install(context);
        return context;
    }

    @Test public void seed() throws Exception {
        Context context=app();
        assertTrue("install must default to on",ClassicDiag.enabled());
        String id=ClassicDiag.begin(context,"fixture");
        ClassicDiag.event(id,"api_request","simulated",true,"requested_qn",116);
        ClassicDiag.event(id,"buffer_start","simulated",true);
        assertTrue(context.getSharedPreferences("classic_interrupt_fixture",0).edit()
                .putString("session",id).putInt("pid",Process.myPid()).commit());
        // No history(), end() or manual flush. Observe the actual scheduled write of the
        // test fixture before CI terminates this process, even on a slow cold AVD.
        java.io.File timeline = new java.io.File(context.getFilesDir(),
                "classic-lab-sessions/" + id + "/timeline.jsonl");
        long deadline = SystemClock.elapsedRealtime() + 20000;
        do {
            if (timeline.isFile()) {
                try (java.io.BufferedReader reader = new java.io.BufferedReader(new java.io.InputStreamReader(
                        new java.io.FileInputStream(timeline), java.nio.charset.StandardCharsets.UTF_8))) {
                    String line;
                    while ((line = reader.readLine()) != null) {
                        if (line.contains(id) && line.contains("buffer_start") && line.contains("simulated")) return;
                    }
                }
            }
            SystemClock.sleep(150);
        } while (SystemClock.elapsedRealtime() < deadline);
        fail("automatic flush did not persist synthetic buffer_start before force-stop");
    }

    @Test public void recover() throws Exception {
        Context context=app();
        String id=context.getSharedPreferences("classic_interrupt_fixture",0).getString("session","");
        assertFalse("run seed in a separate command first",id.isEmpty());
        assertNotEquals("recovery requires process restart",
                context.getSharedPreferences("classic_interrupt_fixture",0).getInt("pid",-1),Process.myPid());
        for (ClassicDiag.History h : ClassicDiag.history()) {
            if (id.equals(h.id)) {
                assertEquals("interrupted",h.state);
                assertTrue(h.bytes>0);
                return;
            }
        }
        fail("the process-interrupted journal was not recovered");
    }
}
