package com.RobinNotBad.BiliClient.api;

import android.text.TextUtils;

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
        // Only a successful, non-empty first page with incompatible cursor schema
        // may try the existing unsigned cursor endpoint. Denials never set this flag.
        private boolean incompatibleCursor;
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
        return getRepliesLazy(oid, rpid, pagination, type, sort, replyArrayList, useWbi,
                NetWorkUtil.getAccountGeneration());
    }

    private static ReplyResult getRepliesLazy(long oid, long rpid, String pagination, int type, int sort,
                                               List<Reply> replyArrayList, boolean useWbi, long generation)
            throws IOException, JSONException {
        if (generation != NetWorkUtil.getAccountGeneration()) return ReplyResult.netError("会话已变更");
        NetWorkUtil.FormData reqData = new NetWorkUtil.FormData().setUrlParam(true)
                .put("type", type).put("oid", oid).put("plat", 1).put("web_location", "1315875").put("mode", sort);
        reqData.put("pagination_str", new JSONObject().put("offset", TextUtils.isEmpty(pagination) ? "" : pagination));
        if (rpid > 0) reqData.put("seek_rpid", rpid);
        //useWbi=true 走需 WBI 签名的 /x/v2/reply/wbi/main；useWbi=false 走无需签名的 /x/v2/reply/main 作为降级
        String path = useWbi ? "/x/v2/reply/wbi/main" : "/x/v2/reply/main";
        String url = "https://api.bilibili.com" + path + reqData;
        String endpoint = path + "?type=" + type + "&mode=" + sort;
        String finalUrl;
        try {
            finalUrl = useWbi ? ConfInfoApi.signWBIForComment(url, generation) : url;
        } catch (IOException | JSONException | RuntimeException ex) {
            // A failed signing/key request is not permission to try an unsigned endpoint.
            ReplyResult err = ReplyResult.netError("评论签名暂不可用");
            err.endpoint = endpoint;
            return err;
        }
        if (generation != NetWorkUtil.getAccountGeneration()) return ReplyResult.netError("会话已变更");
        JSONObject root;
        try {
            root = requestCommentPage(finalUrl, generation, false);
        } catch (ReplyReadRejected rejected) {
            ReplyResult err = ReplyResult.apiError(rejected.code, "评论接口拒绝请求");
            err.endpoint = endpoint;
            err.detail = "endpoint=" + endpoint + "\nHTTP " + rejected.httpStatus + " / code=" + rejected.code;
            return err;
        }
        Logu.d("ReplyApi", "getRepliesLazy " + (useWbi ? "wbi" : "nowbi"));

        JSONObject data = root.optJSONObject("data");
        if (data == null) {
            ReplyResult err = ReplyResult.netError("data 字段缺失");
            err.endpoint = endpoint;
            return err;
        }
        JSONObject cursor = data.optJSONObject("cursor");
        if (cursor == null) {
            ReplyResult err = ReplyResult.netError("cursor 字段缺失");
            err.endpoint = endpoint;
            err.incompatibleCursor = rpid <= 0 && TextUtils.isEmpty(pagination)
                    && hasIdentifiedReply(data.optJSONArray("replies"));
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
        ok.allCount = nonnegativeLongOrUnknown(cursor.opt("all_count"));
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
        fillTopReplies(oid, type, sort, out, NetWorkUtil.getAccountGeneration());
    }

    public static void fillTopReplies(long oid, int type, int sort, List<Reply> out, long accountGeneration) {
        if (out == null || oid <= 0 || accountGeneration != NetWorkUtil.getAccountGeneration()) return;
        NetWorkUtil.FormData reqData = new NetWorkUtil.FormData().setUrlParam(true)
                .put("type", type).put("oid", oid).put("plat", 1)
                .put("web_location", "1315875").put("mode", sort);
        try {
            reqData.put("pagination_str", new JSONObject().put("offset", ""));
        } catch (JSONException ignored) {
            return;
        }
        // A successful empty top list is authoritative, and a denial is terminal.
        // Never probe another endpoint merely because it might show more comments.
        try {
            String url = ConfInfoApi.signWBIForComment("https://api.bilibili.com/x/v2/reply/wbi/main" + reqData, accountGeneration);
            if (accountGeneration != NetWorkUtil.getAccountGeneration()) return;
            JSONObject root = requestCommentPage(url, accountGeneration, false);
            if (accountGeneration != NetWorkUtil.getAccountGeneration()) return;
            JSONObject data = root.optJSONObject("data");
            JSONArray topReplies = data != null ? data.optJSONArray("top_replies") : null;
            if (topReplies != null) analyzeReplyArray(true, topReplies, out);
        } catch (Exception ex) {
            Logu.w("ReplyApi", "fillTopReplies failed: " + ex.getClass().getSimpleName());
        }
    }

    // Do not treat placeholders or broken rows as evidence that the server allowed
    // an ordinary comment read. A valid root identity and real content are required.
    private static boolean hasIdentifiedReply(JSONArray rows) {
        if (rows == null) return false;
        for (int i = 0; i < rows.length(); i++) {
            JSONObject row = rows.optJSONObject(i);
            if (row == null) continue;
            Object id = row.opt("rpid");
            if (!(id instanceof Number) && !(id instanceof String)) continue;
            try {
                if (Long.parseLong(id.toString()) <= 0) continue;
            } catch (NumberFormatException invalid) {
                continue;
            }
            JSONObject content = row.optJSONObject("content");
            if (content == null) continue;
            Object message = content.opt("message");
            if (message instanceof String && !((String) message).trim().isEmpty()) return true;
            JSONArray pictures = content.optJSONArray("pictures");
            if (pictures != null) for (int j = 0; j < pictures.length(); j++) {
                JSONObject picture = pictures.optJSONObject(j);
                if (picture == null) continue;
                Object src = picture.opt("img_src"), url = picture.opt("img_url");
                if ((src instanceof String && !((String) src).trim().isEmpty())
                        || (url instanceof String && !((String) url).trim().isEmpty())) return true;
            }
        }
        return false;
    }

    private static final class ReplyReadRejected extends IOException {
        final int code, httpStatus;
        ReplyReadRejected(int code, int httpStatus) {
            this.code = code;
            this.httpStatus = httpStatus;
        }
    }

    private static Integer readCommentCode(JSONObject json) {
        if (json == null) return null;
        Object raw = json.opt("code");
        if (raw instanceof Number) {
            double value = ((Number) raw).doubleValue();
            if (value >= Integer.MIN_VALUE && value <= Integer.MAX_VALUE && value == (int) value)
                return (int) value;
        } else if (raw instanceof String) {
            try { return Integer.valueOf((String) raw); } catch (NumberFormatException ignored) { }
        }
        return null;
    }

    /** Preserve HTTP status and Bilibili business codes before considering retry/fallback. */
    private static JSONObject requestCommentPage(String url, long generation, boolean legacy) throws IOException, JSONException {
        try (Response response = NetWorkUtil.getCommentApiOnce(url, generation, legacy)) {
            if (generation != NetWorkUtil.getAccountGeneration())
                throw new java.io.InterruptedIOException("评论会话已变更");
            JSONObject json = null;
            ResponseBody body = response.body();
            if (body != null) {
                try {
                    json = new JSONObject(body.string());
                } catch (JSONException malformed) {
                    if (response.isSuccessful()) throw malformed;
                    if (legacy) throw new ReplyReadRejected(response.code(), response.code());
                } catch (IOException unreadable) {
                    // A broken denial body must not erase the known HTTP status.
                    if ((legacy && !response.isSuccessful()) || (response.code() >= 400 && response.code() < 500))
                        throw new ReplyReadRejected(response.code(), response.code());
                    throw unreadable;
                }
            }
            Integer code = readCommentCode(json);
            if (code != null && code != 0)
                throw new ReplyReadRejected(code, response.code());
            if (!response.isSuccessful()) {
                // A gateway/server failure may merit a retry of the SAME request.
                // HTTP 4xx (including 401/403/412/429), redirects and business errors do not.
                if (!legacy && response.code() >= 500 && response.code() < 600)
                    throw new IOException("评论服务暂不可用");
                throw new ReplyReadRejected(response.code(), response.code());
            }
            if (code == null) throw new JSONException("评论返回格式异常");
            return json;
        }
    }

    /** 调试详情用的原文截断：太长会撑爆详情页，也会把整页 JSON 塞进日志 */
    private static String truncateForDetail(String s) {
        if (s == null) return "(null)";
        return s.length() <= 800 ? s : s.substring(0, 800) + "…（共 " + s.length() + " 字符）";
    }

    /** One bounded transport retry on the signed endpoint; never retry a business denial. */
    private static ReplyResult tryWithRetry(boolean useWbi, long oid, long rpid, String pagination,
                                            int type, int sort, List<Reply> out, long accountGeneration) {
        for (int attempt = 0; ; attempt++) {
            if (Thread.currentThread().isInterrupted() || accountGeneration != NetWorkUtil.getAccountGeneration()) {
                return ReplyResult.netError("请求中断或会话已变更");
            }
            List<Reply> page = new ArrayList<>();
            try {
                ReplyResult result = getRepliesLazy(oid, rpid, pagination, type, sort, page, useWbi, accountGeneration);
                if (accountGeneration != NetWorkUtil.getAccountGeneration()) {
                    return ReplyResult.netError("会话已变更");
                }
                if (result.isSuccess()) out.addAll(page);
                return result;
            } catch (JSONException malformed) {
                // HTML or malformed JSON may be a risk-control page. Do not probe another API.
                return ReplyResult.netError("评论返回格式异常");
            } catch (IOException transport) {
                if (!useWbi || attempt >= 1 || transport instanceof java.io.InterruptedIOException
                        || Thread.currentThread().isInterrupted()
                        || accountGeneration != NetWorkUtil.getAccountGeneration()) {
                    return ReplyResult.netError("评论网络请求失败");
                }
                try {
                    Thread.sleep(1000L);
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    return ReplyResult.netError("请求被中断");
                }
            }
        }
    }

    /**
     * Preserve the normal signed cursor route. A non-empty successful first page with
     * incompatible cursor metadata may try the existing unsigned cursor route once.
     * Never restart a continuation at page one or change endpoint after a denial.
     */
    private static final String SIGNED_CURSOR = "wbi:";
    private static final String UNSIGNED_CURSOR = "plain:";

    @NonNull
    public static ReplyResult getRepliesLazyWithRetry(long oid, long rpid, String pagination, int type, int sort, List<Reply> replyArrayList) {
        return getRepliesCursorForGeneration(oid, rpid, pagination, type, sort, replyArrayList,
                NetWorkUtil.getAccountGeneration());
    }

    private static ReplyResult getRepliesCursorForGeneration(long oid, long rpid, String pagination,
            int type, int sort, List<Reply> replyArrayList, long generation) {
        // Once a page is accepted, keep its endpoint for the lifetime of this
        // cursor. The route prefix is internal; never send it to the server.
        boolean useWbi = pagination == null || !pagination.startsWith(UNSIGNED_CURSOR);
        String offset = pagination;
        if (!useWbi) offset = pagination.substring(UNSIGNED_CURSOR.length());
        else if (pagination != null && pagination.startsWith(SIGNED_CURSOR))
            offset = pagination.substring(SIGNED_CURSOR.length());
        ReplyResult result = tryWithRetry(useWbi, oid, rpid, offset, type, sort, replyArrayList, generation);
        if (useWbi && result.incompatibleCursor && rpid <= 0 && TextUtils.isEmpty(pagination)
                && !Thread.currentThread().isInterrupted() && generation == NetWorkUtil.getAccountGeneration()) {
            Logu.w("ReplyApi", "首屏游标格式不兼容，尝试一次原有无签名接口");
            useWbi = false;
            result = tryWithRetry(false, oid, rpid, offset, type, sort, replyArrayList, generation);
        }
        if (result.isSuccess() && !result.isEnd())
            result.nextOffset = (useWbi ? SIGNED_CURSOR : UNSIGNED_CURSOR) + result.nextOffset;
        return result;
    }

    /**
     * One ordinary list generation owns its protocol, account and cursor. The old six-argument
     * entry remains WBI-first, including opaque server offsets beginning with "p:".
     * Legacy pagination is selected explicitly by ReplyFragment only at a fresh non-seek load.
     */
    @NonNull
    public static ReplyResult getRepliesForGeneration(long oid, long rpid, String cursor, int type,
            int sort, List<Reply> out, boolean legacy, boolean firstPage, long generation) {
        if (generation != NetWorkUtil.getAccountGeneration() || Thread.currentThread().isInterrupted())
            return ReplyResult.netError("评论请求或会话已变更");
        if (legacy && rpid <= 0) return readLegacyPage(oid, cursor, type, sort, out, firstPage, generation);
        return getRepliesCursorForGeneration(oid, rpid, cursor, type, sort, out, generation);
    }

    private static final String LEGACY_CURSOR = "p:";
    private static final int LEGACY_PAGE_SIZE = 20;

    private static int legacyPageNumber(String cursor, boolean firstPage) {
        if (firstPage) return TextUtils.isEmpty(cursor) ? 1 : -1;
        if (cursor == null || !cursor.startsWith(LEGACY_CURSOR)) return -1;
        String number = cursor.substring(LEGACY_CURSOR.length());
        try {
            int page = Integer.parseInt(number);
            // No whitespace, signs, leading zeros, opaque tokens, reset to page one or overflow.
            return page >= 2 && Integer.toString(page).equals(number) ? page : -1;
        } catch (NumberFormatException ex) {
            return -1;
        }
    }

    private static long nonnegativeLongOrUnknown(Object value) {
        if (!(value instanceof Number) && !(value instanceof String)) return -1;
        try {
            long n = Long.parseLong(value.toString());
            return n >= 0 ? n : -1;
        } catch (NumberFormatException invalid) { return -1; }
    }

    private static long optionalLegacyCount(JSONObject page, String field) throws JSONException {
        if (!page.has(field) || page.isNull(field)) return -1;
        long n = nonnegativeLongOrUnknown(page.opt(field));
        if (n < 0) throw new JSONException("旧版评论计数格式异常");
        return n;
    }

    private static Reply parseLegacyRoot(JSONObject row, long oid, int type, boolean pinned) throws JSONException {
        if (row == null || nonnegativeLongOrUnknown(row.opt("rpid")) <= 0
                || row.optJSONObject("content") == null
                || (row.has("oid") && nonnegativeLongOrUnknown(row.opt("oid")) != oid)
                || (row.has("type") && nonnegativeLongOrUnknown(row.opt("type")) != type)
                || (row.has("root") && nonnegativeLongOrUnknown(row.opt("root")) != 0))
            throw new JSONException("旧版评论行格式异常");
        if (!hasIdentifiedReply(new JSONArray().put(row)))
            throw new JSONException("旧版评论正文格式异常");
        Reply reply = new Reply(true, row);
        // Missing oid is an old response convention; the accepted page belongs to this exact oid.
        reply.oid = oid;
        if (pinned) reply.setTopFlag(true);
        return reply;
    }

    private static void addLegacyRows(JSONObject data, String field, boolean required,
                                      long oid, int type, boolean pinned, List<Reply> rows)
            throws JSONException {
        if (!data.has(field)) {
            if (required) throw new JSONException("旧版评论列表缺失");
            return;
        }
        if (data.isNull(field)) return; // explicit null is the endpoint's valid empty list
        JSONArray array = data.optJSONArray(field);
        if (array == null) throw new JSONException("旧版评论列表格式异常");
        for (int i = 0; i < array.length(); i++)
            rows.add(parseLegacyRoot(array.optJSONObject(i), oid, type, pinned));
    }

    private static ReplyResult parseLegacyPage(JSONObject root, long oid, int type, int pn,
                                               List<Reply> out) throws JSONException {
        JSONObject data = root.optJSONObject("data");
        JSONObject page = data == null ? null : data.optJSONObject("page");
        if (page == null || nonnegativeLongOrUnknown(page.opt("num")) != pn)
            throw new JSONException("旧版评论页码不匹配");
        long size = nonnegativeLongOrUnknown(page.opt("size"));
        if (size <= 0 || size > LEGACY_PAGE_SIZE) throw new JSONException("旧版评论页大小异常");
        // count describes root pagination, acount the aggregate, never substitute one for the other.
        long rootCount = optionalLegacyCount(page, "count"), total = optionalLegacyCount(page, "acount");
        List<Reply> rows = new ArrayList<>();
        if (pn == 1) {
            Object upper = data.opt("upper");
            if (upper != null && upper != JSONObject.NULL) {
                if (!(upper instanceof JSONObject)) throw new JSONException("旧版置顶格式异常");
                Object top = ((JSONObject) upper).opt("top");
                if (top != null && top != JSONObject.NULL) {
                    if (!(top instanceof JSONObject)) throw new JSONException("旧版置顶格式异常");
                    rows.add(parseLegacyRoot((JSONObject) top, oid, type, true));
                }
            }
            addLegacyRows(data, "top_replies", false, oid, type, true, rows);
        }
        int pinned = rows.size();
        addLegacyRows(data, "replies", true, oid, type, false, rows);
        int ordinary = rows.size() - pinned;
        if ((ordinary > 0 && rootCount == 0) || (total == 0 && !rows.isEmpty())
                || (rootCount >= 0 && total >= 0 && rootCount > total))
            throw new JSONException("旧版评论页总量不一致");
        boolean end = ordinary == 0 || (rootCount >= 0 && ((long) pn * size) >= rootCount);
        if (!end && pn == Integer.MAX_VALUE) throw new JSONException("旧版评论页码已达上限");
        ReplyResult result = end ? ReplyResult.end() : ReplyResult.hasMore(LEGACY_CURSOR + (pn + 1));
        result.allCount = total;
        result.detail = "旧版分页 pn=" + pn + "，收到 " + ordinary + " 条主评论";
        // Keep duplicate returned roots for the existing honest preview tally; display dedup
        // happens in ReplyFragment before UI append. Do not commit a partially parsed page.
        out.addAll(rows);
        return result;
    }

    private static ReplyResult readLegacyPage(long oid, String cursor, int type, int sort, List<Reply> out,
                                              boolean firstPage, long generation) {
        int pn = legacyPageNumber(cursor, firstPage);
        if (oid <= 0 || type <= 0 || pn < 1 || (sort != 2 && sort != 3))
            return ReplyResult.netError("旧版评论分页参数异常");
        String endpoint = "/x/v2/reply?pn=" + pn + "&type=" + type + "&sort=" + (sort == 2 ? 0 : 1);
        String url = "https://api.bilibili.com" + endpoint + "&oid=" + oid + "&ps=" + LEGACY_PAGE_SIZE;
        for (int attempt = 0; ; attempt++) {
            ReplyResult result;
            List<Reply> staged = new ArrayList<>();
            try {
                if (generation != NetWorkUtil.getAccountGeneration() || Thread.currentThread().isInterrupted())
                    return ReplyResult.netError("评论请求或会话已变更");
                result = parseLegacyPage(requestCommentPage(url, generation, true), oid, type, pn, staged);
                if (generation != NetWorkUtil.getAccountGeneration())
                    return ReplyResult.netError("评论会话已变更");
                out.addAll(staged);
            } catch (ReplyReadRejected rejected) {
                result = ReplyResult.apiError(rejected.code, "旧版评论接口拒绝请求");
                result.detail = "HTTP " + rejected.httpStatus + " / code=" + rejected.code;
            } catch (JSONException malformed) {
                result = ReplyResult.netError("旧版评论返回格式异常");
            } catch (IOException transport) {
                if (attempt == 0 && !(transport instanceof java.io.InterruptedIOException)
                        && !(transport instanceof javax.net.ssl.SSLException)
                        && generation == NetWorkUtil.getAccountGeneration()
                        && !Thread.currentThread().isInterrupted()) {
                    try { Thread.sleep(1000L); }
                    catch (InterruptedException canceled) {
                        Thread.currentThread().interrupt();
                        return ReplyResult.netError("评论请求已取消");
                    }
                    continue; // at most once, same exact URL and account
                }
                result = ReplyResult.netError("旧版评论网络请求失败");
            } catch (RuntimeException malformed) {
                result = ReplyResult.netError("旧版评论返回格式异常");
            }
            result.endpoint = endpoint;
            return result;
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

    public static final class SendResult {
        public final int code;
        public final Reply reply;
        public final String errorText;

        SendResult(JSONObject result, boolean nested) {
            code = result.optInt("code", -1);
            errorText = ReplySendError.format(code, result.opt("message"), result.opt("msg"));
            JSONObject data = result.optJSONObject("data");
            JSONObject json = data != null ? data.optJSONObject("reply") : null;
            Reply parsed = null;
            // A successful post can lack a usable card. Never turn that into a retry.
            if (code == 0 && json != null) {
                try { parsed = new Reply(nested, json); } catch (Exception ignored) {}
            }
            reply = parsed;
        }
    }

    public static SendResult sendReply(long oid, long root, long parent, String text, int type) throws IOException, JSONException {
        return sendReply(oid, root, parent, text, type, null);
    }

    /**
     * 带图评论同样走 /x/v2/reply/add 表单接口，pictures 以 JSON 数组字符串随表单提交
     * （元素为 img_src/img_width/img_height/img_size，与 web 端一致），图片需先经
     * ImageApi.uploadImage 上传图床。
     * 注意：不存在 /x/v2/reply/create 这个 POST 路由——访问它会拿到 B 站 HTML 错误页
     * （"出错啦!"），JSON 解析即抛 "Value <!DOCTYPE" 异常。
     */
    public static SendResult sendReply(long oid, long root, long parent, String text, int type, JSONArray pictures) throws IOException, JSONException {
        String url = "https://api.bilibili.com/x/v2/reply/add";
        String arg = sendForm(oid, root, parent, text, type, pictures, NetWorkUtil.getLoginCsrf());
        JSONObject result = parsePostJson(NetWorkUtil.post(url, arg, NetWorkUtil.webHeaders).body());
        return new SendResult(result, root != 0);
    }

    static String sendForm(long oid, long root, long parent, String text, int type, JSONArray pictures, String csrf) {
        boolean hasPictures = pictures != null && pictures.length() > 0;
        return "oid=" + oid + "&type=" + type + (root == 0 ? "" : ("&root=" + root + "&parent=" + parent))
                // 参数值必须编码，避免评论中的 &/+/% 截断或改写参数。
                + "&message=" + NetWorkUtil.urlEncode(text == null ? "" : text)
                + (hasPictures ? "&pictures=" + NetWorkUtil.urlEncode(pictures.toString()) : "")
                + "&jsonp=jsonp&csrf=" + csrf;
    }

    public static SendResult sendReply(long oid, long root, long parent, String text) throws IOException, JSONException {
        return sendReply(oid, root, parent, text, REPLY_TYPE_VIDEO);
    }

    public static SendResult sendDynamicReply(long oid, long root, long parent, String text) throws IOException, JSONException {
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
        return getReplyCount(oid, type, NetWorkUtil.getAccountGeneration());
    }

    public static long getReplyCount(long oid, int type, long generation) throws IOException, JSONException {
        JSONObject root = NetWorkUtil.getCommentMetadataJson(
                "https://api.bilibili.com/x/v2/reply/count?oid=" + oid + "&type=" + type, generation);
        Integer code = readCommentCode(root);
        JSONObject data = root.optJSONObject("data");
        return code != null && code == 0 && data != null ? nonnegativeLongOrUnknown(data.opt("count")) : -1;
    }
}
