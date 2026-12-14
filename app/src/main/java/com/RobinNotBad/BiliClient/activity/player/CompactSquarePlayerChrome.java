package com.RobinNotBad.BiliClient.activity.player;

import android.graphics.drawable.Drawable;
import android.view.View;
import android.view.ViewGroup;
import android.widget.RelativeLayout;
import android.widget.TextView;

import com.RobinNotBad.BiliClient.R;

/** Keeps stock square-watch controls above the readout, and the readout legible over the video. */
final class CompactSquarePlayerChrome {
    private final View rightColumn;
    private final TextView progress;
    private final Drawable originalBackground;
    private final int originalWidth, originalMarginStart, originalPaddingStart, originalPaddingEnd;
    private final float originalAlpha;

    CompactSquarePlayerChrome(View rightColumn, TextView progress) {
        this.rightColumn = rightColumn;
        this.progress = progress;
        RelativeLayout.LayoutParams params = (RelativeLayout.LayoutParams) progress.getLayoutParams();
        originalBackground = progress.getBackground();
        originalWidth = params.width;
        originalMarginStart = params.getMarginStart();
        originalPaddingStart = progress.getPaddingStart();
        originalPaddingEnd = progress.getPaddingEnd();
        originalAlpha = progress.getAlpha();
    }

    void setEnabled(boolean enabled) {
        RelativeLayout.LayoutParams columnParams =
                (RelativeLayout.LayoutParams) rightColumn.getLayoutParams();
        columnParams.addRule(RelativeLayout.ABOVE, enabled ? R.id.bottom_text_bar : R.id.bottom_control);
        rightColumn.setLayoutParams(columnParams);
        rightColumn.setTranslationY(0f);

        RelativeLayout.LayoutParams params = (RelativeLayout.LayoutParams) progress.getLayoutParams();
        int inset = Math.round(6f * progress.getResources().getDisplayMetrics().density);
        params.width = enabled ? ViewGroup.LayoutParams.WRAP_CONTENT : originalWidth;
        params.setMarginStart(enabled ? inset : originalMarginStart);
        if (enabled) params.addRule(RelativeLayout.ALIGN_PARENT_START);
        else params.removeRule(RelativeLayout.ALIGN_PARENT_START);
        progress.setLayoutParams(params);
        int top = progress.getPaddingTop(), bottom = progress.getPaddingBottom();
        if (enabled) progress.setBackgroundResource(R.drawable.player_pill_bg);
        else progress.setBackground(originalBackground);
        progress.setPaddingRelative(enabled ? inset : originalPaddingStart, top,
                enabled ? inset : originalPaddingEnd, bottom);
        progress.setAlpha(enabled ? 1f : originalAlpha);
    }
}
