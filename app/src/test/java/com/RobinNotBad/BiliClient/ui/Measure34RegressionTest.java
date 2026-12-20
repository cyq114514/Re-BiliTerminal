package com.RobinNotBad.BiliClient.ui;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

/**
 * 测34 三项改动的源码契约，防止回退：
 * <ol>
 *   <li>qookie 菜单中间 X 是「关闭菜单页」——onCancel 走 finish，不再走 onBackPressed 退出应用；</li>
 *   <li>tips 点击弹窗用软件内 {@code AdaptiveDialog}，不再是系统 AlertDialog；</li>
 *   <li>圆屏重排标题限制在圆安全区内（setMaxWidth），时钟字号用 sp 而非 px。</li>
 * </ol>
 *
 * <p>这些分支嵌在 Activity / ItemDecoration 方法里，无法抽纯函数直接测，沿用项目既有的
 * 「读源码钉住消费点」范式（见 FeatureSwitchContractTest）。
 */
@RunWith(RobolectricTestRunner.class)
public class Measure34RegressionTest {

    private static String readSource(String relPath) {
        String full = "src/main/java/com/RobinNotBad/BiliClient/" + relPath;
        File dir = new File(System.getProperty("user.dir", ".")).getAbsoluteFile();
        for (int up = 0; up < 6 && dir != null; up++) {
            File direct = new File(dir, full);
            File underApp = new File(dir, "app/" + full);
            File found = direct.isFile() ? direct : (underApp.isFile() ? underApp : null);
            if (found != null) {
                try {
                    return new String(Files.readAllBytes(found.toPath()), StandardCharsets.UTF_8);
                } catch (Exception e) {
                    fail("读取源码失败：" + found + " -> " + e);
                }
            }
            dir = dir.getParentFile();
        }
        fail("找不到源码文件：" + relPath + "，user.dir=" + System.getProperty("user.dir"));
        return "";
    }

    /** 取 onCancel 方法体（从 onCancel 到右滑/下一个 @Override 之前）。 */
    private static String methodBody(String src, String signature, String endMarker) {
        int start = src.indexOf(signature);
        assertTrue("找不到方法：" + signature, start >= 0);
        int end = src.indexOf(endMarker, start + signature.length());
        assertTrue("找不到方法结束标记：" + endMarker, end > start);
        return src.substring(start, end);
    }

    @Test
    public void qookieCancelClosesMenuNotExitApp() {
        String src = readSource("activity/MenuActivity.java");
        String body = methodBody(src, "public void onCancel()", "bindWheelPage()");
        //只看代码行，忽略注释里对旧行为的说明
        StringBuilder code = new StringBuilder();
        for (String line : body.split("\\R")) {
            String t = line.trim();
            if (!t.startsWith("//") && !t.startsWith("*")) code.append(t);
        }
        assertTrue("中间 X 应 finish 关闭菜单页", code.indexOf("activity.finish()") >= 0);
        assertFalse("中间 X 不应再走 onBackPressed 退出应用",
                code.indexOf("onBackPressed") >= 0);
    }

    @Test
    public void tipsDialogUsesInAppAdaptiveDialog() {
        String src = readSource("ui/widget/recycler/CenterGapTipsDecoration.java");
        assertTrue("tips 弹窗应改用软件内 AdaptiveDialog",
                src.contains("AdaptiveDialog.Builder(host)"));
        assertFalse("tips 弹窗不应再用系统 AlertDialog",
                src.contains("android.app.AlertDialog") || src.contains("new AlertDialog.Builder"));
    }

    @Test
    public void roundTitleConstrainedToCircleAndClockUsesSp() {
        String src = readSource("activity/base/BaseActivity.java");
        //标题必须设置 maxWidth，且用圆半径参与计算（不越出圆安全区）
        assertTrue("圆屏标题应限制最大宽度", src.contains("pagename.setMaxWidth(titleMaxWidth)"));
        assertTrue("标题最大宽度应由圆几何算出", src.contains("RoundGeometry.radius("));
        //时钟字号用显式 sp 单位
        assertTrue("时钟字号应用 sp 单位",
                src.contains("clock.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12)"));
        assertTrue("应导入 TypedValue", src.contains("import android.util.TypedValue;"));
        //测35：标题锚在时钟下方（BELOW），不再与时钟重叠
        assertTrue("标题应锚在时钟下方避免重叠",
                src.contains("pnParams.addRule(RelativeLayout.BELOW, R.id.timeText)"));
        //测36：标题整体上移（topShift=0）而非加 padding/padding 撑高顶栏（会挤压列表导致裁切）
        assertTrue("时钟+标题应上移避免贴圆下沿",
                src.contains("int topShift = 0;"));
    }

    @Test
    public void moreSlotSpacingEnlargedWithRadiusFloor() {
        String src = readSource("activity/player/QookieHudView.java");
        //测36：整组槽位偏移半槽 +11.5°，默认按钮停在 ±11.5°（两槽中间），不与 ±38° 固定键重叠
        assertTrue("槽位应偏移半槽、默认停在 ±11.5°",
                src.contains("{-34.5f, -11.5f, 11.5f, 34.5f, 57.5f}"));
        assertTrue("槽位间隔应保持 23°", src.contains("SLOT_STEP_DEG = 23f"));
        //测35：判定区半径要有下限保底，避免渐隐角加大后无法滚动
        assertTrue("判定区半径应有保底", src.contains("SLOT_RADIUS_MIN"));
        assertTrue("判定区应用保底值", src.contains("Math.max(SLOT_RADIUS_MIN"));
        //测35b：渐隐应从 23~28° 后移到 26~33°，按钮滚到更贴弧边才消失
        assertTrue("渐隐起点应后移到 26°", src.contains("SLOT_FADE_START = 26f"));
        assertTrue("渐隐终点应后移到 33°", src.contains("SLOT_FADE_END = 33f"));
        assertTrue("渐隐应走可测的纯函数", src.contains("slotFadeAlpha(slotAngles[i]) * moreSlotCenterClearance(slot)"));
    }

    @Test
    public void tipsComeFromEchoCaveWithRandomRotation() {
        String src = readSource("ui/widget/recycler/ScreenCenterScroll.java");
        assertTrue("tips 应读回声洞 egg_seen_count",
                src.contains("getInt(\"egg_seen_count\""));
        assertTrue("tips 应使用随机轮换选择器",
                src.contains("EchoTipsPicker.pickIndices"));
        assertTrue("tips 文案应取自 eggs 数组", src.contains("R.array.eggs"));
    }

    @Test
    public void tipsHideOnPrivateMsgAndSupportMarquee() {
        String deco = readSource("ui/widget/recycler/CenterGapTipsDecoration.java");
        //测36：发私信页不显示、消息页显示；tips 支持跑马灯滚动
        assertTrue("发私信页应被排除", deco.contains("contains(\"PrivateMsg\")"));
        assertTrue("跑马灯纯函数应存在", deco.contains("float marqueeX("));
        assertTrue("跑马灯开关应复用 marquee_enable", deco.contains("\"marquee_enable\""));
        //不等页面滚动就检查；仅在可见跑马灯存活时逐帧 invalidate
        assertTrue("attach 后应主动启动跑马灯", deco.contains("list.post(this::ensureMarquee)"));
        assertTrue("动画只在提示可见且在前台时重绘",
                deco.contains("marqueeAllowed(visibleTextWidth > 0f, hostForeground())"));
        assertTrue("动画每帧应直接 invalidate 当前列表", deco.contains("view.invalidate()"));
        //终审闭环：撤下装饰时停动画、成对移除监听器，避免空转与重复弹窗
        assertTrue("应有 detach 清理方法", deco.contains("public void detach(RecyclerView list)"));
        assertTrue("detach 应停跑马灯", deco.contains("stopAnim();"));
        assertTrue("detach 应移除触摸监听", deco.contains("removeOnItemTouchListener(touchListener)"));
        assertTrue("detach 应移除 attach 监听", deco.contains("removeOnAttachStateChangeListener(attachStateListener)"));
        String scroll = readSource("ui/widget/recycler/ScreenCenterScroll.java");
        assertTrue("detachTips 应调用装饰 detach", scroll.contains("deco.detach(rv)"));
    }

    @Test
    public void tipsAttachedOnMessagePageNotPrivateMsg() {
        String msg = readSource("activity/message/MessageActivity.java");
        assertTrue("消息页应挂 tips", msg.contains("ScreenCenterScroll.applyMessageTips(sessionsView)"));
        String scroll = readSource("ui/widget/recycler/ScreenCenterScroll.java");
        assertTrue("消息页应仅为顶部 tips 留 padding",
                scroll.contains("applyPadding(list, originalPadding(list), top, 0)"));
        String priv = readSource("activity/message/PrivateMsgActivity.java");
        assertFalse("发私信页不应再挂 tips",
                priv.contains("ScreenCenterScroll.applyMessageTips("));
    }

    @Test
    public void videoDetailHeroWidthDoesNotOscillate() {
        //用户反馈：详情页封面/标题有时极窄且抽搐。根因是 fitDetailHero 挂在
        //OnLayoutChangeListener 上，却读 title.getHeight()（随自身设置的宽度变化）反算宽度，
        //形成正反馈。修复后：标题块高度用固定估算，且宽度变化未超阈值时不重设。
        String frag = readSource("activity/video/info/VideoInfoFragment.java");
        int from = frag.indexOf("private void fitDetailHero");
        int to = frag.indexOf("private static void setDetailHeroWidth", from);
        assertTrue("应能定位 fitDetailHero", from > 0 && to > from);
        String body = frag.substring(from, to);
        assertFalse("fitDetailHero 不得读 title.getHeight()（会随宽度变化形成正反馈振荡）",
                body.contains("title.getHeight()"));
        assertTrue("标题块高度应使用与宽度无关的固定估算",
                body.contains("titleBlock = Math.round(6 * density)"));
        assertTrue("应用了 appliedHeroWidth 防抖（宽度未显著变化不重设）",
                body.contains("appliedHeroWidth"));
        assertTrue("应有数值下限保护，避免英雄区被压成竖线",
                body.contains("minWidth"));
        //深度修复（用户反馈抽搐仍未消失）：coverTop 是布局回调里唯一的动态输入，
        //必须只采样一次并锁定，杜绝实时 getLocationOnScreen 造成的正反馈。
        assertTrue("封面顶部位置应只采样一次并锁定（heroTopStablePx）",
                body.contains("heroTopStablePx"));
        assertTrue("锁定采样应由 <0 守卫，后续回调不再读实时位置",
                body.contains("if (heroTopStablePx < 0)"));
        assertTrue("宽度计算应使用锁定值而非实时 getLocationOnScreen 结果",
                body.contains("heroTopStablePx > 0"));
        assertTrue("视图重建时应重置收敛状态（appliedHeroWidth=-1）",
                frag.contains("appliedHeroWidth = -1;"));
        assertTrue("视图重建时应重置封面顶部锁定值（heroTopStablePx=-1）",
                frag.contains("heroTopStablePx = -1;"));
    }

    @Test
    public void videoDetailUsesPartitionedInset() {
        //审查反馈 videoDetailPage + 用户「内缩未生效」：详情页走分区内缩——
        //滚动区只加底部内缩（内缩生效、末行不被圆角切），英雄区不加顶部 padding
        //（避免标题被顶出内接圆），由 fitDetailHero 几何收口兜底。
        String frag = readSource("activity/video/info/VideoInfoFragment.java");
        assertTrue("详情页应用只加底部的内缩变体",
                frag.contains("ScreenCenterScroll.applyScrollViewBottomOnly(introScroll)"));
        assertFalse("详情页不应再用带顶部 padding 的普通内缩",
                frag.contains("ScreenCenterScroll.applyScrollView(introScroll)"));
        assertTrue("英雄区仍保留圆屏几何收口",
                frag.contains("fitDetailHero(column, coverFrame, title)"));
        String scroll = readSource("ui/widget/recycler/ScreenCenterScroll.java");
        assertTrue("应提供只加底部的变体", scroll.contains("applyScrollViewBottomOnly"));
        assertTrue("该变体顶部 padding 恒为 0", scroll.contains("bottomOnlyTopPadding()"));
    }
}
