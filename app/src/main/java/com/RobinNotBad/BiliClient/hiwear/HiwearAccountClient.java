package com.RobinNotBad.BiliClient.hiwear;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import okhttp3.CookieJar;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Protocol;
import java.util.concurrent.TimeUnit;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;
import okhttp3.ResponseBody;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/** Explicit user-initiated requests only. The caller schedules these blocking calls on an I/O worker. */
final class HiwearAccountClient {
    private static final int MAX_RESPONSE = 64 * 1024;
    private static final MediaType JSON = MediaType.parse("application/json; charset=utf-8");
    private final OkHttpClient base;
    private final OkHttpClient accountTransport;
    static final String ACCOUNT_USER_AGENT = "Mozilla/5.0 (Linux; Android 12) BiliTerminal";

    // Only the fixture injects a synthetic interceptor. Production never borrows the Bili client.
    HiwearAccountClient(OkHttpClient base) {
        this.base=HiwearHttp.oneAttempt(base.newBuilder(),20).build();
        // Q100 account endpoint negotiation and bounded timeouts only. Keep the
        // same system trust, no redirects/replays, and the existing private jar.
        this.accountTransport=HiwearHttp.oneAttempt(base.newBuilder(),40)
                .protocols(Collections.singletonList(Protocol.HTTP_1_1))
                .connectTimeout(12,TimeUnit.SECONDS).readTimeout(18,TimeUnit.SECONDS).build();
    }

    static final class Result {
        final boolean success;
        final List<String> providers;
        final boolean challenge;
        final String failureMessage;
        Result(boolean s, boolean c, List<String> p) { this(s,c,p,null); }
        Result(boolean s, boolean c, List<String> p, String failureMessage) {
            success = s; challenge = c; providers = Collections.unmodifiableList(p);
            this.failureMessage = failureMessage;
        }
    }

    Result login(HiwearSessions.Handle owner, String password, String provider, String code) throws IOException {
        return login(owner,password,provider,code,new HiwearCallSlot());
    }

    Result login(HiwearSessions.Handle owner,String password,String provider,String code,HiwearCallSlot slot)throws IOException {
        if(!owner.maySubmit(provider,code) || slot.cancelled())throw new IOException("登录请求已失效");
        try {
            JSONObject json = post(owner, "login", owner.loginParams(password, provider, code),slot);
            if (!owner.isCurrent() || slot.cancelled()) throw new IOException("登录请求已失效");
            List<String> ids = new ArrayList<>();
            if (Boolean.TRUE.equals(json.opt("tfaRequired"))) {
                // Expose only code-capable ids, not an unsupported passkey as an OTP.
                JSONArray arr = json.optJSONArray("providers");
                if (arr != null) for (int i = 0; i < Math.min(16, arr.length()); i++) {
                    JSONObject p = arr.optJSONObject(i);
                    if(p==null || !(p.opt("id") instanceof String))continue;
                    String id = p.optString("id","");
                    if (!id.matches("[A-Za-z0-9_.-]{1,64}")) continue;
                    // Q100's parser permits an omitted legacy type. Interpret
                    // only an exact known code-capable id, never an unknown
                    // provider, null/malformed type or explicitly non-code type.
                    Object wireType=p.opt("type");
                    String type=!p.has("type")?id:wireType instanceof String?
                            ((String)wireType).toLowerCase(java.util.Locale.US):"";
                    if(!("code".equals(type)||"email".equals(type)||"totp".equals(type)||"app".equals(type)||"backup".equals(type)))continue;
                    if (!ids.contains(id)) ids.add(id);
                }
                String selected = json.optString("providerId","");
                if (ids.remove(selected)) ids.add(0, selected);
                if(!owner.challenge(ids)) {owner.abandon();return new Result(false,false,new ArrayList<>(),
                        "当前没有可输入验证码的两步验证方式。请在 HiWear 检查验证方式后重试。");}
                return new Result(false, true, ids);
            }
            JSONObject user = json.optJSONObject("user");
            String name = user == null || !(user.opt("username") instanceof String)
                    ? "" : user.optString("username", "");
            String userId = user == null ? "" : HiwearSessions.userId(user.opt("id"));
            String alias = user == null ? "" : HiwearSessions.userId(user.opt("userId"));
            if (userId.isEmpty()) userId=alias;
            else if (!alias.isEmpty() && !alias.equals(userId)) userId="";
            boolean success = Boolean.TRUE.equals(json.opt("result")) && owner.stageConfirmation(name,userId);
            if (!success) owner.abandon();
            // Only known static meaning, never arbitrary server text or exception.
            String failure = Boolean.FALSE.equals(json.opt("result"))
                    && "请求的用户未找到。".equals(json.opt("resultText"))
                    ? "未找到 HiWear 用户名或邮箱，请检查后重试。" : null;
            return new Result(success, false, ids, failure);
        } catch (JSONException | IOException bad) {
            owner.abandon();
            throw new IOException("HiWear 登录未完成");
        }
    }

    /** Clears local state synchronously before returning a worker-only remote logout request. */
    void finishLogout(HiwearSessions.RetiredSession retired) throws IOException {
        if(!retired.hasSession())throw new IOException("没有可确认的远程会话");
        try {
            if(!Boolean.TRUE.equals(post(retired,"logout",new JSONObject(),new HiwearCallSlot()).opt("result"))
                    || !retired.didSendSession())throw new IOException("未确认");
        }
        catch (JSONException | IOException failed) { throw new IOException("已退出本机；服务端退出未确认"); }
    }

    enum Action { PROFILE, LIKE, UNLIKE }

    static final class Receipt {
        final String message;
        final byte[] avatar;
        final int count;
        Receipt(String message, byte[] avatar, int count) {
            this.message = message;
            this.avatar = avatar;
            this.count = count;
        }
    }

    Receipt interact(HiwearSessions.Handle owner, HiwearAttachmentCatalog.Notice notice,
                    Action action, HiwearCallSlot slot) throws IOException, JSONException {
        requireOwner(owner, slot);
        if (action == Action.PROFILE) {
            String name = owner.displayName();
            String ownerId = owner.displayUserId();
            JSONObject params = ownerId.isEmpty() ? new JSONObject().put("username", name)
                    : new JSONObject().put("userId", ownerId);
            JSONObject info = post(owner, "getUserInfo", params, slot);
            requireOwner(owner, slot);
            String profileId = HiwearSessions.userId(info.opt("id"));
            if (!Boolean.TRUE.equals(info.opt("result")) || !name.equals(info.opt("username"))
                    || (!ownerId.isEmpty() && !ownerId.equals(profileId)))
                throw new IOException("资料身份不符");
            String title = info.optString("displayText", "").trim();
            String id = info.optString("id", "");
            String summary = name + (id.matches("[1-9][0-9]{0,18}") ? " · ID " + id : "")
                    + (title.isEmpty() ? "" : "\n" + title.substring(0, Math.min(128, title.length())))
                    + "\n发帖 " + info.optInt("postCount", 0)
                    + " · 奖杯 " + info.optInt("trophyPoints", 0);
            long registered = info.optLong("registrationTime", 0);
            if (registered > 0) summary += "\n注册于 " + java.text.DateFormat.getDateInstance()
                    .format(new java.util.Date(registered));
            if (info.opt("isOnline") instanceof Boolean)
                summary += info.getBoolean("isOnline") ? " · 在线" : " · 离线";
            long last = info.optLong("lastActivityTime", 0);
            if (last > 0) summary += "\n最后活跃 " + java.text.DateFormat.getDateTimeInstance()
                    .format(new java.util.Date(last));
            byte[] avatar = null;
            try { avatar = HiwearPublicFiles.avatar(base, info.optString("iconUrl", ""), slot); }
            catch (IOException unavailable) { /* Optional image, keep the verified text. */ }
            requireOwner(owner, slot);
            return new Receipt(summary, avatar, -1);
        }
        if (notice == null) throw new IOException("缺少公告");
        // Only this explicit account action may query the viewer's reaction with credentials.
        JSONObject params = new JSONObject().put("topicId", notice.topic)
                .put("startNum", notice.floor).put("lastNum", notice.floor);
        JSONObject thread = post(owner, "getThread", params, slot);
        JSONObject post = HiwearAttachmentCatalog.verifiedPost(thread, notice);
        boolean like = action == Action.LIKE;
        if (!Boolean.valueOf(!like).equals(post.opt("isLiked"))
                || (like && !Boolean.TRUE.equals(post.opt("canLike"))))
            throw new IOException("点赞状态不符");
        JSONObject reaction = new JSONObject().put("postId", String.valueOf(notice.post));
        if (like) reaction.put("reactionId", 1);
        requireOwner(owner, slot);
        JSONObject changed = post(owner, like ? "likePost" : "unlikePost", reaction, slot);
        requireOwner(owner, slot);
        if (!Boolean.TRUE.equals(changed.opt("result")) || !Boolean.valueOf(like).equals(changed.opt("isLiked"))
                || !(changed.opt("likeCount") instanceof Integer) || changed.getInt("likeCount") < 0)
            throw new IOException("点赞未确认");
        int count = changed.getInt("likeCount");
        return new Receipt((like ? "已点赞" : "已取消赞") + " · 赞 " + count, null, count);
    }

    private static void requireOwner(HiwearSessions.Handle owner, HiwearCallSlot slot) throws IOException {
        if (!owner.signedIn() || slot.cancelled()) throw new IOException("账号操作已失效");
    }

    private JSONObject post(CookieJar jar, String method, JSONObject params,HiwearCallSlot slot) throws IOException, JSONException {
        boolean account = "login".equals(method) || "logout".equals(method) || "getUserInfo".equals(method);
        Request.Builder request = new Request.Builder().url("https://bbs.hiwear.net/forumcopilot.php")
                .header("Accept", "application/json").post(RequestBody.create(JSON,
                        new JSONObject().put("method", method).put("params",params).toString()));
        if(account) request.header("User-Agent",ACCOUNT_USER_AGENT).header("Referer","https://bbs.hiwear.net/");
        okhttp3.Call call=(account?accountTransport:base).newBuilder().cookieJar(jar).build().newCall(request.build());
        slot.attach(call);
        try (Response response = call.execute()) {
            ResponseBody b = response.body();
            if (response.code()!=200 || b == null || b.contentLength() > MAX_RESPONSE ||
                    b.source().request(MAX_RESPONSE + 1L)) throw new IOException("HiWear 响应无效");
            return new JSONObject(b.string());
        }finally{slot.done(call);}
    }
}
