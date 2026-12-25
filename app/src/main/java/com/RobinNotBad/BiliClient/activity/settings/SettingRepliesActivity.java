package com.RobinNotBad.BiliClient.activity.settings;

import android.annotation.SuppressLint;
import android.content.Context;
import android.os.Bundle;
import android.util.Log;
import android.util.DisplayMetrics;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.CompoundButton;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.activity.base.RefreshListActivity;
import com.RobinNotBad.BiliClient.adapter.SettingsAdapter;
import com.RobinNotBad.BiliClient.model.SettingSection;
import com.RobinNotBad.BiliClient.util.SharedPreferencesUtil;

import java.util.ArrayList;
import java.util.List;

public class SettingRepliesActivity extends RefreshListActivity {

    @SuppressLint({"MissingInflatedId", "SetTextI18n", "InflateParams"})
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setPageName("评论区设置");
        Log.e("debug", "进入评论区设置");

        final List<SettingSection> sectionList = new ArrayList<>(buildSections(this));

        recyclerView.setHasFixedSize(true);

        SettingsAdapter adapter = new ReplySettingsAdapter(this, sectionList);
        setAdapter(adapter);
        scrollToSettingTitle(sectionList);

        setRefreshing(false);

    }

    /** These two long labels otherwise share a ~100dp watch with the switch and card insets. */
    private static final class ReplySettingsAdapter extends SettingsAdapter {
        private static final int STACKED = 100;
        private final List<SettingSection> sections;
        private final Context context;
        ReplySettingsAdapter(Context context, List<SettingSection> sections) {
            super(context, sections);
            this.sections = sections;
            this.context = context;
        }
        @Override public int getItemViewType(int position) {
            String key = sections.get(position).id;
            DisplayMetrics metrics = context.getResources().getDisplayMetrics();
            // Physical pixels divided by the *activity's* density includes the user's UI zoom.
            if ((SharedPreferencesUtil.FOLDED_REPLY_HINT.equals(key) || SharedPreferencesUtil.REPLY_LEGACY_PAGING.equals(key))
                    && metrics.widthPixels > 0 && (long) metrics.widthPixels * 160 <= 128L * metrics.densityDpi) return STACKED;
            return super.getItemViewType(position);
        }
        @NonNull @Override public RecyclerView.ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int type) {
            if (type != STACKED) return super.onCreateViewHolder(parent, type);
            View row = LayoutInflater.from(context).inflate(R.layout.cell_setting_switch, parent, false);
            return new StackedReplySwitch(row);
        }
    }

    private static final class StackedReplySwitch extends SettingsAdapter.SwitchHolder {
        private final TextView title;
        private final CompoundButton control;

        StackedReplySwitch(View row) {
            super(row); // same card listener, switch behaviour and preference binding as every other row
            control = row.findViewById(R.id.setting_switch);
            LinearLayout column = (LinearLayout) control.getParent();
            title = new TextView(control.getContext());
            title.setId(R.id.compact_reply_switch_title);
            title.setTextColor(control.getTextColors());
            title.setTextSize(TypedValue.COMPLEX_UNIT_PX, control.getTextSize());
            title.setTypeface(control.getTypeface());
            title.setGravity(Gravity.CENTER);
            title.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            column.addView(title, 0, new LinearLayout.LayoutParams(-1, -2));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
            lp.gravity = Gravity.CENTER_HORIZONTAL;
            control.setLayoutParams(lp);
            control.setMinimumWidth(Math.round(44f * control.getResources().getDisplayMetrics().density));
        }

        @Override public void bind(SettingSection section) {
            super.bind(section);
            title.setText(section.name);
            control.setText(null);
            control.setContentDescription(section.name); // expose one named, checkable switch to TalkBack
        }
    }

    /**
     * 条目清单抽成静态方法（2026-11-07 设置页重构，搜索自动索引用）。
     * 「众生平等/粉丝铭牌消失术」按反馈改为直白标题（key 不变）。
     */
    public static List<SettingSection> buildSections(Context context) {
                final List<SettingSection> sectionList = new ArrayList<>();
        sectionList.add(new SettingSection("switch", "隐藏会员红名", SharedPreferencesUtil.NO_VIP_COLOR, context.getString(R.string.desc_no_vip_color), "false"));
        sectionList.add(new SettingSection("switch", "隐藏粉丝铭牌", SharedPreferencesUtil.NO_MEDAL, context.getString(R.string.desc_no_medal), "false"));
        sectionList.add(new SettingSection("switch", "昵称不换行显示", SharedPreferencesUtil.REPLY_MARQUEE_NAME, context.getString(R.string.desc_reply_marquee_name), "true"));
        sectionList.add(new SettingSection("switch", "长按评论弹操作菜单", SharedPreferencesUtil.REPLY_LONG_CLICK_MENU, context.getString(R.string.desc_reply_long_click_menu), "false"));
        sectionList.add(new SettingSection("switch", "显示评论加载数量", SharedPreferencesUtil.FOLDED_REPLY_HINT, context.getString(R.string.desc_folded_reply_hint), "false"));
        sectionList.add(new SettingSection("switch", context.getString(R.string.reply_legacy_paging_title), SharedPreferencesUtil.REPLY_LEGACY_PAGING, context.getString(R.string.desc_reply_legacy_paging), "false"));
        return sectionList;
    }
}