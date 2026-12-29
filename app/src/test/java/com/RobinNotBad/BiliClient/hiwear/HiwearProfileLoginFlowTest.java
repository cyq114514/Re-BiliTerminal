package com.RobinNotBad.BiliClient.hiwear;

import android.app.Application;
import android.app.Dialog;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Looper;
import android.view.View;
import android.view.ViewGroup;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.RadioGroup;
import android.widget.TextView;
import androidx.test.core.app.ApplicationProvider;
import com.RobinNotBad.BiliClient.BiliTerminal;
import com.RobinNotBad.BiliClient.BuildConfig;
import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.util.CenterThreadPool;
import com.RobinNotBad.BiliClient.util.ScreenProfile;
import com.RobinNotBad.BiliClient.util.SharedPreferencesUtil;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import okhttp3.OkHttpClient;
import okio.Buffer;
import org.json.JSONObject;
import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.Shadows;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;
import org.robolectric.annotation.Implementation;
import org.robolectric.annotation.Implements;
import org.robolectric.util.ReflectionHelpers;
import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application=Application.class,sdk=33,qualifiers="w192dp-h192dp-round-xhdpi",
        shadows=HiwearProfileLoginFlowTest.Offline.class)
public class HiwearProfileLoginFlowTest {
    @Implements(value=CenterThreadPool.class,isInAndroidSdk=false)
    public static class Offline {
        @Implementation protected static void run(Runnable work) { /* no unrelated app jobs */ }
    }
    @Rule public TemporaryFolder directory=new TemporaryFolder();
    private Context previous;
    private SharedPreferences previousPrefs,prefs;
    @Before public void setup(){
        previous=BiliTerminal.context;previousPrefs=SharedPreferencesUtil.sharedPreferences;
        Context app=ApplicationProvider.getApplicationContext();BiliTerminal.context=app;
        prefs=app.getSharedPreferences("hiwear_profile_fixture",Context.MODE_PRIVATE);
        SharedPreferencesUtil.sharedPreferences=prefs;
        prefs.edit().clear().putBoolean("setup",true).putBoolean("crash_report_enabled_v2",false)
                .putBoolean(SharedPreferencesUtil.HIWEAR_ANNOUNCEMENT_AUTO_CHECK,false)
                .putString("last_version",BuildConfig.VERSION_NAME)
                .putBoolean(SharedPreferencesUtil.ASYNC_INFLATE_ENABLE,false)
                .putBoolean(ScreenProfile.KEY_ROUND_ENABLED,true).commit();
    }
    @After public void restore(){
        prefs.edit().clear().commit();BiliTerminal.context=previous;
        SharedPreferencesUtil.sharedPreferences=previousPrefs;
    }

    private final class Fixture {
        final HiwearSessionsTest.Mem mem=new HiwearSessionsTest.Mem();
        final HiwearSessions sessions=new HiwearSessions(mem);
        final HiwearForegroundTest.Pump io=new HiwearForegroundTest.Pump(),main=new HiwearForegroundTest.Pump();
        final List<String> seen=new ArrayList<>();
        final HiwearForeground screen;
        Fixture(){
            OkHttpClient mock=new OkHttpClient.Builder().addInterceptor(chain->{
                Buffer body=new Buffer();chain.request().body().writeTo(body);
                try{
                    JSONObject req=new JSONObject(body.readUtf8()),p=req.getJSONObject("params");
                    String method=req.getString("method"),reply;
                    if("login".equals(method)){
                        assertEquals("fixture@example.invalid",p.getString("loginname"));
                        assertEquals("synthetic-password",p.getString("password"));
                        assertTrue(p.getBoolean("remember"));
                        if(!p.has("tfaCode")){
                            seen.add("initial");
                            reply="{\"tfaRequired\":true,\"providerId\":\"totp\",\"providers\":["
                                    +"{\"id\":\"email\",\"type\":\"code\"},{\"id\":\"totp\",\"type\":\"code\"}]}";
                        }else{
                            seen.add("verify");
                            assertEquals("totp",p.getString("tfaProvider"));
                            assertEquals("123456",p.getString("tfaCode"));assertFalse(p.getBoolean("trustDevice"));
                            sessions.active().saveFromResponse(HiwearSessions.ORIGIN,HiwearSessionsTest.jar(true));
                            reply="{\"result\":true,\"user\":{\"username\":\"fixture\",\"id\":\"42\"}}";
                        }
                    }else if("getUserInfo".equals(method)){
                        seen.add("profile");assertEquals("42",p.getString("userId"));
                        reply="{\"result\":true,\"username\":\"fixture\",\"id\":\"42\",\"displayText\":\"fixture profile\"}";
                    }else if("logout".equals(method)){
                        seen.add("logout");reply="{\"result\":true}";
                    }else throw new AssertionError("unexpected network action");
                    return HiwearTransferTest.res(chain.request(),200,"application/json",reply.getBytes(StandardCharsets.UTF_8),null);
                }catch(org.json.JSONException bad){throw new AssertionError(bad);}
            }).build();
            screen=new HiwearForeground(sessions,new HiwearAccountClient(mock),
                    new HiwearAttachmentTransfer(mock),directory.getRoot(),io,main);
        }
        void drain(){
            // Bounded iteration of exact worker/UI handoffs; no sleeps/real network.
            for(int i=0;i<8;i++){io.run();main.run();Shadows.shadowOf(Looper.getMainLooper()).idle();}
        }
    }
    private static Dialog dialog(HiwearAccountActivity page){
        Dialog d=ReflectionHelpers.getField(page,"profileDialog");assertNotNull(d);assertTrue(d.isShowing());return d;
    }
    private static void clickText(View root,String label){
        if(root instanceof TextView&&label.contentEquals(((TextView)root).getText())&&root.isClickable()){
            assertTrue(root.performClick());return;
        }
        if(root instanceof ViewGroup){
            ViewGroup group=(ViewGroup)root;
            for(int i=0;i<group.getChildCount();i++){
                View child=group.getChildAt(i);
                if(hasTextButton(child,label)){clickText(child,label);return;}
            }
        }
        fail("missing dialog button "+label);
    }
    private static boolean hasTextButton(View root,String label){
        if(root instanceof TextView&&label.contentEquals(((TextView)root).getText())&&root.isClickable())return true;
        if(root instanceof ViewGroup){ViewGroup group=(ViewGroup)root;
            for(int i=0;i<group.getChildCount();i++)if(hasTextButton(group.getChildAt(i),label))return true;}
        return false;
    }
    private static void fill(Dialog form){
        ((EditText)form.findViewById(R.id.hiwear_login_name)).setText("fixture@example.invalid");
        ((EditText)form.findViewById(R.id.hiwear_login_password)).setText("synthetic-password");
        CheckBox remember=form.findViewById(R.id.hiwear_remember),trust=form.findViewById(R.id.hiwear_trust);
        assertFalse(remember.isChecked());assertFalse(trust.isChecked());
        remember.performClick();assertTrue(remember.isChecked());assertFalse(trust.isChecked());
    }

    private static void assertInlineEditor(HiwearAccountActivity page,boolean visible,boolean enabled){
        for(int id:new int[]{R.id.hiwear_login_name,R.id.hiwear_login_password,
                R.id.hiwear_remember,R.id.hiwear_trust,R.id.hiwear_login}){
            View view=page.findViewById(id);
            assertEquals(visible?View.VISIBLE:View.GONE,view.getVisibility());
            assertEquals(enabled,view.isEnabled());
        }
    }
    private static void fillInline(HiwearAccountActivity page){
        assertInlineEditor(page,true,true);
        ((EditText)page.findViewById(R.id.hiwear_login_name)).setText("fixture@example.invalid");
        ((EditText)page.findViewById(R.id.hiwear_login_password)).setText("synthetic-password");
        CheckBox remember=page.findViewById(R.id.hiwear_remember),trust=page.findViewById(R.id.hiwear_trust);
        assertFalse(remember.isChecked());assertFalse(trust.isChecked());
        remember.performClick();assertTrue(remember.isChecked());assertFalse(trust.isChecked());
        assertTrue(page.findViewById(R.id.hiwear_login).performClick());
    }
    private static void finishInlineChallenge(HiwearAccountActivity page){
        assertInlineEditor(page,true,false);
        assertEquals(View.VISIBLE,page.findViewById(R.id.hiwear_challenge).getVisibility());
        assertEquals(View.VISIBLE,page.findViewById(R.id.hiwear_cancel).getVisibility());
        assertTrue(page.findViewById(R.id.hiwear_cancel).isEnabled());
        assertTrue(page.findViewById(R.id.hiwear_verify).isEnabled());
        RadioGroup methods=page.findViewById(R.id.hiwear_providers);
        assertEquals(2,methods.getChildCount());
        View totp=null;
        for(int i=0;i<methods.getChildCount();i++){
            View method=methods.getChildAt(i);
            if(((TextView)method).getText().toString().endsWith("totp"))totp=method;
        }
        assertNotNull(totp);assertTrue(totp.isEnabled());
        totp.performClick();
        assertEquals(totp.getId(),methods.getCheckedRadioButtonId());
        ((EditText)page.findViewById(R.id.hiwear_otp)).setText("123456");
        assertTrue(page.findViewById(R.id.hiwear_verify).performClick());
    }

    @Test public void inlineNoticeHidesSignedInCredentialsAndRestoresLoginAfterLogout(){
        Context app=ApplicationProvider.getApplicationContext();Fixture fixture=new Fixture();
        Intent intent=HiwearAccountActivity.open(app)
                .putExtra("notice_topic",com.RobinNotBad.BiliClient.api.HiwearAnnouncementApi.ANNOUNCEMENT_TOPIC_ID)
                .putExtra("notice_post",42L).putExtra("notice_floor",1)
                .putExtra("notice_author","Qcumber100").putExtra("notice_number","fixture");
        try(var controller=Robolectric.buildActivity(HiwearAccountActivity.class,intent).create()){
            HiwearAccountActivity page=controller.get();
            ReflectionHelpers.setField(page,"foreground",fixture.screen);
            controller.start().resume().visible();fixture.drain();
            assertTrue(fixture.seen.isEmpty());assertInlineEditor(page,true,true);
            TextView query=page.findViewById(R.id.hiwear_query);
            assertEquals(View.VISIBLE,query.getVisibility());assertTrue(query.isEnabled());
            assertEquals("匿名查询该公告附件",query.getText().toString());

            fillInline(page);fixture.drain();
            finishInlineChallenge(page);fixture.drain();
            HiwearSessions.Handle owner=fixture.sessions.active();
            assertTrue(owner.signedIn());assertInlineEditor(page,false,false);
            assertEquals(java.util.Arrays.asList("initial","verify"),fixture.seen);
            assertEquals(View.GONE,page.findViewById(R.id.hiwear_challenge).getVisibility());
            assertEquals("",((EditText)page.findViewById(R.id.hiwear_login_name)).getText().toString());
            assertEquals("",((EditText)page.findViewById(R.id.hiwear_login_password)).getText().toString());
            assertFalse(((CheckBox)page.findViewById(R.id.hiwear_remember)).isChecked());
            assertFalse(((CheckBox)page.findViewById(R.id.hiwear_trust)).isChecked());
            assertTrue(query.isEnabled());assertEquals("使用 HiWear 账号查询公告附件",query.getText().toString());
            assertTrue(page.findViewById(R.id.hiwear_refresh_files).isEnabled());
            assertEquals(View.VISIBLE,page.findViewById(R.id.hiwear_logout).getVisibility());

            // A stale semantic click may bypass View's disabled touch dispatch;
            // even deliberately supplied hidden fixture text cannot replace a live owner.
            ((EditText)page.findViewById(R.id.hiwear_login_name)).setText("fixture@example.invalid");
            ((EditText)page.findViewById(R.id.hiwear_login_password)).setText("synthetic-password");
            page.findViewById(R.id.hiwear_login).performClick();fixture.drain();
            assertEquals(java.util.Arrays.asList("initial","verify"),fixture.seen);
            assertSame(owner,fixture.sessions.active());assertTrue(owner.signedIn());

            controller.pause().stop().restart().resume().visible();fixture.drain();
            assertInlineEditor(page,false,false);assertSame(owner,fixture.sessions.active());
            assertEquals(2,fixture.seen.size());assertTrue(query.isEnabled());
            assertTrue(page.findViewById(R.id.hiwear_logout).performClick());fixture.drain();
            assertFalse(owner.isCurrent());assertFalse(fixture.sessions.active().signedIn());
            assertEquals("",fixture.mem.raw);assertInlineEditor(page,true,true);
            assertEquals("匿名查询该公告附件",query.getText().toString());assertTrue(query.isEnabled());

            // Deliberately deliver the next synthetic HTTP challenge to its old
            // queued UI callback only after cancel and a replacement login.
            fillInline(page);
            HiwearSessions.Handle retired=fixture.sessions.active();
            fixture.io.run();
            assertTrue(page.findViewById(R.id.hiwear_cancel).performClick());
            assertFalse(retired.isCurrent());assertInlineEditor(page,true,true);
            assertEquals(View.GONE,page.findViewById(R.id.hiwear_challenge).getVisibility());
            assertEquals("",((EditText)page.findViewById(R.id.hiwear_login_password)).getText().toString());
            fillInline(page);fixture.drain();
            HiwearSessions.Handle replacement=fixture.sessions.active();
            assertNotSame(retired,replacement);assertFalse(retired.isCurrent());assertFalse(replacement.signedIn());
            assertEquals(java.util.Arrays.asList("initial","verify","logout","initial","initial"),fixture.seen);
            finishInlineChallenge(page);fixture.drain();
            assertSame(replacement,fixture.sessions.active());assertTrue(replacement.signedIn());
            assertInlineEditor(page,false,false);assertTrue(query.isEnabled());
            assertEquals(java.util.Arrays.asList("initial","verify","logout","initial","initial","verify"),fixture.seen);
        }

        // Reopen the ordinary "HiWear" page with an already authenticated local
        // owner, without notice or profile mode. This is the reported entry state.
        HiwearSessions.Handle reopenedOwner=fixture.sessions.active();
        assertTrue(reopenedOwner.signedIn());
        try(var controller=Robolectric.buildActivity(HiwearAccountActivity.class,
                HiwearAccountActivity.open(app)).create()){
            HiwearAccountActivity page=controller.get();
            ReflectionHelpers.setField(page,"foreground",fixture.screen);
            controller.start().resume().visible();fixture.drain();
            assertInlineEditor(page,false,false);assertSame(reopenedOwner,fixture.sessions.active());
            assertEquals(6,fixture.seen.size());
            assertEquals(View.GONE,page.findViewById(R.id.hiwear_query).getVisibility());
            assertTrue(page.findViewById(R.id.hiwear_refresh_files).isEnabled());
            assertTrue(page.findViewById(R.id.hiwear_logout).performClick());fixture.drain();
            assertInlineEditor(page,true,true);assertFalse(reopenedOwner.isCurrent());
            assertEquals("",fixture.mem.raw);assertEquals(7,fixture.seen.size());
        }
    }

    @Test public void profileUsesExplicitDialogsPreferredCodeAutomaticOwnProfileAndConfirmedLogout(){
        Context app=ApplicationProvider.getApplicationContext();
        Fixture fixture=new Fixture();
        Intent intent=HiwearAccountActivity.open(app).putExtra("show_profile",true);
        // Inject only the completed local-store opening seam, before actual
        // onStart. All UI events and the same session/HTTP entry points are real.
        try(var controller=Robolectric.buildActivity(HiwearAccountActivity.class,intent).create()){
            HiwearAccountActivity page=controller.get();
            ReflectionHelpers.setField(page,"foreground",fixture.screen);
            controller.start().resume().visible();fixture.drain();
            assertTrue(fixture.seen.isEmpty());
            assertEquals(View.GONE,page.findViewById(R.id.hiwear_login_name).getVisibility());
            assertEquals(View.GONE,page.findViewById(R.id.hiwear_logout).getVisibility());
            assertTrue(page.findViewById(R.id.hiwear_login).performClick());
            Dialog form=dialog(page);
            assertTrue(form.findViewById(R.id.hiwear_dialog_submit).performClick());
            assertSame(form,dialog(page));assertTrue(fixture.seen.isEmpty());
            fill(form);
            assertTrue(form.findViewById(R.id.hiwear_dialog_submit).performClick());fixture.drain();
            assertEquals(java.util.Arrays.asList("initial"),fixture.seen);
            assertEquals("",((EditText)form.findViewById(R.id.hiwear_login_password)).getText().toString());
            Dialog challenge=dialog(page);assertNotSame(form,challenge);
            RadioGroup providers=challenge.findViewById(R.id.hiwear_providers);
            assertEquals(2,providers.getChildCount());assertEquals(providers.getChildAt(0).getId(),providers.getCheckedRadioButtonId());
            assertTrue(((TextView)providers.getChildAt(0)).getText().toString().contains("totp"));
            assertTrue(challenge.findViewById(R.id.hiwear_dialog_submit).performClick());
            assertSame(challenge,dialog(page));assertEquals(1,fixture.seen.size());
            ((EditText)challenge.findViewById(R.id.hiwear_otp)).setText("123456");
            assertTrue(challenge.findViewById(R.id.hiwear_dialog_submit).performClick());fixture.drain();
            assertEquals(java.util.Arrays.asList("initial","verify","profile"),fixture.seen);
            assertTrue(fixture.sessions.active().signedIn());assertEquals("42",fixture.sessions.active().displayUserId());
            assertTrue(((TextView)page.findViewById(R.id.hiwear_account_status)).getText().toString().contains("fixture profile"));
            assertEquals(View.GONE,page.findViewById(R.id.hiwear_login).getVisibility());
            assertEquals(View.VISIBLE,page.findViewById(R.id.hiwear_logout).getVisibility());
            assertEquals("",((EditText)challenge.findViewById(R.id.hiwear_otp)).getText().toString());
            assertTrue(page.findViewById(R.id.hiwear_logout).performClick());
            Dialog confirm=dialog(page);confirm.dismiss();fixture.drain();
            assertTrue(fixture.sessions.active().signedIn());assertEquals(3,fixture.seen.size());
            assertTrue(page.findViewById(R.id.hiwear_logout).performClick());
            clickText(dialog(page).getWindow().getDecorView(),"退出");fixture.drain();
            assertEquals(java.util.Arrays.asList("initial","verify","profile","logout"),fixture.seen);
            assertFalse(fixture.sessions.active().signedIn());assertEquals("",fixture.mem.raw);
        }
    }
    @Test public void dismissingActualChallengeRevokesOnlyThatPendingAttempt(){
        Context app=ApplicationProvider.getApplicationContext();Fixture fixture=new Fixture();
        try(var controller=Robolectric.buildActivity(HiwearAccountActivity.class,
                HiwearAccountActivity.open(app).putExtra("show_profile",true)).create()){
            HiwearAccountActivity page=controller.get();ReflectionHelpers.setField(page,"foreground",fixture.screen);
            controller.start().resume().visible();fixture.drain();
            assertTrue(page.findViewById(R.id.hiwear_login).performClick());
            Dialog form=dialog(page);fill(form);assertTrue(form.findViewById(R.id.hiwear_dialog_submit).performClick());fixture.drain();
            HiwearSessions.Handle pending=fixture.sessions.active();
            Dialog challenge=dialog(page);
            ((EditText)challenge.findViewById(R.id.hiwear_otp)).setText("123456");
            challenge.dismiss();fixture.drain();
            assertFalse(pending.isCurrent());assertFalse(fixture.sessions.active().signedIn());
            assertEquals(java.util.Arrays.asList("initial"),fixture.seen);
            assertEquals("",fixture.mem.raw);assertEquals("",((EditText)challenge.findViewById(R.id.hiwear_otp)).getText().toString());
            assertTrue(page.findViewById(R.id.hiwear_login).isEnabled());
        }
    }

    @Test public void returningToMyProfileLoadsAgainWithoutReloginOrInterruptingPendingSaf() throws Exception {
        Context app=ApplicationProvider.getApplicationContext();Fixture fixture=new Fixture();
        try(var controller=Robolectric.buildActivity(HiwearAccountActivity.class,
                HiwearAccountActivity.open(app).putExtra("show_profile",true)).create()){
            HiwearAccountActivity page=controller.get();ReflectionHelpers.setField(page,"foreground",fixture.screen);
            controller.start().resume().visible();fixture.drain();
            assertTrue(page.findViewById(R.id.hiwear_login).performClick());
            Dialog form=dialog(page);fill(form);assertTrue(form.findViewById(R.id.hiwear_dialog_submit).performClick());fixture.drain();
            Dialog challenge=dialog(page);((EditText)challenge.findViewById(R.id.hiwear_otp)).setText("123456");
            assertTrue(challenge.findViewById(R.id.hiwear_dialog_submit).performClick());fixture.drain();
            assertEquals(java.util.Arrays.asList("initial","verify","profile"),fixture.seen);
            HiwearSessions.Handle owner=fixture.sessions.active();
            assertTrue(owner.signedIn());
            // While this Activity is hidden, a completed local attachment becomes
            // available. The resume refresh must not cancel the new history.
            controller.pause().stop();
            assertEquals("",ReflectionHelpers.getField(page,"message"));
            java.io.File saved=directory.newFile("resume-fixture.bin");
            java.nio.file.Files.write(saved.toPath(),new byte[]{1,2,3});
            // Robolectric API33 restart() calls Activity.performRestart(true),
            // which itself performs onStart; don't dispatch a duplicate onStart.
            controller.restart().resume().visible();fixture.drain();
            assertEquals(java.util.Arrays.asList("initial","verify","profile","profile"),fixture.seen);
            assertSame(owner,fixture.sessions.active());assertTrue(owner.signedIn());
            assertTrue(((TextView)page.findViewById(R.id.hiwear_account_status)).getText().toString().contains("fixture profile"));
            ViewGroup history=page.findViewById(R.id.hiwear_history_list);
            assertEquals(3,history.getChildCount());
            assertTrue(((TextView)history.getChildAt(0)).getText().toString().contains("resume-fixture.bin"));

            // Inject only the existing pending SAF result seam. The caller has
            // chosen this completed file, but no document destination exists yet.
            ReflectionHelpers.setField(page,"selectedExport",saved);
            controller.pause().stop().restart().resume().visible();fixture.drain();
            assertSame(saved,ReflectionHelpers.getField(page,"selectedExport"));
            assertNull(ReflectionHelpers.getField(page,"selectedDestination"));
            assertEquals(4,fixture.seen.size());assertSame(owner,fixture.sessions.active());
            int request=ReflectionHelpers.getStaticField(HiwearAccountActivity.class,"CREATE_FILE");
            page.onActivityResult(request,android.app.Activity.RESULT_CANCELED,null);fixture.drain();
            assertNull(ReflectionHelpers.getField(page,"selectedExport"));
            assertEquals(4,fixture.seen.size());
            assertTrue(((TextView)page.findViewById(R.id.hiwear_account_status)).getText().toString().contains("未另存文件"));
        }
    }
}
