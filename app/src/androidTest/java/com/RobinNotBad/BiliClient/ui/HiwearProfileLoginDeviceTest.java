package com.RobinNotBad.BiliClient.ui;

import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import com.RobinNotBad.BiliClient.hiwear.HiwearProfileLoginDeviceContract;
import org.junit.Test;
import org.junit.runner.RunWith;

/** One hosted normal-profile semantic click/lifecycle regression on API30 round-watch. */
@RunWith(AndroidJUnit4.class)
public class HiwearProfileLoginDeviceTest {
    @Test(timeout=90000) public void profileModalLoginAndResumeThroughRealViews()throws Exception{
        HiwearProfileLoginDeviceContract.run(InstrumentationRegistry.getInstrumentation());
    }
}
