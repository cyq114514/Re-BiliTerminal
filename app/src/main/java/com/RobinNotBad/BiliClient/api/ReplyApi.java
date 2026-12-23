package com.RobinNotBad.BiliClient.api;

import android.text.TextUtils;
import android.util.Pair;

import androidx.annotation.NonNull;

import com.RobinNotBad.BiliClient.model.ApiResponse;
import com.RobinNotBad.BiliClient.model.ContentType;
import com.RobinNotBad.BiliClient.model.Reply;
import com.RobinNotBad.BiliClient.model.ReplyReaction;
import com.RobinNotBad.BiliClient.util.GsonUtil;
import com.RobinNotBad.BiliClient.util.Logu;
import com.RobinNotBad.BiliClient.util.NetWorkUtil;
import com.RobinNotBad.BiliClient.util.Result;
import com.RobinNotBad.BiliClient.util.SharedPreferencesUtil;
import com.google.gson.annotations.SerializedName;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicBoolean;

import okhttp3.FormBody;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;

public class ReplyApi {

    /**
     * 下方 REPLY_TYPE_* 常量对应的是【消息通知 API】返回的 businessId 业务类型编码
     * （见 NoticeHolder 的跳转分类），并非评论区接口的 type 参数，请勿混用。
     * 消息通知 businessId：0=视频子评论 1=视频 11=动态子评论 12=专栏 17=动态
     */
    public static final int REPLY_TYPE_VIDEO_CHILD = 0;
    public static final int REPLY_TYPE_VIDEO = 1;
    public static final int REPLY_TYPE_ARTICLE = 12;
    public static final int REPLY_TYPE_DYNAMIC_CHILD = 11;
    public static final int REPLY_TYPE_DYNAMIC = 17;

    /**
     * 评论区接口（/x/v2/reply 与 /x/v2/reply/wbi/main）的 type 参数编码。
     * 用于区分评论挂在哪种内容下，调用评论 API 时统一使用这组常量，避免魔法数字。
     * 参考：1=视频 11=图文专栏 12=音频 17=动态 23=opus(新版专栏)
     */
    public static final int COMMENT_TYPE_VIDEO = 1;
    public static final int COMMENT_TYPE_ARTICLE = 11;
    public static final int COMMENT_TYPE_AUDIO = 12;
    public static final int COMMENT_TYPE_DYNAMIC = 17;

    public static final String TOP_TIP = "[置顶]";

    public static class ReplyListData {
        @SerializedName("replies")
        public JsonArray replies;
        @SerializedName("top_replies")
        public JsonArray top_replies;
        @SerializedName("page")
        public PageData page;
    }

    public static class PageData {
        @SerializedName("size")
        public int size;
        @SerializedName("num")
        public int num;
    }

    public static class ReplyLazyData {
        @SerializedName("replies")
        public JsonArray replies;
        @SerializedName("top_replies")
        public JsonArray top_replies;
        @SerializedName("cursor")
        public CursorData cursor;
    }

    public static class CursorData {
        @SerializedName("is_begin")
        public boolean is_begin;
        @SerializedName("is_end")
        public boolean is_end;
        @SerializedName("pagination_reply")
        public PaginationReply pagination_reply;
    }

    public static class PaginationReply {
        @SerializedName("next_offset")
        public String next_offset;
    }

    public static class ReplyRootData {
        @SerializedName("root")
        public JsonElement root;
    }

    public static class ReplyCountData {
        @SerializedName("count")
        public long count;
    }

    /**
     * 评论加载结果，统一承载状态、下一页游标与 API 错误信息。
     * status 取值：
     *   {@link #STATUS_HAS_MORE} 有更多数据（nextOffset 有效）
     *   {@link #STATUS_END}      已到底，停止加载
     *   {@link #STATUS_API_ERROR} API 返回业务错误码（见 apiCode）
     *   {@link #STATUS_NET_ERROR} 网络异常或解析失败
     */
    public static class ReplyResult {
        public static final int STATUS_HAS_MORE = 0;
        public static final int STATUS_END = 1;
        public static final int STATUS_API_ERROR = -2;
        public static final int STATUS_NET_ERROR = -1;

        public int status;
        /** 下一页游标，仅当 status==STATUS_HAS_MORE 时有效 */
        public String nextOffset = "";
        /** B站 API 返回的业务码（code 字段），0 表示成功 */
        public int apiCode = 0;
        /** 可向用户展示的错误描述 */
        public String message = "";
        /** cursor.all_count：平台声明的总数，不用于推断折叠原因；-1 表示接口未提供 */
        public long allCount = -1;
        /** 实际走的接口（wbi/main、main 或降级链），排查用 */
        public String endpoint = "";
        /** 调试详情：原始返回片段、游标、条数等，只在「显示详细接口错误」开关打开时展示 */
        public String detail = "";

        public boolean isSuccess() { return status == STATUS_HAS_MORE || status == STATUS_END; }
        public boolean isEnd() { return status == STATUS_END; }

        public static ReplyResult hasMore(String nextOffset) {
            ReplyResult r = new ReplyResult();
            r.status = STATUS_HAS_MORE;
            r.nextOffset = nextOffset == null ? "" : nextOffset;
            return r;
        }
        public static ReplyResult end() {
            ReplyResult r = new ReplyResult();
            r.status = STATUS_END;
            return r;
        }
        public static ReplyResult apiError(int code, String message) {
            ReplyResult r = new ReplyResult();
            r.status = STATUS_API_ERROR;
            r.apiCode = code;
            r.message = message;
            return r;
        }
        public static ReplyResult netError(String message) {
            ReplyResult r = new ReplyResult();
            r.status = STATUS_NET_ERROR;
            r.message = message;
            return r;
        }
    }

    public static int getReplies(long originId, long rpid, int pageNumber, ContentType type, int sort, List<Reply> replyArrayList) throws IOException, JSONException {
        String url = "https://api.bilibili.com/x/v2/reply" + (rpid == 0 ? "" : "/reply") + "?pn=" + pageNumber
                + "&type=" + type.getTypeCode() + "&oid=" + originId + "&sort=" + sort + (rpid == 0 ? "" : ("&root=" + rpid));
        String json = NetWorkUtil.getJson(url).toString();
        ApiResponse<ReplyListData> resp = GsonUtil.fromJson(json, new com.google.gson.reflect.TypeToken<ApiResponse<ReplyListData>>(){}.getType());
        if (resp == null || resp.data == null) return -1;
        //B站楼中楼接口对不存在的页码可能返回 -404 等，视为到底而非错误，否则为真正的 API 错误
        if (resp.code != 0) return (resp.code == -404) ? 1 : -1;

        int size = replyArrayList.size();
        ReplyListData data = resp.data;
        if (data.replies == null || data.page == null || data.page.size <= 0) return 1;

        if (rpid == 0 && data.top_replies != null && data.page.num == 1) {
            analyzeReplyArray(true, data.top_replies, replyArrayList);
        }
        analyzeReplyArray(rpid == 0, data.replies, replyArrayList);
        return replyArrayList.size() == size ? 1 : 0;
    }

    public static Result<Reply> getRootReply(ContentType contentType, long originId, long rpid) {
        String url = "https://api.bilibili.com/x/v2/reply/reply?type=" + contentType.getTypeCode() + "&oid=" + originId + "&root=" + rpid;
        try {
            String json = NetWorkUtil.getJson(url).toString();
            ApiResponse<ReplyRootData> resp = GsonUtil.fromJson(json, new com.google.gson.reflect.TypeToken<ApiResponse<ReplyRootData>>(){}.getType());
            if (resp == null || resp.code != 0 || resp.data == null || resp.data.root == null)
                return Result.failure(new Exception("未找到根评论"));
            JSONObject rootJson = new JSONObject(resp.data.root.toString());
            return Result.success(new Reply(true, rootJson));
        } catch (Exception e) { return Result.failure(e); }
    }

    @NonNull
    public static ReplyResult getRepliesLazy(long oid, long rpid, String pagination, int type, int sort, List<Reply> replyArrayList, boolean useWbi) throws IOException, JSONException {
        NetWorkUtil.FormData reqData = new NetWorkUtil.FormData().setUrlParam(true)
                .put("type", type).put("oid", oid).put("plat", 1).put("web_location", "1315875").put("mode", sort);
        reqData.put("pagination_str", new JSONObject().put("offset", TextUtils.isEmpty(pagination) ? "" : pagination));
        if (rpid > 0) reqData.put("seek_rpid", rpid);
        //useWbi=true 走需 WBI 签名的 /x/v2/reply/wbi/main；useWbi=false 走无需签名的 /x/v2/reply/main 作为降级
        String path = useWbi ? "/x/v2/reply/wbi/main" : "/x/v2/reply/main";
        String url = "https://api.bilibili.com" + path + reqData;
        String finalUrl = useWbi ? ConfInfoApi.signWBI(url) : url;
        //直接用 JSONObject 解析，绕过 Gson 泛型/类型适配器偶发解析失败的问题（B站返回合法 JSON 但 Gson 可能返回 null）
        //doctype 重试压到 2 次：外层 tryWithRetry 已有 3+1 次退避重试，两层相乘会把弱网加载拖到分钟级
        JSONObject root = NetWorkUtil.getJson(finalUrl, NetWorkUtil.webHeaders, 2);
        Logu.d("ReplyApi", "getRepliesLazy " + (useWbi ? "wbi" : "nowbi") + " type=" + type + " oid=" + oid + " sort=" + sort + " offset=" + pagination);

        String endpoint = path + "?type=" + type + "&oid=" + oid + "&mode=" + sort
                + (TextUtils.isEmpty(pagination) ? "" : "&offset=" + pagination);
        int code = root.optInt("code", -1);
        if (code != 0) {
            String msg = root.optString("message", "");
            Logu.w("ReplyApi", "getRepliesLazy api error code=" + code + " msg=" + msg);
            ReplyResult err = ReplyResult.apiError(code, msg);
            err.endpoint = endpoint;
            err.detail = "endpoint=" + endpoint + "\n\nB站返回：\n" + truncateForDetail(root.toString());
            return err;
        }
        JSONObject data = root.optJSONObject("data");
        if (data == null) {
            ReplyResult err = ReplyResult.netError("data 字段缺失");
            err.endpoint = endpoint;
            err.detail = "endpoint=" + endpoint + "\n\nB站返回：\n" + truncateForDetail(root.toString());
            return err;
        }
        JSONObject cursor = data.optJSONObject("cursor");
        if (cursor == null) {
            ReplyResult err = ReplyResult.netError("cursor 字段缺失");
            err.endpoint = endpoint;
            err.detail = "endpoint=" + endpoint + "\n\nB站返回：\n" + truncateForDetail(root.toString());
            return err;
        }

        boolean isBegin = cursor.optBoolean("is_begin", false);
        boolean isEnd = cursor.optBoolean("is_end", false);
        JSONObject paginationReply = cursor.optJSONObject("pagination_reply");
        String nextOffset = paginationReply != null ? paginationReply.optString("next_offset", null) : null;

        //replies 可能为 null（B站对该页无评论时只返回 cursor），用 optJSONArray 容错
        JSONArray replies = data.optJSONArray("replies");
        if (replies != null && replies.length() > 0) {
            if (rpid <= 0 && isBegin) {
                JSONArray topReplies = data.optJSONArray("top_replies");
                if (topReplies != null) analyzeReplyArray(true, topReplies, replyArrayList);
            }
            analyzeReplyArray(true, replies, replyArrayList);
        } else if (rpid <= 0 && isBegin) {
            JSONArray topReplies = data.optJSONArray("top_replies");
            if (topReplies != null) analyzeReplyArray(true, topReplies, replyArrayList);
        }
        ReplyResult ok = (isEnd || TextUtils.isEmpty(nextOffset)) ? ReplyResult.end() : ReplyResult.hasMore(nextOffset);
        ok.allCount = cursor.optLong("all_count", -1);
        ok.endpoint = endpoint;
        ok.detail = "endpoint=" + endpoint
                + "\n本次解析到 " + replyArrayList.size() + " 条"
                + "\nis_begin=" + isBegin + " is_end=" + isEnd
                + "\nnext_offset=" + nextOffset
                + "\n\nB站返回（截断）：\n" + truncateForDetail(root.toString());
        return ok;
    }

    /**
     * 只取置顶评论（不掺普通列表）。
     *
     * <p>从消息/评论定位进评论区时（{@code seek_rpid > 0}），服务端不返回 {@code top_replies}，
     * 本类的合并条件也都以 {@code rpid <= 0} 为前提，于是置顶评论在跳转后的列表里整条消失
     * （2026-11-27 反馈）。这里单独补一次首页请求，只解析 {@code data.top_replies}。
     *
     * <p>失败静默：置顶拿不到只是少一条，不能让整个评论区加载失败。
     *
     * @param out 置顶评论追加到这里；没有置顶时保持为空
     */
    public static void fillTopReplies(long oid, int type, int sort, List<Reply> out) {
        if (out == null || oid <= 0) return;
        NetWorkUtil.FormData reqData = new NetWorkUtil.FormData().setUrlParam(true)
                .put("type", type).put("oid", oid).put("plat", 1)
                .put("web_location", "1315875").put("mode", sort);
        try {
            reqData.put("pagination_str", new JSONObject().put("offset", ""));
        } catch (JSONException ignored) {
            return;
        }
        //wbi 失败时按主链路的同一口径降级到无签名接口，各试一次
        for (int attempt = 0; attempt < 2; attempt++) {
            boolean useWbi = attempt == 0;
            try {
                String path = useWbi ? "/x/v2/reply/wbi/main" : "/x/v2/reply/main";
                String url = "https://api.bilibili.com" + path + reqData;
                JSONObject root = NetWorkUtil.getJson(useWbi ? ConfInfoApi.signWBI(url) : url,
                        NetWorkUtil.webHeaders, 2);
                if (root.optInt("code", -1) != 0) continue;
                JSONObject data = root.optJSONObject("data");
                JSONArray topReplies = data != null ? data.optJSONArray("top_replies") : null;
                if (topReplies != null) analyzeReplyArray(true, topReplies, out);
                if (!out.isEmpty()) return;
            } catch (Exception e) {
                Logu.w("ReplyApi", "fillTopReplies(" + (useWbi ? "wbi" : "nowbi") + ") failed: " + e.getMessage());
            }
        }
    }

    /** 调试详情用的原文截断：太长会撑爆详情页，也会把整页 JSON 塞进日志 */
    private static String truncateForDetail(String s) {
        if (s == null) return "(null)";
        return s.length() <= 800 ? s : s.substring(0, 800) + "…（共 " + s.length() + " 字符）";
    }

    /** 旧版分页评论接口的游标前缀：p:页码。旧接口 /x/v2/reply 仍完整下发被折叠的评论。 */
    static final String LEGACY_CURSOR_PREFIX = "p:";

    /** 旧版排序口径：2=时间→0，其余（3=热度）→1。经实测新旧排序结果顺序一一对应。 */
    static int legacySortFor(int sort) {
        return sort == 2 ? 0 : 1;
    }

    /** 该次请求是否走旧版分页接口：非 seek 定位（rpid<=0），且游标为空或为旧版页码游标。 */
    static boolean usesLegacyPaging(long rpid, String pagination) {
        return rpid <= 0 && (TextUtils.isEmpty(pagination)
                || (pagination != null && pagination.startsWith(LEGACY_CURSOR_PREFIX)));
    }

    /** 从游标取页码：空游标=第 1 页，非法值也退回第 1 页。 */
    static int legacyPageFromCursor(String pagination) {
        if (TextUtils.isEmpty(pagination)) return 1;
        String s = pagination.startsWith(LEGACY_CURSOR_PREFIX)
                ? pagination.substring(LEGACY_CURSOR_PREFIX.length()) : pagination;
        try {
            return Math.max(1, Integer.parseInt(s.trim()));
        } catch (Exception e) {
            return 1;
        }
    }

    /**
     * 旧版分页评论接口（/x/v2/reply?pn=）。
     *
     * <p>2026-12 抓包实测（开发者动态 oid=419790071 type=11 及视频 BV1PSC9zDEvc）：
     * 新版 /x/v2/reply/main（含 wbi/main）不下发被折叠的评论，all_count 却把它们算进去，
     * 于是头部总数与能看到、能翻到的条数永远对不上；旧版分页接口仍完整下发（主楼 + 楼中楼 + 被折叠），
     * page.count 与总数一致，因此主评论区改走旧接口。旧接口不返回 is_folded 标记（无法区分哪条被折叠），
     * 排序只有 0=时间 / 1=热度 两档，分别对应新接口 mode=2 / 3。
     */
    public static ReplyResult getRepliesLegacy(long oid, String pagination, int type, int sort, List<Reply> replyArrayList) throws IOException, JSONException {
        int pn = legacyPageFromCursor(pagination);
        int legacySort = legacySortFor(sort);
        String endpoint = "/x/v2/reply?pn=" + pn;
        String url = "https://api.bilibili.com" + endpoint + "&type=" + type + "&oid=" + oid
                + "&sort=" + legacySort + "&ps=20";
        JSONObject root = NetWorkUtil.getJson(url, NetWorkUtil.webHeaders, 2);
        Logu.d("ReplyApi", "getRepliesLegacy pn=" + pn + " type=" + type + " oid=" + oid + " sort=" + legacySort);
        int code = root.optInt("code", -1);
        if (code != 0) {
            String msg = root.optString("message", "");
            Logu.w("ReplyApi", "getRepliesLegacy api error code=" + code + " msg=" + msg);
            ReplyResult err = ReplyResult.apiError(code, msg);
            err.endpoint = endpoint;
            err.detail = "endpoint=" + endpoint + "\n\nB站返回：\n" + truncateForDetail(root.toString());
            return err;
        }
        return parseLegacyReplyPage(root, pn, replyArrayList);
    }

    /** 解析旧版分页接口响应（独立出来便于单测直接喂 JSON）。 */
    static ReplyResult parseLegacyReplyPage(JSONObject root, int pn, List<Reply> replyArrayList) {
        String endpoint = "/x/v2/reply?pn=" + pn;
        JSONObject data = root.optJSONObject("data");
        if (data == null) {
            ReplyResult err = ReplyResult.netError("data 字段缺失");
            err.endpoint = endpoint;
            err.detail = "endpoint=" + endpoint + "\n\nB站返回：\n" + truncateForDetail(root.toString());
            return err;
        }
        //置顶只在第一页下发；个别分页下也会混进 replies，交给上层按 rpid 去重
        if (pn == 1) {
            JSONArray topReplies = data.optJSONArray("top_replies");
            if (topReplies != null) analyzeReplyArray(true, topReplies, replyArrayList);
        }
        JSONArray replies = data.optJSONArray("replies");
        int returned = replies == null ? 0 : replies.length();
        if (returned > 0) analyzeReplyArray(true, replies, replyArrayList);
        JSONObject page = data.optJSONObject("page");
        long total = page != null && page.has("count") ? page.optLong("count", -1) : -1;
        //到底判断：本页无数据；或已翻到 page.num * page.size >= count。
        //不按「本页不足 20 条」提前判到底——旧接口按根评论分页且部分楼层会被服务端过滤，
        //中间页也可能不满，宁可多要一次空页，也不要提前截断后面的评论。
        boolean isEnd = returned == 0;
        if (!isEnd && page != null) {
            int num = page.optInt("num", pn);
            int size = page.optInt("size", 0);
            if (size > 0 && total > 0 && num > 0 && (long) num * size >= total) isEnd = true;
        }
        ReplyResult ok = isEnd ? ReplyResult.end()
                : ReplyResult.hasMore(LEGACY_CURSOR_PREFIX + (pn + 1));
        ok.allCount = total;
        ok.endpoint = endpoint;
        ok.detail = "endpoint=" + endpoint
                + "\n本次解析到 " + replyArrayList.size() + " 条"
                + "\npage=" + (page == null ? "(null)" : page.toString())
                + "\n\nB站返回（截断）：\n" + truncateForDetail(root.toString());
        return ok;
    }

    /** 旧版分页接口的重试包装：网络/解析异常时重试一次。 */
    private static ReplyResult tryLegacyWithRetry(long oid, String pagination, int type, int sort, List<Reply> replyArrayList) {
        for (int attempt = 0; ; attempt++) {
            try {
                return getRepliesLegacy(oid, pagination, type, sort, replyArrayList);
            } catch (Exception e) {
                Logu.w("ReplyApi", "getRepliesLegacy attempt " + (attempt + 1) + " failed: "
                        + e.getClass().getSimpleName() + ": " + e.getMessage());
                if (attempt >= 1) {
                    return ReplyResult.netError(e.getClass().getSimpleName() + ": " + e.getMessage());
                }
                try {
                    Thread.sleep(1000L);
                } catch (InterruptedException ie) {
                    Thread.currentThread().interrupt();
                    return ReplyResult.netError("请求被中断");
                }
            }
        }
    }

    /**
     * 带重试与降级的评论加载入口：
     * 0. 主评论区普通翻页（非 seek、游标为空或旧版页码）先走旧版分页接口，完整下发被折叠评论；
     * 1. 其余情况（seek 定位、新版游标）走需 WBI 签名的 /x/v2/reply/wbi/main，网络异常时指数退避重试 3 次；
     * 2. 若 WBI 路径失败（签名校验失败/网络异常/解析失败），降级到无需签名的 /x/v2/reply/main 再试 1 次；
     * 3. 两条路径都失败时返回带详情的错误信息，便于上层提示与排查。
     * API 业务错误（如 -404/-101/12002）不重试不降级，直接返回。
     */
    @NonNull
    public static ReplyResult getRepliesLazyWithRetry(long oid, long rpid, String pagination, int type, int sort, List<Reply> replyArrayList) {
        if (usesLegacyPaging(rpid, pagination)) {
            ReplyResult legacy = tryLegacyWithRetry(oid, pagination, type, sort, replyArrayList);
            if (legacy.isSuccess()) return legacy;
            //旧接口异常（下架/风控/网络）时降级到新版接口，评论至少能看，只是可能缺折叠评论
            Logu.w("ReplyApi", "旧版分页接口失败(status=" + legacy.status + ")，降级到新版接口");
            replyArrayList.clear();
            ReplyResult fallback = getRepliesCursorWithRetry(oid, rpid, "", type, sort, replyArrayList);
            if (fallback.isSuccess()) return fallback;
            return ReplyResult.netError(legacy.message + " | 降级也失败：" + fallback.message);
        }
        return getRepliesCursorWithRetry(oid, rpid, pagination, type, sort, replyArrayList);
    }

    /** 新版游标接口（wbi/main 主路径 + 无签名降级）的带重试入口。 */
    @NonNull
    private static ReplyResult getRepliesCursorWithRetry(long oid, long rpid, String pagination, int type, int sort, List<Reply> replyArrayList) {
        ReplyResult result = tryWithRetry(true, oid, rpid, pagination, type, sort, replyArrayList);
        if (result.isSuccess()) return result;
        //WBI 路径失败：降级到无签名接口。先清空可能被部分填充的临时列表，避免降级返回时混入脏数据
        Logu.w("ReplyApi", "wbi 路径失败(status=" + result.status + ")，降级到无签名接口");
        replyArrayList.clear();
        ReplyResult fallback = tryWithRetry(false, oid, rpid, pagination, type, sort, replyArrayList);
        if (fallback.isSuccess()) return fallback;
        //两条路径都失败，合并错误详情（优先 WBI 路径信息）
        return ReplyResult.netError(result.message + " | 降级也失败：" + fallback.message);
    }

    /**单条路径的重试包装：网络/解析异常时指数退避重试。*/
    private static ReplyResult tryWithRetry(boolean useWbi, long oid, long rpid, String pagination, int type, int sort, List<Reply> replyArrayList) {
        int maxRetry = useWbi ? 3 : 1;
        for (int attempt = 0; ; attempt++) {
            try {
                return getRepliesLazy(oid, rpid, pagination, type, sort, replyArrayList, useWbi);
            } catch (Exception e) {
                Logu.w("ReplyApi", "getRepliesLazy(" + (useWbi ? "wbi" : "nowbi") + ") attempt " + (attempt + 1) + " failed: " + e.getClass().getSimpleName() + ": " + e.getMessage());
                if (attempt >= maxRetry) {
                    return ReplyResult.netError(e.getClass().getSimpleName() + ": " + e.getMessage());
                }
                try {
                    Thread.sleep(1000L * (1L << attempt));   //指数退避：1s、2s、4s
                } catch (InterruptedException ie) {
                    Thread.currentThread().interrupt();
                    return ReplyResult.netError("请求被中断");
                }
            }
        }
    }

    /**
     * 基于 rpid 去重：过滤掉 alreadyLoaded 中已存在的评论，并把新增的 rpid 加入集合。
     * 作为游标分页的兜底，避免 B站 API 在游标边界返回重复评论。
     */
    public static void filterDuplicateReplies(List<Reply> source, java.util.Set<Long> alreadyLoaded) {
        if (source == null || alreadyLoaded == null) return;
        java.util.Iterator<Reply> it = source.iterator();
        while (it.hasNext()) {
            Reply r = it.next();
            if (r == null || r.rpid == 0 || alreadyLoaded.contains(r.rpid)) {
                it.remove();
            } else {
                alreadyLoaded.add(r.rpid);
            }
        }
    }

    public static void analyzeReplyArray(boolean isRoot, JSONArray replies, List<Reply> replyArrayList) {
        for (int i = 0; i < replies.length(); i++) {
            try {
                JSONObject reply = replies.optJSONObject(i);
                if (reply != null) replyArrayList.add(new Reply(isRoot, reply));
            } catch (Exception e) {
                Logu.w("ReplyApi", "Failed to parse reply at index " + i + ": " + e.getMessage());
            }
        }
    }

    public static void analyzeReplyArray(boolean isRoot, JsonArray replies, List<Reply> replyArrayList) {
        for (int i = 0; i < replies.size(); i++) {
            try {
                JSONObject reply = new JSONObject(replies.get(i).toString());
                replyArrayList.add(new Reply(isRoot, reply));
            } catch (Exception e) {
                Logu.w("ReplyApi", "Failed to parse reply at index " + i + ": " + e.getMessage());
            }
        }
    }

    //POST 响应解析统一入口：弱网/被劫持时服务可能返回 HTML 页（以 "<" 开头），
    //直接进 JSONObject 会抛 "Value <!DOCTYPE" 的费解崩溃栈，这里转成可读的 IOException
    private static JSONObject parsePostJson(ResponseBody body) throws IOException, JSONException {
        if (body == null) throw new IOException("响应为空");
        String json = body.string();
        if (json.trim().startsWith("<")) throw new IOException("服务返回了异常页面（网络劫持或接口变更），请稍后重试");
        return new JSONObject(json);
    }

    public static Pair<Integer, Reply> sendReply(long oid, long root, long parent, String text, int type) throws IOException, JSONException {
        String url = "https://api.bilibili.com/x/v2/reply/add";
        String arg = "oid=" + oid + "&type=" + type + (root == 0 ? "" : ("&root=" + root + "&parent=" + parent))
                //参数值必须编码：评论含 &/+/% 时裸拼接会截断或改写参数
                + "&message=" + NetWorkUtil.urlEncode(text) + "&jsonp=jsonp&csrf=" + NetWorkUtil.getLoginCsrf();
        JSONObject result = parsePostJson(NetWorkUtil.post(url, arg, NetWorkUtil.webHeaders).body());
        int code = result.optInt("code", -1);
        JSONObject data = result.optJSONObject("data");
        JSONObject replyJson = data != null ? data.optJSONObject("reply") : null;
        Reply replyResult = null;
        try { if (replyJson != null) replyResult = new Reply(root != 0, replyJson); } catch (Exception ignored) {}
        return new Pair<>(code, replyResult);
    }

    /**
     * 带图评论同样走 /x/v2/reply/add 表单接口，pictures 以 JSON 数组字符串随表单提交
     * （元素为 img_src/img_width/img_height/img_size，与 web 端一致），图片需先经
     * ImageApi.uploadImage 上传图床。
     * 注意：不存在 /x/v2/reply/create 这个 POST 路由——访问它会拿到 B 站 HTML 错误页
     * （"出错啦!"），JSON 解析即抛 "Value <!DOCTYPE" 异常。
     */
    public static Pair<Integer, Reply> sendReply(long oid, long root, long parent, String text, int type, JSONArray pictures) throws IOException, JSONException {
        if (pictures == null || pictures.length() == 0) return sendReply(oid, root, parent, text, type);
        String url = "https://api.bilibili.com/x/v2/reply/add";
        String arg = "oid=" + oid + "&type=" + type + (root == 0 ? "" : ("&root=" + root + "&parent=" + parent))
                //参数值必须编码：评论含 &/+/% 时裸拼接会截断或改写参数
                + "&message=" + NetWorkUtil.urlEncode(text == null ? "" : text)
                + "&pictures=" + NetWorkUtil.urlEncode(pictures.toString())
                + "&jsonp=jsonp&csrf=" + NetWorkUtil.getLoginCsrf();
        JSONObject result = parsePostJson(NetWorkUtil.post(url, arg, NetWorkUtil.webHeaders).body());
        int code = result.optInt("code", -1);
        JSONObject data = result.optJSONObject("data");
        JSONObject replyJson = data != null ? data.optJSONObject("reply") : null;
        Reply replyResult = null;
        try { if (replyJson != null) replyResult = new Reply(root != 0, replyJson); } catch (Exception ignored) {}
        return new Pair<>(code, replyResult);
    }

    public static Pair<Integer, Reply> sendReply(long oid, long root, long parent, String text) throws IOException, JSONException {
        return sendReply(oid, root, parent, text, REPLY_TYPE_VIDEO);
    }

    public static Pair<Integer, Reply> sendDynamicReply(long oid, long root, long parent, String text) throws IOException, JSONException {
        return sendReply(oid, root, parent, text, REPLY_TYPE_DYNAMIC);
    }

    /**
     * 以"他人视角"复查一条刚发出的评论是否已对外可见。
     *
     * <p>背景（2026-10-31 真机实证）：经 {@code reply/add} 发出的<b>视频评论区（type=1）一级评论</b>
     * 会被 B 站异步审核——发送返回 code=0 且 reply.state=0（服务端当时不打标记），自己端正常展示，
     * 但未登录公开接口查不到这条评论（同请求发的动态评论 type=11 立即可见；同一账号浏览器发的
     * 视频评论 1 分钟内可见）。楼中楼有约 1 小时内放行的实例。即"发送成功 ≠ 他人可见"。
     * 判定发生在风控深层，换 UA/请求头无法绕过（BiliDroid UA 实测无效），故不做请求侧对抗，
     * 改为如实告知用户（见 WriteReplyActivity 的复查提示），本方法即复查用的探测接口。
     *
     * <p><b>必须不带登录凭证查询</b>：带 SESSDATA 查会把"审核中（仅自己可见）"的评论也查出来，
     * 失去复查意义。buvid3 是设备标识而非登录凭证，带上以通过基础风控（实测匿名无 buvid 会被拒）。
     *
     * @return true=已对外可见（或查询本身失败——失败按可见处理，不做多余提示）
     */
    public static boolean checkReplyVisible(long oid, int type, long rpid, long root) {
        try {
            String buvid3 = NetWorkUtil.getInfoFromCookie("buvid3",
                    SharedPreferencesUtil.getString(SharedPreferencesUtil.cookies, ""));
            ArrayList<String> headers = NetWorkUtil.webHeadersWithoutCookie();
            for (int i = 0; i + 1 < headers.size(); i += 2) {
                if ("Cookie".equalsIgnoreCase(headers.get(i))) {
                    headers.set(i + 1, (buvid3 == null || buvid3.isEmpty()) ? "" : "buvid3=" + buvid3);
                    break;
                }
            }
            //一级评论查评论区时间序（刚发出的可见评论必然在最新前列）；
            //楼中楼查该根本楼的子评论列表
            String url = root != 0
                    ? "https://api.bilibili.com/x/v2/reply/reply?oid=" + oid + "&type=" + type
                      + "&root=" + root + "&ps=20"
                    : "https://api.bilibili.com/x/v2/reply/main?oid=" + oid + "&type=" + type
                      + "&mode=2&ps=20&plat=1";
            //maxRetryTimes 传 1：复查是尽力而为的探测，弱网下不应反复重试拖出长延迟
            JSONObject result = NetWorkUtil.getJson(url, headers, 1);
            JSONObject data = result.optJSONObject("data");
            JSONArray replies = data != null ? data.optJSONArray("replies") : null;
            if (replies == null) return true;
            for (int i = 0; i < replies.length(); i++) {
                JSONObject r = replies.optJSONObject(i);
                if (r != null && r.optLong("rpid", -1) == rpid) return true;
            }
            return false;
        } catch (Exception e) {
            return true;
        }
    }

    public static int likeReply(long oid, long root, boolean action) throws IOException, JSONException {
        return likeReply(oid, root, REPLY_TYPE_VIDEO, action);
    }

    //type 必须传评论所属的评论区类型（1=视频 11=图片动态 12=专栏 17=文字动态等），
    //原来硬编码为 1，给动态/专栏的评论点赞会被服务端拒绝
    public static int likeReply(long oid, long root, int type, boolean action) throws IOException, JSONException {
        String url = "https://api.bilibili.com/x/v2/reply/action";
        String arg = "oid=" + oid + "&type=" + type + "&rpid=" + root + "&action=" + (action ? "1" : "0") + "&jsonp=jsonp&csrf=" + NetWorkUtil.getLoginCsrf();
        return new JSONObject(Objects.requireNonNull(NetWorkUtil.post(url, arg, NetWorkUtil.webHeaders).body()).string()).optInt("code", -1);
    }

    private static final class ReactionAttempt {
        final long mid, generation;
        final AtomicBoolean sent = new AtomicBoolean();

        ReactionAttempt(long mid, long generation) {
            this.mid = mid;
            this.generation = generation;
        }
    }

    private static final class ReactionClient {
        static final OkHttpClient INSTANCE = NetWorkUtil.setOkHttpSsl(new OkHttpClient.Builder())
                .followRedirects(false)
                .followSslRedirects(false)
                .retryOnConnectionFailure(false)
                .addNetworkInterceptor(chain -> {
                    Request request = chain.request();
                    ReactionAttempt attempt = request.tag(ReactionAttempt.class);
                    // Also reject OkHttp follow-ups (e.g. HTTP 503 with Retry-After: 0).
                    if (attempt == null || !NetWorkUtil.isCurrentReadAccount(attempt.mid, attempt.generation)
                            || !attempt.sent.compareAndSet(false, true)) {
                        throw new IOException("评论操作已取消或账号已变更");
                    }
                    return chain.proceed(request);
                }).build();
    }

    static FormBody reactionForm(long oid, long rpid, int type, int action, String csrf) {
        if (oid <= 0 || rpid <= 0 || type <= 0 || (action != 0 && action != 1) || csrf.isEmpty())
            throw new IllegalArgumentException("无效的评论操作");
        return new FormBody.Builder()
                .add("oid", Long.toString(oid)).add("rpid", Long.toString(rpid))
                .add("type", Integer.toString(type)).add("action", Integer.toString(action))
                .add("csrf", csrf).build();
    }

    public static int reactToReply(long oid, long rpid, int type, ReplyReaction button, int action,
                                   long mid, long generation) throws IOException, JSONException {
        if (button == ReplyReaction.DISLIKE && type != REPLY_TYPE_VIDEO)
            throw new IOException("此评论区未启用点踩");
        Request request;
        synchronized (NetWorkUtil.class) {
            if (!NetWorkUtil.isCurrentReadAccount(mid, generation))
                throw new IOException("评论操作的账号已变更");
            String cookie = SharedPreferencesUtil.getString(SharedPreferencesUtil.cookies, "");
            String csrf = NetWorkUtil.getInfoFromCookie("bili_jct", cookie);
            if (csrf.isEmpty()) throw new IOException("登录状态已失效");
            Request.Builder builder = new Request.Builder()
                    .url("https://api.bilibili.com" + button.endpointPath())
                    .header("Cookie", cookie)
                    .tag(ReactionAttempt.class, new ReactionAttempt(mid, generation))
                    .post(reactionForm(oid, rpid, type, action, csrf));
            ArrayList<String> headers = NetWorkUtil.webHeadersWithoutCookie();
            for (int i = 0; i < headers.size(); i += 2) {
                if (!"Content-Type".equalsIgnoreCase(headers.get(i))) {
                    builder.addHeader(headers.get(i), headers.get(i + 1));
                }
            }
            request = builder.build();
        }
        try (Response response = ReactionClient.INSTANCE.newCall(request).execute()) {
            ResponseBody body = response.body();
            if (!response.isSuccessful() || body == null) throw new IOException("评论操作请求失败");
            return new JSONObject(body.string()).optInt("code", -1);
        }
    }

    public static int deleteReply(long oid, long rpid, int type) throws IOException, JSONException {
        String url = "https://api.bilibili.com/x/v2/reply/del";
        String reqBody = new NetWorkUtil.FormData().put("type", type).put("oid", oid).put("rpid", rpid).put("csrf", NetWorkUtil.getLoginCsrf()).toString();
        return new JSONObject(Objects.requireNonNull(NetWorkUtil.post(url, reqBody, NetWorkUtil.webHeaders).body()).string()).optInt("code", -1);
    }

    /**
     * 置顶 / 取消置顶评论（对应网页端评论区管理）。
     *
     * <p>只能操作<b>自己管理的评论区</b>（视频 UP 主、合作稿 staff）里的<b>一级评论</b>；
     * 服务端一个评论区只有一个置顶位，已有置顶时再置顶别的会回 12029，
     * 置顶楼中楼/子评论回 12030。最终以服务端判定为准。
     *
     * @param top true=设为置顶（action=1），false=取消置顶（action=0）
     * @return 接口 code，0 表示成功
     */
    public static int setReplyTop(long oid, long rpid, int type, boolean top) throws IOException, JSONException {
        String url = "https://api.bilibili.com/x/v2/reply/top";
        String reqBody = new NetWorkUtil.FormData()
                .put("type", type)
                .put("oid", oid)
                .put("rpid", rpid)
                .put("action", top ? 1 : 0)
                .put("csrf", NetWorkUtil.getLoginCsrf())
                .toString();
        return new JSONObject(Objects.requireNonNull(NetWorkUtil.post(url, reqBody, NetWorkUtil.webHeaders).body()).string()).optInt("code", -1);
    }

    /** 置顶接口错误码转用户可读文案；空串表示交给通用「操作失败：code」兜底 */
    public static String topActionErrorMsg(int code) {
        switch (code) {
            case 12029: return "已有置顶评论，请先取消原置顶";
            case 12030: return "只能置顶一级评论";
            case -101: return "请先登录后再操作";
            case -403: return "权限不足";
            case -404: return "没有这条评论";
            default: return "";
        }
    }

    public static long getReplyCount(long oid, int type) throws IOException, JSONException {
        String json = NetWorkUtil.getJson("https://api.bilibili.com/x/v2/reply/count?oid=" + oid + "&type=" + type).toString();
        ApiResponse<ReplyCountData> resp = GsonUtil.fromJson(json, new com.google.gson.reflect.TypeToken<ApiResponse<ReplyCountData>>(){}.getType());
        return (resp != null && resp.data != null) ? resp.data.count : 0;
    }
}
