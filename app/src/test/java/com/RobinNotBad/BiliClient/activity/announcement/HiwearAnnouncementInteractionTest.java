package com.RobinNotBad.BiliClient.activity.announcement;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import android.content.Context;
import android.view.MotionEvent;
import android.widget.TextView;

import androidx.test.core.app.ApplicationProvider;

import com.RobinNotBad.BiliClient.model.HiwearAnnouncement;
import com.RobinNotBad.BiliClient.util.HiwearLikeStore;

import org.junit.After;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;

/** 公告交互口径：原文地址、点赞按钮文案与点赞状态覆盖、正文缩放范围。 */
@RunWith(RobolectricTestRunner.class)
public class HiwearAnnouncementInteractionTest {

    @After
    public void tearDown() {
        HiwearLikeStore.clear();
    }

    @Test
    public void originalUrlPointsToFloorOrFallsBackToTopic() {
        HiwearAnnouncement a = new HiwearAnnouncement();
        a.topicId = 6055L;
        a.postId = 34807L;
        assertEquals("https://bbs.hiwear.net/posts/34807/", a.originalUrl());

        a.postId = 0L;
        assertEquals("https://bbs.hiwear.net/threads/6055/", a.originalUrl());

        a.topicId = 0L;
        assertEquals("", a.originalUrl());
    }

    @Test
    public void likeLabelReflectsCountAndLikedState() {
        HiwearAnnouncement a = new HiwearAnnouncement();
        a.postId = 34807L;
        a.likeCount = 0;
        a.isLiked = false;
        assertEquals("点赞", HiwearAnnouncementViews.likeLabel(a));

        a.likeCount = 3;
        assertEquals("点赞（3）", HiwearAnnouncementViews.likeLabel(a));

        a.isLiked = true;
        assertEquals("已赞（3）", HiwearAnnouncementViews.likeLabel(a));
        // 未登录时不显示账号态的「已赞」
        assertEquals("点赞（3）", HiwearAnnouncementViews.likeLabel(a, false));
    }

    @Test
    public void likeStoreOverridesStaleAnnouncementValues() {
        HiwearAnnouncement a = new HiwearAnnouncement();
        a.postId = 34807L;
        a.likeCount = 1;
        a.isLiked = false;

        HiwearLikeStore.record(34807L, true, 2);
        assertEquals("已赞（2）", HiwearAnnouncementViews.likeLabel(a));
        assertTrue(HiwearLikeStore.isLiked(34807L, false));
        assertEquals(2, HiwearLikeStore.likeCount(34807L, 1));
        // 公告对象本身不被覆盖，列表显示以 store 为准
        assertFalse(a.isLiked);

        HiwearLikeStore.clear();
        assertNull(HiwearLikeStore.get(34807L));
        assertEquals("点赞（1）", HiwearAnnouncementViews.likeLabel(a));
    }

    @Test
    public void singleFingerTouchPassesThroughToPage() {
        Context context = ApplicationProvider.getApplicationContext();
        TextView text = new TextView(context);
        text.setTextSize(12f);
        AnnouncementTextZoom zoom = new AnnouncementTextZoom(text);

        MotionEvent down = MotionEvent.obtain(0, 0, MotionEvent.ACTION_DOWN, 10f, 10f, 0);
        MotionEvent move = MotionEvent.obtain(0, 10, MotionEvent.ACTION_MOVE, 10f, 30f, 0);
        MotionEvent up = MotionEvent.obtain(0, 20, MotionEvent.ACTION_UP, 10f, 30f, 0);
        assertFalse(zoom.onTouchEvent(down));
        assertFalse(zoom.onTouchEvent(move));
        assertFalse(zoom.onTouchEvent(up));
        assertEquals(1f, zoom.scale(), 0f);
        assertFalse(zoom.isConsuming());
    }

    @Test
    public void pinchZoomResizesTextAndConsumesOnlyDuringGesture() {
        Context context = ApplicationProvider.getApplicationContext();
        TextView text = new TextView(context);
        text.setTextSize(12f);
        float baseSize = text.getTextSize();
        AnnouncementTextZoom zoom = new AnnouncementTextZoom(text);

        // 单指按下放行，按钮/列表才能工作
        assertFalse(zoom.onTouchEvent(single(MotionEvent.ACTION_DOWN, 100f, 100f)));
        // 第二指落下：进入缩放，页面收到 CANCEL 后由缩放接管
        assertTrue(zoom.onTouchEvent(twoPointers(
                MotionEvent.ACTION_POINTER_DOWN | (1 << MotionEvent.ACTION_POINTER_INDEX_SHIFT),
                100f, 90f, 100f, 110f, 10)));
        assertTrue(zoom.isConsuming());
        // 张开两指 -> 文字放大（不依赖系统 27mm 最小跨度，手表小屏也能触发）
        assertTrue(zoom.onTouchEvent(twoPointers(MotionEvent.ACTION_MOVE, 100f, 20f,
                100f, 180f, 20)));
        assertTrue(zoom.scale() > 1f);
        assertTrue(text.getTextSize() > baseSize);

        // 收尾事件被吃掉后，下一轮单指点击重新放行
        assertTrue(zoom.onTouchEvent(single(MotionEvent.ACTION_UP, 100f, 100f)));
        assertFalse(zoom.isConsuming());
        assertFalse(zoom.onTouchEvent(single(MotionEvent.ACTION_DOWN, 10f, 10f)));
    }

    @Test
    public void zoomButtonsStepAndClamp() {
        Context context = ApplicationProvider.getApplicationContext();
        TextView text = new TextView(context);
        text.setTextSize(12f);
        AnnouncementTextZoom zoom = new AnnouncementTextZoom(text);

        float before = text.getTextSize();
        zoom.zoomIn();
        assertEquals(1.1f, zoom.scale(), 0.001f);
        assertTrue(text.getTextSize() > before);
        zoom.zoomOut();
        assertEquals(1f, zoom.scale(), 0.001f);

        for (int i = 0; i < 50; i++) zoom.zoomOut();
        assertEquals(AnnouncementTextZoom.MIN_SCALE, zoom.scale(), 0f);
        for (int i = 0; i < 50; i++) zoom.zoomIn();
        assertEquals(AnnouncementTextZoom.MAX_SCALE, zoom.scale(), 0f);

        zoom.reset();
        assertEquals(1f, zoom.scale(), 0f);
    }

    private static MotionEvent single(int action, float x, float y) {
        return MotionEvent.obtain(0, 0, action, x, y, 0);
    }

    private static MotionEvent twoPointers(int action, float x0, float y0, float x1, float y1,
                                           int eventTime) {
        MotionEvent.PointerProperties[] props = new MotionEvent.PointerProperties[2];
        for (int i = 0; i < 2; i++) {
            props[i] = new MotionEvent.PointerProperties();
            props[i].id = i;
            props[i].toolType = MotionEvent.TOOL_TYPE_FINGER;
        }
        MotionEvent.PointerCoords[] coords = new MotionEvent.PointerCoords[2];
        coords[0] = new MotionEvent.PointerCoords();
        coords[0].x = x0;
        coords[0].y = y0;
        coords[0].pressure = 1f;
        coords[0].size = 1f;
        coords[1] = new MotionEvent.PointerCoords();
        coords[1].x = x1;
        coords[1].y = y1;
        coords[1].pressure = 1f;
        coords[1].size = 1f;
        return MotionEvent.obtain(0, eventTime, action, 2, props, coords, 0, 0,
                1f, 1f, 0, 0, 0, 0);
    }

    @Test
    public void zoomScaleIsClampedToAllowedRange() {
        assertEquals(AnnouncementTextZoom.MIN_SCALE, AnnouncementTextZoom.clamp(0.1f), 0f);
        assertEquals(AnnouncementTextZoom.MAX_SCALE, AnnouncementTextZoom.clamp(10f), 0f);
        assertEquals(1.5f, AnnouncementTextZoom.clamp(1.5f), 0f);
        assertEquals(1f, AnnouncementTextZoom.clamp(Float.NaN), 0f);
    }
}
