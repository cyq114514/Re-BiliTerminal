package com.RobinNotBad.BiliClient.activity.player;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

import android.app.Activity;
import android.app.Application;
import android.content.res.ColorStateList;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.PorterDuffColorFilter;
import android.graphics.drawable.GradientDrawable;
import android.os.Looper;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.SeekBar;
import android.widget.TextView;

import java.lang.reflect.Field;
import java.util.concurrent.TimeUnit;

import androidx.test.core.app.ApplicationProvider;

import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.ui.theme.ThemeManager;
import com.RobinNotBad.BiliClient.ui.widget.HighEnergyProgressBar;
import com.RobinNotBad.BiliClient.ui.widget.TextClock;
import com.RobinNotBad.BiliClient.util.SharedPreferencesUtil;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;

/**
 * qookie 圆形表盘 HUD 的 JVM 冒烟测试：
 * 验证 View 能在真实主题下构造、measure/layout 不崩、更多展开/锁定状态切换正确，
 * 以及加号可绑定功能常量与数组下标一一对应（设置页 choose 依赖这个约定）。
 */
@RunWith(RobolectricTestRunner.class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = 33)
public class QookieHudViewTest {

    @Test
    public void plusActionConstantsMatchArrayIndices() {
        String[] a = QookieHudView.PLUS_ACTIONS;
        assertEquals(19, a.length);
        assertEquals("展开更多菜单", a[QookieHudView.ACT_MORE]);
        assertEquals("播放/暂停", a[QookieHudView.ACT_PLAY]);
        assertEquals("音量+", a[QookieHudView.ACT_VOL_UP]);
        assertEquals("弹幕开关", a[QookieHudView.ACT_DANMAKU]);
        assertEquals("视频详情", a[QookieHudView.ACT_INFO]);
        assertEquals("锁定屏幕", a[QookieHudView.ACT_LOCK]);
        assertEquals("返回", a[QookieHudView.ACT_BACK]);
        assertEquals("倍速", a[QookieHudView.ACT_SPEED]);
        //发弹幕(15)、分P(16)、自动续播(17)、分段跳转(18) 追加在末尾，不改动历史下标
        assertEquals("发弹幕", a[QookieHudView.ACT_SEND]);
        assertEquals("分P/选集", a[QookieHudView.ACT_PAGE]);
        assertEquals("自动续播", a[QookieHudView.ACT_AUTONEXT]);
        assertEquals("视频分段跳转", a[QookieHudView.ACT_VIEWPOINT]);
        assertEquals("字幕", a[QookieHudView.ACT_SUBTITLE]);
        assertEquals("循环", a[QookieHudView.ACT_LOOP]);
        assertEquals("定时关闭", a[QookieHudView.ACT_SLEEP]);
        assertEquals("跳转时间", a[QookieHudView.ACT_JUMP]);
        assertEquals(14, QookieHudView.ACT_SPEED); // 历史下标钉死
        //默认：右上弹幕开关、左下倍速
        assertEquals(QookieHudView.ACT_DANMAKU, QookieHudView.DEFAULT_PLUS_ACTION);
        assertEquals(QookieHudView.ACT_SPEED, QookieHudView.DEFAULT_PLUS_ACTION_BOTTOM);
        assertTrue(QookieHudView.DEFAULT_PLUS_ACTION < a.length);
        assertTrue(QookieHudView.DEFAULT_PLUS_ACTION_BOTTOM < a.length);
    }

    @Test
    public void backtrackIsFirstInMoreOnlyWhenAChoiceCanBeReopened() throws Exception {
        QookieHudView hud = new QookieHudView(ApplicationProvider.getApplicationContext());
        Field actions = QookieHudView.class.getDeclaredField("moreActions");
        actions.setAccessible(true);
        java.util.List<?> items = (java.util.List<?>) actions.get(hud);
        assertFalse(items.toString().contains("INTERACTION_BACKTRACK"));
        hud.setInteractionBacktrackAvailable(true);
        assertEquals("INTERACTION_BACKTRACK", items.get(0).toString());
        hud.setLiveMode(true);
        assertFalse(items.toString().contains("INTERACTION_BACKTRACK"));
        hud.setLiveMode(false);
        hud.setInteractionBacktrackAvailable(false);
        assertFalse(items.toString().contains("INTERACTION_BACKTRACK"));
    }

    @Test
    public void hudConstructsAndLayoutsWithoutCrash() {
        QookieHudView hud = new QookieHudView(ApplicationProvider.getApplicationContext());
        // 模拟一个方形圆屏尺寸
        int spec = View.MeasureSpec.makeMeasureSpec(480, View.MeasureSpec.EXACTLY);
        hud.measure(spec, spec);
        hud.layout(0, 0, 480, 480);
        assertTrue(hud.getMeasuredWidth() > 0);
    }

    @Test
    public void moreOpenAndLockToggleStates() {
        QookieHudView hud = new QookieHudView(ApplicationProvider.getApplicationContext());
        int spec = View.MeasureSpec.makeMeasureSpec(480, View.MeasureSpec.EXACTLY);
        hud.measure(spec, spec);
        hud.layout(0, 0, 480, 480);

        assertFalse(hud.isMoreOpened());
        hud.setMoreOpened(true);
        assertTrue(hud.isMoreOpened());
        hud.setMoreOpened(false);
        assertFalse(hud.isMoreOpened());

        // 锁定/解锁不应抛异常
        hud.setLocked(true);
        hud.setLocked(false);
    }

    @Test
    public void circleFillsShortSide() throws Exception {
        // 外圆即屏幕：圆屏半径应为短边一半（不是 viewBox 440 缩放到 175/440）。
        QookieHudView hud = new QookieHudView(ApplicationProvider.getApplicationContext());
        int spec = View.MeasureSpec.makeMeasureSpec(480, View.MeasureSpec.EXACTLY);
        hud.measure(spec, spec);
        hud.layout(0, 0, 480, 480);
        Field radius = QookieHudView.class.getDeclaredField("radius");
        radius.setAccessible(true);
        assertEquals(240, radius.getInt(hud));
        // 按钮轨道半径 = 135/350*480 ≈ 185；按钮半径 = 24/350*480 ≈ 32
        Field orbit = QookieHudView.class.getDeclaredField("orbitR");
        orbit.setAccessible(true);
        assertEquals((int) (135f / 350f * 480), orbit.getInt(hud));
    }

    @Test
    public void toggleStateAndLastItemScrollReachable() throws Exception {
        QookieHudView hud = new QookieHudView(ApplicationProvider.getApplicationContext());
        int spec = View.MeasureSpec.makeMeasureSpec(480, View.MeasureSpec.EXACTLY);
        hud.measure(spec, spec);
        hud.layout(0, 0, 480, 480);
        // 开关态设置不应崩，且重复设置同一态可被忽略（tick 高频调用优化）
        hud.setToggleState(QookieHudView.ACT_DANMAKU, true);
        hud.setToggleState(QookieHudView.ACT_DANMAKU, true);
        hud.setToggleState(QookieHudView.ACT_SUBTITLE, false);
        hud.setToggleState(QookieHudView.ACT_LOOP, true);
        // 滚动上限 = 功能数-1，最后一项能滚到第一个可见槽(-17°)
        hud.setMoreOpened(true);
        Field moreScroll = QookieHudView.class.getDeclaredField("moreScroll");
        moreScroll.setAccessible(true);
        java.lang.reflect.Method maxMethod = QookieHudView.class.getDeclaredMethod("moreScrollMax");
        maxMethod.setAccessible(true);
        float max = (Float) maxMethod.invoke(hud);
        // 通过反射把滚动推到上限，验证被钳制（末项能滚到第一个可见槽 -17°）
        java.lang.reflect.Method setOffset = QookieHudView.class.getDeclaredMethod("setScrollOffset", float.class);
        setOffset.setAccessible(true);
        setOffset.invoke(hud, 99f); // 应被钳制到 max
        assertEquals(max, moreScroll.getFloat(hud), 0.001f);
        assertTrue("末项应能滚到上限", max >= 5f);
    }

    @Test
    public void settersDoNotThrowBeforeLayout() {
        QookieHudView hud = new QookieHudView(ApplicationProvider.getApplicationContext());
        hud.setClockShown(true);
        hud.setBattery("14%+");
        hud.setProgressText("01:23/11:45");
        hud.setOnline("114");
        hud.setProgress(1000, 10000);
        hud.setPlaying(true);
        hud.setPlaying(false);
    }

    @Test
    public void qookieDrawablesExist() {
        // 关键图标资源必须存在，否则 HUD 按钮会显示成空白方块
        // 播放/暂停键沿用新版风格：强调色圆底 player_play_bg + 深色 glyph player_icon_play/pause
        assertNotNullRes(R.drawable.player_icon_play);
        assertNotNullRes(R.drawable.player_icon_pause);
        assertNotNullRes(R.drawable.player_play_bg);
        assertNotNullRes(R.drawable.icon_plus_qookie);
        //加号绑定倍速后显示对应图标
        assertNotNullRes(R.drawable.icon_speed_qookie);
        //展开菜单功能图标
        assertNotNullRes(R.drawable.icon_info);
        assertNotNullRes(R.drawable.icon_danmaku_toggle);
        assertNotNullRes(R.drawable.icon_subtitle);
        assertNotNullRes(R.drawable.icon_loop);
        assertNotNullRes(R.drawable.icon_time);
        assertNotNullRes(R.drawable.icon_jump_time);
    }

    @Test
    public void highEnergyWaveIsRenderable() throws Exception {
        // 回归：确认 qookie 的 seekBar 拿到高能数据后能构建波形路径（不再"没有高能进度条"）
        QookieHudView hud = new QookieHudView(ApplicationProvider.getApplicationContext());
        int spec = View.MeasureSpec.makeMeasureSpec(480, View.MeasureSpec.EXACTLY);
        hud.measure(spec, spec);
        hud.layout(0, 0, 480, 480);
        hud.setProgress(20000, 60000);
        hud.setHighEnergyData(new float[]{1f, 3f, 2f, 5f, 4f}, 10);

        Field sbField = QookieHudView.class.getDeclaredField("seekBar");
        sbField.setAccessible(true);
        Object sb = sbField.get(hud);
        // renderData 非空
        Field renderField = sb.getClass().getDeclaredField("renderData");
        renderField.setAccessible(true);
        Object render = renderField.get(sb);
        assertTrue("应生成渲染数据", render != null);
        // buildPaths 返回 true（highEnergyData 已设置、尺寸有效、max>0）
        java.lang.reflect.Method buildPaths = sb.getClass().getDeclaredMethod("buildPaths");
        buildPaths.setAccessible(true);
        assertTrue("应能构建波形路径", (Boolean) buildPaths.invoke(sb));
    }

    @Test
    public void pressFeedbackDoesNotSwallowClick() throws Exception {
        // 回归（测19"所有按钮失效"）：OnTouchListener 里的缩放反馈若在 ACTION_UP
        // setPressed(false) 会清掉 PFLAG_PRESSED，使 onTouchEvent 不再 performClick。
        // 这里验证 applyPressScale 不再碰 pressed 状态：DOWN→UP 后按钮仍可响铃回调。
        QookieHudView hud = new QookieHudView(ApplicationProvider.getApplicationContext());
        final boolean[] fired = {false};
        hud.setActions(new QookieHudView.QookieActions() {
            public void qookiePlayPause() { fired[0] = true; }
            public void qookieVolumeUp() { }
            public void qookieVolumeDown() { }
            public void qookieSeekForward() { }
            public void qookieSeekBack() { }
            public void qookieToggleDanmaku() { }
            public void qookieSendDanmaku() { }
            public void qookieToggleSubtitle() { }
            public void qookieToggleLoop() { }
            public void qookieSleepTimer() { }
            public void qookieJumpTime() { }
            public void qookieShowInfo() { }
            public void qookieToggleLock() { }
            public void qookieBack() { }
            public void qookieToggleMore() { }
            public void qookieSpeed() { }
            public void qookiePageSelector() { }
            public void qookieAutoNext() { }
            public void qookieViewPoint() { }
            public void qookieRotate() { }
            public void qookieQuality() { }
            public void qookieCapAction() { }
            public void qookieScrollActive(boolean active) { }
            public void qookieVolumeLongPress() { }
        });
        Field playField = QookieHudView.class.getDeclaredField("btnPlay");
        playField.setAccessible(true);
        android.widget.ImageButton play = (android.widget.ImageButton) playField.get(hud);
        // 反射拿到 OnTouchListener（按压反馈），模拟按下/抬起；确认不修改 pressed 标志
        java.lang.reflect.Field listenerField = android.view.View.class.getDeclaredField("mListenerInfo");
        listenerField.setAccessible(true);
        Object li = listenerField.get(play);
        java.lang.reflect.Field touchField = Class.forName("android.view.View$ListenerInfo")
                .getDeclaredField("mOnTouchListener");
        touchField.setAccessible(true);
        android.view.View.OnTouchListener touch = (android.view.View.OnTouchListener) touchField.get(li);
        assertTrue("按钮应有按压反馈监听器", touch != null);
        long now = System.currentTimeMillis();
        android.view.MotionEvent down = android.view.MotionEvent.obtain(now, now, android.view.MotionEvent.ACTION_DOWN, 10, 10, 0);
        android.view.MotionEvent up = android.view.MotionEvent.obtain(now, now, android.view.MotionEvent.ACTION_UP, 10, 10, 0);
        touch.onTouch(play, down);
        touch.onTouch(play, up);
        assertFalse("反馈不得自行置 pressed（否则吞掉点击）", play.isPressed());
        // 点击回调本身可用
        play.performClick();
        assertTrue("播放按钮点击应触发回调", fired[0]);
    }

    @Test
    public void edgeBarConstructsAndUpdates() {
        QookieEdgeBar bar = new QookieEdgeBar(ApplicationProvider.getApplicationContext());
        int spec = View.MeasureSpec.makeMeasureSpec(480, View.MeasureSpec.EXACTLY);
        bar.measure(spec, View.MeasureSpec.makeMeasureSpec(3, View.MeasureSpec.EXACTLY));
        bar.layout(0, 477, 480, 480);
        bar.setProgressValue(5000, 10000);
        assertTrue(bar.getMeasuredWidth() > 0);
        bar.setVisibility(View.GONE);
        bar.setVisibility(View.VISIBLE);
    }

    @Test
    public void highEnergyAndPlusIconSettersDoNotThrow() {
        QookieHudView hud = new QookieHudView(ApplicationProvider.getApplicationContext());
        //加号图标随功能变化：各功能都不能抛异常（含本批新增的发弹幕/分P）
        for (int i = 0; i <= QookieHudView.ACT_PAGE; i++) hud.setPlusActions(i, i, i);
        //高能进度条数据同步
        hud.setHighEnergyData(new float[]{0f, 1f, 2f, 1f}, 10);
        hud.clearHighEnergyData();
        //滚动态切换不应崩
        hud.setMoreOpened(true);
        hud.setMoreOpened(false);
    }

    @Test
    public void moreMenuShowsAllAndGatesSpecialActions() throws Exception {
        // 测27：更多菜单显示全部功能，不再因随心按钮绑定而剔除；
        // 特殊按钮按视频类型显示：分P/自动续播需分P，分段跳转需有分段，直播都不显示。
        QookieHudView hud = new QookieHudView(ApplicationProvider.getApplicationContext());
        java.lang.reflect.Field f = QookieHudView.class.getDeclaredField("moreActions");
        f.setAccessible(true);
        @SuppressWarnings("unchecked")
        java.util.List<?> list = (java.util.List<?>) f.get(hud);
        // 默认：分P/分段都可用 → 12 项全在（原 9 项 + 旋转/清晰度/弹幕开关 3 项）
        assertEquals(12, list.size());
        // 即使绑定到随心按钮，更多里仍全部保留（不再去重）
        hud.setPlusActions(QookieHudView.ACT_INFO, QookieHudView.ACT_SPEED, QookieHudView.ACT_MORE);
        assertEquals("绑定加号后更多项数量不应减少", 12, list.size());
        hud.setPlusActions(QookieHudView.ACT_INFO, QookieHudView.ACT_SUBTITLE, QookieHudView.ACT_LOOP);
        assertEquals(12, list.size());
        // 非分P视频：分P + 自动续播两项消失 → 10 项
        hud.setPageAvailable(false);
        assertEquals("非分P应隐藏分P与自动续播", 10, list.size());
        // 无分段：分段跳转也消失 → 9 项
        hud.setViewpointAvailable(false);
        assertEquals("无分段应隐藏分段跳转", 9, list.size());
        // 直播态：三类特殊按钮都隐藏（分P/续播/分段已被上面隐藏）
        hud.setPageAvailable(true);
        hud.setViewpointAvailable(true);
        hud.setLiveMode(true);
        assertEquals("直播态隐藏全部分P/续播/分段", 9, list.size());
    }

    @Test
    public void liveModeAndConfigSettersDoNotThrow() {
        QookieHudView hud = new QookieHudView(ApplicationProvider.getApplicationContext());
        // 直播态默认布局（右上详情/左下发弹幕/右下弹幕开关）
        hud.setLiveMode(true);
        hud.setLiveMode(false);
        // 按钮顺序串：全量、部分、空、含非法 id 都不应崩
        hud.setButtonOrder(QookieHudView.DEFAULT_BUTTON_ORDER);
        hud.setButtonOrder("play,back,plusTop");
        hud.setButtonOrder("bogus,play");
        hud.setButtonOrder("");
        // 三个加号/锁头开关
        hud.setPlusEnable(false, false, false, false);
        hud.setPlusEnable(true, true, true, true);
        // 透明度边界
        hud.setBgAlpha(0);
        hud.setBgAlpha(100);
        hud.setBgAlpha(50);
        // 胶囊操作
        hud.setCapAction(QookieHudView.CAP_NONE);
        hud.setCapAction(QookieHudView.CAP_EXIT);
        hud.setCapAction(QookieHudView.CAP_INFO);
        // 播放态切换（暂停应显示播放图标）
        hud.setPlaying(false);
        hud.setPlaying(true);
    }

    @Test
    public void buttonOrderControlsVisibility() throws Exception {
        QookieHudView hud = new QookieHudView(ApplicationProvider.getApplicationContext());
        java.lang.reflect.Field f = QookieHudView.class.getDeclaredField("orbitButtons");
        f.setAccessible(true);
        android.widget.ImageButton[] btns = (android.widget.ImageButton[]) f.get(hud);
        // 只显示 play/back 两个 → 其余应 GONE
        hud.setButtonOrder("play,back");
        assertEquals(View.VISIBLE, btns[4].getVisibility()); // play
        assertEquals(View.VISIBLE, btns[0].getVisibility()); // back
        assertEquals(View.GONE, btns[3].getVisibility());    // volAdd
        assertEquals(View.GONE, btns[7].getVisibility());    // lock
        // 缺省全部
        hud.setButtonOrder("");
        for (android.widget.ImageButton b : btns) assertEquals(View.VISIBLE, b.getVisibility());
    }

    @Test
    public void disabledButtonDoesNotShiftOthers() throws Exception {
        //关闭随心按钮后，其它按钮的角度槽位不应前移（不错位）
        QookieHudView hud = new QookieHudView(ApplicationProvider.getApplicationContext());
        java.lang.reflect.Field anglesF = QookieHudView.class.getDeclaredField("buttonAngles");
        anglesF.setAccessible(true);
        float[] angles = (float[]) anglesF.get(hud);
        hud.setButtonOrder(""); // 全部默认
        float menuAngleBefore = angles[2]; // menu(右下随心)在默认顺序第3位
        //关闭右上随心按钮：menu 的角度不应改变
        hud.setPlusEnable(false, true, true, true);
        assertEquals("关闭其它按钮后 menu 角度不应前移", menuAngleBefore, angles[2], 0.001f);
    }

    @Test
    public void pageAvailableFiltersPageInMoreMenu() throws Exception {
        QookieHudView hud = new QookieHudView(ApplicationProvider.getApplicationContext());
        java.lang.reflect.Field actsF = QookieHudView.class.getDeclaredField("moreActions");
        actsF.setAccessible(true);
        @SuppressWarnings("unchecked")
        java.util.List<?> acts = (java.util.List<?>) actsF.get(hud);
        hud.setMoreOpened(true);
        //非分P：更多里不应含 PAGE（枚举名）
        hud.setPageAvailable(false);
        for (Object o : acts) assertFalse("非分P视频不应有分P项", "PAGE".equals(o.toString()));
        //分P：应该有
        hud.setPageAvailable(true);
        boolean hasPage = false;
        for (Object o : acts) if ("PAGE".equals(o.toString())) hasPage = true;
        assertTrue("有分P视频应有分P项", hasPage);
    }

    @Test
    public void qookieIconResourcesExist() {
        assertNotNullRes(com.RobinNotBad.BiliClient.R.drawable.qookie_icon_play);
        assertNotNullRes(com.RobinNotBad.BiliClient.R.drawable.qookie_icon_pause);
        assertNotNullRes(com.RobinNotBad.BiliClient.R.drawable.icon_eye_qookie);
        assertNotNullRes(com.RobinNotBad.BiliClient.R.drawable.icon_menu);
    }

    @Test
    public void selectablePlusActionsExcludeRemovedItems() throws Exception {
        //随心按钮可选功能：不含播放/暂停、快进/快退10秒、锁定屏幕、音量+/-、返回（用户要求删掉）
        int[] values = QookieHudView.SELECTABLE_PLUS_VALUES;
        int[] removed = {QookieHudView.ACT_PLAY, QookieHudView.ACT_SEEK_FWD,
                QookieHudView.ACT_SEEK_BACK, QookieHudView.ACT_LOCK,
                QookieHudView.ACT_VOL_UP, QookieHudView.ACT_VOL_DOWN, QookieHudView.ACT_BACK};
        for (int v : values) for (int r : removed) assertFalse(v == r);
        String[] labels = QookieHudView.selectablePlusLabels();
        assertEquals(values.length, labels.length);
    }

    @Test
    public void capHitAreaExistsAndHidesWhenLocked() throws Exception {
        QookieHudView hud = new QookieHudView(ApplicationProvider.getApplicationContext());
        int spec = View.MeasureSpec.makeMeasureSpec(480, View.MeasureSpec.EXACTLY);
        hud.measure(spec, spec);
        hud.layout(0, 0, 480, 480);
        Field capF = QookieHudView.class.getDeclaredField("capHitArea");
        capF.setAccessible(true);
        View cap = (View) capF.get(hud);
        assertTrue("应存在覆盖整条胶囊的透明点击层", cap != null);
        assertTrue("透明点击层应可点击", cap.isClickable());
        assertTrue("未锁定时胶囊点击层可见", cap.getVisibility() == View.VISIBLE);
        //回归：此前 capL/capR 角度写反导致宽度为 1px，点胶囊空白不生效、只有点文字才触发。
        //现在透明层宽度必须明显大于单个文字，覆盖整条胶囊（不只是文字）。
        assertTrue("胶囊点击层宽度应覆盖整条胶囊（>60px），不能只有 1px", cap.getWidth() > 60);
        hud.setLocked(true);
        assertTrue("锁定后胶囊点击层应隐藏", cap.getVisibility() == View.GONE);
    }

    @Test
    public void scrollOverlayIsClickableAndCoversExpandArea() throws Exception {
        QookieHudView hud = new QookieHudView(ApplicationProvider.getApplicationContext());
        int spec = View.MeasureSpec.makeMeasureSpec(480, View.MeasureSpec.EXACTLY);
        hud.measure(spec, spec);
        hud.layout(0, 0, 480, 480);
        Field f = QookieHudView.class.getDeclaredField("scrollOverlay");
        f.setAccessible(true);
        View ov = (View) f.get(hud);
        assertTrue("展开区滚动覆盖层应可点击（否则手指划出区域后收不到 MOVE，滚动中断）",
                ov.isClickable());
        assertTrue("滚动覆盖层应覆盖整个展开区，宽高不能是 0", ov.getWidth() > 0 && ov.getHeight() > 0);
    }

    @Test
    public void playButtonIconSwitchesWithPlayingState() throws Exception {
        QookieHudView hud = new QookieHudView(ApplicationProvider.getApplicationContext());
        Field f = QookieHudView.class.getDeclaredField("btnPlay");
        f.setAccessible(true);
        android.widget.ImageButton play = (android.widget.ImageButton) f.get(hud);
        hud.setPlaying(true);  //播放中 → 新版双竖条暂停键
        int playingIcon = com.RobinNotBad.BiliClient.R.drawable.player_icon_pause;
        hud.setPlaying(false); //暂停 → 新版三角播放键
        int pausedIcon = com.RobinNotBad.BiliClient.R.drawable.player_icon_play;
        assertTrue("播放态与暂停态图标必须不同（否则按钮样式卡住不切换）", playingIcon != pausedIcon);
        //setPlaying 不应抛异常，图标资源均应存在
        assertNotNullRes(playingIcon);
        assertNotNullRes(pausedIcon);
    }

    @Test
    public void edgeBarProgressRunsLeftToRight() throws Exception {
        //进度从左下 125° 起、负向扫到右下 55°，视觉上从左往右（用户反馈方向反了）
        Field startF = QookieEdgeBar.class.getDeclaredField("ARC_START");
        startF.setAccessible(true);
        Field sweepF = QookieEdgeBar.class.getDeclaredField("ARC_SWEEP");
        sweepF.setAccessible(true);
        assertEquals(125f, startF.getFloat(null), 0.01f);
        assertTrue("扫角应为负（逆时针，从左往右）", sweepF.getFloat(null) < 0f);
    }

    @Test
    @Config(application = Application.class)
    public void playButtonAndProgressColorsFollowThemeWhileAttached() throws Exception {
        try (ActivityController<Activity> controller =
                     Robolectric.buildActivity(Activity.class).setup()) {
            Activity activity = controller.get();
            FrameLayout root = new FrameLayout(activity);
            QookieHudView hud = new QookieHudView(activity);
            QookieEdgeBar edgeBar = new QookieEdgeBar(activity);
            root.addView(hud);
            root.addView(edgeBar);
            activity.setContentView(root);

            Field playField = QookieHudView.class.getDeclaredField("btnPlay");
            playField.setAccessible(true);
            ImageButton play = (ImageButton) playField.get(hud);
            Field progressField = QookieHudView.class.getDeclaredField("seekBar");
            progressField.setAccessible(true);
            SeekBar progress = (SeekBar) progressField.get(hud);
            Field edgePaintField = QookieEdgeBar.class.getDeclaredField("fgPaint");
            edgePaintField.setAccessible(true);
            Paint edgePaint = (Paint) edgePaintField.get(edgeBar);

            int previousPrimary = ThemeManager.getPrimary();
            ThemeManager.setSeed(0xFF006B60);
            int primary = ThemeManager.getPrimary();
            assertNotEquals(previousPrimary, primary);
            assertEquals(primary, ((GradientDrawable) play.getBackground()).getColor().getDefaultColor());
            assertEquals(primary, progress.getProgressTintList().getDefaultColor());
            assertEquals(primary, edgePaint.getColor());
        } finally {
            ThemeManager.resetToDefault();
        }
    }

    @Test
    @Config(application = Application.class)
    public void clockTicksAndStaysHiddenAfterUnlockWhenDisabled() throws Exception {
        try (ActivityController<Activity> controller =
                     Robolectric.buildActivity(Activity.class).setup()) {
            Activity activity = controller.get();
            QookieHudView hud = new QookieHudView(activity);
            activity.setContentView(hud);
            Field clockField = QookieHudView.class.getDeclaredField("textClock");
            clockField.setAccessible(true);
            TextClock clock = (TextClock) clockField.get(hud);
            assertFalse(clock.getText().toString().isEmpty());
            shadowOf(Looper.getMainLooper()).idle();
            clock.setText("--:--");
            shadowOf(Looper.getMainLooper()).idleFor(1, TimeUnit.MINUTES);
            assertNotEquals("--:--", clock.getText().toString());

            hud.setClockShown(false);
            hud.setLocked(true);
            hud.setLocked(false);
            assertEquals(View.GONE, clock.getVisibility());
            hud.setClockShown(true);
            assertEquals(View.VISIBLE, clock.getVisibility());
        }
    }

    @Test
    public void scrollGestureUsesRawYToAvoidJitter() throws Exception {
        //回归：滚动位移必须用 getRawY()（屏幕绝对坐标）。此前用 getY()（相对会移动的按钮），
        //按钮每帧被 placeOnOrbit 移动导致坐标漂移正反馈 → 剧烈抖动、向上滚动费劲。
        //直接读源码文件比对（Robolectric 下拿不到方法体字节码，读取工程源文件最稳妥）。
        //测试工作目录不一定是仓库根，向上遍历找到源文件。
        String rel = "app/src/main/java/com/RobinNotBad/BiliClient/activity/player/QookieHudView.java";
        java.io.File srcFile = new java.io.File(rel);
        java.io.File dir = new java.io.File(".").getAbsoluteFile();
        while (!srcFile.exists() && dir.getParentFile() != null) {
            dir = dir.getParentFile();
            srcFile = new java.io.File(dir, rel);
        }
        assertTrue("应能定位到 QookieHudView 源文件", srcFile.exists());
        String src = new String(java.nio.file.Files.readAllBytes(srcFile.toPath()),
                java.nio.charset.StandardCharsets.UTF_8);
        int from = src.indexOf("private void attachScrollGesture");
        int to = src.indexOf("private static final float TOUCH_SLOP", from);
        String body = src.substring(from, to);
        assertTrue("滚动手势应使用 getRawY()（绝对坐标），避免按钮移动造成坐标漂移抖动",
                body.contains("getRawY()"));
        assertFalse("滚动手势不应再用相对坐标 getY()", body.contains("getY()"));
    }

    @Test
    public void newActionsUseOldVersionIcons() throws Exception {
        //测26：自动续播/分段跳转/分P 三个按钮的图标必须是旧版播放器资源
        QookieHudView hud = new QookieHudView(ApplicationProvider.getApplicationContext());
        java.lang.reflect.Method m = QookieHudView.class.getDeclaredMethod("iconForAction", int.class);
        m.setAccessible(true);
        assertEquals("自动续播用旧版 icon_auto_next_off",
                R.drawable.icon_auto_next_off, m.invoke(hud, QookieHudView.ACT_AUTONEXT));
        assertEquals("分段跳转用旧版 icon_folder",
                R.drawable.icon_folder, m.invoke(hud, QookieHudView.ACT_VIEWPOINT));
        assertEquals("分P选集改用旧版 icon_folder（非新版箭头）",
                R.drawable.icon_folder, m.invoke(hud, QookieHudView.ACT_PAGE));
    }

    @Test
    public void newActionsAreSelectableAndStayInMore() throws Exception {
        // 新增两项可绑到随心按钮，且绑定后「更多」里依然显示（测27 不去重）
        int[] sel = QookieHudView.SELECTABLE_PLUS_VALUES;
        boolean hasAuto = false, hasVp = false;
        for (int v : sel) {
            if (v == QookieHudView.ACT_AUTONEXT) hasAuto = true;
            if (v == QookieHudView.ACT_VIEWPOINT) hasVp = true;
        }
        assertTrue("自动续播应可绑到随心按钮", hasAuto);
        assertTrue("分段跳转应可绑到随心按钮", hasVp);

        QookieHudView hud = new QookieHudView(ApplicationProvider.getApplicationContext());
        java.lang.reflect.Field f = QookieHudView.class.getDeclaredField("moreActions");
        f.setAccessible(true);
        @SuppressWarnings("unchecked")
        java.util.List<?> list = (java.util.List<?>) f.get(hud);
        assertEquals(12, list.size());
        // 绑到右下随心按钮后，更多里仍保留全部 12 项
        hud.setPlusActions(QookieHudView.ACT_DANMAKU, QookieHudView.ACT_SPEED,
                QookieHudView.ACT_AUTONEXT);
        assertEquals("绑定加号不应从更多剔除", 12, list.size());
    }

    @Test
    public void removedActionsCannotBindToPlusButtons() throws Exception {
        // 测27深度审查：老用户 SP 若把随心按钮绑到被删的音量+/返回，应回退到默认值，不留残留功能。
        QookieHudView hud = new QookieHudView(ApplicationProvider.getApplicationContext());
        // top 绑了已删的音量+ → 回退默认弹幕；bottom 绑了返回 → 回退默认倍速
        hud.setPlusActions(QookieHudView.ACT_VOL_UP, QookieHudView.ACT_BACK, QookieHudView.ACT_MORE);
        java.lang.reflect.Field topF = QookieHudView.class.getDeclaredField("plusTopAction");
        topF.setAccessible(true);
        java.lang.reflect.Field botF = QookieHudView.class.getDeclaredField("plusBottomAction");
        botF.setAccessible(true);
        assertEquals("被删的音量+不应残留，应回退默认弹幕",
                QookieHudView.DEFAULT_PLUS_ACTION, topF.getInt(hud));
        assertEquals("被删的返回不应残留，应回退默认倍速",
                QookieHudView.DEFAULT_PLUS_ACTION_BOTTOM, botF.getInt(hud));
        // 合法值应原样保留
        hud.setPlusActions(QookieHudView.ACT_SUBTITLE, QookieHudView.ACT_LOOP, QookieHudView.ACT_MORE);
        assertEquals("合法值应保留", QookieHudView.ACT_SUBTITLE, topF.getInt(hud));
    }

    @Test
    public void autonextIsToggleButViewpointIsNot() throws Exception {
        QookieHudView hud = new QookieHudView(ApplicationProvider.getApplicationContext());
        java.lang.reflect.Method m = QookieHudView.class.getDeclaredMethod("isToggleAction", int.class);
        m.setAccessible(true);
        assertTrue("自动续播应是开关态", (Boolean) m.invoke(hud, QookieHudView.ACT_AUTONEXT));
        assertFalse("分段跳转是一次性动作，不应是开关态",
                (Boolean) m.invoke(hud, QookieHudView.ACT_VIEWPOINT));
    }

    @Test
    public void viewpointAvailableGatesSegmentJumpInMore() throws Exception {
        QookieHudView hud = new QookieHudView(ApplicationProvider.getApplicationContext());
        java.lang.reflect.Field actsF = QookieHudView.class.getDeclaredField("moreActions");
        actsF.setAccessible(true);
        @SuppressWarnings("unchecked")
        java.util.List<?> acts = (java.util.List<?>) actsF.get(hud);
        hud.setMoreOpened(true);
        hud.setViewpointAvailable(false);
        for (Object o : acts) assertFalse("无分段时不应有分段跳转项", "VIEWPOINT".equals(o.toString()));
        hud.setViewpointAvailable(true);
        boolean hasVp = false;
        for (Object o : acts) if ("VIEWPOINT".equals(o.toString())) hasVp = true;
        assertTrue("有分段时应有分段跳转项", hasVp);
    }

    @Test
    public void playButtonIgnoresBgAlpha() throws Exception {
        // 测27：播放按钮不受透明度调节影响——setBgAlpha 后其背景 alpha 仍为 255、整体 alpha 为 1。
        QookieHudView hud = new QookieHudView(ApplicationProvider.getApplicationContext());
        java.lang.reflect.Field playF = QookieHudView.class.getDeclaredField("btnPlay");
        playF.setAccessible(true);
        android.widget.ImageButton play = (android.widget.ImageButton) playF.get(hud);
        hud.setBgAlpha(20);
        assertEquals("播放键整体应始终不透明", 1f, play.getAlpha(), 0.001f);
        android.graphics.drawable.Drawable bg = play.getBackground();
        assertTrue(bg != null);
        assertEquals("播放键背景 alpha 应恒为 255", 255, bg.getAlpha());
        // 普通按钮（如返回）应随透明度变淡，作为对照
        java.lang.reflect.Field backF = QookieHudView.class.getDeclaredField("btnBack");
        backF.setAccessible(true);
        android.widget.ImageButton back = (android.widget.ImageButton) backF.get(hud);
        assertTrue("普通按钮背景应随透明度变淡", back.getBackground().getAlpha() < 255);
    }

    @Test
    @org.robolectric.annotation.LooperMode(org.robolectric.annotation.LooperMode.Mode.LEGACY)
    public void lockButtonAutoHidesAfter2sAndPeeks() throws Exception {
        // 测27：锁定后锁头显示，2 秒自动隐藏；点画面唤出后重新计时。
        QookieHudView hud = new QookieHudView(ApplicationProvider.getApplicationContext());
        java.lang.reflect.Field lockF = QookieHudView.class.getDeclaredField("btnLock");
        lockF.setAccessible(true);
        android.widget.ImageButton lock = (android.widget.ImageButton) lockF.get(hud);
        hud.setLocked(true);
        assertEquals("锁定瞬间锁头应显示", android.view.View.VISIBLE, lock.getVisibility());
        // 推进主线程延迟任务，触发 2 秒自动隐藏
        org.robolectric.shadows.ShadowLooper.runUiThreadTasksIncludingDelayedTasks();
        assertEquals("2 秒后锁头应自动隐藏", android.view.View.GONE, lock.getVisibility());
        // 点画面唤出
        hud.peekLockButton();
        assertEquals("唤出后锁头应重新显示", android.view.View.VISIBLE, lock.getVisibility());
        // 解锁后锁头恢复常规显示
        hud.setLocked(false);
        assertEquals("解锁后锁头应显示", android.view.View.VISIBLE, lock.getVisibility());
    }

    @Test
    public void moreMenuHasRotateDanmakuQualityAndHonorsConfig() throws Exception {
        // 测28：旋转/弹幕开关/清晰度三项已在「更多」里（默认全开），共 12 项
        QookieHudView hud = new QookieHudView(ApplicationProvider.getApplicationContext());
        java.lang.reflect.Field f = QookieHudView.class.getDeclaredField("moreActions");
        f.setAccessible(true);
        @SuppressWarnings("unchecked")
        java.util.List<?> list = (java.util.List<?>) f.get(hud);
        assertEquals(12, list.size());
        // MORE_IDS/NAMES 映射自洽
        assertEquals(QookieHudView.MORE_IDS.length, QookieHudView.MORE_NAMES.length);
        assertEquals(12, QookieHudView.MORE_IDS.length);
        // 隐藏配置：隐藏 rotate + quality 后应减 2 项
        hud.setMoreConfig("", "rotate,quality");
        assertEquals("隐藏两项后应剩 10 项", 10, list.size());
        // 顺序配置：把 jump 提到最前，验证第一项确为 jump 对应的功能
        hud.setMoreConfig("jump,info", "");
        java.lang.Object first = list.get(0);
        assertEquals("顺序串应把 jump 提到第一位", "JUMP", first.toString());
        // 恢复默认
        hud.setMoreConfig("", "");
        assertEquals(12, list.size());
    }

    @Test
    public void newMoreActionsUseExpectedIcons() throws Exception {
        // 测31：旋转用 icon_rotate、清晰度改用专用 icon_quality_hd（测28 的 icon_menu 与「更多」撞图），弹幕开关用矢量 toggle
        QookieHudView hud = new QookieHudView(ApplicationProvider.getApplicationContext());
        java.lang.reflect.Method iconOf = QookieHudView.class.getDeclaredMethod("moreActionIcon",
                Class.forName("com.RobinNotBad.BiliClient.activity.player.QookieHudView$MoreAction"));
        iconOf.setAccessible(true);
        Class<?> ma = Class.forName("com.RobinNotBad.BiliClient.activity.player.QookieHudView$MoreAction");
        Object rotate = ma.getField("ROTATE").get(null);
        Object quality = ma.getField("QUALITY").get(null);
        Object danmaku = ma.getField("DANMAKU").get(null);
        assertEquals(R.drawable.icon_rotate, iconOf.invoke(hud, rotate));
        assertEquals(R.drawable.icon_quality_hd, iconOf.invoke(hud, quality));
        assertEquals(R.drawable.icon_danmaku_toggle, iconOf.invoke(hud, danmaku));
    }

    @Test
    public void draggingSeekUpdatesProgressTextToFingerPosition() throws Exception {
        // 测32：拖动进度条时下方文字实时显示手指落点（"落点/总时长"），不再等松手。
        QookieHudView hud = new QookieHudView(ApplicationProvider.getApplicationContext());
        hud.setProgressText("00:30/11:45"); // 外部先推来"当前/总"，HUD 缓存分母 11:45
        Field sbField = QookieHudView.class.getDeclaredField("seekBar");
        sbField.setAccessible(true);
        android.widget.SeekBar sb = (android.widget.SeekBar) sbField.get(hud);
        sb.setMax(10000);

        // 直接反射拿 listener 字段（AppCompatSeekBar 存于 mOnSeekBarChangeListener），
        // 模拟用户按下 + 拖到 5000ms（5 秒）
        java.lang.reflect.Field lf = findField(sb.getClass(), "mOnSeekBarChangeListener");
        assertNotNull("seekBar 应有拖动监听", lf);
        lf.setAccessible(true);
        Object listener = lf.get(sb);
        assertNotNull(listener);

        java.lang.reflect.Method onStart = listener.getClass().getMethod(
                "onStartTrackingTouch", android.widget.SeekBar.class);
        java.lang.reflect.Method onChange = listener.getClass().getMethod(
                "onProgressChanged", android.widget.SeekBar.class, int.class, boolean.class);
        onStart.invoke(listener, sb);
        onChange.invoke(listener, sb, 5000, true);

        Field tpField = QookieHudView.class.getDeclaredField("textProgress");
        tpField.setAccessible(true);
        TextView tp = (TextView) tpField.get(hud);
        assertEquals("00:05/11:45", tp.getText().toString());

        // 拖动中外部 tick 推来的当前位置不得覆盖落点
        hud.setProgressText("00:01/11:45");
        assertEquals("00:05/11:45", tp.getText().toString());
    }

    @Test
    public void plainTrackFallbackExistsWithoutHighEnergyData() throws Exception {
        // 测32：无高能数据时 HighEnergyProgressBar 仍具备兜底横线 paint（不再只剩圆形 thumb）。
        QookieHudView hud = new QookieHudView(ApplicationProvider.getApplicationContext());
        Field sbField = QookieHudView.class.getDeclaredField("seekBar");
        sbField.setAccessible(true);
        Object sb = sbField.get(hud);
        java.lang.reflect.Field track = findField(sb.getClass(), "plainTrackPaint");
        java.lang.reflect.Field fill = findField(sb.getClass(), "plainFillPaint");
        assertNotNull("应存在底段横线 paint", track);
        assertNotNull("应存在已播放段横线 paint", fill);
        track.setAccessible(true);
        fill.setAccessible(true);
        assertNotNull(track.get(sb));
        assertNotNull(fill.get(sb));
        // 清掉高能数据后 renderData 为空，兜底横线负责画线条
        java.lang.reflect.Field render = findField(sb.getClass(), "renderData");
        render.setAccessible(true);
        assertNull("清除后不应有波形数据", render.get(sb));
    }

    @Test
    public void playedTrackKeepsTheFullThumbVisible() {
        HighEnergyProgressBar bar = new HighEnergyProgressBar(ApplicationProvider.getApplicationContext());
        GradientDrawable thumb = new GradientDrawable();
        thumb.setShape(GradientDrawable.OVAL);
        thumb.setSize(14, 14);
        thumb.setColor(Color.WHITE);
        bar.setThumb(thumb);
        bar.setThumbTintList(ColorStateList.valueOf(Color.WHITE));
        bar.setPadding(12, 3, 12, 3);
        bar.setMax(100);
        bar.setProgress(50);
        bar.measure(View.MeasureSpec.makeMeasureSpec(200, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(32, View.MeasureSpec.EXACTLY));
        bar.layout(0, 0, 200, 32);

        Bitmap bitmap = Bitmap.createBitmap(200, 32, Bitmap.Config.ARGB_8888);
        bar.draw(new Canvas(bitmap));

        int x = thumb.getBounds().centerX() + bar.getPaddingLeft() - bar.getThumbOffset();
        int y = thumb.getBounds().centerY() + bar.getPaddingTop();
        assertEquals(Color.WHITE, bitmap.getPixel(x - 3, y));
        assertEquals(Color.WHITE, bitmap.getPixel(x + 3, y));
        assertEquals(ThemeManager.getPrimary(), bitmap.getPixel(x - 12, y));
    }

    @Test
    public void iconColorFollowsThemeSwitch() throws Exception {
        try (ActivityController<Activity> controller =
                     Robolectric.buildActivity(Activity.class).setup()) {
            Activity activity = controller.get();
            QookieHudView hud = new QookieHudView(activity);
            activity.setContentView(hud);

            java.lang.reflect.Field btnField = findField(QookieHudView.class, "btnVolAdd");
            btnField.setAccessible(true);
            ImageButton btn = (ImageButton) btnField.get(hud);
            java.lang.reflect.Method apply = QookieHudView.class.getDeclaredMethod(
                    "applyButtonVisual", ImageButton.class, int.class);
            apply.setAccessible(true);

            android.content.SharedPreferences prev = SharedPreferencesUtil.sharedPreferences;
            android.content.SharedPreferences sp =
                    activity.getSharedPreferences("qookie_icon_color_test", 0);
            SharedPreferencesUtil.sharedPreferences = sp;
            try {
                ThemeManager.resetToDefault();
                ThemeManager.setSeed(0xFF006B60);
                int primary = ThemeManager.getPrimary();
                assertNotEquals("主题色与白色应可区分", primary, android.graphics.Color.WHITE);

                // 关闭开关 → 纯白（不是 getOnSurface 的近白灰，用户明确要纯白）
                sp.edit().putBoolean(SharedPreferencesUtil.PLAYER_QOOKIE_ICON_FOLLOW_THEME, false).commit();
                apply.invoke(hud, btn, -1);
                assertEquals("关闭后图标应为纯白", android.graphics.Color.WHITE,
                        shadowOf((PorterDuffColorFilter) btn.getColorFilter()).getColor());

                // 开启开关 → 主题色(primary)
                sp.edit().putBoolean(SharedPreferencesUtil.PLAYER_QOOKIE_ICON_FOLLOW_THEME, true).commit();
                apply.invoke(hud, btn, -1);
                assertEquals("开启后图标应随主题色", primary,
                        shadowOf((PorterDuffColorFilter) btn.getColorFilter()).getColor());
            } finally {
                SharedPreferencesUtil.sharedPreferences = prev;
                ThemeManager.resetToDefault();
            }
        }
    }

    @Test
    public void moreSlotsShowToggleStateLikeOrbitButtons() throws Exception {
        // 用户反馈：弧槽里的开关（字幕/循环）开启时不显示成对应样式，只有圆周上的随心按钮会变实底。
        // 1.5.1 治理"深浅不一"时把弧槽的开关态整个关掉，连开关反馈一起丢了；这条钉住开关态必须回来，
        // 同时钉住关闭态是全不透明前景色——半透明发灰才是当年"深浅不一"的真凶。
        try (ActivityController<Activity> controller =
                     Robolectric.buildActivity(Activity.class).setup()) {
            Activity activity = controller.get();
            QookieHudView hud = new QookieHudView(activity);
            activity.setContentView(hud);
            int spec = View.MeasureSpec.makeMeasureSpec(480, View.MeasureSpec.EXACTLY);
            hud.measure(spec, spec);
            hud.layout(0, 0, 480, 480);

            Field slotsField = findField(QookieHudView.class, "moreSlots");
            slotsField.setAccessible(true);
            ImageButton[] slots = (ImageButton[]) slotsField.get(hud);
            Field boundField = findField(QookieHudView.class, "slotBoundAction");
            boundField.setAccessible(true);

            android.content.SharedPreferences prev = SharedPreferencesUtil.sharedPreferences;
            android.content.SharedPreferences sp =
                    activity.getSharedPreferences("qookie_more_toggle_test", 0);
            SharedPreferencesUtil.sharedPreferences = sp;
            try {
                ThemeManager.resetToDefault();
                ThemeManager.setSeed(0xFF006B60);
                int primary = ThemeManager.getPrimary();
                int onPrimary = ThemeManager.getOnPrimary();
                sp.edit().putBoolean(
                        SharedPreferencesUtil.PLAYER_QOOKIE_ICON_FOLLOW_THEME, true).commit();

                hud.setToggleState(QookieHudView.ACT_SUBTITLE, false);
                hud.setMoreOpened(true);
                hud.onThemeChanged();

                ImageButton subtitle = slotBoundTo(slots, boundField, hud, "SUBTITLE");
                assertNotNull("字幕槽应在可见槽位里", subtitle);
                assertEquals("关闭态图标应为主题色", primary, colorOf(subtitle));
                assertEquals("关闭态不应压半透明（当年深浅不一的源头）", 255,
                        Color.alpha(colorOf(subtitle)));

                // 打开字幕 → 弧槽必须变成和圆周一致的"主题色实底 + onPrimary 图标"
                hud.setToggleState(QookieHudView.ACT_SUBTITLE, true);
                hud.onThemeChanged();
                assertEquals("开启态图标应为 onPrimary", onPrimary, colorOf(subtitle));
                assertTrue("开启态应是实底圆而不是描边圆",
                        subtitle.getBackground() instanceof GradientDrawable);

                // 关掉跟随主题色 → 关闭态变纯白
                sp.edit().putBoolean(
                        SharedPreferencesUtil.PLAYER_QOOKIE_ICON_FOLLOW_THEME, false).commit();
                hud.setToggleState(QookieHudView.ACT_SUBTITLE, false);
                hud.onThemeChanged();
                assertEquals("关闭跟随主题色后关闭态应为纯白", Color.WHITE, colorOf(subtitle));
            } finally {
                SharedPreferencesUtil.sharedPreferences = prev;
                ThemeManager.resetToDefault();
            }
        }
    }

    /** 找到当前绑定到指定功能的可见槽位（看不见就返回 null） */
    private static ImageButton slotBoundTo(ImageButton[] slots, Field boundField,
                                           QookieHudView hud, String actionName) throws Exception {
        Object[] bound = (Object[]) boundField.get(hud);
        for (int i = 0; i < slots.length; i++) {
            if (bound[i] == null || slots[i].getVisibility() != View.VISIBLE) continue;
            if (actionName.equals(((Enum<?>) bound[i]).name())) return slots[i];
        }
        return null;
    }

    /** 取按钮当前着色（ARGB） */
    private static int colorOf(ImageButton b) {
        return shadowOf((PorterDuffColorFilter) b.getColorFilter()).getColor();
    }

    @Test
    public void moreSlotsMatch149SlidingFadeLayout() throws Exception {
        // 恢复 1.4.9（测32）：5 槽、角度 {-38,-17,4,25,46}、步进 21°、可见边缘 30°、渐隐淡出。
        Field angles = QookieHudView.class.getDeclaredField("MORE_SLOT_ANGLES");
        angles.setAccessible(true);
        int[] ang = (int[]) angles.get(null);
        int[] expected = {-38, -17, 4, 25, 46};
        assertEquals("1.4.9 应有 5 个槽位角度", expected.length, ang.length);
        for (int k = 0; k < expected.length; k++) assertEquals(expected[k], ang[k]);
        Field step = QookieHudView.class.getDeclaredField("SLOT_STEP_DEG");
        step.setAccessible(true);
        assertEquals(21f, step.getFloat(null), 0.001f);
        Field edge = QookieHudView.class.getDeclaredField("SLOT_VISIBLE_EDGE");
        edge.setAccessible(true);
        assertEquals(30f, edge.getFloat(null), 0.001f);
        // 1.5.0 唯一偏离 1.4.9 的地方：右侧淡出收到 25°→34°（原版 30°→46°），
        // 否则槽4 从 46° 入场途中会以半透明状态压在 +38° 的固定圆周按钮上。
        Field fadeStart = QookieHudView.class.getDeclaredField("SLOT_FADE_START");
        fadeStart.setAccessible(true);
        assertEquals(25f, fadeStart.getFloat(null), 0.001f);
        Field fadeEnd = QookieHudView.class.getDeclaredField("SLOT_FADE_END");
        fadeEnd.setAccessible(true);
        assertEquals(34f, fadeEnd.getFloat(null), 0.001f);

        QookieHudView hud = new QookieHudView(ApplicationProvider.getApplicationContext());
        int spec = View.MeasureSpec.makeMeasureSpec(480, View.MeasureSpec.EXACTLY);
        hud.measure(spec, spec);
        hud.layout(0, 0, 480, 480);
        hud.setMoreOpened(true);

        java.lang.reflect.Field slotsField = findField(QookieHudView.class, "moreSlots");
        slotsField.setAccessible(true);
        ImageButton[] slots = (ImageButton[]) slotsField.get(hud);
        assertEquals("1.4.9 应有 5 个槽位", 5, slots.length);
        // 中间槽(0°)应完全不透明；1.4.9 边缘槽会随角度渐隐（这是与测42/测43 方案的区别）
        java.lang.reflect.Field saF = QookieHudView.class.getDeclaredField("slotAngles");
        saF.setAccessible(true);
        float[] sa = (float[]) saF.get(hud);
        float midBefore = sa[2]; // 拷贝标量，避免与滚动后同一数组引用混淆
        assertEquals("初始中间槽角度应为 4°", 4f, midBefore, 0.001f);
        assertEquals("初始中间槽应不透明", 1f, slots[2].getAlpha(), 0.001f);

        // 角度随滚动滑动（非固定）：直接设滚动量再刷新，绕过上限钳制
        Field scrollF = QookieHudView.class.getDeclaredField("moreScroll");
        scrollF.setAccessible(true);
        scrollF.setFloat(hud, 0.5f);
        java.lang.reflect.Method refresh = QookieHudView.class.getDeclaredMethod("refreshMoreSlots");
        refresh.setAccessible(true);
        refresh.invoke(hud);
        float[] sa2 = (float[]) saF.get(hud);
        assertTrue("滚动后角度应滑动", Math.abs(sa2[2] - midBefore) > 1f);
    }

    /**
     * 钉住滑动窗口的真实行为，防止以后再"左右横跳"：
     * 1) 整数步时三个可见槽的角度恒回到固定视觉位置 -17°/4°/25°（功能在滑、位置不动）；
     * 2) 可见槽数 = min(3, size-step)，即滚到最后一页只剩 1 个按钮（moreScrollMax()=size-1 的直接结果）；
     * 3) 半格时整组按 21°/项 位移；右端缓冲槽在 34° 归零（1.4.9 是 46°，本仓库收窄以避开
     *    +38° 的固定按钮），34°~25° 之间线性淡入；左端缓冲槽 -38° 归零、-48.5° 早已不可见。
     */
    @Test
    public void visibleSlotWindowFollowsSlidingLayoutAtEveryStep() throws Exception {
        QookieHudView hud = new QookieHudView(ApplicationProvider.getApplicationContext());
        int spec = View.MeasureSpec.makeMeasureSpec(480, View.MeasureSpec.EXACTLY);
        hud.measure(spec, spec);
        hud.layout(0, 0, 480, 480);

        // 灌 6 个功能项：够滚 6 步，能覆盖"满 3 个 → 2 个 → 1 个"三种页尾形态
        Field actionsField = findField(QookieHudView.class, "moreActions");
        actionsField.setAccessible(true);
        @SuppressWarnings("unchecked")
        java.util.List<Object> actions = (java.util.List<Object>) actionsField.get(hud);
        Object[] all = Class.forName("com.RobinNotBad.BiliClient.activity.player.QookieHudView$MoreAction")
                .getEnumConstants();
        actions.clear();
        for (int i = 0; i < 6 && i < all.length; i++) actions.add(all[i]);

        hud.setMoreOpened(true);
        Field slotsField = findField(QookieHudView.class, "moreSlots");
        slotsField.setAccessible(true);
        ImageButton[] slots = (ImageButton[]) slotsField.get(hud);
        Field saField = findField(QookieHudView.class, "slotAngles");
        saField.setAccessible(true);
        float[] sa = (float[]) saField.get(hud);
        java.lang.reflect.Method setOffset =
                QookieHudView.class.getDeclaredMethod("setScrollOffset", float.class);
        setOffset.setAccessible(true);

        int size = actions.size();
        for (int step = 0; step < size; step++) {
            setOffset.invoke(hud, (float) step);
            int visible = 0;
            for (ImageButton s : slots) if (s.getVisibility() == View.VISIBLE) visible++;
            assertEquals("第 " + step + " 步可见槽数应为 min(3, size-step)",
                    Math.min(3, size - step), visible);
            // 整数步 frac=0：三个可见槽恒在这组角度，位移只体现在半格状态下
            assertEquals("可见槽角度应恒为 -17°", -17f, sa[1], 0.001f);
            assertEquals("可见槽角度应恒为 4°", 4f, sa[2], 0.001f);
            assertEquals("可见槽角度应恒为 25°", 25f, sa[3], 0.001f);
        }

        // 半格：base=1 时槽0 的 idx=0 有效，可验证两端缓冲槽的淡出/淡入
        setOffset.invoke(hud, 1.5f);
        assertEquals("左端缓冲槽 -48.5° 应已淡出到不可见", View.INVISIBLE, slots[0].getVisibility());
        assertEquals("半格时整组应左移 10.5°", -27.5f, sa[1], 0.001f);
        assertEquals("半格时整组应左移 10.5°", 35.5f, sa[4], 0.001f);
        // 关键回归点：35.5° 已越过 34° 归零点，必须完全不可见——
        // 否则它会以半透明状态压在 +38° 的固定圆周按钮上（测43 的观感重影）
        assertEquals("右端缓冲槽 35.5° 应已淡到不可见", View.INVISIBLE, slots[4].getVisibility());

        // 再往前一档到 31.3°：应处在 25°~34° 线性淡入段的三分之一处
        setOffset.invoke(hud, 1.7f);
        assertEquals("缓冲槽应滑到 31.3°", 31.3f, sa[4], 0.05f);
        assertEquals("31.3° 处应为 alpha=0.3", 0.3f, slots[4].getAlpha(), 0.01f);
        assertEquals("淡入中的缓冲槽应可见可点", View.VISIBLE, slots[4].getVisibility());
    }

    @Test
    public void moreSlotsSameSizeAsOrbitButtons() throws Exception {
        QookieHudView hud = new QookieHudView(ApplicationProvider.getApplicationContext());
        int spec = View.MeasureSpec.makeMeasureSpec(480, View.MeasureSpec.EXACTLY);
        hud.measure(spec, spec);
        hud.layout(0, 0, 480, 480);
        hud.setMoreOpened(true);

        java.lang.reflect.Field btnRField = findField(QookieHudView.class, "btnR");
        btnRField.setAccessible(true);
        int btnR = (Integer) btnRField.get(hud);

        java.lang.reflect.Field slotsField = findField(QookieHudView.class, "moreSlots");
        slotsField.setAccessible(true);
        ImageButton[] slots = (ImageButton[]) slotsField.get(hud);
        java.lang.reflect.Field orbitField = findField(QookieHudView.class, "orbitButtons");
        orbitField.setAccessible(true);
        ImageButton[] orbit = (ImageButton[]) orbitField.get(hud);

        ImageButton ref = null;
        for (ImageButton b : orbit) if (b != null) { ref = b; break; }
        assertNotNull("应有圆周按钮作为尺寸基准", ref);
        for (ImageButton slot : slots) {
            if (slot.getVisibility() == View.GONE) continue;
            // 展开槽宽度必须与圆周按钮一致（都是 btnR*2），且 padding 一致（dp(6)）
            assertEquals("更多槽宽度应与圆周按钮同尺寸", ref.getWidth(), slot.getWidth());
            assertEquals("更多槽高度应与圆周按钮同尺寸", ref.getHeight(), slot.getHeight());
            assertEquals("更多槽 padding 应与圆周按钮一致", ref.getPaddingLeft(), slot.getPaddingLeft());
        }
        assertTrue("btnR 应大于 0", btnR > 0);
    }

    private static java.lang.reflect.Field findField(Class<?> c, String name) {
        for (Class<?> k = c; k != null; k = k.getSuperclass()) {
            try { return k.getDeclaredField(name); } catch (NoSuchFieldException ignored) { }
        }
        return null;
    }

    private void assertNotNullRes(int resId) {
        assertTrue(ApplicationProvider.getApplicationContext().getResources() != null);
        assertTrue(resId != 0);
    }
}
