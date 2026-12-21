package com.RobinNotBad.BiliClient.api;

import org.junit.Test;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

import okhttp3.CookieJar;
import okhttp3.Interceptor;
import okhttp3.OkHttpClient;
import okhttp3.Protocol;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;
import okio.Buffer;

import static org.junit.Assert.*;

/** 实际请求构造、响应读取与跟跳逻辑；拦截器返回本地确定性响应，不发网络请求。 */
public class AudioLyricCdnTest {
    private static final String OLD = "http://i0.hdslb.com/bfs/music/42.lrc";
    private static final String CDN = "https://i0.hdslb.com/bfs/music/42.lrc";

    private static Response.Builder response(Request req, int code) {
        return new Response.Builder().request(req).protocol(Protocol.HTTP_1_1).code(code)
                .message("fixture").body(ResponseBody.create(null, ""));
    }

    private static OkHttpClient client(Interceptor fixture) {
        return AudioLyricCdn.anonymousClient(new OkHttpClient.Builder().addInterceptor(fixture));
    }

    @Test public void legacyUrlIsUpgradedBeforeAnonymousFirstAndFollowingRequests() throws Exception {
        List<String> seen = new ArrayList<>();
        OkHttpClient c = client(chain -> {
            Request req = chain.request();
            seen.add(req.url().toString());
            assertEquals("GET",req.method());
            assertNull(req.header("Cookie")); assertNull(req.header("Authorization"));
            assertNull(req.header("Proxy-Authorization")); assertNull(req.header("Referer"));
            if (seen.size() == 1) return response(req,302).header("Location","/bfs/music/other.lrc")
                    .header("Set-Cookie","fixture=not-for-next-hop; Path=/").build();
            return response(req,200).body(ResponseBody.create(null,"[00:01.00]蓝")).build();
        });
        assertSame(CookieJar.NO_COOKIES, c.cookieJar());
        assertSame(okhttp3.Authenticator.NONE, c.authenticator());
        assertFalse(c.followRedirects()); assertFalse(c.followSslRedirects());
        assertEquals("[00:01.00]蓝",AudioLyricCdn.fetch(OLD,c));
        assertEquals(java.util.Arrays.asList(CDN,CDN.replace("42.lrc","other.lrc")),seen);
    }

    @Test public void rejectsUnknownOriginCleartextPortAndUserInfoBeforeTransport() throws Exception {
        for (String bad : new String[]{"", "file:///tmp/x", "https://not-hdslb.com/x",
                "https://i0.hdslb.com.invalid/x","https://name@i0.hdslb.com/x",
                "https://i0.hdslb.com:444/x","http://i0.hdslb.com/elsewhere/x",
                "http://example.invalid/bfs/music/x",CDN+"#fragment"}) {
            assertEquals("",AudioLyricCdn.fetch(bad, req -> { throw new AssertionError("disallowed: "+bad); }));
        }
    }

    @Test public void redirectDowngradeForeignHostAndLoopsAreBounded() throws Exception {
        for (String bad : new String[]{OLD, "https://example.invalid/x", "//i0.hdslb.com.invalid/x"}) {
            int[] hits = {0};
            assertEquals("",AudioLyricCdn.fetch(CDN,client(chain -> {
                hits[0]++;
                return response(chain.request(),302).header("Location",bad).build();
            })));
            assertEquals(1,hits[0]);
        }
        int[] loop = {0};
        assertEquals("",AudioLyricCdn.fetch(CDN,client(chain -> {
            loop[0]++;
            return response(chain.request(),307).header("Location",CDN).build();
        })));
        assertEquals(3,loop[0]);
    }

    @Test public void rejectsFailedStatusAndOversizedDecodedTextWithoutContentLength() throws IOException {
        assertEquals("",AudioLyricCdn.fetch(CDN,client(chain -> response(chain.request(),403)
                .body(ResponseBody.create(null,"error page")).build())));
        int max = AudioLyricCdn.MAX_BYTES;
        for (int n : new int[]{max,max+1}) {
            Buffer data = new Buffer().write(new byte[n]);
            ResponseBody body = ResponseBody.create(null,-1L,data);
            String result = AudioLyricCdn.fetch(CDN,client(chain -> response(chain.request(),200).body(body).build()));
            assertEquals(n == max ? max : 0,result.length());
        }
    }
}
