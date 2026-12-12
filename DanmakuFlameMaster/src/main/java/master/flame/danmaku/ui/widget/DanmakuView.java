/*
 * Copyright (C) 2013 Chen Hui <calmer91@gmail.com>
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package master.flame.danmaku.ui.widget;

import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.os.Build;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Looper;
import android.util.AttributeSet;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;

import java.util.ArrayList;
import java.util.LinkedList;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import master.flame.danmaku.controller.DrawHandler;
import master.flame.danmaku.controller.DrawHandler.Callback;
import master.flame.danmaku.controller.DrawHelper;
import master.flame.danmaku.controller.IDanmakuView;
import master.flame.danmaku.controller.IDanmakuViewController;
import master.flame.danmaku.danmaku.model.BaseDanmaku;
import master.flame.danmaku.danmaku.model.DanmakuTimer;
import master.flame.danmaku.danmaku.model.IDanmakus;
import master.flame.danmaku.danmaku.model.android.DanmakuContext;
import master.flame.danmaku.danmaku.parser.BaseDanmakuParser;
import master.flame.danmaku.danmaku.renderer.IRenderer.RenderingState;
import master.flame.danmaku.danmaku.util.SystemClock;

public class DanmakuView extends View implements IDanmakuView, IDanmakuViewController {

    public static final String TAG = "DanmakuView";

    private Callback mCallback;

    private HandlerThread mHandlerThread;

    public volatile DrawHandler handler;

    // 生命周期操作只在主线程编排；渲染线程用会话令牌识别被替换的 View。
    private static final Handler LIFECYCLE = new Handler(Looper.getMainLooper());
    private static final ArrayList<HandlerThread> RETIRING_THREADS = new ArrayList<>();
    private static int retiringMainHandlers;
    private static final ExecutorService PARSER_CLEANUP = Executors.newSingleThreadExecutor(task -> {
        Thread thread = new Thread(task, "DFM Deferred Parser Cleanup");
        thread.setDaemon(true);
        return thread;
    });
    private volatile RenderSession renderSession;
    private boolean playbackReleased;
    private BaseDanmakuParser deferredParser;
    private DanmakuContext deferredConfig;
    private Long deferredStart;
    private static final long RETIREMENT_TIMEOUT_MS = 6000L;
    private long deferredDeadline;
    private boolean requiresFreshPrepare;
    private final Runnable retryPrepare = this::prepareDeferred;

    private boolean isSurfaceCreated;

    private boolean mEnableDanmakuDrwaingCache = true;

    private OnDanmakuClickListener mOnDanmakuClickListener;

    private DanmakuTouchHelper mTouchHelper;

    private boolean mShowFps;

    private boolean mDanmakuVisible = true;

    protected int mDrawingThreadType = THREAD_TYPE_NORMAL_PRIORITY;

    private final Object mDrawMonitor = new Object();

    private boolean mDrawFinished = false;

    private boolean mRequestRender = false;

    private long mUiThreadId;

    public DanmakuView(Context context) {
        super(context);
        init();
    }

    private void init() {
        mUiThreadId = Thread.currentThread().getId();
        setBackgroundColor(Color.TRANSPARENT);
        setDrawingCacheBackgroundColor(Color.TRANSPARENT);
        DrawHelper.useDrawColorToClearCanvas(true, false);
        mTouchHelper = DanmakuTouchHelper.instance(this);
    }

    public DanmakuView(Context context, AttributeSet attrs) {
        super(context, attrs);
        init();
    }

    public DanmakuView(Context context, AttributeSet attrs, int defStyle) {
        super(context, attrs, defStyle);
        init();
    }

    public void addDanmaku(BaseDanmaku item) {
        if (handler != null) {
            handler.addDanmaku(item);
        }
    }

    @Override
    public void invalidateDanmaku(BaseDanmaku item, boolean remeasure) {
        if (handler != null) {
            handler.invalidateDanmaku(item, remeasure);
        }
    }

    @Override
    public void removeAllDanmakus(boolean isClearDanmakusOnScreen) {
        if (handler != null) {
            handler.removeAllDanmakus(isClearDanmakusOnScreen);
        }
    }

    @Override
    public void removeAllLiveDanmakus() {
        if (handler != null) {
            handler.removeAllLiveDanmakus();
        }
    }

    @Override
    public IDanmakus getCurrentVisibleDanmakus() {
        if (handler != null) {
            return handler.getCurrentVisibleDanmakus();
        }

        return null;
    }

    public void setCallback(Callback callback) {
        mCallback = callback;
        DrawHandler current = handler;
        final RenderSession owner = renderSession;
        if (current == null || owner == null) return;
        current.setCallback(callback == null ? null : new Callback() {
            @Override public void prepared() { if (owner.isCurrent()) callback.prepared(); }
            @Override public void updateTimer(DanmakuTimer timer) {
                if (owner.isCurrent()) callback.updateTimer(timer);
            }
            @Override public void danmakuShown(BaseDanmaku danmaku) {
                if (owner.isCurrent()) callback.danmakuShown(danmaku);
            }
            @Override public void drawingFinished() { if (owner.isCurrent()) callback.drawingFinished(); }
        });
    }

    public DrawHandler getHandler() {
        return handler;
    }

    @Override
    public void release() {
        resetForPlayback();
    }

    /** 切分 P / 互动跳转仍复用这块 View；等旧绘制器退出再准备新的。 */
    public void resetForPlayback() {
        stopDraw();
        mOnDanmakuClickListener = null;
        mCallback = null;
        if (mDrawTimes != null) mDrawTimes.clear();
    }

    /** 播放页销毁：立即撤销延后的装载，不允许回调重新启动这个 View。 */
    public void releaseForPlaybackEnd() {
        playbackReleased = true;
        resetForPlayback();
    }

    @Override
    public void stop() {
        stopDraw();
    }

    private void stopDraw() {
        LIFECYCLE.removeCallbacks(retryPrepare);
        discardDeferredParser();
        deferredStart = null;
        DrawHandler old = handler;
        HandlerThread oldThread = mHandlerThread;
        renderSession = null;
        handler = null;
        mHandlerThread = null;
        unlockCanvasAndPost();
        postInvalidateCompat(); // 擦除上一集最终一帧，不让旧回调再触碰新一集
        if (old == null) return;
        if (oldThread != null) {
            // 只登记，绝不在 UI 上 join。等待正常 QUIT 完成（含 DFM 内部 update/cache 清理）。
            // 不能在超时后抢先启动下一引擎：API 19–22 的 NativeBitmapFactory 是进程共享的。
            RETIRING_THREADS.add(oldThread);
            old.quit();
        } else {
            retiringMainHandlers++;
            old.quit();
            // QUIT 只清理它自己的 handler 的队列；本生命周期 handler 不受影响。
            LIFECYCLE.post(() -> retiringMainHandlers--);
        }
    }

    private static boolean isRetiring() {
        for (int i = RETIRING_THREADS.size() - 1; i >= 0; i--) {
            if (!RETIRING_THREADS.get(i).isAlive()) RETIRING_THREADS.remove(i);
        }
        return retiringMainHandlers != 0 || !RETIRING_THREADS.isEmpty();
    }

    private void discardDeferredParser() {
        final BaseDanmakuParser discarded = deferredParser;
        deferredParser = null;
        deferredConfig = null;
        releaseUnusedParser(discarded);
    }

    private static void releaseUnusedParser(BaseDanmakuParser parser) {
        if (parser == null) return;
        PARSER_CLEANUP.execute(() -> {
            try {
                parser.release();
            } catch (Exception e) {
                android.util.Log.w(TAG, "释放未启用的弹幕解析器失败", e);
            }
        });
    }

    private void prepareDeferred() {
        LIFECYCLE.removeCallbacks(retryPrepare);
        if (playbackReleased || deferredParser == null) return;
        if (isRetiring()) {
            long left = deferredDeadline - SystemClock.uptimeMillis();
            if (left <= 0) {
                // 旧 DFM 引擎的缓存是进程共享的，不能强行并行重启。
                // 停止轮询和等待中的解析器；视频本身继续播放。以后显式 prepare 可重试。
                requiresFreshPrepare = true;
                deferredStart = null;
                discardDeferredParser();
                android.util.Log.w(TAG, "旧弹幕引擎释放超时；本次跳过弹幕，不中断视频");
                return;
            }
            LIFECYCLE.postDelayed(retryPrepare, Math.min(left, left > RETIREMENT_TIMEOUT_MS - 1000 ? 50 : 250));
            return;
        }
        BaseDanmakuParser parser = deferredParser;
        DanmakuContext config = deferredConfig;
        Long startAt = deferredStart;
        deferredParser = null;
        deferredConfig = null;
        deferredStart = null;
        prepareNow(parser, config);
        if (startAt != null) start(startAt);
    }

    protected Looper getLooper(int type) {
        if (mHandlerThread != null) {
            mHandlerThread.quit();
            mHandlerThread = null;
        }

        int priority;
        switch (type) {
            case THREAD_TYPE_MAIN_THREAD:
                return Looper.getMainLooper();
            case THREAD_TYPE_HIGH_PRIORITY:
                priority = android.os.Process.THREAD_PRIORITY_URGENT_DISPLAY;
                break;
            case THREAD_TYPE_LOW_PRIORITY:
                priority = android.os.Process.THREAD_PRIORITY_LOWEST;
                break;
            case THREAD_TYPE_NORMAL_PRIORITY:
            default:
                priority = android.os.Process.THREAD_PRIORITY_DEFAULT;
                break;
        }
        String threadName = "DFM Handler Thread #" + priority;
        mHandlerThread = new HandlerThread(threadName, priority);
        mHandlerThread.start();
        return mHandlerThread.getLooper();
    }

    private void prepare() {
        if (handler != null) return;
        RenderSession session = new RenderSession();
        synchronized (mDrawMonitor) {
            mDrawFinished = false;
            renderSession = session;
        }
        handler = new DrawHandler(getLooper(mDrawingThreadType), session, mDanmakuVisible);
    }

    @Override
    public void prepare(BaseDanmakuParser parser, DanmakuContext config) {
        if (playbackReleased) {
            releaseUnusedParser(parser);
            return;
        }
        requiresFreshPrepare = false;
        if (handler == null && (isRetiring() || deferredParser != null || deferredStart != null)) {
            if (deferredParser != parser) discardDeferredParser();
            deferredParser = parser;
            deferredConfig = config;
            deferredDeadline = SystemClock.uptimeMillis() + RETIREMENT_TIMEOUT_MS;
            prepareDeferred();
            return;
        }
        prepareNow(parser, config);
    }

    private void prepareNow(BaseDanmakuParser parser, DanmakuContext config) {
        prepare();
        DrawHandler current = handler;
        current.setConfig(config);
        current.setParser(parser);
        setCallback(mCallback);
        current.prepare();
    }

    private final class RenderSession implements IDanmakuViewController {
        private boolean isCurrent() { return renderSession == this; }
        @Override public boolean isViewReady() { return isCurrent() && DanmakuView.this.isViewReady(); }
        @Override public int getWidth() { return DanmakuView.this.getWidth(); }
        @Override public int getHeight() { return DanmakuView.this.getHeight(); }
        @Override public Context getContext() { return DanmakuView.this.getContext(); }
        @Override public boolean isHardwareAccelerated() { return DanmakuView.this.isHardwareAccelerated(); }
        @Override public boolean isDanmakuDrawingCacheEnabled() { return DanmakuView.this.isDanmakuDrawingCacheEnabled(); }
        @Override public long drawDanmakus() { return DanmakuView.this.drawDanmakus(this); }
        @Override public void clear() { DanmakuView.this.clear(this); }
    }

    @Override
    public boolean isPrepared() {
        return handler != null && handler.isPrepared();
    }

    @Override
    public DanmakuContext getConfig() {
        if (handler == null) {
            return null;
        }
        return handler.getConfig();
    }

    @Override
    public void showFPS(boolean show) {
        mShowFps = show;
    }

    private static final int MAX_RECORD_SIZE = 50;
    private static final int ONE_SECOND = 1000;
    private LinkedList<Long> mDrawTimes;

    private boolean mClearFlag;

    private float fps() {
        long lastTime = SystemClock.uptimeMillis();
        mDrawTimes.addLast(lastTime);
        float dtime = lastTime - mDrawTimes.getFirst();
        int frames = mDrawTimes.size();
        if (frames > MAX_RECORD_SIZE) {
            mDrawTimes.removeFirst();
        }
        return dtime > 0 ? mDrawTimes.size() * ONE_SECOND / dtime : 0.0f;
    }

    @Override
    public long drawDanmakus() {
        return drawDanmakus(renderSession);
    }

    private long drawDanmakus(RenderSession session) {
        if (session == null || !session.isCurrent() || !isSurfaceCreated)
            return 0;
        if (!isShown())
            return -1;
        long stime = SystemClock.uptimeMillis();
        lockCanvas(session);
        return SystemClock.uptimeMillis() - stime;
    }

    @SuppressLint("NewApi")
    private void postInvalidateCompat() {
        mRequestRender = true;
        if (Build.VERSION.SDK_INT >= 16) {
            this.postInvalidateOnAnimation();
        } else {
            this.postInvalidate();
        }
    }

    private void lockCanvas(RenderSession session) {
        if (!session.isCurrent() || !mDanmakuVisible) {
            return;
        }
        postInvalidateCompat();
        synchronized (mDrawMonitor) {
            while (!mDrawFinished && session.isCurrent()) {
                try {
                    mDrawMonitor.wait(200);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    break;
                }
            }
            if (session.isCurrent()) mDrawFinished = false;
        }
    }

    private void unlockCanvasAndPost() {
        synchronized (mDrawMonitor) {
            mDrawFinished = true;
            mDrawMonitor.notifyAll();
        }
    }

    @Override
    protected void onDraw(Canvas canvas) {
        if ((!mDanmakuVisible) && (!mRequestRender)) {
            super.onDraw(canvas);
            return;
        }
        if (mClearFlag) {
            DrawHelper.clearCanvas(canvas);
            mClearFlag = false;
        } else {
            if (handler != null) {
                RenderingState rs = handler.draw(canvas);
                if (mShowFps) {
                    if (mDrawTimes == null)
                        mDrawTimes = new LinkedList<>();
                    String fps = String.format(Locale.getDefault(),
                            "fps %.2f,time:%d s,cache:%d,miss:%d", fps(), getCurrentTime() / 1000,
                            rs.cacheHitCount, rs.cacheMissCount);
                    DrawHelper.drawFPS(canvas, fps);
                }
            }
        }
        mRequestRender = false;
        unlockCanvasAndPost();
    }

    @Override
    protected void onLayout(boolean changed, int left, int top, int right, int bottom) {
        super.onLayout(changed, left, top, right, bottom);
        if (handler != null) {
            handler.notifyDispSizeChanged(right - left, bottom - top);
        }
        isSurfaceCreated = true;
    }

    public void toggle() {
        if (isSurfaceCreated) {
            if (handler == null)
                start();
            else if (handler.isStop()) {
                resume();
            } else
                pause();
        }
    }

    @Override
    public void pause() {
        if (handler != null) {
            handler.removeCallbacks(mResumeRunnable);
            handler.pause();
        }
    }

    private int mResumeTryCount = 0;

    private final Runnable mResumeRunnable = new Runnable() {
        @Override
        public void run() {
            if (handler == null) {
                return;
            }
            mResumeTryCount++;
            if (mResumeTryCount > 4 || DanmakuView.super.isShown()) {
                handler.resume();
            } else {
                handler.postDelayed(this, 100 * mResumeTryCount);
            }
        }
    };

    @Override
    public void resume() {
        if (handler != null && handler.isPrepared()) {
            handler.removeCallbacks(mResumeRunnable);
            mResumeTryCount = 0;
            handler.postDelayed(mResumeRunnable, 50);
        } else if (handler == null) {
            start();
        }
    }

    @Override
    public boolean isPaused() {
        if (handler != null) {
            return handler.isStop();
        }
        return false;
    }

    public void restart() {
        stop();
        start();
    }

    @Override
    public void start() {
        start(0);
    }

    @Override
    public void start(long position) {
        DrawHandler current = handler;
        if (current == null) {
            if (Looper.myLooper() != Looper.getMainLooper()) {
                LIFECYCLE.post(() -> start(position));
                return;
            }
            if (playbackReleased || requiresFreshPrepare) return;
            if (isRetiring() || deferredParser != null) {
                deferredStart = position;
                return;
            }
            prepare();
            current = handler;
        }
        current.removeCallbacks(mResumeRunnable);
        current.obtainMessage(DrawHandler.START, position).sendToTarget();
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        if (null != mTouchHelper) {
            mTouchHelper.onTouchEvent(event);
        }

        return super.onTouchEvent(event);
    }

    public void seekTo(Long ms) {
        if (handler != null && handler.isPrepared()) {
            handler.seekTo(ms);
        }
    }

    public void setSpeed(float speed) {
        if (handler != null && handler.isPrepared()) {
            handler.setSpeed(speed);
        }
    }

    public void adjust() {
        if (handler != null) {
            handler.syncTimerIfNeeded();
        }
    }

    public void enableDanmakuDrawingCache(boolean enable) {
        mEnableDanmakuDrwaingCache = enable;
    }

    @Override
    public boolean isDanmakuDrawingCacheEnabled() {
        return mEnableDanmakuDrwaingCache;
    }

    @Override
    public boolean isViewReady() {
        return isSurfaceCreated;
    }

    @Override
    public View getView() {
        return this;
    }

    @Override
    public void show() {
        showAndResumeDrawTask(null);
    }

    @Override
    public void showAndResumeDrawTask(Long position) {
        mDanmakuVisible = true;
        mClearFlag = false;
        if (handler == null) {
            return;
        }
        handler.showDanmakus(position);
    }

    @Override
    public void hide() {
        mDanmakuVisible = false;
        if (handler == null) {
            return;
        }
        handler.hideDanmakus(false);
    }

    @Override
    public long hideAndPauseDrawTask() {
        mDanmakuVisible = false;
        if (handler == null) {
            return 0;
        }
        return handler.hideDanmakus(true);
    }

    @Override
    public void clear() {
        clear(renderSession);
    }

    private void clear(RenderSession session) {
        if (!isViewReady() || session == null || !session.isCurrent()) return;
        mClearFlag = true;
        if (!mDanmakuVisible || Thread.currentThread().getId() == mUiThreadId) {
            postInvalidateCompat();
        } else {
            lockCanvas(session);
        }
    }

    @Override
    public boolean isShown() {
        return mDanmakuVisible && super.isShown();
    }

    @Override
    public void setDrawingThreadType(int type) {
        mDrawingThreadType = type;
    }

    @Override
    public long getCurrentTime() {
        if (handler != null) {
            return handler.getCurrentTime();
        }
        return 0;
    }

    @Override
    @SuppressLint("NewApi")
    public boolean isHardwareAccelerated() {
        // >= 3.0
        if (Build.VERSION.SDK_INT >= 11) {
            return super.isHardwareAccelerated();
        } else {
            return false;
        }
    }

    @Override
    public void clearDanmakusOnScreen() {
        if (handler != null) {
            handler.clearDanmakusOnScreen();
        }
    }

    @Override
    public void setOnDanmakuClickListener(OnDanmakuClickListener listener) {
        mOnDanmakuClickListener = listener;
        setClickable(null != listener);
    }

    @Override
    public OnDanmakuClickListener getOnDanmakuClickListener() {
        return mOnDanmakuClickListener;
    }

    @Override
    public ViewGroup.LayoutParams getLayoutParams() {
        return super.getLayoutParams();
    }

    @Override
    public void setLayoutParams(ViewGroup.LayoutParams params) {
        super.setLayoutParams(params);
    }
}
