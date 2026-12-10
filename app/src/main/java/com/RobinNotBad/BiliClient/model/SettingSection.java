package com.RobinNotBad.BiliClient.model;

public class SettingSection {
    public final String type;
    public final String id;
    public final String name;
    public final String desc;
    public final String defaultValue;
    public Object extra;
    /** choose 项：展示文本(extra)与真实存储值(choiceValues)一一对应；为 null 时下标即存储值（默认行为）。 */
    public int[] choiceValues;

    public SettingSection(String type, String name, String key, String desc, String defaultValue) {
        this.type = type;
        this.id = key;
        this.name = name;
        this.desc = desc;
        this.defaultValue = defaultValue;
    }

    public SettingSection(String type, String name, String key, String desc, String defaultValue, Object extra) {
        this.type = type;
        this.id = key;
        this.name = name;
        this.desc = desc;
        this.defaultValue = defaultValue;
        this.extra = extra;
    }
}
