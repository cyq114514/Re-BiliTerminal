package com.RobinNotBad.BiliClient.activity.message;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class PrivateMsgDraftSnapshotTest {
    @Test public void slowSuccessOnlyClearsAnUnchangedEditor() {
        PrivateMsgDraftSnapshot sent = new PrivateMsgDraftSnapshot(1, 2, 7, "  original\n", "previous draft");
        assertEquals("  original\n", sent.text);
        assertTrue(sent.matchesUnchangedDraft(1, 2, 7, "  original\n"));
        assertFalse(sent.matchesUnchangedDraft(1, 2, 8, "next draft"));
        assertFalse(sent.matchesUnchangedDraft(1, 2, 9, "  original\n"));
        assertFalse(sent.matchesUnchangedDraft(1, 2, 7, "different"));
        assertTrue(sent.matchesStoredDraft("previous draft"));
        assertFalse(sent.matchesStoredDraft("newer saved draft"));
    }

    @Test public void namespacesAreScopedToBothAccountAndPeer() {
        PrivateMsgDraftSnapshot sent = new PrivateMsgDraftSnapshot(1, 2, 7, "hello", null);
        assertFalse(sent.matchesUnchangedDraft(3, 2, 7, "hello"));
        assertFalse(sent.matchesUnchangedDraft(1, 3, 7, "hello"));
        assertNotEquals(PrivateMsgDraftSnapshot.key(1, 2), PrivateMsgDraftSnapshot.key(3, 2));
        assertNotEquals(PrivateMsgDraftSnapshot.key(1, 2), PrivateMsgDraftSnapshot.key(1, 3));
        assertNotEquals("private_msg_draft_2", PrivateMsgDraftSnapshot.key(1, 2));
        assertNull(PrivateMsgDraftSnapshot.key(0, 2));
        assertNull(PrivateMsgDraftSnapshot.key(1, 0));
    }
}
