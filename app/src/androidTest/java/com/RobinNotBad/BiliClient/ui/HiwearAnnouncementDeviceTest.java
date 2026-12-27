package com.RobinNotBad.BiliClient.ui;

import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import org.junit.Test;
import org.junit.runner.RunWith;

@RunWith(AndroidJUnit4.class)
public class HiwearAnnouncementDeviceTest {
    @Test(timeout = 90000)
    public void automaticMenuAndRecommendation() throws Exception {
        HiwearAutomaticContract.run(InstrumentationRegistry.getInstrumentation());
    }

    @Test(timeout = 420000)
    public void manualReadOnlySquareAtNormalScale() throws Exception {
        HiwearManualAnnouncementContract.run(InstrumentationRegistry.getInstrumentation(), 1f, "square");
    }

    @Test(timeout = 420000)
    public void manualReadOnlyRoundAtHighScale() throws Exception {
        HiwearManualAnnouncementContract.run(InstrumentationRegistry.getInstrumentation(), 1.8f, "round");
    }
}
