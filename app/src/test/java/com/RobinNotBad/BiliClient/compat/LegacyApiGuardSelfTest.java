package com.RobinNotBad.BiliClient.compat;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/**
 * 守卫自身的正/反向测试：证明它既不会滥杀语言特性/安全 API，也能真的抓到不兼容调用。
 */
public class LegacyApiGuardSelfTest {

    private static List<LegacyApiGuard.Violation> scan(String source) {
        return LegacyApiGuard.scanJavaSource("Fixture.java", source, Collections.<LegacyApiGuard.WhitelistRule>emptyList());
    }

    private static void assertHasToken(String source, String token) {
        List<LegacyApiGuard.Violation> violations = scan(source);
        for (LegacyApiGuard.Violation v : violations) {
            if (v.token.equals(token)) return;
        }
        throw new AssertionError("期望守卫命中 [" + token + "]，实际: " + violations);
    }

    private static void assertNoViolation(String source) {
        List<LegacyApiGuard.Violation> violations = scan(source);
        assertTrue("不应有违规，实际: " + violations, violations.isEmpty());
    }

    @Test
    public void javaLanguageFeaturesDesugaredByD8AreAllowed() {
        String source = "package fixture;\n"
                + "import java.util.*;\n"
                + "import java.io.*;\n"
                + "class Fixture {\n"
                + "  interface Callback { void run(int x); }\n"
                + "  void ok(Callback cb, List<String> list) throws Exception {\n"
                + "    Callback local = x -> { int y = x + 1; };\n"
                + "    Collections.sort(list, (a, b) -> a.compareTo(b));\n"
                + "    Runnable ref = this::helper;\n"
                + "    List<String> diamond = new ArrayList<>();\n"
                + "    String mode = \"a\";\n"
                + "    switch (mode) { case \"a\": break; default: break; }\n"
                + "    try (InputStream in = new FileInputStream(\"x\")) { in.read(); }\n"
                + "  }\n"
                + "  void helper() {}\n"
                + "}\n";
        assertNoViolation(source);
    }

    @Test
    public void java8LibraryApisAreFlaggedOneByOne() {
        assertHasToken("import java.util.function.Consumer; class F {}", "java.util.function");
        assertHasToken("import java.util.stream.Stream; class F {}", "java.util.stream");
        assertHasToken("class F { void a(java.util.List<String> l) { l.stream().count(); } }", ".stream(");
        assertHasToken("class F { void a(java.util.List<String> l) { l.parallelStream(); } }", ".parallelStream(");
        assertHasToken("import java.util.Optional; class F { Optional<String> o; }", "Optional<T>");
        assertHasToken("class F { Optional<String> o; }", "Optional<T>"); // 同样捕获隐式 java.util.Optional
        assertHasToken("import java.time.Instant; class F { Instant i; }", "java.time");
        assertHasToken("import java.util.Base64; class F { void a() { Base64.getEncoder(); } }", "java.util.Base64");
        assertHasToken("import java.util.concurrent.CompletableFuture; class F { CompletableFuture<String> f; }", "CompletableFuture");
        assertHasToken("import java.util.concurrent.ConcurrentHashMap; class F { void a() { ConcurrentHashMap.newKeySet(); } }", ".newKeySet(");
        assertHasToken("class F { void a() { ThreadLocal.withInitial(() -> \"\"); } }", "ThreadLocal.withInitial");
        assertHasToken("import java.util.Comparator; class F { void a() { Comparator.comparing(String::length); } }", "Comparator.comparing");
        assertHasToken("class F { void a() { String.join(\",\", \"a\", \"b\"); } }", "String.join");
        assertHasToken("import java.util.Map; class F { void a(Map<String,String> m) { m.computeIfAbsent(\"k\", k -> \"v\"); } }", ".computeIfAbsent(");
        assertHasToken("class F { void a(java.util.List<String> l) { l.removeIf(x -> true); } }", ".removeIf(");
        assertHasToken("class F { void a(java.util.List<String> l) { l.forEach(x -> {}); } }", ".forEach(");
        assertHasToken("import java.util.Map; class F { void a(Map<String,String> m) { m.getOrDefault(\"k\", \"v\"); } }", ".getOrDefault(");
        assertHasToken("import java.util.List; class F { void a(List<String> l) { l.sort(null); } }", ".sort(");
        assertHasToken("import java.util.List; class F { void a(String s) { s.chars(); } }", ".chars()");
    }

    @Test
    public void safeJavaApisAreNotFlagged() {
        String source = "import java.util.*;\n"
                + "import java.util.concurrent.ConcurrentHashMap;\n"
                + "class F {\n"
                + "  void ok(List<String> l, String[] arr, ConcurrentHashMap<String, String> map) {\n"
                + "    Collections.sort(l, null);\n"
                + "    Collections.reverseOrder();\n"
                + "    Arrays.sort(arr);\n"
                + "    map.putIfAbsent(\"k\", \"v\");\n"
                + "    Objects.requireNonNull(l);\n"
                + "    \"a,b\".replaceAll(\",\", \"-\");\n"
                + "    NetWorkUtil.getCookies().getOrDefault(\"buvid3\", \"\");\n"
                + "  }\n"
                + "}\n";
        assertNoViolation(source);
    }

    @Test
    public void unguardedFrameworkCallsAreFlagged() {
        assertHasToken("class F { void a() { String[] abis = Build.SUPPORTED_ABIS; } }", "Build.SUPPORTED_ABIS");
        assertHasToken("class F { void a(android.content.res.Configuration c) { c.isScreenRound(); } }", ".isScreenRound()");
        assertHasToken("class F { void a(android.content.Context c, Object n) { new NotificationChannel(\"id\", \"n\", 0); } }", "new NotificationChannel");
        assertHasToken("class F { void a(android.content.Context c, android.content.Intent i) { c.startForegroundService(i); } }", ".startForegroundService(");
        assertHasToken("class F { void a(android.content.Context c) { c.getExternalMediaDirs(); } }", ".getExternalMediaDirs(");
        assertHasToken("class F { void a(android.view.View v) { v.setBackgroundTintList(null); } }", ".setBackgroundTintList(");
        assertHasToken("class F { void a(android.content.Context c) { c.getSystemService(android.app.NotificationManager.class); } }", ".getSystemService(Class)");
        assertHasToken("class F { void a(android.os.Handler h, Runnable r) { h.hasCallbacks(r); } }", ".hasCallbacks(");
    }

    @Test
    public void handlerCompatHasCallbacksIsAllowed() {
        assertNoViolation("import androidx.core.os.HandlerCompat; class F { void a(android.os.Handler h, Runnable r) {"
                + " if (!HandlerCompat.hasCallbacks(h, r)) h.postDelayed(r, 100L); } }");
        // API29 已有公开实现，但项目 minSdk 19：无 SDK 守卫的直调仍必须被标记
        assertHasToken("class F { void a(android.os.Handler h, Runnable r) { if (false) h.hasCallbacks(r); } }",
                ".hasCallbacks(");
    }

    @Test
    public void validSdkGuardsPass() {
        assertNoViolation("class F { void a() { if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) { String[] x = Build.SUPPORTED_ABIS; } } }");
        assertNoViolation("class F { void a(android.content.res.Configuration c) { if (Build.VERSION.SDK_INT < 23) return; c.isScreenRound(); } }");
        assertNoViolation("class F { void a() { if (Build.VERSION.SDK_INT >= 26) { Object o = new NotificationChannel(\"id\", \"n\", 0); } } }");
        assertNoViolation("class F { void a(android.content.Context c) { File[] d = Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP ? c.getExternalMediaDirs() : null; } }");
        assertNoViolation("class F { void a() { String abi = \"\"; if (Build.VERSION.SDK_INT < 21) abi = Build.CPU_ABI; else if (Build.SUPPORTED_ABIS != null) abi = Build.SUPPORTED_ABIS[0]; } }");
        assertNoViolation("class F { void a(android.content.Context c) { if (Build.VERSION.SDK_INT < 21) return; new MediaSessionHelper(c, \"x\", null); } }");
        assertNoViolation("class F { void a() { if (Build.VERSION.SDK_INT >= 26) c.startForegroundService(i); } }");
    }

    @Test
    public void insufficientOrOutOfScopeGuardsStillFlag() {
        // 守卫门槛不够：API23 守卫不覆盖 API26 的 NotificationChannel
        assertHasToken("class F { void a() { if (Build.VERSION.SDK_INT >= 23) { new NotificationChannel(\"id\", \"n\", 0); } } }",
                "new NotificationChannel");
        // 守卫在另一个方法里，不能保护这个方法
        assertHasToken("class F { void guarded() { if (Build.VERSION.SDK_INT >= 26) {} } void a() { new NotificationChannel(\"id\", \"n\", 0); } }",
                "new NotificationChannel");
        // 守卫块已经结束，调用在块外
        assertHasToken("class F { void a() { if (Build.VERSION.SDK_INT >= 26) { helper(); } new NotificationChannel(\"id\", \"n\", 0); } void helper() {} }",
                "new NotificationChannel");
        // 负向分支（SDK_INT < 26 里面）调用高 API
        assertHasToken("class F { void a() { if (Build.VERSION.SDK_INT < 26) { new NotificationChannel(\"id\", \"n\", 0); } } }",
                "new NotificationChannel");
    }

    @Test
    public void commentsAndStringLiteralsDoNotTrigger() {
        String source = "/* Build.SUPPORTED_ABIS 是 API21；java.util.function 是反面教材 */\n"
                + "class F {\n"
                + "  // NotificationChannel / java.time.Instant 只出现在注释\n"
                + "  String s = \"Build.SUPPORTED_ABIS NotificationChannel list.stream() m.getOrDefault(\";\n"
                + "  char c = '\"';\n"
                + "}\n";
        assertNoViolation(source);
    }

    @Test
    public void whitelistNeedsPathAndTokenAndReason() {
        String source = "class F { void a(android.view.View v) { v.setBackgroundTintList(null); } }";
        assertFalse(scan(source).isEmpty());
        List<LegacyApiGuard.WhitelistRule> rules = Arrays.asList(
                new LegacyApiGuard.WhitelistRule("Foo.java", ".setBackgroundTintList(", "MaterialButton override"));
        List<LegacyApiGuard.Violation> allowed = LegacyApiGuard.scanJavaSource("x/Foo.java", source, rules);
        assertTrue("正确路径+token 的白名单应放过", allowed.isEmpty());
        assertEquals("错误路径不能命中白名单", 1, LegacyApiGuard.scanJavaSource("x/Bar.java", source, rules).size());
        assertTrue("白名单规则必须给出理由", rules.get(0).reason.length() > 8);
    }
}