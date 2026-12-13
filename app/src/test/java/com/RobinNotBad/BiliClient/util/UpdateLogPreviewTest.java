package com.RobinNotBad.BiliClient.util;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class UpdateLogPreviewTest {
    @Test public void longListsPreviewFirstThreeButExpansionAndCopyKeepEverything() {
        UpdateLogPreview preview = new UpdateLogPreview(new String[]{"甲", "乙", "丙", "丁", "戊"});
        assertEquals(5, preview.count());
        assertTrue(preview.canExpand());
        assertEquals("\n1. 甲\n2. 乙\n3. 丙", preview.displayedText(false));
        assertEquals("\n1. 甲\n2. 乙\n3. 丙\n4. 丁\n5. 戊", preview.fullText());
        assertEquals(preview.fullText(), preview.displayedText(true));
    }

    @Test public void shortListsAndEmptyListsDoNotOfferExpansion() {
        UpdateLogPreview shortLog = new UpdateLogPreview(new String[]{"甲", "乙", "丙"});
        assertFalse(shortLog.canExpand());
        assertEquals(shortLog.fullText(), shortLog.displayedText(false));
        UpdateLogPreview emptyLog = new UpdateLogPreview(new String[0]);
        assertFalse(emptyLog.canExpand());
        assertEquals("", emptyLog.displayedText(false));
    }

    @Test public void truncationUsesEntriesNotVisualLines() {
        UpdateLogPreview preview = new UpdateLogPreview(new String[]{"甲\n附注", "乙", "丙", "丁"});
        assertEquals("\n1. 甲\n附注\n2. 乙\n3. 丙", preview.displayedText(false));
    }
}
