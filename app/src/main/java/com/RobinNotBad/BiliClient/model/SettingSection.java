package com.RobinNotBad.BiliClient.model;

import com.RobinNotBad.BiliClient.util.SettingSchema;

public class SettingSection {
    public final String type;
    public final String id;
    public final String name;
    public final String desc;
    public final String defaultValue;
    public Object extra;
    /** open 项可选：头像对应的 B 站 mid，大于 0 时在卡片左侧显示实时头像（默认 -1 不显示）。 */
    public long avatarMid = -1;
    /** choose 项：展示文本(extra)与真实存储值(choiceValues)一一对应；为 null 时下标即存储值（默认行为）。 */
    public int[] choiceValues;

    public SettingSection(String type, String name, String key, String desc, String defaultValue) {
        this.type = type;
        this.id = key;
        this.name = name;
        this.desc = desc;
        this.defaultValue = SettingSchema.defaultText(key, defaultValue);
    }

    public SettingSection(String type, String name, String key, String desc, String defaultValue, Object extra) {
        this.type = type;
        this.id = key;
        this.name = name;
        this.desc = desc;
        this.defaultValue = SettingSchema.defaultText(key, defaultValue);
        this.extra = extra;
    }
}
