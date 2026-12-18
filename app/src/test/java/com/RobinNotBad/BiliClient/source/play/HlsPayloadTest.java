package com.RobinNotBad.BiliClient.source.play;

import org.junit.Test;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InterruptedIOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import static org.junit.Assert.*;

public class HlsPayloadTest {
    @Test public void exactSizeCompletesWithoutTruncation() throws IOException {
        byte[] data = {1, 2, 3};
        assertArrayEquals(data, HlsPayload.readSmall(HlsPayload.bounded(new ByteArrayInputStream(data), -1, 3)));
    }

    @Test public void knownOversizeIsRejectedBeforeRead() throws IOException {
        InputStream input = new InputStream() {
            @Override public int read() { throw new AssertionError("should not read"); }
        };
        assertThrows(IOException.class, () -> HlsPayload.bounded(input, 10, 5));
    }

    @Test public void unknownOversizeNeverWritesPastBudgetOrTerminatesChunkedSuccess() throws IOException {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        InputStream input = HlsPayload.bounded(new ByteArrayInputStream("abcdef".getBytes(StandardCharsets.US_ASCII)),
                -1, 3);
        assertThrows(IOException.class, () -> HlsPayload.copy(input, output, null, true));
        assertEquals("3\r\nabc\r\n", output.toString("US-ASCII"));
    }

    @Test public void successfulUnknownLengthHasTerminalChunk() throws IOException {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        assertEquals(1, HlsPayload.copy(new ByteArrayInputStream(new byte[] {'x'}), output, null, true));
        assertEquals("1\r\nx\r\n0\r\n\r\n", output.toString("US-ASCII"));
    }

    @Test public void cancelledTransferDoesNotWritePartialSuccess() throws IOException {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        assertThrows(InterruptedIOException.class, () ->
                HlsPayload.copy(new ByteArrayInputStream(new byte[] {1}), output, () -> true, true));
        assertEquals(0, output.size());
    }

    @Test public void failureReasonDoesNotIncludeRequestOrExceptionText() {
        assertEquals("tls", HlsPayload.failure(new javax.net.ssl.SSLException("private")));
        assertEquals("dns", HlsPayload.failure(new java.net.UnknownHostException("private")));
        assertEquals("timeout", HlsPayload.failure(new java.net.SocketTimeoutException("private")));
        assertEquals("invalid_request", HlsPayload.failure(new IllegalArgumentException("private")));
        IOException e = assertThrows(IOException.class,
                () -> HlsPayload.bounded(new ByteArrayInputStream(new byte[0]), 11, 10));
        assertEquals("size_limit", HlsPayload.failure(e));
    }

    @Test public void classifiesOnlyObservedPrefix() {
        assertEquals("empty", HlsPayload.prefixKind(new byte[0], -1));
        assertEquals("ts_sync", HlsPayload.prefixKind(new byte[]{0x47}, 1));
        assertEquals("markup", HlsPayload.prefixKind(new byte[]{32, 60, 104}, 3));
        byte[] box = new byte[]{0, 0, 0, 16, 'f', 't', 'y', 'p'};
        assertEquals("mp4_box", HlsPayload.prefixKind(box, 8));
        assertEquals("other", HlsPayload.prefixKind(box, 4));
    }
}
