package com.RobinNotBad.BiliClient.api;

import com.RobinNotBad.BiliClient.model.ApiResponse;
import com.RobinNotBad.BiliClient.model.LiveRoom;
import com.RobinNotBad.BiliClient.util.GsonUtil;
import com.google.gson.reflect.TypeToken;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

public class FollowLiveCoverTest {
    private LiveRoom followedRoom(String fields) {
        String json = "{\"code\":0,\"data\":{\"rooms\":[{\"room_id\":21496316," + fields + "}]}}";
        ApiResponse<LiveApi.LiveRoomListData> response = GsonUtil.fromJson(json,
                new TypeToken<ApiResponse<LiveApi.LiveRoomListData>>() {}.getType());
        return response.data.rooms.get(0);
    }

    @Test public void followedPayloadUsesCoverFromUser() {
        LiveRoom room = followedRoom("\"cover_from_user\":\"https://i0.hdslb.com/bfs/live/room.jpg\","
                + "\"keyframe\":\"https://i0.hdslb.com/bfs/live-key-frame/frame.jpg\"");
        assertEquals(21496316L, room.roomid);
        assertEquals("https://i0.hdslb.com/bfs/live/room.jpg", room.getCardCoverUrl());
    }

    @Test public void emptyOrNonImageFollowedCoverFallsBackToKeyframe() {
        String keyframe = "\"keyframe\":\"//i1.hdslb.com/bfs/live-key-frame/frame.jpg\"";
        for (String cover : new String[]{"0", "null", "\"\"", "\"https:/broken\"", "{}"}) {
            LiveRoom room = followedRoom("\"cover_from_user\":" + cover + "," + keyframe);
            assertEquals("https://i1.hdslb.com/bfs/live-key-frame/frame.jpg", room.getCardCoverUrl());
        }
    }

    @Test public void listCoverAllowsHttpsProtocolRelativeAndPreservesCanonicalPriority() {
        LiveRoom both = followedRoom("\"user_cover\":\"http://i0.hdslb.com/direct.jpg\","
                + "\"cover_from_user\":\"https://i0.hdslb.com/other.jpg\"");
        assertEquals("http://i0.hdslb.com/direct.jpg", both.getCardCoverUrl());
        LiveRoom oldList = followedRoom("\"user_cover\":\"0\",\"cover\":\" //i0.hdslb.com/search.jpg \","
                + "\"keyframe\":\"https://i0.hdslb.com/frame.jpg\"");
        assertEquals("https://i0.hdslb.com/search.jpg", oldList.getCardCoverUrl());
    }

    @Test public void unsupportedOrMissingCoverReturnsNullForPlaceholder() {
        LiveRoom room = followedRoom("\"cover_from_user\":\"file:///sdcard/file\","
                + "\"keyframe\":\"https://person@i0.hdslb.com/keyframe.jpg\","
                + "\"show_cover\":\"0\",\"system_cover\":\"\"");
        assertNull(room.getCardCoverUrl());
    }
}
