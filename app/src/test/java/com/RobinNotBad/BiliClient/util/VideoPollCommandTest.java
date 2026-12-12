package com.RobinNotBad.BiliClient.util;

import com.RobinNotBad.BiliClient.model.VideoPoll;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.ConscryptMode;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33)
@ConscryptMode(ConscryptMode.Mode.OFF)
public class VideoPollCommandTest {
    private static final String POLL = "{\"vote_id\":42,\"question\":\"请选择\",\"duration\":7000,"
            + "\"options\":[{\"idx\":1,\"desc\":\"A\",\"cnt\":8},{\"idx\":2,\"desc\":\"B\",\"cnt\":2}]}";

    @Test public void commandFieldsDecodeAndWindowFollowsPlaybackPosition() throws IOException {
        byte[] bytes = join(bytesField(4, new byte[] {1, 2}), command("#ATTENTION#", POLL),
                command("#VOTE#", "{broken"), command("#VOTE#", POLL));
        List<VideoPoll> polls = ProtobufParser.parseVideoPolls(bytes);
        assertEquals(1, polls.size());
        VideoPoll poll = polls.get(0);
        assertEquals(42, poll.id);
        assertEquals("请选择", poll.question);
        assertEquals(2, poll.options.size());
        assertEquals(8, poll.options.get(0).count);
        assertFalse(poll.isVisibleAt(461999));
        assertTrue(poll.isVisibleAt(462000));
        assertTrue(poll.isVisibleAt(468999));
        assertFalse(poll.isVisibleAt(469000));
        assertTrue(poll.isVisibleAt(462000)); // seeking back exposes the poll again
    }

    @Test public void ignoresCommandsWithInvalidDetails() throws IOException {
        assertTrue(ProtobufParser.parseVideoPolls(join(
                command("#VOTE#", POLL.replace("7000", "0")),
                command("#VOTE#", POLL.replace("42", "-1")),
                command("#VOTE#", POLL.replace("\"desc\":\"A\"", "\"desc\":\"\"")))).isEmpty());
    }

    @Test(expected = IOException.class)
    public void rejectsTruncatedEnvelope() throws IOException {
        ProtobufParser.parseVideoPolls(new byte[]{74, 10, 1});
    }

    private static byte[] command(String type, String extra) throws IOException {
        return bytesField(9, join(bytesField(9, extra.getBytes(StandardCharsets.UTF_8)),
                bytesField(4, type.getBytes(StandardCharsets.UTF_8)), varint(6 << 3), varint(462000)));
    }

    private static byte[] bytesField(int field, byte[] payload) throws IOException {
        return join(varint(field << 3 | 2), varint(payload.length), payload);
    }

    private static byte[] join(byte[]... blocks) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        for (byte[] block : blocks) out.write(block);
        return out.toByteArray();
    }

    private static byte[] varint(int number) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        while (number >= 128) {
            out.write((number & 127) | 128);
            number >>>= 7;
        }
        out.write(number);
        return out.toByteArray();
    }
}
