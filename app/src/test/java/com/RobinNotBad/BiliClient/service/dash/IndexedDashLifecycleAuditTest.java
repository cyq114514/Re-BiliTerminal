package com.RobinNotBad.BiliClient.service.dash;

import static org.junit.Assert.assertTrue;

import java.util.Collections;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;

import okhttp3.HttpUrl;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Protocol;
import okhttp3.Response;
import okhttp3.ResponseBody;

import org.junit.Test;

/**
 * 诊断/复现测试（UI 卡死与 ANR 专项审计，2026-12-20）：索引式 DASH 会话（当前 main 默认启用）
 * 每次 {@code start()} 会拉起 prep(2) + workers(4) + indexed-dash-listen(1) 线程，
 * {@code close()} 再起一条 indexed-dash-release 线程。这里连续创建并关闭 4 个会话，
 * 统计关闭后仍存活的线程，验证会话级线程在 close 后能真正退出。
 */
public final class IndexedDashLifecycleAuditTest {

    @Test
    public void closeReleasesSessionThreads() throws Exception {
        IndexedTransport.Policy policy = new IndexedTransport.Policy() {
            @Override public boolean trusted(String host) { return true; }
            @Override public Map<String, String> headers(HttpUrl url) { return Collections.emptyMap(); }
        };
        OkHttpClient client = new OkHttpClient.Builder().addInterceptor(chain -> new Response.Builder()
                .request(chain.request()).protocol(Protocol.HTTP_1_1).message("audit-404").code(404)
                .body(ResponseBody.create(MediaType.parse("text/plain"), new byte[]{0})).build()).build();

        Set<Thread> baseline = Thread.getAllStackTraces().keySet();
        for (int i = 0; i < 4; i++) {
            IndexedDashCore core = new IndexedDashCore(
                    new IndexedDashCore.Track(Collections.singletonList("https://origin.example/video"), 1000,
                            null, null, null),
                    new IndexedDashCore.Track(Collections.singletonList("https://origin.example/audio"), 1000,
                            null, null, null),
                    10000, 0, null, client, policy, false, 0, 30);
            Thread.sleep(300);
            core.close();
        }
        Thread.sleep(1500);
        Map<String, Integer> retained = retainedThreads(baseline);
        System.out.println("DIAG indexed-dash retained threads after close: " + retained);
        assertTrue("关闭后的索引式 DASH 会话不应残留线程：" + retained, retained.isEmpty());
    }

    private static Map<String, Integer> retainedThreads(Set<Thread> baseline) {
        Map<String, Integer> result = new HashMap<>();
        for (Thread t : Thread.getAllStackTraces().keySet()) {
            if (baseline.contains(t) || !t.isAlive()) continue;
            String name = t.getName();
            String key = name.replaceAll("#\\d+", "#N").replaceAll("pool-\\d+-", "pool-N-");
            result.merge(key, 1, Integer::sum);
        }
        return result;
    }
}