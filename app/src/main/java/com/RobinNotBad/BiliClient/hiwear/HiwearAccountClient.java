package com.RobinNotBad.BiliClient.hiwear;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import okhttp3.CookieJar;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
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

    // Only the fixture injects a synthetic interceptor. Production never borrows the Bili client.
    HiwearAccountClient(OkHttpClient base) {
        this.base=HiwearHttp.oneAttempt(base.newBuilder(),20).build();
    }

    static final class Result {
        final boolean success;
        final List<String> providers;
        final boolean challenge;
        Result(boolean s, boolean c, List<String> p) {
            success = s; challenge = c; providers = Collections.unmodifiableList(p);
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
                    if(p==null || !(p.opt("id") instanceof String) || !(p.opt("type") instanceof String))continue;
                    String type=p.optString("type","").toLowerCase(java.util.Locale.US);
                    if(!("code".equals(type)||"email".equals(type)||"totp".equals(type)||"app".equals(type)||"backup".equals(type)))continue;
                    String id = p.optString("id","");
                    if (id.matches("[A-Za-z0-9_.-]{1,64}") && !ids.contains(id)) ids.add(id);
                }
                String selected = json.optString("providerId","");
                if (ids.remove(selected)) ids.add(0, selected);
                if(!owner.challenge(ids)) {owner.abandon();return new Result(false,false,new ArrayList<>());}
                return new Result(false, true, ids);
            }
            JSONObject user = json.optJSONObject("user");
            String name = user == null || !(user.opt("username") instanceof String)
                    ? "" : user.optString("username", "");
            boolean success = Boolean.TRUE.equals(json.opt("result")) && owner.stageConfirmation(name);
            if (!success) owner.abandon();
            return new Result(success, false, ids);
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

    /** Q100 #264 getUserInfo is public. No session or server-provided image URL is needed. */
    String publicProfile(HiwearSessions.Handle owner, HiwearCallSlot slot) throws IOException {
        String name=owner.displayName();
        if (name.isEmpty() || slot.cancelled()) throw new IOException();
        try {
            JSONObject data=post(CookieJar.NO_COOKIES,"getUserInfo",new JSONObject().put("username",name),slot);
            if (!owner.signedIn() || slot.cancelled() || !Boolean.TRUE.equals(data.opt("result"))
                    || !name.equals(data.opt("username"))) throw new IOException();
            String title=data.optString("displayText","");
            StringBuilder profile=new StringBuilder(name);
            if (!title.isEmpty() && title.length()<=80 && !title.matches("(?s).*[\\p{Cc}\\p{Cf}].*"))
                profile.append("\n").append(title);
            int posts=data.optInt("postCount",-1), points=data.optInt("trophyPoints",-1);
            if (posts>=0) profile.append("\n帖子：").append(posts);
            if (points>=0) profile.append("\n积分：").append(points);
            if (data.opt("isOnline") instanceof Boolean)
                profile.append(data.optBoolean("isOnline") ? "\n在线" : "\n离线");
            return profile.toString();
        } catch (JSONException error) { throw new IOException(); }
    }

    // Q100 #264: likePost toggles. Recheck the exact signed-in floor before writing once.
    HiwearForeground.Reaction reaction(HiwearSessions.Handle owner, HiwearAttachmentCatalog.Notice n,
                                      HiwearForeground.Reaction previous, HiwearCallSlot slot) throws IOException {
        if (!owner.signedIn() || slot.cancelled() || (previous != null &&
                (previous.owner != owner || previous.post != n.post))) throw new IOException();
        try {
            JSONObject params = new JSONObject().put("topicId", n.topic)
                    .put("startNum", n.floor).put("lastNum", n.floor);
            JSONObject data = HiwearAttachmentCatalog.verifiedPost(post(owner, "getThread", params, slot), n);
            if (!owner.signedIn() || slot.cancelled() || !(data.opt("isLiked") instanceof Boolean)
                    || (!data.getBoolean("isLiked") && !Boolean.TRUE.equals(data.opt("canLike"))))
                throw new IOException();
            if (previous != null) {
                if (data.getBoolean("isLiked") != previous.liked) throw new IOException();
                params = new JSONObject().put("postId", Long.toString(n.post));
                if (!previous.liked) params.put("reactionId", 1);
                data = post(owner, previous.liked ? "unlikePost" : "likePost", params, slot);
                if (!Boolean.TRUE.equals(data.opt("result")) || !(data.opt("isLiked") instanceof Boolean)
                        || data.getBoolean("isLiked") == previous.liked) throw new IOException();
            }
            if (!owner.signedIn() || slot.cancelled() || !(data.opt("likeCount") instanceof Integer)
                    || data.getInt("likeCount") < 0) throw new IOException();
            return new HiwearForeground.Reaction(owner,n.post,data.getBoolean("isLiked"),data.getInt("likeCount"));
        } catch (JSONException error) { throw new IOException(); }
    }

    private JSONObject post(CookieJar jar, String method, JSONObject params,HiwearCallSlot slot) throws IOException, JSONException {
        Request r = new Request.Builder().url("https://bbs.hiwear.net/forumcopilot.php")
                .header("Accept", "application/json").post(RequestBody.create(JSON,
                        new JSONObject().put("method", method).put("params",params).toString())).build();
        okhttp3.Call call=base.newBuilder().cookieJar(jar).build().newCall(r);
        slot.attach(call);
        try (Response response = call.execute()) {
            ResponseBody b = response.body();
            if (response.code()!=200 || b == null || b.contentLength() > MAX_RESPONSE ||
                    b.source().request(MAX_RESPONSE + 1L)) throw new IOException("HiWear 响应无效");
            return new JSONObject(b.string());
        }finally{slot.done(call);}
    }
}
