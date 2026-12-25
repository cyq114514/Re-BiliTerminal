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

    /** Real active test-app window, no injection privilege expansion or unknown overlay input. */
    static void requireOwnedWindow(Instrumentation inst,Activity a) {
        long end=SystemClock.uptimeMillis()+3000;
        do {
            AtomicBoolean focused=new AtomicBoolean();
            main(()->focused.set(a.hasWindowFocus()&&!a.isFinishing()&&!a.isDestroyed()
                    &&a.getWindow().getDecorView().isAttachedToWindow()&&a.getWindow().getDecorView().isShown()));
            if(focused.get()) {
                android.view.accessibility.AccessibilityNodeInfo root=inst.getUiAutomation().getRootInActiveWindow();
                try {
                    if(root!=null&&root.getPackageName()!=null&&a.getPackageName().contentEquals(root.getPackageName())&&root.isVisibleToUser()){
                        main(()->focused.set(a.hasWindowFocus()&&!a.isFinishing()&&!a.isDestroyed()));
                        if(focused.get())return;
                    }
                }finally{if(root!=null)root.recycle();}
            }
            SystemClock.sleep(100);
        }while(SystemClock.uptimeMillis()<end);
        throw new AssertionError("no stable focused same-app active window for physical input");
    }

    /** Intersect actual app recycler, decor visible window and physical system gesture-safe area. */
    static Rect gestureArea(Activity a,int id) {
        Rect area=new Rect(),frame=new Rect();
        View recycler=a.findViewById(id),decor=a.getWindow().getDecorView();
        if(!a.hasWindowFocus()||!decor.isAttachedToWindow()||!screenBounds(recycler,area))return new Rect();
        decor.getWindowVisibleDisplayFrame(frame);
        if(!area.intersect(frame))return new Rect();
        android.util.DisplayMetrics real=new android.util.DisplayMetrics();
        a.getWindowManager().getDefaultDisplay().getRealMetrics(real);
        Rect physical=new Rect(0,0,real.widthPixels,real.heightPixels);
        if(Build.VERSION.SDK_INT>=29)Insets29.reduce(decor,physical);
        return area.intersect(physical)?area:new Rect();
    }

    @androidx.annotation.RequiresApi(29)
    private static final class Insets29 {
        static void reduce(View decor,Rect physical) {
            android.view.WindowInsets insets=decor.getRootWindowInsets();
            if(insets==null)return;
            android.graphics.Insets gesture=insets.getSystemGestureInsets();
            physical.set(physical.left+gesture.left,physical.top+gesture.top,physical.right-gesture.right,physical.bottom-gesture.bottom);
        }
    }

    static Bitmap capture(Instrumentation inst,Activity a) {
        android.util.DisplayMetrics metrics=new android.util.DisplayMetrics();
        main(()->a.getWindowManager().getDefaultDisplay().getRealMetrics(metrics));
        return capture(inst,metrics.widthPixels,metrics.heightPixels);
    }

    // Caller may measure these actual display dimensions in its existing before-frame
    // main-thread snapshot. No screenshot rescaling or additional guest main task.
    static Bitmap capture(Instrumentation inst,int width,int height) {
        assertTrue("actual display geometry unavailable",width>0&&height>0);
        AtomicReference<ParcelFileDescriptor> pipe=new AtomicReference<>();
        AtomicBoolean expired=new AtomicBoolean();
        FutureTask<Bitmap> work=new FutureTask<>(()->{
            Bitmap screen;
            // API 19–22 expose the compositor directly. Do not launch a second guest
            // process to deflate a PNG on the oldest single-core emulator.
            if(Build.VERSION.SDK_INT>=23){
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
        if(frame!=null&&(frame.getWidth()!=width||frame.getHeight()!=height)){
            int w=frame.getWidth(),h=frame.getHeight();frame.recycle();
            throw new AssertionError("actual screenshot "+w+"x"+h+" differs from real display "+width+"x"+height);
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
        return inside(ScreenProfile.current(a),x,y);
    }
    private static boolean inside(ScreenProfile.Profile p,int x,int y){
        return !p.roundUi||RoundGeometry.isInsideCircle(x,y,p.widthPx/2,p.heightPx/2,Math.max(1,p.radius-2));
    }
    static final class EntryTarget {
        final Rect card,title,ink,crop;final int[] mask;final int x,y;
        EntryTarget(Rect card,Rect title,Rect ink,Rect crop,int[] mask){this.card=card;this.title=title;this.ink=ink;this.crop=crop;this.mask=mask;x=ink.centerX();y=ink.centerY();}
        boolean same(EntryTarget t){return t!=null&&card.equals(t.card)&&title.equals(t.title)&&ink.equals(t.ink)&&crop.equals(t.crop)&&Arrays.equals(mask,t.mask);}
        double[] score(Bitmap screen){
            double best=-1,contrast=-1;
            // One small bulk read, same original compositor pixels and same nine alignments.
            Rect patch=new Rect(crop);patch.inset(-1,-1);
            if(!patch.intersect(0,0,screen.getWidth(),screen.getHeight()))return new double[]{best,contrast};
            int stride=patch.width();int[] pixels=new int[stride*patch.height()];
            screen.getPixels(pixels,0,stride,patch.left,patch.top,patch.width(),patch.height());
            // Same exact integer luminance and nine alignments. Hoist invariant
            // integer mask/luminance work and accumulate exact integer sums; convert
            // once for the original Pearson/contrast arithmetic (all sums < 2^53).
            for(int i=0;i<pixels.length;i++){
                int c=pixels[i];pixels[i]=(((c>>16)&255)+2*((c>>8)&255)+(c&255))/4;
            }
            long maskSum=0,maskSquared=0;
            int n=mask.length,strong=0,clear=0;
            for(int m:mask){
                maskSum+=m;maskSquared+=m*m;
                if(m>=160)strong++;else if(m<=8)clear++;
            }
            if(n==0||strong<8||clear<8)return new double[]{best,contrast};
            double a=maskSum,aa=maskSquared,va=aa-a*a/n;
            if(va<=0)return new double[]{best,contrast};
            Rect display=new Rect(0,0,screen.getWidth(),screen.getHeight());
            for(int dy=-1;dy<=1;dy++)for(int dx=-1;dx<=1;dx++){
                Rect r=new Rect(crop);r.offset(dx,dy);
                if(!display.contains(r))continue;
                long sum=0,squared=0,product=0,in=0,out=0;
                for(int j=0;j<r.height();j++){
                    int pixel=(r.top-patch.top+j)*stride+r.left-patch.left,at=j*r.width();
                    for(int i=0;i<r.width();i++){
                        int m=mask[at+i],v=pixels[pixel+i];
                        sum+=v;squared+=v*v;product+=m*v;
                        if(m>=160)in+=v;else if(m<=8)out+=v;
                    }
                }
                double b=sum,bb=squared,ab=product,vb=bb-b*b/n;
                if(vb<=0)continue;
                double corr=Math.abs((ab-a*b/n)/Math.sqrt(va*vb)),delta=Math.abs((double)in/strong-(double)out/clear);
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
        return glyph(a,title,cardRect,titleRect,listRect,true);
    }

    /** Error hint must be the actual composed terminal glyph, not a previous loading frame.
     *  On tiny circles compare a substantial visible portion, not a claim of full message readability. */
    static EntryTarget terminalGlyph(Activity a){
        View v=a.findViewById(R.id.textPlayHint);
        if(!a.hasWindowFocus()||!(v instanceof TextView)||!v.isShown())return null;
        TextView text=(TextView)v;
        if(!text.getText().toString().contains("上滑跳过"))return null;
        Rect visible=new Rect();
        if(!screenBounds(text,visible))return null;
        return glyph(a,text,visible,visible,visible,false);
    }

    /** Test-only complete label proof for other real focused UI routes. The offline feed
     *  keeps its existing entry/terminal contracts and does not use this wrapper. */
    static EntryTarget completeTextGlyph(Activity a,TextView text) {
        Rect shown=new Rect();
        if (!a.hasWindowFocus() || !screenBounds(text,shown)) return null;
        return glyph(a,text,shown,shown,shown,true);
    }

    private static void drawGlyphTile(Bitmap tile,int left,int top,TextView title,android.text.Layout layout,
                                      float sx,float sy) {
        Canvas canvas=new Canvas(tile);
        canvas.translate(-left,-top);canvas.scale(sx,sy);
        canvas.translate(title.getCompoundPaddingLeft()-title.getScrollX(),title.getTotalPaddingTop()-title.getScrollY());
        layout.draw(canvas);
    }

    /** Measure actual layout ink even when clipped, ONLY for choosing a physical scroll.
     * Never use this result for visual/touch acceptance; all pixels of a fresh real frame
     * still go through completeTextGlyph and score. */
    static final class InkShift {
        final Rect ink;
        final int minimum,maximum;
        InkShift(Rect ink,int minimum,int maximum){this.ink=ink;this.minimum=minimum;this.maximum=maximum;}
    }
    static InkShift scrollTargetInk(TextView title,Rect viewport,ScreenProfile.Profile profile) {
        android.text.Layout layout=title.getLayout();
        if(layout==null||layout.getLineCount()<1||layout.getLineEnd(layout.getLineCount()-1)<layout.getText().length())return null;
        for(int line=0;line<layout.getLineCount();line++)if(layout.getEllipsisCount(line)!=0)return null;
        float sx=1,sy=1;
        for(View v=title;v!=null;v=v.getParent() instanceof View?(View)v.getParent():null){
            if(v.getRotation()!=0||v.getRotationX()!=0||v.getRotationY()!=0)return null;
            sx*=v.getScaleX();sy*=v.getScaleY();
        }
        int w=Math.round(title.getWidth()*sx),h=Math.round(title.getHeight()*sy);
        if(w<8||h<8||(long)w*h>200000)return null;
        int[] origin=new int[2];title.getLocationOnScreen(origin);
        Bitmap template=Bitmap.createBitmap(w,h,Bitmap.Config.ARGB_8888);
        try {
            drawGlyphTile(template,0,0,title,layout,sx,sy);
            int[] pixels=new int[w*h];template.getPixels(pixels,0,w,0,0,w,h);
            Rect ink=new Rect();
            int minimum=Integer.MIN_VALUE,maximum=Integer.MAX_VALUE;
            int cx=profile.widthPx/2,cy=profile.heightPx/2,radius=Math.max(1,profile.radius-2);
            boolean possible=true;
            for(int y=0;y<h;y++)for(int x=0;x<w;x++)if((pixels[y*w+x]>>>24)>=96){
                int px=origin[0]+x,py=origin[1]+y;
                ink.union(px,py,px+1,py+1);
                if(px<viewport.left||px>=viewport.right){possible=false;continue;}
                int top=viewport.top,bottom=viewport.bottom-1;
                if(profile.roundUi){
                    int dx=px-cx;
                    if(Math.abs(dx)>radius){possible=false;continue;}
                    int chord=(int)Math.floor(Math.sqrt((long)radius*radius-(long)dx*dx));
                    top=Math.max(top,cy-chord);bottom=Math.min(bottom,cy+chord);
                }
                if(top>bottom){possible=false;continue;}
                // Exact permissible integer upward shifts for this ink pixel.
                // No box approximation with unrelated maximum x and y extrema.
                minimum=Math.max(minimum,py-bottom);
                maximum=Math.min(maximum,py-top);
            }
            if(ink.isEmpty())return null;
            return possible?new InkShift(ink,minimum,maximum):new InkShift(ink,1,0);
        }finally{template.recycle();}
    }

    /** A phone at 1.8x can fit both sort labels, yet its full-width MaterialButton is >200k
     * pixels. Scan the complete original Layout in small strips; never approximate it by
     * a text bounding box, crop an obscured glyph to fit, or allocate the whole large row. */
    private static EntryTarget tiledCompleteGlyph(Activity a,TextView title,android.text.Layout layout,
            Rect card,Rect shown,Rect list,int[] origin,int w,int h,float sx,float sy) {
        if(w>65536||(long)w*h>4000000)return null;
        int stripHeight=Math.min(h,Math.max(1,65536/w));
        Bitmap strip=Bitmap.createBitmap(w,stripHeight,Bitmap.Config.ARGB_8888);
        int[] rgba=new int[w*stripHeight];Rect ink=new Rect();
        ScreenProfile.Profile profile=ScreenProfile.current(a);
        try{
            for(int top=0;top<h;top+=stripHeight){
                int rows=Math.min(h-top,stripHeight);
                strip.eraseColor(0);
                drawGlyphTile(strip,0,top,title,layout,sx,sy);
                strip.getPixels(rgba,0,w,0,0,w,rows);
                for(int j=0;j<rows;j++)for(int x=0;x<w;x++)if((rgba[j*w+x]>>>24)>=96){
                    int px=origin[0]+x,py=origin[1]+top+j;
                    if(!shown.contains(px,py)||!card.contains(px,py)||!list.contains(px,py)||!inside(profile,px,py))return null;
                    ink.union(px,py,px+1,py+1);
                }
            }
        }finally{strip.recycle();}
        if(ink.isEmpty()||!inside(profile,ink.centerX(),ink.centerY()))return null;
        Rect crop=new Rect(ink);crop.inset(-3,-3);
        if(!crop.intersect(origin[0],origin[1],origin[0]+w,origin[1]+h)||!crop.intersect(shown)
                ||(long)crop.width()*crop.height()>200000)return null;
        int[] mask=new int[crop.width()*crop.height()];
        Bitmap tile=Bitmap.createBitmap(crop.width(),crop.height(),Bitmap.Config.ARGB_8888);
        try{
            drawGlyphTile(tile,crop.left-origin[0],crop.top-origin[1],title,layout,sx,sy);
            tile.getPixels(mask,0,crop.width(),0,0,crop.width(),crop.height());
            for(int i=0;i<mask.length;i++)mask[i]>>>=24;
            return new EntryTarget(card,shown,ink,crop,mask);
        }finally{tile.recycle();}
    }

    private static EntryTarget glyph(Activity a,TextView title,Rect cardRect,Rect titleRect,Rect listRect,boolean requireAll){
        android.text.Layout layout=title.getLayout();
        if(layout==null||layout.getLineCount()<1)return null;
        if(requireAll&&layout.getLineEnd(layout.getLineCount()-1)<layout.getText().length())return null;
        for(int line=0;line<layout.getLineCount();line++)if(layout.getEllipsisCount(line)!=0)return null;
        float sx=1,sy=1,alpha=1;
        for(View v=title;v!=null;v=v.getParent() instanceof View?(View)v.getParent():null){
            if(v.getRotation()!=0||v.getRotationX()!=0||v.getRotationY()!=0)return null;
            sx*=v.getScaleX();sy*=v.getScaleY();alpha*=v.getAlpha();
        }
        int w=Math.round(title.getWidth()*sx),h=Math.round(title.getHeight()*sy);
        if(w<8||h<8||alpha<.55f)return null;
        int[] origin=new int[2];title.getLocationOnScreen(origin);
        if((long)w*h>200000)return requireAll?tiledCompleteGlyph(a,title,layout,cardRect,titleRect,listRect,origin,w,h,sx,sy):null;
        Bitmap template=Bitmap.createBitmap(w,h,Bitmap.Config.ARGB_8888);
        try{
            // TEST-ONLY transparent glyph template from actual scaled Layout; never exported as a screenshot.
            drawGlyphTile(template,0,0,title,layout,sx,sy);
            int[] raw=new int[w*h];template.getPixels(raw,0,w,0,0,w,h);
            Rect ink=new Rect();boolean any=false;int allInk=0,visibleInk=0;
            // Display/profile geometry is invariant within this one main-thread layout snapshot.
            ScreenProfile.Profile profile=ScreenProfile.current(a);
            for(int y=0;y<h;y++)for(int x=0;x<w;x++)if((raw[y*w+x]>>>24)>=96){
                int px=origin[0]+x,py=origin[1]+y;
                allInk++;
                if(!titleRect.contains(px,py)||!cardRect.contains(px,py)||!listRect.contains(px,py)||!inside(profile,px,py)){
                    if(requireAll)return null;raw[y*w+x]=0;continue;
                }
                visibleInk++;
                if(!any){ink.set(px,py,px+1,py+1);any=true;}else ink.union(px,py,px+1,py+1);
            }
            if(!any||(!requireAll&&visibleInk<Math.max(16,allInk/3))||!inside(profile,ink.centerX(),ink.centerY()))return null;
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
            requireOwnedWindow(inst,a);
            assertTrue("cache list is settling before actual drag",await(3000,()->a.hasWindowFocus()
                    && a.<RecyclerView>findViewById(R.id.recyclerView).getScrollState()==RecyclerView.SCROLL_STATE_IDLE));
            final boolean[] up={true};final int[] distance={Integer.MAX_VALUE};Rect area=new Rect();
            main(()->{
                RecyclerView rv=a.findViewById(R.id.recyclerView);View card=a.findViewById(R.id.local_feed_entry);
                area.set(gestureArea(a,R.id.recyclerView));
                assertTrue("no same-app physical scroll region",!area.isEmpty());
                if(card==null){up[0]=rv.canScrollVertically(1)&&rv.findViewHolderForAdapterPosition(0)!=null;return;}
                View title=card.findViewById(R.id.audioEntryTitle);if(title==null)title=card;
                int[] xy=new int[2];title.getLocationOnScreen(xy);int y=xy[1]+title.getHeight()/2;
                up[0]=y>area.centerY();distance[0]=Math.abs(y-area.centerY());
            });
            int x=area.centerX(),top=area.top+4,bottom=area.bottom-5;
            while(top<bottom&&!inside(a,x,top))top++;
            while(bottom>top&&!inside(a,x,bottom))bottom--;
            int span=bottom-top,slop=android.view.ViewConfiguration.get(a).getScaledTouchSlop();
            // The 240px round list may have only ~95px after its fixed header. A real
            // 44%-height gesture leaves little motion after slop. Use the available chord.
            int travel=(int)Math.min(span,Math.max(span*2L/3,(long)distance[0]+slop+4));
            assertTrue("visible list lacks effective physical swipe span",travel>slop+6);
            int lo=top+(span-travel)/2,hi=lo+travel,from=up[0]?hi:lo,to=up[0]?lo:hi;
            assertTrue("real scroll endpoints must be physically inside screen",inside(a,x,from)&&inside(a,x,to));
            Bitmap preDrag=capture(inst,a);
            assertNotNull("real pre-drag app frame",preDrag);
            try{save.proof(preDrag,"entry-last-drag");}finally{preDrag.recycle();}
            requireOwnedWindow(inst,a);
            AtomicReference<Rect> current=new AtomicReference<>();
            main(()->current.set(gestureArea(a,R.id.recyclerView)));
            assertEquals("actual app gesture region changed before injection",area,current.get());
            receipt(inst,"OFFLINE_ENTRY_PRE_DRAG rect="+area+" from="+x+","+from+" to="+x+","+to+" sameAppFocused=true");
            long now=SystemClock.uptimeMillis();pointer(inst,now,MotionEvent.ACTION_DOWN,x,from);
            for(int n=1;n<=7;n++){SystemClock.sleep(45);pointer(inst,now,MotionEvent.ACTION_MOVE,x,from+(to-from)*n/7);}
            pointer(inst,now,MotionEvent.ACTION_UP,x,to);
            assertTrue("cache RecyclerView did not settle after real drag",await(4000,()->a.hasWindowFocus()&&a.<RecyclerView>findViewById(R.id.recyclerView).getScrollState()==RecyclerView.SCROLL_STATE_IDLE));
            receipt(inst,"OFFLINE_ENTRY_DRAG direction="+(up[0]?"up":"down")+" count="+(drag+1)+" physicalTravel="+travel+" slop="+slop);
        }
        throw new AssertionError("complete composited 刷视频 glyph was not touchable after nine actual drags");
    }
    static void pointer(Instrumentation i,long down,int action,int x,int y){
        MotionEvent e=MotionEvent.obtain(down,SystemClock.uptimeMillis(),action,x,y,0);
        e.setSource(InputDevice.SOURCE_TOUCHSCREEN);try{i.sendPointerSync(e);}finally{e.recycle();}
    }
}
