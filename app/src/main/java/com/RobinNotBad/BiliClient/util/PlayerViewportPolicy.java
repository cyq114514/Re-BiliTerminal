package com.RobinNotBad.BiliClient.util;

/**
 * 播放页「画面区域尺寸」的纯计算（零 Android 依赖，可直接 JVM 单测）。
 *
 * <p><b>为什么需要它</b>：播放页的画面区域不是靠布局 wrap，而是用
 * {@code ijkPlayer.getVideoWidth/Height()} + 屏幕尺寸手算 {@code layout_video} 的宽高，
 * 只在 onPrepared / 屏幕旋转时算一次。有两条路径会算不出正确尺寸：
 *
 * <ol>
 *   <li><b>回前台不重算</b>：切后台再回来时 Surface 与窗口可能已重建，而布局还停在旧计算结果上，
 *       表现是「载入中切后台再回来画面比例奇怪」（RE 项目反馈 #31）；</li>
 *   <li><b>重算时播放器恰好报 0</b>：重建窗口期 {@code getVideoWidth()} 可能返回 0，
 *       直接早退等于把歪掉的旧布局留在屏幕上。所以要缓存「上一次已知有效的源尺寸」兜底。</li>
 * </ol>
 *
 * <p>本类只放纯计算；什么时候调、调完怎么摆仍由 PlayerActivity 决定。
 */
public final class PlayerViewportPolicy {

    private PlayerViewportPolicy() {
    }

    /** 一对像素尺寸 */
    public static final class Size {
        public final int width;
        public final int height;

        public Size(int width, int height) {
            this.width = width;
            this.height = height;
        }

        @Override
        public String toString() {
            return width + "x" + height;
        }
    }

    /**
     * 由窗口尺寸算出「画面坐标系」的屏幕宽高。
     *
     * <p>只有<b>软件旋屏</b>（窗口没真的转，靠 {@code root_layout.rotation} 摆出来）才需要宽高互换；
     * 真旋转之后 DisplayMetrics 已经是横屏值，<b>不能</b>再换一次。
     */
    public static Size screenSize(int displayWidth, int displayHeight, boolean softwareLandscape) {
        return softwareLandscape
                ? new Size(displayHeight, displayWidth)
                : new Size(displayWidth, displayHeight);
    }

    /** 尺寸是否真的变了；没变就不要重排布局，避免回前台时闪一下 */
    public static boolean changed(int currentWidth, int currentHeight, Size next) {
        return next != null && (currentWidth != next.width || currentHeight != next.height);
    }

    /**
     * 这次可以用哪个「源视频尺寸」来算布局。
     *
     * <p>优先用播放器刚报的实时值；无效（0 / 负数 / 1×1，重建窗口期与弱网首帧常见）时
     * 退回上一次已知的有效值。两者都无效返回 {@code null} —— 此时不要动布局，也不要当成 1:1。
     */
    public static Size resolveSource(int liveWidth, int liveHeight, int cachedWidth, int cachedHeight) {
        if (isValid(liveWidth, liveHeight)) return new Size(liveWidth, liveHeight);
        if (isValid(cachedWidth, cachedHeight)) return new Size(cachedWidth, cachedHeight);
        return null;
    }

    /** 1×1 也算无效：个别弱网流在 prepare 阶段会先给出 1×1，照着缩会让 Surface 回到 1px（黑屏有声音） */
    public static boolean isValid(int width, int height) {
        return width > 1 && height > 1;
    }

    /** 以中心缩放时，每侧只允许平移放大后多出的那部分，保证原画面区域始终被覆盖。 */
    public static float clampOffset(float offset, int size, float scale) {
        if (size <= 0 || scale <= 1f) return 0f;
        float limit = size * (scale - 1f) / 2f;
        return Math.max(-limit, Math.min(limit, offset));
    }
}
