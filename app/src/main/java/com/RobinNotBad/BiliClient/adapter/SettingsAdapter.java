package com.RobinNotBad.BiliClient.adapter;

import android.annotation.SuppressLint;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.view.KeyEvent;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.RadioButton;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.api.UserInfoApi;
import com.RobinNotBad.BiliClient.ui.theme.ThemeApplier;
import com.RobinNotBad.BiliClient.model.SettingSection;
import com.RobinNotBad.BiliClient.util.AdaptiveDialog;
import com.RobinNotBad.BiliClient.util.CenterThreadPool;
import com.RobinNotBad.BiliClient.util.DashCoreTrace;
import com.RobinNotBad.BiliClient.util.GlideUtil;
import com.RobinNotBad.BiliClient.util.IjkBackend;
import com.RobinNotBad.BiliClient.util.Logu;
import com.RobinNotBad.BiliClient.util.MsgUtil;
import com.RobinNotBad.BiliClient.util.RoundQookie;
import com.RobinNotBad.BiliClient.util.RotaryScrollHelper;
import com.RobinNotBad.BiliClient.util.RoundPlayerUi;
import com.RobinNotBad.BiliClient.util.VolumeGainPanel;
import com.RobinNotBad.BiliClient.util.SettingSchema;
import com.RobinNotBad.BiliClient.util.SharedPreferencesUtil;
import com.RobinNotBad.BiliClient.util.UpdateManager;
import com.google.android.material.radiobutton.MaterialRadioButton;
import com.google.android.material.switchmaterial.SwitchMaterial;

import java.lang.ref.WeakReference;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

//设置项
//2024-06-06

public class SettingsAdapter extends RecyclerView.Adapter<RecyclerView.ViewHolder> {

    final Context context;
    final List<SettingSection> list;
    private static final Map<String, Integer> typeMap = new HashMap<>() {
        {
            put("divider", -1);
            put("title", -2);
            put("switch", 0);
            //开关式整数：外观同普通开关，但读写 int（开=1 / 关=0），供历史以 int 存储的样式项改用开关 UI，
            //消费端与历史值均无需改动（如 qookie 菜单样式 0=轮盘 / 1=扇叶）。
            put("switch_int", 0);
            //qookie 播放器样式启用开关：状态由 PLAYER_UI_STYLE 派生（2=启用 / 0=新版），
            //写入走 RoundQookie.setStyle，与其它样式入口共用同一数据源，不与主题总许可耦合。
            put("switch_player_qookie", 0);
            //带警告的开关：复用 SwitchHolder，只是在切换时先弹确认。
            //必须登记进 typeMap —— getItemViewType 直接对 get() 的结果拆箱，
            //未登记的类型会返回 null 并在这里 NPE
            put("switch_warn", 0);
            //qookie 主题全局开关：任何设备均可开启，仅作总许可，不默认改任何具体样式
            put("switch_qookie_global", 0);
            put("choose", 1);
            //弹窗式选择：外观同 open 卡片，点击弹单选对话框（选项多时不占页面空间）
            put("choose_dialog", 7);
            put("input_int", 2);
            put("input_float", 3);
            put("input_string", 4);
            //点击打开页面：id 字段存目标 Activity 全类名（如 SearchSortActivity 的入口），
            //渲染成整卡可点的名称+描述行
            put("open", 5);
            //纯文本说明行（如 qookie 主题设置顶部简介）：无数据读写，只展示一段文字
            put("text", 6);

        }
    };

    public SettingsAdapter(Context context, List<SettingSection> list) {
        this.context = context;
        this.list = list;
    }

    // 允许预设暂未启用的功能，依赖变化时只刷新关联行，不重绑正在编辑的输入框。
    private static String visibilityKey(String id) {
        if (SharedPreferencesUtil.PLAYER_QOOKIE_PLUS_LEFT.equals(id)) return SharedPreferencesUtil.PLAYER_QOOKIE_PLUS_LEFT_ENABLE;
        if (SharedPreferencesUtil.PLAYER_QOOKIE_PLUS_TOP.equals(id)) return SharedPreferencesUtil.PLAYER_QOOKIE_PLUS_TOP_ENABLE;
        if (SharedPreferencesUtil.PLAYER_QOOKIE_PLUS_BOTTOM.equals(id)) return SharedPreferencesUtil.PLAYER_QOOKIE_PLUS_BOTTOM_ENABLE;
        if (SharedPreferencesUtil.PLAYER_QOOKIE_PLUS_RIGHT.equals(id)) return SharedPreferencesUtil.PLAYER_QOOKIE_PLUS_RIGHT_ENABLE;
        return null;
    }

    private static String description(SettingSection item) {
        String text = item.desc == null ? "" : item.desc;
        if (IjkBackend.DASH_ENGINE_KEY.equals(item.id) && !IjkBackend.dashEnabled())
            return "DASH 已关闭，可预先选择实现。";
        if (DashCoreTrace.KEY_PARALLEL.equals(item.id) && !IjkBackend.useIndexedDash())
            return "当前未使用新版 DASH，开关暂不生效。\n" + text;
        String key = visibilityKey(item.id);
        if (key != null && !SharedPreferencesUtil.getBoolean(key, true))
            return "按钮已隐藏，重新显示后生效。";
        return text;
    }

    private Runnable stopObserving;
    private final SharedPreferences.OnSharedPreferenceChangeListener dependencyListener =
            (preferences, key) -> refreshDependents(key);

    private void refreshDependents(String key) {
        if (key == null) return;
        for (int i = 0; i < getItemCount(); i++) {
            String id = list.get(i).id;
            if ((IjkBackend.DASH_KEY.equals(key) && IjkBackend.DASH_ENGINE_KEY.equals(id))
                    || (DashCoreTrace.KEY_PARALLEL.equals(id)
                    && (IjkBackend.DASH_KEY.equals(key) || IjkBackend.DASH_ENGINE_KEY.equals(key)))
                    || key.equals(visibilityKey(id))) {
                notifyItemChanged(i, key);
            }
        }
    }

    @Override
    public void onAttachedToRecyclerView(@NonNull RecyclerView recyclerView) {
        super.onAttachedToRecyclerView(recyclerView);
        for (int i = 0; i < getItemCount(); i++) {
            String id = list.get(i).id;
            if (IjkBackend.DASH_ENGINE_KEY.equals(id) || DashCoreTrace.KEY_PARALLEL.equals(id)
                    || visibilityKey(id) != null) {
                stopObserving = SharedPreferencesUtil.observe(dependencyListener);
                break;
            }
        }
    }

    @Override
    public void onDetachedFromRecyclerView(@NonNull RecyclerView recyclerView) {
        if (stopObserving != null) stopObserving.run();
        stopObserving = null;
        super.onDetachedFromRecyclerView(recyclerView);
    }

    @Override
    public int getItemViewType(int position) {
        SettingSection item = list.get(position);
        // 早期 qookie 子页把生效条件写进分隔行标题，空分隔行仍只画线。
        if ("divider".equals(item.type) && item.name != null && !item.name.isEmpty())
            return typeMap.get("text");
        return typeMap.get(item.type);
    }

    @NonNull
    @Override
    public RecyclerView.ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        switch (viewType) {
            case 1:
                return new ChooseHolder(
                        LayoutInflater.from(this.context).inflate(R.layout.cell_setting_choose, parent, false));
            case 5:
                return new OpenHolder(
                        LayoutInflater.from(this.context).inflate(R.layout.cell_setting_open, parent, false));
            case 6:
                return new TextHolder(
                        LayoutInflater.from(this.context).inflate(R.layout.cell_setting_text, parent, false));
            case 7:
                return new ChooseDialogHolder(
                        LayoutInflater.from(this.context).inflate(R.layout.cell_setting_open, parent, false));
            case 2:
            case 3:
            case 4:
                return new InputHolder(
                        LayoutInflater.from(this.context).inflate(R.layout.cell_setting_input, parent, false));
            case -1:
                return new DividerHolder(
                        LayoutInflater.from(this.context).inflate(R.layout.cell_divider, parent, false));
            case -2:
                return new TitleHolder(
                        LayoutInflater.from(this.context).inflate(R.layout.cell_setting_title, parent, false));
            default:
                return new SwitchHolder(
                        LayoutInflater.from(this.context).inflate(R.layout.cell_setting_switch, parent, false));
        }
    }

    @SuppressLint("SetTextI18n")
    @Override
    public void onBindViewHolder(@NonNull RecyclerView.ViewHolder holder, int position) {
        if (position < 0 || position >= list.size())
            return;
        SettingSection settingSection = list.get(position);
        if (settingSection == null)
            return;

        switch (holder.getItemViewType()) {
            case -1:
                break;
            case -2:
                TitleHolder titleHolder = (TitleHolder) holder;
                titleHolder.bind(settingSection);
                break;
            case 1:
                ChooseHolder chooseHolder = (ChooseHolder) holder;
                chooseHolder.bind(settingSection);
                break;
            case 5:
                OpenHolder openHolder = (OpenHolder) holder;
                openHolder.bind(settingSection);
                break;
            case 6:
                TextHolder textHolder = (TextHolder) holder;
                textHolder.bind(settingSection);
                break;
            case 7:
                ChooseDialogHolder chooseDialogHolder = (ChooseDialogHolder) holder;
                chooseDialogHolder.bind(settingSection);
                break;
            case 2:
            case 3:
            case 4:
                InputHolder inputHolder = (InputHolder) holder;
                inputHolder.bind(settingSection);
                break;
            default:
                SwitchHolder switchHolder = (SwitchHolder) holder;
                switchHolder.bind(settingSection);
                break;
        }

        //cell 是绑定期才成型的，BaseActivity 在 setContentView 时的全树换色跑不到这里：
        //bind 完成后补一次（幂等：颜色已正确时各分支按精确值比对直接跳过）。
        //开关/单选的强调色跟随主题色就靠这一步（此前只有界面设置页手动调过 4 个开关）
        ThemeApplier.apply(holder.itemView);
    }

    @Override
    public int getItemCount() {
        return list != null ? list.size() : 0;
    }

    public static class SwitchHolder extends RecyclerView.ViewHolder {
        final TextView desc;
        final SwitchMaterial switchMaterial;
        private SettingSection bound;

        public SwitchHolder(@NonNull View itemView) {
            super(itemView);
            desc = itemView.findViewById(R.id.setting_switch_desc);
            switchMaterial = itemView.findViewById(R.id.setting_switch);
            itemView.setOnClickListener(v -> switchMaterial.performClick());
            itemView.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        }

        public void bind(SettingSection settingSection) {
            bound = settingSection;
            String subtitle = description(settingSection);
            desc.setText(subtitle);
            desc.setVisibility(subtitle.isEmpty() ? View.GONE : View.VISIBLE);
            switchMaterial.setText(settingSection.name);
            final String[] warn = warnMessages(settingSection);
            final boolean intSwitch = "switch_int".equals(settingSection.type);
            final boolean playerQookieSwitch = "switch_player_qookie".equals(settingSection.type);
            switchMaterial.setOnCheckedChangeListener(null);
            //qookie 播放器开关：状态直接由播放器样式派生（2=启用），无独立开关键，杜绝双写源不一致。
            if (playerQookieSwitch) {
                switchMaterial.setChecked(SharedPreferencesUtil.getInt(
                        SharedPreferencesUtil.PLAYER_UI_STYLE, 0) == 2);
            } else if (intSwitch) {
                //开关式整数：仅 int==1 视为开，与消费端 MenuActivity 的 `style==1?扇叶:轮盘` 完全一致。
                //历史 input_int 若存过 2/3 等非法值，这里显示关、消费端也走轮盘，闭环不打架。
                switchMaterial.setChecked(SharedPreferencesUtil.getInt(settingSection.id,
                        safeParseInt(settingSection.defaultValue)) == 1);
            } else {
                switchMaterial.setChecked(SharedPreferencesUtil.getBoolean(settingSection.id,
                        Boolean.parseBoolean(settingSection.defaultValue)));
            }
            switchMaterial.setOnCheckedChangeListener((buttonView, isChecked) -> {
                //qookie 主题全局开关：任何设备均可开启，仅作为"允许使用 qookie 样式"的总许可。
                //开启时不默认打开播放器/菜单/私信等任何具体样式——那些由各自设置页单独控制；
                //关闭时只撤销许可，不改动用户已选的具体样式（尊重手动选择）。
                if ("switch_qookie_global".equals(settingSection.type)) {
                    SharedPreferencesUtil.putBoolean(
                            SharedPreferencesUtil.PLAYER_QOOKIE_GLOBAL_ENABLE, isChecked);
                    MsgUtil.showMsg(isChecked
                            ? "已启用 qookie 主题\n可到各设置页开启具体样式"
                            : "已关闭 qookie 主题");
                    return;
                }
                if (warn == null) {
                    if (playerQookieSwitch) {
                        //写入走统一入口：开=2(qookie 表盘) / 关=0(新版控制栏)，只动播放器样式，
                        //不碰主题总许可——避免把已开的菜单/私信样式连带关掉（历史闭环缺陷）。
                        com.RobinNotBad.BiliClient.util.RoundQookie.setStyle(
                                SharedPreferencesUtil.getSharedPreferences(), isChecked ? 2 : 0);
                        MsgUtil.showMsg(isChecked ? "已启用 qookie 播放器样式" : "已关闭 qookie 播放器样式");
                    } else if (intSwitch) {
                        SharedPreferencesUtil.putInt(settingSection.id, isChecked ? 1 : 0);
                    } else if (SharedPreferencesUtil.REFIX_NOTIFY_ENABLE.equals(settingSection.id)) {
                        com.RobinNotBad.BiliClient.util.NotifyHelper.setEnabledFromUi(itemView.getContext(), isChecked);
                    } else {
                        SharedPreferencesUtil.putBoolean(settingSection.id, isChecked);
                    }
                    //重新打开「启动时检查更新」：清掉此前的「忽略此版本」并重置节流，
                    //否则用户会看到开关拨上去了却仍然没有任何提示（2026-11-21 反馈）
                    if (isChecked && SharedPreferencesUtil.UPDATE_CHECK_ON_START.equals(settingSection.id)) {
                        UpdateManager.onAutoCheckEnabled();
                    }
                    return;
                }
                showWarnConfirm(settingSection, isChecked, isChecked ? warn[0] : warn[1]);
            });
        }

        /** 开关式整数的默认值安全解析：非法/空值回落到 0，避免历史脏 defaultValue 导致 NumberFormatException。 */
        private static int safeParseInt(String value) {
            if (value == null) return 0;
            try {
                return Integer.parseInt(value.trim());
            } catch (NumberFormatException e) {
                return 0;
            }
        }

        /**
         * 「带警告的开关」（type = {@code switch_warn}）：切换前先弹确认，用户取消则不落库。
         *
         * <p>提示文案借 {@link SettingSection#extra} 携带：{@code [0]=打开时的警告}、
         * {@code [1]=关闭时的警告}——两者语义不同（打开是"别乱开"，关闭是"会删掉本地日志"），
         * 不能只给一句通用文案。
         */
        private static String[] warnMessages(SettingSection settingSection) {
            if (!"switch_warn".equals(settingSection.type)) return null;
            if (!(settingSection.extra instanceof String[])) return null;
            String[] arr = (String[]) settingSection.extra;
            return arr.length >= 2 ? arr : null;
        }

        private void showWarnConfirm(SettingSection settingSection, boolean target, String message) {
            //自适应弹窗：警告文案较长，系统弹窗在放大界面后会把「取消」按钮顶出屏幕
            new AdaptiveDialog.Builder(itemView.getContext())
                    .setTitle(settingSection.name)
                    .setMessage(message == null ? "" : message)
                    .setPositiveButton("确定", (dialog, which) ->
                            SharedPreferencesUtil.putBoolean(settingSection.id, target))
                    .setNegativeButton("取消", null)
                    .setOnDismissListener(dialog -> {
                        boolean stored = SharedPreferencesUtil.getBoolean(settingSection.id,
                                Boolean.parseBoolean(settingSection.defaultValue));
                        //取消（或返回/点外部关闭）时数据没变，按数据重新渲染一遍把开关拨回去；
                        //走 bind 而不是直接 setChecked，是为了避免重复维护"摘监听→拨回→装监听"这套顺序
                        if (bound == settingSection && stored != target) bind(settingSection);
                    })
                    .show();
        }
    }

    public static class ChooseHolder extends RecyclerView.ViewHolder {
        final RadioButton chocola;
        final RadioButton vanilla; // 我在思考这样的命名方式是否合理（玩艹猫玩的
        final TextView name;
        final TextView desc;

        public ChooseHolder(@NonNull View itemView) {
            super(itemView);
            chocola = itemView.findViewById(R.id.setting_choose_chocola);
            vanilla = itemView.findViewById(R.id.setting_choose_vanilla);
            desc = itemView.findViewById(R.id.setting_choose_desc);
            name = itemView.findViewById(R.id.setting_choose_name);
        }

        public void bind(SettingSection settingSection) {
            if (settingSection.desc == null || settingSection.desc.isEmpty())
                desc.setVisibility(View.GONE);
            else {
                desc.setText(settingSection.desc);
                desc.setVisibility(View.VISIBLE);
            }
            name.setText(settingSection.name);

            //动态按钮的清理必须在**每次** bind 的最前面做，对所有选项数都生效。
            //
            //这里曾有过一个 P0：清理原先只在多选项路径（bindMulti）里做，而两选项与多选项
            //共用同一个 holder（typeMap 里都是 0/1，落到同一个 ChooseHolder）。滚动复用时
            //holder 会从"5 选项项"被拿去绑"2 选项项"，那条路径不清理 → 残留的
            //MaterialRadioButton 带着上一次的文案与勾选，**闭包里捕获的还是上一次的
            //settingSection**，点一下就会 putInt(旧 key, 旧 index)，静默改写另一个设置项。
            //放在早退之前：extra 异常（null/空）时也要清干净，否则同样会留下残留按钮。
            clearDynamicOptions();

            chocola.setOnCheckedChangeListener(null);
            vanilla.setOnCheckedChangeListener(null);
            String[] strings = (String[]) settingSection.extra;
            ViewGroup group = (ViewGroup) chocola.getParent();
            boolean available = strings != null && strings.length >= 2;
            group.setVisibility(available ? View.VISIBLE : View.GONE);
            if (!available) return;

            if (strings.length > 2) {
                bindMulti(settingSection, strings);
                return;
            }

            //两选项沿用历史的 boolean 存储（chocola=true / vanilla=false）：
            //既有设置项（显示方式/解码方式/音频输出）已按 boolean 存过值，改语义会把它们读错
            chocola.setText(strings[0]);
            vanilla.setText(strings[1]);

            boolean value = SharedPreferencesUtil.getBoolean(settingSection.id,
                    Boolean.parseBoolean(settingSection.defaultValue));
            chocola.setChecked(value);
            vanilla.setChecked(!value);

            // RadioGroup 会同时取消旧选项，只有新选中的按钮写一次。
            chocola.setOnCheckedChangeListener((button, checked) -> {
                if (checked) SharedPreferencesUtil.putBoolean(settingSection.id, true);
            });
            vanilla.setOnCheckedChangeListener((button, checked) -> {
                if (checked) SharedPreferencesUtil.putBoolean(settingSection.id, false);
            });
        }

        /**
         * 清掉上一次 bind 动态加进来的选项按钮，布局里静态的那两个（chocola/vanilla）保留。
         *
         * <p>不能整体 removeAllViews：静态按钮是这个 holder 唯一的承载，被摘掉之后
         * 再用于两选项的项时就再也显示不出来了。
         */
        private void clearDynamicOptions() {
            //getParent() 返回的是 ViewParent 接口，不能直接当成 View 用
            if (!(chocola.getParent() instanceof ViewGroup)) return;
            ViewGroup group = (ViewGroup) chocola.getParent();
            for (int i = group.getChildCount() - 1; i >= 0; i--) {
                View child = group.getChildAt(i);
                if (child != chocola && child != vanilla) group.removeViewAt(i);
            }
        }

        /**
         * 三个及以上选项：用 int 存**选项下标**（{@code defaultValue} 即默认下标）。
         *
         * <p>与两选项的 boolean 路径完全独立，各自 key 不重叠，因此互不影响。
         * 读侧必须同样按下标解读（见 {@code SegmentSkipMode.fromIndex}）——枚举成员声明顺序
         * 一旦变动，下标语义就变，不能按枚举里的 value 字段反查。
         */
        private void bindMulti(SettingSection settingSection, String[] strings) {
            ViewGroup group = (ViewGroup) chocola.getParent();
            //动态按钮已由 bind() 统一清理（含两选项与 extra 异常两条路径），此处不再重复

            //可选：展示文本(strings)与真实存储值(choiceValues)一一对应。用于「随心按钮功能」这类
            //「只有部分功能可供选择、但存储下标必须保持历史值不变」的场景。为 null 时保持
            //历史行为：展示下标即存储值。
            final int[] values = choiceValues(settingSection, strings);

            int defaultValue = SwitchHolder.safeParseInt(settingSection.defaultValue);
            int stored = SharedPreferencesUtil.getInt(settingSection.id, defaultValue);
            int current = choiceIndex(stored, defaultValue, values, strings.length);

            chocola.setText(strings[0]);
            vanilla.setText(strings[1]);
            chocola.setChecked(current == 0);
            vanilla.setChecked(current == 1);

            chocola.setOnCheckedChangeListener((v, checked) -> {
                if (checked) saveChoice(settingSection.id, valueAt(values, 0));
            });
            vanilla.setOnCheckedChangeListener((v, checked) -> {
                if (checked) saveChoice(settingSection.id, valueAt(values, 1));
            });

            for (int i = 2; i < strings.length; i++) {
                MaterialRadioButton btn = new MaterialRadioButton(group.getContext());
                //RadioGroup 靠子 View 的 id 做互斥；动态按钮若 NO_ID 不参与互斥，
                //会出现"新加的项和原来的 chocola/vanilla 同时选中"，返回重进重新 bind 才恢复。
                btn.setId(View.generateViewId());
                btn.setText(strings[i]);
                btn.setTextColor(chocola.getTextColors());
                btn.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, chocola.getTextSize());
                btn.setChecked(i == current);
                final int index = i;
                btn.setOnCheckedChangeListener((v, checked) -> {
                    if (checked) saveChoice(settingSection.id, valueAt(values, index));
                });
                group.addView(btn);
            }
        }

        private static void saveChoice(String key, int value) {
            if (SharedPreferencesUtil.PLAYER_UI_STYLE.equals(key)) {
                RoundQookie.setStyle(SharedPreferencesUtil.getSharedPreferences(), value);
            } else {
                SharedPreferencesUtil.putInt(key, value);
            }
        }

        /** 展示下标 -> 实际存储值（无映射时下标即值）。 */
        private static int valueAt(int[] values, int index) {
            return values != null ? values[index] : index;
        }
    }

    public static class InputHolder extends RecyclerView.ViewHolder {
        final EditText input;
        final TextView name;
        final TextView desc;
        SettingSection bound; //当前绑定的设置项；重绑 setText 期间置空，防止把本项值串写进其他项的 key

        private RoundPlayerUi.CrownSteps gainSteps;
        private static final int ENTER_IDENTITY_FLAGS = KeyEvent.FLAG_EDITOR_ACTION
                | KeyEvent.FLAG_SOFT_KEYBOARD | KeyEvent.FLAG_KEEP_TOUCH_MODE;
        private SettingSection enterOwner;
        private boolean enterPending;
        private long enterDownTime, enterEventTime;
        private int enterDevice, enterSource, enterFlags;

        public InputHolder(@NonNull View itemView) {
            super(itemView);
            input = itemView.findViewById(R.id.setting_input_edittext);
            desc = itemView.findViewById(R.id.setting_input_desc);
            name = itemView.findViewById(R.id.setting_input_name);
            input.setOnKeyListener((v, keyCode, event) -> handleNumberEnter(event));
            //输入框聚焦时把本行滚进视口（适配审计 20261107 P2-20）：输入条目在列表中下部时，
            //即便列表页已补 adjustResize，光标行也可能停在 IME 后面；聚焦即定位一次
            input.setOnFocusChangeListener((v, hasFocus) -> {
                if (gainSteps != null) gainSteps.reset();
                if (!hasFocus) return;
                if (itemView.getParent() instanceof androidx.recyclerview.widget.RecyclerView) {
                    int pos = getAdapterPosition();
                    if (pos != androidx.recyclerview.widget.RecyclerView.NO_POSITION)
                        ((androidx.recyclerview.widget.RecyclerView) itemView.getParent()).scrollToPosition(pos);
                }
            });
            input.setOnGenericMotionListener((view, event) -> {
                if (bound == null || !VolumeGainPanel.KEY.equals(bound.id) || !input.isFocused()
                        || !RotaryScrollHelper.isRotaryScroll(event)) return false;
                if (!RotaryScrollHelper.isRotaryEnabled(view.getContext())) {
                    if (gainSteps != null) gainSteps.reset();
                    return false;
                }
                // Keep incomplete input untouched; this editor already validates and persists valid floats.
                float value;
                try {
                    value = Float.parseFloat(input.getText().toString());
                } catch (NumberFormatException invalid) {
                    if (gainSteps != null) gainSteps.reset();
                    return true;
                }
                if (!SettingSchema.accepts(bound.id, value)) {
                    if (gainSteps != null) gainSteps.reset();
                    return true;
                }
                if (gainSteps == null) gainSteps = new RoundPlayerUi.CrownSteps();
                int steps = RoundPlayerUi.takeCrownSteps(gainSteps, event, RoundPlayerUi.CrownTarget.VOLUME);
                if (steps != 0) {
                    float next = Math.max(0f, Math.min(100f, value + steps));
                    if (next != value) {
                        input.setText(next == (int) next ? Integer.toString((int) next) : Float.toString(next));
                        input.setSelection(input.length());
                    }
                }
                return true;
            });
            input.addTextChangedListener(new TextWatcher() {
                @Override
                public void beforeTextChanged(CharSequence charSequence, int i, int i1, int i2) {
                }

                @Override
                public void onTextChanged(CharSequence charSequence, int i, int i1, int i2) {
                }

                @Override
                public void afterTextChanged(Editable editable) {
                    SettingSection settingSection = bound;
                    if (settingSection == null)
                        return;
                    input.setError(null);
                    if ("input_string".equals(settingSection.type)) {
                        SharedPreferencesUtil.putString(settingSection.id, editable.toString());
                        return;
                    }
                    try {
                        Number value;
                        if ("input_int".equals(settingSection.type)) {
                            value = Integer.valueOf(editable.toString());
                        } else {
                            value = Float.valueOf(editable.toString());
                        }
                        if (!SettingSchema.accepts(settingSection.id, value)) {
                            input.setError("超出范围，未保存");
                        } else if (value instanceof Integer) {
                            SharedPreferencesUtil.putInt(settingSection.id, value.intValue());
                        } else {
                            SharedPreferencesUtil.putFloat(settingSection.id, value.floatValue());
                        }
                    } catch (NumberFormatException invalid) {
                        input.setError("请输入有效数字，未保存");
                    }
                }
            });
        }

        /**
         * Numeric settings are single-line actionDone editors, and persist valid text
         * immediately. Android's bare ENTER nevertheless advances FOCUS_DOWN and
         * throws in TextView.onKeyUp if the returned View rejects requestFocus.
         * Intercept only this key at the setting's own editor, including a stale
         * generated UP that TextView's editor-action listener would not receive.
         * Other keys, real IME action codes and fresh multi-line editing stay native.
         */
        private boolean handleNumberEnter(KeyEvent event) {
            if (event == null || event.getKeyCode() != KeyEvent.KEYCODE_ENTER) return false;
            final boolean matches = matchesEnter(event);
            if (event.getAction() == KeyEvent.ACTION_UP && matches) {
                SettingSection owner = enterOwner;
                enterOwner = null;
                enterPending = false;
                // RecyclerView can rebind a holder during a held key. In that case
                // consume the matching release without moving the new item's focus.
                if (owner == null || owner != bound || event.isCanceled()
                        || !input.isFocused() || !isNumberEnter(event)) return true;
                View next = input.focusSearch(View.FOCUS_DOWN);
                if (next != null && next.requestFocus(View.FOCUS_DOWN)) return true;
                // A generated IME Enter with no usable successor is a Done action,
                // not a reason to force focus. Actual IME_ACTION_DONE remains native.
                if ((event.getFlags() & KeyEvent.FLAG_EDITOR_ACTION) != 0) {
                    InputMethodManager ime = (InputMethodManager) input.getContext()
                            .getSystemService(Context.INPUT_METHOD_SERVICE);
                    if (ime != null && input.getWindowToken() != null && ime.isActive(input))
                        ime.hideSoftInputFromWindow(input.getWindowToken(), 0);
                }
                return true;
            }
            // Match an already-owned stream before checking the newly bound row.
            // A repeated DOWN must never re-arm a stale row or insert into a new editor.
            if (event.getAction() == KeyEvent.ACTION_DOWN && matches) return true;
            if (!isNumberEnter(event)) return false;
            if (event.getAction() == KeyEvent.ACTION_DOWN) {
                // An orphan repeat is a muted stream, not a new press. Keep its
                // identity only so the matching physical release cannot navigate.
                enterOwner = event.getRepeatCount() == 0 && !event.isCanceled()
                        && input.isFocused() ? bound : null;
                enterPending = true;
                enterDownTime = event.getDownTime();
                enterEventTime = event.getEventTime();
                enterDevice = event.getDeviceId();
                enterSource = event.getSource();
                enterFlags = event.getFlags() & ENTER_IDENTITY_FLAGS;
                return true;
            }
            // A stray generated editor UP has no verified edit owner. Do not
            // advance focus, dismiss the IME or redo the unsafe search. Leave
            // standalone ordinary hardware releases to Android.
            return event.getAction() == KeyEvent.ACTION_UP
                    && (event.getFlags() & KeyEvent.FLAG_EDITOR_ACTION) != 0;
        }

        private boolean matchesEnter(KeyEvent event) {
            if (!enterPending || event.getDeviceId() != enterDevice || event.getSource() != enterSource
                    || (event.getFlags() & ENTER_IDENTITY_FLAGS) != enterFlags) return false;
            // Physical keys share downTime. TextView.onEditorAction on Android 8.1
            // instead generates DOWN(t,t), UP(now,t) with FLAG_EDITOR_ACTION;
            // some IMEs also use the ordinary shared-downTime encoding.
            return event.getDownTime() == enterDownTime
                    || ((enterFlags & KeyEvent.FLAG_EDITOR_ACTION) != 0
                    && event.getEventTime() == enterEventTime);
        }

        private boolean isNumberEnter(KeyEvent event) {
            return event.hasNoModifiers() && bound != null
                    && ("input_int".equals(bound.type) || "input_float".equals(bound.type))
                    && (input.getImeOptions() & EditorInfo.IME_MASK_ACTION) == EditorInfo.IME_ACTION_DONE
                    && input.getKeyListener() != null && !input.hasOnClickListeners()
                    && input.isEnabled();
        }

        public void bind(SettingSection settingSection) {
            if (settingSection.desc == null || settingSection.desc.isEmpty())
                desc.setVisibility(View.GONE);
            else {
                desc.setText(settingSection.desc);
                desc.setVisibility(View.VISIBLE);
            }
            name.setText(settingSection.name);
            bound = null;
            enterOwner = null;
            if (gainSteps != null) gainSteps.reset();
            input.setError(null);
            switch (settingSection.type) {
                case "input_int":
                    int intValue = SharedPreferencesUtil.getInt(settingSection.id,
                            Integer.parseInt(settingSection.defaultValue));
                    input.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_SIGNED);
                    input.setText(String.valueOf(intValue));
                    break;
                case "input_float":
                    float floatValue = SharedPreferencesUtil.getFloat(settingSection.id,
                            Float.parseFloat(settingSection.defaultValue));
                    // 字幕校准可提前或延后，不能一律使用无符号小数键盘。
                    int signed = SettingSchema.accepts(settingSection.id, -1f)
                            ? InputType.TYPE_NUMBER_FLAG_SIGNED : 0;
                    input.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL | signed);
                    input.setText(String.valueOf(floatValue));
                    break;
                default:
                    String strValue = SharedPreferencesUtil.getString(settingSection.id, settingSection.defaultValue);
                    input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE);
                    input.setText(strValue);
            }
            bound = settingSection;
        }
    }

    public static class DividerHolder extends RecyclerView.ViewHolder {

        public DividerHolder(@NonNull View itemView) {
            super(itemView);
        }
    }

    /**
     * 「点击打开页面」条目（type = {@code open}）：{@link SettingSection#id} 存目标 Activity 全类名。
     *
     * <p>这类条目没有可读写的数据，因此 id 不当 SP 键用——写错类名只会在点击时暴露，
     * 用 toast 提示而不是静默吞掉。
     */
    public static class OpenHolder extends RecyclerView.ViewHolder {
        /** mid → 头像 URL：RecyclerView 复用时避免反复打 card 接口。 */
        private static final Map<Long, String> AVATAR_CACHE = new HashMap<>();
        final TextView name;
        final TextView desc;
        final ImageView avatar;

        private long boundMid;

        public OpenHolder(@NonNull View itemView) {
            super(itemView);
            name = itemView.findViewById(R.id.setting_open_name);
            desc = itemView.findViewById(R.id.setting_open_desc);
            avatar = itemView.findViewById(R.id.setting_open_avatar);
        }

        /** 左侧可选头像：仅 avatarMid>0 显示，走 card 接口取头像并缓存，失败保留 akari 占位。 */
        private void bindAvatar(long mid) {
            if (avatar == null) return;
            avatar.setVisibility(View.VISIBLE);
            String cached = AVATAR_CACHE.get(mid);
            if (cached != null && !cached.isEmpty()) {
                GlideUtil.requestRound(avatar, cached, R.mipmap.akari);
                return;
            }
            avatar.setImageResource(R.mipmap.akari);
            WeakReference<OpenHolder> ref = new WeakReference<>(this);
            CenterThreadPool.run(() -> {
                String url = "";
                try {
                    String[] profile = UserInfoApi.getUserCardProfile(mid);
                    if (profile != null && profile.length > 1 && profile[1] != null)
                        url = profile[1];
                } catch (Throwable ignored) {
                    //离线/未登录时保留占位头像，不影响卡片其余部分
                }
                if (url.isEmpty()) return;
                OpenHolder holder = ref.get();
                if (holder == null) return;
                final String finalUrl = url;
                holder.avatar.post(() -> {
                    // 缓存只在主线程访问。网络回调晚于复用时不覆盖新行。
                    AVATAR_CACHE.put(mid, finalUrl);
                    if (holder.boundMid == mid) GlideUtil.requestRound(holder.avatar, finalUrl, R.mipmap.akari);
                });
            });
        }

        public void bind(SettingSection settingSection) {
            name.setText(settingSection.name);
            boundMid = settingSection.avatarMid;
            if (avatar != null) {
                if (settingSection.avatarMid > 0) bindAvatar(settingSection.avatarMid);
                else avatar.setVisibility(View.GONE);
            }
            if (settingSection.desc == null || settingSection.desc.isEmpty())
                desc.setVisibility(View.GONE);
            else {
                desc.setText(settingSection.desc);
                desc.setVisibility(View.VISIBLE);
            }
            itemView.setOnClickListener(view -> {
                try {
                    Class<?> target = Class.forName(settingSection.id);
                    Intent intent = new Intent(view.getContext(), target);
                    //可选：extra 传 Long mid 时一并带上，用于「点击卡片进用户主页」这类入口。
                    //不传时行为与历史 open 项完全一致。
                    if (settingSection.extra instanceof Long)
                        intent.putExtra("mid", (Long) settingSection.extra);
                    else if (settingSection.extra instanceof android.os.Bundle)
                        intent.putExtras((android.os.Bundle) settingSection.extra);
                    view.getContext().startActivity(intent);
                } catch (Exception e) {
                    Logu.e("open 设置项目标类不存在: " + settingSection.id);
                    MsgUtil.showMsg("无法打开「" + settingSection.name + "」");
                }
            });
        }
    }

    /**
     * 弹窗式选择（type = {@code choose_dialog}）：卡片只显示名称与当前值，点击弹单选对话框。
     * 相比内联展开的 {@code choose}（多选项占满整页），适合「随心按钮功能」这类选项多的项。
     * 存储语义与 choose 完全一致：{@code choiceValues} 映射展示下标↔存储值，int 存值。
     */
    public static class ChooseDialogHolder extends RecyclerView.ViewHolder {
        final TextView name;
        final TextView desc;
        final ImageView avatar;

        private SettingSection bound;

        public ChooseDialogHolder(@NonNull View itemView) {
            super(itemView);
            name = itemView.findViewById(R.id.setting_open_name);
            desc = itemView.findViewById(R.id.setting_open_desc);
            avatar = itemView.findViewById(R.id.setting_open_avatar);
        }

        public void bind(final SettingSection settingSection) {
            bound = settingSection;
            name.setText(settingSection.name);
            if (avatar != null) avatar.setVisibility(View.GONE);
            final String[] strings = (String[]) settingSection.extra;
            final int[] values = choiceValues(settingSection, strings);
            final int fallback = SwitchHolder.safeParseInt(settingSection.defaultValue);
            String subtitle = description(settingSection);
            if (strings == null || strings.length == 0) {
                itemView.setOnClickListener(null);
                itemView.setClickable(false);
                desc.setText(subtitle);
                desc.setVisibility(subtitle.isEmpty() ? View.GONE : View.VISIBLE);
                return;
            }
            int stored = SharedPreferencesUtil.getInt(settingSection.id, fallback);
            int current = choiceIndex(stored, fallback, values, strings.length);
            desc.setText("当前：" + strings[current] + (subtitle.isEmpty() ? "" : "\n" + subtitle));
            desc.setVisibility(View.VISIBLE);

            itemView.setOnClickListener(v -> {
                int checked = choiceIndex(SharedPreferencesUtil.getInt(settingSection.id, fallback),
                        fallback, values, strings.length);
                new AdaptiveDialog.Builder(v.getContext())
                        .setTitle(settingSection.name)
                        .setSingleChoiceItems(strings, checked, (dialog, which) -> {
                            ChooseHolder.saveChoice(settingSection.id, ChooseHolder.valueAt(values, which));
                            dialog.dismiss();
                            if (bound == settingSection) bind(settingSection);
                        })
                        .setNegativeButton("取消", null)
                        .show();
            });
        }
    }

    private static int[] choiceValues(SettingSection item, String[] labels) {
        int[] values = item.choiceValues;
        return labels != null && values != null && values.length == labels.length ? values : null;
    }

    // 未识别的历史值按本项声明的默认值展示；仅打开页面不回写。
    private static int choiceIndex(int stored, int fallback, int[] values, int size) {
        int defaultIndex = 0;
        for (int i = 0; i < size; i++) {
            int value = ChooseHolder.valueAt(values, i);
            if (value == stored) return i;
            if (value == fallback) defaultIndex = i;
        }
        return defaultIndex;
    }

    /** 纯文本说明行：展示 {@link SettingSection#desc}，无点击、无数据读写。 */
    public static class TextHolder extends RecyclerView.ViewHolder {
        final TextView text;

        public TextHolder(@NonNull View itemView) {
            super(itemView);
            text = itemView.findViewById(R.id.setting_text_desc);
        }

        public void bind(SettingSection settingSection) {
            text.setText(settingSection.desc == null || settingSection.desc.isEmpty()
                    ? settingSection.name : settingSection.desc);
        }
    }

    public static class TitleHolder extends RecyclerView.ViewHolder {
        final TextView titleText;

        public TitleHolder(@NonNull View itemView) {
            super(itemView);
            titleText = itemView.findViewById(R.id.setting_title_text);
        }

        public void bind(SettingSection settingSection) {
            titleText.setText(settingSection.name);
        }
    }
}
