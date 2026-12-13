package com.RobinNotBad.BiliClient.util;

import android.app.Activity;
import android.text.InputFilter;
import android.widget.EditText;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** Shared by public comment and dynamic editors; a selection only changes the draft. */
public final class QuickPhrasePicker {
    private static final List<String> PRESETS = Arrays.asList("感谢分享", "学到了", "好耶", "前方高能");

    private QuickPhrasePicker() {}

    public static void show(Activity owner, EditText editor) {
        List<String> custom = QuickPhraseStore.load();
        List<String> choices = new ArrayList<>(PRESETS);
        for (String phrase : custom) if (!choices.contains(phrase)) choices.add(phrase);
        AdaptiveDialog.Builder dialog = new AdaptiveDialog.Builder(owner)
                .setTitle("快捷短语")
                .setItems(choices.toArray(new String[0]),
                        (active, index) -> {
                            active.dismiss();
                            StringUtil.insertAtCursor(editor, choices.get(index));
                        })
                .setNegativeButton("关闭", null)
                .setPositiveButton("添加", (ignored, index) -> add(owner, editor));
        if (!custom.isEmpty()) dialog.setNeutralButton("管理", (ignored, index) -> remove(owner, editor));
        dialog.show();
    }

    private static void add(Activity owner, EditText editor) {
        EditText field = new EditText(owner);
        field.setSingleLine();
        field.setHint("短语（最多 32 个字符）");
        field.setFilters(new InputFilter[]{new InputFilter.LengthFilter(QuickPhraseStore.MAX_LENGTH)});
        new AdaptiveDialog.Builder(owner)
                .setTitle("添加本机短语")
                .setView(field)
                .setNegativeButton("取消", null)
                .setPositiveButton("保存", (ignored, index) -> {
                    String phrase = QuickPhraseStore.normalize(field.getText().toString());
                    List<String> custom = QuickPhraseStore.load();
                    if (phrase.isEmpty()) MsgUtil.showMsg("请输入一行短语");
                    else if (PRESETS.contains(phrase) || custom.contains(phrase)) MsgUtil.showMsg("短语已存在");
                    else if (custom.size() >= QuickPhraseStore.MAX_COUNT) MsgUtil.showMsg("最多保存 20 条自定义短语");
                    else {
                        custom.add(phrase);
                        QuickPhraseStore.store(custom);
                        MsgUtil.showMsg("已保存在本机");
                    }
                    show(owner, editor);
                })
                .show();
    }

    private static void remove(Activity owner, EditText editor) {
        List<String> custom = QuickPhraseStore.load();
        if (custom.isEmpty()) return;
        new AdaptiveDialog.Builder(owner)
                .setTitle("选择要删除的短语")
                .setItems(custom.toArray(new String[0]), (active, index) -> {
                    active.dismiss();
                    String phrase = custom.get(index);
                    new AdaptiveDialog.Builder(owner)
                            .setTitle("删除本机短语？")
                            .setMessage(phrase)
                            .setNegativeButton("取消", null)
                            .setPositiveButton("删除", (dialog, button) -> {
                                List<String> latest = QuickPhraseStore.load();
                                latest.remove(phrase);
                                QuickPhraseStore.store(latest);
                                show(owner, editor);
                            })
                            .show();
                })
                .setNegativeButton("取消", null)
                .show();
    }
}
