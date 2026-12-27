package com.RobinNotBad.BiliClient.hiwear;

import com.RobinNotBad.BiliClient.api.HiwearAnnouncementApi;
import com.RobinNotBad.BiliClient.model.HiwearAnnouncement;
import com.RobinNotBad.BiliClient.util.HiwearAnnouncementParser;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import okhttp3.*;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/** Only an explicit query for ONE previously displayed, still-verified HiWear announcement.
 * No general URLs/body links, alternate destinations or background fetching. */
final class HiwearAttachmentCatalog {
    private static final int MAX_RESPONSE=128*1024, MAX_ATTACHMENTS=24;
    private final OkHttpClient base;
    HiwearAttachmentCatalog(OkHttpClient transport){base=HiwearHttp.oneAttempt(transport.newBuilder(),20).build();}

    static final class Notice {
        final long topic,post;
        final int floor;
        final String author,number;
        Notice(long topic,long post,int floor,String author,String number) {
            if(topic!=HiwearAnnouncementApi.ANNOUNCEMENT_TOPIC_ID || post<=0 || floor<1 || floor>10000000 ||
                    !HiwearAnnouncementApi.isAllowedAuthor(author) || number==null || number.trim().isEmpty() || number.length()>128)
                throw new IllegalArgumentException("公告身份无效");
            this.topic=topic;this.post=post;this.floor=floor;this.author=author;this.number=number;
        }
        static Notice from(HiwearAnnouncement item) {
            if(item==null || !item.formatValid)throw new IllegalArgumentException("公告身份无效");
            return new Notice(item.topicId,item.postId,item.floor,item.authorName,item.number);
        }
    }
    static final class Attachment {
        final long id,bytes;
        final String name,mime;
        private final String href; // Never displayed, logged, exported, or put into an Intent.
        private final HiwearSessions.Handle owner;
        private final boolean authenticated;
        private Attachment(long id,long bytes,String name,String mime,String href,HiwearSessions.Handle owner) {
            this.id=id;this.bytes=bytes;this.name=name;this.mime=mime;this.href=href;this.owner=owner;this.authenticated=owner.signedIn();
        }
        String href(){return href;}
        boolean belongsTo(HiwearSessions.Handle h){return h==owner && h.canAccessAttachments() && h.signedIn()==authenticated;}
    }

    List<Attachment> read(Notice notice,HiwearSessions.Handle h,HiwearCallSlot slot)throws IOException {
        if(notice==null || !h.canAccessAttachments() || slot.cancelled())throw new IOException("附件查询已失效");
        final boolean signed=h.signedIn();
        try {
            JSONObject params=new JSONObject().put("topicId",notice.topic).put("startNum",notice.floor).put("lastNum",notice.floor);
            JSONObject body=new JSONObject().put("method","getThread").put("params",params);
            Request req=new Request.Builder().url(HiwearAnnouncementApi.ENDPOINT).post(RequestBody.create(
                    MediaType.parse("application/json; charset=utf-8"),body.toString())).header("Accept","application/json").build();
            Call call=base.newBuilder().cookieJar(h.attachmentJar()).build().newCall(req);
            slot.attach(call);
            try(Response res=call.execute()) {
                ResponseBody b=res.body();
                if(res.code()!=200 || b==null || b.contentLength()>MAX_RESPONSE || b.source().request(MAX_RESPONSE+1L) ||
                        slot.cancelled() || !h.canAccessAttachments() || h.signedIn()!=signed)throw new IOException("附件查询失败");
                return parse(new JSONObject(b.string()),notice,h);
            } finally {slot.done(call);}
        } catch(IOException | JSONException e){throw new IOException("公告附件查询未完成");}
    }

    static List<Attachment> parse(JSONObject response,Notice n,HiwearSessions.Handle h)throws JSONException,IOException {
        JSONObject p=verifiedPost(response,n);
        return attachments(p,h);
    }

    static JSONObject verifiedPost(JSONObject response,Notice n)throws JSONException,IOException {
        if(!Boolean.TRUE.equals(response.opt("result")))throw new IOException("公告附件查询被拒绝");
        JSONArray posts=response.optJSONArray("posts");
        if(posts==null || posts.length()!=1)throw new IOException("公告身份已变更");
        JSONObject p=posts.optJSONObject(0);
        if(p==null || !(p.opt("content") instanceof String) ||
                (p.has("isDeleted") && !Boolean.FALSE.equals(p.opt("isDeleted"))) || positive(p.opt("id"))!=n.post ||
                positive(p.opt("position"))!=n.floor || !n.author.equals(p.opt("authorName")) ||
                !HiwearAnnouncementApi.isAllowedAuthor(p.optString("authorName","")))throw new IOException("公告身份已变更");
        String content=p.optString("content","");
        if(content.length()>8192)throw new IOException("公告内容过长");
        HiwearAnnouncement parsed=HiwearAnnouncementParser.parse(n.topic,"",content,p.optLong("timestamp",0L));
        if(!parsed.formatValid || !parsed.hasContent() || !n.number.equals(parsed.number))throw new IOException("公告编号已变更");
        return p;
    }

    private static List<Attachment> attachments(JSONObject p,HiwearSessions.Handle h)throws IOException {
        JSONArray attachments=p.optJSONArray("attachments");
        if(attachments==null)return Collections.emptyList();
        if(attachments.length()>MAX_ATTACHMENTS)throw new IOException("附件数量超出限制");
        List<Attachment> out=new ArrayList<>();
        Set<Long> seen=new HashSet<>();
        for(int i=0;i<attachments.length();i++){
            JSONObject item=attachments.optJSONObject(i);
            if(item==null || item.optBoolean("isDeleted",false))continue;
            long id=positive(item.opt("id"));
            Object rawSize=item.opt("fileSize");
            long bytes=rawSize==null || rawSize==JSONObject.NULL?0:nonnegative(rawSize);
            if(id<=0 || !seen.add(id) || bytes<0 || bytes>HiwearAttachmentTransfer.MAX_BYTES)continue;
            String name=HiwearAttachmentTransfer.filename(item.optString("fileName",""),"attachment-"+id);
            if (item.has("mimeType") && !(item.opt("mimeType") instanceof String)) continue;
            String type = normalizedMime(item.optString("mimeType", ""));
            if (type == null) continue;
            if(type.isEmpty())type="application/octet-stream";
            if(!type.matches("[a-z0-9][a-z0-9.+_-]{0,63}/[a-z0-9][a-z0-9.+_-]{0,63}") ||
                    type.startsWith("multipart/") || type.equals("text/html") || type.equals("application/xhtml+xml"))continue;
            String url=item.optString("url","");
            if(!url.isEmpty() && !HiwearAttachmentTransfer.permitted(HttpUrl.parse(url),id))continue;
            // Empty URL uses canonical attachment ID. Thumbnails and arbitrary content links are never substituted.
            out.add(new Attachment(id,bytes,name,type,url,h));
        }
        return Collections.unmodifiableList(out);
    }
    static String normalizedMime(String raw) {
        if (raw.isEmpty()) return "";
        if (raw.length() > 256 || !raw.matches("(?i)[a-z0-9][a-z0-9.+_-]{0,63}/[a-z0-9][a-z0-9.+_-]{0,63}"
                + "(?:; *[a-z0-9_-]{1,32}=(?:[a-z0-9._+-]{1,64}|\"[a-z0-9._+ -]{1,64}\"))*")) return null;
        String[] parts = raw.toLowerCase(Locale.US).split(";");
        java.util.Set<String> params = new java.util.HashSet<>();
        for (int i = 1; i < parts.length; i++)
            if (!params.add(parts[i].substring(0, parts[i].indexOf('=')).trim())) return null;
        return parts[0];
    }

    private static long positive(Object raw){long n=nonnegative(raw);return n>0?n:-1;}
    private static long nonnegative(Object raw) {
        if(!(raw instanceof Integer || raw instanceof Long || raw instanceof String))return -1;
        String s=String.valueOf(raw);
        if(!s.matches("0|[1-9][0-9]{0,18}"))return -1;
        try{return Long.parseLong(s);}catch(NumberFormatException bad){return -1;}
    }
}
