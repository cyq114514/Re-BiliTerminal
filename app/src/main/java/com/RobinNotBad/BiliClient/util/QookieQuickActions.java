package com.RobinNotBad.BiliClient.util;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * qookie 右缘快捷面板的动作注册表（测37）。
 *
 * <p>纯逻辑，不依赖任何 Android 类，便于用普通 JUnit 钉死：
 * <ul>
 *   <li>内置动作：返回 / 打开菜单 / 刷新 / 返回顶部 / 关闭软件；</li>
 *   <li>页面入口动作：{@code page:<菜单键>}，覆盖菜单页全部入口（与
 *       {@code MenuActivity.btnNames} 的键一一对应），用户可自定义取舍；</li>
 *   <li>点击行为：除「打开菜单」外，其余动作点击后不收起面板；只有菜单动作
 *       触发页面跳转/退出，必须先收起面板，否则返回来源页面时面板还飘着。</li>
 * </ul>
 *
 * <p>配置以逗号分隔的动作 id 串存 SharedPreferences；解析时过滤非法 id、去重、保序，
 * 保证设置页改坏配置也不会让面板崩溃。
 */
public final class QookieQuickActions {

    private QookieQuickActions() {}

    //内置动作 id
    public static final String ACT_BACK = "back";
    public static final String ACT_MENU = "menu";
    public static final String ACT_REFRESH = "refresh";
    public static final String ACT_TOP = "top";
    public static final String ACT_CLOSE = "close";

    /** 页面入口动作 id 前缀，后接菜单键，如 {@code page:recommend}。 */
    public static final String PAGE_PREFIX = "page:";

    /** 内置动作顺序，也是设置页与面板的默认排序。 */
    public static final String[] BUILTIN_ACTIONS = {
            ACT_MENU, ACT_BACK, ACT_REFRESH, ACT_TOP, ACT_CLOSE
    };

    /**
     * 可作为页面入口的菜单键，与 MenuActivity.btnNames 的键集合保持一致。
     * 这里用字符串而非直接引用 MenuActivity（避免纯逻辑测试加载 Activity 依赖）。
     */
    public static final String[] PAGE_KEYS = {
            "recommend", "bangumi", "movie", "short_video", "popular", "hotsearch",
            "precious", "ranking", "live", "timeline", "search", "dynamic",
            "follow_videos", "myspace", "message", "local", "settings", "music", "announcement"
    };

    /** 默认展示的动作：内置动作 + 常用页面入口。 */
    public static final String[] DEFAULT_ACTIONS = {
            ACT_MENU, ACT_BACK, ACT_REFRESH, ACT_TOP,
            PAGE_PREFIX + "recommend", PAGE_PREFIX + "dynamic",
            PAGE_PREFIX + "message", PAGE_PREFIX + "search"
    };

    /** 全部合法动作 id（内置 + 所有页面入口），供设置页列举与解析校验。 */
    public static final List<String> ALL_ACTIONS = buildAll();

    private static List<String> buildAll() {
        List<String> all = new ArrayList<>(Arrays.asList(BUILTIN_ACTIONS));
        for (String key : PAGE_KEYS) all.add(PAGE_PREFIX + key);
        return java.util.Collections.unmodifiableList(all);
    }

    /** 该 id 是否合法（在全部动作集合内）。 */
    public static boolean isValid(String id) {
        if (id == null) return false;
        for (String a : ALL_ACTIONS) if (a.equals(id)) return true;
        return false;
    }

    /** 是否为页面入口动作。 */
    public static boolean isPageAction(String id) {
        return id != null && id.startsWith(PAGE_PREFIX) && isValid(id);
    }

    /** 取页面入口动作对应的菜单键；非页面入口返回 null。 */
    public static String pageKeyOf(String id) {
        if (!isPageAction(id)) return null;
        return id.substring(PAGE_PREFIX.length());
    }

    /**
     * 点击该动作后是否应收起面板。
     * 规则：只有「打开菜单」收起；返回/刷新/回顶/关闭软件/页面入口都不收起——
     * 用户可连续点多个入口，面板保持展开；点空白区或右滑才收起。
     */
    public static boolean shouldDismissOnClick(String id) {
        return ACT_MENU.equals(id);
    }

    /** 解析配置串：过滤非法 id、去重、保序；空配置回落到默认动作。 */
    public static List<String> parseConfig(String raw) {
        Set<String> seen = new LinkedHashSet<>();
        if (raw != null && !raw.trim().isEmpty()) {
            for (String part : raw.split(",")) {
                String id = part == null ? "" : part.trim();
                if (isValid(id)) seen.add(id);
            }
        }
        if (seen.isEmpty()) seen.addAll(Arrays.asList(DEFAULT_ACTIONS));
        return new ArrayList<>(seen);
    }

    /** 序列化动作列表为配置串。 */
    public static String serialize(List<String> actions) {
        if (actions == null || actions.isEmpty()) return "";
        StringBuilder sb = new StringBuilder();
        for (String id : actions) {
            if (!isValid(id)) continue;
            if (sb.length() > 0) sb.append(',');
            sb.append(id);
        }
        return sb.toString();
    }

    /** 默认配置串。 */
    public static String defaultConfig() {
        return serialize(Arrays.asList(DEFAULT_ACTIONS));
    }
}
