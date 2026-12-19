package com.RobinNotBad.BiliClient.service.dash;

import com.RobinNotBad.BiliClient.api.PlayerApi;
import com.RobinNotBad.BiliClient.util.HttpTrace;
import com.RobinNotBad.BiliClient.util.HttpTraceInterceptor;
import com.RobinNotBad.BiliClient.util.NetWorkUtil;
import java.io.Closeable;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Proxy;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import okhttp3.Call;
import okhttp3.Connection;
import okhttp3.EventListener;
import okhttp3.Handshake;
import okhttp3.HttpUrl;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;

/** Session-owned calls and URL leases; only the TLS-validating connection pool is shared. */
final class IndexedTransport implements Closeable {
    interface Policy {
        boolean trusted(String hostname);
        Map<String, String> headers(HttpUrl url);
    }

    static final Policy POLICY = new Policy() {
        public boolean trusted(String h) { return NetWorkUtil.isBilibiliHost(h); }
        public Map<String, String> headers(HttpUrl u) { return PlayerApi.mediaHeadersFor(u.toString()); }
    };
    static final class Client {
        static final OkHttpClient BASE = NetWorkUtil.setOkHttpSsl(new OkHttpClient.Builder())
                .dns(new NetWorkUtil.Inet4Selector())
                .addInterceptor(new HttpTraceInterceptor(HttpTrace.TYPE_DASH))
                .build();
    }
    static final class Track {
        final boolean video;
        final List<HttpUrl> urls;
        // Never mix ranges across representations unless a strong validator and total both match.
        HttpUrl pinned;
        long total;
        String strong;
        Lease lease;
        Track(boolean video, List<String> input, Policy policy) throws IOException {
            this.video = video;
            List<HttpUrl> checked = new ArrayList<>();
            if (input != null) for (String raw : input) {
                HttpUrl url = raw == null ? null : HttpUrl.parse(raw);
                if (url == null || !url.username().isEmpty() || !url.password().isEmpty()) continue;
                if (!url.isHttps() && policy.trusted(url.host()))
                    url = url.newBuilder().scheme("https").build();
                if (url.isHttps() && !checked.contains(url)) checked.add(url);
                if (checked.size() == 8) break;
            }
            if (checked.isEmpty()) throw new IOException("no HTTPS candidate");
            urls = Collections.unmodifiableList(checked);
        }
        synchronized boolean accept(HttpUrl original, long length, String etag) {
            if (pinned == null) { pinned = original; total = length; strong = etag; return true; }
            if (length != total) return false;
            if (strong != null) {
                if (!strong.equals(etag)) return false;
                // Promote a verified fallback so each later segment does not retry the same stale primary.
                pinned = original;
                return true;
            }
            // Same signed URL only if no validator was received. Do not infer identity across hosts.
            return pinned.equals(original);
        }
        synchronized List<HttpUrl> order() {
            if (pinned == null || urls.get(0).equals(pinned)) return urls;
            List<HttpUrl> result = new ArrayList<>(urls);
            result.remove(pinned); result.add(0, pinned);
            return result;
        }
    }
    private static final Pattern CR = Pattern.compile("bytes ([0-9]{1,19})-([0-9]{1,19})/([0-9]{1,19})");
    private static final long LEASE_NANOS = TimeUnit.SECONDS.toNanos(30);
    private static final class Lease {
        final HttpUrl start, end;
        final String etag;
        final long until, wallUntil;
        Lease(HttpUrl s, HttpUrl e, String tag, long limit) {
            start=s; end=e; etag=tag; until=System.nanoTime()+LEASE_NANOS; wallUntil=limit;
        }
    }
    static final class Reply implements Closeable {
        final IndexedTransport owner;
        final Call call;
        final Response response;
        final long first, last, total, id;
        final boolean video;
        final Scope scope;
        Reply(IndexedTransport o, Call c, Response r, long f, long l, long t, long i, boolean v,Scope scoped) {
            scope=scoped; owner=o; call=c; response=r; first=f; last=l; total=t; id=i; video=v;
        }
        public void close() {
            if(scope!=null)scope.clear(call);
            try { response.close(); } finally { owner.done(call); }
        }
    }
    static final class Stamp {
        final long id; final int candidate, hop; final boolean video;
        boolean reused;
        Stamp(long i, int c, int h, boolean v) { id=i; candidate=c; hop=h; video=v; }
    }
    final OkHttpClient client;
    private final boolean recoverStaleDemand;
    private OkHttpClient fresh;
    private synchronized OkHttpClient freshClient(){
        if(fresh==null)fresh=client.newBuilder().connectionPool(
                new okhttp3.ConnectionPool(0,1,TimeUnit.SECONDS)).build();
        return fresh;
    }
    static boolean staleSocket(IOException failure){
        boolean stale=false;
        for(Throwable t=failure;t!=null;t=t.getCause()){
            if(t instanceof javax.net.ssl.SSLException || t instanceof java.io.InterruptedIOException)return false;
            if(t instanceof java.io.EOFException || t instanceof java.net.SocketException)stale=true;
        }
        return stale;
    }
    final Policy policy;
    final IndexedDashCore.Listener listener;
    final AtomicLong ids;
    final Set<Call> active = new HashSet<>();
    volatile boolean closed;

    IndexedTransport(OkHttpClient base, Policy policy, IndexedDashCore.Listener listener) {
        this(base,policy,listener,new AtomicLong());
    }
    IndexedTransport(OkHttpClient base, Policy policy, IndexedDashCore.Listener listener,AtomicLong sessionIds) {
        this(base,policy,listener,sessionIds,false);
    }
    IndexedTransport(OkHttpClient base,Policy policy,IndexedDashCore.Listener listener,AtomicLong sessionIds,boolean recoverStale){
        this.policy=policy;this.listener=listener;this.ids=sessionIds;this.recoverStaleDemand=recoverStale;
        client=base.newBuilder().followRedirects(false).followSslRedirects(false)
                .retryOnConnectionFailure(false).callTimeout(0,TimeUnit.MILLISECONDS)
                .connectTimeout(5,TimeUnit.SECONDS).readTimeout(8,TimeUnit.SECONDS)
                .eventListenerFactory(call -> {
                    final Stamp s=call.request().tag(Stamp.class);
                    return new EventListener() {
                        long dns,tcp,tls; boolean dial;
                        public void dnsStart(Call c,String h) { dns=System.nanoTime(); }
                        public void dnsEnd(Call c,String h,List<InetAddress> a) { emit("dns_ms",s,ms(dns)); }
                        public void connectStart(Call c,InetSocketAddress a,Proxy p) {dial=true; tcp=System.nanoTime();}
                        public void secureConnectStart(Call c) { tls=System.nanoTime(); emit("tcp_ms",s,ms(tcp)); }
                        public void secureConnectEnd(Call c,Handshake h) { emit("tls_ms",s,ms(tls)); }
                        public void connectionAcquired(Call c,Connection cn) { if(s!=null)s.reused=!dial;emit("connection_no_dial",s,dial?0:1); }
                        public void responseBodyEnd(Call c,long byteCount) {emit("origin_body_bytes",s,byteCount);}
                        public void callFailed(Call c,IOException failure) {emit("call_failed",s,c.isCanceled()?1:0);}
                    };
                }).build();
    }
    void event(String e,boolean v,long id,long a,long b,long c) {
        if (listener != null) try { listener.onEvent(e,v,id,a,b,c); } catch (RuntimeException ignored) {}
    }
    void emit(String e, Stamp s,long n) { if(s!=null) event(e,s.video,s.id,s.candidate,s.hop,n); }
    static long ms(long n) { return TimeUnit.NANOSECONDS.toMillis(System.nanoTime()-n); }
    synchronized void add(Call c) throws IOException {
        if(closed) throw new IOException("closed");
        active.add(c);
    }
    synchronized void done(Call c) {active.remove(c);}
    synchronized Call[] stop() {
        closed=true;
        return active.toArray(new Call[0]);
    }
    public void close() {
        for (Call c: stop()) c.cancel();
    }
    static long expiry(HttpUrl u, long now) {
        long limit=now+30000;
        for (String k:new String[]{"deadline","expires","expire","e","wsTime"}) {
            for (String value:u.queryParameterValues(k)) try {
                if(value==null || value.isEmpty()) return 0;
                long t=Long.parseLong(value,"wsTime".equals(k)?16:10);
                if(t<100000000000L) t=t*1000;
                if(t<=now+1000 || t<0) return 0;
                limit=Math.min(limit,t-1000);
            } catch (NumberFormatException invalid) {return 0;}
        }
        return limit;
    }
    static String strong(String e) {
        if(e==null || e.length()<3 || e.length()>256 || e.charAt(0)!='"' || e.charAt(e.length()-1)!='"') return null;
        for(int i=1;i<e.length()-1;i++) {char c=e.charAt(i);if(c<0x21 || c=='"' || c>0x7e)return null;}
        return e;
    }
    /** Restricts cancellation to a single speculative range (including its redirects and fallback attempts). */
    static final class Scope {
        private Call call;
        private boolean stopped;
        synchronized void bind(Call c) throws IOException {
            if(stopped)throw new IOException("obsolete media request");
            call=c;
        }
        synchronized void clear(Call c){if(call==c)call=null;}
        synchronized Call invalidate(){stopped=true;return call;}
        synchronized void cancelIfBound(Call c){if(stopped && call==c)c.cancel();}
        synchronized boolean stopped(){return stopped;}
    }
    Reply open(Track track,long first,long last) throws IOException { return open(track,first,last,null); }
    Reply open(Track track,long first,long last,Scope scope) throws IOException {
        return open(track,first,last,scope,recoverStaleDemand);
    }
    Reply openBaseline(Track track,long first,long last) throws IOException {
        return open(track,first,last,null,false);
    }
    private Reply open(Track track,long first,long last,Scope scope,boolean recoverStale) throws IOException {
        if(first<0 || (last>=0 && last<first)) throw new IOException("bad range");
        long id=ids.incrementAndGet();
        event("range",track.video,id,first,last,0);
        for(HttpUrl start:track.order()) {
            if(closed || (scope!=null && scope.stopped())) throw new IOException("closed");
            int ci=track.urls.indexOf(start);
            Lease lease;
            synchronized(track) { lease=track.lease; }
            if(lease!=null && lease.start.equals(start) && System.nanoTime()-lease.until<0 && System.currentTimeMillis()<lease.wallUntil) {
                try {
                    Reply r=route(track,start,lease.end,first,last,id,ci,lease,scope,recoverStale);
                    event("lease_hit",track.video,id,ci,0,0);return r;
                } catch(IOException ignored) {
                    synchronized(track) {if(track.lease==lease)track.lease=null;}
                    event("lease_fallback",track.video,id,ci,0,0);
                }
            }
            try {return route(track,start,start,first,last,id,ci,null,scope,recoverStale);}
            catch(IOException retry) {event("candidate_failed",track.video,id,ci,0,0);}
        }
        throw new IOException("media routes unavailable");
    }
    private Reply route(Track t,HttpUrl start,HttpUrl url,long first,long last,long id,int ci,Lease leased,Scope scope,boolean recoverStale) throws IOException {
        final Set<HttpUrl> visited=new HashSet<>();
        final String range="bytes="+first+"-"+(last<0?"":Long.toString(last));
        HttpTrace.Chain traceChain=HttpTrace.newChainIfEnabled();
        boolean retried=false,freshNext=false;
        for(int hop=0;hop<=3;hop++) {
            if(!visited.add(url)) throw new IOException("redirect loop");
            Stamp st=new Stamp(id,ci,hop,t.video);
            Request.Builder b=new Request.Builder().url(url).header("Range",range).header("Accept-Encoding","identity").tag(Stamp.class,st);
            HttpTrace.tagRequest(b,traceChain,HttpTrace.TYPE_DASH);
            for(Map.Entry<String,String> h:policy.headers(url).entrySet()) {
                String k=h.getKey();
                // Recompute each hop; never forward arbitrary headers or credentials on untrusted hosts.
                if(k.equalsIgnoreCase("Referer") || k.equalsIgnoreCase("User-Agent") || k.equalsIgnoreCase("Origin")
                        || (k.equalsIgnoreCase("Cookie") && policy.trusted(url.host()))) b.header(k,h.getValue());
            }
            long at=System.nanoTime();Call call=(freshNext?freshClient():client).newCall(b.build());freshNext=false;add(call);
            Response r=null; boolean transferred=false;
            try {
                if(scope!=null)scope.bind(call);
                r=call.execute();
                event("http",t.video,id,ci,hop,r.code());emit("headers_ms",st,ms(at));
                if(r.isRedirect()) {
                    String loc=r.header("Location");
                    HttpUrl next=loc==null?null:url.resolve(loc);
                    boolean ok=leased==null && hop<3 && next!=null && next.isHttps() &&
                            next.username().isEmpty() && next.password().isEmpty() &&
                            (policy.trusted(next.host()) || (next.host().equals(url.host()) && next.port()==url.port()));
                    event("redirect",t.video,id,ci,hop,ok?1:0);
                    if(!ok) throw new IOException("redirect not accepted");
                    url=next;continue;
                }
                boolean whole=(r.code()==200 && first==0 && last==-1 && leased==null);
                if((r.code()!=206 && !whole) || r.body()==null) throw new IOException("range unavailable");
                String enc=r.header("Content-Encoding"),type=r.header("Content-Type","");
                if((enc!=null && !enc.equalsIgnoreCase("identity")) || type.toLowerCase(java.util.Locale.US).startsWith("multipart/"))
                    throw new IOException("invalid media response");
                long f,l,n;
                if(whole) {
                    // Range-ignoring origin: only honor an entire object from byte zero with known length.
                    n=r.body().contentLength();if(n<=0 || r.header("Content-Range")!=null)throw new IOException("unbounded whole object");
                    f=0;l=n-1;
                } else {
                    Matcher m=CR.matcher(r.header("Content-Range",""));
                    if(!m.matches()) throw new IOException("no extent");
                    try{f=Long.parseLong(m.group(1));l=Long.parseLong(m.group(2));n=Long.parseLong(m.group(3));}
                    catch(NumberFormatException invalid){throw new IOException("invalid extent");}
                }
                if(f!=first || n<=f || l!=(last<0?n-1:Math.min(n-1,last)) || l<f)
                    throw new IOException("incorrect extent");
                long size=r.body().contentLength(); if(size>=0 && size!=l-f+1) throw new IOException("incorrect length");
                String tag=strong(r.header("ETag"));
                if(leased!=null && !leased.etag.equals(tag)) throw new IOException("changed cached destination");
                if(!r.body().source().request(1)) throw new IOException("empty response");
                emit("first_body_ms",st,ms(at));
                if(!t.accept(start,n,tag)) throw new IOException("representation changed");
                if(!whole && leased==null && hop>0 && tag!=null) {
                    long now=System.currentTimeMillis(), limit=Math.min(expiry(start,now),expiry(url,now));
                    if(limit>now) synchronized(t) { t.lease=new Lease(start,url,tag,limit); }
                }
                Reply result=new Reply(this,call,r,f,l,n,id,t.video,scope);transferred=true;return result;
            } catch(IOException failure) {
                // A canceled speculative HTTP/1 connection can briefly remain in the pool.
                // Retry *only* the same idempotent foreground GET, before any response headers
                // were accepted, on a fresh connection. Never retry HTTP statuses/identity/TLS errors.
                if(recoverStale && scope==null && !retried && !closed && !call.isCanceled()
                        && r==null && st.reused && staleSocket(failure)){
                    retried=true;freshNext=true;visited.remove(url);hop--;
                    event("stale_socket_retry",t.video,id,ci,st.hop,0);continue;
                }
                throw failure;
            } finally {
                // Reply ownership is transferred only on successful return.
                if(!transferred) { try { if(r!=null) r.close(); } finally { done(call); if(scope!=null)scope.clear(call); } }
            }
        }
        throw new IOException("redirect depth");
    }
}
