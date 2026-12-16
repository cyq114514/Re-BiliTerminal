package com.RobinNotBad.BiliClient.util;

/** Pure selection policy: one stable slot per process, no allocation or file operations here. */
public final class WallpaperRotation {
    public static final int SLOTS = 5;
    public static final int ORIGINAL = 0;
    public static final int ROTATE = SLOTS + 1;
    public static final int FULL_MASK = (1 << SLOTS) - 1;

    private WallpaperRotation() {}

    public static int nextSlot(int mode, int availableMask, int rotationMask, int lastSlot) {
        int available = availableMask & FULL_MASK;
        if (mode >= 1 && mode <= SLOTS)
            return (available & (1 << (mode - 1))) != 0 ? mode : ORIGINAL;
        if (mode != ROTATE) return ORIGINAL;
        available &= rotationMask;
        if (lastSlot < 1 || lastSlot > SLOTS) lastSlot = 0;
        for (int step = 0; step < SLOTS; step++) {
            int slot = (lastSlot + step) % SLOTS;
            if ((available & (1 << slot)) != 0) return slot + 1;
        }
        return ORIGINAL;
    }
}
