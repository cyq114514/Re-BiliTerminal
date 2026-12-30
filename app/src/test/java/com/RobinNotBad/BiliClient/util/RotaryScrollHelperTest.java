package com.RobinNotBad.BiliClient.util;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import android.view.InputDevice;

import org.junit.Test;

/**
 * 表冠事件归属判定单测（修复「有水平和竖直滚动时表冠会同时滚动二者」）。
 */
public class RotaryScrollHelperTest {

    @Test
    public void ordinaryPageConsumesRotaryAlone() {
        // 普通页面 + 表冠 + 支持版本 + 已开启 → 独占消费（只滚竖直，不走 super 默认分发）
        assertTrue(RotaryScrollHelper.shouldConsumeRotaryAlone(true, true, true, false));
    }

    @Test
    public void neverConsumesAloneForNonRotaryOrDisabledOrSelfHandlingPages() {
        // 非表冠事件
        assertFalse(RotaryScrollHelper.shouldConsumeRotaryAlone(false, true, true, false));
        // 系统版本不支持
        assertFalse(RotaryScrollHelper.shouldConsumeRotaryAlone(true, false, true, false));
        // 未开启表冠滚动
        assertFalse(RotaryScrollHelper.shouldConsumeRotaryAlone(true, true, false, false));
        // 播放器/看图页自己处理（缩放画面），必须走 super
        assertFalse(RotaryScrollHelper.shouldConsumeRotaryAlone(true, true, true, true));
    }

    @Test
    public void rotarySourceIsMatchedByBitMaskNotEquality() {
        int rotary = InputDevice.SOURCE_ROTARY_ENCODER;
        // 标准表冠源
        assertTrue(RotaryScrollHelper.isRotaryEventSource(rotary, 0f, false, false));
        // 厂商叠加 class 位（原 == 判断会漏掉）
        assertTrue(RotaryScrollHelper.isRotaryEventSource(rotary | InputDevice.SOURCE_CLASS_POINTER, 1f, false, false));
        assertTrue(RotaryScrollHelper.isRotaryEventSource(rotary | InputDevice.SOURCE_CLASS_BUTTON, -1f, false, false));
    }

    @Test
    public void nonStandardCrownReportedAsPointerScrollIsAccepted() {
        // 个别手表无 ROTARY 位、上报成普通指针滚动（非鼠标/触屏）
        assertTrue(RotaryScrollHelper.isRotaryEventSource(InputDevice.SOURCE_CLASS_POINTER, 1f, false, false));
        assertTrue(RotaryScrollHelper.isRotaryEventSource(0, 1f, false, false));
        // 鼠标滚轮 / 触屏滚动不按表冠事件抢
        assertFalse(RotaryScrollHelper.isRotaryEventSource(InputDevice.SOURCE_MOUSE, 1f, true, false));
        assertFalse(RotaryScrollHelper.isRotaryEventSource(InputDevice.SOURCE_TOUCHSCREEN, 1f, false, true));
        // 轴值为 0 的普通指针事件不算
        assertFalse(RotaryScrollHelper.isRotaryEventSource(InputDevice.SOURCE_CLASS_POINTER, 0f, false, false));
    }

    @Test public void mouseWheelWithoutCrownDeviceIdentityIsNotAWatchCrown() {
        assertTrue(RotaryScrollHelper.crownName("oplus_crown"));
        assertFalse(RotaryScrollHelper.crownName("Bluetooth mouse"));
        assertFalse(RotaryScrollHelper.crownName(null));
    }

    @Test
    public void oppoMouseStyleCrownIsAccepted() {
        // OPPO ColorOS Watch：ACTION_SCROLL + SOURCE_MOUSE、无 ROTARY 位、单指、AXIS_VSCROLL 非 0
        assertTrue(RotaryScrollHelper.isMouseStyleRotaryEvent(InputDevice.SOURCE_MOUSE, 1f, 1, false));
        assertTrue(RotaryScrollHelper.isMouseStyleRotaryEvent(
                InputDevice.SOURCE_MOUSE | InputDevice.SOURCE_CLASS_POINTER, -0.5f, 1, false));
        // 以下不算 OPPO 表冠：带 ROTARY 位（属标准分支）、指针类非鼠标、多指、轴为 0/NaN、触屏
        assertFalse(RotaryScrollHelper.isMouseStyleRotaryEvent(
                InputDevice.SOURCE_MOUSE | InputDevice.SOURCE_ROTARY_ENCODER, 1f, 1, false));
        assertFalse(RotaryScrollHelper.isMouseStyleRotaryEvent(InputDevice.SOURCE_CLASS_POINTER, 1f, 1, false));
        assertFalse(RotaryScrollHelper.isMouseStyleRotaryEvent(InputDevice.SOURCE_MOUSE, 1f, 2, false));
        assertFalse(RotaryScrollHelper.isMouseStyleRotaryEvent(InputDevice.SOURCE_MOUSE, 0f, 1, false));
        assertFalse(RotaryScrollHelper.isMouseStyleRotaryEvent(InputDevice.SOURCE_MOUSE, Float.NaN, 1, false));
        assertFalse(RotaryScrollHelper.isMouseStyleRotaryEvent(InputDevice.SOURCE_MOUSE, 1f, 1, true));
    }

    @Test
    public void takeStepsAccumulatesSmallAxisValuesAndSymmetric() {
        float[] state = new float[1];
        // 0.4 × 3：前两次不满一步、第三次累积成 1 步
        assertEquals(0, RotaryScrollHelper.takeSteps(state, 0.4f, 1f));
        assertEquals(0, RotaryScrollHelper.takeSteps(state, 0.4f, 1f));
        assertEquals(1, RotaryScrollHelper.takeSteps(state, 0.4f, 1f));
        // 反向对称
        state[0] = 0f;
        assertEquals(0, RotaryScrollHelper.takeSteps(state, -0.4f, 1f));
        assertEquals(0, RotaryScrollHelper.takeSteps(state, -0.4f, 1f));
        assertEquals(-1, RotaryScrollHelper.takeSteps(state, -0.4f, 1f));
        // 大步一次多步
        state[0] = 0f;
        assertEquals(2, RotaryScrollHelper.takeSteps(state, 2.5f, 1f));
        // 0 轴不动
        assertEquals(0, RotaryScrollHelper.takeSteps(state, 0f, 1f));
    }


    @Test
    public void pixelStepsAccumulateByScrollDistance() {
        // 离散步进按像素距离累积：不满一行/一档不跳步，避免各厂商轴值密度差异导致过敏
        float[] state = new float[1];
        assertEquals(0, RotaryScrollHelper.takeSteps(state, 30f, 80f));
        assertEquals(0, RotaryScrollHelper.takeSteps(state, 30f, 80f));
        assertEquals(1, RotaryScrollHelper.takeSteps(state, 30f, 80f));
        assertEquals(10f, state[0], 0.001f);
        // 反向对称：需要同样距离才回退一步（余量 10px 也参与累积）
        assertEquals(0, RotaryScrollHelper.takeSteps(state, -50f, 80f));
        assertEquals(-1, RotaryScrollHelper.takeSteps(state, -50f, 80f));
        assertEquals(-10f, state[0], 0.001f);
    }

    @Test
    public void smoothingIsLimitedToDiscreteRotaryDetents() {
        // 物理分度表圈：每格一个整数轴值 → 允许逐帧平滑
        assertTrue(RotaryScrollHelper.isDiscreteDetentAxis(1f));
        assertTrue(RotaryScrollHelper.isDiscreteDetentAxis(-1f));
        assertTrue(RotaryScrollHelper.isDiscreteDetentAxis(2f));
        // 数字表冠连续小数流 / 半格 / 0 / 异常值 → 不平滑，保持即时滚动
        assertFalse(RotaryScrollHelper.isDiscreteDetentAxis(0.125f));
        assertFalse(RotaryScrollHelper.isDiscreteDetentAxis(-0.25f));
        assertFalse(RotaryScrollHelper.isDiscreteDetentAxis(0.5f));
        assertFalse(RotaryScrollHelper.isDiscreteDetentAxis(0f));
        assertFalse(RotaryScrollHelper.isDiscreteDetentAxis(Float.NaN));
        assertFalse(RotaryScrollHelper.isDiscreteDetentAxis(Float.POSITIVE_INFINITY));
        // 空事件/无设备注入事件不走平滑
        assertFalse(RotaryScrollHelper.shouldFrameSmooth(null));
    }

    @Test
    public void discreteDetentIsSpreadAcrossFramesNotOneJump() {
        // 一次整格（19px）→ 首帧约一半、其余逐帧收尾，总位移精确等于事件像素
        RotaryScrollHelper.ScrollSmoother smoother = new RotaryScrollHelper.ScrollSmoother();
        Object scope = new Object(), target = new Object();
        assertTrue(smoother.add(scope, target, 100, -19));
        int first = smoother.nextStep();
        assertTrue("first frame sizeable", first <= -4);
        assertTrue("never overshoot pending", -first <= Math.abs(smoother.pending()));
        smoother.consume(first);
        int total = first, frames = 1;
        while (smoother.hasPending() && frames < 20) {
            int step = smoother.nextStep();
            assertTrue("step must follow direction", step < 0);
            assertTrue("never overshoot pending", -step <= Math.abs(smoother.pending()));
            smoother.consume(step);
            total += step;
            frames++;
        }
        assertEquals("total displacement equals the event delta", -19, total);
        assertTrue("a detent must span multiple frames", frames >= 4 && frames <= 8);
    }

    @Test
    public void continuousPulsesAccumulateWithoutRestarting() {
        RotaryScrollHelper.ScrollSmoother smoother = new RotaryScrollHelper.ScrollSmoother();
        Object scope = new Object(), target = new Object();
        smoother.add(scope, target, 100, 20);
        int first = smoother.nextStep();
        smoother.consume(first);
        float left = smoother.pending();
        // 同一 scope/target/灵敏度/方向的新事件：只累加，不清掉上一帧余量
        smoother.add(scope, target, 100, 20);
        assertEquals(left + 20f, smoother.pending(), 0.001f);
        assertNotNull(smoother.target());
    }

    @Test
    public void smootherDropsRemainderOnScopeTargetSensitivityOrDirectionChange() {
        RotaryScrollHelper.ScrollSmoother smoother = new RotaryScrollHelper.ScrollSmoother();
        Object scopeA = new Object(), scopeB = new Object();
        Object targetA = new Object(), targetB = new Object();
        smoother.add(scopeA, targetA, 100, 40);
        // 目标变化
        smoother.add(scopeA, targetB, 100, -10);
        assertEquals(-10f, smoother.pending(), 0.001f);
        assertEquals(targetB, smoother.target());
        assertEquals(-1, smoother.direction());
        // 作用域变化
        smoother.add(scopeB, targetB, 100, -10);
        assertEquals(-10f, smoother.pending(), 0.001f);
        // 灵敏度变化
        smoother.add(scopeB, targetB, 150, -10);
        assertEquals(-10f, smoother.pending(), 0.001f);
        // 方向反转：旧方向余量清零
        smoother.add(scopeB, targetB, 150, 30);
        assertEquals(30f, smoother.pending(), 0.001f);
        assertEquals(1, smoother.direction());
        // 空目标/零增量清空
        smoother.add(null, targetB, 150, 30);
        assertFalse(smoother.hasPending());
        assertNull(smoother.target());
    }

    @Test
    public void smootherIsSymmetricAndBounded() {
        RotaryScrollHelper.ScrollSmoother smoother = new RotaryScrollHelper.ScrollSmoother();
        Object scope = new Object(), target = new Object();
        smoother.add(scope, target, 100, -5);
        assertEquals(-3, smoother.nextStep()); // round(2.5)=3, 负方向对称
        smoother.consume(-3);
        assertEquals(-2f, smoother.pending(), 0.001f);
        assertEquals(-1, smoother.nextStep());
        // 大量快速转动：待滚量被上限约束，不会堆出超长收尾
        smoother.reset();
        for (int i = 0; i < 100; i++) smoother.add(scope, target, 100, 100);
        assertEquals(RotaryScrollHelper.ScrollSmoother.MAX_PENDING_PX, smoother.pending(), 0.001f);
        // consume 方向不符（异常）清空余量
        smoother.consume(-1);
        assertFalse(smoother.hasPending());
    }
}
