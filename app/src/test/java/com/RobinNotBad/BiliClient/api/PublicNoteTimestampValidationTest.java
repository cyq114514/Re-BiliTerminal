package com.RobinNotBad.BiliClient.api;

import static org.junit.Assert.assertEquals;

import com.RobinNotBad.BiliClient.model.NoteBlock;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.util.Arrays;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33)
public class PublicNoteTimestampValidationTest {
    @Test public void missingOrMalformedSecondsAreNotAZeroSecondJump() {
        for (String field : Arrays.asList("", ",\"seconds\":null", ",\"seconds\":true",
                ",\"seconds\":1.7", ",\"seconds\":\"not-a-time\"", ",\"seconds\":-2")) {
            NoteBlock parsed = tag(field);
            assertEquals(-1, parsed.tagSeconds);
            assertEquals("Visible marker", parsed.tagTitle);
            assertEquals(-1, PublicVideoNotes.timestampMs(42, 42, parsed.tagCid,
                    parsed.tagSeconds, Arrays.asList(10L, 11L)));
        }
    }

    @Test public void explicitZeroAndPositiveWholeSecondsRemainPlayable() {
        NoteBlock zero = tag(",\"seconds\":0");
        NoteBlock positive = tag(",\"seconds\":\"12\"");
        assertEquals(0, zero.tagSeconds);
        assertEquals(12, positive.tagSeconds);
        assertEquals(1, PublicVideoNotes.timestampMs(42, 42, zero.tagCid,
                zero.tagSeconds, Arrays.asList(10L, 11L)));
        assertEquals(12000, PublicVideoNotes.timestampMs(42, 42, positive.tagCid,
                positive.tagSeconds, Arrays.asList(10L, 11L)));
    }

    private static NoteBlock tag(String secondsField) {
        return NoteApi.parseBlocks("[{\"insert\":{\"tag\":{\"cid\":11,\"title\":\"Visible marker\""
                + secondsField + "}}}]").get(0);
    }
}
