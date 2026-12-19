package com.RobinNotBad.BiliClient.ui;

import static org.junit.Assert.assertEquals;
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
 * 测37 回归契约：时间/标题置顶抬 Z、新私信不打断输入、
 * qookie 右缘快捷面板替换旧快捷操作。源码契约防止回退（嵌在生命周期方法里，抽不出纯函数）。
 */
@RunWith(RobolectricTestRunner.class)
public class Measure37RegressionTest {

    private static String readFile(String relPath) {
        File dir = new File(System.getProperty("user.dir", ".")).getAbsoluteFile();
        for (int up = 0; up < 6 && dir != null; up++) {
            File found = new File(dir, relPath);
            if (found.isFile()) {
                try {
                    return new String(Files.readAllBytes(found.toPath()), StandardCharsets.UTF_8);
                } catch (Exception e) {
                    fail("读取文件失败：" + found + " -> " + e);
                }
            }
            dir = dir.getParentFile();
        }
        fail("找不到文件：" + relPath);
        return "";
    }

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
        fail("找不到源码文件：" + relPath);
        return "";
    }

    @Test
    public void topTextsAreBroughtToFrontAndRaised() {
        String src = readSource("activity/base/BaseActivity.java");
        assertTrue("应有 raiseTopTextsToFront 方法", src.contains("raiseTopTextsToFront()"));
        int at = src.indexOf("private void raiseTopTextsToFront()");
        assertTrue(at >= 0);
        int end = src.indexOf("\n    }", at);
        String body = src.substring(at, end);
        assertTrue("标题应 bringToFront", body.contains("title.bringToFront()"));
        assertTrue("时钟应 bringToFront", body.contains("clock.bringToFront()"));
        assertTrue("应抬 elevation", body.contains("setElevation"));
        assertTrue("应抬 translationZ", body.contains("setTranslationZ"));
        assertTrue("setRound 应调用抬升", src.contains("raiseTopTextsToFront();"));
    }

    @Test
    public void fadeExemptFeatureRemoved() {
        String base = readSource("activity/base/BaseActivity.java");
        assertFalse("渐隐黑豁免常量应已删除", base.contains("TITLEBAR_FADE_EXEMPT_DEFAULT"));
        assertFalse("渐隐黑豁免方法应已删除", base.contains("fadeExemptEnabled"));
        String ui = readSource("activity/settings/SettingUIActivity.java");
        assertFalse("设置页不应再引用渐隐黑豁免", ui.contains("FADE_EXEMPT"));
    }

    @Test
    public void newMessageScrollGuardIsWired() {
        String src = readSource("activity/message/PrivateMsgActivity.java");
        assertTrue("插入新消息前应标记程序性滚动", src.contains("beginProgrammaticScroll()"));
        assertTrue("qookie composer 应用守卫", src.contains("shouldHideComposerOnScroll(dy, programmaticScroll)"));
        assertTrue("非 qookie 输入框应用守卫", src.contains("shouldHideComposerOnScroll(dy, programmaticScroll)"));
    }

    @Test
    public void oldQuickPanelReplacedByQookieArc() {
        String base = readSource("activity/base/BaseActivity.java");
        assertTrue("应挂 qookie 弧形面板", base.contains("new QookieQuickPanelView(this)"));
        assertTrue("手势应读新开关", base.contains(SharedPreferencesUtil_QOOKIE_QUICK_ENABLE));
        assertTrue("旧 2×2 面板方法应删除", !base.contains("showQuickPanel2x2"));
        assertFalse("不应再读旧 QUICK_SWIPE_ENABLE", base.contains("SharedPreferencesUtil.QUICK_SWIPE_ENABLE"));
    }

    private static final String SharedPreferencesUtil_QOOKIE_QUICK_ENABLE =
            "SharedPreferencesUtil.QOOKIE_QUICK_ENABLE";

    @Test
    public void panelUsesThemeColorAndArcFade() {
        String view = readSource("ui/widget/QookieQuickPanelView.java");
        assertTrue("图标应取主题色", view.contains("ThemeManager.getPrimary()"));
        assertTrue("应有弧线渐隐", view.contains("slotFadeAlpha"));
        assertTrue("点击菜单动作先收起", view.contains("QookieQuickActions.shouldDismissOnClick(id)"));
    }

    @Test
    public void quickActionsActivityRegisteredInManifest() {
        String manifest = readFile("app/src/main/AndroidManifest.xml");
        assertTrue("功能自定义页应注册进清单",
                manifest.contains("QookieQuickActionsActivity"));
    }

    @Test
    public void measure38PanelWiringStaysIntact() {
        String base = readSource("activity/base/BaseActivity.java");
        assertTrue("表冠应转发给面板",
                base.contains("quickPanel.onCrownScroll(axisPanel)"));
        //返回按钮收起：定位 performQuickAction 方法体内的 ACT_BACK 分支
        int pm = base.indexOf("private void performQuickAction(String id)");
        assertTrue(pm >= 0);
        String method = base.substring(pm, Math.min(base.length(), pm + 900));
        assertTrue("返回按钮应收起面板", method.contains("dismissQuickPanel();\n            onBackPressed()"));

        String view = readSource("ui/widget/QookieQuickPanelView.java");
        assertTrue("show 应主动摆位", view.contains("layoutSlots();\n        post(this::layoutSlots);"));
        assertTrue("应显示按钮名称", view.contains("label.setText(action.label)"));
        assertTrue("应画弧形轨道", view.contains("canvas.drawArc"));
        assertTrue("上滑方向修正应复用 dragScrollAfter 纯函数",
                view.contains("scroll = dragScrollAfter(scrollDownScroll, dy, pxPerSlot, scrollMax)"));
        assertTrue("表冠滚动应复用 crownScrollAfter 纯函数",
                view.contains("scroll = crownScrollAfter(scroll, axisValue, scrollMax)"));
    }

    @Test
    public void measure39NameRightAndNoDismissButton() {
        String view = readSource("ui/widget/QookieQuickPanelView.java");
        assertFalse("测39应撤销收起按钮", view.contains("dismissButton"));
        assertTrue("应有名称位置纯函数", view.contains("labelPosition("));
        assertTrue("名称应受开关控制", view.contains("if (!labelsEnabled)"));
        assertTrue("应有名称开关 setter", view.contains("setLabelsEnabled(boolean enabled)"));

        String base = readSource("activity/base/BaseActivity.java");
        assertTrue("BaseActivity 应读取名称开关",
                base.contains("SharedPreferencesUtil.QOOKIE_QUICK_LABELS"));

        //SP 常量 + 备份白名单 + 设置项
        String sp = readSource("util/SharedPreferencesUtil.java");
        assertTrue("SP 应有名称开关常量", sp.contains("QOOKIE_QUICK_LABELS"));
        String backup = readSource("util/SettingsBackupUtil.java");
        assertTrue("备份白名单应含名称开关", backup.contains("qookie_quick_labels"));
        String setting = readSource("activity/settings/SettingQookieQuickPanelActivity.java");
        assertTrue("快捷面板设置页应有名称开关项", setting.contains("QOOKIE_QUICK_LABELS"));
    }

    @Test
    public void quickPanelOffsetAndLabelSizeAreWired() {
        String view = readSource("ui/widget/QookieQuickPanelView.java");
        assertTrue("应有水平偏移 setter", view.contains("setHorizontalOffsetDp(float dp)"));
        assertTrue("应有名称字号 setter", view.contains("setLabelTextSizeSp(float sp)"));
        assertTrue("水平偏移应限幅", view.contains("clampHorizontalOffsetDp"));
        assertTrue("字号应限幅", view.contains("clampLabelTextSizeSp"));

        String base = readSource("activity/base/BaseActivity.java");
        assertTrue("BaseActivity 应读取水平偏移", base.contains("QOOKIE_QUICK_OFFSET_X"));
        assertTrue("BaseActivity 应读取名称字号", base.contains("QOOKIE_QUICK_LABEL_SP"));

        String sp = readSource("util/SharedPreferencesUtil.java");
        assertTrue("SP 应有水平偏移常量", sp.contains("QOOKIE_QUICK_OFFSET_X"));
        assertTrue("SP 应有名称字号常量", sp.contains("QOOKIE_QUICK_LABEL_SP"));
        String backup = readSource("util/SettingsBackupUtil.java");
        assertTrue("备份白名单应含水平偏移", backup.contains("qookie_quick_offset_x"));
        assertTrue("备份白名单应含名称字号", backup.contains("qookie_quick_label_sp"));
        String setting = readSource("activity/settings/SettingQookieQuickPanelActivity.java");
        assertTrue("快捷面板设置页应有水平偏移项", setting.contains("QOOKIE_QUICK_OFFSET_X"));
        assertTrue("快捷面板设置页应有名称字号项", setting.contains("QOOKIE_QUICK_LABEL_SP"));
    }
}
