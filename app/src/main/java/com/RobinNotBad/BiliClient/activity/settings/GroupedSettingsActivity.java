package com.RobinNotBad.BiliClient.activity.settings;

import android.os.Bundle;

import com.RobinNotBad.BiliClient.activity.base.RefreshListActivity;
import com.RobinNotBad.BiliClient.model.SettingSection;

import java.util.ArrayList;
import java.util.List;

abstract class GroupedSettingsActivity extends RefreshListActivity {
    private static final String EXTRA_GROUP = "settings_group";

    protected final List<SettingSection> groupSettings(List<SettingSection> sections) {
        String requestedGroup = getIntent().getStringExtra(EXTRA_GROUP);
        String searchTitle = getIntent().getStringExtra(SettingSearchActivity.EXTRA_SCROLL_TITLE);
        List<SettingSection> index = new ArrayList<>();
        List<SettingSection> group = new ArrayList<>();
        String groupName = null;
        for (SettingSection section : sections) {
            if ("title".equals(section.type)) {
                if (groupName != null && matches(groupName, group, requestedGroup, searchTitle)) {
                    setPageName(groupName);
                    return group;
                }
                groupName = section.name;
                group = new ArrayList<>();
                Bundle args = new Bundle();
                args.putString(EXTRA_GROUP, groupName);
                index.add(new SettingSection("open", groupName, getClass().getName(), "", "", args));
            } else {
                group.add(section);
            }
        }
        if (groupName == null) return sections;
        if (matches(groupName, group, requestedGroup, searchTitle)) {
            setPageName(groupName);
            return group;
        }
        return index;
    }

    private static boolean matches(String name, List<SettingSection> group,
                                   String requestedGroup, String searchTitle) {
        if (requestedGroup != null) return requestedGroup.equals(name);
        if (searchTitle == null) return false;
        for (SettingSection section : group) {
            if (searchTitle.equals(section.name)) return true;
        }
        return false;
    }
}
