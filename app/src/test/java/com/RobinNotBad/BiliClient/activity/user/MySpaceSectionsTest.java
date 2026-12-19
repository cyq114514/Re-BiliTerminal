package com.RobinNotBad.BiliClient.activity.user;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.util.Arrays;

import org.junit.Test;

public class MySpaceSectionsTest {
    @Test public void defaultAndMalformedPreferencesDoNotChangeEntryOrder() {
        for (String value : Arrays.asList("", "follow", "|||")) {
            MySpaceSections model = MySpaceSections.decode(value);
            assertEquals(MySpaceSections.KNOWN, model.primary);
            assertTrue(model.more.isEmpty());
            assertEquals("", model.encode());
        }
    }

    @Test public void newKeysAppearAndDuplicatesDoNotDuplicateControls() {
        MySpaceSections model = MySpaceSections.decode("history;future;history|history;follow;follow");
        assertEquals("history", model.primary.get(0));
        assertEquals("follow", model.more.get(0));
        assertEquals(1, model.more.size());
        assertFalse(model.primary.contains("follow"));
        assertEquals(MySpaceSections.KNOWN.size() - 1, model.primary.size());
    }

    @Test public void movingAndOrderingEitherSectionPersistsAcrossReads() {
        MySpaceSections model = MySpaceSections.decode("");
        model.move("follow", true);
        model.move("history", true);
        assertTrue(model.shift("history", -1));
        assertFalse(model.shift("history", -1));
        model.move("follow", false);
        MySpaceSections read = MySpaceSections.decode(model.encode());
        assertEquals(Arrays.asList("history"), read.more);
        assertEquals("follow", read.primary.get(read.primary.size() - 1));
        assertEquals(model.primary, read.primary);
    }

    @Test public void blacklistIsDiscoverableAfterUpgradeAndCanMoveToMore() {
        MySpaceSections upgraded = MySpaceSections.decode("history;follow|login_record");
        assertTrue(upgraded.primary.contains("blacklist"));
        assertEquals("blacklist", upgraded.primary.get(upgraded.primary.size() - 1));
        upgraded.move("blacklist", true);
        MySpaceSections restored = MySpaceSections.decode(upgraded.encode());
        assertFalse(restored.primary.contains("blacklist"));
        assertEquals(Arrays.asList("login_record", "blacklist"), restored.more);
    }
}
