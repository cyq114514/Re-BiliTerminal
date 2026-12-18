package com.RobinNotBad.BiliClient.compat;

import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

/**
 * 依赖与构建配置的兼容性守卫：
 * - minSdk 必须保持 19，targetSdk/compileSdk 不被顺手改动；
 * - 关键依赖版本钉死，且每条都必须带「为什么钉住」的注释（防止升级踩 API24+ 坑）；
 * - 未开启 coreLibraryDesugaring，因此 Java 8 标准库 API 守卫（LegacyApiGuardTest）是硬门禁。
 */
public class DependencyCompatGuardTest {

    private static final String[] CRITICAL_DEPENDENCIES = {
            "androidx.appcompat:appcompat:1.5.1",
            "com.google.android.material:material:1.9.0",
            "com.squareup.okhttp3:okhttp:3.12.13",
            "org.conscrypt:conscrypt-android:2.5.2",
            "org.jsoup:jsoup:1.15.3",
            "com.github.bumptech.glide:glide:4.13.2",
            "org.greenrobot:eventbus:3.2.0",
            "com.google.zxing:core:3.3.0",
            "com.google.protobuf:protobuf-javalite:3.21.12",
            "com.google.code.gson:gson:2.8.9",
            "androidx.multidex:multidex:2.0.1",
            "com.github.chrisbanes:PhotoView:2.3.0"
    };

    private static File gradleFile() {
        File local = new File("build.gradle");
        if (local.isFile()) return local;
        return new File("app/build.gradle");
    }

    private static String read(File file) throws Exception {
        return new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8);
    }

    @Test
    public void minSdkStaysAtAndroid44() throws Exception {
        String gradle = read(gradleFile());
        assertTrue("minSdk 必须保持 19（Android 4.4）：不得通过提高 minSdk 让守卫变绿",
                gradle.contains("minSdk 19"));
        assertTrue("compileSdk 必须保持 33", gradle.contains("compileSdk 33"));
        assertTrue("targetSdk 必须保持 26", gradle.contains("targetSdk 26"));
        assertTrue("未启用 coreLibraryDesugaring：Java8+ 标准库 API 必须由 LegacyApiGuardTest 禁止",
                !gradle.contains("coreLibraryDesugaring"));
    }

    @Test
    public void criticalDependenciesStayPinnedAndDocumented() throws Exception {
        String[] lines = read(gradleFile()).split("\n", -1);
        for (String coordinate : CRITICAL_DEPENDENCIES) {
            String lookup = coordinate.startsWith("androidx.multidex:multidex:")
                    ? "androidx.multidex:multidex:" : coordinate;
            int lineIndex = -1;
            for (int i = 0; i < lines.length; i++) {
                if (lines[i].contains(lookup)) {
                    lineIndex = i;
                    break;
                }
            }
            assertTrue("关键依赖版本被改动或丢失: " + coordinate, lineIndex >= 0);
            if (lookup.endsWith(":multidex:")) {
                assertTrue("multidex 版本变量必须为 2.0.1", read(gradleFile()).contains("multidex_version = \"2.0.1\""));
            }
            String reason = "";
            for (int i = Math.max(0, lineIndex - 5); i < lineIndex; i++) {
                String l = lines[i];
                if (l.trim().startsWith("//") || l.trim().startsWith("*") || l.trim().startsWith("/*")) {
                    reason += l;
                }
            }
            assertTrue("必须为锁定依赖写明原因（minSdk/API/锁/兼容）：" + coordinate
                            + " 附近注释=[" + reason + "]",
                    reason.length() > 12 && (reason.contains("锁") || reason.contains("minSdk")
                            || reason.contains("API") || reason.contains("兼容")));
        }
    }

    @Test
    public void compatibilityChecklistDocExists() {
        File local = new File("../docs/architecture/legacy-android.md");
        File root = new File("docs/architecture/legacy-android.md");
        File doc = local.isFile() ? local : root;
        assertTrue("缺少 docs/architecture/legacy-android.md（API19 约束/守卫/依赖基线说明）", doc.isFile());
    }
}