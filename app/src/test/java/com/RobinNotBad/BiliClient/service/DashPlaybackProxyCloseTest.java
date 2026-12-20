package com.RobinNotBad.BiliClient.service;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

import static org.junit.Assert.assertTrue;

/** DASH 代理退出清理的回归测试：防止主线程关闭上游 HTTPS 连接再次崩溃。 */
@RunWith(RobolectricTestRunner.class)
public class DashPlaybackProxyCloseTest {

    private static final String REL =
            "app/src/main/java/com/RobinNotBad/BiliClient/service/DashPlaybackProxy.java";

    /**
     * 崩溃回归：app 1.6.0 在播放器退出（retirePlayer，主线程）调用 close() 时，
     * OkHttp evictAll 同步关闭上游 HTTPS 连接，Conscrypt 写 close_notify 触发
     * NetworkOnMainThreadException。网络清理必须投递到后台线程，本地回环 socket 才同步关。
     */
    @Test
    public void upstreamNetworkCleanupRunsOnBackgroundThread() {
        String src = readSource(REL);
        int close = src.indexOf("@Override public void close()");
        assertTrue("应存在 close() 方法", close >= 0);
        int bodyEnd = src.indexOf("\n    }", close);
        assertTrue("应能定位 close() 方法体结束", bodyEnd > close);
        String body = src.substring(close, bodyEnd);

        int localClose = body.indexOf("server.close()");
        int background = body.indexOf("new Thread");
        int evict = body.indexOf("connectionPool().evictAll()");
        int cancel = body.indexOf("dispatcher().cancelAll()");
        int await = body.indexOf("cleaned.await");

        assertTrue("本地监听端口应同步关闭", localClose >= 0);
        assertTrue("上游网络清理应放到后台线程", background >= 0);
        assertTrue("cancelAll 必须在后台线程执行", cancel > background);
        assertTrue("evictAll 必须在后台线程执行", evict > background);
        assertTrue("应等待后台清理完成再返回", await > background);
        //关键：本地 socket 同步关在前，网络清理投递在后，不得把 evictAll 放回同步路径
        assertTrue("本地 socket 关闭必须在网络清理投递之前", localClose < background);
    }

    /** 从项目根或多级父目录读取源码文本（兼容不同测试工作目录）。 */
    private static String readSource(String rel) {
        File f = new File(rel);
        if (!f.exists()) f = new File("../" + rel);
        if (!f.exists()) f = new File("../../" + rel);
        if (!f.exists()) f = new File("../../../" + rel);
        assertTrue("找不到源码文件 " + rel, f.exists());
        try {
            return new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }
}
