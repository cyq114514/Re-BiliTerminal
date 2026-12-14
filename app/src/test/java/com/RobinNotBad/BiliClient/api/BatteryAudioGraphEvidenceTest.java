package com.RobinNotBad.BiliClient.api;

import com.google.gson.JsonParser;
import org.junit.Test;

import static com.RobinNotBad.BiliClient.api.BatteryAudioGraphEvidence.Kind.*;
import static org.junit.Assert.assertEquals;

public class BatteryAudioGraphEvidenceTest {
    private static BatteryAudioGraphEvidence.Kind classify(String json) {
        return BatteryAudioGraphEvidence.classify(JsonParser.parseString(json).getAsJsonObject(), 123, 456);
    }

    @Test public void businessErrorAndAbsentCodeFailClosedEvenWithOrdinaryLookingData() {
        assertEquals(UNKNOWN, classify("{\"code\":-400,\"data\":null}"));
        assertEquals(UNKNOWN, classify("{\"code\":-412,\"data\":{\"aid\":123,\"cid\":456,\"interaction\":null}}"));
        assertEquals(UNKNOWN, classify("{\"data\":{\"aid\":123,\"cid\":456,\"interaction\":null}}"));
        assertEquals(UNKNOWN, classify("{\"code\":\"0\",\"data\":{\"aid\":123,\"cid\":456,\"interaction\":null}}"));
    }

    @Test public void partialMalformedAndMismatchedResponsesNeverConfirmOrdinary() {
        assertEquals(UNKNOWN, classify("{\"code\":0,\"data\":{}}"));
        assertEquals(UNKNOWN, classify("{\"code\":0,\"data\":{\"aid\":123,\"cid\":456}}"));
        assertEquals(UNKNOWN, classify("{\"code\":0,\"data\":{\"aid\":123,\"cid\":457,\"interaction\":null}}"));
        assertEquals(UNKNOWN, classify("{\"code\":0,\"data\":{\"aid\":123,\"cid\":456,\"interaction\":{}}}"));
        assertEquals(UNKNOWN, classify("{\"code\":0,\"data\":{\"aid\":123,\"cid\":456,\"interaction\":false}}"));
        assertEquals(UNKNOWN, classify("{\"code\":0,\"data\":{\"aid\":123,\"cid\":456,\"interaction\":{\"graph_version\":0.5}}}"));
    }

    @Test public void positiveGraphRemainsInteractive() {
        assertEquals(INTERACTIVE, classify("{\"code\":0,\"data\":{\"interaction\":{\"graph_version\":991}}}"));
    }

    @Test public void knownResponseShapesConfirmOnlyTheMatchingOrdinaryPart() {
        assertEquals(UNKNOWN, classify("{\"code\":0,\"data\":{\"aid\":123,\"cid\":456,\"interaction\":null}}"));
        assertEquals(UNKNOWN, classify("{\"code\":0,\"data\":{\"aid\":123,\"cid\":456,\"interaction\":{\"graph_version\":0}}}"));
        assertEquals(ORDINARY, classify("{\"code\":0,\"data\":{\"aid\":123,\"cid\":456,\"subtitle\":{\"subtitles\":[]}}}"));
        // Redacted fields from the published anonymous /x/player/wbi/v2 response, no subtitle key.
        // https://github.com/bilibili-plugins/bilibili-api-collect/blob/master/docs/video/player.md#web-播放器信息
        assertEquals(ORDINARY, BatteryAudioGraphEvidence.classify(JsonParser.parseString(
                "{\"code\":0,\"data\":{\"aid\":1906473802,\"cid\":1625992822,\"view_points\":[]}}")
                .getAsJsonObject(), 1906473802, 1625992822));
    }
}
