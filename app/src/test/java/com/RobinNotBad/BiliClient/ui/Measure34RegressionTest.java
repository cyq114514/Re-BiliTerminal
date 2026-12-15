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
        //时钟字号用 sp，避免 setTextSize(12) 变成 12px
        assertTrue("时钟字号应用 sp 单位",
                src.contains("clock.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12)"));
        assertTrue("应导入 TypedValue", src.contains("import android.util.TypedValue;"));
    }
}
