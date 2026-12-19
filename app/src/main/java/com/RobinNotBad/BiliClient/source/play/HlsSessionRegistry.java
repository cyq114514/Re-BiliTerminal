package com.RobinNotBad.BiliClient.source.play;

import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;

/** A child manifest shares its parent's lifetime; neither repeated reads nor churn grow the table forever. */
final class HlsSessionRegistry {
    static final int MAX_SESSIONS = 6, MAX_ROUTES = 8192, MAX_DEPTH = 3;
    static final class Route {
        final String url;
        final PreparedHlsManifest.Kind kind;
        final int depth;
        final boolean verifyTs;
        Route(String u, PreparedHlsManifest.Kind k, int d, boolean verifiedTs) {
            url=u; kind=k; depth=d; verifyTs=verifiedTs;
        }
    }
    static final class Session {
        final String id = UUID.randomUUID().toString();
        final String origin;
        final long episodeSession;
        final int episodeRoute;
        final Map<String,String> headers;
        final Map<String,Route> byId = new HashMap<>();
        final Map<String,String> byKey = new HashMap<>();
        final AtomicBoolean firstResource = new AtomicBoolean();
        final AtomicBoolean firstRootWrite = new AtomicBoolean();
        final AtomicBoolean firstChildWrite = new AtomicBoolean();
        private long retainedChars;
        byte[] manifest;
        Session(String origin, Map<String,String> headers) {
            this(origin,headers,0,0);
        }
        Session(String origin, Map<String,String> headers,long episodeSession,int episodeRoute) {
            this.origin=origin; this.episodeSession=episodeSession; this.episodeRoute=episodeRoute;
            this.headers=Collections.unmodifiableMap(headers==null?new HashMap<String,String>():new HashMap<>(headers));
        }
        synchronized String add(String url, PreparedHlsManifest.Kind kind, int depth, String suffix, boolean verifyTs)
                throws PreparedHlsManifest.Rejected {
            if (depth > MAX_DEPTH && kind == PreparedHlsManifest.Kind.PLAYLIST)
                throw new PreparedHlsManifest.Rejected("resource_limit");
            String key = kind + ":" + depth + ":" + url + ":" + suffix;
            String existing=byKey.get(key);
            if(existing!=null) return existing;
            if(byId.size()>=MAX_ROUTES || retainedChars + key.length() + url.length() > 1536*1024L) throw new PreparedHlsManifest.Rejected("resource_limit");
            String token=Integer.toHexString(byId.size()+1)+suffix;
            retainedChars += key.length() + url.length();
            byId.put(token,new Route(url,kind,depth,verifyTs)); byKey.put(key,token); return token;
        }
        synchronized Route get(String token) { return byId.get(token); }
    }
    private final Map<String,Session> sessions = new LinkedHashMap<>();
    synchronized void register(Session s) {
        sessions.put(s.id,s);
        while(sessions.size()>MAX_SESSIONS) sessions.remove(sessions.keySet().iterator().next());
    }
    synchronized void discard(String id){sessions.remove(id);}
    synchronized Session get(String id) { return sessions.get(id); }
}
