package com.RobinNotBad.BiliClient.activity.player;

import android.os.Bundle;
import com.RobinNotBad.BiliClient.util.NetWorkUtil;
import okhttp3.HttpUrl;
import okhttp3.Request;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import tv.danmaku.ijk.media.player.IjkMediaPlayer;
import javax.net.ssl.SSLHandshakeException;
import javax.net.ssl.SSLPeerUnverifiedException;
import java.net.UnknownHostException;
import java.security.cert.CertificateException;
import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33, application = android.app.Application.class)
public class LiveOriginProbeTest {
    @Test public void acceptsOnlyExistingHttpsNamesWithoutUserInfoAndPreservesSignedBytesInMemory() {
        String valid = "https://fixture.bilivideo.com:8443/route.flv?token=TEST%2Bp%3D";
        HttpUrl target = LiveOriginProbe.target(valid);
        assertNotNull(target);
        assertEquals(valid, target.toString());
        assertEquals(LiveOriginProbe.InputScheme.https, LiveOriginProbe.InputScheme.of(valid));
        assertEquals(LiveOriginProbe.InputScheme.http, LiveOriginProbe.InputScheme.of("http://fixture.bilivideo.com/route.flv"));
        assertEquals(LiveOriginProbe.InputScheme.unknown, LiveOriginProbe.InputScheme.of("invalid"));
        assertNull(LiveOriginProbe.target("http://fixture.bilivideo.com/route.flv"));
        assertNull(LiveOriginProbe.target("https://fixture.bilivideo.com.invalid/route.flv"));
        assertNull(LiveOriginProbe.target("https://127.0.0.1/route.flv"));
        assertNull(LiveOriginProbe.target("https://user:secret@fixture.bilivideo.com/route.flv"));
        assertNull(LiveOriginProbe.target("https://fixture.bilivideo.com/route.flv#extra"));
        Request request = LiveOriginProbe.request(target);
        assertEquals("GET", request.method());
        assertEquals(NetWorkUtil.USER_AGENT_WEB, request.header("User-Agent"));
        assertEquals("bytes=0-", request.header("Range"));
        assertEquals("identity", request.header("Accept-Encoding"));
        assertNull(request.header("Cookie"));
        assertNull(request.header("Authorization"));
    }

    @Test public void usesFixedErrorCategoriesAndNeverSerializesExceptionText() {
        SSLHandshakeException handshake = new SSLHandshakeException("https://fixture.invalid/?token=TEST_secret");
        handshake.initCause(new CertificateException("test-disallowed-certificate-details"));
        assertEquals("tls_certificate", LiveOriginProbe.failure(handshake));
        assertEquals("tls_peer", LiveOriginProbe.failure(new SSLPeerUnverifiedException("test-disallowed-host")));
        assertEquals("dns", LiveOriginProbe.failure(new UnknownHostException("test-disallowed-host")));
        LiveOriginProbe.Timing timing = new LiveOriginProbe.Timing();
        timing.dnsStart(null, "test-disallowed-host");
        String line = timing.summary(LiveOriginProbe.InputScheme.https, false, -10000, 0,
                LiveOriginProbe.failure(handshake));
        assertTrue(line.contains("LIVE-PROBE anonymous=1 input=https"));
        assertTrue(line.contains("result=tls_certificate status=0"));
        assertTrue(line.contains("connectStartMs=na"));
        assertFalse(line.contains("test-disallowed"));
        assertFalse(line.contains("TEST_secret"));
    }

    @Test public void optionalProbeDoesNotRetryOrLeaveTheGlobalSlotHeldWhenThreadStartFails() {
        HttpUrl allowed = LiveOriginProbe.target("https://fixture.bilivideo.com/live.flv");
        java.util.concurrent.atomic.AtomicInteger launches = new java.util.concurrent.atomic.AtomicInteger();
        assertFalse(new LiveOriginProbe().start(allowed, LiveOriginProbe.InputScheme.https, -10000, task -> {
            launches.incrementAndGet();
            throw new OutOfMemoryError("fixture pthread_create");
        }));
        assertEquals(1, launches.get());
        assertFalse(new LiveOriginProbe().start(allowed, LiveOriginProbe.InputScheme.https, -10000, task -> {
            launches.incrementAndGet();
            throw new SecurityException("fixture launcher denied");
        }));
        assertEquals(2, launches.get());
    }

    @Test public void nativeEioBeforeStatusDiffersFromHttpErrorsAndMissingEvidence() {
        LiveOpenEvidence nativeEvent = new LiveOpenEvidence();
        assertFalse(nativeEvent.sawIoBeforeStatus());
        Bundle stats = new Bundle();
        stats.putInt(IjkMediaPlayer.OnNativeInvokeListener.ARG_ERROR, -5);
        stats.putInt(IjkMediaPlayer.OnNativeInvokeListener.ARG_HTTP_CODE, 0);
        nativeEvent.onNativeInvoke(IjkMediaPlayer.OnNativeInvokeListener.EVENT_DID_HTTP_OPEN, stats);
        assertTrue(nativeEvent.sawIoBeforeStatus());
        stats.putInt(IjkMediaPlayer.OnNativeInvokeListener.ARG_HTTP_CODE, 403);
        stats.putInt(IjkMediaPlayer.OnNativeInvokeListener.ARG_ERROR, -858797304);
        nativeEvent.onNativeInvoke(IjkMediaPlayer.OnNativeInvokeListener.EVENT_DID_HTTP_OPEN, stats);
        assertFalse(nativeEvent.sawIoBeforeStatus());
        assertFalse(new LiveOpenEvidence().sawIoBeforeStatus());
    }
}
