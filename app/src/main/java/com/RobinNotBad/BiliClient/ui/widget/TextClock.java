/*
 * Copyright (C) 2006 The Android Open Source Project
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package com.RobinNotBad.BiliClient.ui.widget;

import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.Typeface;
import android.os.Build;
import android.util.AttributeSet;
import android.widget.TextView;

import androidx.annotation.Nullable;
import androidx.annotation.RequiresApi;

import java.text.SimpleDateFormat;

/**
 * 为了兼容安卓4.0，必须自己实现TextClock
 * 参考了安卓官方TextClock和DigitalClock的写法
 */
@SuppressLint("AppCompatCustomView")
public class TextClock extends TextView {

    public TextClock(Context context) {
        super(context);
        init(context);
    }

    public TextClock(Context context, @Nullable AttributeSet attrs) {
        super(context, attrs);
        init(context);
    }

    public TextClock(Context context, @Nullable AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        init(context);
    }

    @RequiresApi(api = Build.VERSION_CODES.LOLLIPOP)
    public TextClock(Context context, @Nullable AttributeSet attrs, int defStyleAttr, int defStyleRes) {
        super(context, attrs, defStyleAttr, defStyleRes);
        init(context);
    }

    //dateFormat 改为实例字段：跟随系统 12/24 小时制（此前固定 HH:mm），也消除 static 共享隐患（批次8）
    @SuppressLint("SimpleDateFormat")
    private SimpleDateFormat dateFormat;
    private boolean stopped = false;

    private void init(Context context) {
        setTypeface(Typeface.DEFAULT_BOLD);
        boolean is24Hour = android.text.format.DateFormat.is24HourFormat(
                context.getApplicationContext());
        dateFormat = new SimpleDateFormat(is24Hour ? "HH:mm" : "h:mm");
    }

    private final Runnable ticker = new Runnable() {
        @Override
        public void run() {
            removeCallbacks(this);
            if (stopped) return;

            long now = System.currentTimeMillis();
            if (dateFormat != null) setText(dateFormat.format(now));

            long next = 60000 - now % 60000;
            postDelayed(this, next);
            //Log.i("debug-clock-tick","now:" + SystemClock.uptimeMillis() + " | next:" + next);
            //再次修改，原先的handler容易被系统杀…
        }
    };


    /**
     * 覆盖默认时间格式。Qookie 播放器顶栏胶囊宽度固定，12 小时制在部分 locale 下会带
     * 上午/下午前缀导致文本变宽、溢出胶囊被相邻按钮遮挡；HUD 里改用紧凑的 24 小时制。
     * 传入 null 恢复跟随系统。
     */
    @SuppressLint("SimpleDateFormat")
    public void setFormatPattern(String pattern) {
        boolean is24Hour = pattern == null && android.text.format.DateFormat.is24HourFormat(
                getContext().getApplicationContext());
        dateFormat = new SimpleDateFormat(pattern != null ? pattern : (is24Hour ? "HH:mm" : "h:mm"));
        // 立刻刷新当前显示，不必等下一次 tick（60s）
        if (!stopped && dateFormat != null) setText(dateFormat.format(System.currentTimeMillis()));
    }

    public void startTick() {
        stopped = false;
        ticker.run();
    }

    public void stopTick() {
        stopped = true;
        removeCallbacks(ticker);
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        startTick();
    }

    @Override
    protected void onDetachedFromWindow() {
        super.onDetachedFromWindow();
        stopTick();
    }


    @Override
    public void onScreenStateChanged(int screenState) {
        super.onScreenStateChanged(screenState);

        if (screenState == SCREEN_STATE_ON) startTick();
        else stopTick();
    }

    @Override
    public void onVisibilityAggregated(boolean isVisible) {
        super.onVisibilityAggregated(isVisible);

        if (isVisible) startTick();
        else stopTick();
    }


}
