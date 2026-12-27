package com.RobinNotBad.BiliClient.hiwear;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.TimeUnit;

import okhttp3.HttpUrl;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;

/** Explicit save only, to an app-owned directory. No install/view intent or automatic network I/O. */
final class HiwearAttachmentTransfer {
    static final long MAX_BYTES = 128L * 1024 * 1024;
    private static final int REDIRECT_LIMIT = 4;
    private final OkHttpClient base;
    private final long maxBytes;

    HiwearAttachmentTransfer(OkHttpClient base) { this(base,MAX_BYTES); }
    // Tests may reduce, never increase the production streaming limit.
    HiwearAttachmentTransfer(OkHttpClient base,long limit) {
        if(limit<1 || limit>MAX_BYTES)throw new IllegalArgumentException();
        this.maxBytes=limit;
        this.base = HiwearHttp.oneAttempt(base.newBuilder(),90)
                .readTimeout(15, TimeUnit.SECONDS).build();
    }

    /** UI may call cancel without closing TLS on its own thread. The worker closes its own response. */
    static final class Job {
        private volatile boolean cancelled;
        private boolean started;
        private final HiwearCallSlot slot;
        Job(){this(new HiwearCallSlot());}
        Job(HiwearCallSlot slot){this.slot=slot;}
        void cancel() {cancelled=true;slot.cancel();}
        synchronized void start() throws IOException {
            if (started || cancelled) throw new IOException("附件任务已结束");
            started = true;
        }
        void check(HiwearSessions.Handle h) throws IOException {
            if (cancelled || !h.canAccessAttachments()) throw new IOException("附件任务已取消");
        }
        synchronized File commit(File tmp, File dir, String name, HiwearSessions.Handle h) throws IOException {
            check(h);
            // Directory is app-owned. Reserving each final name is atomic between concurrent downloads.
            for (int i=0; i<100; i++) {
                String n=name;
                if(i>0) {int dot=name.lastIndexOf('.'); n=dot>0?name.substring(0,dot)+" ("+i+")"+name.substring(dot):name+" ("+i+")";}
                File out=new File(dir,n);
                if (!dir.equals(out.getCanonicalFile().getParentFile()) || !out.createNewFile()) continue;
                boolean ok=false;
                try {
                    check(h);
                    if (!h.publishFile(tmp,out)) throw new IOException("附件保存失败");
                    check(h);
                    ok=true;
                    return out;
                } finally { if (!ok) out.delete(); }
            }
            throw new IOException("存在过多同名附件");
        }
    }

    interface ProgressSink { void progress(long downloaded,long total); }
    /** Existing isolated core fixture entry; production passes a verified catalog descriptor. */
    File save(Job job, HiwearSessions.Handle h, long attachmentId, String href, String displayName,
              long expectedBytes, File privateDir) throws IOException {
        return save(job,h,attachmentId,href,displayName,expectedBytes,"",privateDir,null);
    }
    /** Only a positively identified forum attachment; arbitrary body links never receive credentials. */
    File save(Job job, HiwearSessions.Handle h, long attachmentId, String href, String displayName,
              long expectedBytes,String expectedMime,File privateDir,ProgressSink progress) throws IOException {
        return transfer(job, h, attachmentId, href, displayName, expectedBytes,
                expectedMime, privateDir, progress, false);
    }

    File savePublic(Job job, HiwearSessions.Handle h, String url, File dir, ProgressSink sink) throws IOException {
        HttpUrl parsed = HiwearPublicFiles.validate(url, false);
        if (parsed == null) throw new IOException("无效的公开链接");
        return transfer(job, h, 0, url, HiwearPublicFiles.leaf(parsed), 0, "", dir, sink, true);
    }

    private File transfer(Job job, HiwearSessions.Handle h, long attachmentId, String href, String displayName,
                          long expectedBytes, String expectedMime, File privateDir, ProgressSink progress,
                          boolean external) throws IOException {
        job.start(); job.check(h);
        String fallback="attachment-"+attachmentId;
        if ((!external && attachmentId<=0) || expectedBytes<0 || expectedBytes>maxBytes || privateDir==null)
            throw new IOException("附件信息无效");
        HttpUrl u = href==null || href.isEmpty() ? HiwearSessions.ORIGIN.resolve("/attachments/"+attachmentId+"/") : HttpUrl.parse(href);
        if (!external && !permitted(u,attachmentId)) throw new IOException("不支持此附件地址");
        String name = filename(displayName,fallback);
        File dir=privateDir.getCanonicalFile();
        if (!dir.isDirectory() && !dir.mkdirs() && !dir.isDirectory()) throw new IOException("保存目录不可用");
        // Only this transfer's staging namespace; production serializes every save across screens.
        File staging=new File(dir,".hiwear-staging");
        if(!dir.equals(staging.getCanonicalFile().getParentFile()) ||
                (!staging.isDirectory() && !staging.mkdirs() && !staging.isDirectory()))throw new IOException("保存目录不可用");
        File[] leftovers=staging.listFiles();
        if(leftovers!=null)for(File partial:leftovers)if(partial.getName().startsWith("hiwear-") &&
                partial.getName().endsWith(".part") && staging.getCanonicalFile().equals(partial.getCanonicalFile().getParentFile()))
            partial.delete();
        File tmp=File.createTempFile("hiwear-", ".part", staging);
        // Only first-party attachment paths receive this isolated cookie jar.
        OkHttpClient transport=external ? HiwearPublicFiles.anonymous(base) : base.newBuilder().cookieJar(h.attachmentJar()).build();
        try {
            Set<HttpUrl> seen = new HashSet<>();
            for(int hop=0; hop<=REDIRECT_LIMIT; hop++) {
                job.check(h);
                if (!seen.add(u)) throw new IOException("附件重定向失败");
                Request req = new Request.Builder().url(u).header("Accept-Encoding","identity").build();
                okhttp3.Call call=transport.newCall(req);
                job.slot.attach(call);
                try (Response res=call.execute()) {
                    int status=res.code();
                    if(status==301 || status==302 || status==303 || status==307 || status==308) {
                        String loc=res.header("Location");
                        HttpUrl next=loc==null?null:u.resolve(loc);
                        if(external || hop==REDIRECT_LIMIT || !permitted(next,attachmentId)) throw new IOException("附件重定向失败");
                        u=next; continue;
                    }
                    ResponseBody b=res.body();
                    if(status!=200 || b==null || !"identity".equalsIgnoreCase(res.header("Content-Encoding","identity")))
                        throw new IOException("附件请求失败");
                    long declared=b.contentLength();
                    if(declared==0 || declared>maxBytes || (declared>=0 && expectedBytes>0 && declared!=expectedBytes))
                        throw new IOException("附件大小不符");
                    String type = HiwearAttachmentCatalog.normalizedMime(res.header("Content-Type", ""));
                    if (type == null || res.headers("Content-Type").size() > 1 || (external && type.isEmpty()))
                        throw new IOException("无效附件类型");
                    checkMime(type,res.header("Content-Disposition",""),name,expectedBytes);
                    checkExpectedMime(type,expectedMime,name);
                    long n=0, total=declared>=0?declared:expectedBytes>0?expectedBytes:-1;
                    long lastProgress=System.nanoTime();
                    if(progress!=null)progress.progress(0,total);
                    try(InputStream in=b.byteStream(); FileOutputStream out=new FileOutputStream(tmp)) {
                        byte[] buf=new byte[8192], prefix=new byte[4096]; int count, used=0;
                        while((count=in.read(buf))!=-1) {
                            job.check(h);
                            n+=count;
                            if(n>maxBytes || (expectedBytes>0 && n>expectedBytes) || (declared>=0 && n>declared))
                                throw new IOException("附件超出预期大小");
                            int copied=Math.min(count,prefix.length-used);
                            if(copied>0){System.arraycopy(buf,0,prefix,used,copied);used+=copied;}
                            out.write(buf,0,count);
                            long now=System.nanoTime();
                            if(progress!=null && now-lastProgress>=250000000L){progress.progress(n,total);lastProgress=now;}
                        }
                        if(n==0 || (declared>=0 && n!=declared) || (expectedBytes>0 && n!=expectedBytes))
                            throw new IOException("附件大小不符");
                        checkPrefix(prefix,used,type,name);
                        if (!external) checkMediaSignature(prefix,used,type,expectedMime,name);
                        if(name.toLowerCase(Locale.US).endsWith(".apk") &&
                                !(used>=4 && prefix[0]==80 && prefix[1]==75 && prefix[2]==3 && prefix[3]==4))
                            throw new IOException("附件格式不符");
                        out.getFD().sync();
                        if(progress!=null)progress.progress(n,total);
                    }
                    if (external) HiwearPublicFileFormat.verify(tmp, type, name, () -> job.check(h));
                    return job.commit(tmp,dir,name,h);
                } finally {job.slot.done(call);}
            }
            throw new IOException("附件重定向失败");
        } catch(IOException ex) {
            // IO exceptions can contain full signed URLs, headers or local file paths.
            throw new IOException(job.cancelled || !h.isCurrent() ? "附件任务已取消" : "附件保存失败，请检查来源或重试");
        } finally { tmp.delete(); staging.delete(); }
    }

    static boolean permitted(HttpUrl u,long id) {
        if(u==null || !u.isHttps() || u.port()!=443 || !"bbs.hiwear.net".equals(u.host()) ||
                !u.username().isEmpty() || !u.password().isEmpty() || u.fragment()!=null) return false;
        // Match forum numeric ID (optionally following XenForo's filename slug). Reject encoded separators.
        java.util.List<String> path=u.pathSegments();
        if((path.size()!=2 && !(path.size()==3 && path.get(2).isEmpty())) || !"attachments".equals(path.get(0)))return false;
        String leaf=path.get(1);
        if(Long.toString(id).equals(leaf))return true;
        // Support genuine URL-encoded Chinese filenames, but never another decoded path or identity.
        return leaf.endsWith("."+id) && leaf.length()<=240 && leaf.matches("[\\p{L}\\p{N}._~-]+");
    }

    static String filename(String raw,String fallback) {
        if(raw==null || raw.length()>160 || raw.contains("://") || raw.indexOf('?')>=0 || raw.indexOf('#')>=0) return fallback;
        String clean=raw.replaceAll("[\\p{Cc}\\p{Cf}\\\\/:*?\"<>|]","_").trim();
        if(clean.isEmpty() || clean.startsWith(".") || clean.endsWith(".") || clean.startsWith("-") ||
                clean.getBytes(java.nio.charset.StandardCharsets.UTF_8).length>160) return fallback;
        // Never publish under the suffix reserved by the history filter for unfinished files.
        // Keep an existing orphan intact; normalization happens only for a new completed save.
        if(clean.endsWith(".part")){
            String finalName=clean+".download";
            return finalName.getBytes(java.nio.charset.StandardCharsets.UTF_8).length<=160?finalName:fallback;
        }
        return clean;
    }

    private static void checkMime(String type,String disposition,String name,long expected) throws IOException {
        String t=type.split(";",2)[0].trim().toLowerCase(Locale.US), n=name.toLowerCase(Locale.US);
        String disp=disposition.split(";",2)[0].trim().toLowerCase(Locale.US);
        boolean generic=t.isEmpty() || "application/octet-stream".equals(t);
        // Unknown-length, untyped responses must identify themselves as file attachments;
        // never trust the header's filename or automatically treat the payload as executable.
        if((!disp.isEmpty() && !("attachment".equals(disp) || "inline".equals(disp)))
                || (generic && expected==0 && !"attachment".equals(disp)))throw new IOException("附件响应头不足");
        if(t.equals("text/html") || t.equals("application/xhtml+xml") || t.startsWith("multipart/") ||
                (t.equals("application/json") && !n.endsWith(".json")) ||
                (n.endsWith(".apk") && !t.isEmpty() && !t.equals("application/octet-stream")
                    && !t.equals("application/zip") && !t.equals("application/vnd.android.package-archive")))
            throw new IOException("返回内容不是请求的附件");
    }
    /** Minimal signature sanity for common typed media, not proof of content safety/authenticity. */
    private static void checkMediaSignature(byte[] b,int n,String type,String expected,String name)throws IOException {
        String mime=type.split(";",2)[0].trim().toLowerCase(Locale.US);
        if((mime.isEmpty() || mime.equals("application/octet-stream")) && expected!=null)mime=expected;
        String lower = name.toLowerCase(Locale.US);
        if (lower.endsWith(".gif") || lower.endsWith(".webp")) {
            String wanted = lower.endsWith(".gif") ? "image/gif" : "image/webp";
            checkExpectedMime(mime, wanted, name);
            mime = wanted;
        }
        if (lower.endsWith(".zip") || lower.endsWith(".apk"))
            checkExpectedMime(mime, "application/zip", name);
        if (lower.endsWith(".png")) checkExpectedMime(mime,"image/png",name);
        if (lower.endsWith(".jpg") || lower.endsWith(".jpeg")) checkExpectedMime(mime,"image/jpeg",name);
        if (lower.endsWith(".pdf")) checkExpectedMime(mime,"application/pdf",name);
        if (mime.isEmpty() || mime.equals("application/octet-stream")) {
            if (lower.endsWith(".png")) mime="image/png";
            if (lower.endsWith(".jpg") || lower.endsWith(".jpeg")) mime="image/jpeg";
            if (lower.endsWith(".pdf")) mime="application/pdf";
        }
        boolean ok=true;
        if("image/png".equals(mime))ok=prefix(b,n,0,new byte[]{(byte)0x89,80,78,71,13,10,26,10});
        else if("image/jpeg".equals(mime))ok=prefix(b,n,0,new byte[]{(byte)0xff,(byte)0xd8,(byte)0xff});
        else if("image/gif".equals(mime))ok=prefix(b,n,0,new byte[]{71,73,70,56});
        else if("image/webp".equals(mime))ok=prefix(b,n,0,new byte[]{82,73,70,70})&&prefix(b,n,8,new byte[]{87,69,66,80});
        else if("application/pdf".equals(mime))ok=prefix(b,n,0,new byte[]{37,80,68,70,45});
        if ("application/zip".equals(mime) || "application/vnd.android.package-archive".equals(mime)
                || lower.endsWith(".zip") || lower.endsWith(".apk"))
            ok &= prefix(b,n,0,new byte[]{80,75,3,4});
        if(!ok)throw new IOException("附件媒体格式不符");
    }
    private static boolean prefix(byte[] b,int n,int off,byte[] expected){
        if(n-off<expected.length)return false;
        for(int i=0;i<expected.length;i++)if(b[off+i]!=expected[i])return false;
        return true;
    }
    private static void checkExpectedMime(String type,String expected,String name)throws IOException {
        String actual=type.split(";",2)[0].trim().toLowerCase(Locale.US);
        if(expected==null || expected.isEmpty() || expected.equals("application/octet-stream") ||
                actual.isEmpty() || actual.equals("application/octet-stream") || expected.equals(actual))return;
        boolean apk=name.toLowerCase(Locale.US).endsWith(".apk");
        if(apk && ((expected.equals("application/vnd.android.package-archive") && actual.equals("application/zip")) ||
                (actual.equals("application/vnd.android.package-archive") && expected.equals("application/zip"))))return;
        throw new IOException("附件媒体类型不符");
    }
    private static void checkPrefix(byte[] b,int n,String type,String name)throws IOException {
        int off=0;
        java.nio.charset.Charset charset=java.nio.charset.StandardCharsets.UTF_8;
        if(n>=3 && (b[0]&255)==0xef && (b[1]&255)==0xbb && (b[2]&255)==0xbf)off=3;
        else if(n>=2 && (b[0]&255)==0xff && (b[1]&255)==0xfe){off=2;charset=java.nio.charset.Charset.forName("UTF-16LE");}
        else if(n>=2 && (b[0]&255)==0xfe && (b[1]&255)==0xff){off=2;charset=java.nio.charset.Charset.forName("UTF-16BE");}
        else if(n>=2 && b[0]==0 && b[1]!=0)charset=java.nio.charset.Charset.forName("UTF-16BE");
        else if(n>=2 && b[0]!=0 && b[1]==0)charset=java.nio.charset.Charset.forName("UTF-16LE");
        String text=new String(b,off,n-off,charset).toLowerCase(Locale.US);
        int i=0;
        while(i<text.length() && (Character.isWhitespace(text.charAt(i))||Character.isSpaceChar(text.charAt(i))||text.charAt(i)==0xfeff))i++;
        // An all-whitespace probe followed by uninspected bytes is not positive file evidence.
        if(i==text.length() && n==b.length)throw new IOException("附件前缀无法确认");
        String head=text.substring(i);
        String mime=type.split(";",2)[0].trim().toLowerCase(Locale.US), leaf=name.toLowerCase(Locale.US);
        boolean xml=("application/xml".equals(mime)||"text/xml".equals(mime)) && leaf.endsWith(".xml");
        boolean svg="image/svg+xml".equals(mime) && leaf.endsWith(".svg");
        if(head.startsWith("<") && (!(xml||svg) || head.contains("<html") || head.contains("<body") ||
                head.contains("<!doctype html") || head.contains("<head")))throw new IOException("返回内容不是附件");
        if((head.startsWith("{")||head.startsWith("[")) && !leaf.endsWith(".json") &&
                (mime.isEmpty()||"application/octet-stream".equals(mime)))throw new IOException("返回内容不是附件");
    }
}
