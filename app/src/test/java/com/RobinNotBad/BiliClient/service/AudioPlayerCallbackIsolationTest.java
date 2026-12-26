package com.RobinNotBad.BiliClient.service;

import static org.junit.Assert.*;
import static org.robolectric.Shadows.shadowOf;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;

import androidx.test.core.app.ApplicationProvider;

import com.RobinNotBad.BiliClient.BiliTerminal;
import com.RobinNotBad.BiliClient.api.KuwoApi;
import com.RobinNotBad.BiliClient.model.AudioQueue;
import com.RobinNotBad.BiliClient.model.VideoCard;
import com.RobinNotBad.BiliClient.util.NetWorkUtil;
import com.RobinNotBad.BiliClient.util.SharedPreferencesUtil;
import com.RobinNotBad.BiliClient.util.VolumeGainPanel;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.Implementation;
import org.robolectric.annotation.Implements;
import org.robolectric.annotation.RealObject;
import org.robolectric.util.ReflectionHelpers;
import org.robolectric.util.ReflectionHelpers.ClassParameter;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Protocol;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;
import tv.danmaku.ijk.media.player.IjkLibLoader;
import tv.danmaku.ijk.media.player.IjkMediaPlayer;

/**
 * 播放源切换/失败回落期间旧播放器回调隔离（合成 URL/字节 + ShadowIjk，不启动 native 播放器、不访问外网）。
 */
@RunWith(RobolectricTestRunner.class)
@Config(manifest = Config.NONE, sdk = 33,
        instrumentedPackages = "tv.danmaku.ijk.media.player",
        shadows = AudioPlayerCallbackIsolationTest.ShadowIjk.class)
public class AudioPlayerCallbackIsolationTest {

    private AudioPlayerService service;
    private Context context;
    private Context oldContext;
    private SharedPreferences oldPrefs;
    private SharedPreferences prefs;
    private AudioPlayerService oldInstance;
    private OkHttpClient oldKuwoClient;
    private OkHttpClient oldNetClient;
    private final List<DashPlaybackProxy> createdProxies = new ArrayList<>();

    @Before
    public void setUp() {
        ShadowIjk.states.clear();
        createdProxies.clear();
        context = ApplicationProvider.getApplicationContext();
        oldContext = BiliTerminal.context;
        BiliTerminal.context = context;
        prefs = context.getSharedPreferences("cb-isolation-prefs", 0);
        prefs.edit().clear().putFloat(VolumeGainPanel.KEY, 41f).commit();
        oldPrefs = ReflectionHelpers.getStaticField(SharedPreferencesUtil.class, "sharedPreferences");
        ReflectionHelpers.setStaticField(SharedPreferencesUtil.class, "sharedPreferences", prefs);
        oldInstance = ReflectionHelpers.getStaticField(AudioPlayerService.class, "sInstance");
        oldKuwoClient = ReflectionHelpers.getStaticField(KuwoApi.class, "sClient");
        oldNetClient = NetWorkUtil.getOkHttpInstance();
        AudioQueue.get().clear();

        service = Robolectric.buildService(AudioPlayerService.class).get();
        ReflectionHelpers.setField(service, "mainHandler", new Handler(Looper.getMainLooper()));
        ReflectionHelpers.setStaticField(AudioPlayerService.class, "sInstance", service);
        ReflectionHelpers.setField(service, "resolvingGeneration", 100);
    }

    @After
    public void tearDown() throws Exception {
        try {
            ReflectionHelpers.setField(service, "destroyed", true);
            ReflectionHelpers.callInstanceMethod(service, "releasePlayer");
            ReflectionHelpers.callInstanceMethod(service, "stopProgressTimer");
            ReflectionHelpers.callInstanceMethod(service, "cancelTrackWork");
            drainNativeOps();
            for (DashPlaybackProxy p : createdProxies) {
                try { p.close(); } catch (Throwable ignored) { }
            }
        } finally {
            shadowOf(Looper.getMainLooper()).idle();
            AudioQueue.get().clear();
            AudioPlayerService.setAuFixtureProxy(null);
            ReflectionHelpers.setStaticField(AudioPlayerService.class, "sInstance", oldInstance);
            ReflectionHelpers.setStaticField(KuwoApi.class, "sClient", oldKuwoClient);
            ReflectionHelpers.setStaticField(SharedPreferencesUtil.class, "sharedPreferences", oldPrefs);
            ((AtomicReference<OkHttpClient>) ReflectionHelpers.getStaticField(NetWorkUtil.class, "INSTANCE"))
                    .set(oldNetClient);
            BiliTerminal.context = oldContext;
        }
    }

    private static void drainNativeOps() throws Exception {
        ExecutorService ops = ReflectionHelpers.getStaticField(AudioPlayerService.class, "AUDIO_OPS");
        ops.submit(() -> { }).get(5, TimeUnit.SECONDS);
    }

    private static void prepareAndPlay(AudioPlayerService svc, List<String> urls, VideoCard item, boolean local) {
        ReflectionHelpers.callInstanceMethod(svc, "prepareAndPlay",
                ClassParameter.from(List.class, urls),
                ClassParameter.from(VideoCard.class, item),
                ClassParameter.from(boolean.class, local), ClassParameter.from(int.class, 0));
    }

    private static VideoCard card(long aid, String title) {
        VideoCard c = new VideoCard();
        c.aid = aid;
        c.title = title;
        return c;
    }

    private static void firePrepared(IjkMediaPlayer p) throws Exception {
        ReflectionHelpers.callInstanceMethod(p, "notifyOnPrepared");
    }

    private static void fireCompletion(IjkMediaPlayer p) throws Exception {
        ReflectionHelpers.callInstanceMethod(p, "notifyOnCompletion");
    }

    private static void fireError(IjkMediaPlayer p) throws Exception {
        ReflectionHelpers.callInstanceMethod(p, "notifyOnError",
                ClassParameter.from(int.class, -100), ClassParameter.from(int.class, 1));
    }

    private interface Condition {
        boolean ok() throws Exception;
    }

    private static void awaitCondition(Condition condition, long timeoutMs) throws Exception {
        long deadline = System.currentTimeMillis() + timeoutMs;
        while (System.currentTimeMillis() < deadline) {
            shadowOf(Looper.getMainLooper()).idle();
            if (condition.ok()) return;
            Thread.sleep(20L);
        }
        assertTrue("condition not met within " + timeoutMs + "ms", condition.ok());
    }

    private static OkHttpClient fakeKuwoClient(final CountDownLatch enteredApi,
                                               final CountDownLatch releaseApi,
                                               final CountDownLatch apiFinished) {
        return new OkHttpClient.Builder()
                .followRedirects(false).followSslRedirects(false)
                .addInterceptor(chain -> {
                    Request req = chain.request();
                    if (!"mobi.kuwo.cn".equals(req.url().host())) {
                        throw new AssertionError("unexpected host: " + req.url().host());
                    }
                    if (enteredApi != null) enteredApi.countDown();
                    if (releaseApi != null) {
                        try {
                            releaseApi.await(5, TimeUnit.SECONDS);
                        } catch (InterruptedException e) {
                            Thread.currentThread().interrupt();
                            throw new IOException("interrupted");
                        }
                    }
                    int br = 128;
                    String brParam = req.url().queryParameter("br");
                    if (brParam != null && brParam.startsWith("320")) br = 320;
                    String fmt = req.url().queryParameter("format");
                    if (fmt == null) fmt = "mp3";
                    String body = "{\"code\":200,\"data\":{\"bitrate\":" + br
                            + ",\"format\":\"" + fmt + "\",\"url\":\"https://cdn.kuwo.cn/plain-"
                            + br + "." + fmt + "\"}}";
                    Response response = new Response.Builder().request(req).protocol(Protocol.HTTP_1_1)
                            .code(200).message("OK")
                            .body(ResponseBody.create(MediaType.parse("application/json"), body))
                            .build();
                    if (apiFinished != null) apiFinished.countDown();
                    return response;
                }).build();
    }

    @Test public void queuedPreparedBeforeSourceSwitchIsRejectedAfterGenerationRotation() throws Exception {
        VideoCard a = card(11, "源A");
        AudioQueue.get().setQueue(Collections.singletonList(a), -1, "", "");
        prepareAndPlay(service, Collections.singletonList("/fixture/A.mp3"), a, true);
        assertEquals(1, ShadowIjk.states.size());
        ShadowIjk.State sa = ShadowIjk.states.get(0);
        IjkMediaPlayer p1 = ReflectionHelpers.getField(service, "player");
        assertNotNull(p1);

        // 模拟 P1 的 onPrepared 已投递到主线程队列但尚未执行（此时还没 idle）
        firePrepared(p1);
        // 切换播放源：轮换 generation + 换队列条目 + 新播放器
        ReflectionHelpers.callInstanceMethod(service, "cancelTrackWork");
        VideoCard b = card(12, "源B");
        AudioQueue.get().setQueue(Collections.singletonList(b), -1, "", "");
        prepareAndPlay(service, Collections.singletonList("/fixture/B.mp3"), b, true);
        assertEquals(2, ShadowIjk.states.size());
        IjkMediaPlayer p2 = ReflectionHelpers.getField(service, "player");
        assertNotNull(p2);
        assertNotSame(p1, p2);

        // 现在主线程才执行旧实例早已排队的 prepared
        shadowOf(Looper.getMainLooper()).idle();
        assertEquals("late prepared from switched source must not start old player", 0, sa.startCount);
        assertSame(p2, ReflectionHelpers.<IjkMediaPlayer>getField(service, "player"));

        // 新实例正常 prepared：保留无极调音（prefs 41 -> 0.41）并开始播放
        firePrepared(p2);
        shadowOf(Looper.getMainLooper()).idle();
        ShadowIjk.State sb = ShadowIjk.states.get(1);
        assertEquals(1, sb.startCount);
        assertTrue(sb.playing);
        assertEquals(0.41f, sb.gain, 0.0005f);
    }

    @Test public void localKuwoFailureDetachesOldPlayerRotatesGenerationAndFallsBackToPlain() throws Exception {
        final CountDownLatch enteredApi = new CountDownLatch(1);
        final CountDownLatch releaseApi = new CountDownLatch(1);
        ReflectionHelpers.setStaticField(KuwoApi.class, "sClient",
                fakeKuwoClient(enteredApi, releaseApi, null));
        AudioPlayerService.setAuFixtureProxy(url -> {
            DashPlaybackProxy p = DashPlaybackProxy.singleFileStartupRetry(url);
            createdProxies.add(p);
            return p;
        });

        VideoCard item = new VideoCard();
        item.type = "audio";
        item.audioSource = "kuwo";
        item.aid = 888L;
        item.title = "本地解密失败回落";
        item.audioQualities = "320.mp3,128.mp3";
        AudioQueue.get().setQueue(Collections.singletonList(item), -1, "", "");
        AudioAbLoop loop = AudioAbLoop.OFF.next(2000, 10_000).next(6000, 10_000);
        ReflectionHelpers.setField(service, "abLoop", loop);

        prepareAndPlay(service, Collections.singletonList("/cache/kuwo_stream/888.flac"), item, true);
        assertEquals(1, ShadowIjk.states.size());
        ShadowIjk.State s1 = ShadowIjk.states.get(0);
        IjkMediaPlayer p1 = ReflectionHelpers.getField(service, "player");
        assertNotNull(p1);
        ReflectionHelpers.setField(service, "positionMs", 5000);
        ReflectionHelpers.setField(service, "reloadSeekMs", 5000);
        int genBefore = ReflectionHelpers.getField(service, "resolvingGeneration");

        // 本地临时解密文件起播出错
        fireError(p1);
        shadowOf(Looper.getMainLooper()).idle();

        // 异步回落窗口内必须立刻摘除旧实例、取消看门狗并轮换代次
        assertNull("failed local player must be detached before async plain fallback",
                ReflectionHelpers.getField(service, "player"));
        assertNull(ReflectionHelpers.getField(service, "startupWatchdog"));
        int fallbackGen = ReflectionHelpers.getField(service, "resolvingGeneration");
        assertTrue("generation must rotate for fallback", fallbackGen > genBefore);
        assertSame(item, AudioQueue.get().current());
        assertTrue("plain fallback resolution should start", enteredApi.await(3, TimeUnit.SECONDS));

        // 回落解析被阻塞期间，旧实例迟到回调全部必须被拒绝
        firePrepared(p1);
        fireCompletion(p1);
        fireError(p1);
        shadowOf(Looper.getMainLooper()).idle();
        assertEquals("stale player must never start during fallback", 0, s1.startCount);
        assertNull(ReflectionHelpers.getField(service, "player"));
        assertEquals(1, ShadowIjk.states.size());
        assertSame(item, AudioQueue.get().current());

        // 放行明文档解析：创建明文播放器并恢复续播位置、调音与 A-B 循环
        releaseApi.countDown();
        awaitCondition(() -> ShadowIjk.states.size() >= 2, 4000);
        shadowOf(Looper.getMainLooper()).idle();
        assertEquals(2, ShadowIjk.states.size());
        IjkMediaPlayer p2 = ReflectionHelpers.getField(service, "player");
        assertNotNull(p2);
        assertNotSame(p1, p2);

        firePrepared(p2);
        shadowOf(Looper.getMainLooper()).idle();
        ShadowIjk.State s2 = ShadowIjk.states.get(1);
        assertEquals(1, s2.startCount);
        assertEquals(5000L, s2.lastSeekMs);
        assertEquals(0.41f, s2.gain, 0.0005f);
        AudioAbLoop afterLoop = ReflectionHelpers.getField(service, "abLoop");
        assertTrue("A-B loop must survive local fallback", afterLoop.isActive());
        assertEquals(2000, afterLoop.start);
        assertEquals(6000, afterLoop.end);
        assertSame(item, AudioQueue.get().current());
    }

    @Test public void switchingSourceBeforeQueuedFallbackResultRejectsLatePlainContext() throws Exception {
        final CountDownLatch enteredApi = new CountDownLatch(1);
        final CountDownLatch releaseApi = new CountDownLatch(1);
        final CountDownLatch apiFinished = new CountDownLatch(1);
        ReflectionHelpers.setStaticField(KuwoApi.class, "sClient",
                fakeKuwoClient(enteredApi, releaseApi, apiFinished));
        AudioPlayerService.setAuFixtureProxy(url -> {
            DashPlaybackProxy p = DashPlaybackProxy.singleFileStartupRetry(url);
            createdProxies.add(p);
            return p;
        });

        VideoCard item = new VideoCard();
        item.type = "audio";
        item.audioSource = "kuwo";
        item.aid = 889L;
        item.audioQualities = "320.mp3";
        AudioQueue.get().setQueue(Collections.singletonList(item), -1, "", "");
        prepareAndPlay(service, Collections.singletonList("/cache/kuwo_stream/889.flac"), item, true);
        IjkMediaPlayer p1 = ReflectionHelpers.getField(service, "player");
        fireError(p1);
        shadowOf(Looper.getMainLooper()).idle();
        assertTrue(enteredApi.await(3, TimeUnit.SECONDS));

        // 让旧曲明文档回落完成并把结果 post 到主线程（不 idle，先挂起）
        releaseApi.countDown();
        assertTrue(apiFinished.await(3, TimeUnit.SECONDS));
        long deadline = System.currentTimeMillis() + 3000L;
        while (shadowOf(Looper.getMainLooper()).isIdle() && System.currentTimeMillis() < deadline) {
            Thread.sleep(10L);
        }
        assertFalse("fallback result should be queued on main looper", shadowOf(Looper.getMainLooper()).isIdle());

        // 在旧回落结果执行之前，用户已切到另一首/另一源并启动新实例
        ReflectionHelpers.callInstanceMethod(service, "cancelTrackWork");
        VideoCard next = card(990, "新播放源");
        AudioQueue.get().setQueue(Collections.singletonList(next), -1, "", "");
        prepareAndPlay(service, Collections.singletonList("/fixture/new-source.mp3"), next, true);
        IjkMediaPlayer pNew = ReflectionHelpers.getField(service, "player");
        assertNotNull(pNew);
        ShadowIjk.State sNew = ShadowIjk.states.get(ShadowIjk.states.size() - 1);

        // 现在才执行旧曲明文档回落消息：必须被新 generation / 所有权拒绝
        shadowOf(Looper.getMainLooper()).idle();
        assertEquals("late fallback must not spawn a replace player", 2, ShadowIjk.states.size());
        assertSame(pNew, ReflectionHelpers.getField(service, "player"));
        assertEquals("/fixture/new-source.mp3", sNew.datasource);
        assertSame(next, AudioQueue.get().current());
    }

    @Test public void downloadAndPlayDetachesFailedPlayerBeforeBuffering() throws Exception {
        VideoCard item = new VideoCard();
        item.aid = 5;
        item.cid = 77;
        item.type = "video_single";
        item.title = "缓冲源切换";
        AudioQueue.get().setQueue(Collections.singletonList(item), -1, "", "");
        prepareAndPlay(service, Collections.singletonList("/fixture/direct.mp4"), item, true);
        IjkMediaPlayer p1 = ReflectionHelpers.getField(service, "player");
        ShadowIjk.State s1 = ShadowIjk.states.get(0);
        int genBefore = ReflectionHelpers.getField(service, "resolvingGeneration");

        final CountDownLatch enteredBuf = new CountDownLatch(1);
        final CountDownLatch releaseBuf = new CountDownLatch(1);
        OkHttpClient bufferingClient = new OkHttpClient.Builder()
                .followRedirects(false).followSslRedirects(false)
                .addInterceptor(chain -> {
                    enteredBuf.countDown();
                    try {
                        releaseBuf.await(5, TimeUnit.SECONDS);
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                        throw new IOException("interrupted");
                    }
                    return new Response.Builder().request(chain.request())
                            .protocol(Protocol.HTTP_1_1).code(200).message("OK")
                            .body(ResponseBody.create(MediaType.parse("application/octet-stream"),
                                    new byte[]{1, 2, 3, 4, 5, 6, 7, 8}))
                            .build();
                }).build();
        ((AtomicReference<OkHttpClient>) ReflectionHelpers.getStaticField(NetWorkUtil.class, "INSTANCE"))
                .set(bufferingClient);

        try {
            ReflectionHelpers.callInstanceMethod(service, "downloadAndPlay",
                    ClassParameter.from(String.class, "https://media.example/slow.mp4"),
                    ClassParameter.from(VideoCard.class, item));
            assertTrue(enteredBuf.await(3, TimeUnit.SECONDS));

            // 缓冲期间旧实例已摘除、代次已轮换
            assertNull(ReflectionHelpers.getField(service, "player"));
            assertNull(ReflectionHelpers.getField(service, "startupWatchdog"));
            assertTrue((int) ReflectionHelpers.getField(service, "resolvingGeneration") > genBefore);

            firePrepared(p1);
            fireCompletion(p1);
            fireError(p1);
            shadowOf(Looper.getMainLooper()).idle();
            assertEquals(0, s1.startCount);
            assertNull(ReflectionHelpers.getField(service, "player"));
            assertEquals(1, ShadowIjk.states.size());
            assertSame(item, AudioQueue.get().current());

            releaseBuf.countDown();
            awaitCondition(() -> ShadowIjk.states.size() >= 2, 4000);
            shadowOf(Looper.getMainLooper()).idle();
            IjkMediaPlayer p2 = ReflectionHelpers.getField(service, "player");
            assertNotNull(p2);
            assertNotSame(p1, p2);
            assertEquals(new File(context.getCacheDir(), "audio_cache/77.m4s").getAbsolutePath(),
                    ShadowIjk.states.get(1).datasource);
        } finally {
            releaseBuf.countDown();
            new File(context.getCacheDir(), "audio_cache/77.m4s").delete();
            new File(context.getCacheDir(), "audio_cache/77.part").delete();
        }
    }

    @Implements(value = IjkMediaPlayer.class, isInAndroidSdk = false)
    public static class ShadowIjk {
        static final class State {
            String datasource = "";
            boolean playing;
            boolean looping;
            boolean released;
            int startCount;
            long pos;
            long lastSeekMs = Long.MIN_VALUE;
            float gain = 1f;
        }

        static final List<State> states = new ArrayList<>();

        @RealObject private IjkMediaPlayer original;
        private State state;

        private State ensure() {
            if (state == null) {
                state = new State();
                states.add(state);
            }
            return state;
        }

        @Implementation protected void __constructor__() { ensure(); }

        @Implementation protected void __constructor__(IjkLibLoader loader) { ensure(); }

        @Implementation protected void setOption(int category, String name, long value) { }

        @Implementation protected void setOption(int category, String name, String value) { }

        @Implementation protected void setVolume(float left, float right) { ensure().gain = left; }

        @Implementation protected void setDataSource(String path) { ensure().datasource = path; }

        @Implementation protected void setDataSource(String path, Map<String, String> headers) {
            ensure().datasource = path;
        }

        @Implementation protected void prepareAsync() { }

        @Implementation protected long getDuration() { return 10_000L; }

        @Implementation protected long getCurrentPosition() { return ensure().pos; }

        @Implementation protected boolean isPlaying() { return ensure().playing; }

        @Implementation protected void start() {
            State s = ensure();
            s.playing = true;
            s.startCount++;
        }

        @Implementation protected void pause() { ensure().playing = false; }

        @Implementation protected void stop() { ensure().playing = false; }

        @Implementation protected void seekTo(long msec) {
            State s = ensure();
            s.pos = msec;
            s.lastSeekMs = msec;
        }

        @Implementation protected int getAudioSessionId() { return 77; }

        @Implementation protected void setLooping(boolean looping) { ensure().looping = looping; }

        @Implementation protected boolean isLooping() { return ensure().looping; }

        @Implementation protected void release() {
            State s = ensure();
            s.released = true;
            s.playing = false;
        }
    }
}
