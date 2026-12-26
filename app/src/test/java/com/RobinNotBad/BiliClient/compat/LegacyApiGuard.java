package com.RobinNotBad.BiliClient.compat;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * minSdk 19（Android 4.4）兼容性守卫的核心扫描器（纯 JVM，无 Android 依赖，供单测调用）。
 *
 * <p>为什么单独成测试辅助类：
 * <ul>
 *   <li>Java 语言特性（lambda / 方法引用 / try-with-resources / diamond / switch String）
 *       由 D8 脱糖，API 19 可直接运行——<b>不禁止</b>；</li>
 *   <li>Java 8+ <b>标准库 API</b>（java.util.function/stream/Optional/java.time/Map 默认方法等）
 *       没有开启 coreLibraryDesugaring 时不会脱糖，API 19~23/26 会 NoClassDefFoundError /
 *       NoSuchMethodError——<b>禁止</b>；</li>
 *   <li>Android Framework 高版本 API（Build.SUPPORTED_ABIS / isScreenRound / NotificationChannel 等）
 *       必须在 SDK_INT 判断范围内调用；扫描器用轻量控制流分析确认守卫是否有效，
 *       已知安全调用走显式白名单并写明理由。</li>
 * </ul>
 *
 * <p>这是源码级守卫，与 AGP 的 manifest merger / AAR minSdk 校验、构建产物反汇编审计互补。
 */
public final class LegacyApiGuard {

    /** 一条违规：文件、行号、命中 token、原因。 */
    public static final class Violation {
        public final String path;
        public final int line;
        public final String token;
        public final String reason;
        /** true = Android Framework API 规则；false = Java 标准库 API 规则。 */
        public final boolean framework;

        Violation(String path, int line, String token, String reason, boolean framework) {
            this.path = path;
            this.line = line;
            this.token = token;
            this.reason = reason;
            this.framework = framework;
        }

        @Override
        public String toString() {
            return path + ":" + line + " [" + token + "] " + reason;
        }
    }

    /** 已知安全调用白名单：只在指定文件里放过指定 token，必须给原因。 */
    public static final class WhitelistRule {
        public final String pathSuffix;
        public final String token;
        public final String reason;

        public WhitelistRule(String pathSuffix, String token, String reason) {
            this.pathSuffix = pathSuffix;
            this.token = token;
            this.reason = reason;
        }
    }

    private static final class JavaRule {
        final Pattern pattern;
        final String token;
        final String reason;

        JavaRule(String regex, String token, String reason) {
            this.pattern = Pattern.compile(regex);
            this.token = token;
            this.reason = reason;
        }
    }

    private static final class FrameworkRule {
        final Pattern pattern;
        final String token;
        final int minApi;
        final String reason;

        FrameworkRule(String regex, String token, int minApi, String reason) {
            this.pattern = Pattern.compile(regex);
            this.token = token;
            this.minApi = minApi;
            this.reason = reason;
        }
    }

    private static final List<JavaRule> JAVA_RULES = Arrays.asList(
            new JavaRule("\\bjava\\.util\\.function\\b", "java.util.function",
                    "Java 8 函数接口是 API 24+ 类库，D8 语言脱糖不覆盖"),
            new JavaRule("\\bjava\\.util\\.stream\\b", "java.util.stream", "Stream API 需要 API 24+"),
            new JavaRule("\\.stream\\s*\\(", ".stream(", "Stream API 需要 API 24+；改用 for 循环"),
            new JavaRule("\\.parallelStream\\s*\\(", ".parallelStream(", "Stream API 需要 API 24+"),
            new JavaRule("(?:\\bjava\\.util\\.)?\\bOptional\\s*<", "Optional<T>", "Optional 需要 API 24+"),
            new JavaRule("\\bOptional\\.", "Optional.", "Optional 需要 API 24+"),
            new JavaRule("\\bjava\\.time\\.", "java.time", "java.time 需要 API 26+"),
            new JavaRule("\\bjava\\.util\\.Base64\\b", "java.util.Base64", "java.util.Base64 需要 API 26+（用 android.util.Base64）"),
            new JavaRule("\\bjava\\.nio\\.file\\.", "java.nio.file", "java.nio.file 需要 API 26+"),
            new JavaRule("\\bjava\\.net\\.http\\.", "java.net.http", "java.net.http 在 Android API19 不存在"),
            new JavaRule("\\bCompletableFuture\\b", "CompletableFuture", "CompletableFuture 需要 API 24+"),
            new JavaRule("\\bLongAdder\\b", "LongAdder", "LongAdder 需要 API 24+"),
            new JavaRule("\\bStringJoiner\\b", "StringJoiner", "StringJoiner 需要 API 24+"),
            new JavaRule("\\bUncheckedIOException\\b", "UncheckedIOException", "UncheckedIOException 需要 API 24+"),
            new JavaRule("\\.newKeySet\\s*\\(", ".newKeySet(", "ConcurrentHashMap.newKeySet 需要 API 24+"),
            new JavaRule("\\bThreadLocal\\.withInitial\\b", "ThreadLocal.withInitial", "ThreadLocal.withInitial 需要 API 24+"),
            new JavaRule("\\bComparator\\.(?:comparing|comparingInt|comparingLong|comparingDouble|thenComparing)\\b",
                    "Comparator.comparing", "Comparator.comparing* 需要 API 24+"),
            new JavaRule("\\bString\\.join\\s*\\(", "String.join", "String.join 需要 API 26+"),
            new JavaRule("\\.computeIfAbsent\\s*\\(", ".computeIfAbsent(", "Map 默认方法/函数接口需要 API 24+"),
            new JavaRule("\\.computeIfPresent\\s*\\(", ".computeIfPresent(", "Map 默认方法/函数接口需要 API 24+"),
            new JavaRule("\\.removeIf\\s*\\(", ".removeIf(", "Collection.removeIf 需要 API 24+"),
            new JavaRule("\\.forEach\\s*\\(", ".forEach(", "Iterable/Map.forEach 需要 API 24+（自定义 forEach 请白名单）"),
            new JavaRule("\\.getOrDefault\\s*\\(", ".getOrDefault(", "Map.getOrDefault 需要 API 24+（自定义同名方法请白名单）"),
            new JavaRule("\\.sort\\s*\\(", ".sort(", "List.sort 需要 API 24+（用 Collections.sort）"),
            new JavaRule("\\.chars\\s*\\(\\s*\\)", ".chars()", "CharSequence.chars 需要 API 24+"),
            new JavaRule("\\.codePoints\\s*\\(\\s*\\)", ".codePoints()", "CharSequence.codePoints 需要 API 24+"),
            new JavaRule("\\bCollectors\\.", "Collectors.", "java.util.stream 需要 API 24+"),
            new JavaRule("\\b(?:List|Map|Set)\\.of\\s*\\(", "List/Map/Set.of", "Java 9 集合工厂在 Android API19 不存在"),
            new JavaRule("\\bMap\\.entry\\s*\\(", "Map.entry", "Java 9 Map.entry 在 Android API19 不存在"),
            new JavaRule("\\bFunctionalInterface\\b", "FunctionalInterface", "java.lang.FunctionalInterface 需要 API 24+")
    );

    private static final List<FrameworkRule> FRAMEWORK_RULES = Arrays.asList(
            new FrameworkRule("\\bBuild\\.SUPPORTED_ABIS\\b", "Build.SUPPORTED_ABIS", 21,
                    "SUPPORTED_ABIS 是 API 21 字段，需 SDK_INT >= 21 或回落 Build.CPU_ABI"),
            new FrameworkRule("\\.isScreenRound\\s*\\(", ".isScreenRound()", 23,
                    "Configuration.isScreenRound 是 API 23 方法"),
            new FrameworkRule("\\bnew\\s+NotificationChannel\\s*\\(", "new NotificationChannel", 26,
                    "NotificationChannel 是 API 26 类"),
            new FrameworkRule("\\.createNotificationChannel\\s*\\(", ".createNotificationChannel(", 26,
                    "createNotificationChannel 是 API 26 方法"),
            new FrameworkRule("\\.startForegroundService\\s*\\(", ".startForegroundService(", 26,
                    "startForegroundService 是 API 26 方法"),
            new FrameworkRule("\\.getExternalMediaDirs\\s*\\(", ".getExternalMediaDirs(", 21,
                    "getExternalMediaDirs 是 API 21 方法"),
            new FrameworkRule("\\.setBackgroundTintList\\s*\\(", ".setBackgroundTintList(", 21,
                    "View.setBackgroundTintList 是 API 21 方法（MaterialButton 重写/ViewCompat 白名单）"),
            new FrameworkRule("\\.getSystemService\\s*\\(\\s*[A-Za-z0-9_$.]+\\.class", ".getSystemService(Class)", 23,
                    "getSystemService(Class) 是 API 23 方法"),
            new FrameworkRule("\\bnew\\s+MediaSessionHelper\\s*\\(", "new MediaSessionHelper", 21,
                    "MediaSessionHelper 内部直接用 android.media.session（API 21）"),
            new FrameworkRule("\\bandroid\\.media\\.session\\.", "android.media.session", 21,
                    "android.media.session.* 是 API 21 类，必须隔离在 MediaSessionHelper 并守卫实例化"),
            new FrameworkRule("\\.setTooltipText\\s*\\(", ".setTooltipText(", 26,
                    "View.setTooltipText 是 API 26 方法"),
            new FrameworkRule("\\.checkSelfPermission\\s*\\(", ".checkSelfPermission(", 23,
                    "checkSelfPermission 是 API 23 方法"),
            new FrameworkRule("\\.requestPermissions\\s*\\(", ".requestPermissions(", 23,
                    "requestPermissions 是 API 23 方法"),
            new FrameworkRule("(?<!HandlerCompat)\\.hasCallbacks\\s*\\(", ".hasCallbacks(", 29,
                    "Handler.hasCallbacks 是 API 29 才进入公开 SDK 的方法（API19 只有隐藏实现），请改用 HandlerCompat.hasCallbacks 或布尔标记")
    );

    private static final Map<String, Integer> VERSION_CODES = new HashMap<>();

    static {
        VERSION_CODES.put("KITKAT", 19);
        VERSION_CODES.put("KITKAT_WATCH", 20);
        VERSION_CODES.put("LOLLIPOP", 21);
        VERSION_CODES.put("LOLLIPOP_MR1", 22);
        VERSION_CODES.put("M", 23);
        VERSION_CODES.put("N", 24);
        VERSION_CODES.put("N_MR1", 25);
        VERSION_CODES.put("O", 26);
        VERSION_CODES.put("O_MR1", 27);
        VERSION_CODES.put("P", 28);
        VERSION_CODES.put("Q", 29);
        VERSION_CODES.put("R", 30);
        VERSION_CODES.put("S", 31);
        VERSION_CODES.put("S_V2", 32);
        VERSION_CODES.put("TIRAMISU", 33);
    }

    private LegacyApiGuard() {
    }

    /** 实际仓库扫描使用的白名单：每条都必须写明为什么安全。 */
    public static List<WhitelistRule> defaultWhitelist() {
        return Arrays.asList(
                new WhitelistRule("ui/theme/UiAlpha.java", ".setBackgroundTintList(",
                        "MaterialButton 重写了 setBackgroundTintList（material 1.9.0），非 View API21"),
                new WhitelistRule("activity/settings/ThemeColorActivity.java", ".setBackgroundTintList(",
                        "previewButton 声明类型为 MaterialButton，重写方法在 API19 可用"),
                new WhitelistRule("adapter/dynamic/UserDynamicAdapter.java", ".setBackgroundTintList(",
                        "followBtn/msgBtn/favBtn 均为 MaterialButton，重写方法在 API19 可用"),
                new WhitelistRule("helper/MediaSessionHelper.java", "android.media.session",
                        "API21 隔离层：仅在被 SDK_INT 守卫的调用方实例化（见 initMediaSession）"),
                new WhitelistRule("util/Cookies.java", ".getOrDefault(",
                        "Cookies 自定义同名方法（Map.get + 判空），不是 Java8 Map 默认方法"),
                new WhitelistRule("activity/player/PlayerDanmuClientListener.java", ".getOrDefault(",
                        "调用 Cookies.getOrDefault 自定义方法（已核实接收者类型）"),
                new WhitelistRule("api/CookiesApi.java", ".getOrDefault(",
                        "调用 Cookies.getOrDefault 自定义方法（已核实接收者类型）")
        );
    }

    /** 扫描一个源码字符串。path 用于白名单匹配与报告。 */
    public static List<Violation> scanJavaSource(String path, String source, List<WhitelistRule> whitelist) {
        List<Violation> violations = new ArrayList<>();
        if (source == null) return violations;
        String code = stripCommentsAndLiterals(source);
        String[] lines = code.split("\n", -1);

        for (JavaRule rule : JAVA_RULES) {
            collectMatches(path, code, lines, rule.pattern, rule.token, rule.reason, -1, whitelist, violations);
        }
        for (FrameworkRule rule : FRAMEWORK_RULES) {
            Matcher matcher = rule.pattern.matcher(code);
            while (matcher.find()) {
                int offset = matcher.start();
                int line = lineNumberAt(code, offset);
                String lineText = line < lines.length ? lines[line - 1] : "";
                if (isExempt(path, rule.token, lineText)) continue;
                if (isWhitelisted(path, rule.token, whitelist)) continue;
                if (hasSdkGuard(code, offset, rule.minApi)) continue;
                violations.add(new Violation(path, line, rule.token, rule.reason, true));
            }
        }
        return violations;
    }

    private static void collectMatches(String path, String code, String[] lines, Pattern pattern,
                                       String token, String reason, int minApi,
                                       List<WhitelistRule> whitelist, List<Violation> out) {
        Matcher matcher = pattern.matcher(code);
        while (matcher.find()) {
            int offset = matcher.start();
            int line = lineNumberAt(code, offset);
            String lineText = line < lines.length ? lines[line - 1] : "";
            if (isExempt(path, token, lineText)) continue;
            if (isWhitelisted(path, token, whitelist)) continue;
            if (minApi > 0 && hasSdkGuard(code, offset, minApi)) continue;
            out.add(new Violation(path, line, token, reason, false));
        }
    }

    /** 不安全调用点自身的豁免（同一行可判定的库重写/包装方法）。 */
    private static boolean isExempt(String path, String token, String lineText) {
        if (".setBackgroundTintList(".equals(token)) {
            return lineText.contains("ViewCompat.setBackgroundTintList(");
        }
        if (".sort(".equals(token)) {
            return lineText.contains("Collections.sort(") || lineText.contains("Arrays.sort(");
        }
        if (".getOrDefault(".equals(token)) {
            return lineText.contains(".getCookies().getOrDefault(");
        }
        if (".checkSelfPermission(".equals(token)) {
            return lineText.contains("ContextCompat.checkSelfPermission(");
        }
        if (".requestPermissions(".equals(token)) {
            return lineText.contains("ActivityCompat.requestPermissions(");
        }
        if (".setTooltipText(".equals(token)) {
            return lineText.contains("TooltipCompat.setTooltipText(");
        }
        return false;
    }

    private static boolean isWhitelisted(String path, String token, List<WhitelistRule> whitelist) {
        if (whitelist == null) return false;
        for (WhitelistRule rule : whitelist) {
            if (rule.pathSuffix != null && path.endsWith(rule.pathSuffix)
                    && rule.token != null && token.contains(rule.token)) {
                return true;
            }
        }
        return false;
    }

    private static int lineNumberAt(String text, int offset) {
        int line = 1;
        int limit = Math.min(offset, text.length());
        for (int i = 0; i < limit; i++) {
            if (text.charAt(i) == '\n') line++;
        }
        return line;
    }

    /**
     * 去掉注释与字符串/字符/文本块字面量，保留换行与长度。
     * 这样注释里的反面教材、日志文案里的 API 名字都不会误报。
     */
    static String stripCommentsAndLiterals(String source) {
        int n = source.length();
        StringBuilder out = new StringBuilder(n);
        int i = 0;
        while (i < n) {
            char c = source.charAt(i);
            char next = i + 1 < n ? source.charAt(i + 1) : 0;
            if (c == '/' && next == '/') {
                while (i < n && source.charAt(i) != '\n') {
                    out.append(' ');
                    i++;
                }
                continue;
            }
            if (c == '/' && next == '*') {
                out.append("  ");
                i += 2;
                while (i < n) {
                    if (source.charAt(i) == '*' && i + 1 < n && source.charAt(i + 1) == '/') {
                        out.append("  ");
                        i += 2;
                        break;
                    }
                    char ch = source.charAt(i);
                    out.append(ch == '\n' ? '\n' : ' ');
                    i++;
                }
                continue;
            }
            if (c == '"' && next == '"' && i + 2 < n && source.charAt(i + 2) == '"') {
                out.append("   ");
                i += 3;
                while (i < n) {
                    if (source.charAt(i) == '"' && i + 1 < n && source.charAt(i + 1) == '"'
                            && i + 2 < n && source.charAt(i + 2) == '"') {
                        out.append("   ");
                        i += 3;
                        break;
                    }
                    char ch = source.charAt(i);
                    out.append(ch == '\n' ? '\n' : ' ');
                    i++;
                }
                continue;
            }
            if (c == '"' || c == '\'') {
                char quote = c;
                out.append(' ');
                i++;
                while (i < n) {
                    char ch = source.charAt(i);
                    if (ch == '\\' && i + 1 < n) {
                        out.append(' ');
                        i++;
                        char esc = source.charAt(i);
                        out.append(esc == '\n' ? '\n' : ' ');
                        i++;
                        continue;
                    }
                    out.append(ch == '\n' ? '\n' : ' ');
                    i++;
                    if (ch == quote) break;
                }
                continue;
            }
            out.append(c);
            i++;
        }
        return out.toString();
    }

    /**
     * 判断 offset 处调用是否处于有效的 SDK_INT >= minApi 保护范围内。
     *
     * <p>支持三种写法：
     * 1) {@code if (SDK_INT >= X) { ...调用... }} / 单语句 if；
     * 2) 表达式/三元/同行 if 中先出现 {@code SDK_INT >= X}；
     * 3) 方法前部的早退守卫 {@code if (SDK_INT < X) return;}（及 {@code if (<X) ... else ...}）。
     * 只认字面量或 {@code Build.VERSION_CODES.*}；不会把别的方法里的守卫算进来。
     */
    static boolean hasSdkGuard(String code, int callOffset, int minApi) {
        int methodStart = findEnclosingMethodStart(code, callOffset);
        if (methodStart < 0) methodStart = 0;
        String region = code.substring(methodStart, callOffset);

        // 3) 早退守卫：if (SDK_INT < X) return/continue; 或 if (<X) ... else ... 的 else 分支
        Matcher early = Pattern.compile(
                "(?:Build\\.VERSION\\.)?SDK_INT\\s*<\\s*(Build\\.VERSION_CODES\\.[A-Z0-9_]+|\\d+)").matcher(region);
        while (early.find()) {
            int guardApi = parseApiLevel(early.group(1));
            if (guardApi >= minApi) {
                String after = region.substring(early.end());
                if (after.contains("return") || after.contains("continue") || after.contains("else")) {
                    return true;
                }
            }
        }

        // 1) if 条件块包含调用点（必须用完整 code 找闭合花括号，region 在调用点处截断）
        Matcher ifMatcher = Pattern.compile("\\bif\\s*\\(").matcher(region);
        while (ifMatcher.find()) {
            int openParen = methodStart + ifMatcher.end() - 1;
            int closeParen = matchParen(code, openParen);
            if (closeParen < 0 || closeParen > code.length()) continue;
            String condition = code.substring(openParen + 1, closeParen);
            int positive = guardThreshold(condition, false);
            int negative = guardThreshold(condition, true);
            int afterCond = skipWhitespace(code, closeParen + 1);
            int bodyStart = afterCond;
            int bodyEnd;
            if (afterCond < code.length() && code.charAt(afterCond) == '{') {
                int closeBrace = matchBrace(code, afterCond);
                if (closeBrace < 0) continue;
                bodyStart = afterCond + 1;
                bodyEnd = closeBrace;
            } else {
                int semi = code.indexOf(';', afterCond);
                bodyEnd = semi < 0 ? code.length() : semi + 1;
            }
            boolean inBody = callOffset > bodyStart && callOffset <= bodyEnd;
            if (inBody && positive >= minApi) return true;
            if (!inBody && negative >= minApi) {
                int elsePos = skipWhitespace(code, bodyEnd);
                if (code.startsWith("else", elsePos)) {
                    int elseBodyStart = skipWhitespace(code, elsePos + 4);
                    int elseEnd;
                    if (elseBodyStart < code.length() && code.charAt(elseBodyStart) == '{') {
                        int cb = matchBrace(code, elseBodyStart);
                        elseEnd = cb < 0 ? code.length() : cb;
                    } else {
                        int semi = code.indexOf(';', elseBodyStart);
                        elseEnd = semi < 0 ? code.length() : semi + 1;
                    }
                    if (callOffset > elseBodyStart && callOffset <= elseEnd) return true;
                }
            }
        }

        // 2) 同一表达式/语句内先出现正向守卫（三元、&&、同行 if）
        int stmtStart = 0;
        for (int i = region.length() - 1; i >= 0; i--) {
            char c = region.charAt(i);
            if (c == ';' || c == '{' || c == '}') {
                stmtStart = i + 1;
                break;
            }
        }
        String stmt = region.substring(stmtStart);
        int positive = guardThreshold(stmt, false);
        return positive >= minApi;
    }

    /** 条件文本里最高有效的 SDK_INT 门槛；min=true 取 < X 形式。 */
    private static int guardThreshold(String condition, boolean less) {
        int best = 0;
        String regex = less
                ? "(?:Build\\.VERSION\\.)?SDK_INT\\s*<\\s*(Build\\.VERSION_CODES\\.[A-Z0-9_]+|\\d+)"
                : "(?:Build\\.VERSION\\.)?SDK_INT\\s*(>=|>)\\s*(Build\\.VERSION_CODES\\.[A-Z0-9_]+|\\d+)";
        Matcher matcher = Pattern.compile(regex).matcher(condition);
        while (matcher.find()) {
            String apiToken;
            int delta = 0;
            if (less) {
                apiToken = matcher.group(1);
            } else {
                apiToken = matcher.group(2);
                if (">".equals(matcher.group(1))) delta = 1;
            }
            int level = parseApiLevel(apiToken);
            if (level > 0) best = Math.max(best, level + delta);
        }
        return best;
    }

    private static int parseApiLevel(String token) {
        if (token == null) return 0;
        if (token.startsWith("Build.VERSION_CODES.")) {
            Integer value = VERSION_CODES.get(token.substring("Build.VERSION_CODES.".length()));
            return value == null ? 0 : value;
        }
        try {
            return Integer.parseInt(token);
        } catch (NumberFormatException ignored) {
            return 0;
        }
    }

    private static int skipWhitespace(String text, int i) {
        while (i < text.length() && Character.isWhitespace(text.charAt(i))) i++;
        return i;
    }

    private static int matchParen(String text, int open) {
        int depth = 0;
        for (int i = open; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c == '(') depth++;
            else if (c == ')') {
                depth--;
                if (depth == 0) return i;
            }
        }
        return -1;
    }

    private static int matchBrace(String text, int open) {
        int depth = 0;
        for (int i = open; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c == '{') depth++;
            else if (c == '}') {
                depth--;
                if (depth == 0) return i;
            }
        }
        return -1;
    }

    /** 由内向外找最近的「方法体」起始 `{` 位置；找不到返回 -1。 */
    static int findEnclosingMethodStart(String code, int offset) {
        int[] stack = new int[64];
        int top = 0;
        int limit = Math.min(offset, code.length());
        for (int i = 0; i < limit; i++) {
            char c = code.charAt(i);
            if (c == '{') {
                if (top == stack.length) {
                    int[] grown = new int[stack.length * 2];
                    System.arraycopy(stack, 0, grown, 0, stack.length);
                    stack = grown;
                }
                stack[top++] = i;
            } else if (c == '}') {
                if (top > 0) top--;
            }
        }
        for (int s = top - 1; s >= 0; s--) {
            int bracePos = stack[s];
            if (looksLikeMethodHeader(code, bracePos)) return bracePos;
        }
        return -1;
    }

    private static boolean looksLikeMethodHeader(String code, int bracePos) {
        int start = bracePos - 1;
        while (start >= 0 && code.charAt(start) != ';' && code.charAt(start) != '{'
                && code.charAt(start) != '}') {
            start--;
        }
        String header = code.substring(start + 1, bracePos);
        // 去除尾部空白后必须以 ')' 结束（方法/构造器）
        int end = header.length() - 1;
        while (end >= 0 && Character.isWhitespace(header.charAt(end))) end--;
        if (end < 0 || header.charAt(end) != ')') return false;
        if (!header.contains("(")) return false;
        // 排除控制语句与匿名类/类声明
        String trimmed = header.trim();
        for (String keyword : new String[]{"if", "for", "while", "switch", "catch", "try", "synchronized",
                "else", "class", "interface", "enum", "new "}) {
            if (trimmed.startsWith(keyword)) return false;
        }
        // 类声明可能带 extends/implements 但不以 ')' 结尾，已排除；字段初始化赋值不是方法
        return !header.contains("=");
    }
}