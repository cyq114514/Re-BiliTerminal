package com.RobinNotBad.BiliClient.source.play;

import org.junit.Test;
import javax.net.ssl.*;
import static org.junit.Assert.assertEquals;

public class HlsTlsTest {
    @Test public void fixedTlsCategoriesNeverIncludeExceptionText() {
        SSLHandshakeException chain = new SSLHandshakeException("private");
        chain.initCause(new java.security.cert.CertificateException("private"));
        assertEquals("tls_certificate", LocalHlsProxy.tlsReason(chain));
        assertEquals("tls_peer_unverified", LocalHlsProxy.tlsReason(new SSLPeerUnverifiedException("private")));
        assertEquals("tls_protocol", LocalHlsProxy.tlsReason(new SSLProtocolException("private")));
        assertEquals("tls_handshake", LocalHlsProxy.tlsReason(new SSLHandshakeException("private")));
        assertEquals("tls_transport", LocalHlsProxy.tlsReason(new SSLException(new java.io.EOFException("private"))));
        assertEquals("tls_timeout", LocalHlsProxy.tlsReason(new SSLException(new java.net.SocketTimeoutException("private"))));
        assertEquals("tls", LocalHlsProxy.tlsReason(new SSLException("private")));
    }
}
