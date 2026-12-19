package com.RobinNotBad.BiliClient.ui.widget;

import android.content.Context;
import android.util.AttributeSet;
import android.view.View;

import androidx.appcompat.widget.AppCompatImageView;

/** 48dp as before, but allow a narrow KitKat card's measured content width to win. */
public final class MySpaceIconView extends AppCompatImageView {
    private final int preferred;
    private final int inset;

    public MySpaceIconView(Context context, AttributeSet attrs) {
        super(context, attrs);
        preferred = Math.max(1, Math.round(48 * getResources().getDisplayMetrics().density));
        inset = getPaddingLeft();
    }

    @Override protected void onMeasure(int widthSpec, int heightSpec) {
        int side = Math.min(View.resolveSize(preferred, widthSpec), View.resolveSize(preferred, heightSpec));
        int padding = Math.round(inset * (side / (float) preferred));
        if (padding != getPaddingLeft()) setPadding(padding, padding, padding, padding);
        int square = MeasureSpec.makeMeasureSpec(side, MeasureSpec.EXACTLY);
        super.onMeasure(square, square);
    }
}
