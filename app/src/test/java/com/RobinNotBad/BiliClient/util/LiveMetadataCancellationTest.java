package com.RobinNotBad.BiliClient.util;

import java.io.IOException;
import java.util.concurrent.atomic.AtomicReference;
import okhttp3.Call;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import org.junit.Test;
import static org.junit.Assert.*;

/** A queued cleanup must stop new attempts immediately, without closing TLS on its caller. */
public class LiveMetadataCancellationTest {
    @Test public void pausesRetriesBeforeClosingOnlyRetiredCallsOffCaller() {
        OkHttpClient client = new OkHttpClient();
        Request request = new Request.Builder().url("http://127.0.0.1/fixture").build();
        NetworkCallScope old = new NetworkCallScope(), next = new NetworkCallScope();
        AtomicReference<Runnable> queued = new AtomicReference<>();
        try (NetworkCallScope.Binding ignored = old.bind()) {
            Call retired = NetworkCallScope.scopedCall(client, request);
            old.cancelWith(queued::set);
            assertTrue(NetworkCallScope.cancellingScope());
            assertThrows(IOException.class, () -> NetworkCallScope.retryDelay(30000));
            assertFalse("caller synchronously closed transport", retired.isCanceled());
            assertTrue("new attempt after pause", NetworkCallScope.scopedCall(client, request).isCanceled());
            try (NetworkCallScope.Binding resumed = next.bind()) {
                Call active = NetworkCallScope.scopedCall(client, request);
                assertFalse(NetworkCallScope.cancellingScope());
                queued.get().run();
                assertTrue(retired.isCanceled());
                assertFalse("old cleanup affected new generation", active.isCanceled());
                next.finish();
            }
        }
    }
}
