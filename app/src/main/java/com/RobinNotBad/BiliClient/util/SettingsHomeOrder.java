package com.RobinNotBad.BiliClient.util;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/** Settings-home presentation only. IDs are local XML names, never destinations or preference keys. */
public final class SettingsHomeOrder {
    private static final String VERSION = "v1;";
    private static final Pattern ID = Pattern.compile("[A-Za-z0-9_]{1,80}");
    private final List<String> groups = new ArrayList<>();
    private final Map<String, List<String>> items = new LinkedHashMap<>();

    public static boolean validBackup(Object value) {
        if (!(value instanceof String)) return false;
        String raw = (String) value;
        if (raw.length() > 4096 || !raw.startsWith(VERSION)) return false;
        for (String row : raw.substring(VERSION.length()).split(";", -1)) {
            int colon = row.indexOf(':');
            if (colon < 1 || !ID.matcher(row.substring(0, colon)).matches()) return false;
            if (colon == row.length() - 1) continue;
            for (String id : row.substring(colon + 1).split(",", -1)) {
                if (!ID.matcher(id).matches()) return false;
            }
        }
        return true;
    }

    public SettingsHomeOrder(Map<String, List<String>> defaults, String raw) {
        Set<String> known = new HashSet<>();
        for (Map.Entry<String, List<String>> group : defaults.entrySet()) {
            items.put(group.getKey(), new ArrayList<>());
            known.addAll(group.getValue());
        }
        if (validBackup(raw)) {
            for (String row : raw.substring(VERSION.length()).split(";")) {
                int colon = row.indexOf(':');
                String group = row.substring(0, colon);
                if (!items.containsKey(group) || groups.contains(group)) continue;
                groups.add(group);
                for (String item : row.substring(colon + 1).split(",")) {
                    if (known.remove(item)) items.get(group).add(item);
                }
            }
        }
        // Unknown/removed IDs never become routes. New or omitted items return to their XML group.
        for (Map.Entry<String, List<String>> group : defaults.entrySet()) {
            if (!groups.contains(group.getKey())) groups.add(group.getKey());
            for (String item : group.getValue()) {
                if (known.remove(item)) items.get(group.getKey()).add(item);
            }
        }
    }

    public List<String> groups() { return Collections.unmodifiableList(groups); }
    public List<String> items(String group) { return Collections.unmodifiableList(items.get(group)); }

    public void shiftGroup(String group, int delta) {
        int index = groups.indexOf(group);
        int target = index + delta;
        if (index >= 0 && target >= 0 && target < groups.size()) Collections.swap(groups, index, target);
    }

    public void swapItems(String group, String a, String b) {
        List<String> list = items.get(group);
        if (list == null) return;
        int i = list.indexOf(a), j = list.indexOf(b);
        if (i >= 0 && j >= 0) Collections.swap(list, i, j);
    }

    public void move(String from, String item, String to) {
        if (items.containsKey(from) && items.containsKey(to) && !from.equals(to)
                && items.get(from).remove(item)) items.get(to).add(item);
    }

    public String encode() {
        StringBuilder result = new StringBuilder(VERSION);
        for (int g = 0; g < groups.size(); g++) {
            if (g != 0) result.append(';');
            String group = groups.get(g);
            result.append(group).append(':');
            List<String> list = items.get(group);
            for (int i = 0; i < list.size(); i++) {
                if (i != 0) result.append(',');
                result.append(list.get(i));
            }
        }
        return result.toString();
    }
}
