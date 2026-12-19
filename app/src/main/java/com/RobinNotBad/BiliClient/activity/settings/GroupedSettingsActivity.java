package com.RobinNotBad.BiliClient.activity.settings;

import android.content.Context;
import android.content.Intent;
import android.os.Bundle;

import com.RobinNotBad.BiliClient.activity.base.RefreshListActivity;
import com.RobinNotBad.BiliClient.model.SettingSection;

import java.util.ArrayList;
import java.util.List;

abstract class GroupedSettingsActivity extends RefreshListActivity {
    private static final String EXTRA_GROUP = "settings_group";

    static Bundle groupArgs(String groupName) {
        Bundle args = new Bundle();
        args.putString(EXTRA_GROUP, groupName);
        return args;
    }

    static Intent groupIntent(Context context, Class<? extends GroupedSettingsActivity> target, String name) {
        return new Intent(context, target).putExtras(groupArgs(name));
    }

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
                index.add(new SettingSection("open", groupName, getClass().getName(),
                        "", "", groupArgs(groupName)));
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
