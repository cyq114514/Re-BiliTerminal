package com.RobinNotBad.BiliClient.activity.settings;

import android.annotation.SuppressLint;
import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.view.View;
import android.widget.EditText;
import android.widget.SeekBar;
import android.widget.TextView;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;

import com.RobinNotBad.BiliClient.BiliTerminal;
import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.activity.base.BaseActivity;
import com.RobinNotBad.BiliClient.ui.theme.ThemeManager;
import com.RobinNotBad.BiliClient.ui.widget.WearEdgeCards;
import com.RobinNotBad.BiliClient.util.RoundQookie;
import com.RobinNotBad.BiliClient.util.AdaptiveDialog;
import com.RobinNotBad.BiliClient.util.BackgroundManager;
import com.RobinNotBad.BiliClient.util.WallpaperFit;
import com.RobinNotBad.BiliClient.util.CenterThreadPool;
import com.RobinNotBad.BiliClient.adapter.video.VideoCardHolder;
import com.RobinNotBad.BiliClient.util.PickImageUtil;
import com.RobinNotBad.BiliClient.util.Logu;
import com.RobinNotBad.BiliClient.util.MsgUtil;
import com.RobinNotBad.BiliClient.util.ScreenProfile;
import com.RobinNotBad.BiliClient.util.UiPadding;
import com.RobinNotBad.BiliClient.util.SharedPreferencesUtil;
import com.google.android.material.switchmaterial.SwitchMaterial;

public class SettingUIActivity extends BaseActivity {

    private EditText uiScaleInput, uiPaddingH, uiPaddingV, density_input;
    private EditText panelAlphaInput;
    private EditText rotaryRecyclerInput, rotaryScrollInput;
    private EditText cardRadiusInput, cardStrokeInput, animScaleInput;
    private SwitchMaterial liquidGlass;
    private SwitchMaterial coverCard, coverOnlyRecommend;
    private EditText coverTitleSizeInput;
    private EditText bgDimInput;
    private SwitchMaterial bgSwitch;
    private TextView bgImageState;
    private View fontPick, fontReset;
    private TextView fontState;

    private final ActivityResultLauncher<String> fontPicker =
            registerForActivityResult(new ActivityResultContracts.GetContent(), uri -> {
                if (uri == null) return;
                Context app = getApplicationContext();
                setFontActionsEnabled(false);
                CenterThreadPool.run(() -> {
                    boolean success;
                    try {
                        com.RobinNotBad.BiliClient.ui.theme.UiFontStore.install(app, uri);
                        success = true;
                    } catch (java.io.IOException | RuntimeException error) {
                        success = false;
                    }
                    final boolean installed = success;
                    runOnUiThread(() -> {
                        if (isDestroyed() || isFinishing()) return;
                        updateFontState();
                        setFontActionsEnabled(true);
                        MsgUtil.showMsg(getString(installed ? R.string.ui_font_installed : R.string.ui_font_invalid));
                    });
                });
            });

    private void setFontActionsEnabled(boolean enabled) {
        if (fontPick != null) fontPick.setEnabled(enabled);
        if (fontReset != null) fontReset.setEnabled(enabled);
    }

    @Override
    public void onUiFontChanged(com.RobinNotBad.BiliClient.event.UiFontChangedEvent event) {
        super.onUiFontChanged(event);
        if (!isDestroyed() && !isFinishing()) updateFontState();
    }

    private void updateFontState() {
        if (fontState != null) fontState.setText(com.RobinNotBad.BiliClient.ui.theme.UiFontStore.isActive()
                ? R.string.ui_font_custom : R.string.ui_font_system);
    }

    private void bindFontControls() {
        fontPick = findViewById(R.id.btn_ui_font_pick);
        fontReset = findViewById(R.id.btn_ui_font_reset);
        fontState = findViewById(R.id.ui_font_state);
        updateFontState();
        fontPick.setOnClickListener(v -> {
            try {
                // Some document providers label fonts as application/octet-stream; inspect the bytes.
                fontPicker.launch("*/*");
            } catch (ActivityNotFoundException error) {
                MsgUtil.showMsg(getString(R.string.ui_font_picker_missing));
            }
        });
        fontReset.setOnClickListener(v -> {
            setFontActionsEnabled(false);
            Context app = getApplicationContext();
            CenterThreadPool.run(() -> {
                boolean cleared = com.RobinNotBad.BiliClient.ui.theme.UiFontStore.clear(app);
                runOnUiThread(() -> {
                    if (isDestroyed() || isFinishing()) return;
                    updateFontState();
                    setFontActionsEnabled(true);
                    MsgUtil.showMsg(getString(cleared ? R.string.ui_font_system : R.string.ui_font_reset_error));
                });
            });
        });
    }

    //相册选图：minSdk 19 下 GetContent 契约内部走 ACTION_GET_CONTENT，
    //不做 Uri 持久化授权（老设备上不可靠），拿到后立刻复制并压缩进私有目录
    private final ActivityResultLauncher<Intent> bgImagePicker =
            PickImageUtil.registerSingle(this, uri -> {
                if (uri == null) return;
                MsgUtil.showMsg("正在处理图片…");
                //用 ApplicationContext：解码+写盘是耗时操作，不持有 Activity 引用
                CenterThreadPool.run(() -> {
                    final boolean ok = BackgroundManager.importImage(getApplicationContext(), uri);
                    runOnUiThread(() -> {
                        if (ok) {
                            SharedPreferencesUtil.putBoolean(BackgroundManager.KEY_ENABLE, true);
                            //图主色已在 importImage 里算好落盘，这里把已打开的页面同步换色
                            ThemeManager.refreshSeed();
                        }
                        if (bgSwitch != null) bgSwitch.setChecked(ok);
                        updateBgImageState();
                        MsgUtil.showMsg(ok ? "背景图已设置\n返回其他页面即可看到效果"
                                : "图片处理失败，换一张再试试");
                    });
                });
            });

    private void bindEdgeSlider(SeekBar slider, TextView label, int format, String key, int fallback, int maximum) {
        slider.setMax(maximum);
        slider.setProgress(WearEdgeCards.strengthPercent(key, fallback, maximum));
        label.setText(getString(format, slider.getProgress()));
        slider.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar bar, int progress, boolean fromUser) {
                label.setText(getString(format, progress));
                if (fromUser) SharedPreferencesUtil.putInt(key, progress);
            }
            @Override public void onStartTrackingTouch(SeekBar bar) {}
            @Override public void onStopTrackingTouch(SeekBar bar) {}
        });
    }

    @SuppressLint({"MissingInflatedId", "SetTextI18n", "InflateParams"})
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        asyncInflate(R.layout.activity_setting_ui, (layoutView, resId) -> {

            uiScaleInput = findViewById(R.id.ui_scale_input);
            uiScaleInput.setText(String.valueOf(SharedPreferencesUtil.getFloat("dpi", 1.0F)));

            uiPaddingH = findViewById(R.id.ui_padding_horizontal);
            uiPaddingH.setText(String.valueOf(SharedPreferencesUtil.getInt("paddingH_percent", 0)));
            uiPaddingV = findViewById(R.id.ui_padding_vertical);
            uiPaddingV.setText(String.valueOf(SharedPreferencesUtil.getInt("paddingV_percent", 0)));
            findViewById(R.id.restore_ui_padding).setOnClickListener(view -> {
                String value = String.valueOf(UiPadding.restoreCurrentDefaults());
                uiPaddingH.setText(value);
                uiPaddingV.setText(value);
                MsgUtil.showMsg(getString(R.string.ui_padding_restored));
            });

            density_input = findViewById(R.id.density_input);
            int density = SharedPreferencesUtil.getInt("density", -1);
            density_input.setText(String.valueOf(density >= 72 ? density : -1));
            findViewById(R.id.btn_density_follow_system).setOnClickListener(view -> {
                SharedPreferencesUtil.removeValue("density");
                density_input.setText("-1");
                MsgUtil.showMsg(getString(R.string.ui_density_restored));
            });

            panelAlphaInput = findViewById(R.id.ui_panel_alpha_input);
            panelAlphaInput.setText(String.valueOf(
                    SharedPreferencesUtil.getInt(SharedPreferencesUtil.UI_PANEL_ALPHA, 0)));

            //表冠适配（从实验室并入本页）
            SwitchMaterial rotarySwitch = findViewById(R.id.switch_rotary);
            if (rotarySwitch != null) {
                rotarySwitch.setChecked(SharedPreferencesUtil.getBoolean("ui_rotatory_enable", false));
                rotarySwitch.setOnCheckedChangeListener((buttonView, isChecked) ->
                        SharedPreferencesUtil.putBoolean("ui_rotatory_enable", isChecked));
            }
            rotaryRecyclerInput = findViewById(R.id.rotary_recycler_input);
            if (rotaryRecyclerInput != null)
                rotaryRecyclerInput.setText(String.valueOf(SharedPreferencesUtil.getFloat("ui_rotatory_recycler", 0f)));
            rotaryScrollInput = findViewById(R.id.rotary_scroll_input);
            if (rotaryScrollInput != null)
                rotaryScrollInput.setText(String.valueOf(SharedPreferencesUtil.getFloat("ui_rotatory_scroll", 0f)));
            //卡片外观微调（2026-12-05）：圆角 / 描边明显度 / 动画速度
            cardRadiusInput = findViewById(R.id.ui_card_radius_input);
            cardRadiusInput.setText(String.valueOf(
                    SharedPreferencesUtil.getInt(SharedPreferencesUtil.UI_CARD_RADIUS, 10)));
            cardStrokeInput = findViewById(R.id.ui_card_stroke_input);
            cardStrokeInput.setText(String.valueOf(
                    SharedPreferencesUtil.getInt(SharedPreferencesUtil.UI_CARD_STROKE, 100)));
            animScaleInput = findViewById(R.id.ui_anim_scale_input);
            animScaleInput.setText(String.valueOf(
                    SharedPreferencesUtil.getInt(SharedPreferencesUtil.UI_ANIM_SCALE, 100)));

            View edgeSettings = findViewById(R.id.list_edge_motion_settings);
            if (!WearEdgeCards.isSupported()) edgeSettings.setVisibility(View.GONE);
            SwitchMaterial edgeMotion = findViewById(R.id.switch_list_edge_motion);
            SeekBar edgeScale = findViewById(R.id.list_edge_scale_slider);
            SeekBar edgeFade = findViewById(R.id.list_edge_fade_slider);
            boolean edgeRound = ScreenProfile.isRoundScreen(this);
            int defaultEdgeScale = WearEdgeCards.defaultScale(edgeRound);
            int defaultEdgeFade = WearEdgeCards.defaultFade(edgeRound);
            bindEdgeSlider(edgeScale, findViewById(R.id.list_edge_scale_label),
                    R.string.list_edge_motion_scale, SharedPreferencesUtil.LIST_EDGE_SCALE,
                    defaultEdgeScale, WearEdgeCards.MAX_SCALE);
            bindEdgeSlider(edgeFade, findViewById(R.id.list_edge_fade_label),
                    R.string.list_edge_motion_fade, SharedPreferencesUtil.LIST_EDGE_FADE,
                    defaultEdgeFade, WearEdgeCards.MAX_FADE);
            edgeMotion.setChecked(SharedPreferencesUtil.getBoolean(SharedPreferencesUtil.LIST_EDGE_MOTION, false));
            String searchTitle = getIntent().getStringExtra(SettingSearchActivity.EXTRA_SCROLL_TITLE);
            if (savedInstanceState == null && edgeSettings.getVisibility() == View.VISIBLE
                    && searchTitle != null && searchTitle.startsWith(getString(R.string.list_edge_motion_title))) {
                edgeMotion.post(() -> edgeMotion.requestRectangleOnScreen(
                        new android.graphics.Rect(0, 0, edgeMotion.getWidth(), edgeMotion.getHeight()), true));
            }
            edgeScale.setEnabled(edgeMotion.isChecked());
            edgeFade.setEnabled(edgeMotion.isChecked());
            edgeMotion.setOnCheckedChangeListener((button, enabled) -> {
                SharedPreferencesUtil.putBoolean(SharedPreferencesUtil.LIST_EDGE_MOTION, enabled);
                edgeScale.setEnabled(enabled);
                edgeFade.setEnabled(enabled);
            });

            //液态玻璃（降级版）：默认关闭，即时写 SP，返回其它页面生效
            liquidGlass = findViewById(R.id.switch_liquid_glass);
            liquidGlass.setChecked(SharedPreferencesUtil.getBoolean(SharedPreferencesUtil.UI_LIQUID_GLASS, false));
            liquidGlass.setOnCheckedChangeListener((buttonView, isChecked) -> {
                SharedPreferencesUtil.putBoolean(SharedPreferencesUtil.UI_LIQUID_GLASS, isChecked);
                MsgUtil.showMsg(isChecked ? "已开启液态玻璃\n返回其他页面后生效" : "已关闭液态玻璃");
            });
            coverCard = findViewById(R.id.switch_cover_card);
            coverOnlyRecommend = findViewById(R.id.switch_cover_only_recommend);
            coverTitleSizeInput = findViewById(R.id.ui_cover_title_size_input);
            coverCard.setChecked(SharedPreferencesUtil.getBoolean(
                    SharedPreferencesUtil.QOOKIE_COVER_CARD_STYLE, false));
            coverOnlyRecommend.setChecked(SharedPreferencesUtil.getBoolean(
                    SharedPreferencesUtil.QOOKIE_COVER_ONLY_RECOMMEND, false));
            coverTitleSizeInput.setText(String.valueOf(VideoCardHolder.coverTitleSize()));
            coverCard.setOnCheckedChangeListener((button, checked) ->
                    SharedPreferencesUtil.putBoolean(SharedPreferencesUtil.QOOKIE_COVER_CARD_STYLE, checked));
            coverOnlyRecommend.setOnCheckedChangeListener((button, checked) ->
                    SharedPreferencesUtil.putBoolean(SharedPreferencesUtil.QOOKIE_COVER_ONLY_RECOMMEND, checked));

            SwitchMaterial newUi = findViewById(R.id.switch_new_ui);
            newUi.setChecked(SharedPreferencesUtil.getBoolean(SharedPreferencesUtil.NEW_UI_DESIGN, true));
            newUi.setOnCheckedChangeListener((buttonView, isChecked) -> {
                //程序化 setState（如「恢复默认」拨回开关）与现状一致时直接忽略：
                //否则重置默认也会触发一次整进程重启
                if (isChecked == SharedPreferencesUtil.getBoolean(SharedPreferencesUtil.NEW_UI_DESIGN, true))
                    return;
                //整进程重启是重操作，误触即全应用重启：先确认（X-35）
                new AdaptiveDialog.Builder(SettingUIActivity.this)
                        .setTitle(isChecked ? "开启新版美学设计" : "关闭新版美学设计")
                        .setMessage("应用将立即重启以应用更改，确定吗？")
                        .setPositiveButton("确定", (dialog, which) -> {
                            SharedPreferencesUtil.putBoolean(SharedPreferencesUtil.NEW_UI_DESIGN, isChecked);
                            MsgUtil.showMsg(isChecked ? "已开启新版美学设计\n应用将立即重启生效" : "已关闭新版美学设计\n应用将立即重启生效");
                            //只写 SP 不重启会出现新旧混排：已打开页面保持旧样式、新开页面立即用新样式，
                            //且 GlideUtil 的封面样式缓存也按旧值建。整进程重启（随后走冷启动恢复链）最干净
                            new android.os.Handler(android.os.Looper.getMainLooper()).postDelayed(() -> {
                                try {
                                    Intent restart = Intent.makeRestartActivityTask(
                                            new android.content.ComponentName(SettingUIActivity.this, com.RobinNotBad.BiliClient.activity.SplashActivity.class));
                                    restart.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK);
                                    startActivity(restart);
                                } catch (Exception e) {
                                    e.printStackTrace();
                                    return;   //重启失败就维持旧行为：重进应用后生效
                                }
                                //startActivity 已同步送达 system_server，进程退出不影响新任务拉起
                                android.os.Process.killProcess(android.os.Process.myPid());
                            }, 600);
                        })
                        .setNegativeButton("取消", (dialog, which) -> newUi.setChecked(!isChecked))
                        .show();
            });

            SwitchMaterial bangumiRecommend = findViewById(R.id.switch_bangumi_recommend);
            bangumiRecommend.setChecked(SharedPreferencesUtil.getBoolean(
                    SharedPreferencesUtil.BANGUMI_SHOW_RECOMMEND, true));
            bangumiRecommend.setOnCheckedChangeListener((buttonView, isChecked) -> {
                SharedPreferencesUtil.putBoolean(SharedPreferencesUtil.BANGUMI_SHOW_RECOMMEND, isChecked);
                MsgUtil.showMsg(isChecked ? "番剧页已显示推荐\n重新进入番剧页生效" : "番剧页已隐藏推荐\n重新进入番剧页生效");
            });

            SwitchMaterial round = findViewById(R.id.switch_round);
            round.setChecked(SharedPreferencesUtil.getBoolean(ScreenProfile.KEY_ROUND_ENABLED, false));
            round.setOnCheckedChangeListener((buttonView, isChecked) -> {
                UiPadding.switchRound(isChecked, uiPaddingH.getText().toString(), uiPaddingV.getText().toString());
                uiPaddingH.setText(String.valueOf(SharedPreferencesUtil.getInt("paddingH_percent", 0)));
                uiPaddingV.setText(String.valueOf(SharedPreferencesUtil.getInt("paddingV_percent", 0)));
                updateRoundModeDesc(findViewById(R.id.switch_round_desc));
                if (isChecked) RoundQookie.onRoundDetected(this);
            });
            //三态布局策略：点说明文字弹选择（复用现有说明位，不新增控件，避免与视觉体系改造抢布局文件）
            TextView roundDesc = findViewById(R.id.switch_round_desc);
            if (roundDesc != null) {
                updateRoundModeDesc(roundDesc);
                roundDesc.setOnClickListener(view -> showRoundModeDialog());
            }

            //qookie 主题全局开关与入口已迁至一级设置项「qookie 主题设置」，本页不再重复。

            //横屏模式（2026-11-28 UI 巡检新增）：ui_landscape 早已被 BaseActivity / PlayerActivity
            //读取，但一直没有设置入口；词典笔这类原生横屏设备被锁竖屏时无法自助修正。
            //方向在页面 onCreate 时锁定，所以改完要重进页面（与本页其它开关同一口径）
            SwitchMaterial landscape = findViewById(R.id.switch_landscape);
            landscape.setChecked(SharedPreferencesUtil.getBoolean("ui_landscape", false));
            landscape.setOnCheckedChangeListener((buttonView, isChecked) -> {
                SharedPreferencesUtil.putBoolean("ui_landscape", isChecked);
                MsgUtil.showMsg(isChecked ? "已切换为横屏模式\n重进页面生效" : "已恢复竖屏模式\n重进页面生效");
            });

            //顶栏渐隐黑（2026-11-14 反馈：私信页页头遮罩效果好，全局化）：BaseActivity.setRound
            //每次 onStart 都会按此开关重设顶栏背景，返回页面即生效，无需重启
            SwitchMaterial titlebarFade = findViewById(R.id.switch_titlebar_fade);
            titlebarFade.setChecked(SharedPreferencesUtil.getBoolean("titlebar_fade", true));
            titlebarFade.setOnCheckedChangeListener((buttonView, isChecked) -> {
                SharedPreferencesUtil.putBoolean("titlebar_fade", isChecked);
                MsgUtil.showMsg(isChecked ? "顶栏渐隐黑已开启\n返回页面即生效" : "顶栏渐隐黑已关闭\n返回页面即生效");
            });

            //渐隐黑豁免界面边距（原在 qookie 页面设置，按反馈移到「界面设置」渐隐黑下方，
            //且不再要求 qookie 前置条件）：BaseActivity.applyFadeExemptMargins 在每次 onStart/setRound
            //按 key 重设页头负 margin，返回页面即生效，无需重启。
            SwitchMaterial titlebarFadeExempt = findViewById(R.id.switch_titlebar_fade_exempt);
            if (titlebarFadeExempt != null) {
                //测37：渐隐黑豁免边距改为默认开启，与 BaseActivity.TITLEBAR_FADE_EXEMPT_DEFAULT 同源
                titlebarFadeExempt.setChecked(SharedPreferencesUtil.getBoolean(
                        SharedPreferencesUtil.TITLEBAR_FADE_PADDING_EXEMPT,
                        com.RobinNotBad.BiliClient.activity.base.BaseActivity.TITLEBAR_FADE_EXEMPT_DEFAULT));
                titlebarFadeExempt.setOnCheckedChangeListener((buttonView, isChecked) -> {
                    SharedPreferencesUtil.putBoolean(
                            SharedPreferencesUtil.TITLEBAR_FADE_PADDING_EXEMPT, isChecked);
                    MsgUtil.showMsg(isChecked ? "渐隐黑豁免边距已开启\n返回页面即生效"
                            : "渐隐黑豁免边距已关闭\n返回页面即生效");
                });
            }

            //时间居中（界面设置）：把标题栏时间调到正中央，默认关（时间贴右）。
            //BaseActivity.setRound 每次 onStart 都会复核，返回页面即生效。
            SwitchMaterial timeCenter = findViewById(R.id.switch_time_center);
            if (timeCenter != null) {
                timeCenter.setChecked(SharedPreferencesUtil.getBoolean(
                        SharedPreferencesUtil.TIME_CENTER_TITLE, false));
                timeCenter.setOnCheckedChangeListener((buttonView, isChecked) -> {
                    SharedPreferencesUtil.putBoolean(SharedPreferencesUtil.TIME_CENTER_TITLE, isChecked);
                    MsgUtil.showMsg(isChecked ? "时间已调到标题栏中央\n返回页面即生效"
                            : "时间已恢复贴右\n返回页面即生效");
                });
            }

            //弹窗点外部关闭（1.4.6 follow-up）：默认开，保留旧行为
            SwitchMaterial dialogOutside = findViewById(R.id.switch_dialog_outside);
            if (dialogOutside != null) {
                dialogOutside.setChecked(SharedPreferencesUtil.getBoolean(
                        SharedPreferencesUtil.DIALOG_CANCEL_ON_TOUCH_OUTSIDE, true));
                dialogOutside.setOnCheckedChangeListener((buttonView, isChecked) -> {
                    SharedPreferencesUtil.putBoolean(
                            SharedPreferencesUtil.DIALOG_CANCEL_ON_TOUCH_OUTSIDE, isChecked);
                    MsgUtil.showMsg(isChecked ? "点弹窗外部关闭已开启" : "点弹窗外部关闭已关闭");
                });
            }

            //消息页展示模式（1.4.5）：14 大列表 / 22 小列表 / 41 小图标；重进消息页生效。
            final String[] msgLayoutLabels = {"14 大列表", "22 小列表", "41 小图标"};
            final TextView msgLayoutDesc = findViewById(R.id.msg_layout_desc);
            Runnable refreshMsgLayoutDesc = () -> {
                if (msgLayoutDesc == null) return;
                int mode = SharedPreferencesUtil.getInt(SharedPreferencesUtil.REFIX_MSG_LAYOUT_MODE, 0);
                if (mode < 0 || mode > 2) mode = 0;
                msgLayoutDesc.setText("当前：" + msgLayoutLabels[mode] + "\n14 大列表 / 22 小列表 / 41 小图标，适配小屏与圆屏；重进消息页生效");
            };
            refreshMsgLayoutDesc.run();
            View msgLayoutCard = findViewById(R.id.msg_layout_card);
            if (msgLayoutCard != null) msgLayoutCard.setOnClickListener(view ->
                    new AdaptiveDialog.Builder(SettingUIActivity.this)
                            .setTitle("消息页展示模式")
                            .setSingleChoiceItems(msgLayoutLabels,
                                    SharedPreferencesUtil.getInt(SharedPreferencesUtil.REFIX_MSG_LAYOUT_MODE, 0),
                                    (dialog, which) -> {
                                        SharedPreferencesUtil.putInt(SharedPreferencesUtil.REFIX_MSG_LAYOUT_MODE, which);
                                        dialog.dismiss();
                                        refreshMsgLayoutDesc.run();
                                        MsgUtil.showMsg("已切换为" + msgLayoutLabels[which] + "\n重进消息页生效");
                                    })
                            .setNegativeButton("取消", null)
                            .show());

            //旧版消息页样式（1.4.6 follow-up）：默认关，关掉后是新版三模式
            SwitchMaterial msgLegacy = findViewById(R.id.switch_msg_legacy);
            if (msgLegacy != null) {
                msgLegacy.setChecked(SharedPreferencesUtil.getBoolean(
                        SharedPreferencesUtil.MSG_UI_LEGACY, false));
                msgLegacy.setOnCheckedChangeListener((buttonView, isChecked) -> {
                    SharedPreferencesUtil.putBoolean(SharedPreferencesUtil.MSG_UI_LEGACY, isChecked);
                    MsgUtil.showMsg(isChecked ? "已切回旧版消息页样式\n重进消息页生效"
                            : "已恢复新版消息页样式\n重进消息页生效");
                });
            }

            //主菜单列数（1.4.5-2）：2 列 / 3 列
            final String[] menuColLabels = {"2 列", "3 列"};
            final TextView menuColDesc = findViewById(R.id.menu_columns_desc);
            Runnable refreshMenuColDesc = () -> {
                if (menuColDesc == null) return;
                int cols = SharedPreferencesUtil.getInt(SharedPreferencesUtil.MENU_GRID_COLUMNS, 2);
                if (cols != 2 && cols != 3) cols = 2;
                menuColDesc.setText("当前：" + menuColLabels[cols == 2 ? 0 : 1] + "\n重进主菜单生效");
            };
            refreshMenuColDesc.run();
            View menuColCard = findViewById(R.id.menu_columns_card);
            if (menuColCard != null) menuColCard.setOnClickListener(view ->
                    new AdaptiveDialog.Builder(SettingUIActivity.this)
                            .setTitle("主菜单列数")
                            .setSingleChoiceItems(menuColLabels,
                                    SharedPreferencesUtil.getInt(SharedPreferencesUtil.MENU_GRID_COLUMNS, 2) == 2 ? 0 : 1,
                                    (dialog, which) -> {
                                        SharedPreferencesUtil.putInt(SharedPreferencesUtil.MENU_GRID_COLUMNS, which == 0 ? 2 : 3);
                                        dialog.dismiss();
                                        refreshMenuColDesc.run();
                                        MsgUtil.showMsg("已切换为" + menuColLabels[which] + "\n重进主菜单生效");
                                    })
                            .setNegativeButton("取消", null)
                            .show());

            //我的页圆形按钮（1.4.5-2）：开关 + 名字显示开关，重进我的页生效
            SwitchMaterial myspaceRound = findViewById(R.id.switch_myspace_round);
            if (myspaceRound != null) {
                myspaceRound.setChecked(SharedPreferencesUtil.getBoolean(
                        SharedPreferencesUtil.MYSPACE_ROUND_BUTTONS, false));
                myspaceRound.setOnCheckedChangeListener((buttonView, isChecked) -> {
                    SharedPreferencesUtil.putBoolean(SharedPreferencesUtil.MYSPACE_ROUND_BUTTONS, isChecked);
                    MsgUtil.showMsg("已" + (isChecked ? "开启" : "关闭") + "圆形按钮\n重进我的页生效");
                });
            }
            SwitchMaterial myspaceLabel = findViewById(R.id.switch_myspace_label);
            if (myspaceLabel != null) {
                myspaceLabel.setChecked(SharedPreferencesUtil.getBoolean(
                        SharedPreferencesUtil.MYSPACE_SHOW_LABELS, true));
                myspaceLabel.setOnCheckedChangeListener((buttonView, isChecked) -> {
                    SharedPreferencesUtil.putBoolean(SharedPreferencesUtil.MYSPACE_SHOW_LABELS, isChecked);
                    MsgUtil.showMsg("圆形按钮" + (isChecked ? "显示" : "隐藏") + "名字\n重进我的页生效");
                });
            }

            SwitchMaterial quickSwipe = findViewById(R.id.switch_quick_swipe);
            //默认关闭（与 BaseActivity 的读取口径保持一致）
            quickSwipe.setChecked(SharedPreferencesUtil.getBoolean(
                    SharedPreferencesUtil.QUICK_SWIPE_ENABLE, false));
            quickSwipe.setOnCheckedChangeListener((buttonView, isChecked) ->
                    SharedPreferencesUtil.putBoolean(SharedPreferencesUtil.QUICK_SWIPE_ENABLE, isChecked));

            bindFontControls();
            bgSwitch = findViewById(R.id.switch_bg_image);
            bgSwitch.setChecked(BackgroundManager.isEnabled());
            bgSwitch.setOnCheckedChangeListener((buttonView, isChecked) -> {
                SharedPreferencesUtil.putBoolean(BackgroundManager.KEY_ENABLE, isChecked);
                //开关决定图主色能不能当种子（关闭即回退默认配色/手选配色）
                ThemeManager.refreshSeed();
                updateBgImageState();
            });

            TextView bgFitButton = findViewById(R.id.btn_bg_fit);
            updateBgFit();
            bgFitButton.setOnClickListener(v -> {
                String[] options = getResources().getStringArray(R.array.wallpaper_fit_options);
                new AdaptiveDialog.Builder(this)
                        .setTitle(R.string.wallpaper_fit_title)
                        .setSingleChoiceItems(options, BackgroundManager.getFit().id, (dialog, which) -> {
                            BackgroundManager.setFit(WallpaperFit.fromId(which));
                            updateBgFit();
                            dialog.dismiss();
                        })
                        .setNegativeButton("取消", null)
                        .show();
            });
            bgDimInput = findViewById(R.id.bg_image_dim);
            bgDimInput.setText(String.valueOf(BackgroundManager.getDim()));

            bgImageState = findViewById(R.id.bg_image_state);
            updateBgImageState();
            findViewById(R.id.btn_wallpaper_library).setOnClickListener(v ->
                    startActivity(new Intent(this, WallpaperLibraryActivity.class)));

            findViewById(R.id.btn_bg_pick).setOnClickListener(view -> {
                if (com.RobinNotBad.BiliClient.util.WallpaperLibrary.getActiveSlot() != 0) {
                    MsgUtil.showMsg(getString(R.string.wallpaper_library_original_inactive));
                    return;
                }
                PickImageUtil.launchImage(this, bgImagePicker, 1);
            });
            findViewById(R.id.btn_bg_clear).setOnClickListener(view -> {
                if (com.RobinNotBad.BiliClient.util.WallpaperLibrary.getActiveSlot() != 0) {
                    MsgUtil.showMsg(getString(R.string.wallpaper_library_original_inactive));
                    return;
                }
                view.setEnabled(false);
                Context appContext = getApplicationContext();
                CenterThreadPool.run(() -> {
                    BackgroundManager.clear(appContext);
                    runOnUiThread(() -> {
                        ThemeManager.refreshSeed();
                        if (isDestroyed() || isFinishing()) return;
                        view.setEnabled(true);
                        bgSwitch.setChecked(false);
                        updateBgImageState();
                        MsgUtil.showMsg("已清除背景图\n返回其他页面即可看到效果");
                    });
                });
            });

            findViewById(R.id.preview).setOnClickListener(view -> {
                save();
                Intent intent = new Intent();
                intent.setClass(SettingUIActivity.this, UIPreviewActivity.class);
                startActivity(intent);
            });
            //主题配色：只改新版美学的强调色，独立子页承载色板与 HEX 输入
            findViewById(R.id.theme_color).setOnClickListener(view -> {
                save();
                Intent intent = new Intent();
                intent.setClass(SettingUIActivity.this, ThemeColorActivity.class);
                startActivity(intent);
            });
            //卡片底色：独立 HSV 调色器，不复用强调色种子
            findViewById(R.id.card_color).setOnClickListener(view -> {
                save();
                startActivity(new Intent(SettingUIActivity.this, CardColorActivity.class));
            });
            //开关激活色不在这里补：BaseActivity.setContentView 的 ThemeApplier.apply(content)
            //已经逐实例上 tint，本页再补一次会走 replaceCheckedColor 的二次重建（滑块 alpha 会被砍半，
            //同一页出现 50% 与 100% 两种滑块透明度，2026-12-05 反馈）
            findViewById(R.id.reset).setOnClickListener(view ->
                    //一键清空边距/缩放/主题色等全部界面定制：加确认（X-35）
                    new AdaptiveDialog.Builder(SettingUIActivity.this)
                            .setTitle("恢复默认界面设置")
                            .setMessage("将重置边距、缩放、圆屏适配与主题配色等界面设置。自定义字体需单独恢复。确定吗？")
                            .setPositiveButton("恢复", (dialog, which) -> {
                                UiPadding.reset();
                                SharedPreferencesUtil.putFloat("dpi", 1.0f);
                                SharedPreferencesUtil.putInt("density", -1);
                                SharedPreferencesUtil.putString(ScreenProfile.KEY_MODE, ScreenProfile.MODE_NAME_AUTO);
                                updateRoundModeDesc(findViewById(R.id.switch_round_desc));
                                uiScaleInput.setText("1.0");
                                uiPaddingH.setText("0");
                                uiPaddingV.setText("0");
                                density_input.setText("-1");
                                round.setChecked(false);
                                SharedPreferencesUtil.putBoolean(SharedPreferencesUtil.NEW_UI_DESIGN, true);
                                newUi.setChecked(true);
                                SharedPreferencesUtil.putBoolean(SharedPreferencesUtil.BANGUMI_SHOW_RECOMMEND, true);
                                bangumiRecommend.setChecked(true);
                                //背景图资产不清除，只恢复暗度和填充方式。
                                BackgroundManager.setFit(WallpaperFit.COVER);
                                updateBgFit();
                                SharedPreferencesUtil.putInt(BackgroundManager.KEY_DIM, 30);
                                if (bgDimInput != null) bgDimInput.setText("30");
                                //卡片外观四项也回到默认（圆角 10dp / 描边 100 / 动画 100% / 底色跟随默认）
                                SharedPreferencesUtil.putInt(SharedPreferencesUtil.UI_CARD_RADIUS, 10);
                                SharedPreferencesUtil.putInt(SharedPreferencesUtil.UI_CARD_STROKE, 100);
                                SharedPreferencesUtil.putInt(SharedPreferencesUtil.UI_ANIM_SCALE, 100);
                                SharedPreferencesUtil.getSharedPreferences().edit()
                                        .putBoolean(SharedPreferencesUtil.LIST_EDGE_MOTION, false)
                                        .remove(SharedPreferencesUtil.LIST_EDGE_SCALE)
                                        .remove(SharedPreferencesUtil.LIST_EDGE_FADE).apply();
                                edgeMotion.setChecked(false);
                                boolean roundDefault = ScreenProfile.isRoundScreen(SettingUIActivity.this);
                                edgeScale.setProgress(WearEdgeCards.defaultScale(roundDefault));
                                edgeFade.setProgress(WearEdgeCards.defaultFade(roundDefault));
                                SharedPreferencesUtil.putInt(SharedPreferencesUtil.UI_CARD_COLOR, 0);
                                SharedPreferencesUtil.putBoolean(SharedPreferencesUtil.UI_LIQUID_GLASS, false);
                                if (cardRadiusInput != null) cardRadiusInput.setText("10");
                                if (cardStrokeInput != null) cardStrokeInput.setText("100");
                                if (animScaleInput != null) animScaleInput.setText("100");
                                if (liquidGlass != null) liquidGlass.setChecked(false);
                                coverCard.setChecked(false);
                                coverOnlyRecommend.setChecked(false);
                                coverTitleSizeInput.setText(String.valueOf(VideoCardHolder.COVER_TITLE_SIZE_DEFAULT));
                                saveCoverTitleSize();
                                //主题配色一并恢复：#FE679A 及其派生色与原版完全一致
                                SharedPreferencesUtil.removeValue(ThemeManager.KEY_AMBIENT_PLACEMENT);
                                ThemeManager.resetToDefault();
                                updateBgImageState();
                                MsgUtil.showMsg("恢复完成\n主题配色已恢复默认");
                            })
                            .setNegativeButton("取消", null)
                            .show());

            View scrollView = findViewById(R.id.scrollView);
            scrollView.setFocusable(true);
            scrollView.setFocusableInTouchMode(true);
            scrollView.requestFocus();
        });
    }

    /** 把当前形态与可选策略写进说明位，状态任何时刻都能看到 */
    private void updateRoundModeDesc(TextView desc) {
        if (desc == null) return;
        if (!SharedPreferencesUtil.getBoolean(ScreenProfile.KEY_ROUND_ENABLED, false)) {
            desc.setText(R.string.desc_setting_ui_round);
            return;
        }
        int mode = ScreenProfile.parseMode(SharedPreferencesUtil.getString(
                ScreenProfile.KEY_MODE, ScreenProfile.MODE_NAME_AUTO));
        String modeName;
        if (mode == ScreenProfile.MODE_ROUND) modeName = getString(R.string.round_mode_round);
        else if (mode == ScreenProfile.MODE_SQUARE) modeName = getString(R.string.round_mode_square);
        else modeName = getString(R.string.round_mode_auto);
        desc.setText(getString(R.string.round_mode_hint, modeName,
                getString(ScreenProfile.isRoundScreen(this)
                        ? R.string.round_device_round : R.string.round_device_square)));
    }

    /** 三态选择：自动 / 强制圆屏 / 强制方屏 */
    private void showRoundModeDialog() {
        if (!SharedPreferencesUtil.getBoolean(ScreenProfile.KEY_ROUND_ENABLED, false)) {
            MsgUtil.showMsg(getString(R.string.round_mode_need_enable));
            return;
        }
        final int current = ScreenProfile.parseMode(SharedPreferencesUtil.getString(
                ScreenProfile.KEY_MODE, ScreenProfile.MODE_NAME_AUTO));
        final String[] items = {
                getString(R.string.round_mode_auto),
                getString(R.string.round_mode_round),
                getString(R.string.round_mode_square)};
        new AdaptiveDialog.Builder(this)
                .setTitle(R.string.round_mode_title)
                .setSingleChoiceItems(items, current, (dialog, which) -> {
                    SharedPreferencesUtil.putString(ScreenProfile.KEY_MODE,
                            ScreenProfile.modeToString(which));
                    updateRoundModeDesc(findViewById(R.id.switch_round_desc));
                    dialog.dismiss();
                    RoundQookie.onRoundDetected(this);
                    MsgUtil.showMsg("已切换为" + items[which] + "\n返回页面即生效");
                })
                .setNegativeButton("取消", null)
                .show();
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (bgSwitch != null) {
            bgSwitch.setChecked(BackgroundManager.isEnabled());
            updateBgImageState();
        }
    }

    @Override
    protected void onPause() {
        // 返回上一页时，onDestroy 晚于上一页的 onStart。
        if (uiPaddingH != null && uiPaddingV != null) savePadding();
        saveCoverTitleSize();
        super.onPause();
    }

    private void saveCoverTitleSize() {
        if (coverTitleSizeInput == null) return;
        int size = VideoCardHolder.coverTitleSize();
        try {
            size = VideoCardHolder.clampCoverTitleSize(
                    Integer.parseInt(coverTitleSizeInput.getText().toString().trim()));
        } catch (NumberFormatException ignored) {
            // Empty or invalid input leaves the previous size unchanged.
        }
        String saved = String.valueOf(size);
        if (!saved.contentEquals(coverTitleSizeInput.getText())) coverTitleSizeInput.setText(saved);
        if (size != VideoCardHolder.coverTitleSize())
            SharedPreferencesUtil.putInt(SharedPreferencesUtil.QOOKIE_COVER_TITLE_SIZE, size);
    }

    private void savePadding() {
        if (!uiPaddingH.getText().toString().isEmpty()) {
            try {
                int paddingH = Integer.parseInt(uiPaddingH.getText().toString());
                if (paddingH >= 0 && paddingH <= 30) SharedPreferencesUtil.putInt("paddingH_percent", paddingH);
                Logu.i("paddingH", uiPaddingH.getText().toString());
            } catch (NumberFormatException e) {
                Logu.i("paddingH", "非法输入已忽略：" + uiPaddingH.getText().toString());
            }
        }

        if (!uiPaddingV.getText().toString().isEmpty()) {
            try {
                int paddingV = Integer.parseInt(uiPaddingV.getText().toString());
                if (paddingV >= 0 && paddingV <= 30) SharedPreferencesUtil.putInt("paddingV_percent", paddingV);
                Logu.i("paddingV", uiPaddingV.getText().toString());
            } catch (NumberFormatException e) {
                Logu.i("paddingV", "非法输入已忽略：" + uiPaddingV.getText().toString());
            }
        }
    }

    private void save() {
        //三处数字输入都要防解析崩溃：numberDecimal 键盘仍可输入 "." / "1.2.3"，
        //且 save() 在 onDestroy 也会触发，输入非法值后直接退出页面同样会崩
        if (!uiScaleInput.getText().toString().isEmpty()) {
            try {
                float dpiScale = Float.parseFloat(uiScaleInput.getText().toString());
                if (dpiScale >= 0.25F && dpiScale <= 5.0F) {
                    SharedPreferencesUtil.putFloat("dpi", dpiScale);
                    BiliTerminal.DPI_FORCE_CHANGE = true;
                }
                Logu.i("dpi", uiScaleInput.getText().toString());
            } catch (NumberFormatException e) {
                Logu.i("dpi", "非法输入已忽略：" + uiScaleInput.getText().toString());
            }
        }

        savePadding();

        if (!density_input.getText().toString().isEmpty()) {
            try {
                int density = Integer.parseInt(density_input.getText().toString());
                if (density == -1) SharedPreferencesUtil.removeValue("density");
                else if (density >= 72) SharedPreferencesUtil.putInt("density", density);
            } catch (Throwable ignored) {
            }
        }

        //暗度夹到 0-100：与上面几个输入项同一套宽容口径，越界不报错只是不保存
        if (bgDimInput != null && !bgDimInput.getText().toString().isEmpty()) {
            try {
                int dim = Integer.parseInt(bgDimInput.getText().toString());
                SharedPreferencesUtil.putInt(BackgroundManager.KEY_DIM, Math.max(0, Math.min(100, dim)));
            } catch (NumberFormatException e) {
                Logu.i("bg_dim", "非法输入已忽略：" + bgDimInput.getText().toString());
            }
        }

        //卡片/胶囊透明度：0 = 当前效果，100 = 完全透明；越界不保存
        if (panelAlphaInput != null && !panelAlphaInput.getText().toString().isEmpty()) {
            try {
                int alpha = Integer.parseInt(panelAlphaInput.getText().toString());
                if (alpha >= 0 && alpha <= 100) {
                    SharedPreferencesUtil.putInt(SharedPreferencesUtil.UI_PANEL_ALPHA, alpha);
                }
            } catch (NumberFormatException e) {
                Logu.i("ui_alpha", "非法输入已忽略：" + panelAlphaInput.getText().toString());
            }
        }

        //表冠灵敏度：允许 0（走默认值），非法/越界输入忽略
        if (rotaryRecyclerInput != null && !rotaryRecyclerInput.getText().toString().isEmpty()) {
            try {
                float v = Float.parseFloat(rotaryRecyclerInput.getText().toString());
                if (v >= 0f && v <= 20f) SharedPreferencesUtil.putFloat("ui_rotatory_recycler", v);
            } catch (NumberFormatException e) {
                Logu.i("rotary", "非法输入已忽略：" + rotaryRecyclerInput.getText().toString());
            }
        }
        if (rotaryScrollInput != null && !rotaryScrollInput.getText().toString().isEmpty()) {
            try {
                float v = Float.parseFloat(rotaryScrollInput.getText().toString());
                if (v >= 0f && v <= 20f) SharedPreferencesUtil.putFloat("ui_rotatory_scroll", v);
            } catch (NumberFormatException e) {
                Logu.i("rotary", "非法输入已忽略：" + rotaryScrollInput.getText().toString());
            }
        }
        //卡片外观三项：与上面同一套宽容口径，越界不保存
        if (cardRadiusInput != null && !cardRadiusInput.getText().toString().isEmpty()) {
            try {
                int radius = Integer.parseInt(cardRadiusInput.getText().toString());
                if (radius >= 0 && radius <= 24) {
                    SharedPreferencesUtil.putInt(SharedPreferencesUtil.UI_CARD_RADIUS, radius);
                }
            } catch (NumberFormatException e) {
                Logu.i("ui_card_radius", "非法输入已忽略：" + cardRadiusInput.getText().toString());
            }
        }
        if (cardStrokeInput != null && !cardStrokeInput.getText().toString().isEmpty()) {
            try {
                int stroke = Integer.parseInt(cardStrokeInput.getText().toString());
                if (stroke >= 0 && stroke <= 100) {
                    SharedPreferencesUtil.putInt(SharedPreferencesUtil.UI_CARD_STROKE, stroke);
                }
            } catch (NumberFormatException e) {
                Logu.i("ui_card_stroke", "非法输入已忽略：" + cardStrokeInput.getText().toString());
            }
        }
        if (animScaleInput != null && !animScaleInput.getText().toString().isEmpty()) {
            try {
                int scale = Integer.parseInt(animScaleInput.getText().toString());
                if (scale >= 50 && scale <= 150) {
                    SharedPreferencesUtil.putInt(SharedPreferencesUtil.UI_ANIM_SCALE, scale);
                }
            } catch (NumberFormatException e) {
                Logu.i("ui_anim_scale", "非法输入已忽略：" + animScaleInput.getText().toString());
            }
        }
    }

    /** 刷新背景设置的状态文案：让用户能区分"没启用"和"启用了但还没选图" */
    private void updateBgFit() {
        TextView bgFitButton = findViewById(R.id.btn_bg_fit);
        if (bgFitButton == null) return;
        String[] options = getResources().getStringArray(R.array.wallpaper_fit_options);
        bgFitButton.setText(getString(R.string.wallpaper_fit_current, options[BackgroundManager.getFit().id]));
        View decor = getWindow().getDecorView();
        if (decor instanceof android.view.ViewGroup)
            BackgroundManager.refreshFit((android.view.ViewGroup) decor);
    }

    private void updateBgImageState() {
        if (bgImageState == null) return;
        String text = BackgroundManager.describeState(this);
        //配色来源要说清楚：只有「没手选过主题色」时图主色才会接管，否则仍以手选值为准
        if (ThemeManager.isSeedFromBackground()) {
            text += "\n主题配色取自图主色 #"
                    + String.format("%06X", ThemeManager.getEffectiveSeed() & 0xFFFFFF);
        }
        bgImageState.setText(text);
    }

    @Override
    protected void onDestroy() {
        if (uiScaleInput != null) save();
        super.onDestroy();
    }
}