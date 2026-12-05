package com.RobinNotBad.BiliClient.api;

import com.RobinNotBad.BiliClient.util.AppAuthStore;
import com.RobinNotBad.BiliClient.util.AppSign;
import com.RobinNotBad.BiliClient.util.Logu;
import com.RobinNotBad.BiliClient.util.NetWorkUtil;
import com.RobinNotBad.BiliClient.util.SharedPreferencesUtil;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.TreeMap;

/**
 * 投屏取流：B 站 TV 端 playurl（{@code /x/tv/playurl}）。
 *
 * <p><b>为什么不用现有的 {@link PlayerApi#getVideoDash}</b>：那条链路取的是 DASH 音视频分离流，
 * 手机端 ijk 能自己拼，电视端的 DLNA 渲染器只能吃单个 URL，绝大多数只认 mp4。
 * TV 接口返回的 {@code durl} 正好是合流后的 mp4 直链，PiliPlus 的投屏也是这么做的。
 *
 * <p><b>清晰度</b>：TV 接口只接受电视端档位，4K/1080P60 等档位可能被服务端拒绝。
 * 这里按「请求档位 → 1080P → 720P → 480P → 360P」依次降级，只要有一档成功就返回，
 * 调用方不需要关心降级过程。
 *
 * <p><b>凭证</b>：有 App 侧 access_key（用户在设置里做过 TV 扫码授权）就带上，
 * 没有就用 Cookie 通道。日志不打印 access_key。
 */
public final class CastApi {

    private static final String TAG = "cast-api";

    /** TV 端可用的兜底档位：1080P / 720P60 / 720P / 480P / 360P */
    private static final int[] TV_QN_FALLBACK = {80, 74, 64, 32, 16};

    private CastApi() {
    }

    /** 一次投屏可用的片源。 */
    public static final class CastSource {
        /** 主地址（durl[0].url） */
        public String url = "";
        /** 备用 CDN 地址 */
        public final List<String> backups = new ArrayList<>();
        /** 服务端实际给出的清晰度（可能低于请求值） */
        public int quality = 0;
        /** 视频总时长（毫秒），0 = 未知 */
        public long durationMs = 0;
        /** 服务端把片源切成了几段。DLNA 一次只能播一个 URL，&gt;1 时只播第一段 */
        public int segments = 1;
        /** 第一段的时长（毫秒），用于提示"只播前 X 分钟" */
        public long firstSegmentMs = 0;
    }

    /**
     * 取投屏直链。
     *
     * @param aid   稿件 id（普通视频用；番剧可为 0）
     * @param cid   分 P 的 cid
     * @param epid  番剧 epid（0 = 普通投稿）
     * @param preferQn 期望清晰度（当前播放档位），不在电视档位内会自动回落到 1080P
     */
    public static CastSource getCastSource(long aid, long cid, long epid, int preferQn)
            throws IOException, JSONException {
        Set<Integer> candidates = new LinkedHashSet<>();
        boolean pgc = epid != 0;
        if (preferQn > 0) candidates.add(preferQn);
        for (int qn : TV_QN_FALLBACK) candidates.add(qn);
        if (!candidates.contains(80)) candidates.add(80);

        String lastError = "取流失败";
        for (int qn : candidates) {
            try {
                return request(aid, cid, epid, qn);
            } catch (JSONException e) {
                // 服务端拒绝该档位时继续降级；网络异常（IOException）直接抛给调用方
                lastError = e.getMessage() == null ? lastError : e.getMessage();
                Logu.w(TAG, "qn=" + qn + " 被拒绝：" + lastError);
            }
        }

        // TV 接口被拒（常见于未做 App 授权、或该稿件没有 TV 片源）时，
        // 普通投稿视频再走一次网页 playurl（fnval=1 同样返回合流 mp4）。
        // 番剧的网页取流要 ep_id 走 PGC 链路，这里不兜底，避免再引一套逻辑。
        if (!pgc && aid > 0) {
            try {
                return webFallback(aid, cid, preferQn);
            } catch (JSONException e) {
                lastError = e.getMessage() == null ? lastError : e.getMessage();
                Logu.w(TAG, "网页兜底也失败：" + lastError);
            }
        }
        throw new JSONException(lastError);
    }

    private static CastSource webFallback(long aid, long cid, int preferQn)
            throws IOException, JSONException {
        int[] qns = preferQn > 0 ? new int[]{preferQn, 80, 64} : new int[]{80, 64};
        JSONException last = null;
        for (int qn : qns) {
            try {
                String url = "https://api.bilibili.com/x/player/wbi/playurl?avid=" + aid
                        + "&cid=" + cid + "&qn=" + qn + "&fnval=1&fnver=0&platform=pc";
                JSONObject json = NetWorkUtil.getJson(ConfInfoApi.signWBI(url));
                CastSource source = parseDurl(json, qn);
                Logu.v(TAG, "网页兜底取流成功 qn=" + source.quality);
                return source;
            } catch (JSONException e) {
                last = e;
            }
        }
        throw last != null ? last : new JSONException("网页取流失败");
    }

    private static CastSource request(long aid, long cid, long epid, int qn)
            throws IOException, JSONException {
        boolean pgc = epid != 0;
        long objectId = pgc ? epid : aid;

        TreeMap<String, String> params = new TreeMap<>();
        params.put("actionKey", "appkey");
        params.put("cid", String.valueOf(cid));
        params.put("fourk", "1");
        params.put("is_proj", "1");
        params.put("mobi_app", "android");
        params.put("object_id", String.valueOf(objectId));
        params.put("platform", "android");
        params.put("playurl_type", pgc ? "2" : "1");
        params.put("protocol", "0");
        params.put("qn", String.valueOf(qn));

        long mid = SharedPreferencesUtil.getLong(SharedPreferencesUtil.mid, 0);
        String accessKey = AppAuthStore.getAccessKey(mid);
        if (accessKey != null && !accessKey.isEmpty()) {
            params.put("access_key", accessKey);
            params.put("mobile_access_key", accessKey);
        }

        String query = AppSign.sign(params);
        String url = "https://api.bilibili.com/x/tv/playurl?" + query;

        JSONObject json = NetWorkUtil.getJson(url);
        CastSource source = parseDurl(json, qn);
        Logu.v(TAG, "投屏取流成功 qn=" + source.quality + " len=" + source.durationMs);
        return source;
    }

    /** 解析 playurl 响应里的合流片源（TV 接口与网页兜底同一套结构）。 */
    private static CastSource parseDurl(JSONObject json, int qn) throws JSONException {
        int code = json.optInt("code", -1);
        if (code != 0) {
            String message = json.optString("message", "code=" + code);
            throw new JSONException("取流返回 " + code + "：" + message);
        }
        JSONObject data = json.optJSONObject("data");
        if (data == null) throw new JSONException("取流返回空数据");

        JSONArray durl = data.optJSONArray("durl");
        if (durl == null || durl.length() == 0) {
            // 互动视频、部分 PGC 只给 DASH，没有合流 mp4，电视端无法直接播
            throw new JSONException("当前视频没有可投屏的合流片源");
        }
        JSONObject first = durl.optJSONObject(0);
        if (first == null) throw new JSONException("取流片源为空");

        CastSource source = new CastSource();
        source.url = first.optString("url", "");
        JSONArray backup = first.optJSONArray("backup_url");
        if (backup != null) {
            for (int i = 0; i < backup.length(); i++) {
                String item = backup.optString(i, "");
                if (!item.isEmpty()) source.backups.add(item);
            }
        }
        if (source.url.isEmpty() && !source.backups.isEmpty()) {
            source.url = source.backups.remove(0);
        }
        if (source.url.isEmpty()) throw new JSONException("取流片源为空");

        source.quality = data.optInt("quality", qn);
        // TV 接口字段是 timelength（毫秒）
        source.durationMs = data.optLong("timelength", 0);
        if (source.durationMs <= 0) source.durationMs = data.optLong("timelength_ms", 0);
        source.segments = durl.length();
        source.firstSegmentMs = first.optLong("length", 0);
        return source;
    }
}
