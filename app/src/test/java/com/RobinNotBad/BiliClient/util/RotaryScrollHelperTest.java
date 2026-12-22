package com.RobinNotBad.BiliClient.util;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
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
}
