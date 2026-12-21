package com.RobinNotBad.BiliClient.ui;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import android.app.Activity;
import android.view.LayoutInflater;
import android.view.View;

import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.activity.player.PlayerBottomTextPolicy;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.LooperMode;

/**
 * 控制栏收起时底部文字「贴底」的几何回归，两套布局都要覆盖。
 *
 * <p><b>为什么需要这个测试</b>：1.4.0 把底栏改成 INVISIBLE 保高后，收起控制栏时
 * 文字不再随布局塌缩落底，靠 {@code fadeControls} 里算出的 translationY 贴底。
 * 1.4.2 只按新版布局的 {@code bottom_text_bar} 算 delta；1.4.4 的旧版布局开关
 * （{@code activity_player_legacy}，1.3.9 原样 XML）没有这一层容器，
 * 贴底逻辑被静默跳过，delta 恒为 0——文字就停在保高的卡片上沿，
 * 也就是 1.4.2 修掉的「进度条/字幕卡在画面中间」在旧样式下复现。
 *
 * <p>三件事必须一起成立，缺一件那个 bug 就回来：
 * 1）{@code bottom_control} 收起后仍是 INVISIBLE 保高（锚点不失效、文字不靠塌缩落底）；
 * 2）旧版锚点回退到 {@code text_progress}（{@link PlayerBottomTextPolicy#stickAnchor}）；
 * 3）方屏继续贴底 6dp，圆屏留在圆弧内。
 *
 * <p><b>覆盖边界</b>：{@code PlayerActivity} 本身要跑网络/ijk 初始化，JVM 里起不来，
 * 所以这里覆盖的是 {@code fadeControls} 调用的同一组策略函数 + 真实布局的实测几何；
 * 动画落地与真机观感仍靠云端 UI 冒烟/真机回归，本机 NOT RUN。
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33, qualifiers = "w384dp-h384dp-xxhdpi")
@LooperMode(LooperMode.Mode.PAUSED)
public class PlayerBottomTextStickTest {

    /** w384dp @ xxhdpi：与 PlayerLayoutRegressionTest 同一口径 */
    private static final int SIZE = 1080;
    /** fadeControls 贴底后文字底边距屏幕底的留白（ToolsUtil.dp2px(6f)） */
    private static final int INSET_DP = 6;

    private Activity activity;
    private View root;

    private void inflate(int layoutRes) {
        activity = Robolectric.buildActivity(Activity.class).setup().get();
        activity.setTheme(R.style.Theme_NoSwipe);
        root = LayoutInflater.from(activity).inflate(layoutRes, null, false);
        activity.setContentView(root);
        // 字幕默认 gone，位置几何没有意义，这里显式打开
        View subtitle = root.findViewById(R.id.text_subtitle);
        if (subtitle != null) subtitle.setVisibility(View.VISIBLE);
        layout(root);
    }

    private int insetPx() {
        return Math.round(INSET_DP * activity.getResources().getDisplayMetrics().density);
    }

    private static void layout(View root) {
        int w = View.MeasureSpec.makeMeasureSpec(SIZE, View.MeasureSpec.EXACTLY);
        int h = View.MeasureSpec.makeMeasureSpec(SIZE, View.MeasureSpec.EXACTLY);
        root.measure(w, h);
        root.layout(0, 0, SIZE, SIZE);
    }

    /** View 底边在根容器坐标系里的位置（含中间层 RelativeLayout 的偏移） */
    private static int bottomInRoot(View v) {
        int top = 0;
        View cur = v;
        while (cur != null) {
            top += cur.getTop();
            if (!(cur.getParent() instanceof View)) break;
            cur = (View) cur.getParent();
        }
        return top + v.getHeight();
    }

    /** 复刻 fadeControls 的收起动作：底栏淡出后 INVISIBLE 保高 */
    private void hideBottomControl() {
        View bottom = root.findViewById(R.id.bottom_control);
        assertNotNull("两套布局都必须有 bottom_control", bottom);
        bottom.setVisibility(View.INVISIBLE);
        layout(root);
    }

    private float deltaFor(View anchor) {
        View container = root.findViewById(R.id.control_layout);
        assertNotNull("两套布局都必须有 control_layout（贴底位移的容器高从这里取）", container);
        return PlayerBottomTextPolicy.stickDelta(
                container.getHeight(), bottomInRoot(anchor), insetPx());
    }

    /**
     * 回归焦点：旧版布局没有 bottom_text_bar，必须有锚点回退，
     * 否则 delta 恒为 0、文字停在画面中间。
     */
    @Test
    public void legacyLayoutSticksBottomTextToScreenBottom() {
        inflate(R.layout.activity_player_legacy);
        View bar = root.findViewById(R.id.bottom_text_bar);
        View progress = root.findViewById(R.id.text_progress);
        View online = root.findViewById(R.id.text_online);
        View subtitle = root.findViewById(R.id.text_subtitle);

        assertNull("旧版布局不应包含 bottom_text_bar（锚点回退的前提）", bar);
        hideBottomControl();

        View anchor = PlayerBottomTextPolicy.stickAnchor(bar, progress);
        assertSame("旧版必须回退到 text_progress 当锚点，否则贴底位移恒为 0", progress, anchor);
        assertTrue("旧版没有文字条容器，进度/人数必须各自平移",
                PlayerBottomTextPolicy.movesItemsIndividually(bar));

        float delta = deltaFor(anchor);
        assertTrue("旧版收起控制栏后必须产生向下的贴底位移（回归：这里曾恒为 0）", delta > 0f);

        int target = SIZE - insetPx();
        assertEquals("旧版进度文字贴底后必须落到底边上方 6dp",
                target, Math.round(bottomInRoot(progress) + delta), 1);
        assertEquals("旧版在线人数与进度文字同一条带，必须同样贴底",
                target, Math.round(bottomInRoot(online) + delta), 1);

        int subtitleGap = bottomInRoot(progress) - bottomInRoot(subtitle);
        assertTrue("旧版字幕应在进度文字上方（字幕锚在 text_progress 上）", subtitleGap > 0);
        assertTrue("字幕各自平移同一 delta，贴底后不能掉出屏幕底",
                Math.round(bottomInRoot(subtitle) + delta) <= target + 1);
    }

    /** 底栏仍是 INVISIBLE 保高：这正是「文字不靠塌缩落底、必须靠 delta」的成因 */
    @Test
    public void legacyBottomControlKeepsHeightSoTextNeedsTheDelta() {
        inflate(R.layout.activity_player_legacy);
        View progress = root.findViewById(R.id.text_progress);
        int beforeY = bottomInRoot(progress);

        hideBottomControl();
        View bottom = root.findViewById(R.id.bottom_control);

        assertTrue("底栏收起后不能塌缩成 0 高（否则锚点失效、文字飞位）", bottom.getHeight() > 0);
        assertEquals("底栏 INVISIBLE 保高后文字位置不变——这才是需要 translationY 贴底的成因",
                beforeY, bottomInRoot(progress));
        assertTrue("此时文字并不在屏幕底（未贴底就是卡在画面中间）",
                bottomInRoot(progress) < SIZE - insetPx() * 2);
    }

    /** 新版行为不变：锚点仍是 bottom_text_bar，delta 把整条文字条推到屏幕底 */
    @Test
    public void currentLayoutKeepsTextBarAnchorAndStick() {
        inflate(R.layout.activity_player);
        View bar = root.findViewById(R.id.bottom_text_bar);
        View progress = root.findViewById(R.id.text_progress);

        assertNotNull("新版布局必须有 bottom_text_bar", bar);
        hideBottomControl();

        View anchor = PlayerBottomTextPolicy.stickAnchor(bar, progress);
        assertSame("新版必须继续用文字条容器当锚点", bar, anchor);
        assertFalse("新版由文字条容器带着走，不应再逐个平移子项",
                PlayerBottomTextPolicy.movesItemsIndividually(bar));

        float delta = deltaFor(anchor);
        assertTrue("新版收起控制栏后同样要贴底", delta > 0f);
        int target = SIZE - insetPx();
        assertEquals("新版文字条贴底位置不变（1.4.2 行为）",
                target, Math.round(bottomInRoot(bar) + delta), 1);
        assertEquals("文字条内的进度文字随容器一起贴底",
                target, Math.round(bottomInRoot(progress) + delta), 1);
    }

    @Test
    public void roundScreenKeepsBothLayoutsInsideTheLowerArc() {
        for (int layout : new int[] {R.layout.activity_player_legacy, R.layout.activity_player}) {
            inflate(layout);
            hideBottomControl();
            View anchor = PlayerBottomTextPolicy.stickAnchor(
                    root.findViewById(R.id.bottom_text_bar), root.findViewById(R.id.text_progress));
            assertNotNull(anchor);
            assertRoundLabelsInsideMask(SIZE, SIZE, bottomInRoot(anchor), insetPx(), SIZE / 8, SIZE * 7 / 8, 4);
        }
    }

    @Test
    public void tightRoundWatchCanRequireRaisingTheExistingAnchor() {
        assertTrue(PlayerBottomTextPolicy.roundStickDelta(240, 240, 216, 6, 21, 219, 4) < 0);
        assertRoundLabelsInsideMask(240, 240, 216, 6, 21, 219, 4);
        assertRoundLabelsInsideMask(240, 220, 190, 6, 42, 198, 4);
    }

    private static void assertRoundLabelsInsideMask(int width, int height, int anchor, int inset,
                                             int left, int right, int guard) {
        float delta = PlayerBottomTextPolicy.roundStickDelta(
                width, height, anchor, inset, left, right, guard);
        float bottom = anchor + delta;
        double dx = Math.max(Math.abs(left - width / 2.0), Math.abs(right - width / 2.0));
        assertTrue("text slots must fit the circular mask",
                Math.hypot(dx, bottom - height / 2.0) <= Math.min(width, height) / 2.0 - guard);
        assertTrue("text stays above the rectangular footer", bottom < height - inset);
    }

    /** 未完成布局（容器高/锚点底边为 0）不能算出位移，避免首帧把文字推飞 */
    @Test
    public void unmeasuredLayoutProducesNoShift() {
        int inset = 18; // 只验证两个 0 分支，与密度无关
        assertEquals(0f, PlayerBottomTextPolicy.stickDelta(0, 900, inset), 0f);
        assertEquals(0f, PlayerBottomTextPolicy.stickDelta(SIZE, 0, inset), 0f);
        // 锚点已经比目标位更低时不能把文字往上拽
        assertEquals(0f, PlayerBottomTextPolicy.stickDelta(SIZE, SIZE, inset), 0f);
    }
}
