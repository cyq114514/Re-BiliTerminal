package com.RobinNotBad.BiliClient.activity;

import static org.junit.Assert.assertTrue;

import android.app.Application;
import android.content.Context;
import android.content.Intent;
import android.view.InputDevice;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.ScrollView;

import androidx.test.core.app.ApplicationProvider;

import com.RobinNotBad.BiliClient.BiliTerminal;
import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.util.SharedPreferencesUtil;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

/**
 * 实机反馈「复制页表冠失效」：正文多行 EditText 持焦时，表冠仍应滚动外层页面，
 * 且不能把焦点从正在编辑的文本框抢走。
 */
@RunWith(RobolectricTestRunner.class)
@Config(application = Application.class, qualifiers = "w320dp-h470dp-mdpi")
public class CopyTextRotaryTest {

    private Context previousContext;
    private android.content.SharedPreferences previousPrefs;

    @Before
    public void setup() {
        previousContext = BiliTerminal.context;
        previousPrefs = SharedPreferencesUtil.sharedPreferences;
        Context app = ApplicationProvider.getApplicationContext();
        BiliTerminal.context = app;
        android.content.SharedPreferences prefs = app.getSharedPreferences("copy_rotary", Context.MODE_PRIVATE);
        prefs.edit().clear().commit();
        SharedPreferencesUtil.sharedPreferences = prefs;
    }

    @After
    public void restore() {
        SharedPreferencesUtil.sharedPreferences = previousPrefs;
        BiliTerminal.context = previousContext;
    }

    @Test
    public void multilineContentEditorFocusedStillScrollsPageWithCrown() {
        StringBuilder text = new StringBuilder();
        for (int i = 0; i < 240; i++) text.append("第").append(i).append("行复制内容，用于测试表冠滚动。\n");
        Intent intent = new Intent(ApplicationProvider.getApplicationContext(), CopyTextActivity.class);
        intent.putExtra("content", text.toString());
        try (var controller = Robolectric.buildActivity(CopyTextActivity.class, intent).setup()) {
            CopyTextActivity activity = controller.get();
            EditText content = activity.findViewById(R.id.content);
            ScrollView page = findAncestorScroll(content);
            int[] size = {320, 470};
            View decor = activity.getWindow().getDecorView();
            decor.measure(View.MeasureSpec.makeMeasureSpec(size[0], View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(size[1], View.MeasureSpec.EXACTLY));
            decor.layout(0, 0, size[0], size[1]);
            assertTrue("夹具需要可滚动页面", page.canScrollVertically(1));
            assertTrue("复制页正文输入框应能获得焦点", content.requestFocus());
            int before = page.getScrollY();
            MotionEvent down = crownEvent(-1f);
            boolean consumed = activity.dispatchGenericMotionEvent(down);
            down.recycle();
            assertTrue(consumed);
            assertTrue("表冠应滚动外层页面：" + before + " -> " + page.getScrollY(),
                    page.getScrollY() > before);
            assertTrue("滚动时不能抢走正文输入框焦点", content.isFocused());
        }
    }

    private static ScrollView findAncestorScroll(View view) {
        ViewGroup parent = (ViewGroup) view.getParent();
        while (parent != null) {
            if (parent instanceof ScrollView) return (ScrollView) parent;
            parent = parent.getParent() instanceof ViewGroup ? (ViewGroup) parent.getParent() : null;
        }
        throw new AssertionError("未找到复制页外层 ScrollView");
    }

    private static MotionEvent crownEvent(float axis) {
        MotionEvent.PointerProperties props = new MotionEvent.PointerProperties();
        props.id = 0;
        props.toolType = MotionEvent.TOOL_TYPE_UNKNOWN;
        MotionEvent.PointerCoords coords = new MotionEvent.PointerCoords();
        coords.setAxisValue(MotionEvent.AXIS_SCROLL, axis);
        MotionEvent ev = MotionEvent.obtain(0L, 0L, MotionEvent.ACTION_SCROLL,
                1, new MotionEvent.PointerProperties[]{props},
                new MotionEvent.PointerCoords[]{coords}, 0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_ROTARY_ENCODER, 0);
        return ev;
    }
}
