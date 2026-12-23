package com.RobinNotBad.BiliClient.util;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;

/**
 * MediaMuxer 对 MP4 B 帧的支持边界：Android 7.1（API 25）之前写带 B 帧的 H.264 会在
 * native 层直接崩溃（Java try-catch 接不住），所以 {@link MediaMerger#mergeAv} 必须在
 * 动手前按 SDK 档位拦下。这里只测判定函数本身的边界；合并全流程需要真实媒体栈，不在 JVM 覆盖范围。
 */
@RunWith(RobolectricTestRunner.class)
public class MediaMergerBFrameTest {

    @Test
    public void muxerAcceptsOnlyTheSyncBitFromExtractor() {
        for (int flags = 0; flags < 8; flags++) {
            int expected = (flags & android.media.MediaExtractor.SAMPLE_FLAG_SYNC) == 0
                    ? 0 : android.media.MediaCodec.BUFFER_FLAG_SYNC_FRAME;
            assertEquals(expected, MediaMerger.muxerFlags(flags));
        }
    }

    @Test
    public void boundaryIsExactlyApi25() {
        assertEquals(25, MediaMerger.MIN_SDK_B_FRAME_MUXING);
    }

    @Test
    public void belowApi25IsUnsupported() {
        assertFalse(MediaMerger.supportsBFrameMuxing(19));
        assertFalse(MediaMerger.supportsBFrameMuxing(21));
        assertFalse(MediaMerger.supportsBFrameMuxing(23));
        assertFalse(MediaMerger.supportsBFrameMuxing(24));
    }

    @Test
    public void api25AndAboveIsSupported() {
        assertTrue(MediaMerger.supportsBFrameMuxing(25));
        assertTrue(MediaMerger.supportsBFrameMuxing(26));
        assertTrue(MediaMerger.supportsBFrameMuxing(29));
        assertTrue(MediaMerger.supportsBFrameMuxing(33));
    }
}
