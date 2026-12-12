package com.RobinNotBad.BiliClient.util;

/**
 * 图片解码尺寸策略：按进程可用堆给解码上限，不跟随屏幕 DPI。
 *
 * <p>为什么不用 {@code Target.SIZE_ORIGINAL} 或屏幕宽度：手表进程堆常见 96~192MB，
 * 一张 1080P 原图（约 8MB ARGB_8888）再看图页同屏 3 张就吃掉四分之一堆；
 * 而手表屏幕只有 300~450px，解码到 1024 宽已经远超人眼可分辨的上限。
 *
 * <p>阈值按堆大小分两档：≤128MB 的机器用 640（老手表/低端机），其余保持 1024
 * （与看图页此前的固定值一致，大屏设备观感不变）。
 */
public final class ImageDisplayPolicy {

    /** 低内存设备的堆阈值：与 ImageDisplayPolicy 的判定同源，取 Android 常见的 128MB 档 */
    private static final long LOW_HEAP_BYTES = 128L * 1024 * 1024;

    private ImageDisplayPolicy() {
    }

    /** 进程最大堆（字节）；取不到时按低内存处理 */
    public static long heapBytes() {
        try {
            return Runtime.getRuntime().maxMemory();
        } catch (Throwable t) {
            return LOW_HEAP_BYTES;
        }
    }

    /**
     * 看图页的单张解码宽度上限。
     *
     * <p>高度仍保持原图（长图放大依旧清晰），只限宽——B 站高清档 CDN 图本身 ≤1024w，
     * 这里兜住外站/afdian 的超大原图。
     */
    public static int viewerDecodeWidth() {
        return viewerDecodeWidth(heapBytes());
    }

    static int viewerDecodeWidth(long heapBytes) {
        return heapBytes <= LOW_HEAP_BYTES ? 640 : 1024;
    }

    /** 尺寸合法性：挡住脏数据里的超大宽高（宽高乘积换算成 ARGB_8888 会直接 OOM） */
    public static boolean validDimensions(int width, int height) {
        if (width <= 0 || height <= 0) return false;
        if (width > 200000 || height > 200000) return false;
        return (long) width * (long) height <= 500_000_000L;
    }
}
