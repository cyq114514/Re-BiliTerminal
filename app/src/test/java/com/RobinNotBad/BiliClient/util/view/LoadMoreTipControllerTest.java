package com.RobinNotBad.BiliClient.util.view;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import android.app.Application;
import android.content.Context;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.TextView;

import androidx.appcompat.view.ContextThemeWrapper;
import androidx.test.core.app.ApplicationProvider;

import com.RobinNotBad.BiliClient.R;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.util.concurrent.atomic.AtomicInteger;

/** 控制器 + 三个列表布局的接线单测（Robolectric 真实 inflate）。 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33, application = Application.class)
public class LoadMoreTipControllerTest {

    private static Context themed() {
        return new ContextThemeWrapper(ApplicationProvider.getApplicationContext(), R.style.Theme_BiliClient);
    }

    private static TextView tipFrom(int layoutRes) {
        View root = LayoutInflater.from(themed()).inflate(layoutRes, null);
        View tip = root.findViewById(R.id.loadMoreTip);
        assertTrue("布局缺少 loadMoreTip: " + layoutRes, tip instanceof TextView);
        return (TextView) tip;
    }

    @Test
    public void allListLayoutsContainBottomTipNode() {
        for (int layout : new int[]{R.layout.activity_simple_refresh, R.layout.activity_simple_main_refresh,
                R.layout.fragment_simple_refresh}) {
            TextView tip = tipFrom(layout);
            assertEquals(View.GONE, tip.getVisibility());
            assertEquals("", tip.getText().toString());
        }
    }

    @Test
    public void rendersLoadingErrorEndAndHidesOnRetry() {
        TextView tip = tipFrom(R.layout.activity_simple_refresh);
        AtomicInteger retries = new AtomicInteger();
        LoadMoreTipController controller = new LoadMoreTipController(tip, retries::incrementAndGet);

        controller.render(LoadMoreTipPolicy.State.LOADING);
        assertEquals(View.VISIBLE, tip.getVisibility());
        assertEquals("正在加载…", tip.getText().toString());
        assertFalse(tip.isClickable());
        assertTrue(tip.performClick() == false);
        assertEquals(0, retries.get());

        controller.render(LoadMoreTipPolicy.State.ERROR);
        assertEquals(View.VISIBLE, tip.getVisibility());
        assertEquals("加载失败，点击重试", tip.getText().toString());
        assertTrue(tip.isClickable());
        assertTrue(tip.performClick());
        assertEquals(1, retries.get());

        controller.render(LoadMoreTipPolicy.State.END);
        assertEquals(View.VISIBLE, tip.getVisibility());
        assertEquals("没有更多了", tip.getText().toString());
        assertFalse(tip.isClickable());

        controller.render(LoadMoreTipPolicy.State.HIDDEN);
        assertEquals(View.GONE, tip.getVisibility());
        assertEquals("", tip.getText().toString());

        controller.render(LoadMoreTipPolicy.State.EMPTY);
        assertEquals(View.GONE, tip.getVisibility());
        assertEquals(LoadMoreTipPolicy.State.EMPTY, controller.getState());
    }

    @Test
    public void releaseDetachesRetryClick() {
        TextView tip = tipFrom(R.layout.fragment_simple_refresh);
        AtomicInteger retries = new AtomicInteger();
        LoadMoreTipController controller = new LoadMoreTipController(tip, retries::incrementAndGet);
        controller.render(LoadMoreTipPolicy.State.ERROR);
        controller.release();
        assertFalse(tip.isClickable());
        assertFalse(tip.performClick());
        assertEquals(0, retries.get());
    }
}