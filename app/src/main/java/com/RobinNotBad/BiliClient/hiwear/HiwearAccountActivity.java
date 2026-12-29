package com.RobinNotBad.BiliClient.hiwear;

import android.app.Dialog;
import android.content.ClipData;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.text.InputFilter;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewParent;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.TextView;
import androidx.core.content.FileProvider;
import com.google.android.material.button.MaterialButton;
import com.RobinNotBad.BiliClient.BuildConfig;
import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.activity.base.BaseActivity;
import com.RobinNotBad.BiliClient.model.HiwearAnnouncement;
import com.RobinNotBad.BiliClient.util.AdaptiveDialog;
import com.RobinNotBad.BiliClient.util.CenterThreadPool;
import com.RobinNotBad.BiliClient.util.ScreenProfile;
import java.io.File;
import java.io.IOException;
import java.lang.ref.WeakReference;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/** Explicit separate HiWear account/attachment screen. No network request on lifecycle entry. */
public final class HiwearAccountActivity extends BaseActivity {
    private static final int CREATE_FILE=4921;
    // Explicit local opening/export only; never block the shared app pool on a document provider.
    private static final Executor LOCAL_IO=new ThreadPoolExecutor(0,1,20,TimeUnit.SECONDS,new ArrayBlockingQueue<>(2));
    private TextView status, noticeLabel, login,logout,verify,cancel,query,refresh;
    private HiwearCredentialEditText name,password,otp;
    private ViewGroup initialFocusScroll;
    private CheckBox remember,trust;
    private View challenge;
    private RadioGroup providers;
    private LinearLayout attachments,history;
    private final Map<Integer,String> providerIds=new HashMap<>();
    private HiwearForeground foreground;
    private HiwearAttachmentCatalog.Notice notice;
    private boolean visible,busy,profileMode;
    private Dialog profileDialog;
    private Runnable profileDialogWipe;
    private long uiGeneration;
    private String pendingPassword;
    private String message="";
    private File selectedExport;
    private Uri selectedDestination;
    private ExportJob export;

    // Test APK only; never selected by an Intent extra, preference or server response.
    interface TestFactory {HiwearForeground open(Context context);}
    static volatile TestFactory testFactory;
    static void installTestFactory(TestFactory fixture) {
        if(!BuildConfig.DEBUG)throw new IllegalStateException();
        testFactory=fixture;
    }

    public static Intent open(Context context) {return new Intent(context,HiwearAccountActivity.class);}
    public static boolean canOpenNotice(HiwearAnnouncement item) {
        try{HiwearAttachmentCatalog.Notice.from(item);return true;}catch(IllegalArgumentException bad){return false;}
    }
    public static Intent openNotice(Context context,HiwearAnnouncement item) {
        HiwearAttachmentCatalog.Notice n=HiwearAttachmentCatalog.Notice.from(item);
        return open(context).putExtra("notice_topic",n.topic).putExtra("notice_post",n.post)
                .putExtra("notice_floor",n.floor).putExtra("notice_author",n.author).putExtra("notice_number",n.number);
    }

    @Override protected boolean applyScreenCenterInsets(){return false;}
    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);setContentView(R.layout.activity_hiwear_account);
        profileMode=getIntent().getBooleanExtra("show_profile",false)&&!getIntent().hasExtra("notice_post");
        setPageName(profileMode?"我的":"HiWear");setTopbarExit();
        ViewGroup scroll=findViewById(R.id.hiwear_account_scroll);
        ScreenProfile.Profile profile=getScreenProfile();
        if(profile!=null && profile.roundUi)scroll.setPadding(profile.contentInsetH,scroll.getPaddingTop(),
                profile.contentInsetH,scroll.getPaddingBottom());
        if(profile!=null&&(profile.deviceRound||profile.roundUi)){
            // Physical round + selected square keeps square styling and row widths. Only give
            // the first/last full-width item enough real scroll travel to enter the circle.
            final int oldTop=scroll.getPaddingTop(),oldBottom=scroll.getPaddingBottom();
            scroll.setClipToPadding(false);
            Runnable update=()->{
                if(scroll.getHeight()<=0||scroll.getWidth()<=0)return;
                Integer layoutTop=unpannedScreenTop(scroll,getWindow().getDecorView());
                if(layoutTop==null)return; // keep the last valid padding
                android.util.DisplayMetrics dm=new android.util.DisplayMetrics();
                getWindowManager().getDefaultDisplay().getRealMetrics(dm);
                if(dm.widthPixels<=0||dm.heightPixels<=0)return;
                int side=getResources().getDimensionPixelSize(R.dimen.activity_padding_horizontal);
                int inset=com.RobinNotBad.BiliClient.util.RoundGeometry.verticalInsetForWidth(dm.widthPixels,dm.heightPixels,
                        Math.max(0,scroll.getWidth()-scroll.getPaddingLeft()-scroll.getPaddingRight()-2*side));
                int height=scroll.getHeight();
                int top=Math.max(oldTop,inset-layoutTop),bottom=Math.max(oldBottom,layoutTop+height+inset-dm.heightPixels);
                if(top+bottom>=height){top=oldTop;bottom=oldBottom;}
                if(scroll.getPaddingTop()!=top||scroll.getPaddingBottom()!=bottom)
                    scroll.setPadding(scroll.getPaddingLeft(),top,scroll.getPaddingRight(),bottom);
            };
            scroll.addOnLayoutChangeListener((v,l,t,r,b,ol,ot,or,ob)->update.run());scroll.post(update);
        }
        status=findViewById(R.id.hiwear_account_status);noticeLabel=findViewById(R.id.hiwear_notice);
        name=findViewById(R.id.hiwear_login_name);password=findViewById(R.id.hiwear_login_password);otp=findViewById(R.id.hiwear_otp);
        remember=findViewById(R.id.hiwear_remember);trust=findViewById(R.id.hiwear_trust);
        login=findViewById(R.id.hiwear_login);logout=findViewById(R.id.hiwear_logout);verify=findViewById(R.id.hiwear_verify);
        cancel=findViewById(R.id.hiwear_cancel);query=findViewById(R.id.hiwear_query);refresh=findViewById(R.id.hiwear_refresh_files);
        challenge=findViewById(R.id.hiwear_challenge);providers=findViewById(R.id.hiwear_providers);
        attachments=findViewById(R.id.hiwear_attachment_list);history=findViewById(R.id.hiwear_history_list);
        if(state==null)prepareInitialFocus(scroll);
        name.setFilters(new InputFilter[]{new InputFilter.LengthFilter(256)});
        password.setFilters(new InputFilter[]{new InputFilter.LengthFilter(512)});
        otp.setFilters(new InputFilter[]{new InputFilter.LengthFilter(128)});
        name.setSaveFromParentEnabled(false);password.setSaveFromParentEnabled(false);otp.setSaveFromParentEnabled(false);
        remember.setChecked(false);trust.setChecked(false);
        try {
            if(getIntent().hasExtra("notice_post"))notice=new HiwearAttachmentCatalog.Notice(
                    getIntent().getLongExtra("notice_topic",-1),getIntent().getLongExtra("notice_post",-1),
                    getIntent().getIntExtra("notice_floor",-1),getIntent().getStringExtra("notice_author"),
                    getIntent().getStringExtra("notice_number"));
        }catch(IllegalArgumentException invalid){message="公告身份已失效，请从公告重新进入。";}
        if(notice!=null){noticeLabel.setText("公告编号："+notice.number);noticeLabel.setVisibility(View.VISIBLE);}
        query.setVisibility(notice==null?View.GONE:View.VISIBLE);
        login.setOnClickListener(v->{if(profileMode)showProfileForm(null);else startLogin();});
        findViewById(R.id.hiwear_profile).setOnClickListener(v -> refreshProfileIfIdle(true));
        logout.setOnClickListener(v->{if(profileMode)confirmProfileLogout();else startLogout();});
        verify.setOnClickListener(v->submitCode());
        cancel.setOnClickListener(v->cancelOperation());
        query.setOnClickListener(v->queryAttachments());
        refresh.setOnClickListener(v->refreshHistory());
        updateControls();
    }

    /**
     * Round padding is persistent layout geometry, not the current animated screen
     * position. Legacy Android can pan the entire window to reveal an editor; on
     * restoration only the drawing coordinates change (no layout callback).
     * Both location APIs include that pan and ancestor translations; their
     * difference is the actual window origin. Add the untransformed layout chain
     * up to DecorView, subtracting real ancestor scroll exactly once. Do not
     * subtract this ScrollView's own content position or assume the window starts
     * at physical screen Y=0.
     */
    private static Integer unpannedScreenTop(View view,View decor) {
        if(!view.isAttachedToWindow()||!decor.isAttachedToWindow()||view.getRootView()!=decor)return null;
        int[] screen=new int[2],window=new int[2];
        view.getLocationOnScreen(screen);view.getLocationInWindow(window);
        long top=(long)screen[1]-window[1];
        View current=view;
        while(current!=decor){
            top+=current.getTop();
            ViewParent parent=current.getParent();
            if(!(parent instanceof View))return null;
            current=(View)parent;
            top-=current.getScrollY();
        }
        top+=decor.getTop();
        return top<Integer.MIN_VALUE||top>Integer.MAX_VALUE?null:(int)top;
    }

    /** Announcements/local history should open without an automatically focused
     * credential editor. Keep the initial focus route until a genuine edit activation,
     * not an unsolicited View focus callback as asynchronous controls become enabled. */
    private void prepareInitialFocus(ViewGroup scroll) {
        final int originalMode=getWindow().getAttributes().softInputMode;
        getWindow().setSoftInputMode((originalMode & ~android.view.WindowManager.LayoutParams.SOFT_INPUT_MASK_STATE)
                | android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN);
        final int previous=scroll.getDescendantFocusability();
        final boolean oldFocusable=scroll.isFocusable(),oldTouchFocusable=scroll.isFocusableInTouchMode();
        initialFocusScroll=scroll;
        scroll.setFocusableInTouchMode(true);scroll.setDescendantFocusability(ViewGroup.FOCUS_BEFORE_DESCENDANTS);
        scroll.requestFocus();
        Runnable editing=()->{
            if(initialFocusScroll!=scroll)return;
            initialFocusScroll=null;
            // Android setSoftInputMode(0) does not assign the Window attribute;
            // restore the original attribute explicitly before its dispatch.
            getWindow().getAttributes().softInputMode=originalMode;
            getWindow().setSoftInputMode(originalMode);
            scroll.setDescendantFocusability(previous);
            scroll.setFocusableInTouchMode(oldTouchFocusable);scroll.setFocusable(oldFocusable);
            name.setInitialEditRequest(null);password.setInitialEditRequest(null);otp.setInitialEditRequest(null);
        };
        name.setInitialEditRequest(editing);password.setInitialEditRequest(editing);otp.setInitialEditRequest(editing);
    }
    private void preserveInitialNonEditorFocus(){
        ViewGroup scroll=initialFocusScroll;
        if(scroll!=null&&(getCurrentFocus()==null||getCurrentFocus() instanceof EditText))scroll.requestFocus();
    }
    @Override public void onWindowFocusChanged(boolean focused){
        super.onWindowFocusChanged(focused);
        if(focused)preserveInitialNonEditorFocus();
    }

    @Override public boolean dispatchKeyEvent(android.view.KeyEvent event){
        int code=event.getKeyCode();
        boolean navigation=initialFocusScroll!=null&&event.getAction()==android.view.KeyEvent.ACTION_DOWN&&
                (code==android.view.KeyEvent.KEYCODE_TAB||code==android.view.KeyEvent.KEYCODE_DPAD_UP||
                        code==android.view.KeyEvent.KEYCODE_DPAD_DOWN||code==android.view.KeyEvent.KEYCODE_DPAD_LEFT||
                        code==android.view.KeyEvent.KEYCODE_DPAD_RIGHT);
        View prior=navigation?getCurrentFocus():null;
        boolean handled=super.dispatchKeyEvent(event);
        if(navigation){
            View after=getCurrentFocus();
            if(after!=prior&&after instanceof HiwearCredentialEditText)
                ((HiwearCredentialEditText)after).activateFromActualKeyFocus();
        }
        return handled;
    }

    @Override protected void onStart(){
        super.onStart();visible=true;
        if(foreground==null)openLocal();
        else {updateControls();refreshHistory();maybeExport();refreshProfileIfIdle(false);}
    }
    @Override protected void onStop(){
        visible=false;uiGeneration++;busy=false;
        clearAvatar();
        message=""; // Do not redisplay a previous account's profile or reaction receipt.
        if(foreground!=null)foreground.detach();
        if(export!=null){export.cancelled=true;export=null;}
        clearSensitive();name.setText("");attachments.removeAllViews(); // catalog snapshots never survive a hidden screen
        remember.setChecked(false);trust.setChecked(false);
        super.onStop();
    }
    @Override protected void onDestroy(){
        dismissProfileDialog();super.onDestroy();
    }

    private void openLocal(){
        final long token=++uiGeneration;
        final Context app=getApplicationContext();
        final WeakReference<HiwearAccountActivity> weak=new WeakReference<>(this);
        final TestFactory fixture=BuildConfig.DEBUG && app.getPackageName().endsWith(".test")?testFactory:null;
        runLocal(()->{
            HiwearForeground opened=null;
            try {opened=fixture==null?HiwearPrivateStore.foreground(app):fixture.open(app);}
            catch(RuntimeException ignored){}
            final HiwearForeground ready=opened;
            CenterThreadPool.runOnUiThread(()->{
                HiwearAccountActivity page=weak.get();
                if(page==null || !page.live(token))return;
                page.foreground=ready;
                if(ready==null)page.message="本机 HiWear 状态无法读取，请退出页面后重试。";
                page.updateControls();page.refreshHistory();page.maybeExport();
                page.refreshProfileIfIdle(true);
            });
        });
    }
    private boolean live(long token){return visible && uiGeneration==token && !isFinishing() && !isDestroyed();}
    private boolean available(){return visible && foreground!=null && !busy && pendingPassword==null;}
    private long begin(String msg){clearAvatar();busy=true;message=msg;long token=++uiGeneration;updateControls();return token;}
    private void clearSensitive(){
        dismissProfileDialog();
        pendingPassword=null;password.setText("");otp.setText("");
        providerIds.clear();providers.removeAllViews();challenge.setVisibility(View.GONE);
    }
    private void hideKeyboard(){hideKeyboard(password);}
    private void hideKeyboard(View editor){
        Object service=getSystemService(Context.INPUT_METHOD_SERVICE);
        if(service instanceof android.view.inputmethod.InputMethodManager && editor.getWindowToken()!=null)
            ((android.view.inputmethod.InputMethodManager)service).hideSoftInputFromWindow(editor.getWindowToken(),0);
    }
    private void startLogin(){
        if(!available()||foreground.signedIn())return;
        String identity=name.getText().toString().trim(), secret=password.getText().toString();
        if(identity.isEmpty() || secret.isEmpty()){message="请输入用户名或邮箱和密码。";updateControls();return;}
        hideKeyboard();
        startLogin(identity,secret,remember.isChecked(),trust.isChecked());
    }
    private void startLogin(String identity,String secret,boolean keep,boolean trusted){
        if(!available()||foreground.signedIn())return;
        pendingPassword=secret;password.setText("");attachments.removeAllViews();
        long token=begin("正在请求登录…");
        foreground.login(identity,secret,keep,trusted,(ok,msg,tfa,file)->accountReceipt(token,ok,msg,tfa));
    }

    // The Q100 "我的" entry restores an explicit login/challenge dialog. The
    // per-announcement attachment screen keeps its existing inline controls,
    // but both drive exactly the same foreground/session implementation.
    // A dialog never stores its credential editors in an Activity state bundle.
    private void dismissProfileDialog(){
        Dialog current=profileDialog;profileDialog=null;
        Runnable wipe=profileDialogWipe;profileDialogWipe=null;
        if(wipe!=null)wipe.run();
        if(current!=null)current.dismiss();
    }
    private void showProfileForm(List<String> methods){
        boolean mfa=methods!=null;
        if(!profileMode||!visible||busy||foreground==null||isFinishing()||isDestroyed()
                ||(mfa?pendingPassword==null:profileDialog!=null||!available()||foreground.signedIn()))return;
        dismissProfileDialog();
        View form=getLayoutInflater().inflate(R.layout.dialog_hiwear_login,null);
        HiwearCredentialEditText user=form.findViewById(R.id.hiwear_login_name),
                secret=form.findViewById(R.id.hiwear_login_password),
                code=form.findViewById(R.id.hiwear_otp);
        CheckBox keep=form.findViewById(R.id.hiwear_remember),trusted=form.findViewById(R.id.hiwear_trust);
        RadioGroup choices=form.findViewById(R.id.hiwear_providers);
        TextView hint=form.findViewById(R.id.hiwear_dialog_hint);
        TextView submit=form.findViewById(R.id.hiwear_dialog_submit);
        user.setFilters(new InputFilter[]{new InputFilter.LengthFilter(256)});
        secret.setFilters(new InputFilter[]{new InputFilter.LengthFilter(512)});
        code.setFilters(new InputFilter[]{new InputFilter.LengthFilter(128)});
        for(EditText editor:new EditText[]{user,secret,code})editor.setSaveFromParentEnabled(false);
        Map<Integer,String> ids=new HashMap<>();
        if(mfa){
            user.setVisibility(View.GONE);secret.setVisibility(View.GONE);
            keep.setVisibility(View.GONE);trusted.setVisibility(View.GONE);
            code.setVisibility(View.VISIBLE);choices.setVisibility(View.VISIBLE);
            hint.setText("该账号开启了两步验证，请输入验证码。");
            submit.setText("验证");
            for(String id:methods){
                RadioButton button=new RadioButton(this);button.setId(View.generateViewId());button.setTextSize(12);
                button.setText("验证方式："+id);ids.put(button.getId(),id);
                choices.addView(button,new RadioGroup.LayoutParams(-1,-2));
            }
            // The client orders the server-preferred supported code provider
            // first. Alternate legitimate code choices remain visible.
            if(choices.getChildCount()>0)choices.check(choices.getChildAt(0).getId());
        }
        Dialog dialog=new AdaptiveDialog.Builder(this).setTitle(mfa?"HiWear 两步验证":"登录 HiWear")
                .setView(form).setNegativeButton("取消",null).show();
        profileDialog=dialog;
        Runnable wipe=()->{user.setText("");secret.setText("");code.setText("");};
        profileDialogWipe=wipe;
        dialog.setOnDismissListener(d->{
            wipe.run();
            if(profileDialog!=dialog)return;
            profileDialog=null;profileDialogWipe=null;
            if(mfa&&pendingPassword!=null)cancelOperation();
        });
        submit.setOnClickListener(v->{
            if(profileDialog!=dialog||!visible||busy)return;
            if(mfa){
                String provider=ids.get(choices.getCheckedRadioButtonId()),value=code.getText().toString().trim();
                if(provider==null||value.isEmpty()){hint.setText("请选择验证方式并输入验证码。");return;}
                hideKeyboard(code);
                long token=begin("正在验证…");
                if(!foreground.verifyCode(pendingPassword,provider,value,
                        (ok,msg,tfa,file)->accountReceipt(token,ok,msg,tfa))){
                    busy=false;hint.setText("验证码方式或当前登录已失效，请检查后重试。");updateControls();return;
                }
                if(profileDialog==dialog)dismissProfileDialog();
            }else{
                String identity=user.getText().toString().trim(),value=secret.getText().toString();
                if(identity.isEmpty()||value.isEmpty()){hint.setText("请输入用户名或邮箱和密码。");return;}
                if(!available()||foreground.signedIn())return;
                boolean saved=keep.isChecked(),trustDevice=trusted.isChecked();
                hideKeyboard(secret);dismissProfileDialog();
                startLogin(identity,value,saved,trustDevice);
            }
        });
    }
    private void confirmProfileLogout(){
        if(!available()||!foreground.signedIn()||profileDialog!=null)return;
        HiwearSessions.Handle owner=foreground.currentOwner();
        Dialog dialog=new AdaptiveDialog.Builder(this).setTitle("退出 HiWear 登录")
                .setMessage("退出将清除本机登录与信任状态，可随时重新登录。")
                .setPositiveButton("退出",(d,w)->{
                    if(foreground!=null&&foreground.currentOwner()==owner&&owner.signedIn())startLogout();
                })
                .setNegativeButton("取消",null).show();
        profileDialog=dialog;
        dialog.setOnDismissListener(d->{if(profileDialog==dialog)profileDialog=null;});
    }
    private void showProfileLoginError(String msg){
        if(!visible||isFinishing()||isDestroyed())return;
        dismissProfileDialog();
        Dialog dialog=new AdaptiveDialog.Builder(this).setTitle("登录失败").setMessage(msg)
                .setPositiveButton("知道了",null).show();
        profileDialog=dialog;
        dialog.setOnDismissListener(d->{if(profileDialog==dialog)profileDialog=null;});
    }
    private void accountReceipt(long token,boolean ok,String msg,List<String> methods){
        if(!live(token))return;
        busy=false;message=msg;
        boolean credentialAttempt=pendingPassword!=null;
        if(methods!=null && !methods.isEmpty() && credentialAttempt) {
            if(profileMode){updateControls();showProfileForm(methods);return;}
            providerIds.clear();providers.removeAllViews();
            for(String id:methods) {
                RadioButton b=new RadioButton(this);b.setId(View.generateViewId());b.setTextSize(12);b.setText("验证方式："+id);
                providerIds.put(b.getId(),id);providers.addView(b,new RadioGroup.LayoutParams(-1,-2));
            }
            challenge.setVisibility(View.VISIBLE);
            if(providers.getChildCount()==1)providers.check(providers.getChildAt(0).getId());
        } else {
            clearSensitive();remember.setChecked(false);trust.setChecked(false);
            name.setText("");
        }
        updateControls();
        if(profileMode&&credentialAttempt){
            if(ok&&foreground.signedIn())refreshProfileIfIdle(true);
            else if(!ok)showProfileLoginError(msg);
        }
    }
    private void submitCode(){
        if(!visible || foreground==null || busy || pendingPassword==null || challenge.getVisibility()!=View.VISIBLE)return;
        String id=providerIds.get(providers.getCheckedRadioButtonId()), code=otp.getText().toString().trim();
        if(id==null || code.isEmpty()){message="请选择验证方式并输入验证码。";updateControls();return;}
        hideKeyboard();long token=begin("正在验证…");
        if(!foreground.verifyCode(pendingPassword,id,code,(ok,msg,methods,file)->accountReceipt(token,ok,msg,methods))) {
            busy=false;message="验证码方式或当前登录已失效，请检查后重试。";updateControls();
        } else otp.setText("");
    }
    private void startLogout(){
        if(!available())return;
        clearSensitive();attachments.removeAllViews();
        long token=begin("正在退出本机及 HiWear 会话…");
        foreground.logout((ok,msg,tfa,file)->accountReceipt(token,ok,msg,null));
    }
    private void cancelOperation(){
        if(foreground!=null)foreground.detach();
        uiGeneration++;busy=false;
        if(export!=null){export.cancelled=true;export=null;}
        clearSensitive();remember.setChecked(false);trust.setChecked(false);
        attachments.removeAllViews();
        message="已停止等待。已完成的登录或文件保存仍保留，请查看当前状态。";
        updateControls();refreshHistory();
    }
    private void clearAvatar() {
        android.widget.ImageView image = findViewById(R.id.hiwear_avatar);
        if (image.getVisibility() == View.GONE) return;
        com.bumptech.glide.Glide.with(this).clear(image);
        image.setImageDrawable(null);
        image.setVisibility(View.GONE);
    }

    private void refreshProfileIfIdle(boolean showTop){
        // Q100 refreshes on return to "我的". Do not interrupt a pending SAF
        // choice, export, login dialog or any existing foreground operation.
        if(profileMode&&available()&&foreground.signedIn()&&profileDialog==null
                &&selectedExport==null&&selectedDestination==null&&export==null)
            interact(HiwearAccountClient.Action.PROFILE,showTop);
    }
    private void interact(HiwearAccountClient.Action action,boolean showTop) {
        if (!available() || !foreground.signedIn()) return;
        HiwearSessions.Handle profileOwner=action==HiwearAccountClient.Action.PROFILE?foreground.currentOwner():null;
        long token = begin("正在核对账号与请求…");
        foreground.interact(notice, action, (ok, msg, providers, file) -> {
            if (!live(token)) return;
            busy = false;
            message = profileMode && action == HiwearAccountClient.Action.PROFILE && !ok && foreground.signedIn()
                    ? "已登录；资料刷新失败，请稍后重试。" : msg;
            byte[] data = foreground.avatar();
            if (ok && action == HiwearAccountClient.Action.PROFILE && data != null) {
                android.widget.ImageView image = findViewById(R.id.hiwear_avatar);
                image.setVisibility(View.VISIBLE);
                HiwearSessions.Handle owner = foreground.currentOwner();
                com.bumptech.glide.Glide.with(this).asBitmap().load(data)
                        .listener(new com.bumptech.glide.request.RequestListener<android.graphics.Bitmap>() {
                            @Override public boolean onLoadFailed(com.bumptech.glide.load.engine.GlideException e,
                                    Object model, com.bumptech.glide.request.target.Target<android.graphics.Bitmap> target,
                                    boolean first) {
                                if (live(token)) image.setVisibility(View.GONE);
                                return true;
                            }
                            @Override public boolean onResourceReady(android.graphics.Bitmap bitmap, Object model,
                                    com.bumptech.glide.request.target.Target<android.graphics.Bitmap> target,
                                    com.bumptech.glide.load.DataSource source, boolean first) {
                                return !live(token) || !owner.signedIn();
                            }
                        })
                        .apply(com.bumptech.glide.request.RequestOptions.circleCropTransform()
                                .diskCacheStrategy(com.bumptech.glide.load.engine.DiskCacheStrategy.NONE)
                                .skipMemoryCache(true).override(128, 128)).into(image);
            }
            updateControls();
            // begin()/interact() retires any earlier history callback. Re-list
            // from this still-live exact owner instead of leaving history stale.
            if(profileOwner!=null&&foreground.currentOwner()==profileOwner&&profileOwner.signedIn())
                refreshHistory();
            if(showTop)findViewById(R.id.hiwear_account_scroll).scrollTo(0, 0);
        });
    }

    private void queryAttachments(){
        if(!available() || notice==null)return;
        attachments.removeAllViews();long token=begin("正在查询该公告的附件…");
        foreground.listAttachments(notice,(items,msg)->{
            if(!live(token))return;
            busy=false;message=msg;
            attachments.removeAllViews();
            if(items!=null)for(HiwearAttachmentCatalog.Attachment attachment:items){
                TextView metadata=new TextView(this);metadata.setTextSize(12);
                metadata.setText(attachment.name+" · "+(attachment.bytes>0?formatBytes(attachment.bytes):"大小未知")+" · "+attachment.mime);
                attachments.addView(metadata,new LinearLayout.LayoutParams(-1,-2));
                // Keep the action independently reachable on a tiny round 1.8x display.
                MaterialButton button=button(attachments,"保存附件 · "+attachment.name);
                button.setOnClickListener(v->download(attachment));
            }
            updateControls();
        });
    }
    private void download(HiwearAttachmentCatalog.Attachment attachment){
        if(!available())return;
        long token=begin("正在保存 "+attachment.name+"…");
        com.RobinNotBad.BiliClient.util.DownloadSpeedMeter meter = new com.RobinNotBad.BiliClient.util.DownloadSpeedMeter();
        foreground.save(attachment,(bytes,total)->{
            if(live(token)){
                android.widget.ProgressBar bar = findViewById(R.id.hiwear_progress);
                bar.setVisibility(View.VISIBLE);
                bar.setIndeterminate(total <= 0);
                if (total > 0) bar.setProgress((int)(100L * bytes / total));
                message="正在保存："+formatBytes(bytes)+(total>0?" / "+formatBytes(total)+" · "+(100L*bytes/total)+"%":"")
                    +" · "+com.RobinNotBad.BiliClient.util.DownloadSpeedMeter.formatSpeed(
                            meter.update(android.os.SystemClock.elapsedRealtime(), bytes));updateStatus();}
        },(ok,msg,tfa,file)->{
            if(!live(token))return;
            busy=false;message=msg;updateControls();refreshHistory();
        });
    }
    private void refreshHistory(){
        if(!visible || foreground==null)return;
        final long token=uiGeneration;
        foreground.history(files->{
            if(!live(token))return;
            history.removeAllViews();
            if(files==null || files.isEmpty()){
                TextView empty=new TextView(this);empty.setTextSize(12);empty.setText(files==null?"本机附件列表读取失败。":"还没有已保存附件。");
                history.addView(empty,new LinearLayout.LayoutParams(-1,-2));
            }else for(File file:files){
                TextView label=new TextView(this);label.setTextSize(12);label.setText(file.getName()+" · "+formatBytes(file.length()));
                history.addView(label,new LinearLayout.LayoutParams(-1,-2));
                button(history,"另存为 · "+file.getName()).setOnClickListener(v->chooseFile(file,false));
                button(history,"分享 · "+file.getName()).setOnClickListener(v->chooseFile(file,true));
            }
            updateControls();
        });
    }
    private MaterialButton button(LinearLayout parent,String text){
        MaterialButton b=new MaterialButton(this);b.setText(text);b.setAllCaps(false);b.setTextSize(12);b.setSingleLine(false);b.setEllipsize(null);
        parent.addView(b,new LinearLayout.LayoutParams(-1,-2));return b;
    }
    private static String formatBytes(long bytes){
        if(bytes<0)return "大小未知";
        if(bytes==0)return "0 B";
        return bytes<1024?bytes+" B":bytes<1048576?String.format(java.util.Locale.US,"%.1f KB",bytes/1024d):
                String.format(java.util.Locale.US,"%.1f MB",bytes/1048576d);
    }

    /** Explicit SAF or existing FileProvider single-file chooser. Never invokes an installer/viewer. */
    private void chooseFile(File file,boolean share){
        if(!available())return;
        long token=begin("正在检查本机附件…");
        final HiwearForeground current=foreground;final WeakReference<HiwearAccountActivity> weak=new WeakReference<>(this);
        runLocal(()->{
            boolean valid=false;try{valid=current.completedFile(file);}catch(IOException ignored){}
            final boolean ready=valid;
            CenterThreadPool.runOnUiThread(()->{
                HiwearAccountActivity page=weak.get();if(page==null || !page.live(token))return;
                page.busy=false;
                if(!ready){page.message="该文件已不可用。";page.updateControls();page.refreshHistory();return;}
                page.message="请选择文件接收位置或应用。";page.updateControls();
                try {
                    if(share){
                        Uri uri=FileProvider.getUriForFile(page,page.getPackageName()+".FileProvider",file);
                        page.startActivity(shareChooser(page.getPackageName(),uri));
                    }else{
                        page.selectedExport=file;
                        page.startActivityForResult(exportPicker(file),CREATE_FILE);
                    }
                }catch(RuntimeException unavailable){
                    page.selectedExport=null;
                    page.message="本设备没有可用的系统文件工具。文件仍保存在应用内，可稍后再次操作。";
                    page.updateControls();
                }
            });
        });
    }
    /** The same helpers used by the actual user-tapped chooser, testable without an external recipient. */
    static Intent shareChooser(String packageName,Uri uri) {
        if(uri==null || !"content".equals(uri.getScheme()) || !(packageName+".FileProvider").equals(uri.getAuthority())
                || uri.getPathSegments().size()<2 || !"hiwear_downloads".equals(uri.getPathSegments().get(0)))
            throw new IllegalArgumentException("附件位置无效");
        Intent send=new Intent(Intent.ACTION_SEND).setType("application/octet-stream")
                .putExtra(Intent.EXTRA_STREAM,uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        send.setClipData(ClipData.newRawUri("HiWear 附件",uri));
        Intent chooser=Intent.createChooser(send,"分享已保存文件");
        chooser.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        return chooser;
    }
    static Intent exportPicker(File file) {
        return new Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                .setType("application/octet-stream").putExtra(Intent.EXTRA_TITLE,file.getName());
    }
    /** Prevent a synthetic/malicious chooser from truncating an existing app-private file. */
    static boolean safeDestination(Context app,Uri uri)throws IOException {
        if(uri==null || !"content".equals(uri.getScheme()) || !uri.isHierarchical())return false;
        String encoded=uri.getEncodedAuthority();
        // PackageManager here resolves in the calling profile. A user-qualified URI cannot
        // establish the other profile's provider identity, so do not dereference it (even
        // when it appears to name a local user). Normal same-profile SAF URIs are unqualified.
        String authority=uri.getAuthority();
        if(!HiwearDownloadFiles.unqualified(encoded,authority))return false;
        try{
            android.content.pm.ProviderInfo p=app.getPackageManager().resolveContentProvider(authority,0);
            return p!=null && p.enabled && p.applicationInfo!=null && p.applicationInfo.enabled &&
                    HiwearDownloadFiles.externalOwner(authority,p.authority,p.packageName,p.applicationInfo.packageName,
                            p.applicationInfo.uid,app.getPackageName(),app.getApplicationInfo().uid);
        }catch(RuntimeException ambiguous){return false;}
    }
    @Override protected void onActivityResult(int requestCode,int resultCode,Intent data){
        super.onActivityResult(requestCode,resultCode,data);
        if(requestCode!=CREATE_FILE)return;
        Uri uri=resultCode==RESULT_OK && data!=null?data.getData():null;
        if(selectedExport==null || uri==null || !"content".equals(uri.getScheme())){
            selectedExport=null;selectedDestination=null;message="未另存文件。";updateControls();return;
        }
        selectedDestination=uri;maybeExport();
    }
    private static final class ExportJob{volatile boolean cancelled;}
    private void maybeExport(){
        if(!available() || selectedExport==null || selectedDestination==null)return;
        File file=selectedExport;Uri uri=selectedDestination;selectedExport=null;selectedDestination=null;
        final HiwearForeground current=foreground;
        final Context app=getApplicationContext();
        final WeakReference<HiwearAccountActivity> weak=new WeakReference<>(this);
        final ExportJob job=export=new ExportJob();long token=begin("正在另存为…");
        runLocal(()->{
            boolean ok=false;
            try{
                if(!job.cancelled && safeDestination(app,uri))
                    ok=current.exportCompleted(file,()->app.getContentResolver().openOutputStream(uri,"w"),()->job.cancelled);
            }catch(IOException | RuntimeException ignored){ok=false;}
            final boolean done=ok;
            CenterThreadPool.runOnUiThread(()->{
                HiwearAccountActivity page=weak.get();if(page==null || !page.live(token) || page.export!=job)return;
                page.export=null;page.busy=false;page.message=done&&!job.cancelled?"已另存文件。":"另存未确认，目标位置可能有未完成文件。本机原文件仍保留。";
                page.updateControls();
            });
        });
    }
    private void runLocal(Runnable work){
        try{LOCAL_IO.execute(work);}
        catch(RejectedExecutionException busyLane){
            if(export!=null){export.cancelled=true;export=null;}
            busy=false;message="本机附件操作正忙，请稍后重试。";updateControls();
        }
    }
    private void updateStatus(){
        String local=foreground==null?"HiWear 本机状态未读取":foreground.signedIn()?"本机登录："+foreground.displayName():"未登录 HiWear";
        status.setText(message.isEmpty()?local:local+"\n"+message);
    }
    private static void setChildrenEnabled(ViewGroup view,boolean enabled){
        for(int i=0;i<view.getChildCount();i++){View child=view.getChildAt(i);child.setEnabled(enabled);
            if(child instanceof ViewGroup)setChildrenEnabled((ViewGroup)child,enabled);}
    }
    private void updateControls(){
        if (!busy) findViewById(R.id.hiwear_progress).setVisibility(View.GONE);
        boolean ready=foreground!=null && !busy;
        boolean mfa=profileMode?pendingPassword!=null:challenge.getVisibility()==View.VISIBLE;
        boolean ordinary=ready && !mfa;
        boolean signed=foreground!=null && foreground.signedIn();
        boolean canLogin=ordinary && !signed;
        name.setEnabled(canLogin);password.setEnabled(canLogin);remember.setEnabled(canLogin);trust.setEnabled(canLogin);
        login.setEnabled(canLogin);logout.setVisibility(foreground!=null?View.VISIBLE:View.GONE);
        logout.setEnabled(ordinary);
        // The ordinary account/attachment route has the same signed-in state
        // as "我的". Re-enter credentials only after logout; do not disturb a
        // still-pending code challenge or the independent attachment controls.
        int fields=profileMode||signed?View.GONE:View.VISIBLE;
        name.setVisibility(fields);password.setVisibility(fields);
        remember.setVisibility(fields);trust.setVisibility(fields);
        login.setVisibility(signed?View.GONE:View.VISIBLE);
        if(signed && pendingPassword==null && !mfa){
            // Covers an accepted login whose final UI receipt was detached.
            if(name.length()!=0)name.setText("");
            if(password.length()!=0)password.setText("");
            if(remember.isChecked())remember.setChecked(false);
            if(trust.isChecked())trust.setChecked(false);
        }
        findViewById(R.id.hiwear_profile).setVisibility(ordinary && signed && profileMode?View.VISIBLE:View.GONE);
        if(profileMode){
            challenge.setVisibility(View.GONE);
            logout.setVisibility(signed?View.VISIBLE:View.GONE);
        }
        otp.setEnabled(ready && mfa);verify.setEnabled(ready && mfa);
        setChildrenEnabled(providers,ready && mfa);
        cancel.setVisibility(busy || mfa?View.VISIBLE:View.GONE);
        query.setText(signed?"使用 HiWear 账号查询公告附件":"匿名查询该公告附件");
        query.setEnabled(ordinary && notice!=null);refresh.setEnabled(ordinary);
        setChildrenEnabled(attachments,ordinary);setChildrenEnabled(history,ordinary);
        updateStatus();
        preserveInitialNonEditorFocus();
    }
}
