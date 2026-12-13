package com.RobinNotBad.BiliClient.activity.cast;

import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageButton;
import android.widget.SeekBar;
import android.widget.TextView;

import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.activity.base.BaseActivity;
import com.RobinNotBad.BiliClient.cast.CastSession;
import com.RobinNotBad.BiliClient.ui.theme.ThemeManager;
import com.RobinNotBad.BiliClient.util.MsgUtil;

import java.util.Locale;

/**
 * 投屏遥控器。
 *
 * <p>只做电视端的遥控：播放/暂停、±10 秒、拖进度、停止。
 * <b>退出本页不会结束投屏</b>——会话在 {@link CastSession} 里，胶囊还在，
 * 想回来随时点胶囊。只有点"停止投屏"才会让电视停下来。
 */
public class CastRemoteActivity extends BaseActivity implements CastSession.Listener, ThemeManager.OnThemeChangedListener {

    private TextView stateText, titleText, deviceText, timeText;
    private SeekBar seekBar;
    private ImageButton playButton;

    private boolean userSeeking = false;
    /** 初值 false：首次回调若已在播放，会切到暂停图标，不会停在"播放"图标上 */
    private boolean lastPlaying = false;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_cast_remote);
        setPageName(getString(R.string.pagename_cast_remote));

        if (screenProfile.specialPagesRound) {
            View content = findViewById(R.id.cast_remote_content);
            int x = Math.max(0, screenProfile.contentInsetH - (screenProfile.widthPx - window_width) / 2);
            int y = Math.max(0, screenProfile.contentInsetV - (screenProfile.heightPx - window_height) / 2);
            // 让滚动窗口本身落在安全区内，滚动后首尾按钮也不会贴到圆弧外。
            content.setPadding(0, 0, 0, 0);
            View viewport = (View) content.getParent();
            ViewGroup.MarginLayoutParams margins = (ViewGroup.MarginLayoutParams) viewport.getLayoutParams();
            margins.setMargins(x, y, x, y);
            viewport.setLayoutParams(margins);
            View topbar = findViewById(R.id.top);
            topbar.addOnLayoutChangeListener((v, l, t, r, b, oldL, oldT, oldR, oldB) -> v.post(() -> {
                // The title already takes up part of the top safe inset; don't add it twice.
                int remainingTop = Math.max(0, y - v.getHeight());
                if (margins.topMargin != remainingTop) {
                    margins.topMargin = remainingTop;
                    viewport.setLayoutParams(margins);
                }
            }));
        }

        stateText = findViewById(R.id.cast_remote_state);
        titleText = findViewById(R.id.cast_remote_title);
        deviceText = findViewById(R.id.cast_remote_device);
        timeText = findViewById(R.id.cast_remote_time);
        seekBar = findViewById(R.id.cast_remote_seek);
        playButton = findViewById(R.id.cast_remote_play);

        CastSession session = CastSession.get();
        titleText.setText(session.getTitle());
        deviceText.setText(session.getDeviceName());
        if (!session.isCasting()) {
            MsgUtil.showMsg("当前没有投屏");
            finish();
            return;
        }

        playButton.setOnClickListener(view -> {
            CastSession current = CastSession.get();
            if (current.getState() == CastSession.State.PLAYING) {
                current.pause(null);
            } else {
                current.resume(null);
            }
        });

        findViewById(R.id.cast_remote_back10).setOnClickListener(view -> seekBy(-10000));
        findViewById(R.id.cast_remote_forward10).setOnClickListener(view -> seekBy(10000));
        findViewById(R.id.cast_remote_stop).setOnClickListener(view -> {
            CastSession.get().stop(null);
            MsgUtil.showMsg("已停止投屏");
            finish();
        });

        seekBar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar bar, int progress, boolean fromUser) {
                if (!fromUser) return;
                long duration = CastSession.get().getDurationMs();
                if (duration > 0) timeText.setText(formatMs(duration * progress / 1000) + " / " + formatMs(duration));
            }

            @Override
            public void onStartTrackingTouch(SeekBar bar) {
                userSeeking = true;
            }

            @Override
            public void onStopTrackingTouch(SeekBar bar) {
                userSeeking = false;
                long duration = CastSession.get().getDurationMs();
                if (duration > 0) CastSession.get().seekTo(duration * bar.getProgress() / 1000, null);
            }
        });
    }

    private void seekBy(long deltaMs) {
        CastSession session = CastSession.get();
        long target = session.getPositionMs() + deltaMs;
        if (target < 0) target = 0;
        long duration = session.getDurationMs();
        if (duration > 0 && target > duration) target = duration;
        session.seekTo(target, null);
    }

    @Override
    protected void onStart() {
        super.onStart();
        ThemeManager.addListener(this);
        onThemeChanged();
        CastSession.get().addListener(this);
    }

    @Override
    public void onThemeChanged() {
        GradientDrawable circle = new GradientDrawable();
        circle.setShape(GradientDrawable.OVAL);
        circle.setColor(ThemeManager.getPrimary());
        playButton.setBackground(circle);
        playButton.setColorFilter(ThemeManager.getOnPrimaryText());
    }

    @Override
    protected void onStop() {
        ThemeManager.removeListener(this);
        CastSession.get().removeListener(this);
        super.onStop();
    }

    @Override
    public void onUpdate(CastSession.State state, long positionMs, long durationMs, String error) {
        if (isFinishing()) return;
        if (state == CastSession.State.IDLE) {
            // 投屏已在别处停止（例如电视端断开）
            finish();
            return;
        }

        if (titleText.getText().length() == 0) titleText.setText(CastSession.get().getTitle());
        deviceText.setText(CastSession.get().getDeviceName());

        switch (state) {
            case CONNECTING:
                stateText.setText("正在连接电视…");
                break;
            case PLAYING:
                stateText.setText("正在电视上播放");
                break;
            case PAUSED:
                stateText.setText("已暂停");
                break;
            case ERROR:
                stateText.setText(error == null || error.isEmpty() ? "与电视的连接已断开" : error);
                break;
            default:
                break;
        }

        boolean playing = state == CastSession.State.PLAYING || state == CastSession.State.CONNECTING;
        if (playing != lastPlaying) {
            lastPlaying = playing;
            playButton.setImageResource(playing ? R.drawable.player_icon_pause : R.drawable.player_icon_play);
        }

        if (durationMs > 0) {
            seekBar.setEnabled(true);
            if (!userSeeking) {
                int progress = (int) Math.max(0, Math.min(1000, positionMs * 1000 / durationMs));
                seekBar.setProgress(progress);
                timeText.setText(formatMs(positionMs) + " / " + formatMs(durationMs));
            }
        } else {
            seekBar.setEnabled(false);
            timeText.setText(formatMs(positionMs) + " / --:--");
        }
    }

    private static String formatMs(long ms) {
        long totalSeconds = Math.max(0, ms) / 1000;
        long hours = totalSeconds / 3600;
        long minutes = (totalSeconds % 3600) / 60;
        long seconds = totalSeconds % 60;
        if (hours > 0) return String.format(Locale.US, "%d:%02d:%02d", hours, minutes, seconds);
        return String.format(Locale.US, "%02d:%02d", minutes, seconds);
    }
}
