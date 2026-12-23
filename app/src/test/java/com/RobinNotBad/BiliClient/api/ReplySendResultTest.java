package com.RobinNotBad.BiliClient.api;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;

import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
public class ReplySendResultTest {
    @Test public void preservesFormFieldsForTextPicturesAndNestedReplies() {
        String root = "oid=42&type=1&message=a%26%2B%25";
        String suffix = "&jsonp=jsonp&csrf=fixture";
        assertEquals(root + suffix, ReplyApi.sendForm(42, 0, 0, "a&+%", 1, null, "fixture"));
        assertEquals(root + "&pictures=%5B%7B%7D%5D" + suffix,
                ReplyApi.sendForm(42, 0, 0, "a&+%", 1, new JSONArray().put(new JSONObject()), "fixture"));
        assertEquals("oid=42&type=11&root=7&parent=9&message=ok" + suffix,
                ReplyApi.sendForm(42, 7, 9, "ok", 11, new JSONArray(), "fixture"));
    }

    @Test public void failureUsesSameReasonForRootAndNestedComments() throws Exception {
        JSONObject response = new JSONObject().put("code", 12045).put("message", "失败");
        for (boolean nested : new boolean[]{false, true}) {
            ReplyApi.SendResult result = new ReplyApi.SendResult(response, nested);
            assertEquals(12045, result.code);
            assertNull(result.reply);
            assertTrue(result.errorText.contains("需要购买"));
        }
    }

    @Test public void parsesBothMessageKeysWithoutStringifyingJson() throws Exception {
        JSONObject response = new JSONObject().put("code", 12345)
                .put("message", JSONObject.NULL).put("msg", "评论暂不可用");
        assertEquals("评论发送失败（12345）\n评论暂不可用",
                new ReplyApi.SendResult(response, true).errorText);
        response.put("message", "暂时无法回复");
        assertEquals("评论发送失败（12345）\n暂时无法回复",
                new ReplyApi.SendResult(response, false).errorText);
    }

    @Test public void successRemainsSuccessWithOrWithoutLocalCard() throws Exception {
        JSONObject response = new JSONObject().put("code", 0);
        ReplyApi.SendResult noCard = new ReplyApi.SendResult(response, false);
        assertEquals(0, noCard.code);
        assertEquals("", noCard.errorText);
        assertNull(noCard.reply);
        JSONObject reply = new JSONObject().put("rpid", 42)
                .put("content", new JSONObject().put("message", "测试"));
        response.put("data", new JSONObject().put("reply", reply));
        assertEquals(42L, new ReplyApi.SendResult(response, true).reply.rpid);
    }
}
