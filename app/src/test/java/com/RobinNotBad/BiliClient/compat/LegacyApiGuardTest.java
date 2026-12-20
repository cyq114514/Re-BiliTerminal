package com.RobinNotBad.BiliClient.compat;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

/**
 * minSdk 19（Android 4.4）源码级 API 兼容性守卫。
 *
 * <p>检查两层：
 * <ul>
 *   <li>Java 8+ 标准库 API（API 24/26 才进入 Android，D8 语言脱糖不覆盖）；</li>
 *   <li>Android Framework 高版本 API 必须落在有效的 SDK_INT 判断范围内，或命中带理由的白名单。</li>
 * </ul>
 *
 * <p>白名单（{@link LegacyApiGuard#defaultWhitelist()}）只放过已知安全的库重写/隔离层调用，
 * 新增白名单必须在 PR 里说明原因。守卫自身的正/反向用例见 {@link LegacyApiGuardSelfTest}。
 */
public class LegacyApiGuardTest {

    private static List<File> sourceRoots() {
        List<File> roots = new ArrayList<>();
        // Gradle 单测工作目录是 app/
        File appMain = new File("src/main/java");
        File dfmMain = new File("../DanmakuFlameMaster/src/main/java");
        if (appMain.isDirectory()) roots.add(appMain);
        if (dfmMain.isDirectory()) roots.add(dfmMain);
        return roots;
    }

    private static List<File> javaSources() {
        List<File> files = new ArrayList<>();
        for (File root : sourceRoots()) {
            collect(root, files);
        }
        files.sort((a, b) -> a.getPath().compareTo(b.getPath()));
        return files;
    }

    private static void collect(File dir, List<File> out) {
        File[] children = dir.listFiles();
        if (children == null) return;
        for (File child : children) {
            if (child.isDirectory()) collect(child, out);
            else if (child.getName().endsWith(".java")) out.add(child);
        }
    }

    private static List<LegacyApiGuard.Violation> scanAll() throws Exception {
        List<LegacyApiGuard.WhitelistRule> whitelist = LegacyApiGuard.defaultWhitelist();
        List<LegacyApiGuard.Violation> violations = new ArrayList<>();
        for (File file : javaSources()) {
            String path = file.getPath().replace('\\', '/');
            String source = new String(java.nio.file.Files.readAllBytes(file.toPath()), java.nio.charset.StandardCharsets.UTF_8);
            violations.addAll(LegacyApiGuard.scanJavaSource(path, source, whitelist));
        }
        return violations;
    }

    private static String report(List<LegacyApiGuard.Violation> violations) {
        StringBuilder sb = new StringBuilder();
        for (LegacyApiGuard.Violation v : violations) {
            sb.append("  ").append(v).append('\n');
        }
        return sb.toString();
    }

    @Test
    public void scansActualSourcesAndFindsEnoughFiles() {
        List<File> files = javaSources();
        assertFalse("没有找到主源码目录（工作目录=" + new File("").getAbsolutePath() + "）", files.isEmpty());
        assertTrue("扫描到的源文件过少，疑似路径错误: " + files.size(), files.size() > 400);
    }

    @Test
    public void noJava8LibraryApisInProductionSources() throws Exception {
        List<LegacyApiGuard.Violation> all = scanAll();
        List<LegacyApiGuard.Violation> javaViolations = new ArrayList<>();
        for (LegacyApiGuard.Violation v : all) {
            if (!v.framework) javaViolations.add(v);
        }
        assertTrue("主源码使用了 minSdk 19 跑不了的 Java 8+ 标准库 API（API19~25 会 NoClassDefFoundError / NoSuchMethodError）：\n"
                + report(javaViolations), javaViolations.isEmpty());
    }

    @Test
    public void frameworkHighApiCallsAreGuardedOrWhitelisted() throws Exception {
        List<LegacyApiGuard.Violation> all = scanAll();
        List<LegacyApiGuard.Violation> frameworkViolations = new ArrayList<>();
        for (LegacyApiGuard.Violation v : all) {
            if (v.framework) frameworkViolations.add(v);
        }
        assertTrue("Android Framework 高版本 API 缺少有效的 SDK_INT 判断（或未登记白名单理由）：\n"
                + report(frameworkViolations), frameworkViolations.isEmpty());
    }

    private static boolean javaViolationsReason(String reason) {
        return reason.contains("API 24") || reason.contains("API 26") || reason.contains("Java 9")
                || reason.contains("Android API19 不存在");
    }

    @Test
    public void whitelistRulesCarryReasons() {
        for (LegacyApiGuard.WhitelistRule rule : LegacyApiGuard.defaultWhitelist()) {
            assertTrue("白名单必须写明路径与 token: " + rule.pathSuffix, rule.pathSuffix != null && !rule.pathSuffix.isEmpty());
            assertTrue("白名单必须说明为什么安全: " + rule.token, rule.reason != null && rule.reason.length() >= 8);
        }
    }
}