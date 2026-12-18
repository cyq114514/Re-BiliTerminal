package com.RobinNotBad.BiliClient.activity.player;

import android.content.res.ColorStateList;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.widget.SeekBar;
import android.widget.TextView;

import androidx.annotation.Nullable;

import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.activity.base.BaseActivity;
import com.RobinNotBad.BiliClient.service.AudioPlayerService;
import com.RobinNotBad.BiliClient.ui.theme.ThemeManager;
import com.RobinNotBad.BiliClient.ui.widget.ReChip;
import com.RobinNotBad.BiliClient.util.MsgUtil;
import com.RobinNotBad.BiliClient.util.audio.AudioEffectPrefs;
import com.RobinNotBad.BiliClient.util.audio.AudioEqPolicy;
import com.RobinNotBad.BiliClient.util.audio.AudioEqPreset;
import com.RobinNotBad.BiliClient.util.audio.AudioLoudnessPolicy;
import com.google.android.material.switchmaterial.SwitchMaterial;

/**
 * 收藏夹听歌音效页：均衡器总开关 / 常用预设 / 自定义五段增益 / 响度增强 / 恢复默认。
 *
 * <p>设计取舍：
 * <ul>
 *   <li>只做「预设 + 5 段滑块 + 三档响度」的紧凑表单，不做桌面式曲线编辑器；</li>
 *   <li>圆屏/方屏共用同一布局：RotaryScrollView 支持表冠滚动，内容纵向排列触摸目标充足；</li>
 *   <li>每次变更立刻持久化并调用 {@link AudioPlayerService#refreshAudioEffects()} 热应用；
 *       切歌/重建播放器时服务按同一偏好恢复；</li>
 *   <li>不改变 Audio Focus / 软件音量增益 / 音视频并行播放设计；</li>
 *   <li>设备不支持系统 Equalizer/LoudnessEnhancer 时控制器静默降级，本页显示状态并提示，不崩溃。</li>
 * </ul>
 */
public class AudioEffectActivity extends BaseActivity {

    private static final AudioEqPreset[] PRESETS = {
            AudioEqPreset.ORIGINAL,
            AudioEqPreset.BASS_BOOST,
            AudioEqPreset.VOCAL_CLEAR,
            AudioEqPreset.NIGHT_SOFT,
            AudioEqPreset.CUSTOM
    };

    private SwitchMaterial switchEq;
    private ReChip[] presetChips;
    private SeekBar[] bandSeek;
    private TextView[] bandValue;
    private View customBands;
    private ReChip[] boostChips;
    private TextView effectStatus;

    private final int[] pendingBands = new int[AudioEqPolicy.BAND_COUNT];
    private final Handler handler = new Handler(Looper.getMainLooper());
    private boolean binding = false;
    private boolean warnedUnsupported = false;

    private final Runnable statusRunnable = this::updateEffectStatus;

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_audio_effect);
        findViewById(R.id.top).setOnClickListener(v -> finish());

        switchEq = findViewById(R.id.switchEq);
        presetChips = new ReChip[]{
                findViewById(R.id.chipPresetOriginal),
                findViewById(R.id.chipPresetBass),
                findViewById(R.id.chipPresetVocal),
                findViewById(R.id.chipPresetNight),
                findViewById(R.id.chipPresetCustom)
        };
        bandSeek = new SeekBar[]{
                findViewById(R.id.band0Seek),
                findViewById(R.id.band1Seek),
                findViewById(R.id.band2Seek),
                findViewById(R.id.band3Seek),
                findViewById(R.id.band4Seek)
        };
        bandValue = new TextView[]{
                findViewById(R.id.band0Value),
                findViewById(R.id.band1Value),
                findViewById(R.id.band2Value),
                findViewById(R.id.band3Value),
                findViewById(R.id.band4Value)
        };
        customBands = findViewById(R.id.customBands);
        boostChips = new ReChip[]{
                findViewById(R.id.chipBoost100),
                findViewById(R.id.chipBoost125),
                findViewById(R.id.chipBoost150)
        };
        effectStatus = findViewById(R.id.effectStatus);

        for (ReChip chip : presetChips) {
            if (chip != null) chip.setToggleOnClick(false);
        }
        for (ReChip chip : boostChips) {
            if (chip != null) chip.setToggleOnClick(false);
        }
        tintSeekBars();

        if (switchEq != null) {
            switchEq.setOnCheckedChangeListener((button, checked) -> {
                if (binding) return;
                AudioEffectPrefs.setEqEnabled(checked);
                updateControlsEnabled();
                applyChanged();
            });
        }
        for (int i = 0; i < presetChips.length; i++) {
            final int index = i;
            if (presetChips[i] != null) {
                presetChips[i].setOnClickListener(v -> onPresetClicked(PRESETS[index]));
            }
        }
        for (int i = 0; i < bandSeek.length; i++) {
            final int index = i;
            if (bandSeek[i] == null) continue;
            bandSeek[i].setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
                @Override
                public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                    if (!fromUser) return;
                    int value = AudioEqPolicy.clampPercent(progress - 100);
                    pendingBands[index] = value;
                    updateBandLabel(index, value);
                }

                @Override
                public void onStartTrackingTouch(SeekBar seekBar) {
                }

                @Override
                public void onStopTrackingTouch(SeekBar seekBar) {
                    AudioEffectPrefs.setCustomBands(pendingBands);
                    if (AudioEffectPrefs.getPreset() != AudioEqPreset.CUSTOM) {
                        AudioEffectPrefs.setPreset(AudioEqPreset.CUSTOM);
                        syncPresetChips(AudioEffectPrefs.getPreset());
                    }
                    applyChanged();
                }
            });
        }
        for (int i = 0; i < boostChips.length; i++) {
            final int percent = AudioLoudnessPolicy.PRESET_PERCENTS[i];
            if (boostChips[i] != null) {
                boostChips[i].setOnClickListener(v -> onBoostClicked(percent));
            }
        }
        View reset = findViewById(R.id.btnResetEffects);
        if (reset != null) {
            reset.setOnClickListener(v -> {
                AudioEffectPrefs.resetDefaults();
                bindUiFromPrefs();
                applyChanged();
                MsgUtil.showMsg(getString(R.string.audio_effect_reset_done));
            });
        }
        View scroll = findViewById(R.id.effectScroll);
        if (scroll != null) scroll.requestFocus();

        bindUiFromPrefs();
    }

    private void tintSeekBars() {
        //progressTintList 是 API 21+ 接口；以下保持系统默认渲染（与 AudioPlayerActivity 同口径）
        if (Build.VERSION.SDK_INT < 21) return;
        ColorStateList primary = ColorStateList.valueOf(ThemeManager.getPrimary());
        for (SeekBar bar : bandSeek) {
            if (bar == null) continue;
            try {
                bar.setProgressTintList(primary);
                bar.setThumbTintList(primary);
            } catch (Throwable ignored) {
            }
        }
    }

    private void onPresetClicked(AudioEqPreset preset) {
        if (!AudioEffectPrefs.isEqEnabled()) {
            //开关未开时点预设：顺手打开，减少一步操作
            AudioEffectPrefs.setEqEnabled(true);
            if (switchEq != null) {
                binding = true;
                switchEq.setChecked(true);
                binding = false;
            }
        }
        AudioEffectPrefs.setPreset(preset);
        syncPresetChips(preset);
        updateControlsEnabled();
        applyChanged();
    }

    private void onBoostClicked(int percent) {
        int saved = AudioEffectPrefs.setLoudnessBoostPercent(percent);
        syncBoostChips(saved);
        applyChanged();
    }

    private void applyChanged() {
        warnedUnsupported = false;
        AudioPlayerService.refreshAudioEffects();
        handler.removeCallbacks(statusRunnable);
        handler.postDelayed(statusRunnable, 220);
    }

    private void bindUiFromPrefs() {
        binding = true;
        boolean enabled = AudioEffectPrefs.isEqEnabled();
        if (switchEq != null) switchEq.setChecked(enabled);
        AudioEqPreset preset = AudioEffectPrefs.getPreset();
        syncPresetChips(preset);
        int[] bands = AudioEffectPrefs.getCustomBands();
        System.arraycopy(bands, 0, pendingBands, 0, Math.min(bands.length, pendingBands.length));
        for (int i = 0; i < bandSeek.length; i++) {
            if (bandSeek[i] != null) bandSeek[i].setProgress(pendingBands[i] + 100);
            updateBandLabel(i, pendingBands[i]);
        }
        syncBoostChips(AudioEffectPrefs.getLoudnessBoostPercent());
        binding = false;
        updateControlsEnabled();
        updateEffectStatus();
    }

    private void syncPresetChips(AudioEqPreset preset) {
        for (int i = 0; i < presetChips.length; i++) {
            if (presetChips[i] != null) presetChips[i].setChecked(PRESETS[i] == preset, false);
        }
        if (customBands != null) {
            customBands.setVisibility(preset == AudioEqPreset.CUSTOM ? View.VISIBLE : View.GONE);
        }
    }

    private void syncBoostChips(int percent) {
        for (int i = 0; i < boostChips.length; i++) {
            if (boostChips[i] != null) {
                boostChips[i].setChecked(AudioLoudnessPolicy.PRESET_PERCENTS[i] == percent, false);
            }
        }
    }

    private void updateBandLabel(int index, int value) {
        if (index < 0 || index >= bandValue.length || bandValue[index] == null) return;
        bandValue[index].setText(value > 0 ? "+" + value : String.valueOf(value));
    }

    private void updateControlsEnabled() {
        boolean enabled = AudioEffectPrefs.isEqEnabled();
        float alpha = enabled ? 1f : 0.45f;
        for (ReChip chip : presetChips) {
            if (chip == null) continue;
            chip.setEnabled(enabled);
            chip.setAlpha(alpha);
        }
        if (customBands != null) {
            customBands.setAlpha(alpha);
            for (SeekBar bar : bandSeek) {
                if (bar != null) bar.setEnabled(enabled);
            }
        }
    }

    private void updateEffectStatus() {
        if (effectStatus == null || isFinishing() || isDestroyed()) return;
        boolean eqActive = AudioEffectPrefs.isEqEnabled()
                && AudioEffectPrefs.getPreset() != AudioEqPreset.ORIGINAL;
        boolean boostActive = AudioEffectPrefs.getLoudnessBoostPercent() > AudioLoudnessPolicy.BASE_PERCENT;
        if (!eqActive && !boostActive) {
            effectStatus.setText(R.string.audio_effect_status_idle);
            return;
        }
        StringBuilder sb = new StringBuilder();
        boolean unavailable = false;
        if (eqActive) {
            int state = AudioPlayerService.getEqSupportState();
            if (state == AudioPlayerService.SUPPORT_UNAVAILABLE) {
                sb.append(getString(R.string.audio_effect_status_eq_unavailable));
                unavailable = true;
            } else if (state == AudioPlayerService.SUPPORT_OK) {
                sb.append(getString(R.string.audio_effect_status_eq_ok));
            } else if (!AudioPlayerService.isRunning()) {
                sb.append(getString(R.string.audio_effect_status_unknown));
            }
        }
        if (boostActive) {
            int state = AudioPlayerService.getLoudnessSupportState();
            String line = null;
            if (state == AudioPlayerService.SUPPORT_UNAVAILABLE) {
                line = getString(R.string.audio_effect_status_boost_unavailable);
                unavailable = true;
            } else if (state == AudioPlayerService.SUPPORT_OK) {
                line = getString(R.string.audio_effect_status_boost_ok);
            } else if (!AudioPlayerService.isRunning()) {
                line = getString(R.string.audio_effect_status_unknown);
            }
            if (line != null) {
                if (sb.length() > 0) sb.append(" · ");
                sb.append(line);
            }
        }
        if (sb.length() == 0) sb.append(getString(R.string.audio_effect_status_unknown));
        effectStatus.setText(sb.toString());
        if (unavailable && !warnedUnsupported) {
            warnedUnsupported = true;
            MsgUtil.showMsg(getString(R.string.audio_effect_unsupported_toast));
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        bindUiFromPrefs();
    }

    @Override
    protected void onDestroy() {
        handler.removeCallbacks(statusRunnable);
        super.onDestroy();
    }
}