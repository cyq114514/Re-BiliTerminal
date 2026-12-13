package com.RobinNotBad.BiliClient.ui.theme;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class AmbientPlacementTest {
    @Test public void legacyDefaultKeepsExactPosition() {
        AmbientPlacement top = AmbientPlacement.fromId(0);
        assertEquals(AmbientPlacement.TOP, top);
        assertEquals(0.5f, top.x, 0f);
        assertEquals(-0.04f, top.y, 0f);
        assertEquals(top, AmbientPlacement.fromId(-1));
        assertEquals(top, AmbientPlacement.fromId(999));
    }

    @Test public void choicesHaveStableIdsAndSafeEdgeCenters() {
        for (AmbientPlacement option : AmbientPlacement.values())
            assertEquals(option, AmbientPlacement.fromId(option.id));
        assertTrue(AmbientPlacement.LEFT.x < 0f);
        assertTrue(AmbientPlacement.RIGHT.x > 1f);
        assertTrue(AmbientPlacement.BOTTOM.y > 1f);
        assertEquals(0.5f, AmbientPlacement.CENTER.x, 0f);
        assertEquals(0.5f, AmbientPlacement.CENTER.y, 0f);
    }
}
