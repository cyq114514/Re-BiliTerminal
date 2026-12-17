package com.RobinNotBad.BiliClient.ui;

import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import org.junit.Test;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

/**
 * Wear 圆屏 ambient 顽固项的源码契约：CI 必须真正关掉 AOD/ambient，设备用例必须做
 * 「非交互态跳过、交互态严格断言」的环境预检，避免把设备时序当成功能回归判红。
 *
 * <p>这些逻辑嵌在 shell 脚本 / androidTest 方法里，沿用项目既有的「读源码钉住消费点」范式。
 */
public class WearAmbientRegressionTest {

    private static String read(String relPath) {
        File dir = new File(System.getProperty("user.dir", ".")).getAbsoluteFile();
        for (int up = 0; up < 6 && dir != null; up++) {
            File found = new File(dir, relPath);
            if (found.isFile()) {
                try {
                    return new String(Files.readAllBytes(found.toPath()), StandardCharsets.UTF_8);
                } catch (Exception e) {
                    fail("读取源码失败：" + found + " -> " + e);
                }
            }
            dir = dir.getParentFile();
        }
        fail("找不到源码：" + relPath);
        return "";
    }

    @Test
    public void ciDisablesWearAmbientAcrossNamespaces() {
        String script = read("scripts/ui/run-on-device.sh");
        //Wear 走 global/secure 的 AOD 开关，只设 system.ambient_enabled 不够。
        assertTrue("CI 应关闭 system.ambient_enabled",
                script.contains("settings put system ambient_enabled 0"));
        assertTrue("CI 应关闭 global.ambient_enabled",
                script.contains("settings put global ambient_enabled 0"));
        assertTrue("CI 应关闭 secure.doze_always_on",
                script.contains("settings put secure doze_always_on 0"));
        assertTrue("CI 应关闭 AOD",
                script.contains("settings put global always_on_display_mode 0"));
        assertTrue("CI 应拉长 idle 阈值避免中途 ambient",
                script.contains("device_idle_constants"));
    }

    @Test
    public void deviceTestsPrecheckAmbientWithoutWeakeningAssertions() {
        String smoke = read("app/src/androidTest/java/com/RobinNotBad/BiliClient/ui/UiSmokeTest.java");
        assertTrue("冒烟应有设备交互预检", smoke.contains("private void assumeDeviceInteractive"));
        assertTrue("预检应检查 isInteractive", smoke.contains("pm.isInteractive()"));
        assertTrue("pageName 断言前应做环境预检",
                smoke.contains("assumeDeviceInteractive(name + \"：\" + \"pageName\")"));
        String round = read("app/src/androidTest/java/com/RobinNotBad/BiliClient/ui/RoundLayoutDeviceTest.java");
        assertTrue("圆屏几何用例应有设备交互预检", round.contains("private void assumeDeviceInteractive"));
        assertTrue("旧版菜单断言前应做环境预检",
                round.contains("assumeDeviceInteractive(\"listEdgesStayInsideCircle"));
        //预检只在非交互态跳过，交互态仍走原断言——验证目标不得被移除。
        assertTrue("pageName 严格断言仍应保留", smoke.contains("：pageName 不可见"));
        assertTrue("旧版菜单严格断言仍应保留", round.contains("旧版菜单不可见"));
    }
}
