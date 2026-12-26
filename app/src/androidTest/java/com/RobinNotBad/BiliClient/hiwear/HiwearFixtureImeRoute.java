package com.RobinNotBad.BiliClient.hiwear;

import android.accessibilityservice.AccessibilityServiceInfo;
import android.app.Activity;
import android.app.Instrumentation;
import android.app.UiAutomation;
import android.content.ComponentName;
import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.content.pm.ServiceInfo;
import android.graphics.Rect;
import android.os.Build;
import android.os.IBinder;
import android.os.ParcelFileDescriptor;
import android.os.SystemClock;
import android.provider.Settings;
import android.util.DisplayMetrics;
import android.view.InputDevice;
import android.view.MotionEvent;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityWindowInfo;
import android.widget.CheckBox;
import android.widget.EditText;
import androidx.annotation.RequiresApi;
import androidx.test.platform.app.InstrumentationRegistry;
import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.ui.HiwearAccountVisualEvidence;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;

/** Exact hosted API30 Wear test-only route. No production settings, stock
 * keyboard interaction, permissions or user data. */
@RequiresApi(30)
final class HiwearFixtureImeRoute implements HiwearAccountUiContract.TestImeRoute {
    private static final String TARGET=HiwearFixtureImeService.TARGET,TEST=HiwearFixtureImeService.TEST;
    private static final String FIXTURE=TEST+"/"+HiwearFixtureImeService.class.getName();
    private static final String ROTARY=TEST+"/com.RobinNotBad.BiliClient.ui.RotaryFixtureImeService";
    private static final String COMPONENT="[A-Za-z][A-Za-z0-9_]*(?:\\.[A-Za-z][A-Za-z0-9_]*)+/(?:\\.?[A-Za-z_$][A-Za-z0-9_$.]*)";
    private final Instrumentation runner;
    private final Context target;
    private final HiwearAccountVisualEvidence visual;
    private final Snapshot prior;
    private boolean attempted,restored;
    private int commits;
    private HiwearFixtureImeRoute(Instrumentation runner,HiwearAccountVisualEvidence visual)throws Exception{
        this.runner=runner;this.target=runner.getTargetContext();this.visual=visual;
        require(Build.VERSION.SDK_INT==30&&TARGET.equals(target.getPackageName())&&
                TEST.equals(runner.getContext().getPackageName())&&
                (target.getPackageManager().hasSystemFeature("android.hardware.type.watch")||
                 target.getResources().getConfiguration().isScreenRound())&&
                ("ranchu".equals(Build.HARDWARE)||"goldfish".equals(Build.HARDWARE))&&
                "hosted-wear-30".equals(InstrumentationRegistry.getArguments().getString("hiwearFixtureIme")),
                "exact hosted Wear30 fixture IME authorization");
        prior=snapshot();
        require(prior.installed.contains(FIXTURE)&&!TEST.equals(packageOf(prior.selected))&&
                isStock(packageOf(prior.selected))&&hiddenTwice(),"original stock IME installed/selected and actually hidden");
        visual.exportDiagnostic("IME fixture original inventory verified installed="+prior.installed.size()+
                " enabled="+prior.enabled.size()+" hidden=true stockHandwriting=NOT_RUN");
    }
    static HiwearFixtureImeRoute prepare(Instrumentation runner,HiwearAccountVisualEvidence visual)throws Exception{
        return new HiwearFixtureImeRoute(runner,visual);
    }
    private static void require(boolean yes,String why){if(!yes)throw new AssertionError(why);}
    private static String packageOf(String component){
        require(component!=null&&component.matches(COMPONENT),"invalid actual IME component");
        return component.substring(0,component.indexOf('/'));
    }
    // UiAutomation.executeShellCommand uses Runtime.exec(string), not shell
    // parsing. Quotes would be literal argv characters. Only the exact strict
    // component grammar is allowed and the token itself is passed unchanged.
    private static String componentToken(String component){packageOf(component);return component;}
    private static boolean isStock(String pkg){
        return "com.google.android.inputmethod.latin".equals(pkg)||"com.android.inputmethod.latin".equals(pkg)||
                "com.google.android.apps.handwriting.ime".equals(pkg);
    }
    // BEGIN IME INVENTORY CONTRACT (host-tested exact source)
    static SortedSet<String> components(String raw){
        SortedSet<String> result=new TreeSet<>();
        for(String line:raw.split("\\n")){
            String component=line.trim();if(component.isEmpty())continue;
            packageOf(component);require(result.add(component),"duplicate IME component");
        }
        require(!result.isEmpty(),"missing IME component inventory");return result;
    }
    static class Snapshot {
        final SortedSet<String> installed,enabled;
        final String selected,setting,subtype;
        Snapshot(String all,String on,String selected,String setting,String subtype){
            installed=components(all);enabled=components(on);this.selected=selected;this.setting=setting;this.subtype=subtype;
            require(installed.containsAll(enabled)&&enabled.contains(selected)&&subtype.matches("null|-?\\d+"),"invalid IME selection/subtype");
            SortedSet<String> entries=new TreeSet<>();
            for(String entry:setting.split(":",-1)){
                String[] fields=entry.split(";",-1);packageOf(fields[0]);
                require(entries.add(fields[0]),"duplicate enabled IME setting");
                for(int i=1;i<fields.length;i++)require(fields[i].matches("-?\\d+"),"invalid enabled IME subtype");
            }
            require(entries.equals(enabled),"enabled IME setting differs from actual inventory");
        }
        boolean same(Snapshot other){
            return other!=null&&installed.equals(other.installed)&&enabled.equals(other.enabled)&&
                    selected.equals(other.selected)&&setting.equals(other.setting)&&subtype.equals(other.subtype);
        }
        Map<String,String> entries(){
            Map<String,String> out=new HashMap<>();
            for(String entry:setting.split(":"))out.put(entry.split(";",-1)[0],entry);
            return out;
        }
        boolean permittedChange(Snapshot now){
            SortedSet<String> allowed=new TreeSet<>(enabled);allowed.add(FIXTURE);
            if(!installed.equals(now.installed)||!allowed.containsAll(now.enabled)||!now.enabled.containsAll(enabled)||
                    !(selected.equals(now.selected)||FIXTURE.equals(now.selected)))return false;
            Map<String,String> current=now.entries();
            for(Map.Entry<String,String> e:entries().entrySet())if(!FIXTURE.equals(e.getKey())&&
                    !e.getValue().equals(current.get(e.getKey())))return false;
            return true;
        }
        boolean active(Snapshot now){
            SortedSet<String> expected=new TreeSet<>(enabled);expected.add(FIXTURE);
            return permittedChange(now)&&expected.equals(now.enabled)&&FIXTURE.equals(now.selected);
        }
    }
    // END IME INVENTORY CONTRACT
    private Snapshot snapshot()throws Exception{
        Snapshot s=new Snapshot(shell("ime list -a -s"),shell("ime list -s"),
                shell("settings get secure default_input_method"),shell("settings get secure enabled_input_methods"),
                shell("settings get secure selected_input_method_subtype"));
        PackageManager pm=target.getPackageManager();
        for(String component:s.installed){
            String pkg=packageOf(component);
            ServiceInfo service=pm.getServiceInfo(ComponentName.unflattenFromString(component),0);
            require(service!=null&&service.enabled&&service.exported&&
                    "android.permission.BIND_INPUT_METHOD".equals(service.permission),"actual enabled IME service identity");
            if(TEST.equals(pkg)){
                require(FIXTURE.equals(component)||ROTARY.equals(component),"unexpected androidTest IME service");
                require((service.applicationInfo.flags&ApplicationInfo.FLAG_TEST_ONLY)!=0&&
                        (service.applicationInfo.flags&ApplicationInfo.FLAG_SYSTEM)==0&&
                        pm.checkSignatures(TARGET,TEST)==PackageManager.SIGNATURE_MATCH,"separate signed test-only IME");
            }else require((service.applicationInfo.flags&ApplicationInfo.FLAG_SYSTEM)!=0,"unexpected third-party IME inventory");
        }
        return s;
    }
    private String shell(String command)throws Exception{
        FutureTask<String> read=new FutureTask<>(()->{
            try(InputStream in=new ParcelFileDescriptor.AutoCloseInputStream(runner.getUiAutomation().executeShellCommand(command));
                ByteArrayOutputStream out=new ByteArrayOutputStream()){
                byte[] buffer=new byte[512];int n;
                while((n=in.read(buffer))!=-1){require(out.size()+n<=16384,"IME inventory output bound");out.write(buffer,0,n);}
                return new String(out.toByteArray(),StandardCharsets.UTF_8).replace("\r","").trim();
            }
        });
        Thread worker=new Thread(read,"hiwear-fixture-ime-state");worker.setDaemon(true);worker.start();
        try{return read.get(8,TimeUnit.SECONDS);}
        finally{if(!read.isDone())read.cancel(true);}
    }
    @Override public void activate()throws Exception{
        require(prior.same(snapshot())&&hiddenTwice(),"actual original IME state still exact before selection");
        attempted=true;
        if(!prior.enabled.contains(FIXTURE))shell("ime enable "+componentToken(FIXTURE));
        shell("ime set "+componentToken(FIXTURE));
        require(prior.active(snapshot()),"actual exact test-only IME selected/enabled");
        visual.exportDiagnostic("IME fixture selected="+FIXTURE+" observed=true");
    }
    @Override public void restore()throws Exception{
        if(!attempted)return;
        Snapshot now=snapshot();
        require(prior.permittedChange(now),"unexpected changed IME inventory; refusing unrelated settings edits");
        if(!prior.selected.equals(now.selected))shell("ime set "+componentToken(prior.selected));
        if(!prior.enabled.contains(FIXTURE)&&now.enabled.contains(FIXTURE))shell("ime disable "+componentToken(FIXTURE));
        Snapshot after=snapshot();
        require(prior.permittedChange(after)&&after.enabled.equals(prior.enabled)&&
                after.selected.equals(prior.selected),"original IME inventory/selection not restored");
        if(!after.subtype.equals(prior.subtype)){
            if("null".equals(prior.subtype))shell("settings delete secure selected_input_method_subtype");
            else shell("settings put secure selected_input_method_subtype "+prior.subtype);
        }
        require(prior.same(snapshot())&&hiddenTwice(),"exact original enabled/default/subtype and hidden state restored");
        restored=true;visual.exportDiagnostic("IME fixture restored=true commits="+commits+" stockHandwriting=NOT_RUN");
    }
    @Override public boolean complete(){return restored&&commits==8;}
    private interface Read<T>{T read(List<AccessibilityWindowInfo> windows);}
    private <T> T windows(Read<T> operation){
        UiAutomation ui=runner.getUiAutomation();AccessibilityServiceInfo info=ui.getServiceInfo();
        require(info!=null,"actual IME interactive registry unavailable");
        int prior=info.flags,flag=AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS;
        List<AccessibilityWindowInfo> all=null;
        try{
            if((prior&flag)==0){info.flags=prior|flag;ui.setServiceInfo(info);}
            all=ui.getWindows();return operation.read(all);
        }finally{
            if(all!=null)for(AccessibilityWindowInfo w:all)w.recycle();
            if((prior&flag)==0){info.flags=prior;ui.setServiceInfo(info);}
        }
    }
    private static boolean unique(List<AccessibilityWindowInfo> all){
        if(all==null||all.isEmpty())return false;
        Set<Integer> ids=new HashSet<>();
        for(AccessibilityWindowInfo w:all)if(w.getId()<0||w.getId()==Integer.MAX_VALUE||!ids.add(w.getId()))return false;
        return true;
    }
    private boolean hiddenTwice(){
        int stable=0;long deadline=SystemClock.uptimeMillis()+5000;
        do{
            boolean hidden=windows(all->{
                if(!unique(all))return false;
                boolean app=false;
                for(AccessibilityWindowInfo w:all){
                    if(w.getType()==AccessibilityWindowInfo.TYPE_INPUT_METHOD)return false;
                    if(w.getType()==AccessibilityWindowInfo.TYPE_APPLICATION&&w.isActive())app=true;
                }
                return app;
            });
            stable=hidden?stable+1:0;
            if(stable>=2)return true;
            SystemClock.sleep(120);
        }while(SystemClock.uptimeMillis()<deadline);
        return false;
    }
    private static boolean packageIs(AccessibilityNodeInfo root,String expected,int id){
        return root!=null&&root.refresh()&&root.getWindowId()==id&&expected.contentEquals(root.getPackageName()==null?"":root.getPackageName());
    }
    private static class Key {
        final int window,layer;final Rect rect;final boolean done;
        Key(int window,int layer,Rect rect,boolean done){this.window=window;this.layer=layer;this.rect=new Rect(rect);this.done=done;}
        boolean same(Key other){return other!=null&&window==other.window&&layer==other.layer&&rect.equals(other.rect)&&done==other.done;}
    }
    private static void collect(AccessibilityNodeInfo node,int id,String label,boolean done,List<Rect> keys,int[] visited){
        if(++visited[0]>128||!packageIs(node,TEST,id))return;
        if(node.isVisibleToUser()&&"android.widget.Button".contentEquals(node.getClassName()==null?"":node.getClassName())&&
                label.contentEquals(node.getText()==null?"":node.getText())&&
                label.contentEquals(node.getContentDescription()==null?"":node.getContentDescription())&&
                node.isClickable()&&node.isEnabled()!=done){
            Rect actual=new Rect();node.getBoundsInScreen(actual);if(!actual.isEmpty())keys.add(actual);
        }
        for(int i=0;i<node.getChildCount()&&visited[0]<=128;i++){
            AccessibilityNodeInfo child=node.getChild(i);if(child==null)continue;
            try{collect(child,id,label,done,keys,visited);}finally{child.recycle();}
        }
    }
    private boolean selected(){return FIXTURE.equals(Settings.Secure.getString(target.getContentResolver(),"default_input_method"));}
    // BEGIN IME POINTER GATE (host-tested exact source)
    static boolean physicalPoint(int w,int h,int x,int y,boolean round){
        if(w<5||h<5||x<2||x>=w-2||y<2||y>=h-2)return false;
        long dx=x-w/2,dy=y-h/2,r=Math.min(w,h)/2-2;
        return !round||dx*dx+dy*dy<=r*r;
    }
    static boolean exactFixturePath(boolean known,boolean own,int imeCount,boolean fixture,boolean foreign,boolean overlap){
        return known&&own&&imeCount==1&&fixture&&!foreign&&!overlap;
    }
    // END IME POINTER GATE
    private Key key(Activity a,int owner,boolean done){
        if(!selected())return null;
        DisplayMetrics metrics=new DisplayMetrics();a.getWindowManager().getDefaultDisplay().getRealMetrics(metrics);
        boolean nativeRound=a.getResources().getConfiguration().isScreenRound();
        return windows(all->{
            if(!unique(all))return null;
            boolean own=false,foreign=false;int imeCount=0;Key found=null;
            for(AccessibilityWindowInfo w:all){
                if(w.getType()==AccessibilityWindowInfo.TYPE_APPLICATION){
                    if(w.getId()!=owner){
                        if(w.isActive()||w.isFocused())foreign=true;
                        continue;
                    }
                    Rect bounds=new Rect();w.getBoundsInScreen(bounds);
                    AccessibilityNodeInfo root=w.getRoot();try{own=!bounds.isEmpty()&&packageIs(root,TARGET,owner);}
                    finally{if(root!=null)root.recycle();}
                }else if(w.getType()==AccessibilityWindowInfo.TYPE_INPUT_METHOD){
                    imeCount++;
                    AccessibilityNodeInfo root=w.getRoot();
                    try{
                        if(!packageIs(root,TEST,w.getId())||!root.isVisibleToUser())continue;
                        Rect area=new Rect();w.getBoundsInScreen(area);List<Rect> keys=new ArrayList<>();
                        collect(root,w.getId(),done?HiwearFixtureImeService.KEY_DONE:HiwearFixtureImeService.KEY,done,keys,new int[]{0});
                        if(keys.size()!=1||!area.contains(keys.get(0)))continue;
                        Rect b=keys.get(0);
                        if(!physicalPoint(metrics.widthPixels,metrics.heightPixels,b.centerX(),b.centerY(),nativeRound))continue;
                        found=new Key(w.getId(),w.getLayer(),b,done);
                    }finally{if(root!=null)root.recycle();}
                }
            }
            if(!exactFixturePath(true,own,imeCount,found!=null,foreign,false))return null;
            Rect point=new Rect(found.rect.centerX()-1,found.rect.centerY()-1,found.rect.centerX()+2,found.rect.centerY()+2);
            boolean overlap=false;
            for(AccessibilityWindowInfo w:all)if(w.getId()!=found.window&&w.getLayer()>=found.layer){
                Rect higher=new Rect();w.getBoundsInScreen(higher);
                if(higher.isEmpty()||Rect.intersects(higher,point))overlap=true;
            }
            return exactFixturePath(true,own,imeCount,true,foreign,overlap)?found:null;
        });
    }
    private int consent(Activity page){
        return (((CheckBox)page.findViewById(R.id.hiwear_remember)).isChecked()?1:0)|
                (((CheckBox)page.findViewById(R.id.hiwear_trust)).isChecked()?2:0);
    }
    private boolean editor(Activity page,EditText field,IBinder token,int expectedConsent,String expected,boolean after){
        boolean[] good={false};runner.runOnMainSync(()->{
            good[0]=!page.isFinishing()&&!page.isDestroyed()&&field.isAttachedToWindow()&&field.isShown()&&
                    field.getWindowToken()==token&&token!=null&&field.hasFocus()&&page.getCurrentFocus()==field&&
                    consent(page)==expectedConsent&&(after?expected.contentEquals(field.getText()):field.length()==0||expected.contentEquals(field.getText()));
        });return good[0];
    }
    private boolean pointer(Key key,long down,int action){
        MotionEvent event=MotionEvent.obtain(down,SystemClock.uptimeMillis(),action,key.rect.centerX(),key.rect.centerY(),0);
        event.setSource(InputDevice.SOURCE_TOUCHSCREEN);
        try{return runner.getUiAutomation().injectInputEvent(event,true);}finally{event.recycle();}
    }
    @Override public void commit(Activity page,EditText field,int owner,String expected)throws Exception{
        require(attempted&&!restored&&selected()&&owner>=0&&owner<Integer.MAX_VALUE,"actual selected fixture after real editor touch");
        IBinder[] token={null};int[] consent={0};
        runner.runOnMainSync(()->{token[0]=field.getWindowToken();consent[0]=consent(page);});
        require(editor(page,field,token[0],consent[0],expected,false),"same genuine editor and synthetic prior field only");
        Key hit=null;boolean stable=false;long end=SystemClock.uptimeMillis()+10000;
        while(SystemClock.uptimeMillis()<end){
            Key fresh=key(page,owner,false);
            if(fresh!=null&&editor(page,field,token[0],consent[0],expected,false)&&fresh.same(hit)){hit=fresh;stable=true;break;}
            hit=fresh;SystemClock.sleep(100);
        }
        require(stable&&hit!=null&&hit.same(key(page,owner,false))&&editor(page,field,token[0],consent[0],expected,false),
                "actual unique visible test-owned fixture key and safe path");
        final Key chosen=hit;long down=SystemClock.uptimeMillis();boolean accepted=false,up=false;
        try{
            accepted=pointer(chosen,down,MotionEvent.ACTION_DOWN);require(accepted,"fixture actual DOWN rejected");
            require(chosen.same(key(page,owner,false))&&editor(page,field,token[0],consent[0],expected,false),"same test-owned key before UP");
            up=pointer(chosen,down,MotionEvent.ACTION_UP);require(up,"fixture actual UP rejected");
        }finally{
            if(accepted&&!up&&chosen.same(key(page,owner,false)))pointer(chosen,down,MotionEvent.ACTION_CANCEL);
        }
        end=SystemClock.uptimeMillis()+8000;
        while(SystemClock.uptimeMillis()<end){
            Key done=key(page,owner,true);
            if(done!=null&&done.window==chosen.window&&done.layer==chosen.layer&&done.rect.equals(chosen.rect)&&
                    editor(page,field,token[0],consent[0],expected,true)){
                commits++;visual.exportDiagnostic("IME fixture real commit="+commits+" appWindow="+owner+
                        " fixtureWindow="+chosen.window+" point="+chosen.rect.centerX()+","+chosen.rect.centerY()+
                        " consentUnchanged=true");return;
            }
            SystemClock.sleep(100);
        }
        throw new AssertionError("actual fixture IME key did not commit synthetic value");
    }
}
