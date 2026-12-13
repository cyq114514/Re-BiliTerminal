package com.RobinNotBad.BiliClient.activity.settings;

import android.app.Application;
import android.content.Intent;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33, application = Application.class)
public class SupportSnapshotIntentTest {
    @Test public void shareHasOnlyExplicitPreviewTextAndNoDestinationOrFile() {
        String preview = "synthetic device facts";
        Intent send = SupportSnapshotActivity.createSendIntent(preview);
        assertEquals(Intent.ACTION_SEND, send.getAction());
        assertEquals("text/plain", send.getType());
        assertEquals(preview, send.getStringExtra(Intent.EXTRA_TEXT));
        assertEquals(1, send.getExtras().size());
        assertNull(send.getComponent());
        assertNull(send.getPackage());
        assertNull(send.getData());
        assertNull(send.getClipData());
        assertEquals(0, send.getFlags());
    }
}
