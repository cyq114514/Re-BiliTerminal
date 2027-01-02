package com.RobinNotBad.BiliClient.activity.settings;

import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.ui.widget.WearEdgeCards;
import com.RobinNotBad.BiliClient.util.Logu;
import com.RobinNotBad.BiliClient.model.SettingSection;
import com.RobinNotBad.BiliClient.activity.base.BaseActivity;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import com.RobinNotBad.BiliClient.activity.MenuActivity;
import com.RobinNotBad.BiliClient.activity.privacy.PrivacyLockSettingsActivity;
import com.RobinNotBad.BiliClient.util.MenuVisibility;
import com.RobinNotBad.BiliClient.util.NetworkPlaybackQuality;

/** 列表项来自各页 buildSections，自绘页补充具体入口与同义词。 */
public class SettingSearchActivity extends BaseActivity {

    /** 跳转到设置页时携带的条目名：目标页会把列表滚到这一项 */
    public static final String EXTRA_SCROLL_TITLE = "setting_scroll_title";

    private static final class Entry {
        final String title;
        final String page;
        final Class<?> target;

        final Bundle args;
        final String keywords;

        Entry(String title, String page, Class<?> target, Bundle args, String aliases) {
            this.title = title;
            this.page = page;
            this.target = target;
            this.args = args;
            this.keywords = normalize(title + " " + page + " " + aliases);
        }
    }

    private final List<Entry> all = new ArrayList<>();
    private final List<Entry> shown = new ArrayList<>();
    private ResultAdapter adapter;
    private TextView emptyTip;
    private RecyclerView recyclerView;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_setting_search);

        View top = findViewById(R.id.top);
        if (top != null) top.setOnClickListener(view -> finish());

        all.addAll(buildIndex());

        recyclerView = findViewById(R.id.recyclerView);
        recyclerView.setHasFixedSize(true);
        recyclerView.setLayoutManager(new LinearLayoutManager(this));
        recyclerView.setItemAnimator(null);
        adapter = new ResultAdapter();
        recyclerView.setAdapter(adapter);

        emptyTip = findViewById(R.id.emptyTip);

        EditText input = findViewById(R.id.searchInput);
        input.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) { }

            @Override public void onTextChanged(CharSequence s, int start, int before, int count) { }

            @Override public void afterTextChanged(Editable s) {
                applyFilter(s == null ? "" : s.toString());
            }
        });

        //表冠滚动（适配审计 P2-8）：结果列表换 Rotary 容器后，IME 的「搜索」键作为
        //确认动作——收起键盘、把焦点交给结果列表，表冠才能滚结果（输入中焦点必须留给输入框）
        input.setOnEditorActionListener((v, actionId, event) -> {
            InputMethodManager ime = (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
            if (ime != null) ime.hideSoftInputFromWindow(input.getWindowToken(), 0);
            input.clearFocus();
            recyclerView.requestFocus();
            return true;
        });

        applyFilter("");
    }

    private static String normalize(String text) {
        return text.toLowerCase(Locale.ROOT).replace("-", "").replace(" ", "");
    }

    private void applyFilter(String keyword) {
        String key = normalize(keyword.trim());
        shown.clear();
        for (Entry entry : all) {
            if (entry.keywords.contains(key)) shown.add(entry);
        }
        adapter.notifyDataSetChanged();
        boolean empty = shown.isEmpty();
        recyclerView.setVisibility(empty ? View.GONE : View.VISIBLE);
        emptyTip.setVisibility(empty ? View.VISIBLE : View.GONE);
        if (!empty) recyclerView.scrollToPosition(0);
    }

    private void open(Entry entry) {
        Intent intent = new Intent(this, entry.target);
        if (entry.args != null) intent.putExtras(entry.args);
        startActivity(intent);
    }

    private static Bundle scrollTo(String title) {
        Bundle args = new Bundle();
        args.putString(EXTRA_SCROLL_TITLE, title);
        return args;
    }

    private static void add(List<Entry> list, Class<?> target, String page, String... titles) {
        for (String title : titles) list.add(new Entry(title, page, target, scrollTo(title), ""));
    }

    private static void addPage(List<Entry> list, Class<?> target, String page, String aliases) {
        list.add(new Entry(page, "打开设置页", target, null, aliases));
    }

    private static final SettingsNavigation.Page[] AUTO_PAGES = SettingsNavigation.PAGES;

    private static boolean registered(Class<?> target) {
        for (SettingsNavigation.Page page : AUTO_PAGES) {
            if (page.target == target) return true;
        }
        return false;
    }

    private void indexSections(List<Entry> list, SettingsNavigation.Page page) {
        boolean grouped = GroupedSettingsActivity.class.isAssignableFrom(page.target);
        String group = null;
        for (SettingSection section : page.sections.build(this)) {
            if (section.name == null || section.name.isEmpty() || "divider".equals(section.type)) continue;
            if ("title".equals(section.type)) {
                if (grouped) {
                    group = section.name;
                    list.add(new Entry(group, page.title, page.target, GroupedSettingsActivity.groupArgs(group), ""));
                }
                continue;
            }
            String path = group == null ? page.title : page.title + " · " + group;
            if ("open".equals(section.type)) {
                try {
                    Class<?> target = Class.forName(section.id, false, getClassLoader());
                    // 已由注册表收录的子页只展示一个结果。携带参数的入口则须保留完整语义。
                    if (section.extra == null && registered(target)) continue;
                    Bundle args = new Bundle();
                    if (section.extra instanceof Long) args.putLong("mid", (Long) section.extra);
                    if (section.extra instanceof Bundle) args.putAll((Bundle) section.extra);
                    String aliases = target == SortSettingActivity.class ? "菜单排序" : "";
                    list.add(new Entry(section.name, path, target, args, aliases));
                    continue;
                } catch (ClassNotFoundException ignored) {
                    // 旧目标不存在时仍可定位到来源行。
                }
            }
            Bundle args = scrollTo(section.name);
            if (group != null) args.putAll(GroupedSettingsActivity.groupArgs(group));
            list.add(new Entry(section.name, path, page.target, args, ""));
        }
    }

    private static void ui(List<Entry> entries, String title, int anchor, String aliases) {
        Bundle args = scrollTo(title);
        args.putInt(SettingUIActivity.EXTRA_ANCHOR, anchor);
        entries.add(new Entry(title, "界面设置", SettingUIActivity.class, args, aliases));
    }

    private static void quality(List<Entry> entries, String title, String key) {
        Bundle args = new Bundle();
        args.putString(NetworkPlaybackQuality.EXTRA_KEY, key);
        entries.add(new Entry(title, "选择播放器", SettingQualityActivity.class, args, "画质"));
    }

    private List<Entry> buildIndex() {
        List<Entry> list = new ArrayList<>();
        for (SettingsNavigation.Page page : AUTO_PAGES) {
            addPage(list, page.target, page.title, page.summary);
            if (page.sections == null) continue;
            try {
                indexSections(list, page);
            } catch (RuntimeException | LinkageError failure) {
                Logu.e("setting-search", "索引生成失败 " + page.title + " " + failure.getClass().getSimpleName());
            }
        }

        Bundle layoutEditor = new Bundle();
        layoutEditor.putBoolean(SettingsHomeLayoutEditor.OPEN_EDITOR, true);
        list.add(new Entry(SettingsHomeLayoutEditor.TITLE, "设置", SettingMainActivity.class,
                layoutEditor, "排版 分类 入口 排序 恢复默认"));
        addPage(list, WallpaperLibraryActivity.class, "壁纸库", "背景图轮换 轮换壁纸 背景图库");
        ui(list, "界面大小", R.id.ui_scale_input, "缩放 DPI");
        ui(list, "左右留白", R.id.ui_padding_horizontal, "界面边距 横向");
        ui(list, "上下留白", R.id.ui_padding_vertical, "界面边距 纵向");
        ui(list, "恢复当前边距", R.id.restore_ui_padding, "留白");
        ui(list, "强制屏幕密度", R.id.density_input, "Density");
        ui(list, "恢复系统密度", R.id.btn_density_follow_system, "Density");
        ui(list, "新版美学设计", R.id.switch_new_ui, "Reglass");
        ui(list, "番剧页显示推荐", R.id.switch_bangumi_recommend, "");
        ui(list, "圆屏适配", R.id.switch_round, "强制圆形 强制方形");
        ui(list, "横屏模式", R.id.switch_landscape, "");
        ui(list, "自定义背景底图", R.id.switch_bg_image, "背景图 壁纸");
        ui(list, "背景图暗度", R.id.bg_image_dim, "壁纸");
        ui(list, "背景图适配方式", R.id.btn_bg_fit, "壁纸");
        ui(list, "恢复默认界面设置", R.id.reset, "重置");
        ui(list, "查看预览", R.id.preview, "界面大小");
        ui(list, "卡片圆角", R.id.ui_card_radius_input, "");
        ui(list, "卡片描边明显度", R.id.ui_card_stroke_input, "");
        ui(list, "界面动画速度", R.id.ui_anim_scale_input, "");
        addPage(list, CardColorActivity.class, "卡片颜色", "卡片底色");
        ui(list, "自定义字体", R.id.btn_ui_font_pick, "");
        ui(list, "恢复系统字体", R.id.btn_ui_font_reset, "");
        ui(list, "启用表冠适配", R.id.switch_rotary, "旋钮");
        ui(list, "表冠灵敏度", R.id.rotary_sensitivity_container, "表冠 速度 页面 详情 评论 通用");
        ui(list, "顶栏渐隐黑", R.id.switch_titlebar_fade, "");
        ui(list, "时间居中", R.id.switch_time_center, "");
        ui(list, "点击弹窗外部关闭", R.id.switch_dialog_outside, "");
        ui(list, "消息页展示模式", R.id.msg_layout_card, "");
        ui(list, "旧版消息页样式", R.id.switch_msg_legacy, "");
        ui(list, getString(R.string.myspace_layout), R.id.myspace_layout_choice, "我的页圆形按钮 单列 双列 两列 三列");
        ui(list, "圆形按钮显示名字", R.id.switch_myspace_label, "");
        ui(list, "主菜单列数", R.id.menu_columns_card, "");
        ui(list, "卡片 / 胶囊透明度", R.id.ui_panel_alpha_input, "卡片透明度");
        ui(list, "视频卡片封面样式", R.id.switch_cover_card, "封面卡片");
        ui(list, "封面样式仅在推荐页启用", R.id.switch_cover_only_recommend, "");
        ui(list, "封面卡片标题字号", R.id.ui_cover_title_size_input, "");
        ui(list, "液态玻璃", R.id.switch_liquid_glass, "");
        if (WearEdgeCards.isSupported()) {
            ui(list, getString(R.string.list_edge_motion_title), R.id.switch_list_edge_motion, "卡片缩放 边缘淡化");
        }
        add(list, SettingPlayerChooseActivity.class, "播放器选择", "内置播放器", "凉腕播放器", "小电视播放器");
        quality(list, "默认清晰度", NetworkPlaybackQuality.DEFAULT);
        quality(list, "移动数据清晰度", NetworkPlaybackQuality.MOBILE);
        quality(list, "Wi-Fi 清晰度", NetworkPlaybackQuality.WIFI);
        add(list, ThemeColorActivity.class, "主题配色",
                "主题颜色", "自定义颜色", "恢复默认配色", "背景光晕位置");
        add(list, PrivacyLockSettingsActivity.class, "隐私与伪装",
                "启动密码锁", "设置/修改密码", "图标伪装成计算器", "忘密码兜底入口");
        for (String key : MenuActivity.btnNames.keySet()) {
            if (!MenuVisibility.fixed(key)) {
                add(list, SettingMenuActivity.class, "菜单设置", "显示“" + MenuActivity.btnNames.get(key).first + "”");
            }
        }
        add(list, SettingMenuActivity.class, "菜单设置", "菜单已启用与未启用", "更多入口");
        addPage(list, UpdateActivity.class, "检查更新", "更新源 切换镜像 跳过该版本");
        addPage(list, UpdateLogActivity.class, "更新日志", "");
        add(list, AboutActivity.class, "关于", "开发者模式");
        addPage(list, com.RobinNotBad.BiliClient.activity.EchoCaveActivity.class, "回声洞", "");
        addPage(list, TutorialManagerActivity.class, getString(R.string.pagename_tutorial_manager),
                "清除教程进度 重置翻页提示");
        return list;
    }

    private class ResultAdapter extends RecyclerView.Adapter<ResultAdapter.Holder> {

        class Holder extends RecyclerView.ViewHolder {
            final TextView title;
            final TextView page;

            Holder(@NonNull View itemView) {
                super(itemView);
                title = itemView.findViewById(R.id.resultTitle);
                page = itemView.findViewById(R.id.resultPage);
                // 结果路径可能跨两级。窄表屏换行扩高，保留整行点击。
                for (TextView line : new TextView[]{title, page}) {
                    line.setMinLines(1);
                    line.setMaxLines(Integer.MAX_VALUE);
                    line.setEllipsize(null);
                }
                itemView.setMinimumHeight(Math.round(48 * getResources().getDisplayMetrics().density));
            }
        }

        @NonNull
        @Override
        public Holder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            return new Holder(LayoutInflater.from(parent.getContext())
                    .inflate(R.layout.cell_search_result, parent, false));
        }

        @Override
        public void onBindViewHolder(@NonNull Holder holder, int position) {
            Entry entry = shown.get(position);
            holder.title.setText(entry.title);
            holder.page.setText(entry.page);
            holder.itemView.setOnClickListener(view -> open(entry));
        }

        @Override
        public int getItemCount() {
            return shown.size();
        }
    }
}
