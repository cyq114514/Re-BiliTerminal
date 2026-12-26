package com.RobinNotBad.BiliClient.ui;
import com.RobinNotBad.BiliClient.hiwear.HiwearAccountUiContract;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import org.junit.Test;
import org.junit.runner.RunWith;
@RunWith(AndroidJUnit4.class)
public class HiwearAccountDeviceTest {
    @Test(timeout=240000) public void explicitAccountAttachmentSquareNormal()throws Exception {
        HiwearAccountUiContract.run(InstrumentationRegistry.getInstrumentation(),1f,"square");
    }
    @Test(timeout=240000) public void explicitAccountAttachmentRoundHigh()throws Exception {
        HiwearAccountUiContract.run(InstrumentationRegistry.getInstrumentation(),1.8f,"round");
    }
}
