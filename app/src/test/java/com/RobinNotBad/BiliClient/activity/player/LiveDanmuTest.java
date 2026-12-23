package com.RobinNotBad.BiliClient.activity.player;

import static org.junit.Assert.*;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.zip.DeflaterOutputStream;

import org.junit.Test;

public class LiveDanmuTest {
    private static byte[] frame(int version, int op, byte[] body) {
        return ByteBuffer.allocate(body.length + 16).putInt(body.length + 16).putShort((short) 16)
                .putShort((short) version).putInt(op).putInt(1).put(body).array();
    }

    private static byte[] chat(String text) {
        return frame(0, 5, text.getBytes(StandardCharsets.UTF_8));
    }

    private static byte[] concat(byte[]... frames) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        for (byte[] frame : frames) out.write(frame);
        return out.toByteArray();
    }

    @Test public void chatAfterOtherEventsIsDeliveredInOrder() throws IOException {
        byte[] batch = concat(chat("WATCHED_CHANGE"), chat("弹幕一"), chat("弹幕二"));
        List<String> seen = new ArrayList<>();
        LiveDanmuFrames.read(concat(frame(1, 8, new byte[0]), zipped(batch),
                frame(1, 3, new byte[4]), chat("下一条")), (op, data) -> seen.add(op + data));
        assertEquals(Arrays.asList("8", "5WATCHED_CHANGE", "5弹幕一", "5弹幕二", "3", "5下一条"), seen);
    }

    private static byte[] zipped(byte[] plain) throws IOException {
        ByteArrayOutputStream compressed = new ByteArrayOutputStream();
        try (DeflaterOutputStream out = new DeflaterOutputStream(compressed)) { out.write(plain); }
        return frame(2, 5, compressed.toByteArray());
    }

    @Test public void cumulativeInflatedPayloadIsBoundedAndUnnegotiatedEncodingIsNotDecoded() throws IOException {
        byte[] half = new byte[LiveDanmuFrames.LIMIT / 2];
        ByteBuffer.wrap(half).putInt(half.length).putShort((short)16).putShort((short)0).putInt(42);
        byte[] compressed = zipped(half);
        assertThrows(IOException.class, () -> LiveDanmuFrames.read(concat(compressed, compressed, compressed),
                (op, text) -> fail()));
        List<String> seen = new ArrayList<>();
        LiveDanmuFrames.read(concat(frame(3, 5, new byte[]{42}), chat("next")), (op, text) -> seen.add(text));
        assertEquals(Arrays.asList("next"), seen);
        assertEquals(2, LiveDanmuFrames.PROTOCOL);
    }

    @Test public void invalidLengthsCannotLoopOrReadPastFrame() {
        for (int length : new int[]{-1, 0, 15, 18, Integer.MAX_VALUE}) {
            byte[] frame = ByteBuffer.wrap(chat("A")).putInt(length).array();
            assertThrows(IOException.class, () -> LiveDanmuFrames.read(frame, (op, text) -> fail()));
        }
        assertThrows(IOException.class, () -> LiveDanmuFrames.read(new byte[11], (op, text) -> fail()));
    }

    @Test public void quietRoomSurvivesTenMinutesThenDetectsSilentDisconnect() {
        LiveDanmuSession session = new LiveDanmuSession();
        int id = session.start();
        assertTrue(session.authenticate(id, 0));
        assertFalse(session.authenticate(id, 1));
        assertTrue(LiveDanmuSession.HEARTBEAT_MS < 30_000);
        for (long t = 25_000; t <= 600_000; t += 25_000) {
            assertFalse(session.expired(id, t));
            session.reply(id, t);
        }
        assertFalse(session.expired(id, 625_000));
        assertTrue(session.expired(id, 650_000));
        assertEquals(1000, session.retryDelay(id));
        assertEquals(-1, session.retryDelay(id));
        int next = session.generation();
        assertTrue(session.authenticate(next, 651_000));
        session.reply(id, 700_000);
        assertTrue(session.expired(next, 701_000));
    }

    @Test public void retriesBackOffAndStopWhenPlayerIsReplaced() {
        LiveDanmuSession session = new LiveDanmuSession();
        int id = session.start();
        for (int delay : new int[]{1000, 2000, 4000, 8000, 16000, 30000, 30000}) {
            assertEquals(delay, session.retryDelay(id));
            assertFalse(session.authenticate(id, 0));
            id = session.generation();
        }
        assertTrue(session.authenticate(id, 1000));
        session.reply(id, 1100);
        assertEquals(1000, session.retryDelay(id));
        int pending = session.generation();
        session.start();
        assertFalse(session.current(pending));
        assertEquals(-1, session.retryDelay(pending));
    }
}
