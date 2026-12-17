package com.RobinNotBad.BiliClient.service;

import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;

import org.junit.Assume;
import org.junit.Test;
import org.junit.runner.RunWith;

@RunWith(AndroidJUnit4.class)
public final class DownloadCacheAcceptanceDeviceTest {
    @Test(timeout=360_000)
    public void realServicePersistsValidatedRangesAndRendersLongOfflineFile() throws Exception {
        String suite=InstrumentationRegistry.getArguments().getString("cacheAcceptance");
        Assume.assumeTrue("Opt-in offline fixture", "candidate".equals(suite)||"baseline".equals(suite));
        new DownloadCacheAcceptance(InstrumentationRegistry.getInstrumentation()).run(suite);
    }
}
