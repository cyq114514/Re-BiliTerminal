package com.RobinNotBad.BiliClient.util;

import static org.junit.Assert.*;
import org.junit.Test;
import java.util.Arrays;
import java.util.List;

public class PlayerMoreOrderTest {
    @Test public void canonicalIdsKeepDefaultsAndNewActions() {
        PlayerMoreOrder.Target a = PlayerMoreOrder.Target.AUDIO;
        PlayerMoreOrder.Target m = PlayerMoreOrder.Target.MUSIC;
        assertEquals(a.defaultIds(), PlayerMoreOrder.ids(a, "missing"));
        assertEquals(Arrays.asList("play_mode", "lyric_page", "volume", "gain", "close"),
                PlayerMoreOrder.ids(m, "play_mode,old,play_mode"));
        assertEquals(Arrays.asList("queue", "lyric_page", "favorite", "quality", "speed", "effect",
                "gain", "sleep_timer", "lock_screen", "cache_audio", "stop_exit", "close"),
                PlayerMoreOrder.ids(a, "queue,lyric_page,queue"));
        assertNotEquals(a.key, m.key);
    }

    @Test public void actualItemActionsRetainedEvenForDuplicateIdsAndUnknownItems() {
        Runnable action = () -> { };
        RoundMorePage.Item one = new RoundMorePage.Item("a", 0, "A", action);
        RoundMorePage.Item two = new RoundMorePage.Item("b", 0, "B", action);
        RoundMorePage.Item extra = new RoundMorePage.Item(0, "Extra", action);
        RoundMorePage.Item repeated = new RoundMorePage.Item("a", 0, "A2", action);
        List<RoundMorePage.Item> input = Arrays.asList(one, extra, two, repeated);
        assertSame(input, PlayerMoreOrder.order("", input));
        List<RoundMorePage.Item> ordered = PlayerMoreOrder.order("b,removed,b,a", input);
        assertEquals(Arrays.asList(two, one, extra, repeated), ordered);
        assertSame(action, ordered.get(0).action);
        assertEquals(1, PlayerMoreOrder.indexOfId(ordered, "a", 0));
        assertEquals(3, PlayerMoreOrder.indexOfId(ordered, "unknown", 3));
    }
}
