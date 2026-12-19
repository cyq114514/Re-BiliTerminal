package com.RobinNotBad.BiliClient.activity.message;

import com.RobinNotBad.BiliClient.model.PrivateMsgSession;

import org.json.JSONException;
import org.json.JSONObject;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertFalse;

@RunWith(RobolectricTestRunner.class)
public class OfficialSessionPreviewTest {
    @Test public void knownNumericTypesOnlyAndNormalInboxOrderNotModified() throws JSONException {
        PrivateMsgSession ordinary = new PrivateMsgSession();
        ordinary.talkerName = "系统通知"; // A normal user can use this exact name.
        PrivateMsgSession unknown = new PrivateMsgSession();
        unknown.systemMsgType = 42;
        PrivateMsgSession known = new PrivateMsgSession();
        known.systemMsgType = 5;
        known.content = new JSONObject().put("title", "合成通知");
        List<PrivateMsgSession> inbox = Arrays.asList(ordinary, known, unknown);
        List<OfficialSessionPreview> visible = OfficialSessionPreview.from(inbox);
        assertEquals(1, visible.size());
        assertEquals("系统通知", visible.get(0).title);
        assertEquals("合成通知", visible.get(0).text);
        assertEquals(3, inbox.size());
        assertNull(OfficialSessionPreview.categoryFor(42));
    }

    @Test public void previewNeverUsesImageUrlOrNestedPayload() throws JSONException {
        PrivateMsgSession known = new PrivateMsgSession();
        known.systemMsgType = 7;
        known.content = new JSONObject().put("content", new JSONObject().put("url", "https://example.invalid"))
                .put("title", "本地预览");
        assertEquals("本地预览", OfficialSessionPreview.from(Collections.singletonList(known)).get(0).text);
    }

    @Test public void truncatesWithoutSplittingSurrogatePairs() throws JSONException {
        PrivateMsgSession known = new PrivateMsgSession();
        known.systemMsgType = 8;
        known.content = new JSONObject().put("content", "a".repeat(999) + "😀");
        String preview = OfficialSessionPreview.from(Collections.singletonList(known)).get(0).text;
        assertEquals(1000, preview.length());
        assertFalse(Character.isSurrogate(preview.charAt(998)));
        assertEquals('…', preview.charAt(999));
    }
}
