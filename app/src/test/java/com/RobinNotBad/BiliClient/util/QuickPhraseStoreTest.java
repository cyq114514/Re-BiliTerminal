package com.RobinNotBad.BiliClient.util;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;

import java.util.Arrays;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

@RunWith(RobolectricTestRunner.class)
public class QuickPhraseStoreTest {
    @Test public void trimsButRejectsMultilineAndOverlongText() {
        assertEquals("测试 🌟", QuickPhraseStore.normalize("  测试 🌟 "));
        assertEquals("", QuickPhraseStore.normalize("第一行\n第二行"));
        assertEquals("", QuickPhraseStore.normalize("012345678901234567890123456789012"));
        assertEquals("", QuickPhraseStore.normalize("   "));
    }

    @Test public void storedUserOrderSurvivesAndDuplicatesAndNonStringsAreIgnored() {
        JSONArray raw = new JSONArray().put(" 第二条 ").put(JSONObject.NULL)
                .put(123L).put("第一条").put("第二条").put("");
        assertEquals(Arrays.asList("第二条", "第一条"), QuickPhraseStore.decode(raw.toString()));
    }

    @Test public void displayIsBoundedAndInvalidDataIsEmpty() {
        JSONArray rows = new JSONArray();
        for (int i = 0; i < 30; i++) rows.put("短语 " + i);
        List<String> phrases = QuickPhraseStore.decode(rows.toString());
        assertEquals(QuickPhraseStore.MAX_COUNT, phrases.size());
        assertEquals("短语 19", phrases.get(19));
        assertTrue(QuickPhraseStore.decode("{broken").isEmpty());
        assertTrue(QuickPhraseStore.decode("[]").isEmpty());
    }
}
