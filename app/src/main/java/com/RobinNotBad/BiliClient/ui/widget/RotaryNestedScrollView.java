package com.RobinNotBad.BiliClient.ui.widget;

import android.content.Context;
import android.os.Build;
import android.util.AttributeSet;
import android.view.InputDevice;
import android.view.MotionEvent;
import android.view.ViewConfiguration;
import android.widget.EditText;

import androidx.core.view.ViewConfigurationCompat;
import androidx.core.widget.NestedScrollView;

import com.RobinNotBad.BiliClient.util.SharedPreferencesUtil;

public class RotaryNestedScrollView extends NestedScrollView {
    private float scrollMultiple = 0f;
    private boolean rotaryEnabled = false;

    public RotaryNestedScrollView(Context context) {
        super(context);
    }

    public RotaryNestedScrollView(Context context, AttributeSet attrs) {
        super(context, attrs);
    }

    public RotaryNestedScrollView(Context context, AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
    }

    @Override
    public void onAttachedToWindow() {
        super.onAttachedToWindow();
        initRotaryScroll();
    }

    private void initRotaryScroll() {
        {
            rotaryEnabled = com.RobinNotBad.BiliClient.util.RotaryScrollHelper.isRotaryEnabled(getContext());
            scrollMultiple = SharedPreferencesUtil.getFloat("ui_rotatory_scroll", 0);
            if (scrollMultiple <= 0) scrollMultiple = com.RobinNotBad.BiliClient.util.RotaryScrollHelper.DEFAULT_MULTIPLIER;

            if (rotaryEnabled) {
                setOnGenericMotionListener((v, ev) -> {
                    if (com.RobinNotBad.BiliClient.util.RotaryScrollHelper.isRotaryScroll(ev)) {
                        int dy = Math.round(com.RobinNotBad.BiliClient.util.RotaryScrollHelper
                                .rotaryDeltaPx(ev, getContext(), scrollMultiple));
                        if (dy != 0) scrollBy(0, dy);
                        ensureRotaryFocus();
                        return true;
                    }
                    return false;
                });
            }
        }
    }

    /**
     * 表冠事件路由到持有焦点的视图，滚动时焦点要落在本容器上；但正在输入（EditText 持焦）
     * 时不能抢——会把输入法顶掉、丢字（适配审计 P2-9）。
     */
    private void ensureRotaryFocus() {
        android.view.View focused = getRootView().findFocus();
        if (focused == this || focused instanceof EditText) return;
        requestFocus();
    }
}

