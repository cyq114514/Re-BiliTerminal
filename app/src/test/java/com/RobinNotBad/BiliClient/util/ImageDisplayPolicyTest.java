package com.RobinNotBad.BiliClient.util;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;

/**
 * 图片解码尺寸策略测试。
 *
 * <p>钉住两档阈值：低内存（≤128MB 堆）机器解 640 宽，其余 1024。
 * 这个值直接决定看图页同屏 3 张位图占多少堆，改之前先看这里为什么分档。
 */
@RunWith(RobolectricTestRunner.class)
public class ImageDisplayPolicyTest {

    @Test
    public void lowHeapUsesSmallerDecodeWidth() {
        assertEquals(640, ImageDisplayPolicy.viewerDecodeWidth(96L * 1024 * 1024));
        assertEquals(640, ImageDisplayPolicy.viewerDecodeWidth(128L * 1024 * 1024));
    }

    @Test
    public void normalHeapKeepsPreviousWidth() {
        assertEquals(1024, ImageDisplayPolicy.viewerDecodeWidth(192L * 1024 * 1024));
        assertEquals(1024, ImageDisplayPolicy.viewerDecodeWidth(512L * 1024 * 1024));
    }

    @Test
    public void invalidDimensionsAreRejected() {
        assertFalse(ImageDisplayPolicy.validDimensions(0, 100));
        assertFalse(ImageDisplayPolicy.validDimensions(-1, 100));
        assertFalse(ImageDisplayPolicy.validDimensions(300000, 10));
        assertTrue(ImageDisplayPolicy.validDimensions(1080, 1920));
    }
}
