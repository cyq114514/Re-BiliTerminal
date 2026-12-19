package com.RobinNotBad.BiliClient.api;

import okhttp3.FormBody;
import org.junit.Test;
import static org.junit.Assert.*;

public class ReplyReactionFormTest {
    @Test public void sendsTheSpecificCommentAndExplicitAction() {
        for (int action : new int[]{0, 1}) {
            FormBody body = ReplyApi.reactionForm(11, 23, 1, action, "csrf-fixture");
            assertEquals(5, body.size());
            assertPair(body, "oid", "11");
            assertPair(body, "rpid", "23");
            assertPair(body, "type", "1");
            assertPair(body, "action", String.valueOf(action));
            assertPair(body, "csrf", "csrf-fixture");
        }
    }

    @Test(expected = IllegalArgumentException.class)
    public void doesNotBuildMalformedWrite() {
        ReplyApi.reactionForm(11, 0, 1, 1, "csrf-fixture");
    }

    private static void assertPair(FormBody body, String name, String expected) {
        for (int i = 0; i < body.size(); i++) {
            if (name.equals(body.name(i))) {
                assertEquals(expected, body.value(i));
                return;
            }
        }
        fail("Missing field: " + name);
    }
}
