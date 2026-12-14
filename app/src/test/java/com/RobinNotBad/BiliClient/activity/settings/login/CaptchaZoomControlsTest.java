package com.RobinNotBad.BiliClient.activity.settings.login;

import org.junit.Test;

import static org.junit.Assert.assertEquals;

public class CaptchaZoomControlsTest {
    @Test
    public void supportsFiveReductionsAndReturnsToFit() {
        int steps = 0;
        for (int i = 1; i <= 5; i++) {
            steps = CaptchaWebViewActivity.clampZoomSteps(steps - 1);
            assertEquals(-i, steps);
        }
        assertEquals(-5, CaptchaWebViewActivity.clampZoomSteps(steps - 1));
        assertEquals(0, CaptchaWebViewActivity.clampZoomSteps(0));
    }

    @Test
    public void limitsLargeRestoredAndRequestedValues() {
        assertEquals(-5, CaptchaWebViewActivity.clampZoomSteps(Integer.MIN_VALUE));
        assertEquals(7, CaptchaWebViewActivity.clampZoomSteps(Integer.MAX_VALUE));
        assertEquals(7, CaptchaWebViewActivity.clampZoomSteps(8));
        assertEquals(3, CaptchaWebViewActivity.clampZoomSteps(3));
    }
}
