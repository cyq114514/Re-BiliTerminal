package com.RobinNotBad.BiliClient.activity.settings;

import android.content.Context;
import android.os.Bundle;

import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.activity.base.RefreshListActivity;
import com.RobinNotBad.BiliClient.activity.player.QookieHudView;
import com.RobinNotBad.BiliClient.activity.user.info.UserInfoActivity;
import com.RobinNotBad.BiliClient.adapter.SettingsAdapter;
import com.RobinNotBad.BiliClient.model.SettingSection;
import com.RobinNotBad.BiliClient.util.SharedPreferencesUtil;

import java.util.ArrayList;
import java.util.List;

/**
 * qookie 主题设置：所有 qookie 播放器样式相关的开关/功能都集中在此页。
 * 由播放器设置页的「qookie 主题设置」入口（open）进入。
 */
public class SettingQookieThemeActivity extends RefreshListActivity {

    /**
     * 主题简介（测29，按用户给定文案原样展示）：原「目前主题仍在施工，敬请期待」是 divider
     * 类型，只渲染成一条 1dp 横线，文案根本看不到；换成 text 行真正显示。
     */
    public static final String THEME_INTRO =
            "本主题仍处于施工阶段，目前仅支持播放器（别的还在优化，未落地），"
                    + "诚恳邀请所有圆屏用户参加测试，有任何问题或者建议请到@qcumber100任意动态评论区提出（私信容易被顶掉）";

    /** qcumber100 的 B 站 mid，与关于页维护者卡片一致（见 AboutActivity）。 */
    public static final long AUTHOR_MID = 675069750L;

    public static List<SettingSection> buildSections(Context context) {
        List<SettingSection> list = new ArrayList<>();
        list.add(new SettingSection("title", "qookie 主题设置", "", "", ""));
        //顶部简介 + @qcumber100 卡片：点击进入其个人主页（反馈请走动态评论区）
        list.add(new SettingSection("text", "", "", THEME_INTRO, ""));
        list.add(new SettingSection("open", "@qcumber100", UserInfoActivity.class.getName(),
                "点击进入个人主页 · 反馈请到 TA 的任意动态评论区（私信容易被顶掉）", "", AUTHOR_MID));

        //qookie 主题全局开关（从界面设置页迁来）：开启需圆屏/圆屏适配，联动播放器样式
        list.add(new SettingSection("switch_qookie_global", "启用 qookie 主题（测试）",
                SharedPreferencesUtil.PLAYER_QOOKIE_GLOBAL_ENABLE,
                "开启后自动把播放器样式切换为 qookie；仅圆屏设备或已打开圆屏适配时可用", "false"));
        list.add(new SettingSection("divider", context.getString(R.string.desc_qookie_global_intro), "", "", ""));

        //随心按钮：只展示「可选择」的功能，且用 choiceValues 把展示下标映射回历史存储下标，
        //避免过滤后下标与 PLUS_ACTIONS 的真实值错位（老用户已存值保持有效）。
        String[] plusActions = QookieHudView.selectablePlusLabels();
        int[] plusValues = QookieHudView.SELECTABLE_PLUS_VALUES;

        list.add(new SettingSection("title", "随心按钮", "", "", ""));
        list.add(new SettingSection("divider",
                "可绑定功能含「自动续播」「视频分段跳转」（旧版图标）；「更多」菜单里显示哪些按钮及其顺序，请到下方「更多菜单设置」调整。",
                "", "", ""));
        SettingSection top = new SettingSection("choose", "右上随心按钮功能", SharedPreferencesUtil.PLAYER_QOOKIE_PLUS_TOP,
                "右上角加号点击后执行的功能；默认弹幕开关",
                String.valueOf(QookieHudView.DEFAULT_PLUS_ACTION), plusActions);
        top.choiceValues = plusValues;
        list.add(top);
        list.add(new SettingSection("switch", "显示右上随心按钮", SharedPreferencesUtil.PLAYER_QOOKIE_PLUS_TOP_ENABLE,
                "关闭后右上角加号不再显示", "true"));
        SettingSection bottom = new SettingSection("choose", "左下随心按钮功能", SharedPreferencesUtil.PLAYER_QOOKIE_PLUS_BOTTOM,
                "左下角加号点击后执行的功能；默认倍速",
                String.valueOf(QookieHudView.DEFAULT_PLUS_ACTION_BOTTOM), plusActions);
        bottom.choiceValues = plusValues;
        list.add(bottom);
        list.add(new SettingSection("switch", "显示左下随心按钮", SharedPreferencesUtil.PLAYER_QOOKIE_PLUS_BOTTOM_ENABLE,
                "关闭后左下角加号不再显示", "true"));
        SettingSection right = new SettingSection("choose", "右下随心按钮功能", SharedPreferencesUtil.PLAYER_QOOKIE_PLUS_RIGHT,
                "右下角按钮（默认展开更多菜单）点击后执行的功能",
                String.valueOf(QookieHudView.DEFAULT_PLUS_ACTION_RIGHT), plusActions);
        right.choiceValues = plusValues;
        list.add(right);
        list.add(new SettingSection("switch", "显示右下随心按钮", SharedPreferencesUtil.PLAYER_QOOKIE_PLUS_RIGHT_ENABLE,
                "关闭后右下角加号不再显示", "true"));
        list.add(new SettingSection("switch", "显示左侧锁定按钮", SharedPreferencesUtil.PLAYER_QOOKIE_LOCK_ENABLE,
                "关闭后圆盘左侧锁头按钮不再显示", "true"));

        list.add(new SettingSection("title", "布局与外观", "", "", ""));
        //测28：原「按钮显示顺序」改名，避免与「更多菜单设置」混淆（它控制的是圆周按钮）。
        list.add(new SettingSection("input_string", "圆周按钮显示顺序", SharedPreferencesUtil.PLAYER_QOOKIE_BUTTON_ORDER,
                "英文 id 逗号分隔，决定圆周按钮的显示与顺序；留空=全部按钮按默认顺序显示。点下方「按钮名称对照表」查看全部 id",
                ""));
        list.add(new SettingSection("open", "按钮名称对照表", QookieButtonReferenceActivity.class.getName(),
                "列出全部圆周按钮 id / 名称 / 默认功能，填顺序串前先看这里", ""));
        //测28：新增「更多菜单设置」入口——开关显示哪些更多按钮 + 拖动调顺序（逻辑同「菜单设置」）
        list.add(new SettingSection("open", "更多菜单设置", SettingQookieMoreActivity.class.getName(),
                "控制展开「更多」时显示哪些按钮（旋转/弹幕/清晰度/分P 等）及其排列顺序", ""));
        list.add(new SettingSection("divider",
                "新增的「旋转屏幕」「弹幕开关」「清晰度」也已在「更多」里，默认全部开启，可在更多菜单设置中单独关闭。",
                "", "", ""));
        list.add(new SettingSection("choose", "点击顶部胶囊操作", SharedPreferencesUtil.PLAYER_QOOKIE_CAP_ACTION,
                "点击顶部时间/电量胶囊时执行：无动作 / 退出播放页 / 弹出视频详细信息",
                String.valueOf(QookieHudView.CAP_NONE), new String[]{"无", "退出", "视频详细信息"}));
        list.add(new SettingSection("input_int", "按钮背景透明度", SharedPreferencesUtil.PLAYER_QOOKIE_BG_ALPHA,
                "0~100，100=完全不透明，0=全透明；改后重进播放页生效", "100"));

        return list;
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setPageName("qookie 主题设置");
        List<SettingSection> sections = buildSections(this);
        SettingsAdapter adapter = new SettingsAdapter(this, sections);
        setAdapter(adapter);
        scrollToSettingTitle(sections);
        setRefreshing(false);
    }
}
