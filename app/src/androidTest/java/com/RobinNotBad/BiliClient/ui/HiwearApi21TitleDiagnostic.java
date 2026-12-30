package com.RobinNotBad.BiliClient.ui;

import android.app.Instrumentation;
import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Rect;
import android.os.Build;
import android.os.IBinder;
import android.os.ParcelFileDescriptor;
import android.os.SystemClock;
import android.system.Os;
import android.system.OsConstants;
import android.system.StructPollfd;
import android.system.ErrnoException;
import android.text.Layout;
import android.view.View;
import android.view.ViewParent;
import android.view.WindowManager;
import android.widget.ScrollView;
import android.widget.TextView;
import com.RobinNotBad.BiliClient.BiliTerminal;
import com.RobinNotBad.BiliClient.BuildConfig;
import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.hiwear.HiwearPrivateStore;
import com.RobinNotBad.BiliClient.util.SharedPreferencesUtil;

import java.io.DataOutputStream;
import java.io.File;
import java.io.FileDescriptor;
import java.io.FileOutputStream;
import java.lang.reflect.Field;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.DigestOutputStream;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Set;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Temporary, red-only API21 geometry witness. Never a gate or a coordinate
 * correction. No screenshots, drawing, input, layout changes or raw dump files.
 */
@android.annotation.TargetApi(21)
final class HiwearApi21TitleDiagnostic {
    static final String PACKAGE="com.RobinNotBad.BiliClient.re.test";
    static final String COMPONENT=PACKAGE+"/com.RobinNotBad.BiliClient.activity.video.RecommendActivity";
    private static final String COMMAND="dumpsys window -a "+COMPONENT;
    private static final int SNAPSHOT_SIZE=47;
    static final int WMS_SIZE=17;
    static final int MAX_BYTES=256*1024, MAX_LINE=8192;
    private final Context context;
    private final long start=SystemClock.uptimeMillis();
    private Snapshot template, before, after, redBefore, redAfter;
    private Sample first, best, last;
    private int[] rejected;
    private boolean frozen;

    static HiwearApi21TitleDiagnostic create(Context c,boolean exactFixture) {
        if(!exactFixture)return null;
        try{return allowed(c)?new HiwearApi21TitleDiagnostic(c):null;}
        catch(RuntimeException|LinkageError|OutOfMemoryError unavailable){return null;}
    }
    private HiwearApi21TitleDiagnostic(Context c){context=c;}
    private static boolean allowed(Context c) {
        if(Build.VERSION.SDK_INT!=21||!BuildConfig.DEBUG||!PACKAGE.equals(c.getPackageName())
                ||!("goldfish".equals(Build.HARDWARE)||"ranchu".equals(Build.HARDWARE))
                ||!BiliTerminal.DPI_FORCE_CHANGE)return false;
        SharedPreferences p=SharedPreferencesUtil.getSharedPreferences();
        // run() has already checked the signed-out Bili synthetic fixture before
        // starting either Activity. Avoid reading credential values here.
        if(p.getFloat("dpi",0)!=1.8f||p.getLong(SharedPreferencesUtil.mid,0L)!=0L)return false;
        // Existence only; do NOT initialise the private store or read any file.
        File appPrivate=c.getNoBackupFilesDir();
        return HiwearPrivateStore.current()==null&&appPrivate!=null
                &&!new File(appPrivate,"hiwear/session-v1").exists()
                &&!new File(appPrivate,"hiwear/.pending").exists();
    }
    void beginPoll(){template=before=after=null;}
    void observe(int stage, View decor,IBinder token,int window) {
        Snapshot s=null;
        try{s=capture(decor,token,window);}
        catch(ReflectiveOperationException|RuntimeException|LinkageError|OutOfMemoryError unavailable){/* unknown */}
        switch(stage){
            case 0:template=s;break;
            case 1:before=s;break;
            case 2:after=s;break;
            case 3:redBefore=s;break;
            case 4:redAfter=s;break;
            default:break;
        }
    }
    private static Field field(Class<?> owner,String name)throws ReflectiveOperationException {
        Field f=owner.getDeclaredField(name);f.setAccessible(true);return f;
    }
    private Snapshot capture(View decor,IBinder token,int window)throws ReflectiveOperationException {
        long now=SystemClock.uptimeMillis();
        if(decor==null||token==null||window<0||decor.getWindowToken()!=token||!decor.isAttachedToWindow()
                ||!decor.hasWindowFocus()||!decor.isShown()||decor.getDisplay()==null
                ||decor.getDisplay().getDisplayId()!=0||!(decor.getLayoutParams() instanceof WindowManager.LayoutParams))return null;
        WindowManager.LayoutParams attrs=(WindowManager.LayoutParams)decor.getLayoutParams();
        if(!COMPONENT.contentEquals(attrs.getTitle())||attrs.type!=WindowManager.LayoutParams.TYPE_APPLICATION)return null;
        TextView message=decor.findViewById(R.id.dialog_message);
        ScrollView scroll=decor.findViewById(R.id.dialog_scroll);
        if(message==null||scroll==null||message.getWindowToken()!=token||scroll.getWindowToken()!=token
                ||!message.isAttachedToWindow()||!scroll.isAttachedToWindow()
                ||!message.isShown()||!scroll.isShown())return null;
        // Previous exact LATEST fixture checks precede this sample. Do not read body text.
        Layout layout=message.getLayout();
        if(layout==null||layout.getLineCount()<1||layout.getLineEnd(0)!=7
                ||layout.getEllipsisCount(0)!=0)return null;
        CharSequence fixed=layout.getText();
        if(fixed.length()<7)return null;
        for(int i=0;i<7;i++)if(fixed.charAt(i)!="LATEST\n".charAt(i))return null;
        int[] v=new int[SNAPSHOT_SIZE];
        point(v,0,message);point(v,8,scroll);point(v,16,decor);
        ViewParent root=decor.getParent();
        if(root==null||!"android.view.ViewRootImpl".equals(root.getClass().getName()))return null;
        Class<?> rc=root.getClass();
        Rect win=(Rect)field(rc,"mWinFrame").get(root);
        rect(v,24,win);
        Object a=field(rc,"mAttachInfo").get(root);
        if(a==null)return null;
        v[28]=field(a.getClass(),"mWindowLeft").getInt(a);
        v[29]=field(a.getClass(),"mWindowTop").getInt(a);
        v[30]=field(rc,"mCurScrollY").getInt(root);v[31]=field(rc,"mScrollY").getInt(root);
        if(!relative(v,32,message,decor)||!relative(v,34,scroll,decor))return null;
        v[36]=message.getCompoundPaddingLeft();v[37]=message.getTotalPaddingTop();
        v[38]=layout.getLineBaseline(0);v[39]=layout.getLineTop(0);v[40]=layout.getLineBottom(0);
        // Android 5.0.2 WindowManager.LayoutParams.java declares a hidden
        // Rect (despite the old toString's comparison with Insets.NONE).
        Rect insets=(Rect)field(WindowManager.LayoutParams.class,"surfaceInsets").get(attrs);
        if(insets==null)return null;
        rect(v,41,insets);
        v[45]=decor.getLeft();v[46]=decor.getTop();
        for(int n:v)if(n < -4096||n>4096)return null;
        if(v[4]<=0||v[5]<=0||v[12]<=0||v[13]<=0||v[20]<=0||v[21]<=0)return null;
        long drawing=decor.getDrawingTime();
        if(now<start||now-start>30000||drawing<0||drawing>now)return null;
        int age=(int)Math.min(30000,now-drawing);
        return new Snapshot(decor,token,window,(int)(now-start),age,v);
    }
    private static void point(int[] a,int from,View v){
        int[] xy=new int[2];v.getLocationOnScreen(xy);a[from]=xy[0];a[from+1]=xy[1];
        v.getLocationInWindow(xy);a[from+2]=xy[0];a[from+3]=xy[1];
        a[from+4]=v.getWidth();a[from+5]=v.getHeight();a[from+6]=v.getScrollX();a[from+7]=v.getScrollY();
    }
    private static void rect(int[] a,int i,Rect r){
        a[i]=r.left;a[i+1]=r.top;a[i+2]=r.right;a[i+3]=r.bottom;
    }
    private static boolean relative(int[] a,int at,View child,View decor){
        int x=0,y=0;
        View v=child;
        // Local layout chain only; transforms outside this chain are unknown.
        for(int n=0;n<32&&v!=decor;n++){
            ViewParent parent=v.getParent();
            if(!(parent instanceof View)||!v.getMatrix().isIdentity())return false;
            View p=(View)parent;x+=v.getLeft()-p.getScrollX();y+=v.getTop()-p.getScrollY();v=p;
        }
        if(v!=decor||!decor.getMatrix().isIdentity())return false;
        a[at]=x;a[at+1]=y;return true;
    }
    private static final class Snapshot {
        final View decor;final IBinder token;final int window,time,drawAge;
        final int[] v;
        Snapshot(View d,IBinder t,int n,int tm,int age,int[] a){decor=d;token=t;window=n;time=tm;drawAge=age;v=a;}
        boolean owned(Snapshot s){return s!=null&&decor==s.decor&&token==s.token&&window==s.window;}
        boolean same(Snapshot s){return owned(s)&&Arrays.equals(v,s.v);}
        void write(DataOutputStream out)throws Exception{
            out.writeInt(time);out.writeInt(drawAge);
            for(int n:v)out.writeInt(n);
        }
    }
    private static final class Sample {
        final int index,window,cov,delta;
        final Snapshot t,b,a;
        Sample(int i,int w,int c,int d,Snapshot t,Snapshot b,Snapshot a){
            index=i;window=w;cov=c;delta=d;this.t=t;this.b=b;this.a=a;
        }
        boolean valid(){return t!=null&&t.owned(b)&&t.owned(a)&&window==t.window;}
        boolean stable(){return valid()&&t.same(b)&&t.same(a);}
        void write(DataOutputStream out)throws Exception{
            out.writeInt(index);out.writeInt(window);out.writeInt(cov);out.writeInt(delta);
            t.write(out);b.write(out);a.write(out);
        }
    }
    void rejected(int sample,int window,int cov,int delta,boolean newBest){
        if(cov>=450&&delta>=20)return;
        Sample s=new Sample(sample,window,cov,delta,template,before,after);
        if(first==null&&sample==1&&s.valid())first=s;
        last=s.valid()?s:null;
        if(newBest)best=last;
    }
    void freeze(int[] meta){
        if(meta==null||meta.length!=29||best==null||!best.valid()
                ||best.index!=meta[0]||best.window!=meta[1]||best.cov!=meta[2]||best.delta!=meta[3])return;
        // This is the very same original mask's geometry, not merely a later screen.
        if(best.t.v[0]!=meta[8]||best.t.v[1]!=meta[9]||best.t.v[36]!=meta[10]
                ||best.t.v[37]!=meta[11]||best.t.v[6]!=meta[12]||best.t.v[7]!=meta[13]
                ||best.t.v[15]!=meta[14])return;
        rejected=meta.clone();frozen=true;
    }
    boolean frozen(){return frozen;}
    boolean matches(View decor,IBinder token,int window){
        return frozen&&best.t.decor==decor&&best.t.token==token&&best.window==window;
    }
    boolean mayProbe(){
        try{return frozen&&allowed(context)&&best.stable()&&last!=null&&last.stable()
                &&best.t.same(last.t)&&last.t.same(redBefore);}
        catch(RuntimeException|LinkageError|OutOfMemoryError unavailable){return false;}
    }
    /** Single post-failure WMS snapshot, never within the 15s acceptance loop. */
    WmsResult probe(Instrumentation runner,long deadline,AtomicReference<ParcelFileDescriptor> pipe){
        if(SystemClock.uptimeMillis()>=deadline||!mayProbe()||SystemClock.uptimeMillis()>=deadline)return null;
        try{
            ParcelFileDescriptor fd=runner.getUiAutomation().executeShellCommand(COMMAND);
            if(fd==null)return null;
            pipe.set(fd);
            try(ParcelFileDescriptor descriptor=fd){
                if(SystemClock.uptimeMillis()>=deadline)return null;
                FileDescriptor f=descriptor.getFileDescriptor();
                Os.fcntlInt(f,OsConstants.F_SETFL,Os.fcntlInt(f,OsConstants.F_GETFL,0)|OsConstants.O_NONBLOCK);
                StructPollfd event=new StructPollfd();event.fd=f;
                event.events=(short)(OsConstants.POLLIN|OsConstants.POLLHUP);
                StructPollfd[] events={event};
                WmsParser parser=new WmsParser(android.os.Process.myUid(),redBefore.v[20],redBefore.v[21]);
                byte[] chunk=new byte[512],line=new byte[MAX_LINE];int size=0,total=0;
                while(SystemClock.uptimeMillis()<deadline){
                    int remaining=(int)Math.max(0,deadline-SystemClock.uptimeMillis());
                    if(remaining==0)return null;
                    if(Os.poll(events,remaining)<=0||(event.revents&(OsConstants.POLLERR|OsConstants.POLLNVAL))!=0)return null;
                    int count;
                    try{count=Os.read(f,chunk,0,chunk.length);}
                    catch(ErrnoException pending){
                        if(pending.errno==OsConstants.EAGAIN||pending.errno==OsConstants.EINTR)continue;
                        return null;
                    }
                    if(count==0)return size==0?parser.finish():null;
                    if(count<0||(total+=count)>MAX_BYTES)return null;
                    for(int i=0;i<count;i++){
                        if(chunk[i]=='\n'){
                            String s=StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(line,0,size)).toString();
                            if(!parser.accept(s))return null;
                            Arrays.fill(line,0,size,(byte)0);size=0;
                        }else{
                            if(size==line.length)return null;
                            line[size++]=chunk[i];
                        }
                    }
                    Arrays.fill(chunk,(byte)0);
                }
            }finally{pipe.compareAndSet(fd,null);}
        }catch(Exception|LinkageError|OutOfMemoryError unavailable){/* no raw exception output */}
        return null;
    }
    WmsResult stableProbe(WmsResult w){
        return w!=null&&redBefore!=null&&redBefore.same(redAfter)&&mayProbe()?w:null;
    }
    void save(File files,WmsResult w)throws Exception{
        if(!frozen)return;
        File dir=new File(files,"hiwear-auto"),file=new File(dir,"hiwear-auto-square-180-coordinates.bin");
        if(!dir.isDirectory()||!file.createNewFile())return;
        MessageDigest digest=MessageDigest.getInstance("SHA-256");
        try(DigestOutputStream sink=new DigestOutputStream(new FileOutputStream(file),digest);
                DataOutputStream out=new DataOutputStream(sink)){
            out.writeInt(0x48574731); // HWG1: exact REJ1 tuple and fixed scalar samples
            for(int i:rejected)out.writeInt(i);
            best.write(out);
            out.writeInt(first!=null?1:0);if(first!=null)first.write(out);
            out.writeInt(last!=null?1:0);if(last!=null)last.write(out);
            out.writeInt(w==null?0:1);
            if(w!=null){
                redBefore.write(out);redAfter.write(out);
                for(int n:w.values)out.writeInt(n); // never serialise WMS identity/title
            }
            sink.on(false);out.write(digest.digest());
        }
    }

    // BEGIN PURE API21 WMS PARSER
    /** Exact Android 5.0.2 WindowState.dump / WindowStateAnimator.dump /
     * WindowManagerService.dumpWindowsNoHeaderLocked shapes. Only the uniquely
     * focused same-component candidate is retained; IDs are memory-only.
     * No conclusions from an unrecognised, partial or ambiguous dump. */
    static final class WmsResult {
        final int[] values;
        WmsResult(int[] v){values=v;}
    }
    static final class WmsParser {
        private static final String INT="(-?[0-9]{1,5})";
        private static final String DEC="(-?[0-9]{1,5}(?:\\.[0-9]{1,8})?)";
        private static final String RECT="\\["+INT+","+INT+"\\]\\["+INT+","+INT+"\\]";
        private static final String FLOAT_RECT="\\["+DEC+","+DEC+"\\]\\["+DEC+","+DEC+"\\]";
        private static final String ID="([0-9a-f]{1,8})";
        private static final String WIN="Window\\{"+ID+" u0 "+Pattern.quote(COMPONENT)+"( EXITING)?\\}";
        private static final Pattern HEADER=Pattern.compile("  Window #([0-9]{1,4}) "+WIN+":");
        private static final Pattern FOCUS=Pattern.compile("  mCurrentFocus="+WIN);
        private static final Pattern APP=Pattern.compile("    mOwnerUid=([0-9]{1,10}) mShowToOwnerOnly=(?:true|false) package="+Pattern.quote(PACKAGE)+" appop=[^\\r\\n]{1,100}");
        private static final Pattern TYPE=Pattern.compile("    mAttrs=WM\\.LayoutParams\\{[^\\r\\n]* ty=([0-9]{1,4}) fl=#[0-9a-f]+[^\\r\\n]*\\}");
        private static final Pattern SIZE=Pattern.compile("    Requested w="+INT+" h="+INT+" mLayoutSeq=[0-9]{1,10}");
        private static final Pattern FRAME=Pattern.compile("    mFrame="+RECT+" last="+RECT);
        private static final Pattern SHOWN=Pattern.compile("    mHasSurface=true mShownFrame="+FLOAT_RECT+" isReadyForDisplay\\(\\)=true");
        private static final Pattern SURFACE=Pattern.compile("      Surface: shown=true layer=-?[0-9]{1,10} alpha="+DEC+" rect=\\("+DEC+","+DEC+"\\) "+DEC+" x "+DEC);
        private final int uid,width,height;
        private final Map<String,WindowBlock> windows=new HashMap<>();
        private final Set<Integer> order=new HashSet<>();
        private WindowBlock current;
        private String focus;
        private int stage,global; // 0 header, 1 window blocks, 2 global tail, 3 complete tail
        private boolean bad,tailMarker;
        WmsParser(int uid,int width,int height){this.uid=uid;this.width=width;this.height=height;}
        private static int n(String value){int x=Integer.parseInt(value);if(x < -4096||x>4096)throw new IllegalArgumentException();return x;}
        private static int thousand(String value){
            double x=Double.parseDouble(value);
            if(Double.isNaN(x)||Double.isInfinite(x)||Math.abs(x)>4096)throw new IllegalArgumentException();
            return (int)Math.round(x*1000);
        }
        private static void put(int[] v,int at,Matcher m,int count,boolean scaled){
            for(int i=0;i<count;i++)v[at+i]=scaled?thousand(m.group(i+1)):n(m.group(i+1));
        }
        private boolean reject(){bad=true;return false;}
        boolean accept(String line){
            if(bad||stage==3||line==null||line.length()>MAX_LINE)return reject();
            for(int i=0;i<line.length();i++){
                char c=line.charAt(i);
                if(c<32||c==127||c==0x2028||c==0x2029)return reject();
            }
            try{
                if(stage==0){
                    if(!"WINDOW MANAGER WINDOWS (dumpsys window windows)".equals(line))return reject();
                    stage=1;return true;
                }
                if(stage==1){
                    if(line.startsWith("  Window #")){
                        Matcher m=HEADER.matcher(line);
                        if(!m.matches()||windows.size()>=4||windows.containsKey(m.group(2))
                                ||!order.add(Integer.parseInt(m.group(1))))return reject();
                        current=new WindowBlock(m.group(3)!=null);windows.put(m.group(2),current);return true;
                    }
                    if(line.isEmpty()){
                        if(current==null)return reject();
                        stage=2;current=null;return true;
                    }
                    if(current==null||!line.startsWith("    "))return reject();
                    if(!current.accept(line,uid,width,height))return reject();
                    return true;
                }
                // API21 fixed filtered dump still has a global trailer. Read
                // only its exact current focus and final idle transition
                // boundary; ignore every other raw global value.
                if(line.trim().startsWith("Window #"))return reject();
                if(line.startsWith("  mCurConfiguration=")){
                    if(global!=0)return reject();global=1;
                }else if(line.startsWith("  mHasPermanentDpad=")){
                    if(global!=1||!line.matches("  mHasPermanentDpad=(true|false)"))return reject();
                    global=2;
                }else if(line.startsWith("  mCurrentFocus=")){
                    Matcher m=FOCUS.matcher(line);
                    if(global!=2||focus!=null||!m.matches()||m.group(2)!=null)return reject();
                    focus=m.group(1);global=3;
                }else if(line.equals("  mLayoutToAnim:")){
                    if(tailMarker||focus==null||global!=3)return reject();
                    tailMarker=true;
                }else if(tailMarker){
                    if(!line.matches(" mNextAppTransition=0x[0-9a-f]{1,8}  mAppTransitionState=APP_STATE_IDLE"))return reject();
                    stage=3;
                }
                return true;
            }catch(RuntimeException invalid){bad=true;return false;}
        }
        WmsResult finish(){
            if(bad||stage!=3||focus==null)return null;
            WindowBlock chosen=windows.get(focus);
            if(chosen==null||!chosen.complete())return null;
            // Width/height match the known actual decor, not a host fullscreen
            // window or another activity with the same name.
            int candidateCount=0;
            for(WindowBlock w:windows.values()){
                if((w.seen&15)!=15)return null;
                if(w.display&&w.owner&&w.type&&w.size&&!w.exiting)candidateCount++;
            }
            if(candidateCount!=1)return null;
            return new WmsResult(chosen.values.clone());
        }
        private static final class WindowBlock {
            boolean exiting,display,owner,type,size,visible,frame,shown,surface,drawn,transform,scaleSeen;
            int seen=0;
            final int[] values=new int[WMS_SIZE];
            WindowBlock(boolean exit){exiting=exit;}
            private boolean unique(int bit){if((seen&bit)!=0)return false;seen|=bit;return true;}
            boolean accept(String l,int uid,int width,int height){
                Matcher m;
                if(l.startsWith("    mDisplayId=")){
                    if(!unique(1)||!l.matches("    mDisplayId=[0-9]+ mSession=.+ mClient=.+"))return false;
                    display=l.startsWith("    mDisplayId=0 ");
                }else if(l.startsWith("    mOwnerUid=")){
                    m=APP.matcher(l);if(!unique(2)||!m.matches())return false;
                    owner=Integer.parseInt(m.group(1))==uid;
                }else if(l.startsWith("    mAttrs=")){
                    m=TYPE.matcher(l);if(!unique(4)||!m.matches()||l.indexOf(" ty=")!=l.lastIndexOf(" ty="))return false;
                    type="2".equals(m.group(1));
                    transform|=l.contains(" compatible=true");
                }else if(l.startsWith("    Requested w=")){
                    m=SIZE.matcher(l);if(!unique(8)||!m.matches())return false;
                    size=n(m.group(1))==width&&n(m.group(2))==height;
                }else if(l.startsWith("    mViewVisibility=")){
                    if(!unique(16)||!l.matches("    mViewVisibility=0x[0-9a-f]+ mHaveFrame=(true|false) mObscured=(true|false)"))return false;
                    visible=l.startsWith("    mViewVisibility=0x0 mHaveFrame=true ");
                }else if(l.startsWith("    mFrame=")){
                    m=FRAME.matcher(l);if(!unique(32)||!m.matches())return false;
                    put(values,0,m,4,false);frame=values[0]<values[2]&&values[1]<values[3];
                }else if(l.startsWith("    mHasSurface=")){
                    if(!unique(64))return false;
                    m=SHOWN.matcher(l);if(m.matches()){put(values,4,m,4,true);shown=values[4]<values[6]&&values[5]<values[7];}
                }else if(l.startsWith("      Surface:")){
                    if(!unique(128))return false;
                    m=SURFACE.matcher(l);if(m.matches()){
                        put(values,8,m,5,true);surface=values[8]>0&&values[8]<=1000&&values[11]>0&&values[12]>0;
                    }
                }else if(l.startsWith("      mDrawState=")){
                    if(!unique(256))return false;
                    drawn=l.equals("      mDrawState=HAS_DRAWN mLastHidden=false");
                }else if(l.startsWith("    mExiting=")){
                    if(!unique(512)||!l.matches("    mExiting=(true|false) mRemoveOnExit=(true|false) mDestroying=(true|false) mRemoved=(true|false)"))return false;
                    exiting|=l.contains("=true");
                }else if(l.startsWith("    mCompatFrame=")||l.startsWith("    mHScale=")
                        ||l.startsWith("      mAnimating=")||l.startsWith("      XForm:")){
                    transform=true;
                }else if(l.startsWith("      mGlobalScale=")){
                    if(scaleSeen)return false;scaleSeen=true;
                    Pattern p=Pattern.compile("      mGlobalScale="+DEC+" mDsDx="+DEC+" mDtDx="+DEC+" mDsDy="+DEC+" mDtDy="+DEC);
                    m=p.matcher(l);if(!m.matches())return false;
                    transform|=thousand(m.group(1))!=1000||thousand(m.group(2))!=1000||thousand(m.group(3))!=0
                            ||thousand(m.group(4))!=0||thousand(m.group(5))!=1000;
                }
                return true;
            }
            boolean complete(){
                values[13]=transform?1:0;
                values[14]=1; // unique focus
                values[15]=1; // exact requested width and height
                values[16]=1; // shown, visible, ready, HAS_DRAWN
                return !exiting&&display&&owner&&type&&size&&visible&&frame&&shown&&surface&&drawn;
            }
        }
    }
    // END PURE API21 WMS PARSER
}
