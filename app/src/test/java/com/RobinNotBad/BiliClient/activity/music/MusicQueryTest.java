package com.RobinNotBad.BiliClient.activity.music;

import org.junit.Test;
import static org.junit.Assert.*;

public class MusicQueryTest {
    @Test public void acceptsOnlyPositiveAuNumbers() {
        assertEquals(42L, new MusicQuery(" AU42 ").sid);
        assertEquals(42L, new MusicQuery("42").sid);
        for (String term : new String[]{"au", "0", "-1", "+1", "au1x", "9999999999999999999"}) {
            assertEquals(term, 0L, new MusicQuery(term).sid);
        }
    }

    @Test public void matchesExactIdAndPartialTitleOrArtist() {
        MusicQuery query = new MusicQuery("au42");
        assertTrue(query.matches(42, null, null));
        assertFalse(query.matches(420, null, null));
        assertTrue(new MusicQuery("mix").matches(0, "Remix", null));
        assertTrue(new MusicQuery("乐").matches(0, null, "乐团"));
        assertFalse(new MusicQuery("abc").matches(0, null, null));
        assertTrue(new MusicQuery(" ").matches(0, null, null));
    }
}
