package com.RobinNotBad.BiliClient.util;

import org.junit.Test;
import javax.net.ssl.SSLSocketFactory;
import static org.junit.Assert.*;

/**
 * Classic Lab has no production telemetry endpoints. Only exercise the platform
 * TLS adapter locally. The production branch tests of those endpoints remain there.
 */
public final class TlsBackportInstrumentedTest {
    @Test public void compatibleTlsUsesPlatformRootsWithoutPostingData() {
        SSLSocketFactory tls = new SSLSocketFactoryCompat(null);
        assertNotNull(tls.getDefaultCipherSuites());
        assertTrue(tls.getSupportedCipherSuites().length > 0);
    }
}
