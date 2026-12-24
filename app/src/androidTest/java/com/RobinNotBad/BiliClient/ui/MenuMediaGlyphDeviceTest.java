package com.RobinNotBad.BiliClient.ui;

import android.app.Instrumentation;
import androidx.test.platform.app.InstrumentationRegistry;
import org.junit.Test;

/** Run in a separate debug instrumentation process: this fixture applies a real 1.8x scale. */
public final class MenuMediaGlyphDeviceTest {
    @Test(timeout = 90000)
    public void menuMediaGlyphsAreDistinctAndNavigate() {
        Instrumentation inst = InstrumentationRegistry.getInstrumentation();
        MenuMediaGlyphContract.run(inst, inst.getTargetContext().getResources().getConfiguration().isScreenRound());
    }
}
