package com.RobinNotBad.BiliClient.api;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.Test;

import java.io.IOException;
import java.util.Arrays;

import static org.junit.Assert.*;

public class PublicVideoNotesTest {
    @Test public void listsUniqueValidPublicIdsAndKeepsPaginationMatchedToRequest() throws IOException {
        String raw = "{\"code\":0,\"data\":{\"list\":[{\"cvid\":9,\"title\":\"公开标题\"},"
                + "{\"cvid\":9},{\"cvid\":0},null,{\"cvid\":\"12345678901234567\"}],"
                + "\"page\":{\"total\":100,\"size\":20,\"num\":1}}}";
        PublicVideoNotes.Page page = PublicVideoNotes.parseList(raw, 1);
        assertEquals(2, page.entries.size());
        assertEquals("公开标题", page.entries.get(0).title);
        assertEquals(12345678901234567L, page.entries.get(1).cvid);
        assertTrue(page.hasMore);
        assertFalse(PublicVideoNotes.parseList(raw, 2).hasMore);
    }

    @Test public void distinguishesDisabledAndEmptyFromFailure() throws IOException {
        assertTrue(PublicVideoNotes.parseList("{\"code\":0,\"data\":{\"show_public_note\":false}}", 1).disabled);
        PublicVideoNotes.Page empty = PublicVideoNotes.parseList("{\"code\":0,\"data\":{\"list\":[]}}", 1);
        assertTrue(empty.entries.isEmpty());
        assertFalse(empty.disabled);
        assertFalse(empty.hasMore);
        assertThrows(IOException.class, () -> PublicVideoNotes.parseList("{\"code\":-101}", 1));
    }

    @Test public void validPaginationSurvivesAllInvalidRowsAndStillHasABound() throws IOException {
        String raw = "{\"code\":0,\"data\":{\"list\":[{\"cvid\":0},null],"
                + "\"page\":{\"total\":2000,\"size\":20,\"num\":2}}}";
        PublicVideoNotes.Page middle = PublicVideoNotes.parseList(raw, 2);
        assertTrue(middle.entries.isEmpty());
        assertTrue(middle.hasMore);
        assertFalse(PublicVideoNotes.parseList(raw.replace("\"num\":2", "\"num\":50"), 50).hasMore);
        assertThrows(IOException.class, () -> PublicVideoNotes.parseList(
                "{\"code\":0,\"data\":{\"list\":{}}}", 1));
        assertThrows(IOException.class, () -> PublicVideoNotes.parseList(
                "{\"code\":0,\"data\":{}}", 1));
    }

    @Test public void detailRejectsMismatchedAidsAndCvidsAndStripsUnneededFields() throws IOException {
        String raw = "{\"code\":0,\"data\":{\"cvid\":9,\"arc\":{\"oid\":234,\"bvid\":\"BVexample\"},"
                + "\"title\":\"笔记\",\"content\":\"[]\",\"private_field\":\"never propagate\"}}";
        JsonObject safe = JsonParser.parseString(PublicVideoNotes.detailData(raw, 234, 9)).getAsJsonObject();
        assertEquals(234, safe.getAsJsonObject("arc").get("oid").getAsLong());
        assertEquals("[]", safe.get("content").getAsString());
        assertFalse(safe.has("private_field"));
        assertFalse(safe.getAsJsonObject("arc").has("bvid"));
        assertThrows(IOException.class, () -> PublicVideoNotes.detailData(raw, 235, 9));
        assertThrows(IOException.class, () -> PublicVideoNotes.detailData(raw, 234, 10));
    }

    @Test public void neverJumpsToAnotherVideoOrFallsBackToFirstPart() {
        assertEquals(9000, PublicVideoNotes.timestampMs(20, 20, 51, 9, Arrays.asList(50L, 51L)));
        assertEquals(1, PublicVideoNotes.timestampMs(20, 20, 51, 0, Arrays.asList(51L)));
        assertEquals(-1, PublicVideoNotes.timestampMs(20, 20, 51, 9, Arrays.asList(50L)));
        assertEquals(-1, PublicVideoNotes.timestampMs(20, 21, 51, 9, Arrays.asList(51L)));
        assertEquals(-1, PublicVideoNotes.timestampMs(20, 20, 51, Long.MAX_VALUE, Arrays.asList(51L)));
        assertEquals(-1, PublicVideoNotes.timestampMs(20, 20, 51, -2, Arrays.asList(51L)));
    }

    @Test public void pinsAnonymousPublicEndpointsAndRejectsUnboundedPages() {
        java.net.URI list = java.net.URI.create(PublicVideoNotes.listUrl(12, 1));
        java.net.URI detail = java.net.URI.create(PublicVideoNotes.detailUrl(9));
        assertEquals("https", list.getScheme());
        assertEquals("https", detail.getScheme());
        assertEquals("/x/note/publish/list/archive", list.getPath());
        assertEquals("oid=12&oid_type=0&ps=20&pn=1", list.getRawQuery());
        assertEquals("/x/note/publish/info", detail.getPath());
        assertEquals("cvid=9", detail.getRawQuery());
        assertThrows(IllegalArgumentException.class, () -> PublicVideoNotes.listUrl(12, 51));
        assertThrows(IllegalArgumentException.class, () -> PublicVideoNotes.detailUrl(0));
    }
}
