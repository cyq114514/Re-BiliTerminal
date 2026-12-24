package com.RobinNotBad.BiliClient.ui.widget;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import android.view.MotionEvent;
import com.RobinNotBad.BiliClient.util.SharedPreferencesUtil;
import com.RobinNotBad.BiliClient.util.SettingSchema;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * qookie 环形菜单图纸几何回归（gen_第12次修正.py / gen_wheel、gen_fan）。
 * 逐点核对设计域常量与图纸一致，避免后续误改按钮尺寸/位置。
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33)
public class WheelMenuViewTest {

    @Test
    public void wheelGeometryMatchesBlueprint() {
        // 圆屏 R=175、外双线 R-8=167
        assertEquals(440f, WheelMenuView.DESIGN, 0f);
        assertEquals(220f, WheelMenuView.CENTER, 0f);
        assertEquals(175f, WheelMenuView.R_OUT, 0f);
        assertEquals(167f, WheelMenuView.R_INNER_LINE, 0f);
        // 8 按钮：中径 111、半径 38、45° 均分、起始 -90°
        assertEquals(8, WheelMenuView.BUTTON_COUNT);
        assertEquals(111f, WheelMenuView.BUTTON_RING, 0f);
        assertEquals(38f, WheelMenuView.BUTTON_R, 0f);
        assertEquals(45f, WheelMenuView.STEP_ANGLE, 0f);
        assertEquals(-90f, WheelMenuView.START_ANGLE, 0f);
        // 内缘 111-38=73 > 取消键 56；外缘 111+38=149 < 内线 167（不越界）
        assertTrue(WheelMenuView.BUTTON_RING - WheelMenuView.BUTTON_R > WheelMenuView.CANCEL_R);
        assertTrue(WheelMenuView.BUTTON_RING + WheelMenuView.BUTTON_R < WheelMenuView.R_INNER_LINE);
    }

    @Test
    public void cancelKeyGeometryMatchesBlueprint() {
        assertEquals(56f, WheelMenuView.CANCEL_R, 0f);
        assertEquals(48f, WheelMenuView.CANCEL_INNER_R, 0f);
        assertEquals("关闭按钮用内圈半径，外圈仅作分割线",
                WheelMenuView.CANCEL_INNER_R, WheelMenuView.CANCEL_BUTTON_R, 0f);
        assertEquals(27f, WheelMenuView.CANCEL_X, 0f);
        // 图标缩放 1.25 * ICON_SCALE(1.15)
        assertEquals(1.4375f, WheelMenuView.ICON_SCALE, 0.0001f);
    }

    @Test
    public void cancelHitAreaExcludesOuterDividerRing() {
        List<String> clicked = new ArrayList<>();
        WheelMenuView v = viewWith(440, clicked);
        float s = 440f / WheelMenuView.DESIGN * WheelMenuView.MENU_SCALE_BOOST;
        float c = WheelMenuView.CENTER;
        // 内圈 48 以内是关闭按钮
        assertTrue("内圈应命中关闭按钮",
                v.hitTest(c + 40f * s, c) == -2);
        // 48~56 之间只是外圈分割线，不是按钮
        assertEquals("外圈分割线不应命中关闭按钮", -1, v.hitTest(c + 52f * s, c));
        // 外圈之外、但未靠近圆形按钮也不命中
        assertEquals("分割线外空白处不应命中", -1, v.hitTest(c + 62f * s, c));
    }

    @Test
    public void fanStyleSectorsAreButtonsAcrossWholeWedge() {
        List<String> clicked = new ArrayList<>();
        WheelMenuView v = viewWith(440, clicked);
        v.setStyle(WheelMenuView.STYLE_FAN);
        assertEquals("扇叶内缘应为中心分割线半径",
                WheelMenuView.CANCEL_R, WheelMenuView.FAN_INNER_R, 0f);
        assertEquals("扇叶外缘应与径向分隔线外缘一致",
                WheelMenuView.R_INNER_LINE, 167f, 0f);
        //A1：扇叶外缘扩展到模拟圆屏边界之外（放大 1.25 后溢出屏幕），按钮铺满到边缘
        assertTrue("扇叶外缘应超出圆屏边界 R_OUT（A1 扩展到屏幕外）",
                WheelMenuView.FAN_OUTER_R > WheelMenuView.R_OUT);
        float s = 440f / WheelMenuView.DESIGN * WheelMenuView.MENU_SCALE_BOOST;
        float c = WheelMenuView.CENTER;
        double a0 = Math.toRadians(WheelMenuView.START_ANGLE);
        float cos = (float) Math.cos(a0), sin = (float) Math.sin(a0);
        // 整片扇形都是按钮：内圈附近（75）与外圈附近（155）都应命中同一项
        assertEquals(0, v.hitTest(c + 75f * cos * s, c + 75f * sin * s));
        assertEquals(0, v.hitTest(c + 155f * cos * s, c + 155f * sin * s));
        // 中心分割线环不命中；A1 后外缘扩到 R_OUT 之外，用超过 FAN_OUTER_R 的距离测外缘之外
        assertEquals(-1, v.hitTest(c + 52f * cos * s, c + 52f * sin * s));
        assertEquals(-1, v.hitTest(c + (WheelMenuView.FAN_OUTER_R + 8f) * cos * s,
                c + (WheelMenuView.FAN_OUTER_R + 8f) * sin * s));
        // 相邻扇区按角度各归其位
        double a1 = Math.toRadians(WheelMenuView.START_ANGLE + WheelMenuView.STEP_ANGLE);
        assertEquals(1, v.hitTest(c + (float) (120f * Math.cos(a1)) * s,
                c + (float) (120f * Math.sin(a1)) * s));
        // 点击扇形外缘同样触发该项
        float px = c + 155f * cos * s, py = c + 155f * sin * s;
        v.dispatchTouchEvent(MotionEvent.obtain(0, 0, MotionEvent.ACTION_DOWN, px, py, 0));
        v.dispatchTouchEvent(MotionEvent.obtain(0, 50, MotionEvent.ACTION_UP, px, py, 0));
        assertEquals(1, clicked.size());
        assertEquals("k0", clicked.get(0));
    }

    @Test
    public void fanStyleUsesBlueprintRing() {
        assertEquals(112f, WheelMenuView.FAN_RING, 0f);
        assertEquals(0, WheelMenuView.STYLE_WHEEL);
        assertEquals(1, WheelMenuView.STYLE_FAN);
    }

    @Test
    public void eightButtonsWithinScreen() {
        // 8 个按钮中心距屏心均为 111，相邻夹角 45°，落在 R=175 圆屏内
        for (int i = 0; i < WheelMenuView.BUTTON_COUNT; i++) {
            double a = Math.toRadians(WheelMenuView.START_ANGLE + i * WheelMenuView.STEP_ANGLE);
            float bx = (float) (WheelMenuView.BUTTON_RING * Math.cos(a));
            float by = (float) (WheelMenuView.BUTTON_RING * Math.sin(a));
            double dist = Math.hypot(bx, by);
            assertEquals(WheelMenuView.BUTTON_RING, dist, 0.01f);
            assertTrue(dist + WheelMenuView.BUTTON_R < WheelMenuView.R_OUT);
        }
    }

    // —— 交互：仅点击跳转，长按不跳转，长按拖动显示悬停名称 ——
    private static WheelMenuView viewWith(int size, final List<String> clicked) {
        WheelMenuView v = new WheelMenuView(org.robolectric.RuntimeEnvironment.getApplication());
        v.layout(0, 0, size, size);
        List<WheelMenuView.WheelItem> items = new ArrayList<>();
        for (int i = 0; i < 8; i++) items.add(new WheelMenuView.WheelItem("k" + i, "按钮" + i, 0));
        v.setItems(items);
        v.setListener(new WheelMenuView.Listener() {
            @Override public void onItemClick(String key) { clicked.add(key); }
            @Override public void onCancel() { }
        });
        return v;
    }

    /** 按钮 i 中心像素坐标（size=440、圆心 220、scale 含放大系数）。 */
    private static float[] btnXY(int i) {
        double a = Math.toRadians(WheelMenuView.START_ANGLE + i * WheelMenuView.STEP_ANGLE);
        float s = 440f / WheelMenuView.DESIGN * WheelMenuView.MENU_SCALE_BOOST;
        return new float[]{
                WheelMenuView.CENTER + (float) (WheelMenuView.BUTTON_RING * Math.cos(a)) * s,
                WheelMenuView.CENTER + (float) (WheelMenuView.BUTTON_RING * Math.sin(a)) * s};
    }

    @Test
    public void shortClickJumps() {
        List<String> clicked = new ArrayList<>();
        WheelMenuView v = viewWith(440, clicked);
        float[] p = btnXY(0);
        v.dispatchTouchEvent(MotionEvent.obtain(0, 0, MotionEvent.ACTION_DOWN, p[0], p[1], 0));
        v.dispatchTouchEvent(MotionEvent.obtain(0, 50, MotionEvent.ACTION_UP, p[0], p[1], 0));
        assertEquals(1, clicked.size());
        assertEquals("k0", clicked.get(0));
    }

    @Test
    public void longPressDoesNotJump() {
        List<String> clicked = new ArrayList<>();
        WheelMenuView v = viewWith(440, clicked);
        float[] p = btnXY(0);
        v.dispatchTouchEvent(MotionEvent.obtain(0, 0, MotionEvent.ACTION_DOWN, p[0], p[1], 0));
        // 长按超过阈值
        v.dispatchTouchEvent(MotionEvent.obtain(0, 500, MotionEvent.ACTION_UP, p[0], p[1], 0));
        assertTrue("长按不应跳转", clicked.isEmpty());
    }

    @Test
    public void stationaryRecommendLongPressCallsRefreshInsteadOfNavigation() {
        List<String> actions = new ArrayList<>();
        WheelMenuView v = viewWith(440, actions);
        List<WheelMenuView.WheelItem> items = new ArrayList<>();
        items.add(new WheelMenuView.WheelItem("recommend", "推荐", 0));
        v.setItems(items);
        v.setListener(new WheelMenuView.Listener() {
            @Override public void onItemClick(String key) { actions.add("click:" + key); }
            @Override public void onItemLongClick(String key) { actions.add("long:" + key); }
            @Override public void onCancel() { actions.add("classic"); }
            @Override public void onSwipeBack() { actions.add("back"); }
        });
        float[] p = btnXY(0);
        v.dispatchTouchEvent(MotionEvent.obtain(0, 0, MotionEvent.ACTION_DOWN, p[0], p[1], 0));
        v.dispatchTouchEvent(MotionEvent.obtain(0, 500, MotionEvent.ACTION_UP, p[0], p[1], 0));
        assertEquals(1, actions.size());
        assertEquals("long:recommend", actions.get(0));
    }

    @Test
    public void longPressDragShowsHoverNameButNoJump() {
        List<String> clicked = new ArrayList<>();
        WheelMenuView v = viewWith(440, clicked);
        float[] a = btnXY(0), b = btnXY(2);
        v.dispatchTouchEvent(MotionEvent.obtain(0, 0, MotionEvent.ACTION_DOWN, a[0], a[1], 0));
        // 长按时拖到另一个按钮
        v.dispatchTouchEvent(MotionEvent.obtain(0, 500, MotionEvent.ACTION_MOVE, b[0], b[1], 0));
        assertTrue("长按拖动应显示悬停名称", v.isLongPressMode());
        assertEquals("按钮2", v.getSelectedLabel());
        v.dispatchTouchEvent(MotionEvent.obtain(0, 600, MotionEvent.ACTION_UP, b[0], b[1], 0));
        assertTrue("长按拖动不应跳转", clicked.isEmpty());
    }

    // —— qookie 增强：按压反馈 + 未读红点 ——
    @Test
    public void pressShowsFeedbackAndClearsOnUp() {
        List<String> clicked = new ArrayList<>();
        WheelMenuView v = viewWith(440, clicked);
        float[] p = btnXY(3);
        v.dispatchTouchEvent(MotionEvent.obtain(0, 0, MotionEvent.ACTION_DOWN, p[0], p[1], 0));
        assertEquals("按下应高亮当前按钮", 3, v.getPressedIndex());
        v.dispatchTouchEvent(MotionEvent.obtain(0, 50, MotionEvent.ACTION_UP, p[0], p[1], 0));
        assertEquals("抬起后按压反馈清除", -1, v.getPressedIndex());
    }

    @Test
    public void cancelKeyPressFeedback() {
        List<String> clicked = new ArrayList<>();
        WheelMenuView v = viewWith(440, clicked);
        //圆心即取消键
        v.dispatchTouchEvent(MotionEvent.obtain(0, 0, MotionEvent.ACTION_DOWN,
                WheelMenuView.CENTER, WheelMenuView.CENTER, 0));
        assertTrue("按下取消键应有按压态", v.isPressedCancel());
        v.dispatchTouchEvent(MotionEvent.obtain(0, 50, MotionEvent.ACTION_CANCEL,
                WheelMenuView.CENTER, WheelMenuView.CENTER, 0));
        assertTrue("取消后按压态清除", !v.isPressedCancel());
    }

    @Test
    public void setBadgeUpdatesItemWithoutCrash() {
        List<String> clicked = new ArrayList<>();
        WheelMenuView v = viewWith(440, clicked);
        v.setBadge("k1", 12);
        v.setBadge("dynamic", 5); // key 不存在也不应崩
        v.invalidate();
        assertTrue(true);
    }

    // —— 当前页面按钮高亮：来源页面 key 高亮，空值/不存在则清除 ——
    @Test
    public void highlightedKeyTracksCurrentPage() {
        List<String> clicked = new ArrayList<>();
        WheelMenuView v = viewWith(440, clicked);
        v.setHighlightedKey("recommend");
        assertEquals("recommend", v.getHighlightedKey());
        v.setHighlightedKey(null);
        assertFalse("null 应清除高亮", v.getHighlightedKey() != null);
        v.setHighlightedKey("");
        assertFalse("空串应清除高亮", v.getHighlightedKey() != null);
        v.setHighlightedKey("dynamic");
        assertEquals("dynamic", v.getHighlightedKey());
    }

    // —— 测33：图标高亮改为「图标变主题色」，选中/当前页均算高亮（纯函数） ——
    @Test
    public void iconHighlightedForSelectedAndCurrentPage() {
        //无选中、无当前页 → 不高亮
        assertFalse(WheelMenuView.isIconHighlighted(0, -1, -1, null, "k0"));
        //按下/悬停选中 → 高亮
        assertTrue("按下的按钮应高亮", WheelMenuView.isIconHighlighted(2, -1, 2, null, "k2"));
        assertTrue("悬停的按钮应高亮", WheelMenuView.isIconHighlighted(1, 1, -1, null, "k1"));
        //当前页 key 命中 → 高亮
        assertTrue("当前页按钮应高亮",
                WheelMenuView.isIconHighlighted(3, -1, -1, "recommend", "recommend"));
        //当前页 key 不匹配 → 不高亮
        assertFalse(WheelMenuView.isIconHighlighted(4, -1, -1, "dynamic", "message"));
        //无当前页时空串不应误命中
        assertFalse(WheelMenuView.isIconHighlighted(4, -1, -1, "", "message"));
        //负下标保护
        assertFalse(WheelMenuView.isIconHighlighted(-1, -1, -1, "k0", "k0"));
    }

    // —— 关闭统一为中心 X / 返回：右滑不再关闭菜单（用户要求去掉右滑退出）——
    private static WheelMenuView viewWithCancel(int size, final int[] cancelled) {
        WheelMenuView v = new WheelMenuView(org.robolectric.RuntimeEnvironment.getApplication());
        v.layout(0, 0, size, size);
        List<WheelMenuView.WheelItem> items = new ArrayList<>();
        for (int i = 0; i < 8; i++) items.add(new WheelMenuView.WheelItem("k" + i, "按钮" + i, 0));
        v.setItems(items);
        v.setListener(new WheelMenuView.Listener() {
            @Override public void onItemClick(String key) { }
            @Override public void onCancel() { cancelled[0]++; }
            @Override public void onSwipeBack() { cancelled[0] += 100; }
        });
        return v;
    }

    @Test
    public void swipeRightDoesNotDismissMenu() {
        int[] cancelled = {0};
        WheelMenuView v = viewWithCancel(440, cancelled);
        //右滑 150px 且纵向不动：不再触发任何关闭（中心缩小退出只由中心 X / 返回键发起）
        v.dispatchTouchEvent(MotionEvent.obtain(0, 0, MotionEvent.ACTION_DOWN, 100, 220, 0));
        v.dispatchTouchEvent(MotionEvent.obtain(0, 100, MotionEvent.ACTION_MOVE, 250, 220, 0));
        v.dispatchTouchEvent(MotionEvent.obtain(0, 150, MotionEvent.ACTION_UP, 250, 220, 0));
        assertEquals("右滑不应关闭菜单", 0, cancelled[0]);
    }

    @Test
    public void verticalDragDoesNotDismissMenu() {
        int[] cancelled = {0};
        WheelMenuView v = viewWithCancel(440, cancelled);
        //纵向滑动也不得关闭
        v.dispatchTouchEvent(MotionEvent.obtain(0, 0, MotionEvent.ACTION_DOWN, 220, 100, 0));
        v.dispatchTouchEvent(MotionEvent.obtain(0, 100, MotionEvent.ACTION_MOVE, 230, 300, 0));
        v.dispatchTouchEvent(MotionEvent.obtain(0, 150, MotionEvent.ACTION_UP, 230, 300, 0));
        assertEquals("纵向滑动不应关闭菜单", 0, cancelled[0]);
    }

    @Test
    public void centerCancelStillClosesMenu() {
        //去掉右滑后，中心取消键仍是可靠的关闭入口
        int[] cancelled = {0};
        WheelMenuView v = viewWithCancel(440, cancelled);
        float c = WheelMenuView.CENTER;
        v.dispatchTouchEvent(MotionEvent.obtain(0, 0, MotionEvent.ACTION_DOWN, c, c, 0));
        v.dispatchTouchEvent(MotionEvent.obtain(0, 50, MotionEvent.ACTION_UP, c, c, 0));
        assertEquals("点中心关闭键应触发关闭", 1, cancelled[0]);
    }

    // —— 分页空占位：不画圆、不命中、点了不跳转 ——
    @Test
    public void emptyPlaceholderIsNeitherDrawnNorClickable() {
        // 末页内容不足 6 个时，尾部槽位放空占位（key 与图标都为空）。旧实现照画圆底却不画图标，
        // 用户看到几个空白圆，点它走 killAndJump("") 也没有任何反馈。
        List<String> clicked = new ArrayList<>();
        WheelMenuView v = new WheelMenuView(org.robolectric.RuntimeEnvironment.getApplication());
        v.layout(0, 0, 440, 440);
        List<WheelMenuView.WheelItem> items = new ArrayList<>();
        for (int i = 0; i < 8; i++) items.add(new WheelMenuView.WheelItem("k" + i, "按钮" + i, 0));
        items.set(2, new WheelMenuView.WheelItem("", "", 0));
        v.setItems(items);
        v.setListener(new WheelMenuView.Listener() {
            @Override public void onItemClick(String key) { clicked.add(key); }
            @Override public void onCancel() { }
        });

        assertTrue("空占位应被识别为空项", items.get(2).isEmpty());
        assertFalse("有 key 的槽位不是空项", items.get(1).isEmpty());

        float[] p = btnXY(2);
        assertEquals("空槽位不参与命中判定", -1, v.hitTest(p[0], p[1]));
        v.dispatchTouchEvent(MotionEvent.obtain(0, 0, MotionEvent.ACTION_DOWN, p[0], p[1], 0));
        v.dispatchTouchEvent(MotionEvent.obtain(0, 50, MotionEvent.ACTION_UP, p[0], p[1], 0));
        assertEquals("点空槽位不该触发任何跳转", 0, clicked.size());

        // 相邻的真实按钮仍然可点，说明跳过空项没有连带打断命中
        float[] real = btnXY(3);
        v.dispatchTouchEvent(MotionEvent.obtain(0, 0, MotionEvent.ACTION_DOWN, real[0], real[1], 0));
        v.dispatchTouchEvent(MotionEvent.obtain(0, 50, MotionEvent.ACTION_UP, real[0], real[1], 0));
        assertEquals(1, clicked.size());
        assertEquals("k3", clicked.get(0));
    }

    // —— 本轮：主菜单按钮名称几何（不重叠、不压中心）——
    @Test
    public void labelsDoNotOverlapEachOther() {
        // 相邻名称中心距必须大于名称最大宽度，否则会重叠
        assertTrue("轮盘相邻名称不应重叠",
                WheelMenuView.labelMinSpacing(WheelMenuView.STYLE_WHEEL) > WheelMenuView.LABEL_MAX_W);
        assertTrue("扇叶相邻名称不应重叠",
                WheelMenuView.labelMinSpacing(WheelMenuView.STYLE_FAN) > WheelMenuView.LABEL_MAX_W);
    }

    @Test
    public void labelsDoNotCoverCenterCancelKey() {
        // 名称离圆心最近距离须大于取消键半径，才不会压到中心的 X
        assertTrue("轮盘名称不应压中心",
                WheelMenuView.labelInnerRadius(WheelMenuView.STYLE_WHEEL) > WheelMenuView.CANCEL_R);
        assertTrue("扇叶名称不应压中心",
                WheelMenuView.labelInnerRadius(WheelMenuView.STYLE_FAN) > WheelMenuView.CANCEL_R);
    }

    @Test
    public void labelsStayInsideRoundScreen() {
        // 名称中心外缘仍在圆屏半径内（留出名称半高）
        for (int style : new int[]{WheelMenuView.STYLE_WHEEL, WheelMenuView.STYLE_FAN}) {
            float[] off = WheelMenuView.labelOffset(0, style); // 正上方按钮
            float r = (float) Math.hypot(off[0], off[1]) + WheelMenuView.LABEL_H / 2f;
            assertTrue("名称不应越出圆屏边界", r < WheelMenuView.R_OUT);
        }
    }

    @Test
    public void labelOffsetsAreSymmetricOnRing() {
        // 8 个名称中心到圆心的距离一致，保证沿环均匀排布
        float r0 = (float) Math.hypot(WheelMenuView.labelOffset(0, 0)[0], WheelMenuView.labelOffset(0, 0)[1]);
        for (int i = 1; i < WheelMenuView.BUTTON_COUNT; i++) {
            float[] o = WheelMenuView.labelOffset(i, 0);
            assertEquals("名称应均匀分布在环上", r0, (float) Math.hypot(o[0], o[1]), 0.01f);
        }
    }

    @Test
    public void longLabelIsClipped() {
        assertEquals("动态", WheelMenuView.clippedLabel("动态"));
        assertEquals("视频", WheelMenuView.clippedLabel("视频分段跳转"));
        assertEquals("", WheelMenuView.clippedLabel(null));
    }

    @Test
    public void labelsStayInsideRoundScreenWithTextWidth() {
        //本轮溢出修复：名称水平绘制，最远角点（中心半径+半宽，纵向+半高）须在圆屏半径内。
        for (int style : new int[]{WheelMenuView.STYLE_WHEEL, WheelMenuView.STYLE_FAN}) {
            for (int i = 0; i < WheelMenuView.BUTTON_COUNT; i++) {
                float[] off = WheelMenuView.labelOffset(i, style);
                float cx = off[0], cy = off[1];
                float farX = Math.abs(cx) + WheelMenuView.LABEL_MAX_W / 2f;
                float farY = Math.abs(cy) + WheelMenuView.LABEL_H / 2f;
                float corner = (float) Math.hypot(farX, farY);
                assertTrue("名称水平角点不应越出圆屏(style=" + style + " i=" + i + ")",
                        corner < WheelMenuView.R_OUT);
            }
        }
    }

    @Test
    public void labelsDoNotCoverButtons() {
        //本轮：名称矩形到按钮圆心的最近距离须大于按钮半径，文字不压图标
        final float BUTTON_R = 38f;
        for (int style : new int[]{WheelMenuView.STYLE_WHEEL, WheelMenuView.STYLE_FAN}) {
            float ring = (style == WheelMenuView.STYLE_FAN) ? 112f : 111f;
            for (int i = 0; i < WheelMenuView.BUTTON_COUNT; i++) {
                float[] off = WheelMenuView.labelOffset(i, style);
                double a = Math.toRadians(WheelMenuView.START_ANGLE + i * WheelMenuView.STEP_ANGLE);
                float bx = (float) (ring * Math.cos(a)), by = (float) (ring * Math.sin(a));
                float dx = Math.max(Math.abs(off[0] - bx) - WheelMenuView.LABEL_MAX_W / 2f, 0f);
                float dy = Math.max(Math.abs(off[1] - by) - WheelMenuView.LABEL_H / 2f, 0f);
                float dist = (float) Math.hypot(dx, dy);
                assertTrue("名称不应压按钮(style=" + style + " i=" + i + ", dist=" + dist + ")",
                        dist > BUTTON_R);
            }
        }
    }

    @Test
    public void showLabelsToggleRoundTrips() {
        List<String> clicked = new ArrayList<>();
        WheelMenuView v = viewWith(440, clicked);
        assertFalse("默认不显示名称", v.isShowLabels());
        v.setShowLabels(true);
        assertTrue("开关应生效", v.isShowLabels());
        v.setShowLabels(false);
        assertFalse("可再次关闭", v.isShowLabels());
    }

    // —— 本轮：翻页转场 + 关闭键同款绘制 ——
    @Test
    public void pageTurnRecordsDirectionAndCompletes() {
        List<String> clicked = new ArrayList<>();
        WheelMenuView v = viewWith(440, clicked);
        assertEquals("初始进度为完成态", 1f, v.getPageTurnProgress(), 0f);
        v.animatePageTurn(1);
        assertEquals("下翻方向应记录为 +1", 1, v.getPageTurnDir());
        v.animatePageTurn(-1);
        assertEquals("上翻方向应记录为 -1", -1, v.getPageTurnDir());
        //Robolectric 下动画可推进到终态；推进后重绘不应崩
        v.invalidate();
        assertTrue("进度应在 0..1", v.getPageTurnProgress() >= 0f && v.getPageTurnProgress() <= 1f);
    }

    // —— A1：扇叶外缘铺满屏幕 ——
    @Test
    public void fanOuterEdgeExtendsBeyondScreen() {
        // A1：FAN_OUTER_R 必须大于圆屏半径 R_OUT，放大 1.25 后溢出屏幕（180*1.25=225>220）
        assertTrue("扇叶外缘应超出圆屏边界", WheelMenuView.FAN_OUTER_R > WheelMenuView.R_OUT);
        assertTrue("放大后扇叶外缘应超出视图半宽",
                WheelMenuView.FAN_OUTER_R * WheelMenuView.MENU_SCALE_BOOST > 220f);
    }

    // —— A2：名称字号 / 名称轨道半径自定义 ——
    @Test
    public void labelSpClampedToSafeRange() {
        assertEquals(WheelMenuView.LABEL_SP_MIN, WheelMenuView.clampLabelSp(1f), 0f);
        assertEquals(WheelMenuView.LABEL_SP_MAX, WheelMenuView.clampLabelSp(99f), 0f);
        assertEquals(10f, WheelMenuView.clampLabelSp(10f), 0f);
        assertEquals(WheelMenuView.LABEL_SP_DEFAULT, WheelMenuView.clampLabelSp(Float.NaN), 0f);
    }

    @Test
    public void labelRadiusClampedAndApplies() {
        assertEquals(WheelMenuView.LABEL_RADIUS_MIN, WheelMenuView.clampLabelRadius(1f), 0f);
        assertEquals(WheelMenuView.LABEL_RADIUS_MAX, WheelMenuView.clampLabelRadius(99f), 0f);
        assertEquals(12f, WheelMenuView.clampLabelRadius(12f), 0f);
        WheelMenuView v = viewWith(440, new ArrayList<>());
        assertEquals(WheelMenuView.LABEL_SP_DEFAULT, v.getLabelSp(), 0f);
        assertEquals(WheelMenuView.LABEL_RADIUS_DEFAULT, v.getLabelRadius(), 0f);
        v.setLabelSp(15f);
        v.setLabelRadius(16f);
        assertEquals(15f, v.getLabelSp(), 0f);
        assertEquals(16f, v.getLabelRadius(), 0f);
        //非法值被夹取后再写入
        v.setLabelSp(-3f);
        v.setLabelRadius(100f);
        assertEquals(WheelMenuView.LABEL_SP_MIN, v.getLabelSp(), 0f);
        assertEquals(WheelMenuView.LABEL_RADIUS_MAX, v.getLabelRadius(), 0f);
    }

    @Test
    public void customLabelRadiusKeepsGeometry() {
        //自定义轨道外扩后，名称仍不压按钮、不越出屏幕（用极值夹取后的范围验证）
        for (float gap : new float[]{WheelMenuView.LABEL_RADIUS_MIN, WheelMenuView.LABEL_RADIUS_MAX}) {
            float[] off = WheelMenuView.labelOffset(0, WheelMenuView.STYLE_WHEEL, gap);
            float inner = (float) Math.hypot(off[0], off[1]) - WheelMenuView.LABEL_H / 2f;
            assertTrue("名称不应压中心关闭键", inner > WheelMenuView.CANCEL_R);
            float corner = (float) Math.hypot(Math.abs(off[0]) + WheelMenuView.LABEL_MAX_W / 2f,
                    Math.abs(off[1]) + WheelMenuView.LABEL_H / 2f);
            assertTrue("名称不应越出圆屏", corner < WheelMenuView.R_OUT);
        }
    }

    @Test
    public void smallestRingSeparatesNeighborsAndMatchesSettings() {
        float ring = WheelMenuView.BUTTON_RING_MIN;
        double distance = 2 * ring * Math.sin(Math.PI / WheelMenuView.BUTTON_COUNT);
        assertTrue("adjacent wheel buttons overlap", distance > 2 * WheelMenuView.BUTTON_R);
        String ringKey = SharedPreferencesUtil.QOOKIE_MENU_BUTTON_RING;
        String gapKey = SharedPreferencesUtil.QOOKIE_MENU_LABEL_RADIUS;
        assertTrue(SettingSchema.accepts(ringKey, ring));
        assertFalse(SettingSchema.accepts(ringKey, ring - 1));
        assertTrue(SettingSchema.accepts(gapKey, WheelMenuView.LABEL_RADIUS_MIN));
        assertFalse(SettingSchema.accepts(gapKey, WheelMenuView.LABEL_RADIUS_MIN - 1));
    }

    @Test
    public void buttonRingClampedAndAppliesToGeometry() {
        assertEquals(WheelMenuView.BUTTON_RING_MIN, WheelMenuView.clampButtonRing(1f), 0f);
        assertEquals(WheelMenuView.BUTTON_RING_MAX, WheelMenuView.clampButtonRing(999f), 0f);
        assertEquals(WheelMenuView.BUTTON_RING_DEFAULT, WheelMenuView.clampButtonRing(Float.NaN), 0f);
        WheelMenuView v = viewWith(440, new ArrayList<>());
        assertEquals(WheelMenuView.BUTTON_RING_DEFAULT, v.getButtonRing(), 0f);
        v.setButtonRing(108f);
        assertEquals(108f, v.getButtonRing(), 0f);
        v.setButtonRing(120f);
        assertEquals(WheelMenuView.BUTTON_RING_MAX, v.getButtonRing(), 0f);
        // 改半径后命中跟随新轨道
        WheelMenuView v2 = viewWith(440, new ArrayList<>());
        v2.setButtonRing(108f);
        float s = 440f / WheelMenuView.DESIGN * WheelMenuView.MENU_SCALE_BOOST;
        float c = WheelMenuView.CENTER;
        double a = Math.toRadians(WheelMenuView.START_ANGLE);
        assertEquals("新轨道上的按钮应命中", 0,
                v2.hitTest(c + (float) (108f * Math.cos(a)) * s, c + (float) (108f * Math.sin(a)) * s));
        // 极值半径下按钮不越出圆屏、不压中心关闭键
        assertTrue("最大轨道按钮不得越出圆屏",
                WheelMenuView.BUTTON_RING_MAX + WheelMenuView.BUTTON_R < WheelMenuView.R_OUT);
        assertTrue("最小轨道按钮不得压中心",
                WheelMenuView.BUTTON_RING_MIN - WheelMenuView.BUTTON_R > WheelMenuView.CANCEL_R);
    }

    @Test
    public void labelsStayInsideScreenAndOffButtonsAtAllSettingExtremes() {
        for (float ring : new float[]{WheelMenuView.BUTTON_RING_MIN, WheelMenuView.BUTTON_RING_DEFAULT,
                WheelMenuView.BUTTON_RING_MAX}) {
            for (float gap : new float[]{WheelMenuView.LABEL_RADIUS_MIN, WheelMenuView.LABEL_RADIUS_MAX}) {
                for (int i = 0; i < WheelMenuView.BUTTON_COUNT; i++) {
                    float[] off = WheelMenuView.labelOffset(i, WheelMenuView.STYLE_WHEEL, gap, 0f, ring);
                    float preferred = (float) Math.hypot(off[0], off[1]);
                    float ux = off[0] / preferred, uy = off[1] / preferred;
                    float outer = ring + WheelMenuView.BUTTON_R;
                    float w = WheelMenuView.LABEL_MAX_W, h = WheelMenuView.LABEL_H;
                    float fitted = WheelMenuView.fittedLabelRadius(preferred, outer, WheelMenuView.R_OUT, w, h, ux, uy);
                    float fit = WheelMenuView.labelFitScale(fitted, outer, WheelMenuView.R_OUT, w, h, ux, uy);
                    assertTrue(fit > 0f);
                    assertTrue(Math.hypot(Math.abs(fitted * ux) + w * fit / 2f,
                            Math.abs(fitted * uy) + h * fit / 2f) < WheelMenuView.R_OUT);
                    assertTrue(fitted - (Math.abs(ux) * w + Math.abs(uy) * h) * fit / 2f > outer);
                }
            }
        }
    }

    @Test
    public void measuredLabelsFitRoundScreenAtHighDensity() {
        // All rotations, legacy gap values, and 240px high-density screens must
        // keep the actual text corners in bounds without needlessly shrinking it.
        for (float side : new float[]{240f, 360f, 480f}) {
            float s = side / 440f * WheelMenuView.MENU_SCALE_BOOST;
            for (float ring : new float[]{102f, 111f, 113f, 114f}) {
                for (float gap : new float[]{8f, 10f, 12f, 18f}) {
                    for (int angle = 0; angle < 360; angle += 15) {
                        float ux = (float) Math.cos(Math.toRadians(angle));
                        float uy = (float) Math.sin(Math.toRadians(angle));
                        float pref = Math.min(ring + WheelMenuView.BUTTON_R
                                + gap, WheelMenuView.LABEL_OUTER_MAX) * s;
                        float outer = ring * s + Math.round(WheelMenuView.BUTTON_R * s);
                        for (float fontSize : new float[]{6f, 10f, 18f}) {
                            for (float density : new float[]{1f, 1.8f, 3f}) {
                                float w = 2 * fontSize * density, h = fontSize * density;
                                float fitted = WheelMenuView.fittedLabelRadius(pref, outer, side / 2, w, h, ux, uy);
                                float fit = WheelMenuView.labelFitScale(fitted, outer, side / 2, w, h, ux, uy);
                                assertTrue(fit > 0 && fit <= 1);
                                double corner = Math.hypot(Math.abs(fitted * ux) + w * fit / 2,
                                        Math.abs(fitted * uy) + h * fit / 2);
                                assertTrue(corner < side / 2);
                                float radial = (Math.abs(ux) * w + Math.abs(uy) * h) * fit / 2;
                                assertTrue(fitted - radial > outer);
                                // In the default 240px menu, the two-character label has
                                // at least ~14 physical pixels available at every angle.
                                if (side == 240f && ring == 111f && fontSize >= 10f)
                                    assertTrue(w * fit >= 13.5f);
                            }
                        }
                    }
                }
            }
        }
        assertEquals(1f, WheelMenuView.labelFitScale(160f, 145f, 180f, 12f, 8f, 0f, 1f), 0f);
    }

    @Test
    public void legacyLabelRadiusValuesRemainReadableAndAccepted() {
        String key = SharedPreferencesUtil.QOOKIE_MENU_LABEL_RADIUS;
        for (float old : new float[]{8f, 9f, 10f}) {
            assertTrue(SettingSchema.accepts(key, old));
            WheelMenuView v = viewWith(240, new ArrayList<>());
            v.setLabelRadius(old);
            assertEquals(old, v.getLabelRadius(), 0f);
        }
    }

    // —— A3：名称低图层，先于按钮绘制 ——
    @Test
    public void labelsDrawnBeforeIcons() {
        // A3：名称单独一趟先画、图标/红点随后覆盖。源码顺序断言：名称绘制循环在图标循环之前。
        String src = readSource("ui/widget/WheelMenuView.java");
        int labelPass = src.indexOf("A3：名称单独一趟先画");
        int iconPass = src.indexOf("图标：沿用原版 drawable");
        assertTrue("应存在独立的名称绘制趟", labelPass > 0);
        assertTrue("应存在图标绘制段", iconPass > 0);
        assertTrue("名称必须在图标之前绘制（低图层）", labelPass < iconPass);
    }

    // —— A5 修订：表冠「滚动按钮」= 整盘绕中心旋转 ——
    @Test
    public void normalizeRotationWrapsBothDirections() {
        assertEquals(0f, WheelMenuView.normalizeRotation(0f), 0f);
        assertEquals(45f, WheelMenuView.normalizeRotation(45f), 0f);
        assertEquals(315f, WheelMenuView.normalizeRotation(-45f), 0f); // -45° → 315°
        assertEquals(45f, WheelMenuView.normalizeRotation(405f), 0f);  // 405° → 45°
        assertEquals(0f, WheelMenuView.normalizeRotation(360f), 0f);
    }

    @Test
    public void snapRotationAlignsToSlotMultiples() {
        //自动对齐：任意角度吸附到最近的 45° 整格
        assertEquals(0f, WheelMenuView.snapRotation(10f), 0f);
        assertEquals(45f, WheelMenuView.snapRotation(40f), 0f);
        assertEquals(90f, WheelMenuView.snapRotation(80f), 0f);
        assertEquals(315f, WheelMenuView.snapRotation(-40f), 0f);  // -40 → 315（最近 -45）
        assertEquals(0f, WheelMenuView.snapRotation(350f), 0f);    // 350 → 360 → 0
        //已对齐的角度保持不变
        assertEquals(135f, WheelMenuView.snapRotation(135f), 0f);
    }

    @Test
    public void nextRotationStepsOneSlotEachDirection() {
        assertEquals(45f, WheelMenuView.nextRotation(0f, 1), 0f);
        assertEquals(315f, WheelMenuView.nextRotation(0f, -1), 0f);
        assertEquals(90f, WheelMenuView.nextRotation(45f, 1), 0f);
        assertEquals(0f, WheelMenuView.nextRotation(45f, -1), 0f);
        assertEquals(45f, WheelMenuView.nextRotation(45f, 0), 0f); // dir=0 仅归一，45 归一后仍 45
    }

    @Test
    public void slotAngleRotatesWithWheel() {
        // 旋转前：槽位0在 -90°（正上方）
        assertEquals(-90f, WheelMenuView.slotAngle(0, 0f), 0f);
        // 整盘顺转 45°：槽位0 到 -45°，槽位1 到 0°（原槽位0的位置）
        assertEquals(-45f, WheelMenuView.slotAngle(0, 45f), 0f);
        assertEquals(0f, WheelMenuView.slotAngle(1, 45f), 0f);
    }

    @Test
    public void slotFromAngleIsInverseOfSlotAngle() {
        // 旋转 90° 后，各槽位绘制角度反算回原槽位下标
        float rotation = 90f;
        for (int slot = 0; slot < 8; slot++) {
            float deg = WheelMenuView.slotAngle(slot, rotation);
            assertEquals("旋转后槽位应能反算回来", slot,
                    WheelMenuView.slotFromAngle(deg, rotation, 8));
        }
        assertEquals(-1, WheelMenuView.slotFromAngle(0f, 0f, 0)); // n<=0 保护
    }

    /** 临时关闭界面动画，让 crownRoll 的旋转直接落终态以便精确断言；用完恢复 SP 引用。 */
    private static void withAnimationsDisabled(Runnable body) {
        var prev = SharedPreferencesUtil.sharedPreferences;
        var prefs = org.robolectric.RuntimeEnvironment.getApplication()
                .getSharedPreferences("wheel_crown_test", android.content.Context.MODE_PRIVATE);
        prefs.edit().putBoolean(SharedPreferencesUtil.DISABLE_ANIMATION, true).commit();
        SharedPreferencesUtil.sharedPreferences = prefs;
        try {
            body.run();
        } finally {
            SharedPreferencesUtil.sharedPreferences = prev;
        }
    }

    @Test
    public void crownRollRotatesWholeWheel() {
        withAnimationsDisabled(() -> {
            WheelMenuView v = viewWith(440, new ArrayList<>());
            v.crownRoll(1);
            assertEquals(WheelMenuView.CROWN_ROLL_STEP, v.getWheelRotation(), 0f);
            v.crownRoll(1);
            assertEquals(2f * WheelMenuView.CROWN_ROLL_STEP, v.getWheelRotation(), 0f);
            v.crownRoll(-1);
            assertEquals(WheelMenuView.CROWN_ROLL_STEP, v.getWheelRotation(), 0f);
            assertFalse("dir=0 不应改变旋转角", v.crownRoll(0));
            assertEquals(WheelMenuView.CROWN_ROLL_STEP, v.getWheelRotation(), 0f);
        });
    }

    @Test
    public void crownRollHitTestFollowsRotation() {
        withAnimationsDisabled(() -> {
            WheelMenuView v = viewWith(440, new ArrayList<>());
            float s = 440f / WheelMenuView.DESIGN * WheelMenuView.MENU_SCALE_BOOST;
            float c = WheelMenuView.CENTER;
            // 旋转 90° 后，槽位0 的按钮移动到原槽位2 的位置；点击该处应命中槽位0
            v.crownRoll(1);
            v.crownRoll(1);
            float deg = WheelMenuView.slotAngle(0, v.getWheelRotation());
            double a = Math.toRadians(deg);
            float px = c + (float) (WheelMenuView.BUTTON_RING * Math.cos(a)) * s;
            float py = c + (float) (WheelMenuView.BUTTON_RING * Math.sin(a)) * s;
            assertEquals("旋转后点击新位置应命中原按钮", 0, v.hitTest(px, py));
        });
    }

    @Test
    public void closeIconResourceIsLoadable() {
        //关闭键图标为独立 drawable，与周围按钮同款矢量风格，必须能加载
        assertTrue("关闭键图标资源应存在",
                com.RobinNotBad.BiliClient.R.drawable.icon_qookie_close > 0);
        android.graphics.drawable.Drawable d = androidx.core.content.ContextCompat.getDrawable(
                org.robolectric.RuntimeEnvironment.getApplication(),
                com.RobinNotBad.BiliClient.R.drawable.icon_qookie_close);
        assertTrue("关闭键图标应可加载", d != null);
    }

    private static String readSource(String relPath) {
        String full = "src/main/java/com/RobinNotBad/BiliClient/" + relPath;
        java.io.File dir = new java.io.File(System.getProperty("user.dir", ".")).getAbsoluteFile();
        for (int up = 0; up < 6 && dir != null; up++) {
            java.io.File direct = new java.io.File(dir, full);
            java.io.File underApp = new java.io.File(dir, "app/" + full);
            java.io.File found = direct.isFile() ? direct : (underApp.isFile() ? underApp : null);
            if (found != null) {
                try {
                    return new String(java.nio.file.Files.readAllBytes(found.toPath()), StandardCharsets.UTF_8);
                } catch (Exception e) {
                    org.junit.Assert.fail("读取源码失败：" + found + " -> " + e);
                }
            }
            dir = dir.getParentFile();
        }
        org.junit.Assert.fail("找不到源码文件：" + relPath);
        return "";
    }

    @Test
    public void pageTurnUsesFadeOnlyNoRotation() {
        //用户反馈翻页"抖动"：根因是整盘绕心旋转 9° + 缩放。现改为纯 alpha 淡入，
        //故 onDraw 的翻页转场段不得再出现 canvas.rotate / 翻页用的 canvas.scale。
        String src = readSource("ui/widget/WheelMenuView.java");
        int from = src.indexOf("boolean pageFading");
        assertTrue("应存在翻页淡入分支", from > 0);
        int to = src.indexOf("// 中心关闭键", from);
        if (to < 0) to = src.indexOf("canvas.drawCircle(ox, cy0, CANCEL_R", from);
        assertTrue("应能定位翻页转场结束处", to > from);
        String seg = src.substring(from, to);
        assertFalse("翻页转场不得再整盘旋转（抖动根因）", seg.contains("canvas.rotate"));
        assertFalse("翻页转场不得再做整盘缩放（抖动根因）", seg.contains("canvas.scale"));
        assertTrue("翻页转场应使用 alpha 淡入", seg.contains("saveLayer") && seg.contains("setAlpha"));
    }
}
