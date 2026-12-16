package com.RobinNotBad.BiliClient.api;

import android.util.Base64;

import com.RobinNotBad.BiliClient.util.AccountManager;
import com.RobinNotBad.BiliClient.util.CookieGenerator;
import com.RobinNotBad.BiliClient.util.Logu;
import com.RobinNotBad.BiliClient.util.NetWorkUtil;
import com.RobinNotBad.BiliClient.util.WebSession;

import org.json.JSONException;
import org.json.JSONObject;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;

import java.io.IOException;
import java.security.KeyFactory;
import java.security.PublicKey;
import java.security.spec.MGF1ParameterSpec;
import java.security.spec.X509EncodedKeySpec;
import java.util.Objects;

import javax.crypto.Cipher;
import javax.crypto.spec.OAEPParameterSpec;
import javax.crypto.spec.PSource;

import okhttp3.Response;
import okhttp3.ResponseBody;

/*
这里是Cookie刷新逻辑
https://socialsisteryi.github.io/bilibili-API-collect/docs/login/cookie_refresh.html#%E8%8E%B7%E5%8F%96refresh-csrf
 */
public class CookieRefreshApi {
    public static JSONObject cookieInfo(WebSession session) throws IOException, JSONException {
        String url = "https://passport.bilibili.com/x/passport-login/web/cookie/info";
        try (Response response = NetWorkUtil.requestWebSession(url, null, CookieGenerator.withDeviceCookies(session.cookies))) {
            JSONObject result = json(response);
            return result.optInt("code", -1) == 0 ? result.getJSONObject("data") : null;
        }
    }

    public static String getCorrespondPath(long timestamp) { //时间戳要精准到毫秒！
        /*
        https://socialsisteryi.github.io/bilibili-API-collect/docs/login/cookie_refresh.html#%E7%94%9F%E6%88%90correspondpath%E7%AE%97%E6%B3%95
         */
        if (timestamp <= 0) return "";
        try {
            String publicKeyPEM = "MIGfMA0GCSqGSIb3DQEBAQUAA4GNADCBiQKBgQDLgd2OAkcGVtoE3ThUREbio0EgUc/prcajMKXvkCKFCWhJYJcLkcM2DKKcSeFpD/j6Boy538YXnR6VhcuUJOhH2x71nzPjfdTcqMz7djHum0qSZA0AyCBDABUqCrfNgCiJ00Ra7GmRj+YCK1NJEuewlb40JNrRuoEUXpabUzGB8QIDAQAB";
            X509EncodedKeySpec x509EncodedKeySpec = new X509EncodedKeySpec(Base64.decode(publicKeyPEM, Base64.DEFAULT));
            KeyFactory keyFactory = KeyFactory.getInstance("RSA");
            PublicKey publicKey = keyFactory.generatePublic(x509EncodedKeySpec);
            Cipher cipher = Cipher.getInstance("RSA/ECB/OAEPPadding");
            OAEPParameterSpec oaepParameterSpec = new OAEPParameterSpec("SHA-256", "MGF1", MGF1ParameterSpec.SHA256, PSource.PSpecified.DEFAULT);
            cipher.init(Cipher.ENCRYPT_MODE, publicKey, oaepParameterSpec);
            String data = "refresh_" + timestamp;
            return base16Encode(cipher.doFinal(data.getBytes()));
        } catch (Exception e) {
            e.printStackTrace();
        }
        return "";
    }

    public static String getRefreshCsrf(String CorrespondPath, WebSession session) throws IOException {
        if (Objects.equals(CorrespondPath, "")) return "";
        String url = "https://www.bilibili.com/correspond/1/" + CorrespondPath;
        //try-with-resources：此前响应从不关闭，登录检测高频路径会泄漏连接
        try (Response response = NetWorkUtil.requestWebSession(url, null, CookieGenerator.withDeviceCookies(session.cookies))) {
            if (response.isSuccessful() && response.body() != null) {
                Document document = Jsoup.parse(response.body().string());
                if (document.select("#1-name").size() > 0)
                    return document.select("#1-name").get(0).text();
                else return "";
            } else return "";
        }
    }

    private static final String REFRESH_URL =
            "https://passport.bilibili.com/x/passport-login/web/cookie/refresh";
    private static final String CONFIRM_URL =
            "https://passport.bilibili.com/x/passport-login/web/confirm/refresh";

    interface Exchange {
        WebSession current();
        AccountManager.RenewalCommit commit(WebSession before, WebSession issued);
        Response request(String url, String form, String cookies) throws IOException;
    }

    private static final Exchange WEB = new Exchange() {
        @Override public WebSession current() { return AccountManager.currentWebSession(); }
        @Override public AccountManager.RenewalCommit commit(WebSession before, WebSession issued) {
            return AccountManager.commitRenewedWebSession(before, issued);
        }
        @Override public Response request(String url, String form, String cookies) throws IOException {
            return NetWorkUtil.requestWebSession(url, form, CookieGenerator.withDeviceCookies(cookies));
        }
    };

    public static CookieRefreshResult refreshCookie(String refreshCsrf, WebSession before) {
        return refreshCookie(refreshCsrf, before, WEB);
    }

    static CookieRefreshResult refreshCookie(String refreshCsrf, WebSession before, Exchange exchange) {
        if (refreshCsrf.isEmpty() || before.csrf.isEmpty()) return CookieRefreshResult.NO_REFRESH_CSRF;
        if (before.token.isEmpty()) return CookieRefreshResult.NO_REFRESH_TOKEN;
        if (!before.matches(exchange.current())) return CookieRefreshResult.STALE_SESSION;

        String refreshForm = new NetWorkUtil.FormData()
                .put("csrf", before.csrf).put("refresh_csrf", refreshCsrf)
                .put("source", "main_web").put("refresh_token", before.token).toString();
        WebSession issued;
        try (Response response = exchange.request(REFRESH_URL, refreshForm, before.cookies)) {
            JSONObject result = json(response);
            int code = result.optInt("code", -1);
            if (code == -111) return CookieRefreshResult.CSRF_MISMATCH;
            if (code == -101) return CookieRefreshResult.REFRESH_REJECTED;
            if (code != 0) {
                Logu.e("cookie-refresh", "续期返回码：" + code);
                return CookieRefreshResult.REFRESH_RETRYABLE;
            }
            JSONObject data = result.optJSONObject("data");
            issued = WebSession.readIssued(response.request().url(), response.headers("Set-Cookie"),
                    data == null ? "" : data.optString("refresh_token", ""), before.mid);
            if (issued == null) return CookieRefreshResult.INCOMPLETE_REFRESH;
        } catch (IOException | JSONException e) {
            return CookieRefreshResult.NETWORK_ERROR;
        }

        AccountManager.RenewalCommit commit = exchange.commit(before, issued);
        if (commit == AccountManager.RenewalCommit.STALE) return CookieRefreshResult.STALE_SESSION;
        if (commit != AccountManager.RenewalCommit.SAVED) return CookieRefreshResult.STORAGE_ERROR;
        WebSession active = exchange.current();
        WebSession expected = new WebSession(before.generation + 1, issued.mid, issued.cookies, issued.token);
        if (!expected.matches(active)) return CookieRefreshResult.STALE_SESSION;

        // 服务端收到确认后即可能废止旧会话；网络异常不代表它没执行。
        // 此时保留已成对落盘的新凭证，绝不回写旧 Cookie，也不自动重复发送确认。
        String confirmForm = new NetWorkUtil.FormData()
                .put("csrf", active.csrf).put("refresh_token", before.token).toString();
        try (Response response = exchange.request(CONFIRM_URL, confirmForm, active.cookies)) {
            int code = json(response).optInt("code", -1);
            if (code == 0) return CookieRefreshResult.OK;
            Logu.e("cookie-refresh", "确认续期返回码：" + code);
        } catch (IOException | JSONException e) {
            Logu.e("cookie-refresh", "未收到续期确认，保留已保存的新会话");
        }
        return CookieRefreshResult.CONFIRM_FAILED;
    }

    private static JSONObject json(Response response) throws IOException, JSONException {
        ResponseBody body = response.body();
        if (!response.isSuccessful() || body == null) throw new IOException("会话接口响应无效");
        return new JSONObject(body.string());
    }

    public static String base16Encode(byte[] src) {
        StringBuilder strbuf = new StringBuilder(src.length * 2);
        int i;

        for (i = 0; i < src.length; i++) {
            if (((int) src[i] & 0xff) < 0x10)
                strbuf.append("0");

            strbuf.append(Long.toString((int) src[i] & 0xff, 16));
        }

        return strbuf.toString();
    }
}
