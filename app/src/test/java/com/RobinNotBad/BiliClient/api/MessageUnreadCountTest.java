package com.RobinNotBad.BiliClient.api;

import static org.junit.Assert.assertEquals;

import com.google.gson.Gson;

import org.junit.Test;

public class MessageUnreadCountTest {
    @Test
    public void likesAloneShowOnMenu() {
        MessageApi.UnreadData feed = new Gson().fromJson("{\"like\":4}", MessageApi.UnreadData.class);

        assertEquals(4, MessageApi.feedUnreadCount(feed));
    }

    @Test
    public void feedCountsLikesRepliesAndMentionsOnce() {
        String response = "{\"like\":4,\"reply\":3,\"at\":2,\"sys_msg\":100}";
        MessageApi.UnreadData feed = new Gson().fromJson(response, MessageApi.UnreadData.class);

        assertEquals(9, MessageApi.feedUnreadCount(feed));
    }

    @Test
    public void directCountUsesThePrivateMessageFields() {
        String response = "{\"unfollow_unread\":1,\"follow_unread\":2,\"unfollow_push_msg\":3,"
                + "\"dustbin_push_msg\":4,\"dustbin_unread\":5,\"biz_msg_unfollow_unread\":6,"
                + "\"biz_msg_follow_unread\":7,\"custom_unread\":8,\"unread_count\":100}";
        MessageApi.UnreadData messages = new Gson().fromJson(response, MessageApi.UnreadData.class);

        assertEquals(36, MessageApi.directUnreadCount(messages));
    }
}
