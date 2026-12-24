package com.RobinNotBad.BiliClient.ui;

import android.app.Instrumentation;
import android.graphics.Bitmap;
import android.graphics.Rect;
import android.graphics.RectF;
import android.os.SystemClock;
import android.view.View;
import android.widget.ImageView;

/** Compositor evidence: sample ONLY the actual on-screen drawable box, not button rims or labels. */
final class MenuGlyphFrame {
    private final RectF box;
    private final Rect clip = new Rect();
    private final int[][] masks;
    private final int expected;
    private final boolean full;
    private String diagnostic = "";

    MenuGlyphFrame(ImageView iv, int[][] masks, int expected, boolean full) {
        this.masks = masks;
        this.expected = expected;
        this.full = full;
        box = new RectF(iv.getDrawable().getBounds());
        iv.getImageMatrix().mapRect(box);
        box.offset(iv.getPaddingLeft(), iv.getPaddingTop());
        int[] origin = new int[2];
        iv.getLocationOnScreen(origin);
        float sx = 1, sy = 1;
        for (View v = iv; v != null; v = v.getParent() instanceof View ? (View) v.getParent() : null) {
            sx *= v.getScaleX();
            sy *= v.getScaleY();
        }
        box.set(origin[0] + box.left * sx, origin[1] + box.top * sy,
                origin[0] + box.right * sx, origin[1] + box.bottom * sy);
        if (!iv.getGlobalVisibleRect(clip)) throw new AssertionError("no visible drawable");
        int[] decor = new int[2]; iv.getRootView().getLocationOnScreen(decor);
        clip.offset(decor[0], decor[1]);
    }

    Bitmap await(Instrumentation inst, String name) {
        long end = SystemClock.uptimeMillis() + 6000;
        int successive = 0;
        do {
            Bitmap screen = inst.getUiAutomation().takeScreenshot();
            if (screen != null) {
                try {
                    successive = matches(screen) ? successive + 1 : 0;
                    if (successive >= 2) return screen;
                } finally { if (successive < 2) screen.recycle(); }
            } else successive = 0;
            SystemClock.sleep(70);
        } while (SystemClock.uptimeMillis() < end);
        throw new AssertionError(name + " has no verified composited glyph: box=" + box
                + " clip=" + clip + " " + diagnostic);
    }

    private boolean matches(Bitmap screen) {
        int span = 20, visible = 0, ink = 0, allInk = 0;
        double[] sums = new double[3]; int[] ns = new int[3];
        double sum = 0, sum2 = 0;
        for (int y = 0; y < span; y++) for (int x = 0; x < span; x++) {
            int i = y * span + x, px = (int) (box.left + (x + .5) * box.width()/span);
            int py = (int) (box.top + (y + .5) * box.height()/span);
            allInk += masks[expected][i];
            if (!clip.contains(px,py) || px < 0 || py < 0 || px >= screen.getWidth() || py >= screen.getHeight()) continue;
            int argb = screen.getPixel(px,py);
            int light = (((argb >> 16) & 255) + 2 * ((argb >> 8) & 255) + (argb & 255))/4;
            visible++; ink += masks[expected][i]; sum += light; sum2 += light * light;
            for (int k = 0; k < 3; k++) if (masks[k][i] != 0) { sums[k] += light; ns[k]++; }
        }
        double[] score = {-1,-1,-1};
        if (visible > 0) for (int k = 0; k < 3; k++) {
            double varA = ns[k] * (1.0 - (double) ns[k]/visible);
            double varB = sum2 - sum * sum/visible;
            if (varA > 0 && varB > 0) score[k] = (sums[k] - ns[k]*sum/visible)/Math.sqrt(varA*varB);
        }
        double contrast = ink > 0 && visible > ink ? sums[expected]/ink
                - (sum-sums[expected])/(visible-ink) : 0;
        diagnostic = "contrast=" + contrast + " ink=" + ink + "/" + allInk + " samples=" + visible + " scores=" + java.util.Arrays.toString(score);
        // Default two columns must expose every sample of the glyph; the pre-existing three-column
        // stress layout can clip frame edges but must still visibly distinguish the centered target.
        return contrast >= 35 && box.width() >= 6 && box.height() >= 6 && ink >= 16 && (!full || ink == allInk)
                && score[expected] >= .55 && score[expected] >= score[(expected+1)%3] + .08
                && score[expected] >= score[(expected+2)%3] + .08;
    }
}
