package com.RobinNotBad.BiliClient.activity.player;

import android.content.Context;
import android.text.Editable;
import android.text.InputType;
import android.text.method.DigitsKeyListener;
import android.view.Gravity;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;

import com.RobinNotBad.BiliClient.R;

/** 手表数字键盘通常没有冒号，额外提供可在光标处插入分隔符的按钮。 */
public final class JumpTimeInputView extends LinearLayout {
    private final EditText edit;

    public JumpTimeInputView(Context context, String hint) {
        super(context);
        setOrientation(VERTICAL);
        edit = new EditText(context);
        edit.setHint(hint);
        edit.setSingleLine();
        edit.setKeyListener(DigitsKeyListener.getInstance("0123456789:："));
        // 保留手表数字键盘；只替换允许输入的字符，不要求系统键盘自己提供冒号。
        edit.setRawInputType(InputType.TYPE_CLASS_NUMBER);
        addView(edit, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));

        Button colon = new Button(context);
        colon.setText(R.string.player_jump_insert_colon);
        colon.setOnClickListener(v -> insertSeparator());
        LayoutParams buttonParams = new LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT);
        buttonParams.gravity = Gravity.CENTER_HORIZONTAL;
        addView(colon, buttonParams);
    }

    public String enteredTime() {
        return edit.getText().toString();
    }

    private void insertSeparator() {
        Editable text = edit.getText();
        int start = edit.getSelectionStart(), end = edit.getSelectionEnd();
        if (start < 0 || end < 0) start = end = text.length();
        int at = Math.min(start, end);
        text.replace(at, Math.max(start, end), ":");
        edit.setSelection(Math.min(at + 1, text.length()));
    }
}
