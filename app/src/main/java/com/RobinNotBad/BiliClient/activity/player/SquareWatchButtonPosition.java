package com.RobinNotBad.BiliClient.activity.player;

/** 方屏手表按键边界的纯几何计算。 */
final class SquareWatchButtonPosition {
    private SquareWatchButtonPosition() {}

    static boolean isSmallSquare(int width, int height, float density) {
        if (width <= 0 || height <= 0 || !(density > 0f) || Float.isInfinite(density)) return false;
        int shortSide = Math.min(width, height);
        int longSide = Math.max(width, height);
        return longSide <= 280f * density && (long) longSide * 100L <= (long) shortSide * 110L;
    }

    static boolean isCompactWatchRectangle(int width, int height, float density) {
        if (width <= 0 || height <= 0 || !(density > 0f) || Float.isInfinite(density)) return false;
        int shortSide = Math.min(width, height);
        int longSide = Math.max(width, height);
        // Includes slightly tall watch displays without treating narrow phone windows as watches.
        return longSide <= 300f * density && (long) longSide * 4L <= (long) shortSide * 5L;
    }

    static int fitRows(int height, int preferred, int visibleRows, int margins) {
        if (height <= 0 || visibleRows <= 0) return preferred;
        return Math.max(1, Math.min(preferred, (height - margins) / visibleRows));
    }

    static float offset(float top, float bottom, float safeTop, float safeBottom, float maxShift) {
        if (bottom <= top || safeBottom <= safeTop || maxShift <= 0f) return 0f;
        float minOffset = safeTop - top;
        float maxOffset = safeBottom - bottom;
        // 如果 4dp 内无法完整落进安全区，不通过挪位置伪装修复，也不缩小按键。
        minOffset = Math.max(minOffset, -maxShift);
        maxOffset = Math.min(maxOffset, maxShift);
        if (minOffset > maxOffset) return 0f;
        return Math.max(minOffset, Math.min(0f, maxOffset));
    }
}
