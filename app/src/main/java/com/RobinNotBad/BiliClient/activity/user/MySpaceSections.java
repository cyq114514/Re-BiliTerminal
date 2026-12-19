package com.RobinNotBad.BiliClient.activity.user;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/** Stable keys for the two optional personal-center sections. */
public final class MySpaceSections {
    public static final String PREF = "myspace_menu_sections";
    public static final List<String> KNOWN = Collections.unmodifiableList(Arrays.asList(
            "follow", "watchlater", "favorite", "bangumi", "history", "creative",
            "vip", "login_record", "coin_log", "exp_log", "edit_sign", "blacklist"));

    public final List<String> primary = new ArrayList<>();
    public final List<String> more = new ArrayList<>();

    public static MySpaceSections decode(String saved) {
        MySpaceSections result = new MySpaceSections();
        String[] parts = saved.split("\\|", -1);
        Set<String> seen = new LinkedHashSet<>();
        if (parts.length == 2) {
            read(parts[0], result.primary, seen);
            read(parts[1], result.more, seen);
        }
        for (String key : KNOWN) if (seen.add(key)) result.primary.add(key);
        return result;
    }

    private static void read(String part, List<String> into, Set<String> seen) {
        for (String key : part.split(";")) {
            if (KNOWN.contains(key) && seen.add(key)) into.add(key);
        }
    }

    public void move(String key, boolean toMore) {
        List<String> target = toMore ? more : primary;
        List<String> source = toMore ? primary : more;
        if (source.remove(key)) target.add(key);
    }

    public boolean shift(String key, int delta) {
        List<String> section = more.contains(key) ? more : primary;
        int from = section.indexOf(key);
        int to = from + delta;
        if (from < 0 || to < 0 || to >= section.size()) return false;
        Collections.swap(section, from, to);
        return true;
    }

    public String encode() {
        if (more.isEmpty() && KNOWN.equals(primary)) return "";
        return write(primary) + "|" + write(more);
    }

    private static String write(List<String> keys) {
        StringBuilder value = new StringBuilder();
        for (String key : keys) {
            if (value.length() > 0) value.append(';');
            value.append(key);
        }
        return value.toString();
    }

    public static String label(String key) {
        switch (key) {
            case "follow": return "关注";
            case "watchlater": return "稍后再看";
            case "favorite": return "收藏";
            case "bangumi": return "追番列表";
            case "history": return "历史记录";
            case "creative": return "创作中心";
            case "vip": return "大会员";
            case "login_record": return "登录记录";
            case "coin_log": return "硬币变化记录";
            case "exp_log": return "经验变化记录";
            case "edit_sign": return "修改资料";
            case "blacklist": return "黑名单";
            default: return key;
        }
    }
}
