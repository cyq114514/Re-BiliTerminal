package com.RobinNotBad.BiliClient.hiwear;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Iterator;
import java.util.List;

import okhttp3.Cookie;
import okhttp3.CookieJar;
import okhttp3.HttpUrl;

/**
 * HiWear-only credentials. A login attempt owns its cookie jar, including both TFA steps.
 * A late request after cancellation, logout or account replacement cannot revive the old jar.
 * Derived from Q100's HiWear cookie handling in Re-BiliTerminal #264.
 * No Bilibili client, backup preferences or process-global CookieManager is used.
 */
public final class HiwearSessions {
    interface Store {
        String read();
        void write(String value);
        default void flush() throws java.io.IOException {}
    }
    void flush() throws java.io.IOException { store.flush(); }

    private static final String HOST = "bbs.hiwear.net";
    static final HttpUrl ORIGIN = HttpUrl.parse("https://" + HOST + "/");
    private static final int MAX_COOKIES = 16;
    private static final int MAX_COOKIE_CHARS = 4096;
    private final Store store;
    private Handle current;

    HiwearSessions(Store store) {
        this.store = store;
        current = new Handle(this, "", false, false);
        restore(store.read());
    }

    /** Explicit action only. Replacing an account retires all old pending response callbacks. */
    public synchronized Handle begin(String login, boolean remember, boolean trustDevice) {
        String identity = cleanName(login);
        if (identity.isEmpty()) throw new IllegalArgumentException("请输入 HiWear 登录名");
        Handle next = new Handle(this, identity, remember, trustDevice);
        if (trustDevice && identity.equals(current.login) && current.trust) {
            for (Cookie c : current.cookies) if (isTrust(c.name()) && alive(c)) next.cookies.add(c);
        }
        next.pending=true;
        current = next;
        // Never retain a previous account when a new login was explicitly requested.
        // Clear old durable authentication before starting network I/O. New cookies
        // must wait for an explicit current owner acceptance of the reply.
        store.write("");
        return current;
    }

    public synchronized Handle active() { return current; }

    /** Keep a server-logout snapshot only for this outgoing request; reject all responses. */
    public synchronized RetiredSession logout() {
        final List<Cookie> retired = new ArrayList<>(current.cookies);
        final boolean authenticated=(current.authenticated || current.staged) && current.hasAuthenticationCookie();
        current = new Handle(this, "", false, false);
        store.write("");
        return new RetiredSession(authenticated,retired);
    }

    static final class RetiredSession implements CookieJar {
        private final List<Cookie> cookies;
        private boolean consumed;
        private boolean sent;
        RetiredSession(boolean authenticated,List<Cookie> cookies) {
            this.cookies=authenticated?cookies:new ArrayList<>();
        }
        synchronized boolean hasSession() {
            for(Cookie c:matching(cookies,ORIGIN.resolve("/forumcopilot.php")))
                if(isAuthentication(c))return !consumed;
            return false;
        }
        synchronized boolean didSendSession(){return sent;}
        @Override public synchronized List<Cookie> loadForRequest(HttpUrl url) {
            if(consumed || !origin(url) || !"/forumcopilot.php".equals(url.encodedPath()))return Collections.emptyList();
            consumed=true;
            List<Cookie> result=matching(cookies,url);cookies.clear();
            for(Cookie c:result)if(isAuthentication(c)){sent=true;break;}
            return sent?result:Collections.emptyList();
        }
        @Override public void saveFromResponse(HttpUrl url,List<Cookie> cookies){}
    }

    public static final class Handle implements CookieJar {
        private final HiwearSessions owner;
        private final String login;
        private final boolean remember, trust;
        private final List<Cookie> cookies = new ArrayList<>();
        private boolean authenticated;
        private boolean staged;
        private boolean pending;
        private boolean initialSent,inFlight;
        private List<String> allowedProviders=Collections.emptyList();
        private String displayName = "";
        private String displayUserId = "";
        // Main-thread receipts only, scoped to this exact login. Never serialized.
        static final class Reaction {
            final boolean liked;
            final int count;
            Reaction(boolean liked, int count) { this.liked = liked; this.count = count; }
        }
        final java.util.Map<Long, Reaction> reactions = new java.util.LinkedHashMap<>();

        private Handle(HiwearSessions owner, String login, boolean remember, boolean trust) {
            this.owner = owner;
            this.login = login;
            this.remember = remember;
            this.trust = trust;
        }

        /** Both options belong to this attempt, not the last account's preferences. */
        JSONObject loginParams(String password, String provider, String code) throws JSONException {
            if (password == null || password.isEmpty()) throw new IllegalArgumentException("请输入密码");
            JSONObject p = new JSONObject().put("loginname", login).put("password", password)
                    .put("remember", remember);
            if (code != null && !code.trim().isEmpty()) {
                p.put("tfaCode", code.trim()).put("trustDevice", trust);
                if (provider != null && !provider.trim().isEmpty()) p.put("tfaProvider", provider.trim());
            }
            return p;
        }

        /** HTTP response alone must never commit persistent credentials. */
        boolean stageConfirmation(String name) { return stageConfirmation(name,""); }
        boolean stageConfirmation(String name,String id) {
            synchronized(owner) {
                if(owner.current!=this || authenticated || staged || !hasAuthenticationCookie())return false;
                displayName=cleanName(name);
                if(displayName.isEmpty())return false;
                displayUserId=userId(id);
                staged=true;inFlight=false;allowedProviders=Collections.emptyList();return true;
            }
        }

        boolean acceptConfirmation() {
            synchronized(owner) {
                if(owner.current!=this || !staged || authenticated || !hasAuthenticationCookie())return false;
                staged=false;pending=false;authenticated=true;owner.persist();return true;
            }
        }

        boolean challenge(List<String> providers) {
            synchronized(owner) {
                if(owner.current!=this || authenticated || staged)return false;
                inFlight=false;allowedProviders=new ArrayList<>(providers);return !allowedProviders.isEmpty();
            }
        }
        boolean permitsCode(String provider,String code) {
            synchronized(owner) {
                return owner.current==this && pending && !inFlight && !authenticated && !staged && provider!=null &&
                        allowedProviders.contains(provider) && code!=null && code.trim().length()<=128 &&
                        code.trim().matches("[A-Za-z0-9-]+");
            }
        }
        boolean maySubmit(String provider,String code) {
            synchronized(owner) {
                if(owner.current!=this || !pending || inFlight || authenticated || staged)return false;
                if(provider==null && code==null) {
                    if(initialSent)return false;
                    initialSent=true;
                } else {
                    if(!permitsCode(provider,code))return false;
                    allowedProviders=Collections.emptyList();
                }
                inFlight=true;return true;
            }
        }
        boolean canAccessAttachments() {
            synchronized(owner){return owner.current==this && !pending;}
        }

        public boolean isCurrent() { synchronized (owner) { return owner.current == this; } }
        public boolean signedIn() {
            synchronized (owner) { return owner.current == this && authenticated && hasAuthenticationCookie(); }
        }
        public String displayName() { synchronized (owner) { return signedIn() ? displayName : ""; } }
        String displayUserId() { synchronized (owner) { return signedIn() ? displayUserId : ""; } }

        /** Cancel this exact attempt only, not a different/newer account. */
        public void abandon() {
            synchronized (owner) {
                if (owner.current == this && !authenticated) owner.logout();
            }
        }

        /** Revoke an in-flight attempt even if its HTTP result beat its undelivered UI callback. */
        void revoke() {
            synchronized (owner) { if (owner.current == this) owner.logout(); }
        }

        CookieJar attachmentJar() {return signedIn()?this:CookieJar.NO_COOKIES;}

        boolean publishFile(java.io.File from, java.io.File to) {
            synchronized (owner) { return owner.current == this && from.renameTo(to); }
        }

        @Override public List<Cookie> loadForRequest(HttpUrl url) {
            synchronized (owner) {
                return owner.current == this ? matching(cookies, url) : Collections.emptyList();
            }
        }

        @Override public void saveFromResponse(HttpUrl url, List<Cookie> incoming) {
            synchronized (owner) {
                if (owner.current != this || !origin(url) || incoming == null) return;
                boolean dirty = false;
                for (Cookie c : incoming) {
                    if (!allowed(c) || (isTrust(c.name()) && !trust)) continue;
                    for (Iterator<Cookie> it = cookies.iterator(); it.hasNext();) {
                        Cookie old = it.next();
                        if (!alive(old) || (old.name().equals(c.name())
                                && old.domain().equals(c.domain()) && old.path().equals(c.path()))) {
                            it.remove();
                            dirty = true;
                        }
                    }
                    if (alive(c) && !c.value().isEmpty() && cookies.size() < MAX_COOKIES) { cookies.add(c); dirty = true; }
                }
                if (dirty && authenticated) owner.persist();
            }
        }

        private boolean hasAuthenticationCookie() {
            for(Cookie c:matching(cookies,ORIGIN.resolve("/forumcopilot.php")))if(isAuthentication(c))return true;
            return false;
        }
    }

    /** Exact positive decimal forum ID only; no coercion of JSON floats/booleans. */
    static String userId(Object value) {
        if(!(value instanceof String || value instanceof Integer || value instanceof Long))return "";
        String text=value.toString();
        if(!text.matches("[1-9][0-9]{0,18}"))return "";
        try{Long.parseLong(text);return text;}catch(NumberFormatException overflow){return "";}
    }

    private static String cleanName(String s) {
        if (s == null || s.length() > 256 || s.matches("(?s).*?[\\p{Cc}\\p{Cf}].*")) return "";
        return s.trim();
    }
    private static boolean isAuthentication(Cookie c) {
        return "xf_user".equals(c.name()) || "xf_session".equals(c.name());
    }
    private static boolean isTrust(String n) { return "tfa_trust".equals(n) || "xf_tfa_trust".equals(n); }
    private static boolean alive(Cookie c) { return c.expiresAt() > System.currentTimeMillis(); }
    private static boolean origin(HttpUrl u) {
        return u != null && u.isHttps() && u.port() == 443 && HOST.equals(u.host())
                && u.username().isEmpty() && u.password().isEmpty();
    }
    private static boolean allowed(Cookie c) {
        if (c == null || c.toString().length() > MAX_COOKIE_CHARS) return false;
        if (!(HOST.equals(c.domain()) || (!c.hostOnly() && "hiwear.net".equals(c.domain())))) return false;
        String n = c.name();
        return "xf_user".equals(n) || "xf_session".equals(n) || "xf_csrf".equals(n) || isTrust(n);
    }
    private static List<Cookie> matching(List<Cookie> jar, HttpUrl u) {
        if (!origin(u)) return Collections.emptyList();
        List<Cookie> out = new ArrayList<>();
        for (Cookie c : jar) if (alive(c) && c.matches(u)) out.add(c);
        return out;
    }

    private void persist() {
        try {
            JSONArray items = new JSONArray();
            boolean loginPersisted = false, trustPersisted = false;
            for (Cookie c : current.cookies) {
                if (!allowed(c) || c.value().isEmpty() || !c.persistent() || !alive(c)) continue;
                if (isTrust(c.name())) {
                    if (!current.trust) continue;
                    trustPersisted = true;
                } else {
                    // Never elevate session/CSRF cookies to long-lived authentication.
                    if (!current.authenticated || !current.remember || !"xf_user".equals(c.name())) continue;
                    loginPersisted = true;
                }
                items.put(c.toString()); // app-private store only; never print, export, or back up
            }
            if (items.length() == 0) { store.write(""); return; }
            store.write(new JSONObject().put("login", current.login)
                    .put("name", loginPersisted ? current.displayName : "")
                    .put("userId", loginPersisted ? current.displayUserId : "")
                    .put("remember", loginPersisted).put("trust", trustPersisted)
                    .put("cookies", items).toString());
        } catch (JSONException invalid) { store.write(""); }
    }

    private void restore(String raw) {
        if (raw == null || raw.isEmpty()) return;
        try {
            if (raw.length() > MAX_COOKIE_CHARS * MAX_COOKIES + 2048) { store.write(""); return; }
            JSONObject data = new JSONObject(raw);
            String login = cleanName(data.getString("login"));
            JSONArray values = data.getJSONArray("cookies");
            if (login.isEmpty() || values.length() > MAX_COOKIES) { store.write(""); return; }
            if (!(data.opt("remember") instanceof Boolean) || !(data.opt("trust") instanceof Boolean)) {
                store.write(""); return;
            }
            Handle h = new Handle(this, login, data.getBoolean("remember"), data.getBoolean("trust"));
            h.displayName = cleanName(data.optString("name", ""));
            h.displayUserId = userId(data.opt("userId"));
            for (int i = 0; i < values.length(); i++) {
                Object item = values.opt(i);
                if (!(item instanceof String) || ((String) item).length() > MAX_COOKIE_CHARS) continue;
                Cookie c = Cookie.parse(ORIGIN, (String) item);
                if (!allowed(c) || c.value().isEmpty() || !c.persistent() || !alive(c)) continue;
                if (isTrust(c.name()) && h.trust) h.cookies.add(c);
                else if ("xf_user".equals(c.name()) && h.remember && !h.displayName.isEmpty()) {
                    h.cookies.add(c); h.authenticated = true;
                }
            }
            current = h;
            persist(); // prune expired, unsupported or inconsistent entries
        } catch (JSONException invalid) { store.write(""); }
    }
}
