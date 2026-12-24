package com.RobinNotBad.BiliClient.api;

import org.junit.Test;

import static org.junit.Assert.*;

public class ReplySendErrorTest {
    @Test public void purchaseRestrictionHasPriorityOverServerText() {
        assertEquals("评论发送失败（12045）\n该内容需要购买后才能发表评论",
                ReplySendError.format(12045, "其他原因", "发送失败"));
    }

    @Test public void knownCodesHaveLocalExplanationsAndKeepTheirNumbers() {
        for (int code : new int[]{-101, -102, -111, -400, -404, -509, 12001, 12002,
                12003, 12006, 12009, 12015, 12016, 12025, 12035, 12045, 12051, 12052}) {
            String error = ReplySendError.format(code, null, null);
            assertTrue(error, error.startsWith("评论发送失败（" + code + "）\n"));
            assertFalse(error, error.endsWith("\n"));
        }
    }

    @Test public void unknownCodeUsesPlainMessageThenLegacyMsg() {
        String expected = "评论发送失败（12345）\n请稍后再试";
        assertEquals(expected, ReplySendError.format(12345, " 请稍后再试 ", "其他原因"));
        assertEquals(expected, ReplySendError.format(12345, 7, "请稍后再试"));
        assertEquals(expected, ReplySendError.format(12345, "<html>", "请稍后再试"));
    }

    @Test public void neverEchoesUnusableOrSensitiveResponseFields() {
        for (Object value : new Object[]{null, "", "  ", "！！", 0, "null", "https://example.org",
                "token=fake", "账号123456789", "<b>失败</b>", "失败\n重试", "失败\u202e",
                new String(new char[41]).replace('\0', '长')}) {
            assertEquals("评论发送失败（12345）", ReplySendError.format(12345, value, value));
        }
        assertEquals("", ReplySendError.format(0, "失败", null));
    }
}
