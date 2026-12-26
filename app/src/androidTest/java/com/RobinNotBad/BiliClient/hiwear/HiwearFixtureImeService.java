package com.RobinNotBad.BiliClient.hiwear;

import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.inputmethodservice.InputMethodService;
import android.os.Build;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputConnection;
import android.widget.Button;
import android.widget.FrameLayout;

/** API30 disposable Wear androidTest IME. A real key commits only a constant
 * synthetic value for exactly one signed debug target editor. Never reads
 * actual input or invokes login. */
public final class HiwearFixtureImeService extends InputMethodService {
    static final String TARGET="com.RobinNotBad.BiliClient.re.test",TEST=TARGET+".test";
    static final String KEY="Insert test value",KEY_DONE="Test value inserted";
    static final String IDENTITY="fixture",PASSWORD="sample",CODE="123456";
    private Button key;
    private int field=View.NO_ID;
    private boolean active,committed,completed;
    private String value(EditorInfo info){
        if(Build.VERSION.SDK_INT!=30||!TEST.equals(getPackageName())||info==null||
                !TARGET.equals(info.packageName)||info.fieldId==View.NO_ID||
                (!"goldfish".equals(Build.HARDWARE)&&!"ranchu".equals(Build.HARDWARE))||
                (!getPackageManager().hasSystemFeature("android.hardware.type.watch")&&
                 !getResources().getConfiguration().isScreenRound()))return null;
        try{
            PackageManager pm=getPackageManager();
            ApplicationInfo app=pm.getApplicationInfo(TARGET,0);
            if((app.flags&ApplicationInfo.FLAG_DEBUGGABLE)==0||
                    (getApplicationInfo().flags&ApplicationInfo.FLAG_TEST_ONLY)==0||
                    pm.checkSignatures(TARGET,TEST)!=PackageManager.SIGNATURE_MATCH)return null;
            return roleValue(pm.getResourcesForApplication(TARGET).getResourceEntryName(info.fieldId),info.inputType);
        }catch(PackageManager.NameNotFoundException|android.content.res.Resources.NotFoundException unavailable){return null;}
    }
    // BEGIN SYNTHETIC IME ROLE (host-tested exact source)
    static String roleValue(String name,int type){
        final int cls=type&InputType.TYPE_MASK_CLASS,variation=type&InputType.TYPE_MASK_VARIATION;
        if(cls!=InputType.TYPE_CLASS_TEXT)return null;
        if("hiwear_login_name".equals(name)&&variation==InputType.TYPE_TEXT_VARIATION_NORMAL)return IDENTITY;
        if("hiwear_login_password".equals(name)&&variation==InputType.TYPE_TEXT_VARIATION_PASSWORD)return PASSWORD;
        if("hiwear_otp".equals(name)&&variation==InputType.TYPE_TEXT_VARIATION_PASSWORD)return CODE;
        return null;
    }
    // END SYNTHETIC IME ROLE
    @Override public boolean onEvaluateFullscreenMode(){return false;}
    @Override public boolean onEvaluateInputViewShown(){return value(getCurrentInputEditorInfo())!=null;}
    @Override public View onCreateInputView(){
        FrameLayout root=new FrameLayout(this);root.setBackgroundColor(Color.rgb(24,30,35));
        root.setLayoutParams(new android.view.ViewGroup.LayoutParams(-1,dp(104)));
        key=new Button(this);key.setText(KEY);key.setContentDescription(KEY);key.setAllCaps(false);
        key.setTextSize(14);key.setPadding(0,0,0,0);
        key.setMinimumWidth(0);key.setMinWidth(0);key.setMinimumHeight(0);key.setMinHeight(0);
        root.addView(key,new FrameLayout.LayoutParams(dp(134),dp(52),Gravity.CENTER));
        key.setOnClickListener(v->commitActual());render();return root;
    }
    private int dp(int n){return Math.round(n*getResources().getDisplayMetrics().density);}
    @Override public void onStartInput(EditorInfo info,boolean restarting){
        super.onStartInput(info,restarting);
        if(!restarting||info==null||field!=info.fieldId)reset();
    }
    @Override public void onStartInputView(EditorInfo info,boolean restarting){
        super.onStartInputView(info,restarting);
        if(value(info)==null){reset();requestHideSelf(0);return;}
        if(!active||field!=info.fieldId){field=info.fieldId;active=true;committed=false;completed=false;}
        render();
    }
    private void commitActual(){
        EditorInfo info=getCurrentInputEditorInfo();String synthetic=value(info);
        InputConnection connection=getCurrentInputConnection();
        if(!active||committed||synthetic==null||info.fieldId!=field||connection==null)return;
        // Owning fixture verifies prior editor is empty or exactly this
        // synthetic value before the actual tap. Never read editor contents here.
        committed=true;render();boolean ok;
        connection.beginBatchEdit();
        try{
            ok=connection.finishComposingText()&&connection.setSelection(0,0)&&
                    connection.deleteSurroundingText(0,synthetic.length())&&connection.commitText(synthetic,1);
        }finally{connection.endBatchEdit();}
        completed=ok;render();
        android.util.Log.i("HIWEAR-IME","fixture actual connection commit="+ok+" role="+field);
        // Existing actual app-token hide + fresh owner/compositor proof follows.
        // No editor action, implicit login or misleading auto-dismiss.
    }
    private void render(){
        if(key!=null){String label=completed?KEY_DONE:KEY;key.setText(label);key.setContentDescription(label);
            key.setEnabled(active&&!committed);}
    }
    private void reset(){active=false;committed=false;completed=false;field=View.NO_ID;render();}
    @Override public void onFinishInputView(boolean finishing){reset();super.onFinishInputView(finishing);}
    @Override public void onFinishInput(){reset();super.onFinishInput();}
    @Override public void onWindowHidden(){reset();super.onWindowHidden();}
}
