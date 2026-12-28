package com.RobinNotBad.BiliClient.service;

import android.app.Activity;
import android.app.Application;
import android.app.Instrumentation;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Rect;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.SystemClock;
import android.view.InputDevice;
import android.view.MotionEvent;
import android.view.View;
import android.widget.TextView;

import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.activity.GetIntentActivity;
import com.RobinNotBad.BiliClient.activity.player.AudioPlayerActivity;
import com.RobinNotBad.BiliClient.activity.player.AudioQueueActivity;
import com.RobinNotBad.BiliClient.ui.theme.ThemeManager;
import com.RobinNotBad.BiliClient.model.AudioQueue;
import com.RobinNotBad.BiliClient.model.VideoCard;
import com.RobinNotBad.BiliClient.ui.Api28DebugWarning;
import com.RobinNotBad.BiliClient.util.CrashReportUtil;
import com.RobinNotBad.BiliClient.util.NetWorkUtil;
import com.RobinNotBad.BiliClient.util.ScreenProfile;
import com.RobinNotBad.BiliClient.util.SharedPreferencesUtil;
import com.RobinNotBad.BiliClient.util.TerminalContext;
import java.io.File;
import java.io.FileInputStream;
import java.lang.reflect.Field;
import java.net.InetAddress;
import java.util.Collections;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import okhttp3.*;
import okhttp3.mockwebserver.*;
import okio.Buffer;

/** Real public AU route -> foreground service -> existing CDN proxy/IJK. All upstream bytes are local fixtures. */
public final class StandaloneQueueDeviceAcceptance {
    private static final String ISSUED="https://au-fixture.bilivideo.com/";
    private static void check(boolean ok,String reason){if(!ok)throw new AssertionError(reason);}
    interface Condition { boolean get(); }
    private static void await(Condition condition,long ms,String reason){
        long end=SystemClock.elapsedRealtime()+ms;
        do {if(condition.get())return;SystemClock.sleep(60);}while(SystemClock.elapsedRealtime()<end);
        throw new AssertionError(reason);
    }
    private static final class TouchTarget {
        final Rect visible=new Rect(),scroll=new Rect();
        int x=-1,y=-1,dragDirection;
        boolean focus,round;
        ControlMask mask;
        String detail="";
        boolean same(TouchTarget other){
            return other!=null&&focus&&other.focus&&x==other.x&&y==other.y&&visible.equals(other.visible)
                    &&mask!=null&&other.mask!=null&&mask.bounds.equals(other.mask.bounds)
                    &&java.util.Arrays.equals(mask.argb,other.mask.argb);
        }
    }
    private static final class ControlMask {
        final Rect bounds;
        final int[] argb;
        ControlMask(Rect r,int[] a){bounds=r;argb=a;}
    }
    /** Draw only the actual drawable (with current tint/matrix), or the actual TextView
     * layout without its background. This in-memory reference is never user evidence. */
    private static ControlMask controlMask(Activity activity,View target,Rect reachable,boolean round){
        View inkView=round&&target.getId()==R.id.btnPlayMode?activity.findViewById(R.id.btnPlayModeIcon):target;
        if(inkView==null||!inkView.isShown()||inkView.getWidth()<=0||inkView.getHeight()<=0
                ||inkView.getWidth()>240||inkView.getHeight()>240)return null;
        for(View v=inkView;v!=null;v=v.getParent() instanceof View?(View)v.getParent():null)
            if(v.getScaleX()!=1f||v.getScaleY()!=1f||v.getAlpha()<.99f)return null;
        int width=inkView.getWidth(),height=inkView.getHeight();
        int[] pos=new int[2];inkView.getLocationOnScreen(pos);
        Rect visual=screenVisible(inkView);
        android.graphics.Bitmap reference=android.graphics.Bitmap.createBitmap(width,height,android.graphics.Bitmap.Config.ARGB_8888);
        try{
            android.graphics.Canvas canvas=new android.graphics.Canvas(reference);
            if(inkView instanceof android.widget.ImageView){
                android.widget.ImageView image=(android.widget.ImageView)inkView;
                android.graphics.drawable.Drawable drawable=image.getDrawable();
                if(drawable==null)return null;
                canvas.translate(image.getPaddingLeft(),image.getPaddingTop());
                canvas.concat(image.getImageMatrix());
                drawable.draw(canvas);
            }else if(inkView instanceof TextView){
                TextView text=(TextView)inkView;
                android.text.Layout layout=text.getLayout();
                if(layout==null)return null;
                for(int l=0;l<layout.getLineCount();l++)if(layout.getEllipsisCount(l)!=0)return null;
                canvas.translate(text.getTotalPaddingLeft()-text.getScrollX(),text.getTotalPaddingTop()-text.getScrollY());
                layout.draw(canvas);
            }else return null;
            int[] argb=new int[width*height];reference.getPixels(argb,0,width,0,0,width,height);
            if(round&&target.getId()==R.id.btnPlayMode){
                // Generated pre-Lollipop vector PNGs must use the current theme, including
                // the '1' repeat icon. This checks actual tinted drawable ink, not the background.
                int onSurface=ThemeManager.getOnSurface(),opaqueThemeInk=0;
                for(int c:argb)if((c>>>24)>=220
                        &&Math.abs(android.graphics.Color.red(c)-android.graphics.Color.red(onSurface))<=3
                        &&Math.abs(android.graphics.Color.green(c)-android.graphics.Color.green(onSurface))<=3
                        &&Math.abs(android.graphics.Color.blue(c)-android.graphics.Color.blue(onSurface))<=3)
                    opaqueThemeInk++;
                if(opaqueThemeInk<8)return null;
            }
            Rect actualInk=new Rect();boolean seen=false;
            for(int y=0;y<height;y++)for(int x=0;x<width;x++){
                if((argb[y*width+x]>>>24)<96)continue;
                int sx=x+pos[0],sy=y+pos[1];
                if(!visual.contains(sx,sy)||!reachable.contains(sx,sy)||sx<0||sx>=240||sy<0||sy>=240
                        ||(round&&Math.hypot(sx-120,sy-120)>119))return null;
                if(!seen){actualInk.set(sx,sy,sx+1,sy+1);seen=true;}
                else actualInk.union(sx,sy,sx+1,sy+1);
            }
            if(!seen)return null;
            Rect crop=new Rect(actualInk);crop.inset(-3,-3);
            if(!crop.intersect(pos[0],pos[1],pos[0]+width,pos[1]+height)||!crop.intersect(visual)||!crop.intersect(reachable))return null;
            int[] cropped=new int[crop.width()*crop.height()];
            for(int y=0;y<crop.height();y++)for(int x=0;x<crop.width();x++)
                cropped[y*crop.width()+x]=argb[(crop.top-pos[1]+y)*width+crop.left-pos[0]+x];
            return new ControlMask(crop,cropped);
        }finally{reference.recycle();}
    }
    private static double luminance(int c){return .2126*((c>>>16)&255)+.7152*((c>>>8)&255)+.0722*(c&255);}

    /** Correlate the actual drawable/text's opacity and colors with screen pixels.
     * The local background estimate provides proper polarity for dark tinted icons too:
     * compare predicted high and low luminance, not just arbitrary bright pixels. */
    private static double[] controlScore(android.graphics.Bitmap bitmap,ControlMask m){
        if(bitmap==null||bitmap.getWidth()!=240||bitmap.getHeight()!=240||m==null)return new double[]{-1,-1,0};
        int[] actual=new int[240*240];bitmap.getPixels(actual,0,240,0,0,240,240);
        double best=-1,bestContrast=-1,bestRange=0;
        for(int dy=-1;dy<=1;dy++)for(int dx=-1;dx<=1;dx++){
            if(m.bounds.left+dx<0||m.bounds.right+dx>240||m.bounds.top+dy<0||m.bounds.bottom+dy>240)continue;
            double[] surface=new double[m.argb.length],expected=new double[m.argb.length];
            int clear=0,strong=0;double bg=0;
            for(int y=0;y<m.bounds.height();y++)for(int x=0;x<m.bounds.width();x++){
                int k=y*m.bounds.width()+x,a=m.argb[k]>>>24;
                surface[k]=luminance(actual[(m.bounds.top+y+dy)*240+m.bounds.left+x+dx]);
                if(a<=8){bg+=surface[k];clear++;}if(a>=160)strong++;
            }
            if(strong<8)continue;
            // If entirely opaque, the expected drawable colors already provide the
            // contrast pattern; otherwise infer the actual local transparent backdrop.
            bg=clear>0?bg/clear:0;
            double lo=255,hi=0,ex=0,ob=0,xx=0,yy=0,xy=0;
            for(int k=0;k<expected.length;k++){
                double alpha=(m.argb[k]>>>24)/255d;
                double a=alpha*luminance(m.argb[k])+(1-alpha)*bg,b=surface[k];
                expected[k]=a;lo=Math.min(lo,a);hi=Math.max(hi,a);
                ex+=a;ob+=b;xx+=a*a;yy+=b*b;xy+=a*b;
            }
            double range=hi-lo;if(range<20)continue;
            double dark=0,light=0;int darkN=0,lightN=0;
            for(int k=0;k<expected.length;k++){
                if(expected[k]<=lo+range*.25){dark+=surface[k];darkN++;}
                if(expected[k]>=hi-range*.25){light+=surface[k];lightN++;}
            }
            if(darkN<8||lightN<8)continue;
            double n=expected.length,var=(xx-ex*ex/n)*(yy-ob*ob/n);
            double corr=var>0?(xy-ex*ob/n)/Math.sqrt(var):-1;
            double contrast=light/lightN-dark/darkN;
            if(corr>best){best=corr;bestContrast=contrast;bestRange=range;}
        }
        return new double[]{best,bestContrast,bestRange};
    }

    private static Rect screenVisible(View v){
        Rect r=new Rect();
        if(!v.getGlobalVisibleRect(r))return new Rect();
        int[] root=new int[2];v.getRootView().getLocationOnScreen(root);r.offset(root[0],root[1]);
        if(!r.intersect(0,0,240,240))r.setEmpty();
        return r;
    }
    private static TouchTarget inspectTarget(Activity activity,View target){
        TouchTarget result=new TouchTarget();
        result.focus=activity.hasWindowFocus()&&target.hasWindowFocus()&&!activity.isFinishing()&&!activity.isDestroyed();
        boolean round=activity.findViewById(R.id.roundRoot)!=null;result.round=round;
        int[] xy=new int[2];target.getLocationOnScreen(xy);
        Rect frame=new Rect();target.getWindowVisibleDisplayFrame(frame);
        StringBuilder detail=new StringBuilder("focus=").append(result.focus).append(" window=").append(frame.toShortString());
        View scroll=null;
        for(View v=target;v!=null;v=v.getParent() instanceof View?(View)v.getParent():null){
            int[] pos=new int[2];v.getLocationOnScreen(pos);
            String name=v.getClass().getSimpleName();
            if(v.getId()>0){
                try{name=v.getResources().getResourceEntryName(v.getId());}
                catch(android.content.res.Resources.NotFoundException ignored){name+=Integer.toHexString(v.getId());}
            }
            detail.append(' ').append(name).append('@').append(pos[0]).append(',').append(pos[1])
                    .append(':').append(v.getWidth()).append('x').append(v.getHeight())
                    .append(" vis=").append(screenVisible(v).toShortString()).append(" scrollY=").append(v.getScrollY());
            if(scroll==null&&(v instanceof android.widget.ScrollView||v instanceof androidx.core.widget.NestedScrollView))scroll=v;
        }
        detail.append(" shown=").append(target.isShown()).append(" enabled=").append(target.isEnabled());
        result.detail=detail.toString();
        if(!result.focus||!target.isShown()||!target.isEnabled()||!target.isClickable()
                ||target.getWidth()<=0||target.getHeight()<=0)return result;
        Rect r=screenVisible(target),local=new Rect();
        if(r.width()>=12&&r.height()>=12&&target.getLocalVisibleRect(local)){
            // Use an interior point of the *actual* visible rect. A round watch's
            // physical corners cannot be used even when getGlobalVisibleRect says visible.
            int x=round?Math.max(r.left+4,Math.min(120,r.right-5)):r.centerX();
            int y=round?Math.max(r.top+4,Math.min(120,r.bottom-5)):r.centerY();
            if(!round||Math.hypot(x-120,y-120)<=114){
                result.visible.set(r);
                try{result.mask=controlMask(activity,target,r,round);}
                catch(RuntimeException error){result.detail+=" referenceError="+error.getClass().getSimpleName();}
                if(result.mask!=null){result.x=x;result.y=y;return result;}
                result.detail+=" incomplete/unavailable actual glyph";
            }
        }
        if(scroll!=null){
            Rect sr=screenVisible(scroll);
            int middle=xy[1]+target.getHeight()/2;
            int direction=middle<sr.centerY()?-1:1;
            if(!sr.isEmpty()&&sr.height()>=40&&scroll.canScrollVertically(direction)){
                result.scroll.set(sr);result.dragDirection=direction;
            }
        }
        return result;
    }
    private static boolean realScroll(Instrumentation inst,TouchTarget t){
        // A real short vertical swipe in the visible scroll surface, away from round edges.
        int x=t.scroll.centerX(),mid=t.scroll.centerY();
        int distance=Math.min(80,t.scroll.height()-24);
        int from=mid+t.dragDirection*distance/2,to=mid-t.dragDirection*distance/2;
        if(t.round){
            double radius=114,d=x-120;
            if(Math.abs(d)>=radius)return false;
            int half=(int)Math.floor(Math.sqrt(radius*radius-d*d));
            from=Math.max(120-half,Math.min(120+half,from));to=Math.max(120-half,Math.min(120+half,to));
        }
        if(Math.abs(from-to)<24||!t.scroll.contains(x,from)||!t.scroll.contains(x,to))return false;
        long down=SystemClock.uptimeMillis();
        for(int i=0;i<=11;i++){
            // Hold at the last position before release so this short user drag is
            // not accidentally turned into a fling past the intended row.
            if(i==11)SystemClock.sleep(100);
            MotionEvent e=MotionEvent.obtain(down,SystemClock.uptimeMillis(),
                    i==0?MotionEvent.ACTION_DOWN:i==11?MotionEvent.ACTION_UP:MotionEvent.ACTION_MOVE,
                    x,from+(to-from)*Math.min(i,10)/10f,0);
            e.setSource(InputDevice.SOURCE_TOUCHSCREEN);
            try{inst.sendPointerSync(e);}finally{e.recycle();}
            SystemClock.sleep(16);
        }
        inst.waitForIdleSync();
        return true;
    }
    /** Additional animation fixture: prove a current image control is actually composited
     *  before a touch (including a caller's multi-pointer/held sequence). This does not replace
     *  or alter the original standalone queue touch regression or its <=2-drag square gate. */
    public static Rect settledImageControl(Instrumentation inst,Activity activity,View target) throws Exception {
        long end=SystemClock.elapsedRealtime()+7000;
        TouchTarget previous=null,last=null; int consecutive=0,drags=0,previousWindow=-1;
        android.graphics.Bitmap diagnostic=null;
        try {
            while(SystemClock.elapsedRealtime()<end){
                int window=com.RobinNotBad.BiliClient.ui.PlayerMoreSortTouch.currentWindow(inst,activity);
                TouchTarget[] state={null};inst.runOnMainSync(()->state[0]=inspectTarget(activity,target));
                last=state[0];
                if(window>=0&&last.focus&&last.x>=0){
                    android.graphics.Bitmap frame=actualFrame(inst);
                    try{
                        double[] score=controlScore(frame,last.mask);
                        int light=brightTarget(frame,last.visible);
                        inst.runOnMainSync(()->state[0]=inspectTarget(activity,target));
                        int after=com.RobinNotBad.BiliClient.ui.PlayerMoreSortTouch.currentWindow(inst,activity);
                        boolean match=window==after&&light>=8&&score[0]>=.45&&score[1]>=20&&last.same(state[0]);
                        consecutive=match?(window==previousWindow&&last.same(previous)?consecutive+1:1):0;
                        android.util.Log.i("AU-QA","ANIMATED_CONTROL id="+target.getId()+" xy="+last.x+","+last.y
                                +" window="+window+" score="+java.util.Arrays.toString(score)+" stable="+consecutive+" drags="+drags);
                        if(consecutive>=2)return new Rect(last.x-1,last.y-1,last.x+1,last.y+1);
                        previous=match?last:null;previousWindow=match?window:-1;
                        if(frame!=null&&window==after){
                            if(diagnostic!=null)diagnostic.recycle();
                            diagnostic=frame.copy(android.graphics.Bitmap.Config.ARGB_8888,false);
                        }
                    }finally{if(frame!=null)frame.recycle();}
                }else{
                    consecutive=0;previous=null;previousWindow=-1;
                    if(window>=0&&last.focus&&last.dragDirection!=0&&drags<8&&realScroll(inst,last))drags++;
                }
                SystemClock.sleep(90);
            }
            String surface=activity instanceof com.RobinNotBad.BiliClient.activity.music.MusicPlayerActivity?"music":"queue";
            if(diagnostic!=null)try{writeControlFrame(inst,diagnostic,"au-animation-"+surface+"-control-failure");}
            catch(Exception|AssertionError failed){android.util.Log.w("AU-QA","actual control diagnostic unavailable: "+failed.getClass().getSimpleName());}
            throw new AssertionError("animation current actual control not composited/reachable id="+target.getId()
                    +" drags="+drags+" "+(last==null?"no target":last.detail));
        }finally{if(diagnostic!=null)diagnostic.recycle();}
    }

    private static android.graphics.Bitmap actualFrame(Instrumentation inst) {
        try{
            if(Build.VERSION.SDK_INT>=21){
                try(android.os.ParcelFileDescriptor.AutoCloseInputStream png=
                            new android.os.ParcelFileDescriptor.AutoCloseInputStream(inst.getUiAutomation().executeShellCommand("screencap -p"))){
                    return android.graphics.BitmapFactory.decodeStream(png);
                }
            }
            return inst.getUiAutomation().takeScreenshot();
        }catch(java.io.IOException|RuntimeException error){
            android.util.Log.w("AU-QA","actual compositor capture unavailable: "+error.getClass().getSimpleName());
            return null; // A missing frame is never accepted by the pixel gate.
        }
    }
    private static void writeControlFrame(Instrumentation inst,android.graphics.Bitmap bitmap,String name) throws Exception{
        if(bitmap==null)return;
        File file=new File(inst.getTargetContext().getFilesDir(),name+".b64");
        try(java.io.FileOutputStream raw=new java.io.FileOutputStream(file);
            android.util.Base64OutputStream out=new android.util.Base64OutputStream(raw,android.util.Base64.NO_WRAP)){
            check(bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG,100,out),"save actual compositor frame");
        }
    }
    private static int brightTarget(android.graphics.Bitmap bitmap,Rect visible){
        if(bitmap==null||bitmap.getWidth()!=240||bitmap.getHeight()!=240||visible.isEmpty())return 0;
        int bright=0;
        for(int y=visible.top;y<visible.bottom;y++)for(int x=visible.left;x<visible.right;x++){
            int c=bitmap.getPixel(x,y);
            if(Math.max((c>>>16)&255,Math.max((c>>>8)&255,c&255))>=100)bright++;
        }
        return bright;
    }
    /** Diagnostic only: count genuinely blank/null frames while keeping the original touch gate.
     * Do not invalidate, wake, relaunch, or otherwise repair the tested product window. */
    private static int rgbMaximum(android.graphics.Bitmap bitmap) {
        if(bitmap==null)return -1;
        if(bitmap.getWidth()!=240||bitmap.getHeight()!=240)return -2;
        int[] rgba=new int[240*240];bitmap.getPixels(rgba,0,240,0,0,240,240);
        int max=0;
        for(int p:rgba)max=Math.max(max,Math.max((p>>>16)&255,Math.max((p>>>8)&255,p&255)));
        return max;
    }

    private static void tap(Instrumentation inst,Activity activity,int id,String stage) throws Exception {
        View target=activity.findViewById(id);check(target!=null,"missing control "+stage);
        String shape=activity.findViewById(R.id.roundRoot)!=null?"round":"square";
        String name="au-queue-"+shape+"-"+stage;
        long until=SystemClock.elapsedRealtime()+6500L;
        TouchTarget previous=null,last=new TouchTarget();android.graphics.Bitmap frame=null;
        int consecutive=0,drags=0,black=0,missing=0;boolean warned=false,firstBlackSaved=false;
        try{
            do{
                TouchTarget[] observation={null};
                inst.runOnMainSync(()->observation[0]=inspectTarget(activity,target));
                last=observation[0];
                if(last.focus&&last.x>=0){
                    if(frame!=null)frame.recycle();frame=actualFrame(inst);
                    int peak=rgbMaximum(frame);
                    if(peak<0)missing++;
                    if(peak==0){
                        black++;
                        if(black==1){
                        android.os.PowerManager pm=(android.os.PowerManager)activity.getSystemService(Context.POWER_SERVICE);
                        int observedWindow=com.RobinNotBad.BiliClient.ui.PlayerMoreSortTouch.currentWindow(inst,activity);
                        android.util.Log.w("AU-QA","QUEUE_COMPOSITOR_BLACK stage="+stage+" count="+black
                                +" screenOn="+(pm!=null&&pm.isScreenOn())+" exactWindow="+observedWindow
                                +" size="+frame.getWidth()+"x"+frame.getHeight()+" peakRGB="+peak);
                        if(observedWindow>=0&&!firstBlackSaved){
                            writeControlFrame(inst,frame,name+"-first-black");
                            firstBlackSaved=true;
                        }
                        }
                    }
                    // Require two actual stable target glyph frames, not merely a
                    // nonblack region. Recheck focused geometry after each compositor read.
                    int light=brightTarget(frame,last.visible);double[] score=controlScore(frame,last.mask);
                    TouchTarget[] after={null};
                    inst.runOnMainSync(()->after[0]=inspectTarget(activity,target));
                    boolean matching=light>=8&&score[0]>=.45&&score[1]>=20&&last.same(after[0]);
                    consecutive=matching?(last.same(previous)?consecutive+1:1):0;
                    if(consecutive>=2){
                        writeControlFrame(inst,frame,name);
                        android.util.Log.i("AU-QA","QUEUE_TOUCH stage="+stage+" shape="+shape+" id="+id+
                                " xy="+last.x+","+last.y+" visible="+last.visible.toShortString()+" bright="+light+
                                " glyphCorrelation="+score[0]+" glyphContrast="+score[1]+" templateRange="+score[2]+" drags="+drags);
                        if("square".equals(shape)&&AudioQueue.get().isStandaloneAudio()){
                            // This is the native 240×240, actual 1.8x fixture. Primary
                            // transport and mode may need one small scroll, not ten.
                            check(drags<=2,"tiny standalone "+stage+" requires "+drags+" real drags");
                        }
                        long down=SystemClock.uptimeMillis();
                        for(int action:new int[]{MotionEvent.ACTION_DOWN,MotionEvent.ACTION_UP}){
                            MotionEvent e=MotionEvent.obtain(down,SystemClock.uptimeMillis(),action,last.x,last.y,0);
                            e.setSource(InputDevice.SOURCE_TOUCHSCREEN);
                            try{inst.sendPointerSync(e);}finally{e.recycle();}
                        }
                        inst.waitForIdleSync();return;
                    }
                    last.detail+=" score="+java.util.Arrays.toString(score);
                    previous=matching?last:null;
                }else{
                    consecutive=0;previous=null;
                    if(!last.focus&&!warned&&Api28DebugWarning.acknowledge(inst)){
                        warned=true;android.util.Log.i("AU-QA","QUEUE_TOUCH recognized exact AOSP API28 debug warning");
                    }else if(last.focus&&last.dragDirection!=0&&drags<10){
                        android.util.Log.i("AU-QA","QUEUE_SCROLL stage="+stage+" direction="+last.dragDirection+" "+last.detail);
                        if(realScroll(inst,last))drags++;
                        else{android.util.Log.w("AU-QA","no physical safe scroll stroke "+last.detail);drags=10;}
                    }
                }
                SystemClock.sleep(100);
            }while(SystemClock.elapsedRealtime()<until);
            // Only genuine screenshot bytes. Keep the final hierarchy/foreground evidence
            // even when no stable target frame was ever available.
            if(frame!=null){frame.recycle();frame=null;}frame=actualFrame(inst);
            writeControlFrame(inst,frame,name+"-failure");
            android.view.accessibility.AccessibilityNodeInfo root=inst.getUiAutomation().getRootInActiveWindow();
            String focusOwner="none";
            if(root!=null){try{focusOwner=root.getPackageName()+"/"+root.getClassName();}finally{root.recycle();}}
            throw new AssertionError("touch control not reachable stage="+stage+" id="+id+
                    " drags="+drags+" active="+focusOwner+" "+last.detail+" bright="+brightTarget(frame,last.visible)
                    +" blackFrames="+black+" missingFrames="+missing+" actualFramePeak="+rgbMaximum(frame)
                    +" finalScore="+java.util.Arrays.toString(controlScore(frame,last.mask)));
        }finally{if(frame!=null)frame.recycle();}
    }

    /** A class-only Instrumentation.ActivityMonitor may publish a previous Activity when
     * it resumes between two launches (observed on API19, where that reference was detached
     * while a real new AU page was visible). The actual route must create one NEW player,
     * and that same object must become the focused/resumed owner, never a convenient old page.
     * All tracking and inspection occur on the real application main thread. */
    private static final class RoutePages implements Application.ActivityLifecycleCallbacks {
        final java.util.IdentityHashMap<Activity,Integer> live=new java.util.IdentityHashMap<>();
        final StringBuilder history=new StringBuilder();
        Activity latest,resumed;
        int serial;
        private String id(Activity a){
            return a==null?"none":Integer.toHexString(System.identityHashCode(a));
        }
        private void event(String name,Activity a){
            if(!(a instanceof AudioPlayerActivity))return;
            history.append(name).append('@').append(id(a)).append('#').append(live.get(a)).append(' ');
        }
        @Override public void onActivityCreated(Activity a,Bundle saved){
            if(!(a instanceof AudioPlayerActivity))return;
            latest=a;live.put(a,++serial);event("created",a);
        }
        @Override public void onActivityStarted(Activity a){event("started",a);}
        @Override public void onActivityResumed(Activity a){
            if(a instanceof AudioPlayerActivity){resumed=a;event("resumed",a);}
        }
        @Override public void onActivityPaused(Activity a){
            if(resumed==a)resumed=null;event("paused",a);
        }
        @Override public void onActivityStopped(Activity a){event("stopped",a);}
        @Override public void onActivitySaveInstanceState(Activity a,Bundle out){}
        @Override public void onActivityDestroyed(Activity a){
            if(resumed==a)resumed=null;event("destroyed",a);live.remove(a);
        }
        String describe(int fence,long aid){
            Activity a=latest;
            VideoCard owner=AudioQueue.get().current();
            View title=a==null?null:a.findViewById(R.id.title);
            return "fence="+fence+" serial="+serial+" expectedAid="+aid+" actualAid="+(owner==null?"none":owner.aid)
                    +" latest="+id(a)+" resumed="+id(resumed)+" focus="+(a!=null&&a.hasWindowFocus())
                    +" finishing="+(a!=null&&a.isFinishing())+" destroyed="+(a!=null&&a.isDestroyed())
                    +" visible="+(title!=null&&title.isShown())+" events="+history;
        }
        Activity active(int fence,long aid){
            Activity a=latest;
            // No pre-launch activity can qualify, even if it now displays the same queue.
            if(serial!=fence+1||a==null||a!=resumed||!Integer.valueOf(serial).equals(live.get(a))
                    ||a.isFinishing()||a.isDestroyed()||!a.hasWindowFocus())return null;
            VideoCard owner=AudioQueue.get().current();
            TextView title=a.findViewById(R.id.title);
            if(owner==null||owner.aid!=aid||!AudioQueue.get().isStandaloneAudio()||title==null
                    ||!title.isShown()||!android.text.TextUtils.equals(title.getText(),owner.title))return null;
            return a;
        }
        void close(){
            for(Activity a:new java.util.ArrayList<>(live.keySet()))
                if(!a.isFinishing()&&!a.isDestroyed())a.finish();
            live.clear();latest=null;resumed=null;
        }
    }
    private static int routeFence(Instrumentation inst,RoutePages routes){
        int[] serial={-1};inst.runOnMainSync(()->serial[0]=routes.serial);return serial[0];
    }
    private static Activity opened(Instrumentation inst,RoutePages routes,int fence,long aid,String stage){
        long until=SystemClock.elapsedRealtime()+7000L;
        Activity previous=null;
        String[] description={""};
        boolean[] possibleDebugWarning={false};
        boolean warned=false;
        do{
            Activity[] current={null};
            inst.runOnMainSync(()->{
                description[0]=routes.describe(fence,aid);
                current[0]=routes.active(fence,aid);
                possibleDebugWarning[0]=routes.serial==fence+1&&routes.latest!=null
                        &&routes.latest==routes.resumed&&!routes.latest.hasWindowFocus()
                        &&!routes.latest.isFinishing()&&!routes.latest.isDestroyed();
            });
            if(current[0]!=null&&current[0]==previous){
                android.util.Log.i("AU-QA","QUEUE_ROUTE stage="+stage+" "+description[0]);
                return current[0];
            }
            if(!warned&&possibleDebugWarning[0]&&Api28DebugWarning.acknowledge(inst)){
                warned=true;android.util.Log.i("AU-QA","QUEUE_ROUTE recognized exact AOSP API28 debug warning");
            }
            previous=current[0];
            SystemClock.sleep(60);
        }while(SystemClock.elapsedRealtime()<until);
        throw new AssertionError("this route did not open one new focused AU Activity stage="+stage+" "+description[0]);
    }
    // Real IJK object and clock rather than the two-second service notification snapshot.
    private static tv.danmaku.ijk.media.player.IjkMediaPlayer nativePlayer() {
        try {
            Field instance=AudioPlayerService.class.getDeclaredField("sInstance");instance.setAccessible(true);
            AudioPlayerService service=(AudioPlayerService)instance.get(null);
            if(service==null)return null;
            Field active=AudioPlayerService.class.getDeclaredField("currentPlayer");active.setAccessible(true);
            return (tv.danmaku.ijk.media.player.IjkMediaPlayer)active.get(service);
        } catch(Exception e){return null;}
    }
    private static int nativeClock() {
        tv.danmaku.ijk.media.player.IjkMediaPlayer p=nativePlayer();
        try{return p==null?-1:(int)p.getCurrentPosition();}catch(RuntimeException e){return -1;}
    }
    private static void viewport(Instrumentation inst,Activity page,boolean round) {
        inst.runOnMainSync(()->{
            android.util.DisplayMetrics metrics=new android.util.DisplayMetrics();
            page.getWindowManager().getDefaultDisplay().getRealMetrics(metrics);
            check(metrics.widthPixels==240&&metrics.heightPixels==240,"not native240 watch viewport");
            check(page.getResources().getDisplayMetrics().densityDpi==288,"actual UI density not 1.8x");
            check((page.findViewById(R.id.roundRoot)!=null)==round,"wrong actual AU layout shape");
        });
    }
    private static final class GainWitness {
        final tv.danmaku.ijk.media.player.IjkMediaPlayer player;
        final float gain;
        final boolean playing;
        GainWitness(tv.danmaku.ijk.media.player.IjkMediaPlayer p,float g) {
            player=p;gain=g;playing=p.isPlaying();
        }
    }
    private static void verifyGain(GainWitness w,float gain) {
        check(w!=null&&w.player==nativePlayer()&&!w.playing&&Math.abs(w.gain-gain)<0.0001f,
                "native setVolume was not observed on same instance before start at gain="+gain);
        check(nativeClock()>=300,"gain witness did not become the actual playing native instance");
        android.util.Log.i("AU-QA","QUEUE_NATIVE_GAIN beforeStart=true samePlayer=true percent="+Math.round(gain*100));
    }
    private static boolean owns(long sid){VideoCard item=AudioPlayerService.getCurrentItem();return item!=null && item.aid==sid;}

    /** Deliver the real service intent later, just as a busy ActivityManager may do.
     *  The production startSingleAudio call still synchronously performs its own queue
     *  replacement; neither the native service handler nor resolver is mocked. */
    private static final class HeldStart extends android.content.ContextWrapper {
        private Intent pending;
        HeldStart(Context base){super(base);}
        private android.content.ComponentName hold(Intent i){
            check(pending==null&&AudioPlayerService.ACTION_START.equals(i.getAction())
                    && i.getComponent()!=null
                    && AudioPlayerService.class.getName().equals(i.getComponent().getClassName()),"unexpected start command");
            pending=new Intent(i);return i.getComponent();
        }
        @Override public android.content.ComponentName startService(Intent i){return hold(i);}
        @Override public android.content.ComponentName startForegroundService(Intent i){return hold(i);}
        @Override public void startActivity(Intent i){
            getBaseContext().startActivity(new Intent(i).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        }
        void deliver(){
            check(pending!=null,"missing held start command");
            if(Build.VERSION.SDK_INT>=26)getBaseContext().startForegroundService(pending);
            else getBaseContext().startService(pending);
            pending=null;
        }
    }
    private static final class ResolutionRace {
        final long oldAid,newAid;
        final String expected;
        final boolean success;
        final CountDownLatch requested=new CountDownLatch(1),release=new CountDownLatch(1),rejected=new CountDownLatch(1);
        volatile String actual;
        ResolutionRace(boolean success){
            this.success=success;oldAid=success?88001:88002;newAid=success?88011:88012;
            expected=success?"video-success":"video-failure";
        }
    }
    private static void verifyOldResolutionHandoff(Instrumentation inst,Context ctx,boolean success,
                                                    AtomicReference<ResolutionRace> current,
                                                    AtomicReference<GainWitness> gainWitness,
                                                    AtomicInteger streams) throws Exception {
        ResolutionRace test=new ResolutionRace(success);
        current.set(test);
        try{
            VideoCard old=new VideoCard();old.aid=test.oldAid;old.cid=test.oldAid+100;old.type="video";
            old.title="delayed previous video";
            VideoCard replacement=new VideoCard();replacement.aid=test.newAid;replacement.type="audio";
            replacement.title="new audio during delayed resolution";
            AudioPlayerService.startQueue(ctx,Collections.singletonList(old),-1,"","old resolver");
            check(test.requested.await(12,TimeUnit.SECONDS),"old regular resolver did not really request playurl");
            HeldStart held=new HeldStart(ctx);
            inst.runOnMainSync(()->AudioPlayerService.startSingleAudio(held,replacement));
            check(AudioQueue.get().isStandaloneAudio()&&owns(test.newAid)&&AudioQueue.get().size()==1
                    && held.pending!=null,"AU was not actually queued before delivery");
            VideoCard owner=AudioQueue.get().current();
            long generation=AudioQueue.get().generation();
            int before=streams.get();
            test.release.countDown();
            check(test.rejected.await(10,TimeUnit.SECONDS)&&test.expected.equals(test.actual),
                    "old real "+test.expected+" callback did not reach the uncancelled ownership rejection");
            check(AudioPlayerService.isRunning()&&AudioQueue.get().generation()==generation
                    && AudioQueue.get().current()==owner&&nativePlayer()==null&&streams.get()==before,
                    "obsolete resolver altered the new AU before ACTION_START delivery");
            inst.runOnMainSync(held::deliver);
            await(()->AudioPlayerService.isPlaying()&&owns(test.newAid)&&nativeClock()>=300,
                    16000,"new AU did not play after "+test.expected+" rejected");
            verifyGain(gainWitness.get(),0f);
            check(AudioQueue.get().current()==owner&&AudioQueue.get().generation()==generation
                    && streams.get()==before+1,"handoff restarted or replaced the AU");
            android.util.Log.i("AU-QA","QUEUE_STALE_RESOLUTION "+test.expected+
                    " uncancelled=true queueBeforeStart=true sameOwner=true nativeClock="+nativeClock());
        } finally {
            test.release.countDown();current.set(null);
            AudioPlayerService.stopService(ctx);
            await(()->!AudioPlayerService.isRunning(),5000,"old-resolution test service cleanup");
        }
    }

    public static String run(Instrumentation inst, Bundle args) throws Exception {
        Context ctx=inst.getTargetContext();int api=Build.VERSION.SDK_INT;
        String shape=args.getString("auQueueFixture");boolean round="round".equals(shape);
        check(api==Integer.parseInt(args.getString("expectedSdk")),"wrong Android API");
        Buffer media=new Buffer();File mediaFile=new File(ctx.getFilesDir(),"au-qa.m4a");
        try(FileInputStream in=new FileInputStream(mediaFile)){media.readFrom(in);}
        check(media.size()==Long.parseLong(args.getString("fixtureBytes")) && media.size()>0,"fixture bytes");
        MockWebServer origin=new MockWebServer();
        AtomicInteger first=new AtomicInteger(),backup=new AtomicInteger(),leaks=new AtomicInteger(),streams=new AtomicInteger(),songs=new AtomicInteger();
        origin.setDispatcher(new okhttp3.mockwebserver.Dispatcher(){
            @Override public MockResponse dispatch(RecordedRequest request){
                if(request.getHeader("Cookie")!=null || request.getHeader("Authorization")!=null)leaks.incrementAndGet();
                if("/first".equals(request.getPath())){first.incrementAndGet();return new MockResponse().setResponseCode(403);}
                if(!"/second".equals(request.getPath()))return new MockResponse().setResponseCode(404);
                backup.incrementAndGet();Buffer body=media.clone();long size=body.size();
                MockResponse response=new MockResponse().setHeader("Accept-Ranges","bytes");String range=request.getHeader("Range");
                if(range!=null && range.matches("bytes=[0-9]+-[0-9]*")){
                    long offset=Long.parseLong(range.substring(6,range.indexOf('-')));
                    if(offset>=size)return new MockResponse().setResponseCode(416);
                    try{body.skip(offset);}catch(java.io.EOFException e){throw new AssertionError(e);}
                    response.setResponseCode(206).setHeader("Content-Range","bytes "+offset+"-"+(size-1)+"/"+size);
                }
                return response.setHeader("Content-Type","audio/mp4").setBody(body);
            }
        });
        origin.start(InetAddress.getByName("127.0.0.1"),0);
        String local="http://127.0.0.1:"+origin.getPort()+"/";
        CountDownLatch oldPageStarted=new CountDownLatch(1),releaseOldPage=new CountDownLatch(1);
        CountDownLatch oldPartsStarted=new CountDownLatch(1),releaseOldParts=new CountDownLatch(1);
        AtomicReference<Thread> pagingThread=new AtomicReference<>(),partsThread=new AtomicReference<>();
        AtomicReference<ResolutionRace> resolverRace=new AtomicReference<>();
        Field slotField=NetWorkUtil.class.getDeclaredField("INSTANCE");slotField.setAccessible(true);
        @SuppressWarnings("unchecked") AtomicReference<OkHttpClient> slot=(AtomicReference<OkHttpClient>)slotField.get(null);
        OkHttpClient saved=slot.getAndSet(new OkHttpClient.Builder().addInterceptor(chain->{
            String path=chain.request().url().encodedPath(),data="null";
            ResolutionRace race=resolverRace.get();
            int apiCode=0;
            if(path.endsWith("/web-interface/nav")) {
                String image="https://fixture.invalid/00000000000000000000000000000000.png";
                data="{\"wbi_img\":{\"img_url\":\""+image+"\",\"sub_url\":\""+image+"\"}}";
            } else if(race!=null&&path.endsWith("/playurl")
                    && Long.toString(race.oldAid).equals(chain.request().url().queryParameter("avid"))) {
                race.requested.countDown();
                try{if(!race.release.await(12,TimeUnit.SECONDS))throw new java.io.IOException("held resolution timeout");}
                catch(InterruptedException e){Thread.currentThread().interrupt();throw new java.io.IOException(e);}
                if(race.success){
                    // One validated HTTPS candidate; the stale success must never reach native playback.
                    data="{\"timelength\":12000,\"quality\":16,\"dash\":{\"duration\":12,\"video\":[],\"audio\":[{\"id\":30280,\"baseUrl\":\""+ISSUED+"old-video\",\"mimeType\":\"audio/mp4\",\"bandwidth\":32000}]}}";
                }else apiCode=-404;
            } else if(path.endsWith("/pagelist")&&"99".equals(chain.request().url().queryParameter("aid"))){
                partsThread.set(Thread.currentThread());oldPartsStarted.countDown();
                try{if(!releaseOldParts.await(12,TimeUnit.SECONDS))throw new java.io.IOException("held multipart timeout");}
                catch(InterruptedException e){Thread.currentThread().interrupt();throw new java.io.IOException(e);}
                data="[{\"cid\":991,\"page\":1,\"part\":\"P1\"},{\"cid\":992,\"page\":2,\"part\":\"stale P2\"}]";
            } else if(path.endsWith("/fav/resource/list")){
                pagingThread.set(Thread.currentThread());oldPageStarted.countDown();
                try{if(!releaseOldPage.await(12,TimeUnit.SECONDS))throw new java.io.IOException("delayed page timeout");}
                catch(InterruptedException e){Thread.currentThread().interrupt();throw new java.io.IOException(e);}
                data="{\"has_more\":false,\"medias\":[{\"id\":77777,\"type\":12,\"title\":\"stale folder row\",\"attr\":0}]}";
            }else if(path.endsWith("/web/url")){streams.incrementAndGet();data="{\"cdns\":[\""+ISSUED+"first\",\""+ISSUED+"second\"]}";}
            else if(path.endsWith("/web/song/info")){songs.incrementAndGet();data="{\"id\":123456,\"title\":\"Fixture AU\",\"duration\":12}";}
            else if(path.endsWith("/web/song/lyric"))data="\"[00:00.00]fixture words\"";
            return new Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(200).message("local fixture")
                    .body(ResponseBody.create(MediaType.parse("application/json"),"{\"code\":"+apiCode+",\"data\":"+data+"}")).build();
        }).build());
        SharedPreferences prefs=ctx.getSharedPreferences("default",Context.MODE_PRIVATE);
        String[] keys={ScreenProfile.KEY_ROUND_ENABLED,ScreenProfile.KEY_MODE,"dpi","player_volume_gain",AudioQueue.KEY_SINGLE_AUDIO_PLAY_MODE,AudioQueue.KEY_AUDIO_PLAY_MODE,SharedPreferencesUtil.AUDIO_FAST_LOAD_ASKED};
        Map<String,?> previous=prefs.getAll();
        Activity page=null,cardPage=null;
        AtomicReference<GainWitness> gainWitness=new AtomicReference<>();
        AtomicInteger gainCalls=new AtomicInteger();
        android.media.AudioManager audio=(android.media.AudioManager)ctx.getSystemService(Context.AUDIO_SERVICE);
        int originalSystemVolume=audio.getStreamVolume(android.media.AudioManager.STREAM_MUSIC);
        Application app=(Application)ctx.getApplicationContext();
        RoutePages routes=new RoutePages();
        inst.runOnMainSync(()->app.registerActivityLifecycleCallbacks(routes));
        String evidence;
        try {
            check(prefs.getBoolean("crash_report_notice_v2",false) && !CrashReportUtil.isEnabled()
                    && !prefs.getBoolean(SharedPreferencesUtil.USAGE_STATS_ENABLE,true),"privacy fence preferences missing");
            check(prefs.edit().putBoolean(ScreenProfile.KEY_ROUND_ENABLED,round).putString(ScreenProfile.KEY_MODE,shape)
                    .putFloat("dpi",1.8f).putFloat("player_volume_gain",0f)
                    .putInt(AudioQueue.KEY_SINGLE_AUDIO_PLAY_MODE,0).putInt(AudioQueue.KEY_AUDIO_PLAY_MODE,1)
                    .putBoolean(SharedPreferencesUtil.AUDIO_FAST_LOAD_ASKED,true).commit(),"seed dedicated fixture preferences");
            AudioPlayerService.setAuFixtureProxy(new AudioPlayerService.AuProxyFactory(){
                @Override public DashPlaybackProxy open(String url) throws java.io.IOException {
                    if(!url.equals(ISSUED+"first")&&!url.equals(ISSUED+"second"))throw new AssertionError("unexpected issued AU URL");
                    return DashPlaybackProxy.singleFileStartupRetry(local+url.substring(ISSUED.length()));
                }
                @Override public void gainAppliedBeforeStart(tv.danmaku.ijk.media.player.IjkMediaPlayer actual,float gain) {
                    check(actual==nativePlayer(),"gain callback for obsolete IJK");
                    gainWitness.set(new GainWitness(actual,gain));
                    gainCalls.incrementAndGet();
                }
                @Override public void staleTrackIgnored(String stage,long fixtureAid){
                    ResolutionRace r=resolverRace.get();
                    if(r!=null&&r.oldAid==fixtureAid){r.actual=stage;r.rejected.countDown();}
                }
            });
            verifyOldResolutionHandoff(inst,ctx,true,resolverRace,gainWitness,streams);
            verifyOldResolutionHandoff(inst,ctx,false,resolverRace,gainWitness,streams);
            // Reset only the fixture observations: subsequent real public entry checks must
            // independently prove fallback/gain rather than inherit the two race witnesses.
            gainCalls.set(0);gainWitness.set(null);streams.set(0);songs.set(0);first.set(0);backup.set(0);
            VideoCard previousTrack=new VideoCard();previousTrack.aid=99;previousTrack.cid=991;
            previousTrack.title="previous folder";previousTrack.localPath=mediaFile.getAbsolutePath();
            AudioPlayerService.startQueue(ctx,Collections.singletonList(previousTrack),997,"mtime","old folder");
            check(oldPageStarted.await(12,TimeUnit.SECONDS),"folder page never requested");
            check(oldPartsStarted.await(12,TimeUnit.SECONDS),"folder multipart was not actually requested");
            int deepFence=routeFence(inst,routes);
            ctx.startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse("bilibili://music/detail/123456"))
                    .setClass(ctx,GetIntentActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            page=opened(inst,routes,deepFence,123456,"deep-link");viewport(inst,page,round);
            await(()->owns(123456)&&AudioQueue.get().isStandaloneAudio(),7000,"AU deep link did not replace folder");
            releaseOldPage.countDown();releaseOldParts.countDown();
            pagingThread.get().join(5000);partsThread.get().join(5000);
            check(!pagingThread.get().isAlive()&&!partsThread.get().isAlive(),"old pagination/multipart worker did not finish");
            await(()->owns(123456)&&AudioPlayerService.isPlaying()&&nativeClock()>=300,20000,"real AU clock did not advance");
            GainWitness firstGain=gainWitness.get();verifyGain(firstGain,0f);
            check(gainCalls.get()==1,"unexpected native starts for initial AU");
            check(AudioQueue.get().size()==1&&!AudioQueue.get().hasMore()&&!AudioQueue.get().isLoadingMore(),"stale folder page contaminated single queue");
            check(AudioQueue.get().getPlayMode()==0&&"播放一次".equals(AudioQueue.get().currentPlayModeName()),"folder repeat leaked into standalone AU");
            check(first.get()>0&&backup.get()>0&&leaks.get()==0,"CDN first->backup/privacy not verified");
            await(()->songs.get()>0&&"Fixture AU".equals(AudioPlayerService.getCurrentItem().title),5000,"real title was not filled");
            VideoCard same=AudioPlayerService.getCurrentItem();int streamCount=streams.get();
            tap(inst,page,R.id.btnPlay,"pause");await(()->!AudioPlayerService.isPlaying(),3500,"pause ignored");
            int pause=nativeClock();SystemClock.sleep(500);
            check(pause>=0&&Math.abs(nativeClock()-pause)<=150&&AudioPlayerService.getCurrentItem()==same,"pause advanced or changed track");
            tap(inst,page,R.id.btnPlay,"resume");await(()->AudioPlayerService.isPlaying()&&nativeClock()>pause+150,5000,"resume same item failed");
            Activity firstPage=page;inst.runOnMainSync(firstPage::finish);page=null;
            int background=nativeClock();
            await(()->AudioPlayerService.isPlaying()&&nativeClock()>background+200,4000,"background AU stopped or lost clock");
            check(AudioPlayerService.getCurrentItem()==same&&streams.get()==streamCount,"background restarted/refetched");
            // Reopen existing queue without starting service again. Then take the original card overload.
            int reopenFence=routeFence(inst,routes);
            ctx.startActivity(new Intent(ctx,AudioPlayerActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            page=opened(inst,routes,reopenFence,123456,"reopen");
            check(prefs.edit().putFloat("player_volume_gain",1f).commit(),"seed next native instance 1% gain");
            VideoCard card=new VideoCard();card.aid=654321;card.type="audio";card.title="Existing card title";
            int oldInfo=songs.get();Activity entry=page;
            int cardFence=routeFence(inst,routes);
            inst.runOnMainSync(()->TerminalContext.getInstance().enterAudioPage(entry,card));
            cardPage=opened(inst,routes,cardFence,card.aid,"card");viewport(inst,cardPage,round);
            check(cardPage!=entry&&cardPage!=firstPage,"new card route reused an old player");
            await(()->owns(654321)&&AudioPlayerService.isPlaying()&&nativeClock()>=300,20000,"card AU did not play");
            GainWitness secondGain=gainWitness.get();verifyGain(secondGain,.01f);
            check(secondGain.player!=firstGain.player&&gainCalls.get()==2,"new AU did not apply gain to a distinct IJK");
            check(audio.getStreamVolume(android.media.AudioManager.STREAM_MUSIC)==originalSystemVolume,"software gain modified system volume");
            check(songs.get()==oldInfo&&"Existing card title".equals(AudioPlayerService.getCurrentItem().title),"card metadata not reused");
            check(streams.get()==streamCount+1&&AudioQueue.get().size()==1,"unexpected source resolution/queue length");
            int finalStreams=streams.get();
            // A real play-mode button enables explicit repeat only for this standalone AU.
            VideoCard cardOwner=AudioQueue.get().current();
            tap(inst,cardPage,R.id.btnPlayMode,"repeat");
            await(()->AudioQueue.get().getPlayMode()==AudioQueue.MODE_SINGLE_LOOP
                    &&prefs.getInt(AudioQueue.KEY_SINGLE_AUDIO_PLAY_MODE,-1)==1,3000,"repeat button not applied");
            check(prefs.getInt(AudioQueue.KEY_AUDIO_PLAY_MODE,-1)==1,"standalone mode modified folder preference");
            int duration=(int)secondGain.player.getDuration();
            check(duration>4000,"real fixture too short to observe crossing completion");
            await(()->nativeClock()>=duration-900&&nativePlayer()==secondGain.player,18000,"repeat track never approached end");
            await(()->nativePlayer()==secondGain.player&&AudioPlayerService.isPlaying()&&nativeClock()>=150&&nativeClock()<2500,
                    6500,"explicit repeat did not restart the same IJK clock");
            check(AudioQueue.get().current()==cardOwner&&streams.get()==finalStreams&&gainCalls.get()==2,"repeat rebuilt native source");
            if(round){
                // Return from the real local queue Activity. The existing player receives
                // a real resume/theme rebind, and the same once tap below must still see
                // readable, theme-colored repeat ink and operate the same native player.
                Activity queuePage=inst.startActivitySync(new Intent(ctx,AudioQueueActivity.class)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
                try{check(queuePage instanceof AudioQueueActivity,"queue activity did not open");}
                finally{inst.runOnMainSync(queuePage::finish);}
                inst.waitForIdleSync();
                check(!cardPage.isFinishing()&&AudioQueue.get().current()==cardOwner
                        &&nativePlayer()==secondGain.player&&streams.get()==finalStreams,
                        "return from local queue lost repeating AU");
            }
            tap(inst,cardPage,R.id.btnPlayMode,"once");
            await(()->AudioQueue.get().getPlayMode()==0&&prefs.getInt(AudioQueue.KEY_SINGLE_AUDIO_PLAY_MODE,-1)==0,
                    3000,"play-once button not applied");
            check(prefs.getInt(AudioQueue.KEY_AUDIO_PLAY_MODE,-1)==1,"returning to once modified folder preference");
            // Play-through naturally completes: default single never starts a second HTTP resolution.
            await(()->!AudioPlayerService.isRunning(),22000,"single AU did not stop at completion");
            check(streams.get()==finalStreams&&AudioQueue.get().size()==0&&leaks.get()==0,"implicit loop or incomplete release");
            // Cold public card entry: actual player Activity must remain open before
            // the queued service starts, then display the real new native playback.
            Activity oldPage=page,oldCard=cardPage;
            inst.runOnMainSync(()->{oldPage.finish();oldCard.finish();});page=null;cardPage=null;
            HeldStart cold=new HeldStart(ctx);
            VideoCard coldCard=new VideoCard();coldCard.aid=987654;coldCard.type="audio";coldCard.title="Cold fixture AU";
            int coldFence=routeFence(inst,routes);
            inst.runOnMainSync(()->TerminalContext.getInstance().enterAudioPage(cold,coldCard));
            cardPage=opened(inst,routes,coldFence,coldCard.aid,"cold-card");viewport(inst,cardPage,round);
            check(cardPage!=oldCard&&cardPage!=oldPage,"cold route reused a previous player");
            Activity coldPage=cardPage;
            inst.runOnMainSync(()->check(!coldPage.isFinishing()&&!coldPage.isDestroyed()
                    && !AudioPlayerService.isRunning()&&owns(coldCard.aid)&&cold.pending!=null,"cold UI finished before service start"));
            inst.runOnMainSync(cold::deliver);
            await(()->AudioPlayerService.isPlaying()&&owns(coldCard.aid)&&nativeClock()>=300,16000,"cold entry did not start real audio");
            verifyGain(gainWitness.get(),.01f);
            check(gainCalls.get()==3&&streams.get()==finalStreams+1&&AudioQueue.get().getPlayMode()==0,
                    "cold start repeated or lost gain/once mode");
            inst.runOnMainSync(()->check(!coldPage.isFinishing()&&!coldPage.isDestroyed(),"cold page did not survive actual playback"));
            evidence = "PASS AU-QUEUE api="+api+" shape="+shape+" deepLink=true card=true stalePageRejected=true pauseResume=true background=true completion=true credentials=0 gainBeforeStart=0:1 nativeSame=true oldSuccessRejected=true oldFailureRejected=true stalePartsRejected=true explicitRepeat=true independentModes=true coldStart=true";
        } finally {
            releaseOldPage.countDown();releaseOldParts.countDown();
            // Finish every test-created player, including a route that failed before
            // returning an Activity reference; never leave a callback installed.
            inst.runOnMainSync(()->{app.unregisterActivityLifecycleCallbacks(routes);routes.close();});
            AudioPlayerService.stopService(ctx);
            await(()->!AudioPlayerService.isRunning(),5000,"service cleanup did not finish");
            AudioPlayerService.setAuFixtureProxy(null);slot.set(saved);origin.shutdown();
            SharedPreferences.Editor editor=prefs.edit();for(String key:keys){Object v=previous.get(key);if(v instanceof Boolean)editor.putBoolean(key,(Boolean)v);else if(v instanceof String)editor.putString(key,(String)v);else if(v instanceof Float)editor.putFloat(key,(Float)v);else if(v instanceof Integer)editor.putInt(key,(Integer)v);else editor.remove(key);}editor.commit();
        }
        // The ordinary AU routes have passed and the test service is now stopped.
        // The independent square guest exercises the cache's actual native source.
        if (!round) AudioCacheOwnershipDeviceAcceptance.run(inst);
        // Both shapes exercise the real budget setting; the independent square
        // guest also verifies the actual lower-budget LRU and native replay.
        AudioCacheBudgetDeviceAcceptance.run(inst, round);
        return evidence;
    }
}
