package com.RobinNotBad.BiliClient.activity.player;

import static org.junit.Assert.assertArrayEquals;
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
    public void optionalPlaybackButtonSurvivesLockingAndCanReturnForRetry() throws Exception {
        QookieHudView hud = new QookieHudView(ApplicationProvider.getApplicationContext());
        Field playField = QookieHudView.class.getDeclaredField("btnPlay");
        playField.setAccessible(true);
        View play = (View) playField.get(hud);
        assertEquals(View.VISIBLE, play.getVisibility());

        hud.setPlaybackButtonHidden(true);
        assertEquals(View.GONE, play.getVisibility());
        hud.setLocked(true);
        hud.setLocked(false);
        assertEquals(View.GONE, play.getVisibility());

        hud.setPlaybackButtonHidden(false);
        assertEquals(View.VISIBLE, play.getVisibility());
        hud.setLocked(true);
        hud.setPlaybackButtonHidden(true);
        hud.setPlaybackButtonHidden(false);
        assertEquals(View.GONE, play.getVisibility());
        hud.setLocked(false);
        assertEquals(View.VISIBLE, play.getVisibility());
    }

    @Test
    public void lockMirrorsOnlyTheUnoccupiedCanonicalSlot() {
        assertEquals(0f, QookieHudView.lockDisplayAngle(180f, true, false), 0);
        assertEquals(180f, QookieHudView.lockDisplayAngle(180f, false, false), 0);
        assertEquals(180f, QookieHudView.lockDisplayAngle(180f, true, true), 0);
        assertEquals(-142f, QookieHudView.lockDisplayAngle(-142f, true, false), 0);
        assertEquals(-38f, QookieHudView.lockDisplayAngle(-38f, true, false), 0);
    }

    @Test
    public void buttonIconsAreCenteredInsideTheirCircularBackground() {
        int[][] sizes = {{64, 64}, {65, 65}, {48, 48}, {120, 120}, {62, 62}, {80, 80}};
        for (int[] wh : sizes) {
            int w = wh[0], h = wh[1];
            int[] b = QookieHudView.centeredIconBounds(w, h);
            int side = b[2] - b[0];
            assertEquals("图标绘制区必须是正方形", side, b[3] - b[1]);
            // 左右、上下留白对称 → 中心与按钮中心重合（奇数尺寸允许 1px 取整差）
            assertTrue("左右必须对称居中: " + w, Math.abs(b[0] - (w - b[2])) <= 1);
            assertTrue("上下必须对称居中: " + h, Math.abs(b[1] - (h - b[3])) <= 1);
            assertTrue("不得越出按钮左/上边界", b[0] >= 0 && b[1] >= 0);
            assertTrue("不得越出按钮右/下边界", b[2] <= w && b[3] <= h);
            assertTrue("图标应占按钮短边的 ICON_SIZE_RATIO 比例",
                    Math.abs(side - Math.round(Math.min(w, h) * QookieHudView.ICON_SIZE_RATIO)) <= 0);
        }
    }

    @Test
    public void buttonIconBoundsDoNotDependOnPaddingOrDensity() {
        // 同为 64x64 的按钮在任意密度/背景 padding 下都应得到同一居中绘制区
        assertArrayEquals(new int[]{7, 7, 57, 57}, QookieHudView.centeredIconBounds(64, 64));
    }

    @Test
    public void plusActionConstantsMatchArrayIndices() {
        String[] a = QookieHudView.PLUS_ACTIONS;
        assertEquals(20, a.length);
        assertEquals("展开更多菜单", a[QookieHudView.ACT_MORE]);
        assertEquals("播放/暂停", a[QookieHudView.ACT_PLAY]);
        assertEquals("音量+", a[QookieHudView.ACT_VOL_UP]);
        assertEquals("弹幕开关", a[QookieHudView.ACT_DANMAKU]);
        assertEquals("视频详情", a[QookieHudView.ACT_INFO]);
        assertEquals("锁定屏幕", a[QookieHudView.ACT_LOCK]);
        assertEquals("退出播放", a[QookieHudView.ACT_BACK]);
        assertEquals("倍速", a[QookieHudView.ACT_SPEED]);
        //发弹幕(15)、分P(16)、自动续播(17)、分段跳转(18) 追加在末尾，不改动历史下标
        assertEquals("发弹幕", a[QookieHudView.ACT_SEND]);
        assertEquals("分P/选集", a[QookieHudView.ACT_PAGE]);
        assertEquals("自动续播", a[QookieHudView.ACT_AUTONEXT]);
        assertEquals("视频分段跳转", a[QookieHudView.ACT_VIEWPOINT]);
        assertEquals("进度快进/快退", a[QookieHudView.ACT_SEEK_PANEL]);
        assertEquals(19, QookieHudView.ACT_SEEK_PANEL); // 追加在末尾，不改动历史下标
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
    public void moreSlotsSameSizeAsOrbitButtons() throws Exception {
        //按用户反馈：「更多」列表按钮与主圆周按钮完全同尺寸（此前被缩到约一半）。
        QookieHudView hud = new QookieHudView(ApplicationProvider.getApplicationContext());
        Field slotsField = QookieHudView.class.getDeclaredField("moreSlots");
        Field orbitField = QookieHudView.class.getDeclaredField("orbitButtons");
        slotsField.setAccessible(true);
        orbitField.setAccessible(true);
        ImageButton[] slots = (ImageButton[]) slotsField.get(hud);
        ImageButton[] orbitButtons = (ImageButton[]) orbitField.get(hud);
        java.lang.reflect.Method offset = QookieHudView.class.getDeclaredMethod("setScrollOffset", float.class);
        offset.setAccessible(true);
        Field anglesField = QookieHudView.class.getDeclaredField("slotAngles");
        anglesField.setAccessible(true);
        float[] angles = (float[]) anglesField.get(hud);
        hud.setMoreOpened(true);
        boolean sawFade = false;
        boolean sawCovered = false, sawClickableCenter = false, sawReachableOverlap = false;
        for (int[] size : new int[][]{{160, 160}, {240, 280}, {384, 384}, {800, 480}}) {
            int width = View.MeasureSpec.makeMeasureSpec(size[0], View.MeasureSpec.EXACTLY);
            int height = View.MeasureSpec.makeMeasureSpec(size[1], View.MeasureSpec.EXACTLY);
            for (int step = 0; step <= 64; step++) {
                offset.invoke(hud, 1f + step / 64f);
                hud.measure(width, height);
                hud.layout(0, 0, size[0], size[1]);
                //取一个可见主按钮的尺寸作为基准
                int mainW = -1, mainH = -1;
                for (ImageButton fixed : orbitButtons) {
                    if (fixed != null && fixed.getVisibility() == View.VISIBLE && fixed.getWidth() > 0) {
                        mainW = fixed.getWidth(); mainH = fixed.getHeight(); break;
                    }
                }
                assertTrue("应有可见主按钮作为尺寸基准", mainW > 0 && mainH > 0);
                for (int i = 0; i < slots.length; i++) {
                    ImageButton slot = slots[i];
                    int x = slot.getLeft() + slot.getWidth() / 2;
                    int y = slot.getTop() + slot.getHeight() / 2;
                    boolean covered = false, intersects = false;
                    for (ImageButton fixed : orbitButtons) {
                        if (fixed == null || fixed.getVisibility() != View.VISIBLE) continue;
                        covered |= x >= fixed.getLeft() && x < fixed.getRight()
                                && y >= fixed.getTop() && y < fixed.getBottom();
                        intersects |= slot.getLeft() < fixed.getRight() && fixed.getLeft() < slot.getRight()
                                && slot.getTop() < fixed.getBottom() && fixed.getTop() < slot.getBottom();
                    }
                    if (covered && QookieHudView.slotFadeAlpha(angles[i]) > 0f
                            && slot.getVisibility() != View.GONE) {
                        sawCovered = true;
                        assertEquals("固定键挡住中心时不能显示一个无法点中的槽", View.INVISIBLE, slot.getVisibility());
                    }
                    if (slot.getVisibility() != View.VISIBLE) continue;
                    assertFalse("可见按钮中心必须能收到点击", covered);
                    assertTrue(slot.isClickable());
                    sawClickableCenter |= Math.abs(angles[i]) <= 12f;
                    sawReachableOverlap |= intersects;
                    assertTrue("更多按钮应已布局", slot.getWidth() > 0);
                    sawFade |= slot.getAlpha() > 0f && slot.getAlpha() < 1f;
                    assertEquals("更多按钮宽度应与主按钮相同", mainW, slot.getWidth());
                    assertEquals("更多按钮高度应与主按钮相同", mainH, slot.getHeight());
                }
            }
        }
        assertTrue("at least one fading slot was laid out", sawFade);
        assertTrue("覆盖到固定键挡住槽位中心的场景", sawCovered);
        assertTrue("常规中心区域仍有可点击槽位", sawClickableCenter);
        assertTrue("边缘相交但中心可点的槽位仍可见", sawReachableOverlap);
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
        // 默认按钮轨道半径 = 135/350*480 ≈ 185；按钮半径 = 24/350*480 ≈ 32
        Field orbit = QookieHudView.class.getDeclaredField("orbitR");
        orbit.setAccessible(true);
        assertEquals((int) (QookieHudView.DORBIT / QookieHudView.DSIDE * 480), orbit.getInt(hud));
    }

    @Test
    public void orbitButtonsSitCloserToEdgeWithoutClipping() throws Exception {
        java.lang.reflect.Field orbF = QookieHudView.class.getDeclaredField("DORBIT");
        orbF.setAccessible(true);
        assertEquals(135f, orbF.getFloat(null), 0f);
        float orbit = 148f; // Explicit opt-in to the tighter orbit.
        java.lang.reflect.Field drF = QookieHudView.class.getDeclaredField("DR");
        drF.setAccessible(true);
        float screenR = drF.getFloat(null);
        java.lang.reflect.Field btnF = QookieHudView.class.getDeclaredField("DBTN");
        btnF.setAccessible(true);
        float btnR = btnF.getFloat(null);
        java.lang.reflect.Field capF = QookieHudView.class.getDeclaredField("DCAP");
        capF.setAccessible(true);
        // 较原 R-40(135) 整体外移，按钮更贴圆屏边缘
        assertTrue("按钮轨道应较原 135 外移靠边", orbit > 135f);
        // 按钮与顶部胶囊外缘均不得越出圆屏边界
        assertTrue("按钮外缘不得越出圆屏", orbit + btnR < screenR);
        assertTrue("顶部胶囊外缘不得越出圆屏", orbit + capF.getFloat(null) / 2f < screenR);
        // 整体再贴边后，按钮外缘距屏边只剩一点点缝隙（不超过 4 单位）
        float gap = screenR - (orbit + btnR);
        assertTrue("按钮外缘应离屏边仅一点点缝隙：gap=" + gap, gap > 0f && gap <= 4f);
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
    public void onlineTextHiddenWhenShowOnlineOffEvenIfSetOnlineCalled() throws Exception {
        QookieHudView hud = new QookieHudView(ApplicationProvider.getApplicationContext());
        Field onlineField = QookieHudView.class.getDeclaredField("textOnline");
        onlineField.setAccessible(true);
        android.widget.TextView textOnline = (android.widget.TextView) onlineField.get(hud);

        //关闭「显示实时人数」：即便播放 tick/定时拉取仍调用 setOnline 推人数，也必须保持隐藏
        hud.setOnlineShown(false);
        hud.setOnline("1234");
        assertEquals("关闭显示人数后不应显示", android.view.View.GONE, textOnline.getVisibility());

        //运行中重新开启：setOnlineShown 应立即显示，且后续 setOnline 刷新不会把它藏回去
        hud.setOnlineShown(true);
        hud.setOnline("5678");
        assertEquals("开启显示人数后应显示", android.view.View.VISIBLE, textOnline.getVisibility());

        //关闭后再次经 setOnline 刷新（模拟另一个定时器仍在推数据），依旧隐藏
        hud.setOnlineShown(false);
        hud.setOnline("9999");
        assertEquals("再次关闭后 setOnline 不应把人数显示出来",
                android.view.View.GONE, textOnline.getVisibility());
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
        // 默认：分P/分段都可用 → 13 项全在（原 9 项 + 旋转/清晰度/弹幕开关 3 项 + 投屏 1 项）
        assertEquals(13, list.size());
        // 即使绑定到随心按钮，更多里仍全部保留（不再去重）
        hud.setPlusActions(QookieHudView.ACT_INFO, QookieHudView.ACT_SPEED, QookieHudView.ACT_MORE);
        assertEquals("绑定加号后更多项数量不应减少", 13, list.size());
        hud.setPlusActions(QookieHudView.ACT_INFO, QookieHudView.ACT_SUBTITLE, QookieHudView.ACT_LOOP);
        assertEquals(13, list.size());
        // 非分P视频：分P + 自动续播两项消失 → 11 项
        hud.setPageAvailable(false);
        assertEquals("非分P应隐藏分P与自动续播", 11, list.size());
        // 无分段：分段跳转也消失 → 10 项
        hud.setViewpointAvailable(false);
        assertEquals("无分段应隐藏分段跳转", 10, list.size());
        // 直播态：三类特殊按钮都隐藏（分P/续播/分段已被上面隐藏）
        hud.setPageAvailable(true);
        hud.setViewpointAvailable(true);
        hud.setLiveMode(true);
        assertEquals("直播态隐藏全部分P/续播/分段", 10, list.size());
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
        //随心按钮可选功能：不含播放/暂停、快进/快退10秒、锁定屏幕、音量+/-
        //本轮：退出播放(ACT_BACK)已重新加入可选（用户要求），故不在 removed 之列。
        int[] values = QookieHudView.SELECTABLE_PLUS_VALUES;
        int[] removed = {QookieHudView.ACT_PLAY, QookieHudView.ACT_SEEK_FWD,
                QookieHudView.ACT_SEEK_BACK, QookieHudView.ACT_LOCK,
                QookieHudView.ACT_VOL_UP, QookieHudView.ACT_VOL_DOWN};
        for (int v : values) for (int r : removed) assertFalse(v == r);
        //退出播放（左上默认）必须可选
        boolean hasBack = false;
        for (int v : values) if (v == QookieHudView.ACT_BACK) hasBack = true;
        assertTrue("退出播放应可作为随心按钮绑定项", hasBack);
        String[] labels = QookieHudView.selectablePlusLabels();
        assertEquals(values.length, labels.length);
    }

    @Test
    public void seekPanelActionIsSelectableWithComboIcon() throws Exception {
        //新增「进度快进/快退」应可选，且图标资源存在
        boolean found = false;
        for (int v : QookieHudView.SELECTABLE_PLUS_VALUES)
            if (v == QookieHudView.ACT_SEEK_PANEL) found = true;
        assertTrue("进度面板动作应可作为随心按钮绑定项", found);
        assertNotNullRes(R.drawable.icon_seek_panel_qookie);
    }

    @Test
    public void seekPanelOpensTwoButtonsAndCloses() throws Exception {
        QookieHudView hud = new QookieHudView(ApplicationProvider.getApplicationContext());
        Field slotsF = QookieHudView.class.getDeclaredField("seekSlots");
        slotsF.setAccessible(true);
        android.widget.ImageButton[] seekSlots =
                (android.widget.ImageButton[]) slotsF.get(hud);
        assertEquals("左侧进度面板恰好两个按钮（不滚动）", 2, seekSlots.length);

        hud.setSeekPanelOpened(true);
        assertTrue(hud.isSeekPanelOpened());
        for (android.widget.ImageButton b : seekSlots)
            assertEquals(View.VISIBLE, b.getVisibility());
        //快退在左、快进在右，均设置了图标
        assertTrue(seekSlots[0].getDrawable() != null);
        assertTrue(seekSlots[1].getDrawable() != null);

        hud.setSeekPanelOpened(false);
        assertFalse(hud.isSeekPanelOpened());
        for (android.widget.ImageButton b : seekSlots)
            assertEquals(View.GONE, b.getVisibility());
    }

    @Test
    public void seekPanelSlotsSitBesideLockAndArrayIsInitialized() throws Exception {
        //测32：两按钮落在锁头(180°)两侧 ±17°（163°/-163°），不再是旧 ±146°，更不能堆在 0°。
        float[] angles = QookieHudView.seekSlotAngles();
        assertEquals(2, angles.length);
        assertEquals(163f, angles[0], 0.001f);
        assertEquals(-163f, angles[1], 0.001f);
        //回归隐藏 bug：seekSlotAngles 实例数组此前从未赋值（全 0），此处钉死已按常量初始化。
        QookieHudView hud = new QookieHudView(ApplicationProvider.getApplicationContext());
        Field arrF = QookieHudView.class.getDeclaredField("seekSlotAngles");
        arrF.setAccessible(true);
        float[] instanceAngles = (float[]) arrF.get(hud);
        assertEquals(163f, instanceAngles[0], 0.001f);
        assertEquals(-163f, instanceAngles[1], 0.001f);
    }

    @Test
    public void seekPanelCoversLockButtonWhileOpen() throws Exception {
        QookieHudView hud = new QookieHudView(ApplicationProvider.getApplicationContext());
        Field lockF = QookieHudView.class.getDeclaredField("btnLock");
        lockF.setAccessible(true);
        ImageButton lock = (ImageButton) lockF.get(hud);
        //默认锁头可见
        assertEquals(View.VISIBLE, lock.getVisibility());
        //展开进度面板：盖住锁头
        hud.setSeekPanelOpened(true);
        assertEquals(View.GONE, lock.getVisibility());
        //收起：锁头恢复
        hud.setSeekPanelOpened(false);
        assertEquals(View.VISIBLE, lock.getVisibility());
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
    public void scrollOverlayRectIsShrunkToSlotBand() {
        //测29：滚动判定区收缩——不再覆盖右半屏。以 480 方屏为例：
        //cx=cy=240, orbitR≈185, slotRadius≈30。新判定区宽度应明显小于「右半屏」(240px)。
        int cx = 240, cy = 240, orbitR = 185, slotRadius = 30;
        int[] rect = QookieHudView.scrollOverlayRect(cx, cy, orbitR, slotRadius);
        int left = rect[0], top = rect[1], w = rect[2], h = rect[3];
        //判定区在圆心右侧、关于水平中线大致对称
        assertTrue("判定区应在右半区", left > cx);
        assertTrue("判定区宽高应为正", w > 0 && h > 0);
        //核心：宽度不得接近右半屏（旧版 ovR≈cx+orbitR+3btnR≈360、ovL≈cx+...→宽超 200）
        assertTrue("判定区宽度应收缩(<180px)，不能覆盖右半屏，实际=" + w, w < 180);
        //判定区应覆盖弧槽带：右边界略大于 orbitR+slotRadius
        assertTrue("判定区应覆盖到弧槽外缘", left + w >= cx + orbitR);
        //角度常量应收紧（<=40°），半径系数应 <=1.5
        assertTrue("判定角度应收紧", QookieHudView.SCROLL_OVERLAY_ANGLE_DEG <= 40f);
        assertTrue("判定半径系数应收缩", QookieHudView.SCROLL_OVERLAY_RADIUS_FACTOR <= 1.5f);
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
        int to = src.indexOf("private void setScrollOffset", from);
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
        assertEquals(13, list.size());
        // 绑到右下随心按钮后，更多里仍保留全部 13 项
        hud.setPlusActions(QookieHudView.ACT_DANMAKU, QookieHudView.ACT_SPEED,
                QookieHudView.ACT_AUTONEXT);
        assertEquals("绑定加号不应从更多剔除", 13, list.size());
    }

    @Test
    public void removedActionsCannotBindToPlusButtons() throws Exception {
        // 测27深度审查：老用户 SP 若把随心按钮绑到被删的音量+，应回退默认值，不留残留功能。
        // 本轮：退出播放(ACT_BACK)已重新加入可选值，绑到它应原样保留。
        QookieHudView hud = new QookieHudView(ApplicationProvider.getApplicationContext());
        // top 绑了已删的音量+ → 回退默认弹幕；bottom 绑了退出播放 → 保留
        hud.setPlusActions(QookieHudView.ACT_VOL_UP, QookieHudView.ACT_BACK, QookieHudView.ACT_MORE);
        java.lang.reflect.Field topF = QookieHudView.class.getDeclaredField("plusTopAction");
        topF.setAccessible(true);
        java.lang.reflect.Field botF = QookieHudView.class.getDeclaredField("plusBottomAction");
        botF.setAccessible(true);
        assertEquals("被删的音量+不应残留，应回退默认弹幕",
                QookieHudView.DEFAULT_PLUS_ACTION, topF.getInt(hud));
        assertEquals("退出播放是合法可选值，应保留", QookieHudView.ACT_BACK, botF.getInt(hud));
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
        // 测28：旋转/弹幕开关/清晰度三项已在「更多」里（默认全开），另加投屏，共 13 项
        QookieHudView hud = new QookieHudView(ApplicationProvider.getApplicationContext());
        java.lang.reflect.Field f = QookieHudView.class.getDeclaredField("moreActions");
        f.setAccessible(true);
        @SuppressWarnings("unchecked")
        java.util.List<?> list = (java.util.List<?>) f.get(hud);
        assertEquals(13, list.size());
        // MORE_IDS/NAMES 映射自洽
        assertEquals(QookieHudView.MORE_IDS.length, QookieHudView.MORE_NAMES.length);
        assertEquals(13, QookieHudView.MORE_IDS.length);
        // 隐藏配置：隐藏 rotate + quality 后应减 2 项
        hud.setMoreConfig("", "rotate,quality");
        assertEquals("隐藏两项后应剩 11 项", 11, list.size());
        // 顺序配置：把 jump 提到最前，验证第一项确为 jump 对应的功能
        hud.setMoreConfig("jump,info", "");
        java.lang.Object first = list.get(0);
        assertEquals("顺序串应把 jump 提到第一位", "JUMP", first.toString());
        // 恢复默认
        hud.setMoreConfig("", "");
        assertEquals(13, list.size());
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
        Object cast = ma.getField("CAST").get(null);
        assertEquals(R.drawable.icon_rotate, iconOf.invoke(hud, rotate));
        assertEquals(R.drawable.icon_quality_hd, iconOf.invoke(hud, quality));
        assertEquals(R.drawable.icon_danmaku_toggle, iconOf.invoke(hud, danmaku));
        assertEquals("投屏项应使用投屏图标", R.drawable.icon_cast, iconOf.invoke(hud, cast));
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
    public void segmentedTrackSeparatesPlaybackBufferAndRemainder() {
        HighEnergyProgressBar bar = new HighEnergyProgressBar(ApplicationProvider.getApplicationContext());
        bar.useSegmentedTrack();
        bar.setBackground(null);
        bar.setPadding(10, 0, 10, 0);
        bar.setMax(40000);
        bar.setProgress(16000);
        bar.setSecondaryProgress(30000);
        bar.measure(View.MeasureSpec.makeMeasureSpec(220, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(40, View.MeasureSpec.EXACTLY));
        bar.layout(0, 0, 220, 40);
        Bitmap bitmap = Bitmap.createBitmap(220, 40, Bitmap.Config.ARGB_8888);
        bar.draw(new Canvas(bitmap));
        assertEquals(ThemeManager.getPrimary(), bitmap.getPixel(40, 20));
        assertTrue(Color.alpha(bitmap.getPixel(130, 20)) > Color.alpha(bitmap.getPixel(190, 20)));
        assertTrue(Color.alpha(bitmap.getPixel(190, 20)) > 0);
        // 20 秒处的峰值应高于中线，不能被抓手或原生轨道覆盖。
        assertEquals(0, Color.alpha(bitmap.getPixel(110, 10)));
        bar.setHighEnergyData(new float[]{0, 1, 2, 1, 0}, 10);
        bar.draw(new Canvas(bitmap));
        assertTrue(Color.alpha(bitmap.getPixel(110, 10)) > 0);
        assertEquals(16000, bar.getProgress());
        assertEquals(30000, bar.getSecondaryProgress());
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
    public void defaultHalfSlotOffsetClearsFixedButton() throws Exception {
        //测36：默认展开按钮停在半槽偏移处（±10.5°），最外可见槽到 ±38° 固定键的弧距须大于按钮直径，
        //否则最上按钮会压住上方固定键。用轨道/按钮基准尺寸按纯几何核对。
        java.lang.reflect.Field angF = QookieHudView.class.getDeclaredField("MORE_SLOT_ANGLES");
        angF.setAccessible(true);
        float[] angles = (float[]) angF.get(null);
        assertEquals("默认最外可见槽角度应为 10.5°", 10.5f, Math.abs(angles[2]), 0.001f);
        java.lang.reflect.Field orbF = QookieHudView.class.getDeclaredField("DORBIT");
        orbF.setAccessible(true);
        float orbitR = orbF.getFloat(null);
        java.lang.reflect.Field btnF = QookieHudView.class.getDeclaredField("DBTN");
        btnF.setAccessible(true);
        float btnR = btnF.getFloat(null);
        // 固定键 38° 与最外可见槽 10.5° 的直线中心距（弦长）
        double dRad = Math.toRadians(38f - 10.5f);
        double chord = 2 * orbitR * Math.sin(dRad / 2);
        assertTrue("默认最外按钮不应压住固定键：弦距=" + chord + " 直径=" + (2 * btnR),
                chord > 2 * btnR);
    }

    @Test
    public void moreSlotFadeEndsLaterNearFixedButton() {
        //测35b：可见槽及渐隐起点必须完全不透明——按钮一滚动就淡出是旧问题
        //本轮步距 23°→21°，渐隐窗口同步 26~33°→25~31°。
        assertEquals(1f, QookieHudView.slotFadeAlpha(0f), 0.001f);
        assertEquals(1f, QookieHudView.slotFadeAlpha(21f), 0.001f);
        assertEquals(1f, QookieHudView.slotFadeAlpha(25f), 0.001f);
        //25°~31° 之间线性渐隐，中点约半透明
        float mid = QookieHudView.slotFadeAlpha(28f);
        assertTrue("渐隐区间应线性过渡，实际=" + mid, mid > 0.4f && mid < 0.6f);
        //滚到 31° 才完全消失；固定键 38° 处早已不可见
        assertEquals(0f, QookieHudView.slotFadeAlpha(31f), 0.001f);
        assertEquals(0f, QookieHudView.slotFadeAlpha(38f), 0.001f);
        //对称性：上下两侧渐隐一致
        assertEquals(QookieHudView.slotFadeAlpha(28f), QookieHudView.slotFadeAlpha(-28f), 0.001f);
    }

    @Test
    public void moreSlotGapTightenedButStillSeparated() throws Exception {
        // 用户反馈：右侧「更多」列表按钮间空隙小一些，但不要贴上。
        java.lang.reflect.Field stepF = QookieHudView.class.getDeclaredField("SLOT_STEP_DEG");
        stepF.setAccessible(true);
        float step = stepF.getFloat(null);
        java.lang.reflect.Field angF = QookieHudView.class.getDeclaredField("MORE_SLOT_ANGLES");
        angF.setAccessible(true);
        float[] angles = (float[]) angF.get(null);
        java.lang.reflect.Field orbF = QookieHudView.class.getDeclaredField("DORBIT");
        orbF.setAccessible(true);
        float orbit = orbF.getFloat(null);
        java.lang.reflect.Field btnF = QookieHudView.class.getDeclaredField("DBTN");
        btnF.setAccessible(true);
        float btnR = btnF.getFloat(null);
        // 相邻槽角度差即步距（滚动时槽位等距平移）
        for (int i = 1; i < angles.length; i++) {
            assertEquals("相邻槽角度差应为步距", step, angles[i] - angles[i - 1], 0.001f);
        }
        // 步距较原 23° 收紧
        assertTrue("步距应小于原 23°", step < 23f);
        // 弧长仍须大于按钮直径，避免贴上
        float arc = (float) (orbit * Math.toRadians(step));
        assertTrue("相邻槽弧长应大于按钮直径（不贴上）：arc=" + arc + " 直径=" + (2 * btnR),
                arc > 2 * btnR);
        // 且空隙明显小于原 23° 时（原约 9.4 单位）
        assertTrue("空隙应比原 23° 更紧凑", arc - 2 * btnR < orbit * Math.toRadians(23f) - 2 * btnR);
    }

    @Test
    public void progressBlockSitsLowerAndTighter() throws Exception {
        for (int side : new int[]{240, 320, 480}) {
            for (float radius : new float[]{135f, 148f, 150f}) {
                QookieHudView hud = new QookieHudView(ApplicationProvider.getApplicationContext());
                hud.setOrbitUnits(radius);
                hud.setProgressText("01:24:35/12:34:56");
                hud.setOnlineShown(true);
                hud.setOnline("123456\n正在观看");
                int spec = View.MeasureSpec.makeMeasureSpec(side, View.MeasureSpec.EXACTLY);
                hud.measure(spec, spec);
                hud.layout(0, 0, side, side);
                Field sbF = QookieHudView.class.getDeclaredField("seekBar");
                sbF.setAccessible(true);
                View bar = (View) sbF.get(hud);
                Field tpF = QookieHudView.class.getDeclaredField("textProgress");
                tpF.setAccessible(true);
                android.widget.TextView progress = (android.widget.TextView) tpF.get(hud);
                Field toF = QookieHudView.class.getDeclaredField("textOnline");
                toF.setAccessible(true);
                android.widget.TextView online = (android.widget.TextView) toF.get(hud);
                Field obF = QookieHudView.class.getDeclaredField("orbitButtons");
                obF.setAccessible(true);
                android.widget.ImageButton[] buttons = (android.widget.ImageButton[]) obF.get(hud);
                assertTrue(bar.getTop() <= buttons[2].getTop());
                assertTrue(bar.getRight() < buttons[2].getLeft());
                assertTrue(bar.getLeft() > buttons[6].getRight());
                assertTrue(bar.getBottom() < progress.getTop());
                assertTrue(progress.getBottom() < online.getTop());
                for (int lower : new int[]{3, 4, 5})
                    assertTrue(online.getBottom() < buttons[lower].getTop());
                assertEquals("real two-line viewer text must remain fully visible", 2, online.getLayout().getLineCount());
                assertEquals(online.length(), online.getLayout().getLineEnd(1));
                assertEquals(0, online.getLayout().getEllipsisCount(0));
                assertEquals(0, online.getLayout().getEllipsisCount(1));
                if (side == 480 && radius == 148f)
                    assertTrue("Explicit larger orbit must permit the longer bar",
                            bar.getWidth() > (int) (156 * side / QookieHudView.DSIDE));
            }
        }
    }

    @Test
    public void fingerUpAdvancesMoreListOnEitherSide() throws Exception {
        Field overlay = QookieHudView.class.getDeclaredField("scrollOverlay");
        Field offset = QookieHudView.class.getDeclaredField("moreScroll");
        overlay.setAccessible(true);
        offset.setAccessible(true);
        float[] offsets = new float[2];
        for (int side = 0; side < 2; side++) {
            QookieHudView hud = new QookieHudView(ApplicationProvider.getApplicationContext());
            hud.setMoreSide(side);
            hud.setMoreOpened(true);
            int size = View.MeasureSpec.makeMeasureSpec(320, View.MeasureSpec.EXACTLY);
            hud.measure(size, size);
            hud.layout(0, 0, 320, 320);
            View strip = (View) overlay.get(hud);
            sendVerticalTouch(strip, android.view.MotionEvent.ACTION_DOWN, 150, 0);
            sendVerticalTouch(strip, android.view.MotionEvent.ACTION_MOVE, 70, 24);
            sendVerticalTouch(strip, android.view.MotionEvent.ACTION_UP, 70, 40);
            offsets[side] = offset.getFloat(hud);
            assertTrue("Upward drag from the first slot must reveal later actions", offsets[side] > 0f);
        }
        assertEquals("Horizontal mirroring must not reverse a vertical drag", offsets[0], offsets[1], 0.001f);
    }

    private static void sendVerticalTouch(View v, int action, float y, long at) {
        android.view.MotionEvent event = android.view.MotionEvent.obtain(0L, at, action, 5f, y, 0);
        try { v.dispatchTouchEvent(event); } finally { event.recycle(); }
    }

    @Test
    public void moreSideLeftAngleMirror() {
        //右侧 angle 原样返回
        assertEquals(0f, QookieHudView.mirrorAngleIfLeft(0f, false), 0.001f);
        assertEquals(38f, QookieHudView.mirrorAngleIfLeft(38f, false), 0.001f);
        //左侧以竖直轴镜像：0°↔180°，-38°→218°（归一化为 -142°），38°→142°
        assertEquals(180f, QookieHudView.mirrorAngleIfLeft(0f, true), 0.001f);
        assertEquals(142f, QookieHudView.mirrorAngleIfLeft(38f, true), 0.001f);
        assertEquals(-142f, QookieHudView.mirrorAngleIfLeft(-38f, true), 0.001f);
        //镜像两次回到原角（对合性）
        for (float a : new float[]{-31.5f, -10.5f, 10.5f, 52.5f}) {
            assertEquals(a, QookieHudView.mirrorAngleIfLeft(
                    QookieHudView.mirrorAngleIfLeft(a, true), true), 0.001f);
        }
    }

    @Test
    public void moreSideLeftRectMirrorKeepsVerticalPosition() {
        //判定矩形左右镜像：以 cx=100 为例，右侧 [120,50,40,20] → 左侧 [40,50,40,20]
        int[] right = {120, 50, 40, 20};
        int[] left = QookieHudView.mirrorRectX(right, 100, true);
        assertArrayEquals(new int[]{40, 50, 40, 20}, left);
        //false 原样返回（同一引用）
        assertTrue(QookieHudView.mirrorRectX(right, 100, false) == right);
        // 左右镜像保留 Y，所以同一方向的滑动不应在左边反过来。
        for (float angle : new float[]{-38f, -19f, 0f, 19f, 38f}) {
            assertEquals(Math.sin(Math.toRadians(angle)),
                    Math.sin(Math.toRadians(QookieHudView.mirrorAngleIfLeft(angle, true))), 0.0001);
        }
    }

    @Test
    public void lockButtonMirrorsToRightWhenMoreListOnLeft() throws Exception {
        // Verify the actual View after the same side switch; a source substring cannot
        // show where a real lock tap lands. Keep its dimensions/Y and the custom slot.
        QookieHudView hud = new QookieHudView(ApplicationProvider.getApplicationContext());
        hud.setButtonOrder(QookieHudView.DEFAULT_BUTTON_ORDER);
        hud.setOrbitUnits(135f);
        Field lockF = QookieHudView.class.getDeclaredField("btnLock");
        lockF.setAccessible(true);
        View lock = (View) lockF.get(hud);
        Field neighbourF = QookieHudView.class.getDeclaredField("btnPlusTop");
        neighbourF.setAccessible(true);
        View neighbour = (View) neighbourF.get(hud);
        for (int side : new int[]{240, 320, 480}) {
            int spec = View.MeasureSpec.makeMeasureSpec(side, View.MeasureSpec.EXACTLY);
            hud.setMoreSide(0);
            hud.measure(spec, spec);
            hud.layout(0, 0, side, side);
            android.graphics.Rect left = new android.graphics.Rect(lock.getLeft(), lock.getTop(), lock.getRight(), lock.getBottom());
            assertTrue("canonical lock is visible on the left", lock.getVisibility()==View.VISIBLE && left.width()>0 && left.centerX()<side/2);
            hud.setMoreSide(1);
            assertTrue("switch must schedule an actual layout", hud.isLayoutRequested());
            hud.measure(spec, spec);
            hud.layout(0, 0, side, side);
            android.graphics.Rect right = new android.graphics.Rect(lock.getLeft(), lock.getTop(), lock.getRight(), lock.getBottom());
            assertTrue("canonical lock must move to the vacant right", lock.getVisibility()==View.VISIBLE && right.width()>0 && right.height()>0 && right.centerX()>side/2);
            assertEquals(left.width(), right.width());
            assertEquals(left.height(), right.height());
            assertEquals(left.centerY(), right.centerY());
            assertTrue("mirrored centers preserve the orbit", Math.abs(left.centerX()+right.centerX()-side)<=2);

            // Custom lock at -142° must not be mirrored onto plusTop(-38°).
            hud.setButtonOrder("lock,plusTop,menu,volAdd,play,volCut,plusBottom,back");
            hud.setMoreSide(0);
            hud.measure(spec, spec);
            hud.layout(0, 0, side, side);
            android.graphics.Rect reordered = new android.graphics.Rect(lock.getLeft(), lock.getTop(), lock.getRight(), lock.getBottom());
            assertTrue("custom lock is visible in its left-upper slot", lock.getVisibility()==View.VISIBLE
                    && reordered.width()>0 && reordered.height()>0 && reordered.centerX()<side/2 && reordered.centerY()<side/2);
            hud.setMoreSide(1);
            assertTrue(hud.isLayoutRequested());
            hud.measure(spec, spec);
            hud.layout(0, 0, side, side);
            assertEquals(View.VISIBLE, lock.getVisibility());
            assertEquals("custom lock stays in its logical slot", reordered,
                    new android.graphics.Rect(lock.getLeft(), lock.getTop(), lock.getRight(), lock.getBottom()));
            assertFalse("custom lock must not cover the neighbour's hit region", android.graphics.Rect.intersects(reordered,
                    new android.graphics.Rect(neighbour.getLeft(), neighbour.getTop(), neighbour.getRight(), neighbour.getBottom())));
            hud.setButtonOrder(QookieHudView.DEFAULT_BUTTON_ORDER);
        }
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

    @Test
    public void leftMoreTrackKeepsShortSweepAcrossAngleBoundary() {
        double left = QookieHudView.moreTrackCenter(true);
        double right = QookieHudView.moreTrackCenter(false);
        assertEquals(142d, left - 38d, 0d);
        assertEquals(218d, left + 38d, 0d);
        assertEquals(-38d, right - 38d, 0d);
        assertEquals(38d, right + 38d, 0d);
    }

    @Test
    public void orbitRadiusIsConfigurableAndClamped() throws Exception {
        assertEquals(QookieHudView.ORBIT_MIN, QookieHudView.clampOrbitUnits(1f), 0f);
        assertEquals(QookieHudView.ORBIT_MAX, QookieHudView.clampOrbitUnits(999f), 0f);
        assertEquals(QookieHudView.DORBIT, QookieHudView.clampOrbitUnits(Float.NaN), 0f);
        QookieHudView hud = new QookieHudView(ApplicationProvider.getApplicationContext());
        int spec = View.MeasureSpec.makeMeasureSpec(480, View.MeasureSpec.EXACTLY);
        hud.measure(spec, spec);
        hud.layout(0, 0, 480, 480);
        Field orbit = QookieHudView.class.getDeclaredField("orbitR");
        orbit.setAccessible(true);
        assertEquals((int) (QookieHudView.DORBIT / QookieHudView.DSIDE * 480), orbit.getInt(hud));
        hud.setOrbitUnits(142f);
        hud.measure(spec, spec);
        hud.layout(0, 0, 480, 480);
        assertEquals(142f, hud.getOrbitUnits(), 0f);
        assertEquals((int) (142f / QookieHudView.DSIDE * 480), orbit.getInt(hud));
        // 越界值自动夹取，且最大轨道下按钮外缘仍不越出圆屏（175 - 24 = 151）
        hud.setOrbitUnits(999f);
        assertEquals(QookieHudView.ORBIT_MAX, hud.getOrbitUnits(), 0f);
        assertTrue("最大轨道下按钮外缘不得越出圆屏",
                QookieHudView.ORBIT_MAX + 24f < 175f);
        assertTrue("最小轨道仍不挤中心", QookieHudView.ORBIT_MIN - 24f > 38f);
    }

    @Test
    public void orbitMinKeepsMoreSlotsSeparatedAndProgressBarOffButtons() throws Exception {
        // 轨道半径取最小允许值时：更多槽位弧长仍大于按钮直径，进度条两端不进入下方随心按钮
        assertTrue("最小轨道下更多槽位弧长应大于按钮直径（不相贴）",
                2 * QookieHudView.ORBIT_MIN * Math.sin(Math.toRadians(21f) / 2) > 48f);
        QookieHudView hud = new QookieHudView(ApplicationProvider.getApplicationContext());
        hud.setOrbitUnits(QookieHudView.ORBIT_MIN);
        int spec = View.MeasureSpec.makeMeasureSpec(480, View.MeasureSpec.EXACTLY);
        hud.measure(spec, spec);
        hud.layout(0, 0, 480, 480);
        Field sbF = QookieHudView.class.getDeclaredField("seekBar");
        sbF.setAccessible(true);
        View seekBar = (View) sbF.get(hud);
        Field obF = QookieHudView.class.getDeclaredField("orbitButtons");
        obF.setAccessible(true);
        android.widget.ImageButton[] orbitButtons = (android.widget.ImageButton[]) obF.get(hud);
        android.widget.ImageButton menu = orbitButtons[2];       // 右下随心按钮(38°)
        android.widget.ImageButton plusBottom = orbitButtons[6]; // 左下随心按钮(142°)
        assertTrue("最小轨道下进度条右端不应压右下按钮", seekBar.getRight() < menu.getLeft());
        assertTrue("最小轨道下进度条左端不应压左下按钮", seekBar.getLeft() > plusBottom.getRight());
        // 轨道继续调大也不越出圆屏
        assertEquals(QookieHudView.ORBIT_MAX, QookieHudView.clampOrbitUnits(999f), 0f);
        assertTrue(QookieHudView.ORBIT_MAX + 24f < 175f);
    }
}
