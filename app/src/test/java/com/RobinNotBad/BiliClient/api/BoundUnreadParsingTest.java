package com.RobinNotBad.BiliClient.api;

import static org.junit.Assert.*;

import android.app.Application;
import org.json.JSONObject;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.io.IOException;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33, manifest = Config.NONE, application = Application.class)
public class BoundUnreadParsingTest {
    @Test public void explicitCoreZeroAndOptionalAbsentAreValid() throws Exception {
        assertEquals(0, feed("{\"code\":0,\"data\":{\"at\":0,\"like\":0,\"reply\":0}}"));
        assertEquals(0, direct("{\"code\":0,\"data\":{\"follow_unread\":0,\"unfollow_unread\":0}}"));
        assertEquals(3, feed("{\"code\":0,\"data\":{\"at\":1,\"like\":1,\"reply\":1,\"sys_msg\":8}}"));
        assertEquals(5, direct("{\"code\":0,\"data\":{\"follow_unread\":1,\"unfollow_unread\":2,\"custom_unread\":2}}"));
    }

    @Test public void malformedEnvelopeOrIncompleteFieldNeverBecomesZero() throws Exception {
        for (String json : new String[]{
                "{}",
                "{\"data\":{\"at\":0,\"like\":0,\"reply\":0}}",
                "{\"code\":0}",
                "{\"code\":0,\"data\":null}",
                "{\"code\":0,\"data\":{}}",
                "{\"code\":-101,\"data\":{\"at\":0,\"like\":0,\"reply\":0}}",
                "{\"code\":\"0\",\"data\":{\"at\":0,\"like\":0,\"reply\":0}}",
                "{\"code\":0,\"data\":{\"at\":0,\"reply\":0}}",
                "{\"code\":0,\"data\":{\"at\":null,\"like\":0,\"reply\":0}}",
                "{\"code\":0,\"data\":{\"at\":0,\"like\":-1,\"reply\":0}}",
                "{\"code\":0,\"data\":{\"at\":0,\"like\":0,\"reply\":1.5}}",
                "{\"code\":0,\"data\":{\"at\":0,\"like\":0,\"reply\":\"3\"}}",
                "{\"code\":0,\"data\":{\"at\":2147483648,\"like\":0,\"reply\":0}}",
                "{\"code\":0,\"data\":{\"at\":2147483647,\"like\":1,\"reply\":0}}"}) {
            try { feed(json); fail("invalid interaction observation accepted"); }
            catch (IOException expected) { }
        }
        for (String json : new String[]{
                "{\"data\":{\"follow_unread\":0,\"unfollow_unread\":0}}",
                "{\"code\":0,\"data\":{}}",
                "{\"code\":0,\"data\":{\"follow_unread\":0}}",
                "{\"code\":0,\"data\":{\"follow_unread\":0,\"unfollow_unread\":0,\"custom_unread\":null}}",
                "{\"code\":0,\"data\":{\"follow_unread\":2147483647,\"unfollow_unread\":1}}"}) {
            try { direct(json); fail("invalid private observation accepted"); }
            catch (IOException expected) { }
        }
    }

    private static int feed(String json) throws Exception {
        return MessageApi.feedUnreadCount(MessageApi.parseBoundUnreadData(new JSONObject(json), false));
    }

    private static int direct(String json) throws Exception {
        return MessageApi.directUnreadCount(MessageApi.parseBoundUnreadData(new JSONObject(json), true));
    }
}
