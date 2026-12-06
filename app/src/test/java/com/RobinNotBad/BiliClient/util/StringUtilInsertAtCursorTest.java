package com.RobinNotBad.BiliClient.util;

import android.widget.EditText;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.LooperMode;

import static org.junit.Assert.assertEquals;

/**
 * 写评论/发动态「换行」按钮的插入逻辑回归。
 * 覆盖光标在末尾、中间插入、有选区替换、null 安全四种情况，
 * 保证插入后光标停在新内容之后（按钮可连续点按追加多行）。
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33)
@LooperMode(LooperMode.Mode.PAUSED)
public class StringUtilInsertAtCursorTest {

    private EditText edit(String text, int selStart, int selEnd) {
        EditText editText = new EditText(Robolectric.buildActivity(android.app.Activity.class).setup().get());
        editText.setText(text);
        editText.setSelection(selStart, selEnd);
        return editText;
    }

    @Test
    public void appendAtEnd() {
        EditText e = edit("abc", 3, 3);
        StringUtil.insertAtCursor(e, "\n");
        assertEquals("abc\n", e.getText().toString());
        assertEquals(4, e.getSelectionStart());
    }

    @Test
    public void insertInMiddleMovesCursorAfterText() {
        EditText e = edit("ac", 1, 1);
        StringUtil.insertAtCursor(e, "\n");
        assertEquals("a\nc", e.getText().toString());
        assertEquals(2, e.getSelectionStart());
    }

    @Test
    public void replaceSelection() {
        EditText e = edit("abcd", 1, 3);
        StringUtil.insertAtCursor(e, "\n");
        assertEquals("a\nd", e.getText().toString());
        assertEquals(2, e.getSelectionStart());
    }

    @Test
    public void insertMultiCharText() {
        EditText e = edit("ab", 2, 2);
        StringUtil.insertAtCursor(e, "\nline");
        assertEquals("ab\nline", e.getText().toString());
        assertEquals(7, e.getSelectionStart());
    }

    @Test
    public void nullArgumentsAreSafe() {
        EditText e = edit("abc", 3, 3);
        StringUtil.insertAtCursor(e, null);      // text 为 null：不动
        assertEquals("abc", e.getText().toString());
        StringUtil.insertAtCursor(null, "\n");   // editText 为 null：不抛
    }

    @Test
    public void consecutiveInsertAppendsMultipleNewlines() {
        EditText e = edit("", 0, 0);
        StringUtil.insertAtCursor(e, "\n");
        StringUtil.insertAtCursor(e, "\n");
        assertEquals("\n\n", e.getText().toString());
        assertEquals(2, e.getSelectionStart());
    }
}
