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
    }

    @Test
    public void moreSlotSpacingEnlargedWithRadiusFloor() {
        String src = readSource("activity/player/QookieHudView.java");
        assertTrue("更多槽位角度应加大到 ±23°", src.contains("{-46, -23, 0, 23, 46}"));
        assertTrue("槽位间隔应加大到 23°", src.contains("SLOT_STEP_DEG = 23f"));
        //测35：判定区半径要有下限保底，避免渐隐角加大后无法滚动
        assertTrue("判定区半径应有保底", src.contains("SLOT_RADIUS_MIN"));
        assertTrue("判定区应用保底值", src.contains("Math.max(SLOT_RADIUS_MIN"));
        //测35b：渐隐应从 23~28° 后移到 26~33°，按钮滚到更贴弧边才消失
        assertTrue("渐隐起点应后移到 26°", src.contains("SLOT_FADE_START = 26f"));
        assertTrue("渐隐终点应后移到 33°", src.contains("SLOT_FADE_END = 33f"));
        assertTrue("渐隐应走可测的纯函数", src.contains("slotFadeAlpha(angle)"));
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
}
