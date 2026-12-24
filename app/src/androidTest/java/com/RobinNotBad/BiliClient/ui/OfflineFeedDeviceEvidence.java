package com.RobinNotBad.BiliClient.ui;

import android.app.Activity;
import android.app.Application;
import android.app.Instrumentation;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Rect;
import android.os.Build;
import android.os.Bundle;
import android.os.Looper;
import android.os.ParcelFileDescriptor;
import android.os.SystemClock;
import android.view.InputDevice;
import android.view.MotionEvent;
import android.view.View;
import android.widget.TextView;

import androidx.recyclerview.widget.RecyclerView;

import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.activity.video.local.LocalListActivity;
import com.RobinNotBad.BiliClient.util.RoundGeometry;
import com.RobinNotBad.BiliClient.util.ScreenProfile;

import java.io.IOException;
import java.util.Arrays;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.Assert.*;

/** Real window, compositor, and touch evidence for the offline feed fixture. Never synthesizes screen evidence. */
final class OfflineFeedDeviceEvidence {
    private OfflineFeedDeviceEvidence() { }
    interface Check { boolean get(); }
    interface Save { void proof(Bitmap screenshot,String name); }

    static void main(Runnable action) {
        if (Looper.myLooper()==Looper.getMainLooper()) {action.run();return;}
        FutureTask<Void> work=new FutureTask<>(action,null);
        assertTrue("could not post real UI operation",new android.os.Handler(Looper.getMainLooper()).post(work));
        try {work.get(5,TimeUnit.SECONDS);}
        catch (TimeoutException stuck) {work.cancel(false);throw new AssertionError("actual UI main operation stalled >5s",stuck);}
        catch (InterruptedException interrupted) {work.cancel(false);Thread.currentThread().interrupt();throw new AssertionError("actual UI check interrupted",interrupted);}
        catch (ExecutionException failed) {
            Throwable cause=failed.getCause();
            if(cause instanceof Error)throw (Error)cause;
            if(cause instanceof RuntimeException)throw (RuntimeException)cause;
            throw new AssertionError("actual UI operation failed",cause);
        }
    }
    static boolean await(long timeout,Check check) {
        long deadline=SystemClock.uptimeMillis()+timeout;
        AtomicBoolean done=new AtomicBoolean();
        do {main(()->done.set(check.get()));if(done.get())return true;SystemClock.sleep(90);}
        while(SystemClock.uptimeMillis()<deadline);
        return false;
    }
    static void receipt(Instrumentation inst,String message) {
        Bundle b=new Bundle();b.putString("stream","\n"+message+"\n");inst.sendStatus(2,b);
    }
    /** Global-visible rectangles are root-relative; actual pointer and screenshot coordinates are screen-relative. */
    static boolean screenBounds(View v,Rect r) {
        if(v==null || !v.isShown() || !v.getGlobalVisibleRect(r)){r.setEmpty();return false;}
        int[] root=new int[2];v.getRootView().getLocationOnScreen(root);r.offset(root[0],root[1]);return !r.isEmpty();
    }

    static Bitmap capture(Instrumentation inst,Activity a) {
        android.util.DisplayMetrics metrics=new android.util.DisplayMetrics();
        main(()->a.getWindowManager().getDefaultDisplay().getRealMetrics(metrics));
        AtomicReference<ParcelFileDescriptor> pipe=new AtomicReference<>();
        AtomicBoolean expired=new AtomicBoolean();
        FutureTask<Bitmap> work=new FutureTask<>(()->{
            Bitmap screen;
            if(Build.VERSION.SDK_INT>=21){
                ParcelFileDescriptor fd=inst.getUiAutomation().executeShellCommand("screencap -p");
                pipe.set(fd);
                try(ParcelFileDescriptor.AutoCloseInputStream png=new ParcelFileDescriptor.AutoCloseInputStream(fd)){
                    if(expired.get())return null;
                    screen=android.graphics.BitmapFactory.decodeStream(png);
                }finally{pipe.compareAndSet(fd,null);}
            } else screen=inst.getUiAutomation().takeScreenshot();
            if(expired.get()&&screen!=null){screen.recycle();return null;}
            return screen;
        });
        Thread worker=new Thread(work,"offline-proof-capture");worker.setDaemon(true);worker.start();
        Bitmap frame;
        try{frame=work.get(5,TimeUnit.SECONDS);}
        catch(TimeoutException|InterruptedException stalled){
            expired.set(true);
            ParcelFileDescriptor fd=pipe.getAndSet(null);
            if(fd!=null)try{fd.close();}catch(IOException ignored){}
            work.cancel(true);
            if(stalled instanceof InterruptedException)Thread.currentThread().interrupt();
            throw new AssertionError("real compositor capture stalled >5s",stalled);
        }catch(ExecutionException failed){throw new AssertionError("real compositor capture failed",failed.getCause());}
        if(frame!=null&&(frame.getWidth()!=metrics.widthPixels||frame.getHeight()!=metrics.heightPixels)){
            int w=frame.getWidth(),h=frame.getHeight();frame.recycle();
            throw new AssertionError("actual screenshot "+w+"x"+h+" differs from real display "+metrics.widthPixels+"x"+metrics.heightPixels);
        }
        return frame;
    }

    static final class Route<T extends Activity> implements Application.ActivityLifecycleCallbacks {
        final Application app; final Class<T> kind;
        final AtomicReference<T> created=new AtomicReference<>(),resumed=new AtomicReference<>();
        final AtomicInteger count=new AtomicInteger(); final StringBuffer history=new StringBuffer();
        Route(Application app,Class<T> kind){this.app=app;this.kind=kind;}
        void register(){app.registerActivityLifecycleCallbacks(this);}
        void unregister(){app.unregisterActivityLifecycleCallbacks(this);}
        boolean focused(){T a=created.get();return count.get()==1&&a!=null&&a==resumed.get()&&a.hasWindowFocus()&&!a.isDestroyed()&&!a.isFinishing();}
        public void onActivityCreated(Activity a,Bundle state){if(kind.isInstance(a)){count.incrementAndGet();created.set(kind.cast(a));history.append("created;");}}
        public void onActivityResumed(Activity a){if(kind.isInstance(a)){resumed.set(kind.cast(a));history.append("resumed;");}}
        public void onActivityPaused(Activity a){if(kind.isInstance(a)){resumed.compareAndSet(kind.cast(a),null);history.append("paused;");}}
        public void onActivityDestroyed(Activity a){if(kind.isInstance(a)){resumed.compareAndSet(kind.cast(a),null);history.append("destroyed;");}}
        public void onActivityStarted(Activity a){}
        public void onActivityStopped(Activity a){}
        public void onActivitySaveInstanceState(Activity a,Bundle b){}
    }
    static boolean inside(Activity a,int x,int y){
        ScreenProfile.Profile p=ScreenProfile.current(a);
        return !p.roundUi||RoundGeometry.isInsideCircle(x,y,p.widthPx/2,p.heightPx/2,Math.max(1,p.radius-2));
    }
    static final class EntryTarget {
        final Rect card,title,ink,crop;final int[] mask;final int x,y;
        EntryTarget(Rect card,Rect title,Rect ink,Rect crop,int[] mask){this.card=card;this.title=title;this.ink=ink;this.crop=crop;this.mask=mask;x=ink.centerX();y=ink.centerY();}
        boolean same(EntryTarget t){return t!=null&&card.equals(t.card)&&title.equals(t.title)&&ink.equals(t.ink)&&crop.equals(t.crop)&&Arrays.equals(mask,t.mask);}
        double[] score(Bitmap screen){
            double best=-1,contrast=-1;
            for(int dy=-1;dy<=1;dy++)for(int dx=-1;dx<=1;dx++){
                Rect r=new Rect(crop);r.offset(dx,dy);
                if(!new Rect(0,0,screen.getWidth(),screen.getHeight()).contains(r))continue;
                double a=0,b=0,aa=0,bb=0,ab=0,in=0,out=0;int n=0,strong=0,clear=0;
                for(int j=0;j<r.height();j++)for(int i=0;i<r.width();i++){
                    int m=mask[j*r.width()+i],c=screen.getPixel(r.left+i,r.top+j);
                    int v=(((c>>16)&255)+2*((c>>8)&255)+(c&255))/4;
                    a+=m;b+=v;aa+=m*m;bb+=v*v;ab+=m*v;n++;
                    if(m>=160){in+=v;strong++;}else if(m<=8){out+=v;clear++;}
                }
                double va=aa-a*a/n,vb=bb-b*b/n;
                if(va<=0||vb<=0||strong<8||clear<8)continue;
                double corr=Math.abs((ab-a*b/n)/Math.sqrt(va*vb)),delta=Math.abs(in/strong-out/clear);
                if(corr>best){best=corr;contrast=delta;}
            }
            return new double[]{best,contrast};
        }
    }
    static EntryTarget target(LocalListActivity a){
        RecyclerView rv=a.findViewById(R.id.recyclerView);View card=a.findViewById(R.id.local_feed_entry);
        if(!a.hasWindowFocus()||rv==null||rv.getScrollState()!=RecyclerView.SCROLL_STATE_IDLE
                ||card==null||!card.isShown()||!card.isEnabled()||!card.isClickable()||!card.isAttachedToWindow())return null;
        TextView title=card.findViewById(R.id.audioEntryTitle);
        if(title==null||!title.isShown()||!"刷视频".contentEquals(title.getText()))return null;
        android.text.Layout layout=title.getLayout();
        if(layout==null||layout.getLineCount()!=1||layout.getEllipsisCount(0)!=0)return null;
        Rect cardRect=new Rect(),titleRect=new Rect(),listRect=new Rect();
        if(!screenBounds(card,cardRect)||!screenBounds(title,titleRect)||!screenBounds(rv,listRect))return null;
        float sx=1,sy=1,alpha=1;
        for(View v=title;v!=null;v=v.getParent() instanceof View?(View)v.getParent():null){
            if(v.getRotation()!=0||v.getRotationX()!=0||v.getRotationY()!=0)return null;
            sx*=v.getScaleX();sy*=v.getScaleY();alpha*=v.getAlpha();
        }
        int w=Math.round(title.getWidth()*sx),h=Math.round(title.getHeight()*sy);
        if(w<8||h<8||(long)w*h>200000||alpha<.55f)return null;
        int[] origin=new int[2];title.getLocationOnScreen(origin);
        Bitmap template=Bitmap.createBitmap(w,h,Bitmap.Config.ARGB_8888);
        try{
            // TEST-ONLY transparent glyph template from actual scaled Layout; never exported as a screenshot.
            Canvas c=new Canvas(template);c.scale(sx,sy);
            c.translate(title.getCompoundPaddingLeft()-title.getScrollX(),title.getTotalPaddingTop()-title.getScrollY());
            layout.draw(c);
            int[] raw=new int[w*h];template.getPixels(raw,0,w,0,0,w,h);
            Rect ink=new Rect();boolean any=false;
            for(int y=0;y<h;y++)for(int x=0;x<w;x++)if((raw[y*w+x]>>>24)>=96){
                int px=origin[0]+x,py=origin[1]+y;
                if(!titleRect.contains(px,py)||!cardRect.contains(px,py)||!listRect.contains(px,py)||!inside(a,px,py))return null;
                if(!any){ink.set(px,py,px+1,py+1);any=true;}else ink.union(px,py,px+1,py+1);
            }
            if(!any||!inside(a,ink.centerX(),ink.centerY()))return null;
            Rect crop=new Rect(ink);crop.inset(-3,-3);
            if(!crop.intersect(origin[0],origin[1],origin[0]+w,origin[1]+h)||!crop.intersect(titleRect))return null;
            int[] mask=new int[crop.width()*crop.height()];
            for(int y=0;y<crop.height();y++)for(int x=0;x<crop.width();x++)mask[y*crop.width()+x]=raw[(crop.top-origin[1]+y)*w+crop.left-origin[0]+x]>>>24;
            return new EntryTarget(cardRect,titleRect,ink,crop,mask);
        }finally{template.recycle();}
    }
    static EntryTarget reach(Instrumentation inst,LocalListActivity a,Save save){
        for(int drag=0;drag<=9;drag++){
            AtomicReference<EntryTarget> stable=new AtomicReference<>();
            if(await(1400,()->{EntryTarget now=target(a),prior=stable.getAndSet(now);return now!=null&&now.same(prior);})){
                EntryTarget t=stable.get();int successive=0;long end=SystemClock.uptimeMillis()+6000;
                do {
                    Bitmap screen=capture(inst,a);
                    if(screen!=null)try{
                        AtomicReference<EntryTarget> now=new AtomicReference<>();main(()->now.set(target(a)));
                        double[] score=t.score(screen);boolean match=t.same(now.get())&&score[0]>=.45&&score[1]>=20;
                        successive=match?successive+1:0;
                        receipt(inst,"OFFLINE_ENTRY_COMPOSITOR score="+score[0]+" contrast="+score[1]+" stable="+successive+" ink="+t.ink);
                        if(successive>=2){save.proof(screen,"entry-before-touch");return t;}
                        if(!match)save.proof(screen,"entry-unmatched");
                    }finally{screen.recycle();}else successive=0;
                    SystemClock.sleep(90);
                }while(SystemClock.uptimeMillis()<end);
            }
            if(drag==9)break;
            final boolean[] up={true},small={false};Rect area=new Rect();
            main(()->{
                RecyclerView rv=a.findViewById(R.id.recyclerView);View card=a.findViewById(R.id.local_feed_entry);
                assertTrue(screenBounds(rv,area));
                if(card==null){up[0]=rv.canScrollVertically(1)&&rv.findViewHolderForAdapterPosition(0)!=null;return;}
                View title=card.findViewById(R.id.audioEntryTitle);if(title==null)title=card;
                int[] xy=new int[2];title.getLocationOnScreen(xy);int y=xy[1]+title.getHeight()/2;
                up[0]=y>area.centerY();small[0]=y>=area.top&&y<=area.bottom;
            });
            int x=area.centerX(),from=area.top+area.height()*(up[0]?(small[0]?60:72):(small[0]?40:28))/100,
                    to=area.top+area.height()*(up[0]?(small[0]?40:28):(small[0]?60:72))/100;
            assertTrue("real scroll endpoints must be physically inside screen",inside(a,x,from)&&inside(a,x,to));
            long now=SystemClock.uptimeMillis();pointer(inst,now,MotionEvent.ACTION_DOWN,x,from);
            for(int n=1;n<=7;n++){SystemClock.sleep(45);pointer(inst,now,MotionEvent.ACTION_MOVE,x,from+(to-from)*n/7);}
            pointer(inst,now,MotionEvent.ACTION_UP,x,to);
            assertTrue("cache RecyclerView did not settle after real drag",await(4000,()->a.hasWindowFocus()&&a.<RecyclerView>findViewById(R.id.recyclerView).getScrollState()==RecyclerView.SCROLL_STATE_IDLE));
            receipt(inst,"OFFLINE_ENTRY_DRAG direction="+(up[0]?"up":"down")+" count="+(drag+1));
        }
        throw new AssertionError("complete composited 刷视频 glyph was not touchable after nine actual drags");
    }
    static void pointer(Instrumentation i,long down,int action,int x,int y){
        MotionEvent e=MotionEvent.obtain(down,SystemClock.uptimeMillis(),action,x,y,0);
        e.setSource(InputDevice.SOURCE_TOUCHSCREEN);try{i.sendPointerSync(e);}finally{e.recycle();}
    }
}
