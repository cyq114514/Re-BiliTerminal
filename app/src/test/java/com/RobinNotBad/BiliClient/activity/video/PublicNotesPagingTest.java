package com.RobinNotBad.BiliClient.activity.video;

import com.RobinNotBad.BiliClient.api.PublicVideoNotes;
import com.RobinNotBad.BiliClient.api.PublicVideoNotesApi;
import org.junit.Test;

import okhttp3.Protocol;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;
import java.io.IOException;

import static org.junit.Assert.*;

public class PublicNotesPagingTest {
    @Test public void pageTwoFailureRetriesPageTwoAndDuplicateOnlyPageAdvances() throws IOException {
        PublicNotesPaging state = new PublicNotesPaging();
        state.startBatch();
        assertFalse(state.accept(1, page(1, 60, "[{\"cvid\":9}]")));

        state.failed(2);
        assertTrue(state.retry());
        assertEquals(2, state.nextPage());
        assertEquals(9L, state.entries().get(0).cvid);
        state.startBatch();
        assertTrue(state.accept(2, page(2, 60, "[{\"cvid\":9}]")));
        assertFalse(state.retry());
        assertEquals(3, state.nextPage());
        assertFalse(state.accept(3, page(3, 60, "[{\"cvid\":10}]")));
        assertEquals(0, state.nextPage());
        assertEquals(2, state.entries().size());
        assertEquals(10L, state.entries().get(1).cvid);
    }

    @Test public void emptyBrowseBatchPausesButCanContinueAndReachesThePageLimit() throws IOException {
        PublicNotesPaging state = new PublicNotesPaging();
        state.startBatch();
        assertTrue(state.accept(1, page(1, 1500, "[]")));
        assertTrue(state.accept(2, page(2, 1500, "[null]")));
        assertFalse(state.accept(3, page(3, 1500, "[]")));
        assertEquals(4, state.nextPage());
        assertTrue(state.entries().isEmpty());
        state.startBatch();
        assertTrue(state.accept(4, page(4, 1500, "[]")));
        assertFalse(state.accept(50, page(50, 1500, "[]")));
        assertEquals(0, state.nextPage());
    }

    private static PublicVideoNotes.Page page(int number, int total, String list) throws IOException {
        String json = "{\"code\":0,\"data\":{\"list\":" + list
                + ",\"page\":{\"total\":" + total + ",\"size\":20,\"num\":" + number + "}}}";
        try (Response response = new Response.Builder()
                .request(new Request.Builder().url("https://example.invalid/notes").build())
                .code(200).message("OK").protocol(Protocol.HTTP_1_1).body(ResponseBody.create(null, json)).build()) {
            return PublicVideoNotesApi.readPage(response, number);
        }
    }
}
