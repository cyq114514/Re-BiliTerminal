package com.RobinNotBad.BiliClient.util;

import static org.junit.Assert.*;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.Test;

public class SettingsHomeOrderTest {
    private Map<String, List<String>> defaults() {
        Map<String, List<String>> d = new LinkedHashMap<>();
        d.put("play", Arrays.asList("choose", "terminal", "audio"));
        d.put("account", Arrays.asList("login", "switcher"));
        d.put("newGroup", Arrays.asList("newItem"));
        return d;
    }

    @Test public void missingAndMalformedVersionsLeaveXmlOrderAlone() {
        for (String raw : Arrays.asList(null, "", "v2;account:choose", "v1;play:/invalid",
                "v1;play:choose,,audio", "v1;:login", "v1;play:a:b", "v1;play:;")) {
            assertFalse(SettingsHomeOrder.validBackup(raw));
            assertEquals("v1;play:choose,terminal,audio;account:login,switcher;newGroup:newItem",
                    new SettingsHomeOrder(defaults(), raw).encode());
        }
        assertFalse(SettingsHomeOrder.validBackup(true));
        assertFalse(SettingsHomeOrder.validBackup("v1;play:" + "a,".repeat(2050) + "z"));
    }

    @Test public void removedUnknownDuplicateAndNewEntriesCannotHideOrDuplicateRoutes() {
        String old = "v1;gone:audio;account:choose,removed,choose;play:terminal,choose;account:audio";
        SettingsHomeOrder order = new SettingsHomeOrder(defaults(), old);
        assertEquals("v1;account:choose,login,switcher;play:terminal,audio;newGroup:newItem", order.encode());
        assertEquals(order.encode(), new SettingsHomeOrder(defaults(), order.encode()).encode());
    }

    @Test public void movingAcrossCategoriesAndReorderingDoesNotLoseHiddenEntries() {
        SettingsHomeOrder draft = new SettingsHomeOrder(defaults(), "");
        draft.move("play", "terminal", "account");
        draft.swapItems("account", "login", "terminal");
        draft.shiftGroup("account", -1);
        draft.move("account", "login", "absent");
        assertEquals("v1;account:terminal,switcher,login;play:choose,audio;newGroup:newItem", draft.encode());
        assertEquals(Arrays.asList("choose", "terminal", "audio"), defaults().get("play"));
        assertEquals(draft.encode(), new SettingsHomeOrder(defaults(), draft.encode()).encode());
    }

    @Test public void emptyCategoriesRemainAvailableAsTargets() {
        SettingsHomeOrder draft = new SettingsHomeOrder(defaults(), "");
        draft.move("newGroup", "newItem", "play");
        String saved = draft.encode();
        assertTrue(SettingsHomeOrder.validBackup(saved));
        SettingsHomeOrder restored = new SettingsHomeOrder(defaults(), saved);
        restored.move("play", "audio", "newGroup");
        assertEquals(Arrays.asList("audio"), restored.items("newGroup"));
    }
}
