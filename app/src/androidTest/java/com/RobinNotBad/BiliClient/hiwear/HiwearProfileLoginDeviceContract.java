package com.RobinNotBad.BiliClient.hiwear;

import android.app.Dialog;
import android.app.Instrumentation;
import android.content.Context;
import android.content.SharedPreferences;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.View;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.RadioGroup;
import android.widget.TextView;
import androidx.lifecycle.Lifecycle;
import androidx.test.core.app.ActivityScenario;
import com.RobinNotBad.BiliClient.BuildConfig;
import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.util.SharedPreferencesUtil;
import java.io.File;
import java.io.IOException;
import java.lang.reflect.Field;
import java.util.Arrays;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import okhttp3.Cookie;
import okhttp3.OkHttpClient;
import okhttp3.Protocol;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;
import okhttp3.MediaType;
import okio.Buffer;
import org.json.JSONObject;

/**
 * Actual Android Activity, Dialog, View semantic clicks and lifecycle, using only
 * a fake account wire response. Not a physical touch, IME, screen/geometry or
 * real forum/credential test. The existing physical account/attachment contract
 * and all its evidence remain independent and unchanged.
 */
public final class HiwearProfileLoginDeviceContract {
    private HiwearProfileLoginDeviceContract(){}
    private static final String PKG="com.RobinNotBad.BiliClient.re.test";
    private static final String LOGIN="fixture@example.invalid",PASSWORD="synthetic-password",CODE="123456";
    private static final String PROFILE="synthetic profile";
    private static final class Mem implements HiwearSessions.Store{
        volatile String state="";
        public String read(){return state;}
        public void write(String next){state=next;}
    }
    private static void need(boolean condition,String label){if(!condition)throw new AssertionError(label);}
    private static Object field(HiwearAccountActivity page,String name){
        try{Field f=HiwearAccountActivity.class.getDeclaredField(name);f.setAccessible(true);return f.get(page);}
        catch(ReflectiveOperationException bad){throw new AssertionError("fixture seam absent",bad);}
    }
    private static Dialog currentDialog(HiwearAccountActivity page){return (Dialog)field(page,"profileDialog");}
    private static boolean active(View v){
        return v!=null&&v.isAttachedToWindow()&&v.isShown()&&v.isEnabled();
    }
    private static boolean click(View v){
        need(active(v),"active semantic click target");return v.performClick();
    }
    private interface Probe {boolean check(HiwearAccountActivity page);}
    private static void await(Instrumentation r,ActivityScenario<HiwearAccountActivity> scenario,Probe probe,String label){
        long end=SystemClock.uptimeMillis()+10000;
        do{
            AtomicBoolean ready=new AtomicBoolean();
            scenario.onActivity(page->ready.set(probe.check(page)));
            if(ready.get())return;
            r.waitForIdleSync();SystemClock.sleep(50);
        }while(SystemClock.uptimeMillis()<end);
        throw new AssertionError(label);
    }

    public static void run(Instrumentation runner)throws Exception {
        Context context=runner.getTargetContext();
        need(BuildConfig.DEBUG&&PKG.equals(context.getPackageName())
                &&("goldfish".equals(Build.HARDWARE)||"ranchu".equals(Build.HARDWARE)),"isolated debug emulator only");
        SharedPreferences prefs=context.getSharedPreferences("default",0);
        need(prefs.getLong("mid",0L)==0L&&prefs.getString(SharedPreferencesUtil.cookies,"").isEmpty(),"signed-out synthetic fixture only");
        HiwearAccountActivity.TestFactory previous=HiwearAccountActivity.testFactory;
        need(previous==null,"account fixture exclusive");
        File root=context.getFilesDir().getCanonicalFile();
        File directory=new File(root,"hiwear-profile-modal-fixture-"+System.nanoTime());
        need(directory.mkdir()&&directory.getCanonicalFile().equals(directory),"private fixture directory");
        ThreadPoolExecutor io=new ThreadPoolExecutor(0,1,20,TimeUnit.SECONDS,new ArrayBlockingQueue<>(4));
        Mem mem=new Mem();HiwearSessions sessions=new HiwearSessions(mem);
        AtomicInteger opens=new AtomicInteger(),loginCalls=new AtomicInteger(),profileCalls=new AtomicInteger();
        OkHttpClient wire=new OkHttpClient.Builder().addInterceptor(chain->{
            Request request=chain.request();
            need("https://bbs.hiwear.net/forumcopilot.php".equals(request.url().toString())&&"POST".equals(request.method()),
                    "all account exchange stopped by one synthetic interceptor");
            Buffer body=new Buffer();request.body().writeTo(body);
            try{
                JSONObject json=new JSONObject(body.readUtf8()),params=json.getJSONObject("params");
                String method=json.getString("method"),reply;
                if("login".equals(method)){
                    need(LOGIN.equals(params.opt("loginname"))&&PASSWORD.equals(params.opt("password")),
                            "synthetic form values reached actual client");
                    need(Boolean.TRUE.equals(params.opt("remember")),"explicit remember choice");
                    int n=loginCalls.incrementAndGet();
                    if(n==1){
                        need(!params.has("tfaCode")&&!params.has("trustDevice"),"no implicit two-step trust on initial login");
                        reply="{\"tfaRequired\":true,\"providerId\":\"totp\",\"providers\":["
                                +"{\"id\":\"email\",\"type\":\"code\"},{\"id\":\"totp\"},{\"id\":\"key\",\"type\":\"passkey\"}]}";
                    }else if(n==2){
                        need("totp".equals(params.opt("tfaProvider"))&&CODE.equals(params.opt("tfaCode"))
                                &&Boolean.FALSE.equals(params.opt("trustDevice")),"preferred code, independent trust off");
                        sessions.active().saveFromResponse(HiwearSessions.ORIGIN,Arrays.asList(
                                Cookie.parse(HiwearSessions.ORIGIN,"xf_user=fixtureAccount; Path=/; Secure; Max-Age=3600"),
                                Cookie.parse(HiwearSessions.ORIGIN,"xf_session=fixtureSession; Path=/; Secure")));
                        reply="{\"result\":true,\"user\":{\"username\":\"fixture\",\"id\":\"42\"}}";
                    }else throw new AssertionError("duplicate login");
                }else if("getUserInfo".equals(method)){
                    need("42".equals(params.opt("userId"))&&!params.has("username"),"exact same verified profile ID");
                    profileCalls.incrementAndGet();
                    reply="{\"result\":true,\"username\":\"fixture\",\"id\":\"42\",\"displayText\":\""+PROFILE+"\"}";
                }else throw new AssertionError("unexpected account action");
                return new Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("fixture")
                        .body(ResponseBody.create(MediaType.parse("application/json"),reply)).build();
            }catch(org.json.JSONException bad){throw new IOException("invalid synthetic exchange");}
        }).build();
        HiwearForeground screen=new HiwearForeground(sessions,new HiwearAccountClient(wire),
                new HiwearAttachmentTransfer(wire),directory,io,new Handler(Looper.getMainLooper())::post);
        Throwable primary=null;
        try{
            HiwearAccountActivity.installTestFactory(ctx->{opens.incrementAndGet();return screen;});
            try(ActivityScenario<HiwearAccountActivity> scenario=ActivityScenario.launch(
                    HiwearAccountActivity.open(context).putExtra("show_profile",true))){
                await(runner,scenario,page->field(page,"foreground")==screen&&active(page.findViewById(R.id.hiwear_login)),
                        "exact synthetic account fixture installed before any action");
                scenario.onActivity(page->{
                    need(opens.get()==1&&loginCalls.get()==0&&profileCalls.get()==0,"no account exchange on anonymous entry");
                    need(page.findViewById(R.id.hiwear_login_name).getVisibility()==View.GONE,"profile entry hides inline editor");
                    need(click(page.findViewById(R.id.hiwear_login)),"open actual login dialog");
                });
                await(runner,scenario,page->{
                    Dialog dialog=currentDialog(page);
                    return dialog!=null&&dialog.isShowing()&&active(dialog.findViewById(R.id.hiwear_dialog_submit));
                },"actual login dialog attached before click");
                scenario.onActivity(page->{
                    Dialog dialog=currentDialog(page);
                    need(dialog!=null&&dialog.isShowing(),"login dialog exists");
                    need(click(dialog.findViewById(R.id.hiwear_dialog_submit))&&dialog.isShowing(),"empty dialog submission remains open");
                    need(loginCalls.get()==0,"empty dialog performs no network");
                    EditText username=dialog.findViewById(R.id.hiwear_login_name),password=dialog.findViewById(R.id.hiwear_login_password);
                    username.setText(LOGIN);password.setText(PASSWORD);
                    CheckBox remember=dialog.findViewById(R.id.hiwear_remember),trust=dialog.findViewById(R.id.hiwear_trust);
                    need(!remember.isChecked()&&!trust.isChecked(),"two defaults independent and off");
                    click(remember);need(remember.isChecked()&&!trust.isChecked(),"independent explicit remember");
                    need(click(dialog.findViewById(R.id.hiwear_dialog_submit)),"real dialog submits synthetic form");
                    need(password.getText().length()==0,"dismissed password cleared");
                });
                await(runner,scenario,page->{
                    Dialog dialog=currentDialog(page);
                    return loginCalls.get()==1&&dialog!=null&&dialog.isShowing()
                            &&active(dialog.findViewById(R.id.hiwear_otp))&&active(dialog.findViewById(R.id.hiwear_dialog_submit));
                },"actual two-step dialog after synthetic challenge");
                scenario.onActivity(page->{
                    Dialog dialog=currentDialog(page);
                    RadioGroup providers=dialog.findViewById(R.id.hiwear_providers);
                    need(providers.getChildCount()==2&&providers.getCheckedRadioButtonId()==providers.getChildAt(0).getId()
                            &&((TextView)providers.getChildAt(0)).getText().toString().contains("totp"),
                            "preferred available code provider, no passkey");
                    EditText code=dialog.findViewById(R.id.hiwear_otp);code.setText(CODE);
                    need(click(dialog.findViewById(R.id.hiwear_dialog_submit)),"actual verify button");
                    need(code.getText().length()==0,"dismissed verification input cleared");
                });
                await(runner,scenario,page->loginCalls.get()==2&&profileCalls.get()==1&&sessions.active().signedIn()
                        &&((TextView)page.findViewById(R.id.hiwear_account_status)).getText().toString().contains(PROFILE),
                        "accepted login automatically loads same profile");
                HiwearSessions.Handle owner=sessions.active();
                scenario.moveToState(Lifecycle.State.CREATED);
                scenario.moveToState(Lifecycle.State.RESUMED);
                await(runner,scenario,page->profileCalls.get()==2&&owner==sessions.active()&&owner.signedIn()
                        &&((TextView)page.findViewById(R.id.hiwear_account_status)).getText().toString().contains(PROFILE),
                        "same Activity return refreshes profile without new login");
                need(opens.get()==1&&loginCalls.get()==2&&profileCalls.get()==2,"exact one login challenge and one resume reload");
            }
        }catch(Exception|Error failure){primary=failure;throw failure;}
        finally{
            HiwearAccountActivity.installTestFactory(previous);
            Throwable cleanup=null;
            try{runner.runOnMainSync(screen::detach);}catch(Exception|Error failure){cleanup=failure;}
            sessions.logout();io.shutdownNow();
            boolean stopped=false;
            try{stopped=io.awaitTermination(5,TimeUnit.SECONDS);}
            catch(InterruptedException cancelled){Thread.currentThread().interrupt();}
            boolean deleted=directory.delete();
            if(!stopped||!deleted){
                AssertionError failed=new AssertionError("profile fixture cleanup incomplete");
                if(cleanup!=null)cleanup.addSuppressed(failed);else cleanup=failed;
            }
            if(cleanup!=null){
                if(primary!=null)primary.addSuppressed(cleanup);
                else if(cleanup instanceof Exception)throw (Exception)cleanup;
                else throw (Error)cleanup;
            }
        }
    }
}
