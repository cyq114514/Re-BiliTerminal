package com.RobinNotBad.BiliClient.hiwear;

import okhttp3.Cookie;
import okhttp3.CookieJar;
import okhttp3.HttpUrl;
import org.json.JSONObject;
import org.junit.Test;
import java.util.ArrayList;
import java.util.List;
import static org.junit.Assert.*;

@org.junit.runner.RunWith(org.robolectric.RobolectricTestRunner.class)
@org.robolectric.annotation.Config(sdk = 33)
public class HiwearSessionsTest {
    static class Mem implements HiwearSessions.Store {
        String raw = "";
        public String read(){return raw;}
        public void write(String v){raw=v;}
    }
    static final HttpUrl H = HiwearSessions.ORIGIN;
    static Cookie cookie(String name, String value, boolean persistent) {
        return Cookie.parse(H, name+"="+value+"; Path=/; Secure; HttpOnly"+(persistent?"; Max-Age=3600":""));
    }
    static List<Cookie> jar(boolean persistent) {
        List<Cookie> out = new ArrayList<>();
        out.add(cookie("xf_user","fixtureAccount",persistent));
        out.add(cookie("xf_session","fixtureSession",false));
        out.add(cookie("xf_csrf","fixtureCsrf",true));
        out.add(cookie("xf_tfa_trust","fixtureTrust",true));
        return out;
    }
    static boolean contains(CookieJar jar, String name) {
        for (Cookie c: jar.loadForRequest(H)) if (c.name().equals(name)) return true;
        return false;
    }
    @Test public void optionsAreIndependentAndSessionOnlyNeverBecomesPersistent() throws Exception {
        for (boolean remember:new boolean[]{false,true}) for(boolean trust:new boolean[]{false,true})
            for(boolean persistent:new boolean[]{false,true}) {
                Mem mem = new Mem();
                HiwearSessions session = new HiwearSessions(mem);
                HiwearSessions.Handle a = session.begin("fixture",remember,trust);
                JSONObject p = a.loginParams("placeholder", "email", "000000");
                assertEquals(remember,p.getBoolean("remember")); assertEquals(trust,p.getBoolean("trustDevice"));
                a.saveFromResponse(H, jar(persistent));
                assertTrue(mem.raw.isEmpty()); assertFalse(a.signedIn());
                assertTrue(a.stageConfirmation("fixture"));assertTrue(a.acceptConfirmation()); assertTrue(a.signedIn());
                assertFalse(mem.raw.contains("fixtureSession")); assertFalse(mem.raw.contains("fixtureCsrf"));
                assertEquals(remember && persistent,mem.raw.contains("fixtureAccount"));
                assertEquals(trust,mem.raw.contains("fixtureTrust"));
                HiwearSessions.Handle fresh = new HiwearSessions(mem).active();
                assertEquals(remember && persistent,fresh.signedIn());
                assertEquals(trust,contains(fresh,"xf_tfa_trust"));
                assertFalse(contains(fresh,"xf_session"));
            }
    }
    @Test public void cancelledAndReplacedCallbacksCannotRepopulateOwnerOrStore(){
        Mem m=new Mem(); HiwearSessions sessions=new HiwearSessions(m);
        HiwearSessions.Handle a=sessions.begin("one",true,true), b=sessions.begin("two",false,false);
        a.saveFromResponse(H,jar(true)); assertFalse(a.stageConfirmation("one")); a.abandon();
        assertTrue(b.isCurrent()); b.saveFromResponse(H,jar(true)); assertTrue(b.stageConfirmation("two"));assertTrue(b.acceptConfirmation());
        CookieJar retired=sessions.logout(); assertFalse(contains(retired,"xf_user")); assertFalse(retired.loadForRequest(H.resolve("/forumcopilot.php")).isEmpty()); assertTrue(retired.loadForRequest(H.resolve("/forumcopilot.php")).isEmpty()); assertFalse(b.signedIn());
        b.saveFromResponse(H,jar(true)); retired.saveFromResponse(H,jar(true)); assertTrue(m.raw.isEmpty());
        assertFalse(contains(sessions.active(),"xf_user")); assertFalse(contains(b,"xf_user"));
    }
    @Test public void malformedStoredConsentCannotRestoreSession() throws Exception {
        Mem m=new Mem(); HiwearSessions s=new HiwearSessions(m);
        HiwearSessions.Handle h=s.begin("A",true,true);h.saveFromResponse(H,jar(true));assertTrue(h.stageConfirmation("A"));assertTrue(h.acceptConfirmation());
        m.raw=new JSONObject(m.raw).put("remember","true").toString();
        HiwearSessions restored=new HiwearSessions(m);assertFalse(restored.active().signedIn());assertTrue(m.raw.isEmpty());
    }
    @Test public void exactHttpsHostAndDeletionAreEnforced() {
        Mem m=new Mem(); HiwearSessions s=new HiwearSessions(m); HiwearSessions.Handle h=s.begin("X",true,false);
        h.saveFromResponse(H,jar(true)); assertTrue(h.stageConfirmation("X"));assertTrue(h.acceptConfirmation()); assertTrue(contains(h,"xf_user"));
        for(String u:new String[]{"http://bbs.hiwear.net", "https://test.hiwear.net", "https://bbs.hiwear.net:444"})
            assertTrue(h.loadForRequest(HttpUrl.parse(u)).isEmpty());
        h.saveFromResponse(H,java.util.Arrays.asList(Cookie.parse(H,"xf_user=; Path=/; Max-Age=0; Secure")));
        assertFalse(contains(h,"xf_user")); assertFalse(new HiwearSessions(m).active().signedIn());
    }
}
