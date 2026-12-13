package com.RobinNotBad.BiliClient.ui.theme;

/** Stable preference IDs and center coordinates normalized to the window size. */
public enum AmbientPlacement {
    TOP(0, 0.5f, -0.04f),
    BOTTOM(1, 0.5f, 1.04f),
    LEFT(2, -0.04f, 0.5f),
    RIGHT(3, 1.04f, 0.5f),
    CENTER(4, 0.5f, 0.5f),
    OFF(5, 0.5f, 0.5f);

    public final int id;
    public final float x;
    public final float y;

    AmbientPlacement(int id, float x, float y) {
        this.id = id;
        this.x = x;
        this.y = y;
    }

    private static final AmbientPlacement[] OPTIONS = values();

    public static AmbientPlacement fromId(int id) {
        return id >= 0 && id < OPTIONS.length ? OPTIONS[id] : TOP;
    }
}
