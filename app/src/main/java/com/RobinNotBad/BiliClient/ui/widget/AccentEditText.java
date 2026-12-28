package com.RobinNotBad.BiliClient.ui.widget;

import android.content.Context;
import android.graphics.drawable.Drawable;
import android.util.AttributeSet;

import androidx.appcompat.widget.AppCompatEditText;

/** Explicit opt-in for settings fields using EditTextStyle's normal underline. */
public final class AccentEditText extends AppCompatEditText {
    private final Drawable underline;

    public AccentEditText(Context context, AttributeSet attrs) {
        super(context, attrs);
        underline = attrs != null && (attrs.getStyleAttribute() != 0
                || attrs.getAttributeValue("http://schemas.android.com/apk/res/android", "background") != null)
                ? null : getBackground();
    }

    public boolean usesDefaultUnderline() {
        return underline != null && getBackground() == underline;
    }
}
