package com.RobinNotBad.BiliClient.ui;

import android.app.UiAutomation;
import android.graphics.Rect;
import android.graphics.Region;
import android.os.ParcelFileDescriptor;
import android.accessibilityservice.AccessibilityServiceInfo;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityWindowInfo;
import java.io.BufferedInputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static com.RobinNotBad.BiliClient.ui.HiwearReturnWindowFacts.*;

/** Optional, red-only API30 synthetic watch observation. Fixed commands and
 * in-device streaming parser; no raw shell output, files, logging or events. */
@androidx.annotation.RequiresApi(30)
final class HiwearReturnWindowProbe {
    private static final String PKG="com.RobinNotBad.BiliClient.re.test";
    private static final int CAP=262144, LINE=8192;
    static final class Baseline {
        final int owner;
        final Wm account,notice;
        Baseline(int owner,Wm a,Wm n){this.owner=owner;account=a;notice=n;}
    }
    private static boolean root(UiAutomation u,int id,boolean visible){
        if(Thread.currentThread().isInterrupted())return false;
        AccessibilityNodeInfo n=u.getRootInActiveWindow();
        if(n==null)return false;
        try{return !Thread.currentThread().isInterrupted()&&n.refresh()&&n.getWindowId()==id&&PKG.contentEquals(n.getPackageName()==null?"":n.getPackageName())&&
                n.isVisibleToUser()==visible;}finally{n.recycle();}
    }
    private static <T> T bounded(java.util.concurrent.Callable<T> work,long timeout){
        FutureTask<T> task=new FutureTask<>(work);
        Thread thread=new Thread(task,"HiWear-return-observation");thread.setDaemon(true);thread.start();
        try{return task.get(timeout,TimeUnit.MILLISECONDS);}
        catch(Exception unavailable){task.cancel(true);if(unavailable instanceof InterruptedException)Thread.currentThread().interrupt();return null;}
    }
    static Baseline baseline(UiAutomation u,int owner){
        return bounded(()->{
            if(!root(u,owner,true)||Thread.currentThread().isInterrupted())return null;
            Wm a=wm(u,ACCOUNT);
            if(Thread.currentThread().isInterrupted())return null;
            Wm n=wm(u,NOTICE);
            return !Thread.currentThread().isInterrupted()&&root(u,owner,true)?new Baseline(owner,a,n):null;
        },3200);
    }
    private static <T> T collect(UiAutomation u,String command,Lines<T> parser){
        // Only fixed command fragments below. dumpsys timeout AND a bounded
        // daemon-reader deadline. Never persist the raw stream or log errors.
        AtomicReference<ParcelFileDescriptor> open=new AtomicReference<>();
        FutureTask<T> task=new FutureTask<>(()->{
            ParcelFileDescriptor p=null;
            byte[] row=new byte[LINE];
            try {
                p=u.executeShellCommand(command);
                if(p==null)return null;open.set(p);
                if(Thread.currentThread().isInterrupted())return null;
                try(InputStream in=new BufferedInputStream(new ParcelFileDescriptor.AutoCloseInputStream(p))){
                    int used=0,count=0,c;
                    while((c=in.read())!=-1){
                        if(++count>CAP||Thread.currentThread().isInterrupted())return null;
                        if(c=='\n'){
                            if(used>0&&row[used-1]=='\r')used--;
                            String line=new String(row,0,used,StandardCharsets.UTF_8);
                            Arrays.fill(row,0,used,(byte)0);used=0;
                            // Timeout/failure banners never certify a complete dump.
                            if(line.startsWith("***")||line.contains("DUMP TIMEOUT")||line.indexOf('\r')>=0)
                                return null;
                            parser.line(line);
                        }else{
                            if(used>=LINE)return null;
                            row[used++]=(byte)c;
                        }
                    }
                    // UiAutomation uses Runtime.exec(String), not a shell. EOF plus
                    // the parser\'s complete fixed block/section witnesses, never a
                    // guessed shell exit marker.
                    return used==0?parser.finish():null;
                }
            }catch(Exception|AssertionError unavailable){return null;}
            finally{Arrays.fill(row,(byte)0);open.set(null);if(p!=null)try{p.close();}catch(Exception ignored){}}
        });
        Thread t=new Thread(task,"HiWear-return-diagnostic");t.setDaemon(true);t.start();
        try{return task.get(1300,TimeUnit.MILLISECONDS);}
        catch(Exception unavailable){
            task.cancel(true);
            if(unavailable instanceof InterruptedException)Thread.currentThread().interrupt();
            ParcelFileDescriptor p=open.getAndSet(null);if(p!=null)try{p.close();}catch(Exception ignored){}
            return null;
        }
    }
    private static Wm wm(UiAutomation u,String title){
        // Both are compile-time constants; never interpolate test/device data.
        if(!ACCOUNT.equals(title)&&!NOTICE.equals(title))return new Wm();
        Wm result=collect(u,"dumpsys -t 1 window -a "+title,new WmParser(title));
        return result==null?new Wm():result;
    }
    private static Input[] input(UiAutomation u,Baseline base,Rect button){
        if(base==null)return new Input[]{new Input(),new Input()};
        Input[] result=collect(u,"dumpsys -t 1 input",
                new InputParser(base.account,base.notice,button.left,button.top,button.right,button.bottom));
        return result==null?new Input[]{new Input(),new Input()}:result;
    }
    static final class A11y {
        final Region upper,target;final int upperPackage;
        A11y(Region u,Region t,int pkg){upper=u;target=t;upperPackage=pkg;}
        boolean same(A11y a){return a!=null&&upperPackage==a.upperPackage&&upper.equals(a.upper)&&target.equals(a.target);}
        int upperOverlap(Rect button){Region r=new Region(upper);return r.op(button,Region.Op.INTERSECT)?1:0;}
        private static int flag(boolean v){return v?1:0;}
        String receipt(Rect button){
            Region x=new Region(upper),y=new Region(target);
            return (upperPackage<0?"u":Integer.toString(upperPackage))+","+flag(upper.isEmpty())+","+flag(target.isEmpty())+","+
                    upperOverlap(button)+","+flag(y.op(button,Region.Op.INTERSECT))+","+flag(x.op(target,Region.Op.INTERSECT));
        }
    }
    private static A11y topology(UiAutomation u,int outgoing,int current,int w,int h){
        AccessibilityServiceInfo info=u.getServiceInfo();if(info==null)return null;
        int prior=info.flags,flag=AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS;
        List<AccessibilityWindowInfo> windows=null;
        try{
            if((prior&flag)==0){info.flags=prior|flag;u.setServiceInfo(info);}
            if(Thread.currentThread().isInterrupted())return null;
            windows=u.getWindows();if(Thread.currentThread().isInterrupted()||windows==null||windows.size()!=2||!root(u,current,false))return null;
            AccessibilityWindowInfo upper=null,target=null;
            Rect full=new Rect(0,0,w,h),r=new Rect();
            for(AccessibilityWindowInfo x:windows){
                x.getBoundsInScreen(r);
                if(x.getType()!=AccessibilityWindowInfo.TYPE_APPLICATION||!full.equals(r))return null;
                if(x.getId()==outgoing&&x.getLayer()==1&&!x.isActive()&&!x.isFocused())upper=x;
                else if(x.getId()==current&&x.getLayer()==0&&x.isActive()&&x.isFocused())target=x;
                else return null;
            }
            if(upper==null||target==null)return null;
            if(Thread.currentThread().isInterrupted())return null;
            Region a=new Region(),b=new Region();
            upper.getRegionInScreen(a);target.getRegionInScreen(b);
            // Read only the fixed old root identity, never its text or children.
            if(Thread.currentThread().isInterrupted())return null;
            int pkg=U;AccessibilityNodeInfo old=upper.getRoot();
            if(old!=null)try{
                if(old.refresh()&&old.getWindowId()==outgoing&&old.getPackageName()!=null)
                    pkg=PKG.contentEquals(old.getPackageName())?1:0;
            }finally{old.recycle();}
            return root(u,current,false)?new A11y(a,b,pkg):null;
        }catch(Exception|AssertionError ignored){return null;}
        finally{
            if(windows!=null)for(AccessibilityWindowInfo x:windows)x.recycle();
            if((prior&flag)==0){info.flags=prior;u.setServiceInfo(info);}
        }
    }
    static final class Observation {
        final Baseline base;final A11y first,last;final Wm account,notice;final Input ia,in;
        Observation(Baseline b,A11y f,A11y l,Wm a,Wm n,Input[] i){base=b;first=f;last=l;account=a;notice=n;ia=i[0];in=i[1];}
        String receipt(Rect button,boolean sameLocal){
            boolean stable=sameLocal&&first!=null&&first.same(last);
            int ba=base==null?U:base.account.membership, bn=base==null?U:base.notice.membership;
            Wm a=base==null?null:base.account,n=base==null?null:base.notice;
            // Findings are hypotheses from sequential snapshots, never touch authorization.
            String category=classify(stable,stable&&first.upperPackage==1,stable?first.upperOverlap(button):U,
                    a,n,account,notice,ia,in);
            return "stable="+(stable?1:0)+" baseline="+(ba<0?"u":ba)+","+(bn<0?"u":bn)+","+(a!=null&&a.complete()?1:0)+","+(n!=null&&n.complete()?1:0)+
                    " a11y="+(stable?first.receipt(button):"u,u,u,u,u,u")+
                    " wa="+(stable?account:new Wm()).receipt(a)+" wn="+(stable?notice:new Wm()).receipt(n)+
                    " ia="+(stable?ia:new Input()).receipt()+" in="+(stable?in:new Input()).receipt()+
                    " finding="+category;
        }
    }
    static Observation observe(UiAutomation u,Baseline b,int outgoing,int current,int w,int h,Rect button){
        if(b==null||b.owner!=outgoing)return unavailable(b);
        Observation o=bounded(()->{
            A11y first=topology(u,outgoing,current,w,h);
            if(first==null||Thread.currentThread().isInterrupted())return unavailable(b);
            Wm a=wm(u,ACCOUNT);if(Thread.currentThread().isInterrupted())return unavailable(b);
            Wm n=wm(u,NOTICE);if(Thread.currentThread().isInterrupted())return unavailable(b);
            Input[] i=input(u,b,button);if(Thread.currentThread().isInterrupted())return unavailable(b);
            A11y last=topology(u,outgoing,current,w,h);
            return new Observation(b,first,last,a,n,i);
        },4500);
        return o==null?unavailable(b):o;
    }
    static Observation unavailable(Baseline b){
        return new Observation(b,null,null,new Wm(),new Wm(),new Input[]{new Input(),new Input()});
    }
}
