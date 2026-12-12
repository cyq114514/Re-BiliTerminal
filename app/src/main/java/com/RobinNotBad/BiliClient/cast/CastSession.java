package com.RobinNotBad.BiliClient.cast;

import android.os.Handler;
import android.os.Looper;

import com.RobinNotBad.BiliClient.util.Logu;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.TimeUnit;

/**
 * 投屏会话：全局唯一，页面都只是它的视图。
 *
 * <p><b>为什么是单例</b>：遥控器页可以随时退出，但电视上的播放要继续。
 * 会话不持有 Activity 引用，只持有设备与 SOAP 客户端，所以退出页面、返回桌面都不影响投屏。
 *
 * <p><b>轮询只在有人看的时候跑</b>：{@link #addListener} 时启动 1 秒一次的位置轮询，
 * 监听器全部移除后停止。胶囊只需要知道"在不在投屏"，不需要每秒拉一次电视状态。
 */
public final class CastSession {

    private static final String TAG = "cast-session";

    public enum State {IDLE, CONNECTING, PLAYING, PAUSED, ERROR}

    public interface Listener {
        void onUpdate(State state, long positionMs, long durationMs, String error);
    }

    public interface ResultCallback {
        void onSuccess();

        void onError(String message);
    }

    private static final CastSession INSTANCE = new CastSession();

    public static CastSession get() {
        return INSTANCE;
    }

    private final Handler main = new Handler(Looper.getMainLooper());
    private final ScheduledExecutorService worker = Executors.newSingleThreadScheduledExecutor(new ThreadFactory() {
        @Override
        public Thread newThread(Runnable runnable) {
            Thread thread = new Thread(runnable, "cast-session");
            thread.setDaemon(true);
            return thread;
        }
    });
    private final List<Listener> listeners = new CopyOnWriteArrayList<>();

    private volatile DlnaDevice device;
    private volatile DlnaControl control;
    private volatile State state = State.IDLE;
    private volatile String title = "";
    private volatile String lastError = "";
    private volatile long positionMs = 0;
    private volatile long durationMs = 0;

    private ScheduledFuture<?> pollTask;
    private int pollFailures = 0;
    private int pollTick = 0;

    private CastSession() {
    }

    /**
     * 是否处于"有效的投屏会话"。
     *
     * <p>ERROR 不算：断线后胶囊要消失、本地进度也不必继续压制；
     * 会话对象还留着，遥控器页仍能展示错误并接上重试/停止。
     */
    public boolean isCasting() {
        State current = state;
        return device != null
                && (current == State.CONNECTING || current == State.PLAYING || current == State.PAUSED);
    }

    public State getState() {
        return state;
    }

    public String getDeviceName() {
        DlnaDevice current = device;
        return current == null ? "" : current.displayName();
    }

    public String getTitle() {
        return title;
    }

    public long getPositionMs() {
        return positionMs;
    }

    public long getDurationMs() {
        return durationMs;
    }

    public String getLastError() {
        return lastError;
    }

    public void addListener(Listener listener) {
        if (listener == null || listeners.contains(listener)) return;
        listeners.add(listener);
        if (isCasting()) startPolling();
        main.post(() -> listener.onUpdate(state, positionMs, durationMs, lastError));
    }

    public void removeListener(Listener listener) {
        if (listener == null) return;
        listeners.remove(listener);
        if (listeners.isEmpty()) stopPolling();
    }

    /**
     * 开始投屏：设置片源 → 有进度就跳转 → 播放。
     *
     * @param startMs 从手机当前进度接着放（&lt; 3 秒时从头放，避免个别电视对 0 秒 seek 报错）
     */
    public void start(DlnaDevice target, String url, String videoTitle,
                      long videoDurationMs, long startMs, ResultCallback callback) {
        if (target == null || url == null || url.isEmpty()) {
            callback.onError("片源为空");
            return;
        }
        device = target;
        control = new DlnaControl(target);
        title = videoTitle == null ? "" : videoTitle;
        durationMs = Math.max(0, videoDurationMs);
        positionMs = Math.max(0, startMs);
        lastError = "";
        state = State.CONNECTING;
        notifyListeners();
        Logu.v(TAG, "开始投屏 → " + target.displayName());

        worker.execute(() -> {
            try {
                control.setAvTransportUri(url, title, "video/mp4");
                if (startMs > 3000) {
                    try {
                        control.seek(startMs);
                    } catch (Exception seekError) {
                        // 部分设备必须等片源加载完才能 seek；失败不致命，从头发也算可用
                        Logu.w(TAG, "起播跳转失败：" + seekError);
                    }
                }
                control.play();
                state = State.PLAYING;
                notifyListeners();
                main.post(callback::onSuccess);
                startPolling();
            } catch (Throwable t) {
                //起播就失败等于没有会话：清掉设备再报错，避免胶囊误显示"投屏中"、本地进度被一直压制
                String message = friendlyError(t);
                Logu.e(TAG, "投屏失败：" + t);
                reset();
                main.post(() -> callback.onError(message));
            }
        });
    }

    public void pause(ResultCallback callback) {
        runControl(callback, current -> {
            current.pause();
            state = State.PAUSED;
            notifyListeners();
        });
    }

    public void resume(ResultCallback callback) {
        runControl(callback, current -> {
            current.play();
            state = State.PLAYING;
            notifyListeners();
        });
    }

    public void seekTo(long targetMs, ResultCallback callback) {
        runControl(callback, current -> {
            current.seek(Math.max(0, targetMs));
            positionMs = Math.max(0, targetMs);
            notifyListeners();
        });
    }

    public void setVolume(int percent, ResultCallback callback) {
        runControl(callback, current -> current.setVolume(percent));
    }

    /** 结束投屏：电视端 Stop，本地状态清零。投屏页会收到 IDLE 后自行关闭。 */
    public void stop(ResultCallback callback) {
        final DlnaControl current = control;
        if (current == null) {
            reset();
            if (callback != null) callback.onSuccess();
            return;
        }
        worker.execute(() -> {
            try {
                current.stop();
            } catch (Throwable t) {
                Logu.w(TAG, "停止投屏失败（设备可能已断开）：" + t);
            }
            reset();
            if (callback != null) main.post(callback::onSuccess);
        });
    }

    private void runControl(ResultCallback callback, ControlAction action) {
        final DlnaControl current = control;
        if (current == null || !isCasting()) {
            if (callback != null) callback.onError("当前没有投屏会话");
            return;
        }
        worker.execute(() -> {
            try {
                action.run(current);
                if (callback != null) main.post(callback::onSuccess);
            } catch (Throwable t) {
                String message = friendlyError(t);
                lastError = message;
                if (callback != null) main.post(() -> callback.onError(message));
                Logu.w(TAG, "投屏控制失败：" + t);
            }
        });
    }

    private interface ControlAction {
        void run(DlnaControl current) throws Exception;
    }

    private void reset() {
        stopPolling();
        device = null;
        control = null;
        state = State.IDLE;
        title = "";
        positionMs = 0;
        durationMs = 0;
        pollFailures = 0;
        notifyListeners();
    }

    private synchronized void startPolling() {
        if (pollTask != null || !isCasting()) return;
        pollTick = 0;
        pollTask = worker.scheduleWithFixedDelay(this::pollOnce, 600, 1000, TimeUnit.MILLISECONDS);
    }

    private synchronized void stopPolling() {
        if (pollTask != null) {
            pollTask.cancel(false);
            pollTask = null;
        }
    }

    private void pollOnce() {
        DlnaControl current = control;
        if (current == null || !isCasting()) {
            stopPolling();
            return;
        }
        try {
            DlnaControl.Position position = current.position();
            if (position.durationMs > 0) durationMs = position.durationMs;
            positionMs = position.positionMs;
            pollFailures = 0;
            // 每 5 秒核对一次播放状态：用户在电视遥控器上按了暂停也能同步回来
            if (++pollTick % 5 == 0) {
                String transportState = current.transportState();
                if ("PAUSED_PLAYBACK".equals(transportState) || "PAUSED".equals(transportState)) {
                    state = State.PAUSED;
                } else if ("PLAYING".equals(transportState)) {
                    state = State.PLAYING;
                } else if ("STOPPED".equals(transportState) || "NO_MEDIA_PRESENT".equals(transportState)) {
                    //电视端自己停了：保留会话和最后位置，让用户看到"已暂停"并手动决定
                    state = State.PAUSED;
                }
            }
            notifyListeners();
        } catch (Throwable t) {
            //起播阶段电视可能还没准备好，这一段的失败不计入断线判定
            if (state == State.CONNECTING) return;
            if (++pollFailures >= 4) {
                state = State.ERROR;
                lastError = "与电视的连接已断开";
                stopPolling();
                notifyListeners();
                Logu.w(TAG, "轮询连续失败，判定断开：" + t);
            }
        }
    }

    private void notifyListeners() {
        if (listeners.isEmpty()) return;
        final State snapshotState = state;
        final long snapshotPosition = positionMs;
        final long snapshotDuration = durationMs;
        final String snapshotError = lastError;
        main.post(() -> {
            for (Listener listener : listeners) {
                try {
                    listener.onUpdate(snapshotState, snapshotPosition, snapshotDuration, snapshotError);
                } catch (Throwable ignored) {
                }
            }
        });
    }

    private static String friendlyError(Throwable t) {
        String message = t.getMessage();
        if (message == null || message.isEmpty()) message = t.getClass().getSimpleName();
        return "电视没有响应：" + message;
    }
}
