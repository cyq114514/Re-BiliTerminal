package com.RobinNotBad.BiliClient.activity.settings;

import android.os.Bundle;
import android.view.View;
import android.view.ViewGroup;
import android.widget.CheckBox;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.activity.base.BaseActivity;
import com.RobinNotBad.BiliClient.util.QookieQuickActions;
import com.RobinNotBad.BiliClient.util.SharedPreferencesUtil;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * qookie 右缘快捷面板「功能自定义」页（测37）：勾选要在面板里出现的动作。
 *
 * <p>勾选集以动作 id 串写回 {@link SharedPreferencesUtil#QOOKIE_QUICK_ACTIONS}，
 * 顺序固定按 {@link QookieQuickActions#ALL_ACTIONS}（内置动作在前、页面入口在后），
 * 面板读取时用 {@link QookieQuickActions#parseConfig} 过滤/去重，保证配置始终合法。
 */
public class QookieQuickActionsActivity extends BaseActivity {

    private final List<String> ids = new ArrayList<>();
    private final Set<String> checked = new LinkedHashSet<>();
    private ActionAdapter adapter;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_simple_list);
        setPageName("快捷面板功能");

        List<String> saved = QookieQuickActions.parseConfig(
                SharedPreferencesUtil.getString(SharedPreferencesUtil.QOOKIE_QUICK_ACTIONS, null));
        checked.addAll(saved);
        ids.addAll(QookieQuickActions.ALL_ACTIONS);

        RecyclerView recyclerView = findViewById(R.id.recyclerView);
        recyclerView.setLayoutManager(new LinearLayoutManager(this));
        adapter = new ActionAdapter();
        recyclerView.setAdapter(adapter);
    }

    private void toggle(String id, boolean on) {
        if (on) checked.add(id);
        else checked.remove(id);
        save();
    }

    private void save() {
        //按 ALL_ACTIONS 的规范顺序保存，避免勾选顺序影响面板排布
        List<String> ordered = new ArrayList<>();
        for (String id : QookieQuickActions.ALL_ACTIONS) if (checked.contains(id)) ordered.add(id);
        SharedPreferencesUtil.putString(
                SharedPreferencesUtil.QOOKIE_QUICK_ACTIONS, QookieQuickActions.serialize(ordered));
    }

    @Override
    protected void onPause() {
        super.onPause();
        save();
    }

    private String labelOf(String id) {
        if (QookieQuickActions.ACT_BACK.equals(id)) return "返回";
        if (QookieQuickActions.ACT_MENU.equals(id)) return "打开菜单";
        if (QookieQuickActions.ACT_REFRESH.equals(id)) return "刷新";
        if (QookieQuickActions.ACT_TOP.equals(id)) return "返回顶部";
        if (QookieQuickActions.ACT_CLOSE.equals(id)) return "关闭软件";
        String key = QookieQuickActions.pageKeyOf(id);
        if (key != null) {
            android.util.Pair<String, Class<? extends com.RobinNotBad.BiliClient.activity.base.InstanceActivity>> e =
                    com.RobinNotBad.BiliClient.activity.MenuActivity.btnNames.get(key);
            return "页面 · " + (e != null ? e.first : key);
        }
        return id;
    }

    private final class ActionAdapter extends RecyclerView.Adapter<ActionAdapter.VH> {
        @NonNull
        @Override
        public VH onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            CheckBox cb = new CheckBox(parent.getContext());
            cb.setTextSize(14f);
            cb.setPadding(16, 12, 16, 12);
            cb.setLayoutParams(new RecyclerView.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            return new VH(cb);
        }

        @Override
        public void onBindViewHolder(@NonNull VH h, int position) {
            String id = ids.get(position);
            h.cb.setText(labelOf(id));
            h.cb.setOnCheckedChangeListener(null);
            h.cb.setChecked(checked.contains(id));
            final String fid = id;
            h.cb.setOnCheckedChangeListener((button, isChecked) -> toggle(fid, isChecked));
        }

        @Override
        public int getItemCount() { return ids.size(); }

        final class VH extends RecyclerView.ViewHolder {
            final CheckBox cb;
            VH(View itemView) { super(itemView); cb = (CheckBox) itemView; }
        }
    }
}
